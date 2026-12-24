package dev.jackteng.figura.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.*;
import java.util.function.Function;
import static dev.jackteng.figura.service.NotificationCenterService.fail;

@Service
public class CustomerMfaService {
    private static final String PREFIX="shop:customer:mfa:", ALPHABET="ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final DefaultRedisScript<Long> PUT=new DefaultRedisScript<>("for i=2,#ARGV,2 do redis.call('HSET',KEYS[1],ARGV[i],ARGV[i+1]) end; redis.call('EXPIRE',KEYS[1],ARGV[1]); return 1",Long.class);
    private static final DefaultRedisScript<List> RESERVE=new DefaultRedisScript<>("if redis.call('EXISTS',KEYS[1])==0 then return nil end; local n=redis.call('HINCRBY',KEYS[1],'tries',1); if n>5 then redis.call('DEL',KEYS[1]); return nil end; return redis.call('HMGET',KEYS[1],'owner','stamp','generation','realm','device','remember','secret')",List.class);
    private static final DefaultRedisScript<Long> ACCOUNT=new DefaultRedisScript<>("local n=redis.call('INCR',KEYS[1]); if n==1 then redis.call('EXPIRE',KEYS[1],900) end; return n",Long.class);
    private final JdbcTemplate db;private final StringRedisTemplate redis;private final Environment env;private final BCryptPasswordEncoder passwords;
    private final CustomerAccountSecurityService security;private final CustomerMfaCrypto crypto;private final SecureRandom random=new SecureRandom();
    private java.time.Clock clock=java.time.Clock.systemUTC();
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    void clock(java.time.Clock clock){this.clock=clock;}
    public CustomerMfaService(JdbcTemplate db,StringRedisTemplate redis,Environment env,BCryptPasswordEncoder passwords,CustomerAccountSecurityService security,@Value("${MFA_ENCRYPTION_KEY:}") String key){this.db=db;this.redis=redis;this.env=env;this.passwords=passwords;this.security=security;this.crypto=new CustomerMfaCrypto(key);}
    public boolean active(){return env.getProperty("shop.customer-mfa.enabled",Boolean.class,false);}
    public boolean available(){return active()&&crypto.available();}
    private void gate(){if(!available())throw fail(503,"顧客雙因素驗證尚未啟用或設定");}
    /** Existing MFA must keep working (and keep being required) even after the feature flag is turned off. */
    private void gateExisting(){if(!crypto.available())throw fail(503,"雙因素驗證暫時無法使用，請稍後再試或聯絡客服");}
    public record Status(boolean available,boolean enabled,int backupCodesRemaining) {}
    public record Setup(String setupToken,String secret,String otpauthUri){@Override public String toString(){return "CustomerMfaSetup[credentials hidden]";}}
    public record BackupCodes(List<String> codes,boolean alreadyIssued){@Override public String toString(){return "CustomerBackupCodes[credentials hidden]";}}
    public record Challenge(boolean mfaRequired,String challenge){@Override public String toString(){return "CustomerMfaChallenge[hidden]";}}
    public record Pending(String owner,String realm,String device,boolean remember,String stamp){@Override public String toString(){return "CustomerMfaPending[hidden]";}}
    public Status status(String owner){
        security.requirePersonal(owner);
        boolean on=enabled(owner);return new Status(available()||(on&&crypto.available()),on,db.queryForObject("SELECT COUNT(*) FROM customer_mfa_backup_code WHERE customer_id=? AND used_at IS NULL",Integer.class,owner));}
    private Map<String,Object> row(String owner){var rows=db.queryForList("SELECT * FROM customer_mfa WHERE customer_id=? FOR UPDATE",owner);return rows.isEmpty()?null:rows.get(0);}
    public boolean enabled(String owner){return Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM customer_mfa WHERE customer_id=? AND enabled=TRUE)",Boolean.class,owner));}
    private String stamp(String owner){return PushDeviceCipher.hash(Objects.toString(db.queryForObject("SELECT password_hash FROM customer WHERE id=?",String.class,owner),""));}
    private void password(String owner,String password){String hash=db.queryForObject("SELECT password_hash FROM customer WHERE id=?",String.class,owner);if(hash==null||password==null||password.getBytes(StandardCharsets.UTF_8).length>72||!passwords.matches(password,hash))throw fail(400,"密碼不正確");}
    private void budget(String owner){Long n=redis.execute(ACCOUNT,List.of(PREFIX+"attempts:"+owner));if(n==null||n>10)throw fail(429,"驗證錯誤次數過多，請 15 分鐘後再試");}
    private String token(String type,String owner,String generation,String realm,String device,boolean remember,String secret,int seconds){
        String token=UUID.randomUUID().toString();
        redis.execute(PUT,List.of(PREFIX+type+":"+token),String.valueOf(seconds),"owner",owner,"stamp",stamp(owner),"generation",generation,"realm",realm,"device",device,"remember",String.valueOf(remember),"secret",secret,"tries","0");return token;
    }
    public Setup setup(String owner,String password){
        security.requirePersonal(owner);
        gate();budget(owner);return security.locked(owner,()->{
        password(owner,password);if(enabled(owner))throw fail(409,"已啟用雙因素驗證");byte[] raw=new byte[20];random.nextBytes(raw);
        String secret=StaffMfaService.base32(raw),id=token("setup",owner,"",CustomerSecurityMetadata.realm(),"",false,crypto.encrypt(owner,raw),600);
        String label=URLEncoder.encode("Figura:"+owner,StandardCharsets.UTF_8).replace("+","%20");
        return new Setup(id,secret,"otpauth://totp/"+label+"?secret="+secret+"&issuer=Figura&algorithm=SHA1&digits=6&period=30");
    });}
    /** Caller holds the owner lock. Key loss fails closed for an enabled MFA account. */
    public Challenge challenge(String owner,String realm,String device,boolean remember){
        // The flag only controls new enrolment: an account that already has MFA always needs its second factor,
        // and a missing key fails closed instead of issuing a session.
        if(!enabled(owner))return null;gateExisting();var row=row(owner);
        return new Challenge(true,token("challenge",owner,(String)row.get("generation"),realm,device,remember,"",300));
    }
    @SuppressWarnings("unchecked") private List<Object> reserve(String type,String token){
        CustomerAccountSecurityService.uuid(token);var p=(List<Object>)redis.execute(RESERVE,List.of(PREFIX+type+":"+token));
        if(p==null||p.size()!=7||p.get(0)==null)throw fail(401,"驗證已過期，請重新登入");return p;
    }
    private String field(List<Object> p,int n){return Objects.toString(p.get(n),"");}
    private void validate(String owner,List<Object> p){if(!owner.equals(field(p,0))||!stamp(owner).equals(field(p,1)))throw fail(401,"驗證已過期，請重新登入");}
    /** One-time tokens are atomically consumed before committing any SQL changes. */
    private void consume(String type,String token){if(!Boolean.TRUE.equals(redis.delete(PREFIX+type+":"+token)))throw fail(401,"驗證已過期，請重新登入");}
    public BackupCodes enable(String owner,String setup,String code,String request){
        security.requirePersonal(owner);
        gate();return security.locked(owner,()->{
            if(replay(owner,request,"ENABLE|"+setup+"|"+code))return new BackupCodes(List.of(),true);
            var p=reserve("setup",setup);validate(owner,p);budget(owner);if(enabled(owner))throw fail(409,"已啟用雙因素驗證");
            byte[] raw=crypto.decrypt(owner,field(p,6));long step=CustomerMfaCrypto.matchingStep(raw,code,clock.instant().getEpochSecond()/30,0);if(step<0)throw fail(400,"驗證碼不正確");
            consume("setup",setup);
            db.update("INSERT INTO customer_mfa(customer_id,secret_enc,enabled,generation,last_step) VALUES(?,?,TRUE,?,?) ON DUPLICATE KEY UPDATE secret_enc=VALUES(secret_enc),enabled=TRUE,generation=VALUES(generation),last_step=VALUES(last_step),confirmed_at=CURRENT_TIMESTAMP(6)",owner,crypto.encrypt(owner,raw),UUID.randomUUID().toString(),step);
            var codes=backupCodes(owner);security.event(owner,"MFA_ENABLED",CustomerSecurityMetadata.realm(),true);return new BackupCodes(codes,false);
        });
    }
    public void disable(String owner,String password,String code,String request){
        security.requirePersonal(owner);
        gateExisting();security.locked(owner,()->{
        if(replay(owner,request,"DISABLE|"+password+"|"+code))return null;budget(owner);password(owner,password);
        var row=row(owner);if(row==null||!NotificationCenterService.bool(row.get("enabled")))throw fail(409,"尚未啟用雙因素驗證");
        if(!verifyCode(owner,row,code,true))throw fail(400,"驗證碼不正確");
        db.update("DELETE FROM customer_mfa_backup_code WHERE customer_id=?",owner);db.update("DELETE FROM customer_mfa WHERE customer_id=?",owner);
        security.event(owner,"MFA_DISABLED",CustomerSecurityMetadata.realm(),true);return null;
    });}
    public BackupCodes regenerate(String owner,String code,String request){
        security.requirePersonal(owner);
        gateExisting();return security.locked(owner,()->{
        if(replay(owner,request,"REGENERATE|"+code))return new BackupCodes(List.of(),true);budget(owner);var row=row(owner);
        if(row==null||!NotificationCenterService.bool(row.get("enabled")))throw fail(409,"尚未啟用雙因素驗證");
        if(!verifyCode(owner,row,code,false))throw fail(400,"驗證碼不正確");
        var codes=backupCodes(owner);security.event(owner,"MFA_BACKUP_REGENERATED",CustomerSecurityMetadata.realm(),true);return new BackupCodes(codes,false);
    });}
    /** Secrets are returned once. A command replay acknowledges issuance without disclosing codes again. */
    private boolean replay(String owner,String request,String content){
        CustomerAccountSecurityService.uuid(request);String fp=crypto.hash(owner,content);
        var prior=db.queryForList("SELECT customer_id,fingerprint FROM customer_security_command WHERE request_id=? FOR UPDATE",request);
        if(!prior.isEmpty()){if(!owner.equals(prior.get(0).get("customer_id"))||!fp.equals(prior.get(0).get("fingerprint")))throw fail(409,"操作編號已用於不同內容");return true;}
        try{db.update("INSERT INTO customer_security_command(request_id,customer_id,fingerprint,targets_json) VALUES(?,?,?,'[]')",request,owner,fp);}catch(org.springframework.dao.DuplicateKeyException e){throw fail(409,"操作編號已用於不同內容");}return false;
    }
    public Object complete(String challenge,String code,boolean mobile,Function<Pending,Object> issue){
        gateExisting();var p=reserve("challenge",challenge);String owner=field(p,0);if(!field(p,3).equals(mobile?"APP":"WEB"))throw fail(401,"驗證入口不正確");budget(owner);
        return security.locked(owner,()->{
            validate(owner,p);var row=row(owner);if(row==null||!NotificationCenterService.bool(row.get("enabled"))||!field(p,2).equals(row.get("generation")))throw fail(401,"驗證已過期，請重新登入");
            if(!verifyCode(owner,row,code,true))throw fail(401,"驗證碼不正確");consume("challenge",challenge);
            return issue.apply(new Pending(owner,field(p,3),field(p,4),Boolean.parseBoolean(field(p,5)),field(p,1)));
        });
    }
    private boolean verifyCode(String owner,Map<String,Object> row,String code,boolean allowBackup){
        long step=CustomerMfaCrypto.matchingStep(crypto.decrypt(owner,(String)row.get("secret_enc")),code,clock.instant().getEpochSecond()/30,((Number)row.get("last_step")).longValue());
        if(step>=0){db.update("UPDATE customer_mfa SET last_step=? WHERE customer_id=?",step,owner);return true;}
        String normalized=Objects.toString(code,"").replace("-","").replace(" ","").toUpperCase(Locale.ROOT);
        return allowBackup&&normalized.matches("["+ALPHABET+"]{10}")&&db.update("UPDATE customer_mfa_backup_code SET used_at=CURRENT_TIMESTAMP(6) WHERE customer_id=? AND code_hash=? AND used_at IS NULL",owner,crypto.hash(owner,normalized))==1;
    }
    private List<String> backupCodes(String owner){
        db.update("DELETE FROM customer_mfa_backup_code WHERE customer_id=?",owner);var codes=new ArrayList<String>();
        while(codes.size()<10){var b=new StringBuilder();for(int i=0;i<10;i++)b.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));String value=b.toString();
            if(db.update("INSERT IGNORE INTO customer_mfa_backup_code(customer_id,code_hash) VALUES(?,?)",owner,crypto.hash(owner,value))==1)codes.add(value.substring(0,5)+"-"+value.substring(5));}
        return codes;
    }
}
