package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jackteng.figura.pojo.CustomUserDetails;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import static dev.jackteng.figura.service.FinanceSupport.fail;

/**
 * Commerce V3 P11 §11.5: personal-data export, deletion requests and marketing consent.
 * Customer endpoints take the owner only from the authenticated principal.
 * Lock order: customer row → privacy rows (customer side); actor/live grant → customer → deletion row (staff side).
 */
@Service
public class PrivacyService {
    static final int EXPORT_MAX_BYTES=5*1024*1024, EXPORT_ROWS=5000;
    static final String DELETED_NAME="已刪除會員", UNUSABLE_PASSWORD="!deleted";
    /** Owner column per exported table; columns matching {@link #SECRET} are never exported. */
    static final Map<String,String> EXPORT_TABLES=new LinkedHashMap<>();
    static {
        EXPORT_TABLES.put("customer_address","customer_id");EXPORT_TABLES.put("customer_order","customer_id");EXPORT_TABLES.put("preorder_order","customer_id");
        EXPORT_TABLES.put("mock_payment","customer_id");EXPORT_TABLES.put("preorder_mock_payment","customer_id");EXPORT_TABLES.put("mock_order_return","customer_id");
        EXPORT_TABLES.put("loyalty_account","customer_id");EXPORT_TABLES.put("loyalty_entry","customer_id");EXPORT_TABLES.put("customer_tier","customer_id");
        EXPORT_TABLES.put("customer_coupon","customer_id");EXPORT_TABLES.put("customer_invoice_profile","customer_id");EXPORT_TABLES.put("product_review","customer_id");
        EXPORT_TABLES.put("customer_favorite","customer_id");EXPORT_TABLES.put("customer_product_alert","customer_id");EXPORT_TABLES.put("customer_notification_preference","customer_id");
        EXPORT_TABLES.put("customer_notification_channel","customer_id");EXPORT_TABLES.put("customer_personalization","customer_id");EXPORT_TABLES.put("customer_identity","customer_id");
        EXPORT_TABLES.put("customer_push_device","customer_id");EXPORT_TABLES.put("customer_login_device","customer_id");EXPORT_TABLES.put("customer_security_event","customer_id");
        EXPORT_TABLES.put("customer_marketing_consent","customer_id");EXPORT_TABLES.put("customer_marketing_consent_history","customer_id");
    }
    static final java.util.regex.Pattern SECRET=java.util.regex.Pattern.compile("(?i).*(password|secret|hash|token|cipher|fingerprint|request_id|subject|endpoint|actor_|key).*");

    private final JdbcTemplate db;private final ObjectMapper json;private final BCryptPasswordEncoder passwords;private final FinanceSupport support;
    private final CustomerAccountSecurityService security;private final CustomerSessionService sessions;private final TransactionTemplate tx;
    private final boolean enabled;private final int retentionYears;
    public PrivacyService(JdbcTemplate db,ObjectMapper json,BCryptPasswordEncoder passwords,FinanceSupport support,CustomerAccountSecurityService security,
                          @Lazy CustomerSessionService sessions,PlatformTransactionManager tm,
                          @Value("${shop.privacy.enabled:false}") boolean enabled,@Value("${shop.privacy.retention-years:5}") int retentionYears){
        this.db=db;this.json=json;this.passwords=passwords;this.support=support;this.security=security;this.sessions=sessions;this.tx=new TransactionTemplate(tm);
        this.enabled=enabled;this.retentionYears=Math.max(1,Math.min(20,retentionYears));
    }
    public boolean enabled(){return enabled;}
    private void gate(){if(!enabled)throw fail(404,"個資功能尚未開放");}
    private void lockCustomer(String owner){if(db.queryForList("SELECT id FROM customer WHERE id=? AND enabled=TRUE FOR UPDATE",owner).isEmpty())throw fail(401,"顧客登入狀態無效");}
    private void password(String owner,String password){
        String hash=db.queryForObject("SELECT password_hash FROM customer WHERE id=?",String.class,owner);
        if(hash==null||password==null||password.getBytes(StandardCharsets.UTF_8).length>72||!passwords.matches(password,hash))throw fail(400,"密碼不正確");
    }

