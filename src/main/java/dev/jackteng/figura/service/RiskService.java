package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jackteng.figura.pojo.CustomUserDetails;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.time.LocalDateTime;
import java.util.*;
import static dev.jackteng.figura.service.FinanceSupport.fail;

/**
 * Commerce V3 P11 §11.6: purchase limits and risk rules.
 * Evaluation runs inside the order transaction after the customer/product locks the caller already holds,
 * so it never changes the existing lock order. Staff writes: actor/live grant → rule guard → rows.
 */
@Service
public class RiskService {
    public static final List<String> TYPES=List.of("PRODUCT_LIMIT","ORDER_VELOCITY","NEW_ACCOUNT_HIGH_VALUE","SHARED_ADDRESS");
    public record Want(String productId,int quantity) {}
    public record Address(String postalCode,String city,String district,String street) {}
    /** One order being placed. kind STOCK|PREORDER. */
    public record Candidate(String customer,String kind,List<Want> wants,long totalTwd,Address address) {}
    public record Hit(String ruleId,String action,String publicMessage,String detail) {}
    public record Rule(String id,String type,JsonNode params,String action,String publicMessage,boolean enabled,int version,LocalDateTime createdAt,LocalDateTime updatedAt) {}
    public record Event(String id,String ruleId,String ruleType,String customerId,String orderKind,String orderId,String status,String detail,Integer reviewedBy,LocalDateTime reviewedAt,String reviewNote,int version,LocalDateTime createdAt) {}
    public record RuleWrite(String requestId,Integer expectedVersion,String type,Map<String,Object> params,String action,String publicMessage,Boolean enabled) {}
    public record Review(String requestId,Integer expectedVersion,String note) {}
    public record Page<T>(List<T> items,int page,int pageSize,long total) {}
    public static final class Blocked extends ResponseStatusException {
        public Blocked(String message){super(org.springframework.http.HttpStatus.CONFLICT,message);}
    }
    public static final class UnderReview extends ResponseStatusException {
        public UnderReview(){super(org.springframework.http.HttpStatus.CONFLICT,"訂單審核中，審核通過後才能付款");}
    }

    private final JdbcTemplate db;private final ObjectMapper json;private final FinanceSupport support;private final boolean enabled;
    private final OrderService stockOrders;private final PreorderOrderService preorders;
    public RiskService(JdbcTemplate db,ObjectMapper json,FinanceSupport support,@Value("${shop.risk.enabled:false}") boolean enabled,
                       @Lazy OrderService stockOrders,@Lazy PreorderOrderService preorders){
        this.db=db;this.json=json;this.support=support;this.enabled=enabled;this.stockOrders=stockOrders;this.preorders=preorders;
    }
    public boolean enabled(){return enabled;}

