package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jackteng.figura.dto.ReviewPayloads.*;
import dev.jackteng.figura.mapper.FulfillmentMapper;
import dev.jackteng.figura.mapper.ImageMapper;
import dev.jackteng.figura.pojo.CustomUserDetails;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.math.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Supplier;

/** Review ownership is always supplied by the authenticated CustomerPrincipal. */
@Service
public class ReviewService {
    private final JdbcTemplate db;
    private final FulfillmentMapper staff;
    private final ImageMapper images;
    private final ImageDecoder decoder;
    private final ImageObjectStore store;
    private final ImageCleanupService cleanup;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final boolean enabled;

    public ReviewService(JdbcTemplate db,FulfillmentMapper staff,ImageMapper images,ImageDecoder decoder,
                         ImageObjectStore store,ImageCleanupService cleanup,ObjectMapper json,PlatformTransactionManager manager,
                         @Value("${shop.reviews.enabled:false}") boolean enabled) {
        this.db=db;this.staff=staff;this.images=images;this.decoder=decoder;this.store=store;this.cleanup=cleanup;this.json=json;this.enabled=enabled;
        tx=new TransactionTemplate(manager);tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
    }
    static ResponseStatusException fail(int status,String message) { return new ResponseStatusException(HttpStatus.valueOf(status),message); }
    private void gate() { if(!enabled)throw fail(404,"評價功能尚未啟用"); }
    private void customer(String id) { if(db.queryForList("SELECT id FROM customer WHERE id=? AND enabled=TRUE FOR UPDATE",id).isEmpty())throw fail(401,"顧客登入狀態無效"); }
    private Map<String,Object> one(String sql,Object...args) {var rows=db.queryForList(sql,args);if(rows.isEmpty())throw fail(404,"找不到評價或商品");return rows.get(0);}
    private Map<String,Object> review(String id,boolean lock) {return one("SELECT * FROM product_review WHERE id=?"+(lock?" FOR UPDATE":""),id);}
    private static int n(Map<String,Object> r,String key) {return ((Number)r.get(key)).intValue();}
    private void version(Map<String,Object> r,int version) {if(n(r,"version")!=version)throw fail(409,"評價已被修改，請重新讀取");}
    private String fingerprint(Object... parts) {try{return ImageDecoder.sha(json.writeValueAsString(parts).getBytes(StandardCharsets.UTF_8));}catch(Exception e){throw new IllegalStateException(e);}}
    private <T> T mutate(Supplier<T> action) {try{return tx.execute(s->action.get());}catch(DuplicateKeyException e){throw fail(409,"操作編號或評價已存在，請重新核對");}}

