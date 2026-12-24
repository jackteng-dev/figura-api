package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jackteng.figura.dto.OidcPayloads.Start;
import dev.jackteng.figura.mapper.FulfillmentMapper;
import dev.jackteng.figura.pojo.CustomUserDetails;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.*;

@Service
public class OidcService {
    private static final Duration TTL=Duration.ofMinutes(10);
    private static final DefaultRedisScript<String> TAKE=new DefaultRedisScript<>("local value=redis.call('GET',KEYS[1]); if value then redis.call('DEL',KEYS[1]) end; return value",String.class);
    private static final DefaultRedisScript<Long> LIMIT=new DefaultRedisScript<>("local n=redis.call('INCR',KEYS[1]); if n==1 then redis.call('EXPIRE',KEYS[1],600) end; return n",Long.class);
    private final OidcSettings settings;private final OidcTokens tokens;private final StringRedisTemplate redis;
    private final CustomerSessionService sessions;private final JdbcTemplate db;private final ObjectMapper json;private final FulfillmentMapper staff;
    private final dev.jackteng.figura.utils.JwtUtil cookies;// Path=/ : the browser-visible path (/api/...) differs from the servlet path (/figura/api/...) behind the
    // Vite/nginx proxies, and proxies do not rewrite cookie paths. The value is an opaque HttpOnly 10-minute nonce.
    private static final String flowCookiePath="/";
    private final TransactionTemplate tx;private final SecureRandom random=new SecureRandom();
    public OidcService(OidcSettings settings,OidcTokens tokens,StringRedisTemplate redis,CustomerSessionService sessions,JdbcTemplate db,ObjectMapper json,FulfillmentMapper staff,PlatformTransactionManager tm,dev.jackteng.figura.utils.JwtUtil cookies){this.cookies=cookies;this.settings=settings;this.tokens=tokens;this.redis=redis;this.sessions=sessions;this.db=db;this.json=json;this.staff=staff;tx=new TransactionTemplate(tm);tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);}
    private void gate(){if(!settings.enabled())throw NotificationCenterService.fail(404,"第三方登入尚未啟用");}
    private void provider(String provider,boolean mobile){gate();if(!settings.configured(provider,mobile))throw NotificationCenterService.fail(404,"第三方登入尚未啟用");}
    public List<String> providers(boolean mobile){if(!settings.enabled())return List.of();return OidcSettings.PROVIDERS.stream().filter(p->settings.configured(p,mobile)).toList();}
    private String random(){byte[] bytes=new byte[32];random.nextBytes(bytes);return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);}
    /** Web flows are bound to the starting browser (login-CSRF defence); App flows are bound by the App-held PKCE verifier. */
    public static final String FLOW_COOKIE="figura_oidc_flow";
    public record Flow(String provider,String intent,String customer,String binding,String passwordStamp,String nonce,String verifier,String challenge,String returnTo,String device,boolean remember,boolean mobile,String browserHash){
        @Override public String toString(){return "OidcFlow[credentials hidden]";}
    }
    private String marker(String customer,String binding){return "shop:customer:reauth:"+customer+":"+PushDeviceCipher.hash(binding);}
    public void reauth(String customer,String binding,String password){
        sessions.requirePersonalIdentity(customer);
        gate();if(binding==null||!sessions.bindingActive(customer,binding))throw NotificationCenterService.fail(401,"顧客登入狀態無效");
        Long n=redis.execute(LIMIT,List.of("shop:customer:reauth-attempts:"+customer));if(n==null||n>10)throw NotificationCenterService.fail(429,"請稍後再試");
        String stamp=sessions.passwordStamp(customer);
        // Wrong password is 400, never 401: clients treat 401 as an expired session and would refresh + resend, burning attempts.
        try{sessions.verifyPassword(customer,password);}catch(org.springframework.web.server.ResponseStatusException e){if(e.getStatusCode().value()==401)throw NotificationCenterService.fail(400,"密碼不正確");throw e;}
        if(!stamp.equals(sessions.passwordStamp(customer))||!sessions.bindingActive(customer,binding))throw NotificationCenterService.fail(401,"顧客登入狀態無效");
        redis.opsForValue().set(marker(customer,binding),stamp,TTL);
    }
    private void requireReauth(String customer,String binding){
        if(customer==null||binding==null||!sessions.bindingActive(customer,binding))throw NotificationCenterService.fail(401,"請先登入");
        sessions.requirePersonalIdentity(customer);
        if(!sessions.passwordStamp(customer).equals(redis.opsForValue().get(marker(customer,binding))))throw NotificationCenterService.fail(403,"請先重新驗證密碼");
    }
    public Map<String,String> start(String provider,Start in,boolean mobile,String customer,String binding,String ip,HttpServletResponse response){
        provider(provider,mobile);String target;
        try{target=OidcTokens.returnTo(in.returnTo());}catch(Exception e){throw NotificationCenterService.fail(400,"返回路徑不正確");}
        if(in.intent().equals("LINK"))requireReauth(customer,binding);
        if(mobile&&(in.codeChallenge()==null||!in.codeChallenge().matches("[A-Za-z0-9_-]{43}")))throw NotificationCenterService.fail(400,"App 必須提供 PKCE S256 challenge");
        if(!mobile&&in.codeChallenge()!=null)throw NotificationCenterService.fail(400,"網站 PKCE 由伺服器產生");
        Long n=redis.execute(LIMIT,List.of("shop:oidc:start-limit:"+PushDeviceCipher.hash(ip)));if(n==null||n>30)throw NotificationCenterService.fail(429,"請稍後再試");
        String state=random(),nonce=random(),verifier=mobile?null:random(),challenge=mobile?in.codeChallenge():OidcTokens.pkce(verifier),browser=mobile?null:random();
        var flow=new Flow(provider,in.intent(),in.intent().equals("LINK")?customer:null,in.intent().equals("LINK")?binding:null,in.intent().equals("LINK")?sessions.passwordStamp(customer):null,nonce,verifier,challenge,target,in.deviceId()==null?UUID.randomUUID().toString():in.deviceId(),in.rememberMe(),mobile,browser==null?null:PushDeviceCipher.hash(browser));
        try{
            var discovery=tokens.discovery(provider);String url=discovery.path("authorization_endpoint").asText();
            String params=OidcTokens.form(Map.of("response_type","code","client_id",settings.value(provider,"client-id"),"redirect_uri",settings.redirect(provider,mobile),"scope",provider.equals("apple")?"openid":"openid email profile","state",state,"nonce",nonce,"code_challenge",challenge,"code_challenge_method","S256"))+(provider.equals("apple")?"&response_mode=query":"");
            // Apple requires form_post whenever name/email scopes are requested; until a form_post callback exists Apple uses
            // openid only with a query callback (no email prefill). Documented in COMMERCE_V3_FREE_SERVICES.md.
            redis.opsForValue().set("shop:oidc:state:"+state,json.writeValueAsString(flow),TTL);
            if(browser!=null)cookies.setFlowCookie(response,FLOW_COOKIE,browser,(int)TTL.toSeconds(),flowCookiePath);
            return Map.of("authorizationUrl",url+(url.contains("?")?"&":"?")+params,"state",state);
        }catch(Exception e){safeFailure("START",e);throw NotificationCenterService.fail(401,"第三方登入失敗，請重新開始");}
    }
    public record CallbackResult(String status,String returnTo,String email,Object session,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Boolean mfaRequired,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) String challenge){
        public CallbackResult(String status,String returnTo,String email,Object session){this(status,returnTo,email,session,null,null);}
        public String getMessage(){return "UNLINKED".equals(status)?"此帳號尚未綁定":null;}
        @Override public String toString(){return "OidcCallback["+status+"]";}
    }
    public CallbackResult callback(String provider,String state,String code,String verifier,String browser,boolean mobile,String currentCustomer,String ip,HttpServletResponse response){
        provider(provider,mobile);
        if(state==null||!state.matches("[A-Za-z0-9_-]{43}")||code==null||code.isBlank()||code.length()>4096)throw NotificationCenterService.fail(401,"第三方登入失敗，請重新開始");
        String stage="STATE";
        try{
            String raw=redis.execute(TAKE,List.of("shop:oidc:state:"+state));if(raw==null)throw new IllegalArgumentException("State expired or consumed");
            Flow flow=json.readValue(raw,Flow.class);
            if(!provider.equals(flow.provider())||mobile!=flow.mobile())throw new IllegalArgumentException("State route mismatch");
            if(!mobile){
                cookies.setFlowCookie(response,FLOW_COOKIE,"",0,flowCookiePath);stage="BROWSER";
                if(browser==null||flow.browserHash()==null||!java.security.MessageDigest.isEqual(flow.browserHash().getBytes(java.nio.charset.StandardCharsets.UTF_8),PushDeviceCipher.hash(browser).getBytes(java.nio.charset.StandardCharsets.UTF_8)))throw new IllegalArgumentException("Flow started in another browser");
            }
            stage="PKCE";String actual=mobile?verifier:flow.verifier();if(!flow.challenge().equals(OidcTokens.pkce(actual)))throw new IllegalArgumentException("PKCE mismatch");
            if(flow.intent().equals("LINK")){
                stage="LINK_SESSION";requireReauth(flow.customer(),flow.binding());
                if(!flow.passwordStamp().equals(sessions.passwordStamp(flow.customer()))||currentCustomer!=null&&!currentCustomer.equals(flow.customer()))throw new IllegalArgumentException("Link session changed");
            }
            stage="TOKEN_EXCHANGE";String idToken=tokens.exchange(provider,code,actual,mobile);
            stage="ID_TOKEN";var jwt=tokens.verify(provider,idToken,flow.nonce());
            // Ignore unverified provider email, never use email to look up or merge a customer.
            Object emailClaim=jwt.getClaim("email_verified").as(Object.class);
            boolean verified=Boolean.TRUE.equals(emailClaim)||"true".equals(emailClaim);
            String email=verified?jwt.getClaim("email").asString():null;if(email!=null&&email.length()>254)email=null;
            final String verifiedEmail=email;final boolean emailVerified=verified;
            stage="IDENTITY_MAPPING";String owner;
            if(flow.intent().equals("LINK")){
                owner=tx.execute(s->{lockCustomer(flow.customer());requireReauth(flow.customer(),flow.binding());
                    var prior=db.queryForList("SELECT customer_id FROM customer_identity WHERE provider=? AND subject=?",String.class,provider,jwt.getSubject());
                    if(!prior.isEmpty()&&!flow.customer().equals(prior.get(0)))throw new IllegalArgumentException("Identity already linked");
                    var same=db.queryForList("SELECT subject FROM customer_identity WHERE customer_id=? AND provider=?",String.class,flow.customer(),provider);
                    if(!same.isEmpty()&&!jwt.getSubject().equals(same.get(0)))throw new IllegalArgumentException("Provider already linked");
                    if(same.isEmpty())db.update("INSERT INTO customer_identity(id,customer_id,provider,subject,email,email_verified) VALUES(?,?,?,?,?,?)",UUID.randomUUID().toString(),flow.customer(),provider,jwt.getSubject(),verifiedEmail,emailVerified);
                    audit(flow.customer(),provider,"LINK",ip);return flow.customer();});
                return new CallbackResult("LINKED",flow.returnTo(),null,null);
            }
            // Resolve hint without a resource lock, then customer -> identity, matching unlink's order.
            var linked=db.queryForList("SELECT customer_id FROM customer_identity WHERE provider=? AND subject=?",String.class,provider,jwt.getSubject());
            if(linked.isEmpty())return new CallbackResult("UNLINKED",flow.returnTo(),verifiedEmail,null);
            owner=linked.get(0);
            String loginOwner=owner;
            // Keep identity locked through session creation: unlink/revoke-all cannot race a new OIDC login.
            return tx.execute(s->{lockCustomer(loginOwner);
                if(db.queryForList("SELECT id FROM customer_identity WHERE customer_id=? AND provider=? AND subject=? FOR UPDATE",loginOwner,provider,jwt.getSubject()).isEmpty())throw new IllegalArgumentException("Identity unlinked");
                audit(loginOwner,provider,"LOGIN",ip);
                Object session=sessions.identityLogin(loginOwner,flow.device(),flow.remember(),mobile,response);
                if(session instanceof CustomerMfaService.Challenge challenge)return new CallbackResult("MFA_REQUIRED",flow.returnTo(),null,null,true,challenge.challenge());
                return new CallbackResult("LOGGED_IN",flow.returnTo(),null,session);
            });
        }catch(Exception e){safeFailure("CALLBACK/"+stage,e);throw NotificationCenterService.fail(401,"第三方登入失敗，請重新開始");}
    }
    private void safeFailure(String action,Exception e){org.slf4j.LoggerFactory.getLogger(OidcService.class).warn("OIDC {} rejected ({})",action,e.getClass().getSimpleName());}
    private void lockCustomer(String owner){if(db.queryForList("SELECT id FROM customer WHERE id=? AND enabled=TRUE FOR UPDATE",owner).isEmpty())throw NotificationCenterService.fail(401,"顧客登入狀態無效");}
    private void audit(String owner,String provider,String action,String ip){db.update("INSERT INTO customer_identity_audit(id,customer_id,provider,action,ip_hash) VALUES(?,?,?,?,?)",UUID.randomUUID().toString(),owner,provider,action,PushDeviceCipher.hash(ip));}
    public List<Map<String,Object>> identities(String owner){gate();sessions.requirePersonalIdentity(owner);return db.queryForList("SELECT provider,linked_at FROM customer_identity WHERE customer_id=? ORDER BY provider",owner);}
    public void unlink(String owner,String provider,String binding,String ip){
        gate();if(!OidcSettings.PROVIDERS.contains(provider))throw NotificationCenterService.fail(404,"找不到綁定");
        tx.executeWithoutResult(s->{lockCustomer(owner);requireReauth(owner,binding);
            var identities=db.queryForList("SELECT provider FROM customer_identity WHERE customer_id=? ORDER BY provider FOR UPDATE",String.class,owner);
            if(!identities.contains(provider))throw NotificationCenterService.fail(404,"找不到綁定");
            String password=db.queryForObject("SELECT password_hash FROM customer WHERE id=?",String.class,owner);
            if((password==null||password.isBlank())&&identities.size()<=1)throw NotificationCenterService.fail(409,"至少保留一種登入方式");
            db.update("DELETE FROM customer_identity WHERE customer_id=? AND provider=?",owner,provider);audit(owner,provider,"UNLINK",ip);
        });
    }
    public List<Map<String,Object>> staffIdentities(CustomUserDetails actor,String owner){
        gate();return tx.execute(s->{if(staff.lockActor(actor.getId())==null||staff.lockPermission(actor.getId(),"identities.read").isEmpty())throw NotificationCenterService.fail(403,"員工或授權已失效");return identities(owner);});
    }
}
