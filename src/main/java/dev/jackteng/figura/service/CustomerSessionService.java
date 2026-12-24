package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.CustomerPayloads;
import dev.jackteng.figura.mapper.CustomerMapper;
import dev.jackteng.figura.pojo.Customer;
import dev.jackteng.figura.utils.JwtUtil;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;

@Service
public class CustomerSessionService {
    public static final String ACCESS_COOKIE="customerAccessToken", REFRESH_COOKIE="customerRefreshToken";
    private final CustomerMapper customers;
    private final BCryptPasswordEncoder passwords;
    private final StringRedisTemplate redis;
    private final JwtUtil jwt;
    private CustomerMfaService customerMfa;
    private CustomerAccountSecurityService accountSecurity;
    private CustomerLoginLockoutService loginLockout;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    void security(CustomerMfaService mfa,CustomerAccountSecurityService security,CustomerLoginLockoutService lockout){this.customerMfa=mfa;this.accountSecurity=security;this.loginLockout=lockout;}
    private static final DefaultRedisScript<Long> ROTATE=new DefaultRedisScript<>(
            "if redis.call('GET',KEYS[1])==ARGV[1] then redis.call('SET',KEYS[1],ARGV[2],'EX',ARGV[3]); return 1 end; return 0",Long.class);
    private static final DefaultRedisScript<Long> REVOKE=new DefaultRedisScript<>(
            "if redis.call('GET',KEYS[1])==ARGV[1] then return redis.call('DEL',KEYS[1]) end; return 0",Long.class);
    /** 沙盒（demo profile 且有示範密碼）：保留示範會員的 Email／手機，訪客不能在重置空檔搶先註冊。 */
    private boolean reserveDemoIdentity;
    private NotificationCenterService notificationCenter;
    // Optional so slim test contexts (security-chain) need no notification beans; always present in the app.
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    void notificationCenter(NotificationCenterService center){this.notificationCenter=center;}
    @org.springframework.beans.factory.annotation.Autowired
    void demoProtection(org.springframework.core.env.Environment env, @org.springframework.beans.factory.annotation.Value("${DEMO_CUSTOMER_PASSWORD:}") String demoPassword) {
        this.reserveDemoIdentity = dev.jackteng.figura.config.DemoCustomerSeeder.protects(env, demoPassword);
    }
    public CustomerSessionService(CustomerMapper customers, BCryptPasswordEncoder passwords, StringRedisTemplate redis, JwtUtil jwt) {
        this.customers=customers;this.passwords=passwords;this.redis=redis;this.jwt=jwt;
    }
    public Customer register(CustomerPayloads.Registration input) {
        var customer=new Customer();customer.setId(UUID.randomUUID().toString());
        customer.setPasswordHash(passwords.encode(input.password()));
        // 手機＋Email＋密碼。username／display_name 欄位仍為資料庫必填（保留 schema 相容），由系統產生內部識別值，不對外、不能登入。
        String email=CustomerPayloads.normalizeEmail(input.email()), phone=CustomerPayloads.normalizePhone(input.phone());
        if (reserveDemoIdentity && dev.jackteng.figura.config.DemoCustomerSeeder.EMAIL.equals(email)) throw new ResponseStatusException(HttpStatus.CONFLICT,"此 Email 已被註冊");
        if (reserveDemoIdentity && dev.jackteng.figura.config.DemoCustomerSeeder.PHONE.equals(phone)) throw new ResponseStatusException(HttpStatus.CONFLICT,"此手機號碼已被註冊");
        if (customers.byEmail(email)!=null) throw new ResponseStatusException(HttpStatus.CONFLICT,"此 Email 已被註冊");
        if (customers.byPhone(phone)!=null) throw new ResponseStatusException(HttpStatus.CONFLICT,"此手機號碼已被註冊");
        customer.setEmail(email);customer.setPhone(phone);
        customer.setUsername("m_"+UUID.randomUUID().toString().replace("-","").substring(0,24));
        customer.setDisplayName("會員"+phone.substring(phone.length()-4));
        try { customers.insert(customer); }
        catch (DuplicateKeyException e) {
            // 同時註冊的競爭：以違反的唯一鍵判斷訊息
            String m=String.valueOf(e.getMostSpecificCause().getMessage());
            if (m.contains("uk_customer_email")) throw new ResponseStatusException(HttpStatus.CONFLICT,"此 Email 已被註冊");
            if (m.contains("uk_customer_phone")) throw new ResponseStatusException(HttpStatus.CONFLICT,"此手機號碼已被註冊");
            throw new ResponseStatusException(HttpStatus.CONFLICT,"帳號已被使用");
        }
        return customers.byId(customer.getId());
    }
    /** 依登入識別找顧客：只接受 Email 或台灣手機；帳號名稱登入已停用。 */
    private Customer byLoginIdentifier(String raw) {
        String value=raw.strip();
        if (value.contains("@")) { String email=CustomerPayloads.normalizeEmail(value); return email==null?null:customers.byEmail(email); }
        String phone=CustomerPayloads.normalizePhone(value);
        return phone==null?null:customers.byPhone(phone);
    }
    /**
     * 登入與重設密碼競爭：登入先讀到舊密碼雜湊並驗證通過，若在 revokeAll() 之後才寫入 session，舊密碼會留下有效登入。
     * 寫入 session 後重讀雜湊；已變更就撤回剛寫入的 session 並視為登入失敗。
     */
    private void ensurePasswordUnchanged(Customer verified,Map<String,Object> claims) {
        var current=customers.byId(verified.getId());
        if (current==null || !current.isEnabled() || !Objects.equals(current.getPasswordHash(),verified.getPasswordHash())) {
            redis.execute(REVOKE,List.of(key(claims)),claims.get("jti"));
            throw badCredentials();
        }
    }
    /** 撤銷此顧客所有網站與 App 登入（重設密碼後使用）。 */
    public void revokeAll(String customerId) {
        if(notificationCenter!=null)notificationCenter.deactivateAll(customerId);
        for (String prefix : List.of("shop:customer:session:","shop:customer:mobile:session:")) {
            var keys=redis.keys(prefix+customerId+":*");
            if (keys!=null && !keys.isEmpty()) redis.delete(keys);
        }
        var reauth=redis.keys("shop:customer:reauth:"+customerId+":*");
        if(reauth!=null&&!reauth.isEmpty())redis.delete(reauth);
    }
    /** OIDC issues the same realms, lifetimes, cookies and Redis sessions as password login. */
    public Object identityLogin(String customerId,String device,boolean remember,boolean mobile,HttpServletResponse response){
        return underLock(customerId,()->{
            var customer=activeCustomer(customerId);
            var challenge=customerMfa==null?null:customerMfa.challenge(customerId,mobile?"APP":"WEB",device,remember);
            return challenge!=null?challenge:issue(customer,device,remember,mobile,response);
        });
    }
    private <T> T underLock(String owner,java.util.function.Supplier<T> action){return accountSecurity==null?action.get():accountSecurity.locked(owner,action);}
    private Object issue(Customer customer,String device,boolean remember,boolean mobile,HttpServletResponse response){
        var claims=mobile?mobileClaims(customer,device):claims(customer,device,UUID.randomUUID().toString(),remember);
        redis.opsForValue().set(key(claims),(String)claims.get("jti"),JwtUtil.REFRESH_LIFETIME);
        if(org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive())
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){
                @Override public void afterCompletion(int status){if(status!=STATUS_COMMITTED)redis.execute(REVOKE,List.of(key(claims)),claims.get("jti"));}
            });
        try {
            ensurePasswordUnchanged(customer,claims);
            if(accountSecurity!=null)accountSecurity.login(customer.getId(),mobile?"APP":"WEB",device);
        } catch(RuntimeException e){redis.execute(REVOKE,List.of(key(claims)),claims.get("jti"));throw e;}
        if(mobile)return tokens(customer,claims);writeCookies(response,claims);return profile(customer);
    }
    public Object loginMfa(String challenge,String code,boolean mobile,HttpServletResponse response){
        if(customerMfa==null)throw unauthorized();
        return customerMfa.complete(challenge,code,mobile,p->{
            var customer=activeCustomer(p.owner());
            if(!p.stamp().equals(passwordStamp(p.owner())))throw unauthorized();
            return issue(customer,p.device(),p.remember(),mobile,response);
        });
    }
    /** Internal binding, never returned by controllers. A revoked session cannot retain re-authentication. */
    public String sessionBinding(String token,boolean mobile){
        if(mobile)mobileAuthenticate(token);else authenticate(token);
        var claims=verified(token,"access",mobile?"customer_app":"customer");return key(claims)+"|"+claims.get("jti");
    }
    public boolean bindingActive(String customer,String binding){
        if(binding==null)return false;int separator=binding.indexOf('|');if(separator<0)return false;
        String key=binding.substring(0,separator);
        if(!key.startsWith("shop:customer:session:"+customer+":")&&!key.startsWith("shop:customer:mobile:session:"+customer+":"))return false;
        var c=customers.byId(customer);return c!=null&&c.isEnabled()&&binding.substring(separator+1).equals(redis.opsForValue().get(key));
    }
    public String passwordStamp(String customer){return PushDeviceCipher.hash(Objects.toString(activeCustomer(customer).getPasswordHash(),""));}
    public void verifyPassword(String customer,String password){var c=activeCustomer(customer);if(c.getPasswordHash()==null||password==null||!passwords.matches(password,c.getPasswordHash()))throw badCredentials();}
    public Object login(CustomerPayloads.Login input,HttpServletResponse response) {return passwordLogin(input,false,response);}
    public Object passwordLogin(CustomerPayloads.Login input,boolean mobile,HttpServletResponse response){
        if(loginLockout!=null)loginLockout.before(input.username());
        var verified=byLoginIdentifier(input.username());
        if(verified==null||!verified.isEnabled()||verified.getPasswordHash()==null||!passwords.matches(input.password(),verified.getPasswordHash())){
            boolean locked=loginLockout!=null&&loginLockout.failed(input.username());
            if(locked&&verified!=null&&accountSecurity!=null)accountSecurity.event(verified.getId(),"LOGIN_LOCKED",mobile?"APP":"WEB",false);
            throw badCredentials();
        }
        Object result=underLock(verified.getId(),()->{
            var current=activeCustomer(verified.getId());if(!Objects.equals(current.getPasswordHash(),verified.getPasswordHash()))throw badCredentials();
            var challenge=customerMfa==null?null:customerMfa.challenge(current.getId(),mobile?"APP":"WEB",input.deviceId(),input.rememberMe());
            return challenge!=null?challenge:issue(current,input.deviceId(),input.rememberMe(),mobile,response);
        });
        if(loginLockout!=null)loginLockout.success(input.username());return result;
    }
    public Customer authenticate(String token) {
        var claims=verified(token,"access");
        if (!claims.get("jti").equals(redis.opsForValue().get(key(claims)))) throw unauthorized();
        return activeCustomer((String)claims.get("id"));
    }
    // Native tokens never travel in website cookies and use a separate Redis/realm boundary.
    public dev.jackteng.figura.dto.MobileAuthPayloads.Tokens mobileLogin(CustomerPayloads.Login input) {
        Object result=passwordLogin(input,true,null);
        if(result instanceof dev.jackteng.figura.dto.MobileAuthPayloads.Tokens tokens)return tokens;
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"請完成雙因素登入");
    }
    public Customer mobileAuthenticate(String token) {
        var claims=verified(token,"access","customer_app");
        if(!claims.get("jti").equals(redis.opsForValue().get(key(claims))))throw unauthorized();
        return activeCustomer((String)claims.get("id"));
    }
    public dev.jackteng.figura.dto.MobileAuthPayloads.Tokens mobileRefresh(String token) {
        var old=verified(token,"refresh","customer_app");return underLock((String)old.get("id"),()->{
        var customer=activeCustomer((String)old.get("id"));
        var next=mobileClaims(customer,(String)old.get("deviceId"));
        var result=redis.execute(ROTATE,List.of(key(old)),old.get("jti"),next.get("jti"),String.valueOf(JwtUtil.REFRESH_LIFETIME.toSeconds()));
        if(!Long.valueOf(1).equals(result))throw unauthorized();if(accountSecurity!=null)accountSecurity.refresh(customer.getId(),"APP",(String)old.get("deviceId"));return tokens(customer,next);
        });
    }
    public void mobileLogout(String token) { mobileLogout(token,null); }
    /** Also disables the caller's own listed push devices: after logout this app install receives no pushes for the account. */
    public void mobileLogout(String token,java.util.List<String> pushDeviceIds) {
        var claims=verified(token,"refresh","customer_app");
        // Devices first, only for the live session; a failure leaves the session in place so the App can retry.
        disableOwnDevices(claims,pushDeviceIds);
        redis.execute(REVOKE,List.of(key(claims)),claims.get("jti"));
    }
    private Map<String,Object> mobileClaims(Customer customer,String device) {
        return Map.of("id",customer.getId(),"deviceId",device,"jti",UUID.randomUUID().toString(),"realm","customer_app");
    }
    private dev.jackteng.figura.dto.MobileAuthPayloads.Tokens tokens(Customer customer,Map<String,Object> claims) {
        return new dev.jackteng.figura.dto.MobileAuthPayloads.Tokens(jwt.genAccessToken(claims),jwt.genRefreshToken(claims),
                JwtUtil.ACCESS_LIFETIME.toSeconds(),profile(customer));
    }
    private CustomerPayloads.View profile(Customer customer) {
        return CustomerPayloads.View.from(customer, accountSecurity != null && accountSecurity.sharedDemo(customer.getId()));
    }
    public CustomerPayloads.View ownProfile(String authenticatedId) { return profile(activeCustomer(authenticatedId)); }
    void requirePersonalIdentity(String owner) {
        if (accountSecurity != null) accountSecurity.requirePersonal(owner);
    }
    public void refresh(String token,HttpServletResponse response) {
        var old=verified(token,"refresh");underLock((String)old.get("id"),()->{
        var customer=activeCustomer((String)old.get("id"));
        var next=claims(customer,(String)old.get("deviceId"),UUID.randomUUID().toString(),Boolean.TRUE.equals(old.get("rememberMe")));
        var result=redis.execute(ROTATE,List.of(key(old)),old.get("jti"),next.get("jti"),String.valueOf(JwtUtil.REFRESH_LIFETIME.toSeconds()));
        if(!Long.valueOf(1).equals(result))throw unauthorized();if(accountSecurity!=null)accountSecurity.refresh(customer.getId(),"WEB",(String)old.get("deviceId"));writeCookies(response,next);
        return null;});
    }
    public void logout(String token,HttpServletResponse response) { logout(token,response,null); }
    /** Devices are disabled only for a verified refresh token, and only the token owner's own devices. */
    public void logout(String token,HttpServletResponse response,java.util.List<String> pushDeviceIds) {
        Map<String,Object> claims;
        try { claims=verified(token,"refresh"); }
        catch(ResponseStatusException ignored) {   // 不接受其他 realm；仍清本入口 Cookie。
            jwt.clearJwtCookie(response,ACCESS_COOKIE);jwt.clearJwtCookie(response,REFRESH_COOKIE);return;
        }
        // Devices first, while the session is still live: if that fails, nothing is revoked and the cookies stay,
        // so the same logout can be retried. A stale/rotated token (not the live jti) changes no device.
        disableOwnDevices(claims,pushDeviceIds);
        redis.execute(REVOKE,List.of(key(claims)),claims.get("jti"));
        jwt.clearJwtCookie(response,ACCESS_COOKIE);jwt.clearJwtCookie(response,REFRESH_COOKIE);
    }
    private void disableOwnDevices(Map<String,Object> claims,java.util.List<String> pushDeviceIds){
        if(notificationCenter==null||pushDeviceIds==null||pushDeviceIds.isEmpty())return;
        if(!String.valueOf(claims.get("jti")).equals(redis.opsForValue().get(key(claims))))return;
        notificationCenter.deactivate((String)claims.get("id"),pushDeviceIds);
    }
    private Customer activeCustomer(String id) {
        var customer=customers.byId(id);if(customer==null || !customer.isEnabled())throw unauthorized();return customer;
    }
    private Map<String,Object> verified(String token,String type) {
        return verified(token,type,"customer");
    }
    private Map<String,Object> verified(String token,String type,String realm) {
        if(!jwt.validate(token,type))throw unauthorized();var claims=jwt.parseToken(token);
        if(!realm.equals(claims.get("realm")) || !(claims.get("id") instanceof String id)
                || !(claims.get("deviceId") instanceof String device) || !(claims.get("jti") instanceof String jti) || jti.isBlank())throw unauthorized();
        try { if(!UUID.fromString(id).toString().equals(id) || !UUID.fromString(device).toString().equals(device))throw unauthorized(); }
        catch(IllegalArgumentException e){throw unauthorized();}return claims;
    }
    private Map<String,Object> claims(Customer customer,String device,String jti,boolean remember) {
        return Map.of("id",customer.getId(),"deviceId",device,"jti",jti,"rememberMe",remember,"realm","customer");
    }
    private String key(Map<String,Object> claims){return ("customer_app".equals(claims.get("realm"))?"shop:customer:mobile:session:":"shop:customer:session:")+claims.get("id")+":"+claims.get("deviceId");}
    private void writeCookies(HttpServletResponse response,Map<String,Object> claims) {
        boolean remember=Boolean.TRUE.equals(claims.get("rememberMe"));
        jwt.setJwtCookie(response,ACCESS_COOKIE,jwt.genAccessToken(claims),remember?(int)JwtUtil.ACCESS_LIFETIME.toSeconds():-1);
        jwt.setJwtCookie(response,REFRESH_COOKIE,jwt.genRefreshToken(claims),remember?(int)JwtUtil.REFRESH_LIFETIME.toSeconds():-1);
    }
    /** 登入失敗一律同一訊息，不揭露帳號是否存在。 */
    private ResponseStatusException badCredentials(){return new ResponseStatusException(HttpStatus.UNAUTHORIZED,"帳號或密碼不正確");}
    private ResponseStatusException unauthorized(){return new ResponseStatusException(HttpStatus.UNAUTHORIZED,"顧客登入狀態無效");}
}