    // ---------------------------------------------------------------- evaluation
    /** Throws {@link Blocked} for the first BLOCK hit; returns REVIEW hits for {@link #hold}. Empty when disabled. */
    @Transactional(propagation=Propagation.MANDATORY)
    public List<Hit> evaluate(Candidate c){
        if(!enabled)return List.of();
        var review=new ArrayList<Hit>();
        for(var rule:activeRules()){
            String detail=switch(rule.type()){
                case "PRODUCT_LIMIT"->productLimit(rule.params(),c);
                case "ORDER_VELOCITY"->velocity(rule.params(),c);
                case "NEW_ACCOUNT_HIGH_VALUE"->newAccount(rule.params(),c);
                case "SHARED_ADDRESS"->sharedAddress(rule.params(),c);
                default->null;
            };
            if(detail==null)continue;
            if(rule.action().equals("BLOCK"))throw new Blocked(rule.publicMessage());
            review.add(new Hit(rule.id(),rule.action(),rule.publicMessage(),detail));
        }
        return review;
    }
    /** Records OPEN events for REVIEW hits in the same transaction as the new order. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void hold(String customer,String kind,String orderId,List<Hit> hits){
        for(var h:hits)db.update("INSERT INTO risk_event(id,rule_id,customer_id,order_kind,order_id,status,detail) VALUES(?,?,?,?,?,'OPEN',?)",
                UUID.randomUUID().toString(),h.ruleId(),customer,kind,orderId,trim(h.detail(),500));
    }
    /** Payment start guard. Independent of the flag so that events created while enabled keep holding after it is turned off. */
    public void requireClear(String kind,String orderId){
        Integer open=db.queryForObject("SELECT COUNT(*) FROM risk_event WHERE order_kind=? AND order_id=? AND status='OPEN'",Integer.class,kind,orderId);
        if(open!=null&&open>0)throw new UnderReview();
    }
    public boolean held(String kind,String orderId){
        Integer open=db.queryForObject("SELECT COUNT(*) FROM risk_event WHERE order_kind=? AND order_id=? AND status='OPEN'",Integer.class,kind,orderId);
        return open!=null&&open>0;
    }
    private List<Rule> activeRules(){return db.query("SELECT * FROM risk_rule WHERE enabled=TRUE ORDER BY created_at,id",(r,n)->rule(r));}
    private String productLimit(JsonNode p,Candidate c){
        String product=p.path("productId").asText();
        int want=c.wants().stream().filter(w->w.productId().equals(product)).mapToInt(Want::quantity).sum();
        if(want==0)return null;
        if(p.hasNonNull("maxPerOrder")&&want>p.get("maxPerOrder").asInt())return "單筆數量 "+want+" 超過 "+p.get("maxPerOrder").asInt();
        if(p.hasNonNull("maxPerCustomer")){
            Integer days=p.hasNonNull("windowDays")?p.get("windowDays").asInt():null;
            String window=days==null?"":" AND o.created_at>=CURRENT_TIMESTAMP(6)-INTERVAL "+days+" DAY";
            String pwindow=days==null?"":" AND p.created_at>=CURRENT_TIMESTAMP(6)-INTERVAL "+days+" DAY";
            long stock=num(db.queryForObject("SELECT COALESCE(SUM(l.quantity),0) FROM customer_order_line l JOIN customer_order o ON o.id=l.order_id WHERE o.customer_id=? AND l.product_id=? AND o.status IN ('PENDING_PAYMENT','PAID')"+window,Long.class,c.customer(),product));
            long pre=num(db.queryForObject("SELECT COALESCE(SUM(p.quantity),0) FROM preorder_order p JOIN preorder_batch b ON b.id=p.batch_id WHERE p.customer_id=? AND b.product_id=? AND p.status IN ('PENDING','PAID')"+pwindow,Long.class,c.customer(),product));
            int max=p.get("maxPerCustomer").asInt();
            if(stock+pre+want>max)return "累計數量 "+(stock+pre+want)+" 超過 "+max;
        }
        return null;
    }
    private String velocity(JsonNode p,Candidate c){
        int max=p.get("maxOrders").asInt(),minutes=p.get("windowMinutes").asInt();
        long n=num(db.queryForObject("SELECT (SELECT COUNT(*) FROM customer_order WHERE customer_id=? AND created_at>=CURRENT_TIMESTAMP(6)-INTERVAL "+minutes+" MINUTE)+(SELECT COUNT(*) FROM preorder_order WHERE customer_id=? AND created_at>=CURRENT_TIMESTAMP(6)-INTERVAL "+minutes+" MINUTE)",Long.class,c.customer(),c.customer()));
        return n+1>max?minutes+" 分鐘內第 "+(n+1)+" 筆訂單（上限 "+max+"）":null;
    }
    private String newAccount(JsonNode p,Candidate c){
        int days=p.get("accountAgeDays").asInt();long min=p.get("minTotalTwd").asLong();
        if(c.totalTwd()<min)return null;
        Boolean young=db.queryForObject("SELECT created_at>=CURRENT_TIMESTAMP(6)-INTERVAL "+days+" DAY FROM customer WHERE id=?",Boolean.class,c.customer());
        return Boolean.TRUE.equals(young)?"註冊未滿 "+days+" 天且金額 "+c.totalTwd()+" ≥ "+min:null;
    }
    private String sharedAddress(JsonNode p,Candidate c){
        if(c.address()==null)return null;
        int max=p.get("maxCustomers").asInt(),days=p.get("windowDays").asInt();String key=addressKey(c.address());
        // Stock and preorder address snapshots together, distinct customers, normalized like addressKey().
        String norm="LOWER(REPLACE(REPLACE(CONCAT(a.postal_code,a.city,a.district,a.street),' ',''),'\u3000',''))";
        long others=num(db.queryForObject("SELECT COUNT(DISTINCT a.customer_id) FROM ("
            +"SELECT customer_id,postal_code,city,district,street FROM customer_order WHERE created_at>=CURRENT_TIMESTAMP(6)-INTERVAL "+days+" DAY AND customer_id<>?"
            +" UNION ALL SELECT customer_id,JSON_UNQUOTE(JSON_EXTRACT(shipping,'$.postalCode')),JSON_UNQUOTE(JSON_EXTRACT(shipping,'$.city')),JSON_UNQUOTE(JSON_EXTRACT(shipping,'$.district')),JSON_UNQUOTE(JSON_EXTRACT(shipping,'$.street')) FROM preorder_order WHERE created_at>=CURRENT_TIMESTAMP(6)-INTERVAL "+days+" DAY AND customer_id<>?"
            +") a WHERE "+norm+"=?",Long.class,c.customer(),c.customer(),key));
        return others+1>max?"同一收件地址 "+days+" 天內有 "+(others+1)+" 位顧客（上限 "+max+"）":null;
    }
    static String addressKey(Address a){return (Objects.toString(a.postalCode(),"")+Objects.toString(a.city(),"")+Objects.toString(a.district(),"")+Objects.toString(a.street(),"")).replace(" ","").replace("　","").toLowerCase(Locale.ROOT);}