    // ---------------------------------------------------------------- consent
    public record Consent(boolean marketingEmail,boolean marketingPush,int version,LocalDateTime updatedAt,List<Map<String,Object>> history) {}
    @Transactional(readOnly=true) public Consent consent(String owner){gate();return consentView(owner);}
    private Consent consentView(String owner){
        var rows=db.queryForList("SELECT * FROM customer_marketing_consent WHERE customer_id=?",owner);
        var history=db.queryForList("SELECT marketing_email AS marketingEmail,marketing_push AS marketingPush,source,version,created_at AS createdAt FROM customer_marketing_consent_history WHERE customer_id=? ORDER BY created_at DESC LIMIT 20",owner);
        if(rows.isEmpty())return new Consent(false,false,0,null,history);var r=rows.get(0);
        return new Consent(NotificationCenterService.bool(r.get("marketing_email")),NotificationCenterService.bool(r.get("marketing_push")),((Number)r.get("version")).intValue(),FinanceSupport.local(r.get("updated_at")),history);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Consent saveConsent(String owner,String requestId,boolean email,boolean push,String source){
        gate();RiskService.uuid(requestId);lockCustomer(owner);
        var prior=db.queryForList("SELECT customer_id,marketing_email,marketing_push,source FROM customer_marketing_consent_history WHERE request_id=?",requestId);
        if(!prior.isEmpty()){var p=prior.get(0);
            if(!owner.equals(p.get("customer_id"))||NotificationCenterService.bool(p.get("marketing_email"))!=email||NotificationCenterService.bool(p.get("marketing_push"))!=push||!source.equals(p.get("source")))throw fail(409,"操作編號已用於不同內容");
            return consentView(owner);}
        int next=consentView(owner).version()+1;
        db.update("INSERT INTO customer_marketing_consent(customer_id,marketing_email,marketing_push,version) VALUES(?,?,?,1) ON DUPLICATE KEY UPDATE marketing_email=VALUES(marketing_email),marketing_push=VALUES(marketing_push),version=version+1,updated_at=CURRENT_TIMESTAMP(6)",owner,email,push);
        db.update("INSERT INTO customer_marketing_consent_history(request_id,customer_id,marketing_email,marketing_push,source,version) VALUES(?,?,?,?,?,?)",requestId,owner,email,push,source,next);
        return consentView(owner);
    }
    /** PROMOTION email/push gate. Only enforced while the privacy feature is on (otherwise consent cannot be recorded). */
    public boolean marketingAllowed(String owner,String channel){
        var rows=db.queryForList("SELECT marketing_email,marketing_push FROM customer_marketing_consent WHERE customer_id=?",owner);
        // Marketing push: only to customers who recorded marketing_push=1, whether or not the privacy feature is on.
        if(channel.equals("PUSH"))return !rows.isEmpty()&&NotificationCenterService.bool(rows.get(0).get("marketing_push"));
        // A recorded choice is always honoured, even if the privacy feature is later switched off.
        // Without a record: required while the feature is on; legacy behaviour (preferences only) while it is off.
        if(rows.isEmpty())return !enabled;
        return NotificationCenterService.bool(rows.get(0).get(channel.equals("EMAIL")?"marketing_email":"marketing_push"));
    }

    // ---------------------------------------------------------------- export
    public record ExportView(String id,String status,int sizeBytes,LocalDateTime createdAt,LocalDateTime expiresAt) {}
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public ExportView export(String owner,String requestId,String pass){
        security.requirePersonal(owner);
        gate();RiskService.uuid(requestId);lockCustomer(owner);
        var prior=db.queryForList("SELECT id,customer_id FROM customer_privacy_export WHERE request_id=?",requestId);
        if(!prior.isEmpty()){if(!owner.equals(prior.get(0).get("customer_id")))throw fail(409,"操作編號已用於不同內容");return exportView((String)prior.get(0).get("id"));}
        password(owner,pass);
        Long recent=db.queryForObject("SELECT COUNT(*) FROM customer_privacy_export WHERE customer_id=? AND created_at>CURRENT_TIMESTAMP(6)-INTERVAL 1 DAY",Long.class,owner);
        if(recent!=null&&recent>0)throw fail(429,"每 24 小時只能匯出一次");
        String content=build(owner);int size=content.getBytes(StandardCharsets.UTF_8).length;
        if(size>EXPORT_MAX_BYTES)throw fail(413,"資料量超過自助匯出上限，請聯絡客服協助");
        String id=UUID.randomUUID().toString();
        db.update("INSERT INTO customer_privacy_export(id,request_id,customer_id,status,content,size_bytes,expires_at) VALUES(?,?,?,'READY',?,?,CURRENT_TIMESTAMP(6)+INTERVAL 7 DAY)",id,requestId,owner,content,size);
        security.event(owner,"PRIVACY_EXPORT",CustomerSecurityMetadata.realm(),false);
        return exportView(id);
    }
    @Transactional(readOnly=true) public List<ExportView> exports(String owner){
        security.requirePersonal(owner);
        gate();return db.query("SELECT id,CASE WHEN expires_at<=CURRENT_TIMESTAMP(6) THEN 'EXPIRED' ELSE status END status,size_bytes,created_at,expires_at FROM customer_privacy_export WHERE customer_id=? ORDER BY created_at DESC LIMIT 20",
            (r,n)->new ExportView(r.getString(1),r.getString(2),r.getInt(3),r.getTimestamp(4).toLocalDateTime(),r.getTimestamp(5).toLocalDateTime()),owner);
    }
    @Transactional(readOnly=true) public String download(String owner,String id){
        security.requirePersonal(owner);
        gate();RiskService.uuid(id);
        var rows=db.queryForList("SELECT content FROM customer_privacy_export WHERE id=? AND customer_id=? AND status='READY' AND expires_at>CURRENT_TIMESTAMP(6)",id,owner);
        if(rows.isEmpty()||rows.get(0).get("content")==null)throw fail(404,"找不到匯出檔或已過期");return (String)rows.get(0).get("content");
    }
    private ExportView exportView(String id){return db.query("SELECT id,status,size_bytes,created_at,expires_at FROM customer_privacy_export WHERE id=?",(r,n)->new ExportView(r.getString(1),r.getString(2),r.getInt(3),r.getTimestamp(4).toLocalDateTime(),r.getTimestamp(5).toLocalDateTime()),id).get(0);}
    String build(String owner){
        var out=new LinkedHashMap<String,Object>();
        out.put("format","figura-personal-data-v1");out.put("generatedAt",db.queryForObject("SELECT CURRENT_TIMESTAMP(6)",LocalDateTime.class).toString());
        out.put("note","此檔為您在 Figura 的個人資料副本。付款僅含模擬付款紀錄，不含任何卡號或金流憑證。");
        out.put("profile",clean(db.queryForList("SELECT id,display_name,email,phone,email_verified_at,created_at FROM customer WHERE id=?",owner)));
        var tables=new LinkedHashMap<String,Object>();
        var existing=new HashSet<>(db.queryForList("SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()",String.class));
        for(var e:EXPORT_TABLES.entrySet()){
            if(!existing.contains(e.getKey()))continue;
            tables.put(e.getKey(),clean(bounded("SELECT * FROM "+e.getKey()+" WHERE "+e.getValue()+"=?",owner)));
        }
        if(existing.contains("customer_order_line"))tables.put("customer_order_line",clean(bounded("SELECT l.* FROM customer_order_line l JOIN customer_order o ON o.id=l.order_id WHERE o.customer_id=?",owner)));
        // Refund summaries (safe projection: no staff identity or internal note).
        tables.put("refunds",clean(bounded("SELECT 'STOCK' AS order_kind,r.order_id,r.payment_id AS payment,r.action,r.amount_twd,r.created_at FROM mock_refund_event r JOIN customer_order o ON o.id=r.order_id WHERE o.customer_id=?",owner)));
        tables.put("preorder_refunds",clean(bounded("SELECT 'PREORDER' AS order_kind,r.order_id,r.payment_id AS payment,r.action,r.amount_twd,r.created_at FROM preorder_refund_event r JOIN preorder_order o ON o.id=r.order_id WHERE o.customer_id=?",owner)));
        out.put("data",tables);
        try{return json.writerWithDefaultPrettyPrinter().writeValueAsString(out);}catch(Exception e){throw new IllegalStateException("Export encoding failed");}
    }
    /** Reads at most EXPORT_ROWS rows; more than that is refused instead of silently returning a partial copy. */
    private List<Map<String,Object>> bounded(String sql,String owner){
        var rows=db.queryForList(sql+" LIMIT "+(EXPORT_ROWS+1),owner);
        if(rows.size()>EXPORT_ROWS)throw fail(413,"資料量超過自助匯出上限，請聯絡客服協助");
        return rows;
    }
    static List<Map<String,Object>> clean(List<Map<String,Object>> rows){
        var result=new ArrayList<Map<String,Object>>();
        for(var r:rows){var m=new LinkedHashMap<String,Object>();
            for(var e:r.entrySet()){if(SECRET.matcher(e.getKey()).matches())continue;Object v=e.getValue();
                if(v instanceof java.sql.Timestamp t)v=t.toLocalDateTime().toString();else if(v instanceof java.time.temporal.TemporalAccessor)v=v.toString();else if(v instanceof byte[])continue;
                m.put(e.getKey(),v);}
            result.add(m);}
        return result;
    }
    /** Drops export contents after expiry; request rows remain as history. */
    @Scheduled(fixedDelayString="${shop.privacy.export-cleanup-ms:3600000}",initialDelayString="${shop.privacy.export-cleanup-initial-ms:600000}")
    public void expireExports(){
        // Always (independent of the privacy and push flags): devices disabled by older versions still holding an
        // encrypted endpoint lose it, a bounded batch per run.
        db.update(NotificationCenterService.SCRUB_DISABLED,500);
        if(enabled)db.update("UPDATE customer_privacy_export SET status='EXPIRED',content=NULL WHERE status='READY' AND expires_at<=CURRENT_TIMESTAMP(6)");}

    // ---------------------------------------------------------------- deletion (customer)
    public record Deletion(String id,String status,String reason,LocalDateTime coolingUntil,LocalDate retentionUntil,String reviewNote,LocalDateTime reviewedAt,LocalDateTime executedAt,int version,LocalDateTime createdAt,List<String> blockers) {}
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Deletion requestDeletion(String owner,String requestId,String pass,String reason){
        security.requirePersonal(owner);
        gate();RiskService.uuid(requestId);lockCustomer(owner);
        String r=reason==null||reason.isBlank()?null:reason.strip();if(r!=null&&r.length()>500)throw fail(400,"原因最多 500 字");
        var prior=db.queryForList("SELECT id,customer_id,reason FROM customer_deletion_request WHERE request_id=?",requestId);
        if(!prior.isEmpty()){if(!owner.equals(prior.get(0).get("customer_id"))||!Objects.equals(r,prior.get(0).get("reason")))throw fail(409,"操作編號已用於不同內容");return deletion((String)prior.get(0).get("id"));}
        password(owner,pass);
        if(!db.queryForList("SELECT id FROM customer_deletion_request WHERE open_customer_id=?",owner).isEmpty())throw fail(409,"已有處理中的刪除申請");
        String id=UUID.randomUUID().toString();
        db.update("INSERT INTO customer_deletion_request(id,request_id,customer_id,status,reason,cooling_until) VALUES(?,?,?,'REQUESTED',?,CURRENT_TIMESTAMP(6)+INTERVAL 7 DAY)",id,requestId,owner,r);
        security.event(owner,"DELETION_REQUESTED",CustomerSecurityMetadata.realm(),true);
        return deletion(id);
    }
    @Transactional(readOnly=true) public List<Deletion> deletions(String owner){
        security.requirePersonal(owner);
        gate();return db.queryForList("SELECT id FROM customer_deletion_request WHERE customer_id=? ORDER BY created_at DESC LIMIT 20",String.class,owner).stream().map(this::deletion).toList();}
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Deletion cancelDeletion(String owner,String id,String requestId){
        security.requirePersonal(owner);
        gate();RiskService.uuid(id);RiskService.uuid(requestId);lockCustomer(owner);
        var prior=db.queryForList("SELECT e.deletion_id,e.action,r.customer_id FROM privacy_event e JOIN customer_deletion_request r ON r.id=e.deletion_id WHERE e.request_id=?",requestId);
        // A replay is answered only for the owner of the original request.
        if(!prior.isEmpty()){if(!id.equals(prior.get(0).get("deletion_id"))||!"CANCEL".equals(prior.get(0).get("action"))||!owner.equals(prior.get(0).get("customer_id")))throw fail(409,"操作編號已用於不同內容");return deletion(id);}
        var rows=db.queryForList("SELECT * FROM customer_deletion_request WHERE id=? AND customer_id=? FOR UPDATE",id,owner);if(rows.isEmpty())throw fail(404,"找不到刪除申請");var r=rows.get(0);
        if(!Set.of("REQUESTED","APPROVED").contains((String)r.get("status")))throw fail(409,"申請已結束，無法取消");
        if(!FinanceSupport.local(r.get("cooling_until")).isAfter(now()))throw fail(409,"冷靜期已結束，請聯絡客服");
        int v=((Number)r.get("version")).intValue();
        db.update("UPDATE customer_deletion_request SET status='CANCELLED',version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE id=?",id);
        db.update("INSERT INTO privacy_event(request_id,actor_id,deletion_id,action,before_version,after_version,fingerprint) VALUES(?,NULL,?,'CANCEL',?,?,?)",requestId,id,v,v+1,support.hash("CANCEL",id));
        security.event(owner,"DELETION_CANCELLED",CustomerSecurityMetadata.realm(),true);return deletion(id);
    }

    // ---------------------------------------------------------------- deletion (staff)
    public record DeletionAdmin(Deletion request,String customerId,String customerName) {}
    public record Page<T>(List<T> items,int page,int pageSize,long total) {}
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Page<DeletionAdmin> adminList(String status,int page,int pageSize,CustomUserDetails actor){
        gate();support.authorize(actor,"privacy.read");
        if(page<1||page>100000||pageSize<1||pageSize>50)throw fail(400,"分頁範圍不正確");
        if(status!=null&&!Set.of("REQUESTED","CANCELLED","APPROVED","REJECTED","EXECUTED").contains(status))throw fail(400,"狀態不正確");
        String where=status==null?"":" WHERE status=?";Object[] a=status==null?new Object[0]:new Object[]{status};
        long total=db.queryForObject("SELECT COUNT(*) FROM customer_deletion_request"+where,Long.class,a);
        var args=new ArrayList<Object>(Arrays.asList(a));args.add(pageSize);args.add((page-1)*pageSize);
        var ids=db.queryForList("SELECT id FROM customer_deletion_request"+where+" ORDER BY created_at DESC,id LIMIT ? OFFSET ?",String.class,args.toArray());
        return new Page<>(ids.stream().map(this::admin).toList(),page,pageSize,total);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED) public DeletionAdmin adminDetail(String id,CustomUserDetails actor){gate();support.authorize(actor,"privacy.read.detail");RiskService.uuid(id);return admin(id);}
    public record Review(String requestId,Integer expectedVersion,String note,Boolean confirm) {}
    /** approve / reject / execute. Execute is irreversible and needs confirm=true. */
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public DeletionAdmin review(String id,String action,Review in,CustomUserDetails actor){
        gate();support.authorize(actor,"privacy.review");RiskService.uuid(id);RiskService.uuid(in.requestId());
        String act=switch(action){case "approve"->"APPROVE";case "reject"->"REJECT";case "execute"->"EXECUTE";default->throw fail(404,"找不到操作");};
        if(in.expectedVersion()==null)throw fail(400,"請提供版本");String note=in.note()==null||in.note().isBlank()?null:in.note().strip();
        if(note!=null&&note.length()>2000)throw fail(400,"備註最多 2000 字");
        if(act.equals("REJECT")&&note==null)throw fail(400,"駁回需填寫原因");
        if(act.equals("EXECUTE")&&!Boolean.TRUE.equals(in.confirm()))throw fail(400,"執行刪除不可復原，請確認後再送出");
        String fp=support.hash(act,id,in.expectedVersion(),note);
        var prior=db.queryForList("SELECT actor_id,deletion_id,action,fingerprint FROM privacy_event WHERE request_id=?",in.requestId());
        if(!prior.isEmpty()){var p=prior.get(0);
            if(p.get("actor_id")==null||((Number)p.get("actor_id")).intValue()!=actor.getId()||!id.equals(p.get("deletion_id"))||!act.equals(p.get("action"))||!fp.equals(p.get("fingerprint")))throw fail(409,"操作編號已用於不同內容");
            return admin(id);}
        var ref=db.queryForList("SELECT customer_id FROM customer_deletion_request WHERE id=?",id);if(ref.isEmpty())throw fail(404,"找不到刪除申請");
        String customer=(String)ref.get(0).get("customer_id");support.customer(customer);
        if (act.equals("EXECUTE") || act.equals("APPROVE")) security.requirePersonal(customer);
        var r=db.queryForList("SELECT * FROM customer_deletion_request WHERE id=? FOR UPDATE",id).get(0);FinanceSupport.version(r,in.expectedVersion());
        String status=(String)r.get("status");int v=((Number)r.get("version")).intValue();
        switch(act){
            case "APPROVE"->{if(!status.equals("REQUESTED"))throw fail(409,"只有待審核的申請可核准");
                db.update("UPDATE customer_deletion_request SET status='APPROVED',reviewed_by=?,reviewed_at=CURRENT_TIMESTAMP(6),review_note=?,version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE id=?",actor.getId(),note,id);}
            case "REJECT"->{if(!status.equals("REQUESTED")&&!status.equals("APPROVED"))throw fail(409,"申請已結束");
                db.update("UPDATE customer_deletion_request SET status='REJECTED',reviewed_by=?,reviewed_at=CURRENT_TIMESTAMP(6),review_note=?,version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE id=?",actor.getId(),note,id);}
            case "EXECUTE"->{if(!status.equals("APPROVED"))throw fail(409,"申請需先核准");
                if(FinanceSupport.local(r.get("cooling_until")).isAfter(now()))throw fail(409,"冷靜期尚未結束");
                var blockers=blockers(customer);if(!blockers.isEmpty())throw fail(409,"尚有未結案項目："+String.join("、",blockers));
                LocalDate until=LocalDate.now(FinanceSupport.TAIPEI).plusYears(retentionYears);
                anonymize(customer,until);
                db.update("UPDATE customer_deletion_request SET status='EXECUTED',executed_by=?,executed_at=CURRENT_TIMESTAMP(6),retention_until=?,reason=NULL,version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE id=?",actor.getId(),until,id);
                afterCommit(()->sessions.revokeAll(customer));}
            default->throw new IllegalStateException();
        }
        db.update("INSERT INTO privacy_event(request_id,actor_id,deletion_id,action,before_version,after_version,fingerprint,note) VALUES(?,?,?,?,?,?,?,?)",in.requestId(),actor.getId(),id,act,v,v+1,fp,note);
        return admin(id);
    }
    /** Open money/fulfilment items that must be closed before anonymization. */
    List<String> blockers(String customer){
        var out=new ArrayList<String>();
        if(count("SELECT COUNT(*) FROM customer_order WHERE customer_id=? AND (status='PENDING_PAYMENT' OR (status='PAID' AND fulfillment_status<>'DELIVERED'))",customer)>0)out.add("現貨訂單");
        if(count("SELECT COUNT(*) FROM preorder_order WHERE customer_id=? AND (status='PENDING' OR (status='PAID' AND fulfillment_status<>'DELIVERED'))",customer)>0)out.add("預購訂單");
        if(count("SELECT COUNT(*) FROM mock_order_return WHERE customer_id=? AND status IN ('REQUESTED','RECEIVED')",customer)>0)out.add("退貨");
        // A REVIEW_REQUIRED payment that already has its review refund recorded is resolved (the payment keeps its status).
        if(count("SELECT COUNT(*) FROM mock_payment p WHERE p.customer_id=? AND (p.status='INITIATED' OR (p.status='REVIEW_REQUIRED' AND NOT EXISTS(SELECT 1 FROM mock_refund_event r WHERE r.payment_id=p.id)))",customer)>0)out.add("待核對付款");
        if(count("SELECT COUNT(*) FROM preorder_mock_payment p WHERE p.customer_id=? AND (p.status='INITIATED' OR (p.status='REVIEW_REQUIRED' AND NOT EXISTS(SELECT 1 FROM preorder_refund_event r WHERE r.payment_id=p.id)))",customer)>0)out.add("待核對預購付款");
        if(count("SELECT COUNT(*) FROM risk_event WHERE customer_id=? AND status='OPEN'",customer)>0)out.add("風險審核");
        return out;
    }
    private void anonymize(String customer,LocalDate until){
        db.update("UPDATE customer SET email=NULL,phone=NULL,email_verified_at=NULL,birthday=NULL,birthday_set_at=NULL,display_name=?,password_hash=?,enabled=FALSE,updated_at=CURRENT_TIMESTAMP(6) WHERE id=?",DELETED_NAME,UNUSABLE_PASSWORD,customer);
        db.update("UPDATE customer_address SET deleted=TRUE,version=version+1,recipient_name='',phone='',postal_code='',city='',district='',street='' WHERE customer_id=? AND deleted=FALSE",customer);
        for(String t:List.of("customer_cart_item","customer_favorite","customer_product_alert","customer_browsing","customer_notification_channel","customer_mfa_backup_code","customer_mfa","customer_login_device","customer_identity",
                "customer_email_token","customer_mock_email","customer_invoice_profile","customer_personalization"))
            if(exists(t))db.update("DELETE FROM "+t+" WHERE customer_id=?",customer);
        // Push devices may be referenced by delivery history: keep tombstones, drop the encrypted endpoint and label.
        db.update("UPDATE customer_push_device SET enabled=FALSE,endpoint_ciphertext='',endpoint_suffix='',label='',endpoint_hash=SHA2(CONCAT('deleted:',id),256) WHERE customer_id=?",customer);
        // Replay snapshots of device/notification commands may hold the device label and masked endpoint.
        db.update("UPDATE notification_command SET result_json=JSON_OBJECT('scrubbed',TRUE) WHERE customer_id=?",customer);
        db.update("UPDATE customer_marketing_consent SET marketing_email=FALSE,marketing_push=FALSE,version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE customer_id=?",customer);
        db.update("DELETE FROM customer_privacy_export WHERE customer_id=?",customer);
        db.update("INSERT INTO customer_retention(customer_id,retention_until) VALUES(?,?) ON DUPLICATE KEY UPDATE retention_until=VALUES(retention_until)",customer,until);
    }
    private boolean exists(String table){Long n=db.queryForObject("SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?",Long.class,table);return n!=null&&n>0;}

    /** After retention, recipient snapshots on retained orders are anonymized. Each customer in its own short transaction. */
    @Scheduled(cron="${shop.privacy.retention-cron:0 30 3 * * *}",zone="Asia/Taipei")
    public void retentionJob(){
        if(!enabled||!retentionWorker)return;
        for(String c:db.queryForList("SELECT customer_id FROM customer_retention WHERE anonymized_at IS NULL AND retention_until<=CURRENT_DATE ORDER BY retention_until LIMIT 100",String.class))anonymizeRetained(c);
    }
    @Value("${shop.privacy.retention-worker-enabled:false}") boolean retentionWorker;
    public boolean anonymizeRetained(String customer){
        return Boolean.TRUE.equals(tx.execute(s->{
            var rows=db.queryForList("SELECT customer_id FROM customer_retention WHERE customer_id=? AND anonymized_at IS NULL AND retention_until<=CURRENT_DATE FOR UPDATE",customer);
            if(rows.isEmpty())return false;
            // Every retained copy of contact data is cleared in the same transaction before marking completion.
            db.update("UPDATE customer_order SET recipient_name=?,phone='',postal_code='',city='',district='',street='' WHERE customer_id=?",DELETED_NAME,customer);
            db.update("UPDATE preorder_order SET shipping=JSON_OBJECT('recipientName',?,'phone','','postalCode','','city','','district','','street','') WHERE customer_id=?",DELETED_NAME,customer);
            db.update("UPDATE shipment SET destination=JSON_OBJECT('recipientName',?,'phone','','postalCode','','city','','district','','street','','anonymized',TRUE) WHERE customer_id=?",DELETED_NAME,customer);
            db.update("UPDATE invoice SET buyer_snapshot=JSON_OBJECT('anonymized',TRUE) WHERE customer_id=?",customer);
            db.update("UPDATE support_message SET body=? WHERE customer_id=?","[已依保留期限刪除]",customer);
            db.update("UPDATE customer_retention SET anonymized_at=CURRENT_TIMESTAMP(6) WHERE customer_id=?",customer);return true;
        }));
    }

    private DeletionAdmin admin(String id){
        var d=deletion(id);var c=db.queryForList("SELECT r.customer_id,c.display_name FROM customer_deletion_request r JOIN customer c ON c.id=r.customer_id WHERE r.id=?",id).get(0);
        return new DeletionAdmin(d,(String)c.get("customer_id"),(String)c.get("display_name"));
    }
    private Deletion deletion(String id){
        var r=db.queryForList("SELECT * FROM customer_deletion_request WHERE id=?",id).get(0);String status=(String)r.get("status");
        var blockers=Set.of("REQUESTED","APPROVED").contains(status)?blockers((String)r.get("customer_id")):List.<String>of();
        Object ret=r.get("retention_until");
        return new Deletion(id,status,(String)r.get("reason"),FinanceSupport.local(r.get("cooling_until")),ret==null?null:(ret instanceof java.sql.Date d?d.toLocalDate():(LocalDate)ret),
            (String)r.get("review_note"),r.get("reviewed_at")==null?null:FinanceSupport.local(r.get("reviewed_at")),r.get("executed_at")==null?null:FinanceSupport.local(r.get("executed_at")),
            ((Number)r.get("version")).intValue(),FinanceSupport.local(r.get("created_at")),blockers);
    }
    private long count(String sql,String customer){Long n=db.queryForObject(sql,Long.class,customer);return n==null?0:n;}
    private LocalDateTime now(){return db.queryForObject("SELECT CURRENT_TIMESTAMP(6)",LocalDateTime.class);}
    private static void afterCommit(Runnable r){
        if(TransactionSynchronizationManager.isSynchronizationActive())TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void afterCommit(){r.run();}});
        else r.run();
    }
}
