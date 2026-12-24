package dev.jackteng.figura.service;

import com.fasterxml.jackson.core.type.TypeReference;
import dev.jackteng.figura.config.DemoCustomerSeeder;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.*;
import java.util.*;
import java.util.function.Supplier;
import static dev.jackteng.figura.service.NotificationCenterService.fail;

/** Owner -> device/MFA/event locks. Redis revocations compare the captured session generation. */
@Service
public class CustomerAccountSecurityService {
    private static final DefaultRedisScript<Long> REVOKE=new DefaultRedisScript<>("if redis.call('GET',KEYS[1])==ARGV[1] then return redis.call('DEL',KEYS[1]) end; return 0",Long.class);
    private final JdbcTemplate db;private final StringRedisTemplate redis;private final TransactionTemplate tx;
    private final NotificationCenterService center;private final Environment env;private final ObjectMapper json;
    public CustomerAccountSecurityService(JdbcTemplate db,StringRedisTemplate redis,PlatformTransactionManager tm,NotificationCenterService center,Environment env,ObjectMapper json){this.db=db;this.redis=redis;this.tx=new TransactionTemplate(tm);this.center=center;this.env=env;this.json=json;}
    // Resolve the protected identity on the server, including sessions issued before a deployment.
    boolean sharedDemo(String owner) {
        if (!DemoCustomerSeeder.protects(env, env.getProperty("DEMO_CUSTOMER_PASSWORD"))) return false;
        return Boolean.TRUE.equals(db.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM customer WHERE id=? AND (email=? OR phone=?))",
            Boolean.class, owner, DemoCustomerSeeder.EMAIL, DemoCustomerSeeder.PHONE));
    }

    void requirePersonal(String owner) {
        if (sharedDemo(owner)) throw fail(403, "共用展示帳號無法使用此功能，請改用自己的會員帳號");
    }

    public void lock(String owner){if(db.queryForList("SELECT id FROM customer WHERE id=? AND enabled=TRUE FOR UPDATE",owner).isEmpty())throw fail(401,"顧客登入狀態無效");}
    public <T> T locked(String owner,Supplier<T> action){return tx.execute(s->{lock(owner);return action.get();});}
    public static String sessionKey(String owner,String realm,String device){return (realm.equals("APP")?"shop:customer:mobile:session:":"shop:customer:session:")+owner+":"+device;}
    /** Called inside the same owner lock as issuance, after password/MFA/OIDC verification. */
    public void login(String owner,String realm,String device){
        boolean known=!db.queryForList("SELECT device_id FROM customer_login_device WHERE customer_id=? AND device_id=?",owner,device).isEmpty();
        boolean other=!db.queryForList("SELECT device_id FROM customer_login_device WHERE customer_id=? LIMIT 1",owner).isEmpty();
        db.update("INSERT INTO customer_login_device(customer_id,realm,device_id,client_summary,ip_masked) VALUES(?,?,?,?,?) ON DUPLICATE KEY UPDATE last_seen_at=CURRENT_TIMESTAMP(6),client_summary=VALUES(client_summary),ip_masked=VALUES(ip_masked)",owner,realm,device,CustomerSecurityMetadata.client(),CustomerSecurityMetadata.ip());
        if(!known&&other&&env.getProperty("shop.security.login-alerts.enabled",Boolean.class,false))event(owner,"LOGIN_NEW_DEVICE",realm,true);
    }
    @Transactional public void refresh(String owner,String realm,String device){
        db.update("UPDATE customer_login_device SET last_seen_at=CURRENT_TIMESTAMP(6) WHERE customer_id=? AND realm=? AND device_id=? AND last_seen_at<=CURRENT_TIMESTAMP(6)-INTERVAL 10 MINUTE",owner,realm,device);
    }
    @Transactional public String event(String owner,String kind,String realm,boolean notify){
        String id=UUID.randomUUID().toString();
        db.update("INSERT INTO customer_security_event(id,customer_id,kind,realm,client_summary,ip_masked) VALUES(?,?,?,?,?,?)",id,owner,kind,realm,CustomerSecurityMetadata.client(),CustomerSecurityMetadata.ip());
        if(notify)center.securityNotice(owner,id,kind,CustomerSecurityMetadata.client(),CustomerSecurityMetadata.ip());
        return id;
    }
    public List<Map<String,Object>> events(String owner){requirePersonal(owner);return db.queryForList("SELECT id,kind,realm,client_summary AS clientSummary,ip_masked AS ipMasked,created_at AS createdAt FROM customer_security_event WHERE customer_id=? ORDER BY created_at DESC,id DESC LIMIT 50",owner);}
    public record Current(String realm,String device,String generation) {@Override public String toString(){return "CurrentCustomerSession[hidden]";}}
    /** Binding was authenticated by CustomerSessionService and includes the currently live jti. */
    public Current current(String owner,String binding){
        if(binding==null)throw fail(401,"顧客登入狀態無效");int separator=binding.indexOf('|');if(separator<0)throw fail(401,"顧客登入狀態無效");
        String k=binding.substring(0,separator),realm=k.startsWith("shop:customer:mobile:session:")?"APP":"WEB",prefix=sessionKey(owner,realm,"");
        if(!k.startsWith(prefix)||!binding.substring(separator+1).equals(redis.opsForValue().get(k)))throw fail(401,"顧客登入狀態無效");
        String device=k.substring(prefix.length());uuid(device);return new Current(realm,device,binding.substring(separator+1));
    }
    public List<Map<String,Object>> sessions(String owner,Current current){
        requirePersonal(owner);
        var result=new ArrayList<Map<String,Object>>();
        for(var row:db.queryForList("SELECT realm,device_id AS deviceId,first_seen_at AS firstSeenAt,last_seen_at AS lastSeenAt,client_summary AS clientSummary,ip_masked AS ipMasked FROM customer_login_device WHERE customer_id=? ORDER BY last_seen_at DESC,realm,device_id",owner)){
            String realm=(String)row.get("realm"),device=(String)row.get("deviceId");
            if(redis.opsForValue().get(sessionKey(owner,realm,device))==null)continue;
            row.put("current",realm.equals(current.realm())&&device.equals(current.device()));result.add(row);
        }return result;
    }
    static void uuid(String value){try{if(!UUID.fromString(value).toString().equals(value))throw new IllegalArgumentException();}catch(Exception e){throw fail(400,"操作編號或裝置編號不正確");}}
    public void revoke(String owner,Current current,String realm,String device,String request){
        uuid(request);if(!realm.equals("WEB")&&!realm.equals("APP"))throw fail(400,"登入類型不正確");uuid(device);
        if(realm.equals(current.realm())&&device.equals(current.device()))throw fail(409,"目前的登入請使用登出");
        revokeCommand(owner,current,request,"REVOKE|"+realm+"|"+device,realm,device);
    }
    public void revokeOthers(String owner,Current current,String request){uuid(request);revokeCommand(owner,current,request,"REVOKE_OTHERS",null,null);}
    private void revokeCommand(String owner,Current current,String request,String action,String realm,String device){
        requirePersonal(owner);
        var targets=locked(owner,()->{
            if(!current.generation().equals(redis.opsForValue().get(sessionKey(owner,current.realm(),current.device()))))throw fail(401,"顧客登入狀態無效");
            String fp=PushDeviceCipher.hash(action+"|"+current.realm()+"|"+current.device());
            var old=db.queryForList("SELECT customer_id,fingerprint,targets_json FROM customer_security_command WHERE request_id=? FOR UPDATE",request);
            if(!old.isEmpty()){
                if(!owner.equals(old.get(0).get("customer_id"))||!fp.equals(old.get(0).get("fingerprint")))throw fail(409,"操作編號已用於不同內容");
                try{
                    var captured=json.readValue(old.get(0).get("targets_json").toString(),new TypeReference<List<Map<String,String>>>(){});
                    applyRevocations(captured);return captured;
                }catch(Exception e){throw new IllegalStateException("Session command unavailable");}
            }
            var captured=new ArrayList<Map<String,String>>();var keys=new HashSet<String>();
            if(realm!=null)keys.add(sessionKey(owner,realm,device));
            else for(String rr:List.of("WEB","APP")){var live=redis.keys(sessionKey(owner,rr,"*"));if(live!=null)keys.addAll(live);}
            keys.remove(sessionKey(owner,current.realm(),current.device()));
            for(String k:keys){String jti=redis.opsForValue().get(k);if(jti!=null)captured.add(Map.of("key",k,"generation",jti));}
            try{db.update("INSERT INTO customer_security_command(request_id,customer_id,fingerprint,targets_json) VALUES(?,?,?,?)",request,owner,fp,json.writeValueAsString(captured));}
            catch(org.springframework.dao.DuplicateKeyException e){throw fail(409,"操作編號已用於不同內容");}
            catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException("Session command encoding failed");}
            event(owner,"SESSION_REVOKED",current.realm(),false);applyRevocations(captured);return captured;
        });
        // Durable captured generations are replayed after a crash without revoking a replacement login.
        applyRevocations(targets);
    }
    private void applyRevocations(List<Map<String,String>> targets){for(var target:targets)redis.execute(REVOKE,List.of(target.get("key")),target.get("generation"));}
}
