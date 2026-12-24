package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jackteng.figura.config.DemoCustomerSeeder;
import dev.jackteng.figura.dto.EngagementPayloads.*;
import dev.jackteng.figura.dto.NotificationCenterPayloads.*;
import dev.jackteng.figura.mapper.FulfillmentMapper;
import dev.jackteng.figura.pojo.CustomUserDetails;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.net.URI;
import java.util.*;

@Service
public class NotificationCenterService {
    public static final List<String> CATEGORIES=List.of("ORDER","PREORDER","PRODUCT_ALERT","PROMOTION","LOYALTY","SECURITY");
    public static final List<String> CHANNELS=List.of("INBOX","EMAIL","PUSH");
    // Must use the same category mapping for inbox, email and push; event_kind is a server-generated enum.
    public static final String CATEGORY_SQL="CASE WHEN event_kind LIKE 'SECURITY_%' THEN 'SECURITY' WHEN event_kind LIKE 'PREORDER_%' THEN 'PREORDER' WHEN event_kind LIKE 'PROMOTION_%' THEN 'PROMOTION' WHEN event_kind LIKE 'LOYALTY_%' THEN 'LOYALTY' WHEN product_id IS NOT NULL THEN 'PRODUCT_ALERT' ELSE 'ORDER' END";
    public static final String INBOX_VISIBLE=" AND COALESCE((SELECT ch.enabled FROM customer_notification_channel ch WHERE ch.customer_id=recipient_ref AND ch.category=("+CATEGORY_SQL+") AND ch.channel='INBOX'),("+CATEGORY_SQL+")<>'PROMOTION')=TRUE";
    private final JdbcTemplate db; private final ObjectMapper json; private final PushDeviceCipher cipher;
    private final EmailSender email; private final Environment env; private final FulfillmentMapper staff;
    public NotificationCenterService(JdbcTemplate db,ObjectMapper json,PushDeviceCipher cipher,EmailSender email,Environment env,FulfillmentMapper staff){this.db=db;this.json=json;this.cipher=cipher;this.email=email;this.env=env;this.staff=staff;}
    static ResponseStatusException fail(int status,String message){return new ResponseStatusException(HttpStatus.valueOf(status),message);}
    private void customer(String id){if(db.queryForList("SELECT id FROM customer WHERE id=? AND enabled=TRUE FOR UPDATE",id).isEmpty())throw fail(401,"顧客登入狀態無效");}
    private String encode(Object value){try{return json.writeValueAsString(value);}catch(Exception e){throw new IllegalStateException("Notification encoding failed");}}
    private <T> T prior(String owner,String request,String fp,Class<T> type){
        var rows=db.queryForList("SELECT fingerprint,result_json FROM notification_command WHERE customer_id=? AND request_id=?",owner,request);
        if(rows.isEmpty())return null;var r=rows.get(0);if(!fp.equals(r.get("fingerprint")))throw fail(409,"操作編號已用於不同內容");
        try{return json.readValue((String)r.get("result_json"),type);}catch(Exception e){throw new IllegalStateException("Notification replay failed");}
    }
    private <T> T done(String owner,String request,String fp,T result){db.update("INSERT INTO notification_command(customer_id,request_id,fingerprint,result_json) VALUES(?,?,?,?)",owner,request,fp,encode(result));return result;}
    // Historical shared-account alerts stay in the audit trail, outside every inbox operation.
    String inboxVisible(String owner) {
        return INBOX_VISIBLE + (DemoCustomerSeeder.sharedCustomer(env, db, owner)
                ? " AND security_event_id IS NULL AND event_kind NOT LIKE 'SECURITY_%'" : "");
    }