    public record Applied(String id,String status,int version,boolean replayed) {}
    private Applied applied(Map<String,Object> r,boolean replayed) {return new Applied((String)r.get("id"),(String)r.get("status"),n(r,"version"),replayed);}
    private Applied replay(String customer,String request,String fp) {
        var rows=db.queryForList("SELECT fingerprint,review_id FROM review_command WHERE customer_id=? AND request_id=?",customer,request);
        if(rows.isEmpty())return null;var r=rows.get(0);if(!fp.equals(r.get("fingerprint")))throw fail(409,"操作編號已用於不同內容");
        return applied(review((String)r.get("review_id"),false),true);
    }
    private Applied done(String customer,String request,String fp,String id) {
        db.update("INSERT INTO review_command(customer_id,request_id,fingerprint,review_id) VALUES(?,?,?,?)",customer,request,fp,id);
        return applied(review(id,false),false);
    }
    private void owned(Map<String,Object> r,String owner) {if(!owner.equals(r.get("customer_id")))throw fail(404,"找不到評價");if("DELETED".equals(r.get("status")))throw fail(409,"評價已刪除，不能復原");}
    private Map<String,Object> product(String id) {return one("SELECT id,status,content_origin FROM catalog_product WHERE id=? FOR SHARE",id);}
    private void eligible(String customer,String product,Map<String,Object> p) {
        if("AI_CONCEPT".equals(p.get("content_origin")))throw fail(409,"概念展示商品不開放評價");
        if(!"PUBLISHED".equals(p.get("status")))throw fail(409,"商品尚未上架");
        long count=db.queryForObject("""
            SELECT (SELECT COUNT(*) FROM customer_order o JOIN customer_order_line l ON l.order_id=o.id
             WHERE o.customer_id=? AND l.product_id=? AND o.status='PAID' AND o.fulfillment_status IN ('SHIPPED','DELIVERED'))
             +(SELECT COUNT(*) FROM preorder_order o JOIN preorder_batch b ON b.id=o.batch_id
             WHERE o.customer_id=? AND b.product_id=? AND o.status='PAID' AND o.fulfillment_status IN ('SHIPPED','DELIVERED'))
            """,Long.class,customer,product,customer,product);
        if(count==0)throw fail(409,"需有已出貨且未全額退款的本人訂單才能評價");
    }
    public Applied write(String customer,String product,Write in) {
        gate();String title=in.title().trim(),body=in.body().trim();if(body.length()<10)throw fail(400,"評價內文至少十字");
        String fp=fingerprint("WRITE",product,in.expectedVersion(),in.rating(),title,body);
        return mutate(()->{
            customer(customer);var prior=replay(customer,in.requestId(),fp);if(prior!=null)return prior;
            var p=product(product);eligible(customer,product,p);
            var rows=db.queryForList("SELECT * FROM product_review WHERE customer_id=? AND product_id=? FOR UPDATE",customer,product);
            String id;
            if(rows.isEmpty()) {
                if(in.expectedVersion()!=0)throw fail(409,"新增評價版本必須為 0");id=UUID.randomUUID().toString();
                db.update("INSERT INTO product_review(id,product_id,customer_id,rating,title,body) VALUES(?,?,?,?,?,?)",id,product,customer,in.rating(),title,body);
            } else {
                var r=rows.get(0);owned(r,customer);version(r,in.expectedVersion());id=(String)r.get("id");
                db.update("UPDATE product_review SET rating=?,title=?,body=?,status='PENDING',version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE id=?",in.rating(),title,body,id);
            }
            return done(customer,in.requestId(),fp,id);
        });
    }
    /** Resolve product without a lock, then acquire customer -> product FOR SHARE -> review. Product identity is immutable. */
    private Map<String,Object> lockOwned(String customer,String id,int version,boolean purchaseRequired) {
        var hint=review(id,false);var p=product((String)hint.get("product_id"));var r=review(id,true);owned(r,customer);version(r,version);
        if(purchaseRequired)eligible(customer,(String)r.get("product_id"),p);return r;
    }
    private void removeImages(String id) {
        for(var r:db.queryForList("SELECT object_key FROM product_review_image WHERE review_id=? ORDER BY position",id))images.queue((String)r.get("object_key"));
        db.update("DELETE FROM product_review_image WHERE review_id=?",id);
    }
    public Applied delete(String customer,String id,Command in) {
        gate();String fp=fingerprint("DELETE",id,in.expectedVersion());return mutate(()->{
            customer(customer);var prior=replay(customer,in.requestId(),fp);if(prior!=null)return prior;
            lockOwned(customer,id,in.expectedVersion(),false);removeImages(id);
            db.update("UPDATE product_review SET status='DELETED',title='',body='',reply_body=NULL,reply_by=NULL,reply_at=NULL,deleted_at=CURRENT_TIMESTAMP(6),updated_at=CURRENT_TIMESTAMP(6),version=version+1 WHERE id=?",id);
            return done(customer,in.requestId(),fp,id);
        });
    }
    public Applied upload(String customer,String id,Command in,MultipartFile file) {
        gate();var decoded=decoder.decode(file);String fp=fingerprint("IMAGE",id,in.expectedVersion(),decoded.sourceSha());
        return mutate(()->{
            customer(customer);var prior=replay(customer,in.requestId(),fp);if(prior!=null)return prior;
            lockOwned(customer,id,in.expectedVersion(),true);
            var used=db.queryForList("SELECT position FROM product_review_image WHERE review_id=?",Integer.class,id);
            int position=0;while(used.contains(position))position++;if(position>=3)throw fail(409,"每則評價最多三張圖片");
            String key="reviews/"+id+"/"+UUID.randomUUID()+(decoded.type().equals("image/png")?".png":".jpg");
            cleanup.reserve(key);if(images.lockQueue(key)==null)throw fail(409,"圖片上傳保留已逾時，請重試");
            try{store.put(key,decoded.bytes(),decoded.type());}catch(RuntimeException e){throw fail(503,"圖片儲存暫時無法使用，請重試同一操作");}
            db.update("INSERT INTO product_review_image(review_id,position,object_key,width,height,sha256,content_type,size_bytes) VALUES(?,?,?,?,?,?,?,?)",id,position,key,decoded.width(),decoded.height(),decoded.sha(),decoded.type(),decoded.bytes().length);
            images.unqueue(key);bumpPending(id);return done(customer,in.requestId(),fp,id);
        });
    }
    public Applied deleteImage(String customer,String id,int position,Command in) {
        gate();String fp=fingerprint("DELETE_IMAGE",id,position,in.expectedVersion());return mutate(()->{
            customer(customer);var prior=replay(customer,in.requestId(),fp);if(prior!=null)return prior;
            lockOwned(customer,id,in.expectedVersion(),false);
            var image=one("SELECT object_key FROM product_review_image WHERE review_id=? AND position=?",id,position);images.queue((String)image.get("object_key"));
            db.update("DELETE FROM product_review_image WHERE review_id=? AND position=?",id,position);bumpPending(id);return done(customer,in.requestId(),fp,id);
        });
    }
    private void bumpPending(String id) {db.update("UPDATE product_review SET status='PENDING',version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE id=?",id);}
    private void approved(Map<String,Object> r) {if(!"APPROVED".equals(r.get("status")))throw fail(409,"評價尚未公開");}
    public Applied vote(String customer,String id,Vote in) {
        gate();String fp=fingerprint("VOTE",id,in.expectedVersion(),in.helpful());return mutate(()->{
            customer(customer);var prior=replay(customer,in.requestId(),fp);if(prior!=null)return prior;
            var r=review(id,true);approved(r);version(r,in.expectedVersion());if(customer.equals(r.get("customer_id")))throw fail(409,"不能投自己的評價");
            int changed=in.helpful()?db.update("INSERT IGNORE INTO review_vote(review_id,customer_id) VALUES(?,?)",id,customer):db.update("DELETE FROM review_vote WHERE review_id=? AND customer_id=?",id,customer);
            if(changed>0)db.update("UPDATE product_review SET helpful_count=helpful_count+?,version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE id=?",in.helpful()?1:-1,id);
            return done(customer,in.requestId(),fp,id);
        });
    }
    public Applied report(String customer,String id,Report in) {
        gate();String fp=fingerprint("REPORT",id,in.expectedVersion(),in.reason(),in.note().trim());return mutate(()->{
            customer(customer);var prior=replay(customer,in.requestId(),fp);if(prior!=null)return prior;
            var r=review(id,true);approved(r);version(r,in.expectedVersion());
            db.update("INSERT INTO review_report(id,review_id,customer_id,reason,note) VALUES(?,?,?,?,?)",UUID.randomUUID().toString(),id,customer,in.reason(),in.note().trim());
            int open=n(r,"report_open_count")+1;
            db.update("UPDATE product_review SET report_open_count=?,status=?,version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE id=?",open,open>=3?"PENDING":"APPROVED",id);
            return done(customer,in.requestId(),fp,id);
        });
    }
    private Applied staffChange(CustomUserDetails actor,String id,String request,int version,String action,String code,String value,String report) {
        gate();String fp=fingerprint(action,id,version,value,report);
        return mutate(()->{
            if(actor==null||staff.lockActor(actor.getId())==null||staff.lockPermission(actor.getId(),code).isEmpty())throw fail(403,"員工或評價授權已失效");
            var r=review(id,true);var prior=db.queryForList("SELECT * FROM review_audit WHERE request_id=?",request);
            if(!prior.isEmpty()) {var a=prior.get(0);if(n(a,"actor_id")!=actor.getId()||!fp.equals(a.get("fingerprint")))throw fail(409,"操作編號已用於不同內容");return applied(r,true);}
            version(r,version);String before=(String)r.get("status"),after=before;
            if(before.equals("DELETED")&&!action.equals("HANDLE"))throw fail(409,"評價已刪除");
            switch(action) {
                case "MODERATE" -> {
                    if(!(before.equals("PENDING")&&(value.equals("APPROVED")||value.equals("REJECTED")))&&!(before.equals("APPROVED")&&value.equals("HIDDEN")))throw fail(409,"不允許此審核狀態轉換");
                    if(value.equals("APPROVED")&&n(r,"report_open_count")>=3)throw fail(409,"請先處理未結檢舉");after=value;
                    db.update("UPDATE product_review SET status=? WHERE id=?",after,id);
                }
                case "REPLY" -> db.update("UPDATE product_review SET reply_body=?,reply_by=?,reply_at=CURRENT_TIMESTAMP(6) WHERE id=?",value,actor.getId(),id);
                case "HANDLE" -> {
                    var rr=one("SELECT * FROM review_report WHERE id=? AND review_id=? FOR UPDATE",report,id);
                    if(!"OPEN".equals(rr.get("status")))throw fail(409,"檢舉已處理");
                    db.update("UPDATE review_report SET status=?,handled_by=?,handled_at=CURRENT_TIMESTAMP(6) WHERE id=?",value,actor.getId(),report);
                    if(value.equals("HIDE"))after="HIDDEN";
                    db.update("UPDATE product_review SET report_open_count=report_open_count-1,status=? WHERE id=?",after,id);
                }
                default -> throw new IllegalArgumentException(action);
            }
            db.update("UPDATE product_review SET version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE id=?",id);
            db.update("INSERT INTO review_audit(request_id,review_id,actor_id,action,fingerprint,before_status,after_status,before_version,after_version) VALUES(?,?,?,?,?,?,?,?,?)",request,id,actor.getId(),action,fp,before,after,version,version+1);
            return applied(review(id,false),false);
        });
    }
    public Applied moderate(String id,Moderate in,CustomUserDetails actor) {return staffChange(actor,id,in.requestId(),in.expectedVersion(),"MODERATE","reviews.moderate",in.status(),null);}
    public Applied reply(String id,Reply in,CustomUserDetails actor) {if(in.body().isBlank())throw fail(400,"回覆不得空白");return staffChange(actor,id,in.requestId(),in.expectedVersion(),"REPLY","reviews.reply",in.body().trim(),null);}
    public Applied handle(String id,String report,Handle in,CustomUserDetails actor) {return staffChange(actor,id,in.requestId(),in.expectedVersion(),"HANDLE","reviews.reports",in.action(),report);}

