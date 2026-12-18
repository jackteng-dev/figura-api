package dev.jackteng.figura.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.util.*;

@Service
public class PushDispatcher {
    private final JdbcTemplate db;private final PushRouter provider;private final PushDeviceCipher cipher;private final boolean enabled;
    private PrivacyService privacy;
    /** P11 marketing consent gate for PROMOTION (enforced only while shop.privacy.enabled). */
    @org.springframework.beans.factory.annotation.Autowired(required=false) void privacy(@org.springframework.context.annotation.Lazy PrivacyService privacy){this.privacy=privacy;}
    public PushDispatcher(JdbcTemplate db,PushRouter provider,PushDeviceCipher cipher,@Value("${shop.push.worker-enabled:false}") boolean enabled){this.db=db;this.provider=provider;this.cipher=cipher;this.enabled=enabled;}
    /** One outbox per short transaction. Capture is unchanged, expansion never dispatches legacy email. */
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public boolean expandOne(){return expandOne(null);}
    /** Optional exact outbox target also permits bounded administrative reconciliation without rescanning history. */
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public boolean expandOne(String outbox){
        if(!enabled||!cipher.available())return false;
        var rows=db.queryForList("SELECT id,recipient_ref,created_at,("+NotificationCenterService.CATEGORY_SQL+") category FROM notification_outbox WHERE push_expanded_at IS NULL AND (? IS NULL OR id=?) ORDER BY created_at,id LIMIT 1 FOR UPDATE SKIP LOCKED",outbox,outbox);
        if(rows.isEmpty())return false;var row=rows.get(0);String category=(String)row.get("category"),owner=(String)row.get("recipient_ref");
        var pref=db.queryForList("SELECT enabled FROM customer_notification_channel WHERE customer_id=? AND category=? AND channel='PUSH'",Boolean.class,owner,category);
        boolean allowed=pref.isEmpty()?!category.equals("PROMOTION"):pref.get(0);
        if(allowed&&"PROMOTION".equals(category)&&(privacy==null||!privacy.marketingAllowed(owner,"PUSH")))allowed=false;
        if(allowed)for(String device:db.queryForList("SELECT d.id FROM customer_push_device d JOIN customer c ON c.id=d.customer_id WHERE d.customer_id=? AND c.enabled=TRUE AND d.enabled=TRUE AND d.created_at<=?",String.class,owner,row.get("created_at")))
            db.update("INSERT INTO push_delivery(id,outbox_id,device_id) VALUES(?,?,?) ON DUPLICATE KEY UPDATE id=id",UUID.randomUUID().toString(),row.get("id"),device);
        db.update("UPDATE notification_outbox SET push_expanded_at=CURRENT_TIMESTAMP(6) WHERE id=?",row.get("id"));return true;
    }
    /** Mock: acceptance independently committed, keyed by the delivery UUID. Real: one bounded HTTP call (≤10 s + token refresh) while this delivery row is locked; other workers skip it. */
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public boolean runOne(){return runOne(null);}
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public boolean runOne(String delivery){
        if(!enabled||!cipher.available())return false;
        // Select only the delivery lock here; device lock is acquired below. Revoke-all never locks deliveries.
        var rows=db.queryForList("SELECT * FROM push_delivery WHERE status IN ('PENDING','FAILED') AND attempts<5 AND next_attempt_at<=CURRENT_TIMESTAMP(6) AND (? IS NULL OR id=?) ORDER BY next_attempt_at,id LIMIT 1 FOR UPDATE SKIP LOCKED",delivery,delivery);
        if(rows.isEmpty())return false;var d=rows.get(0);
        var device=db.queryForMap("SELECT * FROM customer_push_device WHERE id=? FOR UPDATE",d.get("device_id"));
        var box=db.queryForMap("SELECT payload,recipient_ref,event_kind,order_id,preorder_order_id,product_id,("+NotificationCenterService.CATEGORY_SQL+") category FROM notification_outbox WHERE id=?",d.get("outbox_id"));
        var pref=db.queryForList("SELECT enabled FROM customer_notification_channel WHERE customer_id=? AND category=? AND channel='PUSH'",Boolean.class,device.get("customer_id"),box.get("category"));
        boolean allowed=pref.isEmpty()?!"PROMOTION".equals(box.get("category")):pref.get(0);
        if(allowed&&"PROMOTION".equals(box.get("category"))&&(privacy==null||!privacy.marketingAllowed((String)device.get("customer_id"),"PUSH")))allowed=false;
        boolean active=Boolean.TRUE.equals(db.queryForObject("SELECT enabled FROM customer WHERE id=?",Boolean.class,device.get("customer_id")));
        if(!active||!allowed||!NotificationCenterService.bool(device.get("enabled"))){db.update("UPDATE push_delivery SET status='SKIPPED',next_attempt_at=NULL WHERE id=?",d.get("id"));return true;}
        PushProvider.Outcome outcome;
        try{var message=PushMessage.of((String)box.get("event_kind"),(String)box.get("category"),(String)box.get("order_id"),(String)box.get("preorder_order_id"),(String)box.get("product_id"),(String)d.get("id"));
            outcome=provider.send((String)device.get("kind"),(String)d.get("id"),cipher.decrypt((String)device.get("customer_id"),(String)device.get("id"),(String)device.get("endpoint_ciphertext")),(String)box.get("payload"),message);}
        catch(RuntimeException e){outcome=PushProvider.Outcome.RETRY;} // Only fixed codes persist; never exception messages or secrets.
        int attempts=((Number)d.get("attempts")).intValue()+1;
        boolean gone=outcome==PushProvider.Outcome.GONE||outcome==PushProvider.Outcome.UNREGISTERED;
        String status=outcome==PushProvider.Outcome.SENT?"SENT":gone||attempts>=5?"DEAD":"FAILED";
        var now=db.queryForObject("SELECT CURRENT_TIMESTAMP(6)",java.time.LocalDateTime.class);
        db.update("UPDATE push_delivery SET status=?,attempts=?,next_attempt_at=?,error=?,sent_at=? WHERE id=?",status,attempts,status.equals("FAILED")?now.plusSeconds(5L<<(attempts-1)):null,outcome==PushProvider.Outcome.SENT?null:outcome.name(),status.equals("SENT")?now:null,d.get("id"));
        if(outcome!=PushProvider.Outcome.SENT)db.update("UPDATE customer_push_device SET failure_count=failure_count+1,enabled=IF(?,FALSE,enabled),endpoint_ciphertext=IF(?,'',endpoint_ciphertext) WHERE id=?",gone,gone,device.get("id"));
        return true;
    }
}