    // ---------------------------------------------------------------- rule params
    /** Validates params against the type schema; returns a normalized object. Unknown keys rejected. */
    static Map<String,Object> params(String type,Map<String,Object> in){
        if(in==null)throw fail(400,"請提供規則參數");
        var allowed=switch(type){
            case "PRODUCT_LIMIT"->Set.of("productId","maxPerOrder","maxPerCustomer","windowDays");
            case "ORDER_VELOCITY"->Set.of("maxOrders","windowMinutes");
            case "NEW_ACCOUNT_HIGH_VALUE"->Set.of("accountAgeDays","minTotalTwd");
            case "SHARED_ADDRESS"->Set.of("maxCustomers","windowDays");
            default->throw fail(400,"不支援的規則類型");
        };
        for(String k:in.keySet())if(!allowed.contains(k))throw fail(400,"不支援的規則參數："+k);
        var out=new LinkedHashMap<String,Object>();
        switch(type){
            case "PRODUCT_LIMIT"->{
                Object id=in.get("productId");if(!(id instanceof String s)||!s.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"))throw fail(400,"商品編號不正確");out.put("productId",s);
                Integer order=optInt(in,"maxPerOrder",1,1000),customer=optInt(in,"maxPerCustomer",1,10000),days=optInt(in,"windowDays",1,3650);
                if(order==null&&customer==null)throw fail(400,"至少設定每單或每人上限");if(days!=null&&customer==null)throw fail(400,"期間只適用於每人上限");
                if(order!=null)out.put("maxPerOrder",order);if(customer!=null)out.put("maxPerCustomer",customer);if(days!=null)out.put("windowDays",days);
            }
            case "ORDER_VELOCITY"->{out.put("maxOrders",reqInt(in,"maxOrders",1,1000));out.put("windowMinutes",reqInt(in,"windowMinutes",1,10080));}
            case "NEW_ACCOUNT_HIGH_VALUE"->{out.put("accountAgeDays",reqInt(in,"accountAgeDays",1,3650));out.put("minTotalTwd",reqInt(in,"minTotalTwd",1,100_000_000));}
            case "SHARED_ADDRESS"->{out.put("maxCustomers",reqInt(in,"maxCustomers",1,1000));out.put("windowDays",reqInt(in,"windowDays",1,3650));}
        }
        return out;
    }
    private static Integer optInt(Map<String,Object> in,String k,int min,int max){return in.get(k)==null?null:reqInt(in,k,min,max);}
    private static int reqInt(Map<String,Object> in,String k,int min,int max){
        Object v=in.get(k);if(!(v instanceof Integer||v instanceof Long||v instanceof Short))throw fail(400,"參數 "+k+" 需為整數");
        long n=((Number)v).longValue();if(n<min||n>max)throw fail(400,"參數 "+k+" 需介於 "+min+"–"+max);return (int)n;
    }

    // ---------------------------------------------------------------- staff API
    @Transactional(isolation=Isolation.READ_COMMITTED) public List<Rule> rules(CustomUserDetails actor){support.authorize(actor,"risk.read");return db.query("SELECT * FROM risk_rule ORDER BY created_at DESC,id",(r,n)->rule(r));}
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Rule create(RuleWrite in,CustomUserDetails actor){
        support.authorize(actor,"risk.write");uuid(in.requestId());guard();
        var normalized=validate(in);String fp=support.hash("CREATE",in.type(),normalized,in.action(),in.publicMessage().strip(),in.enabled()==null||in.enabled());
        String prior=replay(in.requestId(),actor.getId(),"RULE","CREATE",fp);if(prior!=null)return rule(prior);
        String id=UUID.randomUUID().toString();
        db.update("INSERT INTO risk_rule(id,type,params,action,public_message,enabled,created_by) VALUES(?,?,?,?,?,?,?)",id,in.type(),support.encode(normalized),in.action(),in.publicMessage().strip(),in.enabled()==null||in.enabled(),actor.getId());
        command(in.requestId(),actor.getId(),"RULE",id,"CREATE",0,1,fp,null);return rule(id);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Rule update(String id,RuleWrite in,CustomUserDetails actor){
        support.authorize(actor,"risk.write.update");uuid(id);uuid(in.requestId());guard();
        if(in.expectedVersion()==null)throw fail(400,"請提供版本");
        var normalized=validate(in);String fp=support.hash("UPDATE",id,in.expectedVersion(),in.type(),normalized,in.action(),in.publicMessage().strip(),in.enabled()==null||in.enabled());
        String prior=replay(in.requestId(),actor.getId(),"RULE","UPDATE",fp);if(prior!=null)return rule(prior);
        var rows=db.queryForList("SELECT * FROM risk_rule WHERE id=? FOR UPDATE",id);if(rows.isEmpty())throw fail(404,"找不到規則");
        var r=rows.get(0);if(!r.get("type").equals(in.type()))throw fail(409,"規則類型不可變更，請新增規則");FinanceSupport.version(r,in.expectedVersion());
        db.update("UPDATE risk_rule SET params=?,action=?,public_message=?,enabled=?,version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE id=?",support.encode(normalized),in.action(),in.publicMessage().strip(),in.enabled()==null||in.enabled(),id);
        command(in.requestId(),actor.getId(),"RULE",id,"UPDATE",in.expectedVersion(),in.expectedVersion()+1,fp,null);return rule(id);
    }
    private Map<String,Object> validate(RuleWrite in){
        if(in.type()==null||!TYPES.contains(in.type()))throw fail(400,"不支援的規則類型");
        if(!"BLOCK".equals(in.action())&&!"REVIEW".equals(in.action()))throw fail(400,"處置需為 BLOCK 或 REVIEW");
        if(in.publicMessage()==null||in.publicMessage().isBlank()||in.publicMessage().strip().length()>200)throw fail(400,"請提供 1–200 字的顧客可見訊息");
        var p=params(in.type(),in.params());
        if(in.type().equals("PRODUCT_LIMIT")&&db.queryForList("SELECT id FROM catalog_product WHERE id=?",p.get("productId")).isEmpty())throw fail(404,"找不到商品");
        return p;
    }
    private void guard(){db.queryForList("SELECT id FROM risk_rule_guard WHERE id=1 FOR UPDATE");}

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Page<Event> events(String status,int page,int pageSize,CustomUserDetails actor){
        support.authorize(actor,"risk.read.events");
        if(page<1||page>100000||pageSize<1||pageSize>50)throw fail(400,"分頁範圍不正確");
        if(status!=null&&!Set.of("OPEN","APPROVED","REJECTED").contains(status))throw fail(400,"狀態不正確");
        String where=status==null?"":" WHERE e.status=?";Object[] args=status==null?new Object[0]:new Object[]{status};
        long total=num(db.queryForObject("SELECT COUNT(*) FROM risk_event e"+where,Long.class,args));
        var list=new ArrayList<Object>(Arrays.asList(args));list.add(pageSize);list.add((page-1)*pageSize);
        return new Page<>(db.query("SELECT e.*,r.type rule_type FROM risk_event e JOIN risk_rule r ON r.id=e.rule_id"+where+" ORDER BY e.created_at DESC,e.id LIMIT ? OFFSET ?",(r,n)->event(r),list.toArray()),page,pageSize,total);
    }
    /** approve: release the payment hold. reject: cancel the order through its normal close path, then close the event. */
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Event review(String id,String action,Review in,CustomUserDetails actor){
        support.authorize(actor,"risk.review");uuid(id);uuid(in.requestId());
        if(!action.equals("APPROVE")&&!action.equals("REJECT"))throw fail(404,"找不到操作");
        if(in.expectedVersion()==null)throw fail(400,"請提供版本");String note=in.note()==null?null:in.note().strip();
        if(note!=null&&note.length()>2000)throw fail(400,"備註最多 2000 字");
        String fp=support.hash(action,id,in.expectedVersion(),note);
        String prior=replay(in.requestId(),actor.getId(),"EVENT",action,fp);if(prior!=null)return event(prior);
        var ref=db.queryForList("SELECT customer_id,order_kind,order_id FROM risk_event WHERE id=?",id);if(ref.isEmpty())throw fail(404,"找不到風險事件");
        String customer=(String)ref.get(0).get("customer_id"),kind=(String)ref.get(0).get("order_kind"),order=(String)ref.get(0).get("order_id");
        // Customer lock first (same as order placement/cancel), then the event row.
        support.customer(customer);
        var rows=db.queryForList("SELECT * FROM risk_event WHERE id=? FOR UPDATE",id);var r=rows.get(0);
        if(!"OPEN".equals(r.get("status")))throw fail(409,"風險事件已處理，請重新核對");FinanceSupport.version(r,in.expectedVersion());
        if(action.equals("REJECT"))cancelOrder(customer,kind,order,in.requestId());
        db.update("UPDATE risk_event SET status=?,reviewed_by=?,reviewed_at=CURRENT_TIMESTAMP(6),review_note=?,version=version+1 WHERE id=?",action.equals("APPROVE")?"APPROVED":"REJECTED",actor.getId(),note,id);
        // A rejected order is closed; sibling OPEN events for the same order are closed with it.
        if(action.equals("REJECT"))db.update("UPDATE risk_event SET status='REJECTED',reviewed_by=?,reviewed_at=CURRENT_TIMESTAMP(6),review_note=?,version=version+1 WHERE order_kind=? AND order_id=? AND status='OPEN'",actor.getId(),note,kind,order);
        command(in.requestId(),actor.getId(),"EVENT",id,action,in.expectedVersion(),in.expectedVersion()+1,fp,note);return event(id);
    }
    private void cancelOrder(String customer,String kind,String order,String requestId){
        if(kind.equals("STOCK")){
            var o=db.queryForList("SELECT status,version FROM customer_order WHERE id=? AND customer_id=? FOR UPDATE",order,customer);
            if(o.isEmpty())throw fail(404,"找不到訂單");
            if(!"PENDING_PAYMENT".equals(o.get(0).get("status")))return; // already closed (expired/cancelled); paid is impossible while held
            stockOrders.cancel(customer,order,new dev.jackteng.figura.dto.OrderPayloads.Cancel(((Number)o.get(0).get("version")).intValue()));
        } else preorders.cancelBySystem(customer,order,requestId);
    }

    private String replay(String request,int actor,String type,String action,String fp){
        var rows=db.queryForList("SELECT * FROM risk_command WHERE request_id=?",request);if(rows.isEmpty())return null;var r=rows.get(0);
        if(FinanceSupport.num(r.get("actor_id"))!=actor||!type.equals(r.get("target_type"))||!action.equals(r.get("action"))||!fp.equals(r.get("fingerprint")))throw fail(409,"操作編號已用於不同內容");
        return (String)r.get("target_id");
    }
    private void command(String request,int actor,String type,String target,String action,int before,int after,String fp,String note){
        try{db.update("INSERT INTO risk_command(request_id,actor_id,target_type,target_id,action,before_version,after_version,fingerprint,note) VALUES(?,?,?,?,?,?,?,?,?)",request,actor,type,target,action,before,after,fp,note);}
        catch(org.springframework.dao.DuplicateKeyException e){throw fail(409,"操作編號已被使用，請以原操作核對");}
    }
    private Rule rule(String id){return db.query("SELECT * FROM risk_rule WHERE id=?",(r,n)->rule(r),id).get(0);}
    private Rule rule(java.sql.ResultSet r)throws java.sql.SQLException{
        try{return new Rule(r.getString("id"),r.getString("type"),json.readTree(r.getString("params")),r.getString("action"),r.getString("public_message"),r.getBoolean("enabled"),r.getInt("version"),r.getTimestamp("created_at").toLocalDateTime(),r.getTimestamp("updated_at").toLocalDateTime());}
        catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException(e);}
    }
    private Event event(String id){return db.query("SELECT e.*,r.type rule_type FROM risk_event e JOIN risk_rule r ON r.id=e.rule_id WHERE e.id=?",(r,n)->event(r),id).get(0);}
    private Event event(java.sql.ResultSet r)throws java.sql.SQLException{
        var reviewed=r.getTimestamp("reviewed_at");int by=r.getInt("reviewed_by");Integer reviewer=r.wasNull()?null:by;
        return new Event(r.getString("id"),r.getString("rule_id"),r.getString("rule_type"),r.getString("customer_id"),r.getString("order_kind"),r.getString("order_id"),r.getString("status"),r.getString("detail"),reviewer,reviewed==null?null:reviewed.toLocalDateTime(),r.getString("review_note"),r.getInt("version"),r.getTimestamp("created_at").toLocalDateTime());
    }
    static void uuid(String v){try{if(v==null||!UUID.fromString(v).toString().equals(v))throw new IllegalArgumentException();}catch(IllegalArgumentException e){throw fail(400,"編號格式不正確");}}
    private static long num(Long v){return v==null?0:v;}
    private static String trim(String s,int n){return s.length()<=n?s:s.substring(0,n);}
}