    public record Image(int position,int width,int height,String url) {}
    public record PublicReview(String id,int rating,String title,String body,String displayName,boolean purchased,
                               boolean isDemo,String demoLabel,int helpfulCount,String replyLabel,String replyBody,Object replyAt,List<Image> images,int version) {}
    public static String mask(String name) {
        if(name==null||name.isBlank())return "*";int count=name.codePointCount(0,name.length());return new String(Character.toChars(name.codePointAt(0)))+"*".repeat(Math.min(3,count-1));
    }
    private List<Image> imageViews(String id) {return imageViews(id,false);}
    /** Owner image URLs stay in the caller's realm: Cookie (/api/customer) or Bearer (/api/mobile/customer). */
    static String ownerBase() {
        var attrs=org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        boolean mobile=attrs instanceof org.springframework.web.context.request.ServletRequestAttributes s&&s.getRequest().getServletPath().startsWith("/api/mobile/");
        return mobile?"/api/mobile/customer/reviews/":"/api/customer/reviews/";
    }
    private List<Image> imageViews(String id,boolean owner) {return db.query("SELECT position,width,height FROM product_review_image WHERE review_id=? ORDER BY position",(rs,i)->new Image(rs.getInt(1),rs.getInt(2),rs.getInt(3),(owner?ownerBase():"/api/catalog/reviews/")+id+"/images/"+rs.getInt(1)),id);}
    private PublicReview publicView(Map<String,Object> r) {
        String id=(String)r.get("id");Object demoValue=r.get("is_demo");boolean demo=Boolean.TRUE.equals(demoValue)||(demoValue instanceof Number value&&value.intValue()!=0);
        return new PublicReview(id,n(r,"rating"),(String)r.get("title"),(String)r.get("body"),mask((String)r.get("display_name")),true,demo,demo?"示範評價（虛構）":null,n(r,"helpful_count"),r.get("reply_body")==null?null:"商家回覆",(String)r.get("reply_body"),r.get("reply_at"),imageViews(id),n(r,"version"));
    }
    @Transactional(readOnly=true) public List<PublicReview> publicList(String product,int page) {
        if(page<1||page>10000)throw fail(400,"分頁範圍不正確");if(!enabled)return List.of();
        return db.queryForList("SELECT r.*,c.display_name FROM product_review r JOIN customer c ON c.id=r.customer_id JOIN catalog_product p ON p.id=r.product_id WHERE r.product_id=? AND r.status='APPROVED' AND p.status='PUBLISHED' AND p.content_origin<>'AI_CONCEPT' ORDER BY r.created_at DESC,r.id LIMIT 20 OFFSET ?",product,(page-1)*20).stream().map(this::publicView).toList();
    }
    public record OwnReview(String id,String productId,int rating,String title,String body,String status,int version,List<Image> images) {}
    @Transactional(readOnly=true) public List<OwnReview> own(String customer) {
        return db.queryForList("SELECT * FROM product_review WHERE customer_id=? ORDER BY created_at DESC,id LIMIT 200",customer).stream().map(r->new OwnReview((String)r.get("id"),(String)r.get("product_id"),n(r,"rating"),(String)r.get("title"),(String)r.get("body"),(String)r.get("status"),n(r,"version"),imageViews((String)r.get("id"),true))).toList();
    }
    public record RatingSummary(BigDecimal average,Map<Integer,Long> stars,long total) {}
    public static RatingSummary summarize(Map<Integer,Long> counts) {
        long total=0,weighted=0;var stars=new LinkedHashMap<Integer,Long>();for(int i=1;i<=5;i++){long count=counts.getOrDefault(i,0L);stars.put(i,count);total+=count;weighted+=count*i;}
        return new RatingSummary(total==0?BigDecimal.ZERO.setScale(1):BigDecimal.valueOf(weighted).divide(BigDecimal.valueOf(total),1,RoundingMode.HALF_UP),Collections.unmodifiableMap(stars),total);
    }
    @Transactional(readOnly=true) public RatingSummary summary(String product) {
        if(!enabled)return summarize(Map.of());var counts=new HashMap<Integer,Long>();
        for(var r:db.queryForList("SELECT r.rating,COUNT(*) n FROM product_review r JOIN catalog_product p ON p.id=r.product_id WHERE r.product_id=? AND r.status='APPROVED' AND p.status='PUBLISHED' AND p.content_origin<>'AI_CONCEPT' GROUP BY r.rating",product))counts.put(n(r,"rating"),((Number)r.get("n")).longValue());return summarize(counts);
    }
    @Transactional(readOnly=true) public List<Map<String,Object>> staffList(String status) {
        if(status!=null&&!status.matches("PENDING|APPROVED|REJECTED|HIDDEN|DELETED"))throw fail(400,"評價狀態不正確");
        return db.queryForList("SELECT id,product_id,rating,title,body,status,is_demo,helpful_count,report_open_count,reply_body,version,created_at FROM product_review WHERE (? IS NULL OR status=?) ORDER BY updated_at DESC,id LIMIT 200",status,status);
    }
    @Transactional(readOnly=true) public List<Map<String,Object>> reports() {return db.queryForList("SELECT id,review_id,reason,note,status,created_at,handled_at FROM review_report ORDER BY status='OPEN' DESC,created_at,id LIMIT 200");}
    @Transactional(readOnly=true) public Map<String,Object> staffDetail(String id) {
        var r=one("SELECT id,product_id,rating,title,body,status,is_demo,helpful_count,report_open_count,reply_body,version,created_at FROM product_review WHERE id=?",id);
        r.put("images",db.query("SELECT position,width,height FROM product_review_image WHERE review_id=? ORDER BY position",(rs,i)->new Image(rs.getInt(1),rs.getInt(2),rs.getInt(3),"/api/admin/reviews/"+id+"/images/"+rs.getInt(1)),id));
        r.put("audit",db.queryForList("SELECT request_id,action,before_status,after_status,before_version,after_version,created_at FROM review_audit WHERE review_id=? ORDER BY created_at,request_id",id));return r;
    }
    public record Content(byte[] bytes,String type) {}
    @Transactional(readOnly=true) public Content image(String id,int position) {
        gate();var r=one("SELECT i.* FROM product_review_image i JOIN product_review r ON r.id=i.review_id JOIN catalog_product p ON p.id=r.product_id WHERE i.review_id=? AND i.position=? AND r.status='APPROVED' AND p.status='PUBLISHED' AND p.content_origin<>'AI_CONCEPT'",id,position);
        return content(r);
    }
    @Transactional(readOnly=true) public Content ownImage(String customer,String id,int position) {
        gate();return content(one("SELECT i.* FROM product_review_image i JOIN product_review r ON r.id=i.review_id WHERE i.review_id=? AND i.position=? AND r.customer_id=? AND r.status<>'DELETED'",id,position,customer));
    }
    @Transactional(readOnly=true) public Content staffImage(String id,int position) {gate();return content(one("SELECT * FROM product_review_image WHERE review_id=? AND position=?",id,position));}
    private Content content(Map<String,Object> r) {
        try {byte[] bytes=store.get((String)r.get("object_key"));if(bytes.length!=n(r,"size_bytes")||!ImageDecoder.sha(bytes).equals(r.get("sha256")))throw new IllegalStateException("Review image mismatch");return new Content(bytes,(String)r.get("content_type"));}
        catch(RuntimeException e){throw fail(503,"評價圖片暫時無法載入");}
    }
}