    @Transactional(readOnly=true) public long unread(String owner){return db.queryForObject("SELECT COUNT(*) FROM notification_outbox WHERE recipient_ref=? AND read_at IS NULL"+inboxVisible(owner),Long.class,owner);}
    @Transactional(isolation=Isolation.READ_COMMITTED) public ReadResult readAll(String owner,ReadAll in){
        // Legacy email dispatch holds outbox then takes a customer FK share lock. A customer UPDATE
        // lock here would invert that order. Share-lock the active owner and reserve the command first;
        // the unique command key serializes retries without an exclusive customer lock.
        if(db.queryForList("SELECT id FROM customer WHERE id=? AND enabled=TRUE FOR SHARE",owner).isEmpty())throw fail(401,"顧客登入狀態無效");
        String fp=PushDeviceCipher.hash("READ_ALL|"+in.before());var old=prior(owner,in.requestId(),fp,ReadResult.class);if(old!=null)return old;
        try{db.update("INSERT INTO notification_command(customer_id,request_id,fingerprint,result_json) VALUES(?,?,?,'{}')",owner,in.requestId(),fp);}
        catch(org.springframework.dao.DuplicateKeyException e){var replay=prior(owner,in.requestId(),fp,ReadResult.class);if(replay==null)throw fail(409,"操作編號已被使用，請重新核對");return replay;}
        int n=db.update("UPDATE notification_outbox SET read_at=CURRENT_TIMESTAMP(6) WHERE recipient_ref=? AND read_at IS NULL AND created_at<=?"+inboxVisible(owner),owner,in.before());
        var result=new ReadResult(n,unread(owner));db.update("UPDATE notification_command SET result_json=? WHERE customer_id=? AND request_id=?",encode(result),owner,in.requestId());return result;
    }
    public static void validatePreference(String category,String channel,Boolean enabled){
        if(!CATEGORIES.contains(category)||!CHANNELS.contains(channel)||enabled==null)throw fail(400,"通知設定不正確");
        if(channel.equals("INBOX")&&Set.of("ORDER","PREORDER","SECURITY").contains(category)&&!enabled)throw fail(409,"交易與安全類收件匣通知不可關閉");
    }
    public static boolean defaultEnabled(String category,String channel,boolean email,boolean order,boolean product){
        if(category.equals("SECURITY"))return true;
        if(category.equals("PROMOTION"))return false;
        if(channel.equals("EMAIL"))return email&&(category.equals("PRODUCT_ALERT")?product:order);
        return true;
    }
    @Transactional(readOnly=true) public Preferences preferences(String owner){
        var legacy=db.queryForList("SELECT * FROM customer_notification_preference WHERE customer_id=?",owner);
        boolean e=!legacy.isEmpty()&&bool(legacy.get(0).get("email_enabled")),o=legacy.isEmpty()||bool(legacy.get(0).get("order_updates")),p=legacy.isEmpty()||bool(legacy.get(0).get("product_alerts"));
        var explicit=db.queryForList("SELECT category,channel,enabled FROM customer_notification_channel WHERE customer_id=?",owner);
        var settings=new ArrayList<ChannelPreference>();
        for(String category:CATEGORIES)for(String channel:CHANNELS){boolean value=defaultEnabled(category,channel,e,o,p);
            for(var r:explicit)if(category.equals(r.get("category"))&&channel.equals(r.get("channel")))value=bool(r.get("enabled"));
            settings.add(new ChannelPreference(category,channel,value));}
        boolean verified=Boolean.TRUE.equals(db.queryForObject("SELECT email IS NOT NULL AND email_verified_at IS NOT NULL FROM customer WHERE id=?",Boolean.class,owner));
        return new Preferences(e,o,p,verified,email.active(),legacy.isEmpty()?0:((Number)legacy.get(0).get("version")).intValue(),settings);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED) public Preferences savePreferences(String owner,PreferencesWrite in){
        customer(owner);var current=preferences(owner);if(current.version()!=in.expectedVersion())throw fail(409,"通知設定已在其他裝置變更，請重新載入");
        var settings=new LinkedHashMap<String,ChannelPreference>();for(var c:current.channels())settings.put(c.category()+"/"+c.channel(),c);
        boolean legacy=in.channels()==null;
        if(legacy){if(in.emailEnabled()==null||in.orderUpdates()==null||in.productAlerts()==null)throw fail(400,"請提供完整通知設定");
            for(String category:CATEGORIES){
                if(category.equals("SECURITY"))continue; // Legacy/marketing switches never change security preferences.
                boolean enabled=category.equals("PROMOTION")?in.emailEnabled()&&settings.get("PROMOTION/EMAIL").enabled():defaultEnabled(category,"EMAIL",in.emailEnabled(),in.orderUpdates(),in.productAlerts());
                settings.put(category+"/EMAIL",new ChannelPreference(category,"EMAIL",enabled));
            }
        } else {
            if(in.emailEnabled()!=null||in.orderUpdates()!=null||in.productAlerts()!=null)throw fail(400,"請擇一提供管道設定或舊版設定");
            var seen=new HashSet<String>();for(var c:in.channels()){validatePreference(c.category(),c.channel(),c.enabled());String k=c.category()+"/"+c.channel();if(!seen.add(k))throw fail(400,"通知管道重複");settings.put(k,c);}
        }
        for(var c:settings.values())db.update("INSERT INTO customer_notification_channel(customer_id,category,channel,enabled) VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE enabled=VALUES(enabled)",owner,c.category(),c.channel(),c.enabled());
        boolean e=legacy?in.emailEnabled():settings.values().stream().anyMatch(c->c.channel().equals("EMAIL")&&c.enabled());
        boolean o=legacy?in.orderUpdates():settings.get("ORDER/EMAIL").enabled()||settings.get("PREORDER/EMAIL").enabled();
        boolean p=legacy?in.productAlerts():settings.get("PRODUCT_ALERT/EMAIL").enabled();
        db.update("INSERT INTO customer_notification_preference(customer_id,email_enabled,order_updates,product_alerts,version) VALUES(?,?,?,?,1) ON DUPLICATE KEY UPDATE email_enabled=VALUES(email_enabled),order_updates=VALUES(order_updates),product_alerts=VALUES(product_alerts),version=version+1,updated_at=CURRENT_TIMESTAMP(6)",owner,e,o,p);
        return preferences(owner);
    }
    public boolean channelEnabled(String owner,String category,String channel){return preferences(owner).channels().stream().anyMatch(c->c.category().equals(category)&&c.channel().equals(channel)&&c.enabled());}
    /** Security events and their safe notification snapshots commit together; no external delivery here. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void securityNotice(String owner,String event,String kind,String client,String ip){
        var at=db.queryForObject("SELECT created_at FROM customer_security_event WHERE id=?",java.time.LocalDateTime.class,event);
        String payload=encode(Map.of("time",at.toString(),"clientSummary",client,"ipMasked",ip));
        db.update("INSERT INTO notification_outbox(id,event_kind,source_id,security_event_id,recipient_ref,payload) VALUES(?,?,?,?,?,?)",UUID.randomUUID().toString(),"SECURITY_"+kind,event,event,owner,payload);
    }
    static boolean bool(Object o){return Boolean.TRUE.equals(o)||o instanceof Number n&&n.intValue()!=0;}
    private DeviceView deviceView(Map<String,Object> r){return new DeviceView((String)r.get("id"),(String)r.get("kind"),"******"+r.get("endpoint_suffix"),(String)r.get("label"),bool(r.get("enabled")),time(r.get("created_at")),time(r.get("last_seen_at")));}
    private java.time.LocalDateTime time(Object o){return o instanceof java.sql.Timestamp t?t.toLocalDateTime():(java.time.LocalDateTime)o;}
    @Transactional(readOnly=true) public List<DeviceView> devices(String owner){return db.queryForList("SELECT id,kind,endpoint_suffix,label,enabled,created_at,last_seen_at FROM customer_push_device WHERE customer_id=? ORDER BY created_at,id",owner).stream().map(this::deviceView).toList();}
    @Transactional(isolation=Isolation.READ_COMMITTED) public DeviceView register(String owner,Device in){
        if(!cipher.available())throw fail(404,"推播尚未啟用");
        String endpoint=in.kind.equals("FCM")?in.token:in.endpoint;
        if(endpoint==null||endpoint.isBlank()||endpoint.length()>4096)throw fail(400,"推播裝置不正確");
        if(in.kind.equals("WEB_PUSH")){
            try{URI uri=URI.create(endpoint);if(!"https".equals(uri.getScheme())||uri.getHost()==null||uri.getUserInfo()!=null||uri.getFragment()!=null)throw new IllegalArgumentException();
                if(in.token!=null||in.p256dh==null||in.auth==null)throw new IllegalArgumentException();
                byte[] publicKey=Base64.getUrlDecoder().decode(in.p256dh),auth=Base64.getUrlDecoder().decode(in.auth);
                if(publicKey.length!=65||publicKey[0]!=4||auth.length!=16)throw new IllegalArgumentException();
            }catch(Exception e){throw fail(400,"Web Push 訂閱不正確");}
        } else if(!in.kind.equals("FCM")||in.endpoint!=null||in.p256dh!=null||in.auth!=null)throw fail(400,"推播裝置不正確");
        customer(owner);var fields=new LinkedHashMap<String,String>();fields.put("endpoint",endpoint);fields.put("p256dh",Objects.toString(in.p256dh,""));fields.put("auth",Objects.toString(in.auth,""));String secret=encode(fields); // fixed field order: fingerprint stable across JVM runs
        String hash=PushDeviceCipher.hash(in.kind+"|"+endpoint),fp=PushDeviceCipher.hash("REGISTER|"+in.kind+"|"+secret+"|"+in.label.trim());
        var old=prior(owner,in.requestId,fp,DeviceView.class);if(old!=null)return old;
        var rows=db.queryForList("SELECT * FROM customer_push_device WHERE endpoint_hash=? FOR UPDATE",hash);
        if(!rows.isEmpty()&&!owner.equals(rows.get(0).get("customer_id")))throw fail(409,"推播裝置已被使用");
        if((rows.isEmpty()||!bool(rows.get(0).get("enabled")))&&db.queryForObject("SELECT COUNT(*) FROM customer_push_device WHERE customer_id=? AND enabled=TRUE",Integer.class,owner)>=10)throw fail(409,"推播裝置已達 10 台上限");
        String id=rows.isEmpty()?UUID.randomUUID().toString():(String)rows.get(0).get("id"),encrypted=cipher.encrypt(owner,id,secret),suffix=endpoint.substring(Math.max(0,endpoint.length()-6));
        if(rows.isEmpty())try{db.update("INSERT INTO customer_push_device(id,customer_id,kind,endpoint_hash,endpoint_ciphertext,endpoint_suffix,label) VALUES(?,?,?,?,?,?,?)",id,owner,in.kind,hash,encrypted,suffix,in.label.trim());}
            catch(org.springframework.dao.DuplicateKeyException e){throw fail(409,"推播裝置已被使用，請重新核對");}
        else db.update("UPDATE customer_push_device SET endpoint_ciphertext=?,label=?,enabled=TRUE,failure_count=0,last_seen_at=CURRENT_TIMESTAMP(6) WHERE id=?",encrypted,in.label.trim(),id);
        return done(owner,in.requestId,fp,deviceView(db.queryForMap("SELECT * FROM customer_push_device WHERE id=?",id)));
    }
    /**
     * Disabling a device also drops its encrypted endpoint at once: a disabled token is unusable, not merely skipped.
     * The endpoint hash stays so the same browser/app can register again (which stores a fresh ciphertext).
     */
    static final String DISABLE="UPDATE customer_push_device SET enabled=FALSE,endpoint_ciphertext='' WHERE customer_id=?";
    @Transactional public void unregister(String owner,String id){customer(owner);if(db.update(DISABLE+" AND id=?",owner,id)==0)throw fail(404,"找不到推播裝置");}
    @Transactional public void deactivateAll(String owner){db.queryForList("SELECT id FROM customer WHERE id=? FOR UPDATE",owner);db.update(DISABLE,owner);}
    /** Devices disabled before endpoints were dropped on disable (older versions): clear a bounded batch per call. */
    static final String SCRUB_DISABLED="UPDATE customer_push_device SET endpoint_ciphertext='' WHERE enabled=FALSE AND endpoint_ciphertext<>'' LIMIT ?";
    @Transactional public int scrubDisabledEndpoints(int limit){return db.update(SCRUB_DISABLED,Math.max(1,Math.min(limit,1000)));}
    /** Logout: disables the caller's own listed devices (this browser/app); ids of other customers are ignored. At most 10. */
    @Transactional public int deactivate(String owner,java.util.Collection<String> ids){
        if(ids==null||ids.isEmpty())return 0;
        var valid=ids.stream().filter(Objects::nonNull).filter(i->i.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")).distinct().limit(10).toList();
        if(valid.isEmpty())return 0;
        db.queryForList("SELECT id FROM customer WHERE id=? FOR UPDATE",owner);
        return db.update(DISABLE+" AND id IN ("+String.join(",",java.util.Collections.nCopies(valid.size(),"?"))+")",
                java.util.stream.Stream.concat(java.util.stream.Stream.of(owner),valid.stream()).toArray());
    }
    public Map<String,Object> pushConfig(){String pub=env.getProperty("shop.push.web.public-key",""),priv=env.getProperty("shop.push.web.private-key","");
        // `enabled` keeps its original meaning (Web Push subscription available; the VAPID public key is public by design).
        // `fcmEnabled` lets the Android App offer FCM registration independently of Web Push.
        boolean web=cipher.available()&&env.getProperty("shop.push.web.enabled",Boolean.class,false)&&!pub.isBlank()&&!priv.isBlank();
        boolean fcm=cipher.available()&&env.getProperty("shop.push.fcm.enabled",Boolean.class,false);
        if(!web&&!fcm)return Map.of("enabled",false);
        var out=new LinkedHashMap<String,Object>();out.put("enabled",web);if(web)out.put("publicKey",pub);out.put("fcmEnabled",fcm);
        out.put("delivery","real".equalsIgnoreCase(env.getProperty("shop.push.provider","mock").trim())?"REAL":"MOCK");return out;
    }
    @Transactional public List<Map<String,Object>> deliveries(CustomUserDetails actor,int page,int size){
        if(staff.lockActor(actor.getId())==null||staff.lockPermission(actor.getId(),"push.deliveries.list").isEmpty())throw fail(403,"員工或授權已失效");
        if(page<1||page>10000||size<1||size>50)throw fail(400,"分頁範圍不正確");
        return db.queryForList("SELECT id,outbox_id,device_id,status,attempts,next_attempt_at,provider,error,sent_at,created_at FROM push_delivery ORDER BY created_at DESC,id LIMIT ? OFFSET ?",size,(page-1)*size);
    }
}
