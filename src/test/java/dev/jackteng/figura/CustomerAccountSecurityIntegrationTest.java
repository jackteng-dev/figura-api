package dev.jackteng.figura;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jackteng.figura.service.*;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MvcResult;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Opt-in isolated MySQL + Redis only. No real email, OIDC provider or customer data. */
@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
@SpringBootTest(properties={"shop.customer-mfa.enabled=true","shop.security.login-alerts.enabled=true","shop.oidc.enabled=true",
    "shop.oidc.allow-loopback-http=true","MOCK_EMAIL_ENABLED=true","MFA_ENCRYPTION_KEY=p11-integration-only-private-encryption-key-2026"})
class CustomerAccountSecurityIntegrationTest extends FinanceIntegrationSupport {
    @org.springframework.boot.test.context.TestConfiguration static class FixedTime {
        @org.springframework.context.annotation.Bean Clock mfaClock(){return Clock.fixed(Instant.ofEpochSecond(1900000000),ZoneOffset.UTC);}
    }
    @Autowired Clock mfaClock;
    private static LocalOidcIssuer issuer;
    @DynamicPropertySource static void oidc(DynamicPropertyRegistry r)throws Exception{
        issuer=new LocalOidcIssuer();r.add("shop.oidc.google.issuer",issuer::issuer);r.add("shop.oidc.google.client-id",()->"local-client");r.add("shop.oidc.google.client-secret",()->"local-secret");
        r.add("shop.oidc.google.redirect-uri",()->issuer.issuer()+"/callback");r.add("shop.oidc.google.mobile-redirect-uri",()->"figura-test://oidc/callback");
    }
    @AfterAll static void close(){if(issuer!=null)issuer.close();}
    @Autowired CustomerSessionService customerSessions;
    @Autowired NotificationCenterService center;
    @Autowired NotificationEmailer emailer;
    @Autowired org.springframework.transaction.PlatformTransactionManager tm;
    private static final String PASSWORD="test-shop-password-2026";
    private final Set<String> contactKeys=new HashSet<>();
    private String email(Client c){return jdbc.queryForObject("SELECT email FROM customer WHERE id=?",String.class,c.id());}
    private Map<String,Object> credentials(Client c,String device,String password){return Map.of("username",email(c),"password",password,"deviceId",device);}
    private JsonNode setup(Client c)throws Exception{return data(ok(c,"POST","/customer/security/mfa/setup",Map.of("password",PASSWORD),200));}
    private JsonNode enable(Client c,JsonNode setup)throws Exception{return data(ok(c,"POST","/customer/security/mfa/enable",Map.of("requestId",uuid(),"setupToken",setup.path("setupToken").asText(),"code",code(setup.path("secret").asText(),-1)),200));}
    private JsonNode enroll(Client c)throws Exception{return enable(c,setup(c));}
    private JsonNode challenge(Client c,String device,boolean app)throws Exception{
        var r=app?app(null,"POST","/auth/login",credentials(c,device,PASSWORD),200):ok(guest(),"POST","/customer/auth/login",credentials(c,device,PASSWORD),200);
        assertTrue(data(r).path("mfaRequired").asBoolean());assertFalse(data(r).has("accessToken"));assertTrue(r.getResponse().getHeaders("Set-Cookie").stream().noneMatch(v->v.startsWith("customer")));
        assertNull(redis.opsForValue().get((app?"shop:customer:mobile:session:":"shop:customer:session:")+c.id()+":"+device));return data(r);
    }
    private MvcResult app(String bearer,String method,String suffix,Object body,int status)throws Exception{
        String path="/api/mobile/customer"+suffix;var b=request(org.springframework.http.HttpMethod.valueOf(method),"/figura"+path).contextPath("/figura").servletPath(path).header("User-Agent","Figura App/3 (Android 15)");
        if(bearer!=null)b.header("Authorization","Bearer "+bearer);if(body!=null)b.contentType("application/json").content(json.writeValueAsBytes(body));
        var r=mvc.perform(b).andReturn();assertEquals(status,r.getResponse().getStatus(),method+" "+suffix+" "+text(r));return r;
    }
    private Client web(Client guest,MvcResult r,String id){return new Client(guest.csrf(),List.of(guest.cookies().get(0),cookie(r,"customerAccessToken"),cookie(r,"customerRefreshToken")),id);}
    private String device(Client c){return customerSessions.sessionBinding(c.cookies().stream().filter(v->v.getName().equals("customerAccessToken")).findFirst().orElseThrow().getValue(),false).split("\\|",2)[0].substring(("shop:customer:session:"+c.id()+":").length());}
    private String code(String base32,int offset)throws Exception{
        var bytes=new java.io.ByteArrayOutputStream();int bits=0,buffer=0;for(char ch:base32.toCharArray()){buffer=(buffer<<5)|"ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".indexOf(ch);bits+=5;if(bits>=8){bits-=8;bytes.write((buffer>>bits)&255);}}
        var m=Mac.getInstance("HmacSHA1");m.init(new SecretKeySpec(bytes.toByteArray(),"HmacSHA1"));byte[] h=m.doFinal(ByteBuffer.allocate(8).putLong(mfaClock.instant().getEpochSecond()/30+offset).array());int o=h[h.length-1]&15;
        int n=((h[o]&127)<<24)|((h[o+1]&255)<<16)|((h[o+2]&255)<<8)|(h[o+3]&255);return String.format("%06d",n%1000000);
    }
    @AfterEach void securityCleanup(){
        for(String owner:customers){for(String prefix:List.of("shop:customer:mfa:attempts:"+owner,"shop:customer:session:"+owner+":*","shop:customer:mobile:session:"+owner+":*")){var keys=redis.keys(prefix);if(keys!=null&&!keys.isEmpty())redis.delete(keys);}}
        for(String key:contactKeys)redis.delete(List.of(key+":fails",key+":locked"));
        // Keep SQL audit, device and outbox fixtures. Disable only this test's customers via superclass.
    }
    @Test void enableDisableAndRegenerateAreOwnerBoundAndDoNotRediscloseCodes()throws Exception{
        var c=customer();var other=customer();ok(c,"POST","/customer/security/mfa/setup",Map.of("password","wrong"),400);
        var pending=setup(c);assertEquals(0,count("SELECT COUNT(*) FROM customer_mfa WHERE customer_id=?",c.id()));
        ok(other,"POST","/customer/security/mfa/enable",Map.of("requestId",uuid(),"setupToken",pending.path("setupToken").asText(),"code",code(pending.path("secret").asText(),-1)),401);
        String request=uuid();var in=Map.of("requestId",request,"setupToken",pending.path("setupToken").asText(),"code",code(pending.path("secret").asText(),-1));
        var enabled=data(ok(c,"POST","/customer/security/mfa/enable",in,200));assertEquals(10,enabled.path("codes").size());
        var repeat=data(ok(c,"POST","/customer/security/mfa/enable",in,200));assertEquals(0,repeat.path("codes").size());assertTrue(repeat.path("alreadyIssued").asBoolean());
        var status=data(ok(c,"GET","/customer/security/mfa",null,200));assertTrue(status.path("enabled").asBoolean());assertEquals(10,status.path("backupCodesRemaining").asInt());assertFalse(status.has("secret"));
        String encrypted=jdbc.queryForObject("SELECT secret_enc FROM customer_mfa WHERE customer_id=?",String.class,c.id());assertFalse(encrypted.contains(pending.path("secret").asText()));
        String regenId=uuid();var regen=Map.of("requestId",regenId,"code",code(pending.path("secret").asText(),0));
        var fresh=data(ok(c,"POST","/customer/security/mfa/backup-codes",regen,200));assertEquals(10,fresh.path("codes").size());
        assertTrue(data(ok(c,"POST","/customer/security/mfa/backup-codes",regen,200)).path("alreadyIssued").asBoolean());
        ok(c,"POST","/customer/security/mfa/disable",Map.of("requestId",uuid(),"password",PASSWORD,"code",enabled.path("codes").get(0).asText()),400);
        ok(c,"POST","/customer/security/mfa/disable",Map.of("requestId",uuid(),"password",PASSWORD,"code",fresh.path("codes").get(0).asText()),200);
        assertFalse(data(ok(c,"GET","/customer/security/mfa",null,200)).path("enabled").asBoolean());
        assertEquals(3,count("SELECT COUNT(*) FROM customer_security_event WHERE customer_id=? AND kind LIKE 'MFA_%'",c.id()));
        assertEquals(3,count("SELECT COUNT(*) FROM notification_outbox WHERE recipient_ref=? AND event_kind LIKE 'SECURITY_MFA_%'",c.id()));
    }
    @Test void webAndMobileChallengesBackupOneTimeAndRealmSeparation()throws Exception{
        var c=customer();var backup=enroll(c).path("codes");String webDevice=uuid(),mobileDevice=uuid();var webChallenge=challenge(c,webDevice,false);var mobileChallenge=challenge(c,mobileDevice,true);
        app(null,"POST","/auth/login/mfa",Map.of("challenge",webChallenge.path("challenge").asText(),"code",backup.get(0).asText()),401);
        var g=guest();var r=ok(g,"POST","/customer/auth/login/mfa",Map.of("challenge",webChallenge.path("challenge").asText(),"code",backup.get(0).asText()),200);
        sessions.add("shop:customer:session:"+c.id()+":"+webDevice);ok(web(g,r,c.id()),"GET","/customer/me",null,200);
        ok(g,"POST","/customer/auth/login/mfa",Map.of("challenge",webChallenge.path("challenge").asText(),"code",backup.get(1).asText()),401);
        app(null,"POST","/auth/login/mfa",Map.of("challenge",mobileChallenge.path("challenge").asText(),"code",backup.get(0).asText()),401);
        var tokens=data(app(null,"POST","/auth/login/mfa",Map.of("challenge",mobileChallenge.path("challenge").asText(),"code",backup.get(1).asText()),200));
        sessions.add("shop:customer:mobile:session:"+c.id()+":"+mobileDevice);assertTrue(tokens.hasNonNull("accessToken"));app(tokens.path("accessToken").asText(),"GET","/me",null,200);
        assertEquals(8,data(ok(c,"GET","/customer/security/mfa",null,200)).path("backupCodesRemaining").asInt());
    }
    @Test void totpReplayRejectedAcrossChallenges()throws Exception{
        var c=customer();var setup=setup(c);enable(c,setup);String value=code(setup.path("secret").asText(),0);
        var first=challenge(c,uuid(),false);ok(guest(),"POST","/customer/auth/login/mfa",Map.of("challenge",first.path("challenge").asText(),"code",value),200);
        var second=challenge(c,uuid(),true);app(null,"POST","/auth/login/mfa",Map.of("challenge",second.path("challenge").asText(),"code",value),401);
    }
    @Test void perChallengeFiveAndAccountTenAtomicAttempts()throws Exception{
        var c=customer();var backup=enroll(c).path("codes");redis.delete("shop:customer:mfa:attempts:"+c.id());var challenge=challenge(c,uuid(),false);
        for(int i=0;i<5;i++)ok(guest(),"POST","/customer/auth/login/mfa",Map.of("challenge",challenge.path("challenge").asText(),"code","INVALID"),401);
        ok(guest(),"POST","/customer/auth/login/mfa",Map.of("challenge",challenge.path("challenge").asText(),"code",backup.get(0).asText()),401);
        var next=challenge(c,uuid(),true);for(int i=0;i<5;i++)app(null,"POST","/auth/login/mfa",Map.of("challenge",next.path("challenge").asText(),"code","INVALID"),401);
        var blocked=challenge(c,uuid(),true);app(null,"POST","/auth/login/mfa",Map.of("challenge",blocked.path("challenge").asText(),"code",backup.get(0).asText()),429);
        assertEquals(10,count("SELECT COUNT(*) FROM customer_mfa_backup_code WHERE customer_id=? AND used_at IS NULL",c.id()));
    }
    @Test void identifierLockoutIsSharedAndNonexistentIdentifiersAlsoLock()throws Exception{
        var c=customer();String missing="p11-"+uuid()+"@example.test";
        for(String identifier:List.of(email(c),missing)){
            var prior=redis.keys("shop:customer:login:*");
            for(int i=0;i<10;i++){
                var body=Map.of("username",i%2==0?identifier.toUpperCase(Locale.ROOT):identifier,"password","wrong","deviceId",uuid());
                if(i%2==0)ok(guest(),"POST","/customer/auth/login",body,401);else app(null,"POST","/auth/login",body,401);
            }
            var locked=ok(guest(),"POST","/customer/auth/login",Map.of("username",identifier,"password",PASSWORD,"deviceId",uuid()),429);assertEquals("LOGIN_LOCKED",json.readTree(text(locked)).path("errorCode").asText());
            app(null,"POST","/auth/login",Map.of("username",identifier,"password",PASSWORD,"deviceId",uuid()),429);
            ok(guest(),"POST","/customer/auth/password/forgot",Map.of("email",identifier),200);
            var keys=redis.keys("shop:customer:login:*:locked");assertNotNull(keys);keys.removeAll(prior==null?Set.of():prior);assertEquals(1,keys.size());String lock=keys.iterator().next();assertFalse(lock.contains(identifier));assertTrue(redis.getExpire(lock)>0);
            contactKeys.add(lock.substring(0,lock.length()-7));redis.delete(lock); // test-only TTL expiration simulation
            if(identifier.equals(email(c)))ok(guest(),"POST","/customer/auth/login",Map.of("username",identifier,"password",PASSWORD,"deviceId",uuid()),200);
            else ok(guest(),"POST","/customer/auth/login",Map.of("username",identifier,"password",PASSWORD,"deviceId",uuid()),401);
        }
        assertEquals(1,count("SELECT COUNT(*) FROM customer_security_event WHERE customer_id=? AND kind='LOGIN_LOCKED'",c.id()));
    }
    @Test void sessionsIntersectLiveRedisAndRevokeOthersKeepsCurrentAndIsReplaySafe()throws Exception{
        var c=customer();String appDevice=uuid(),otherDevice=uuid(),own=device(c);var tokens=data(app(null,"POST","/auth/login",credentials(c,appDevice,PASSWORD),200));
        ok(guest(),"POST","/customer/auth/login",credentials(c,otherDevice,PASSWORD),200);
        var list=data(ok(c,"GET","/customer/security/sessions",null,200));assertEquals(3,list.size());assertEquals(1,java.util.stream.StreamSupport.stream(list.spliterator(),false).filter(n->n.path("current").asBoolean()).count());
        ok(c,"DELETE","/customer/security/sessions/WEB/"+own,Map.of("requestId",uuid()),409);
        String request=uuid();ok(c,"DELETE","/customer/security/sessions/WEB/"+otherDevice,Map.of("requestId",request),200);
        assertEquals(2,data(ok(c,"GET","/customer/security/sessions",null,200)).size());
        ok(guest(),"POST","/customer/auth/login",credentials(c,otherDevice,PASSWORD),200);
        ok(c,"DELETE","/customer/security/sessions/WEB/"+otherDevice,Map.of("requestId",request),200);assertEquals(3,data(ok(c,"GET","/customer/security/sessions",null,200)).size());
        ok(c,"DELETE","/customer/security/sessions/APP/"+appDevice,Map.of("requestId",request),409);
        var other=customer();ok(other,"DELETE","/customer/security/sessions/APP/"+appDevice,Map.of("requestId",request),409);
        String all=uuid();ok(c,"POST","/customer/security/sessions/revoke-others",Map.of("requestId",all),200);ok(c,"POST","/customer/security/sessions/revoke-others",Map.of("requestId",all),200);
        app(tokens.path("accessToken").asText(),"GET","/me",null,401);assertEquals(1,data(ok(c,"GET","/customer/security/sessions",null,200)).size());ok(c,"GET","/customer/me",null,200);
        assertEquals(2,count("SELECT COUNT(*) FROM customer_security_event WHERE customer_id=? AND kind='SESSION_REVOKED'",c.id()));
    }
    @Test void mobileCanRevokeWebAndRefreshTouchesDeviceAtMostEveryTenMinutes()throws Exception{
        var c=customer();String d=uuid();var tokens=data(app(null,"POST","/auth/login",credentials(c,d,PASSWORD),200));String access=tokens.path("accessToken").asText();
        var before=jdbc.queryForObject("SELECT last_seen_at FROM customer_login_device WHERE customer_id=? AND realm='APP'",LocalDateTime.class,c.id());
        var rotated=data(app(null,"POST","/auth/refresh",Map.of("refreshToken",tokens.path("refreshToken").asText()),200));
        assertEquals(before,jdbc.queryForObject("SELECT last_seen_at FROM customer_login_device WHERE customer_id=? AND realm='APP'",LocalDateTime.class,c.id()));
        jdbc.update("UPDATE customer_login_device SET last_seen_at=CURRENT_TIMESTAMP(6)-INTERVAL 11 MINUTE WHERE customer_id=? AND realm='APP'",c.id());
        tokens=data(app(null,"POST","/auth/refresh",Map.of("refreshToken",rotated.path("refreshToken").asText()),200));access=tokens.path("accessToken").asText();
        assertTrue(jdbc.queryForObject("SELECT last_seen_at>CURRENT_TIMESTAMP(6)-INTERVAL 1 MINUTE FROM customer_login_device WHERE customer_id=? AND realm='APP'",Boolean.class,c.id()));
        app(access,"POST","/security/sessions/revoke-others",Map.of("requestId",uuid()),200);ok(c,"GET","/customer/me",null,401);
        var list=data(app(access,"GET","/security/sessions",null,200));assertEquals(1,list.size());assertTrue(list.get(0).path("current").asBoolean());assertEquals("Figura App／Android",list.get(0).path("clientSummary").asText());assertEquals("127.0.0.0/24",list.get(0).path("ipMasked").asText());
    }
    @Test void newDeviceNoticeIsSafeDoesNotRepeatAndSecurityInboxCannotBeDisabled()throws Exception{
        var c=customer();assertEquals(0,count("SELECT COUNT(*) FROM customer_security_event WHERE customer_id=?",c.id()));String d=uuid();
        ok(guest(),"POST","/customer/auth/login",credentials(c,d,PASSWORD),200);ok(guest(),"POST","/customer/auth/login",credentials(c,d,PASSWORD),200);app(null,"POST","/auth/login",credentials(c,d,PASSWORD),200);
        assertEquals(1,count("SELECT COUNT(*) FROM customer_security_event WHERE customer_id=? AND kind='LOGIN_NEW_DEVICE'",c.id()));
        var box=jdbc.queryForMap("SELECT id,payload FROM notification_outbox WHERE recipient_ref=? AND event_kind='SECURITY_LOGIN_NEW_DEVICE'",c.id());var payload=json.readTree(box.get("payload").toString());var fields=new HashSet<String>();payload.fieldNames().forEachRemaining(fields::add);assertEquals(Set.of("time","clientSummary","ipMasked"),fields);
        var pref=data(ok(c,"GET","/customer/notification-preferences",null,200));
        ok(c,"PUT","/customer/notification-preferences",Map.of("expectedVersion",pref.path("version").asInt(),"channels",List.of(Map.of("category","SECURITY","channel","INBOX","enabled",false))),409);
        ok(c,"PUT","/customer/notification-preferences",Map.of("expectedVersion",pref.path("version").asInt(),"emailEnabled",false,"orderUpdates",false,"productAlerts",false),200);
        assertTrue(center.channelEnabled(c.id(),"SECURITY","EMAIL"));
        jdbc.update("UPDATE customer SET email_verified_at=CURRENT_TIMESTAMP(6) WHERE id=?",c.id());
        assertEquals(Boolean.TRUE,new org.springframework.transaction.support.TransactionTemplate(tm).execute(s->emailer.onSent(c.id(),"SECURITY_LOGIN_NEW_DEVICE",box.get("payload").toString(),null)));
        assertEquals(1,count("SELECT COUNT(*) FROM customer_mock_email WHERE customer_id=? AND purpose='NOTIFY'",c.id()));
        assertEquals(1,data(ok(c,"GET","/customer/security/events",null,200)).size());assertEquals(0,data(ok(customer(),"GET","/customer/security/events",null,200)).size());
    }
    @Test void passwordResetKeepsMfaInvalidatesPendingChallengeAndRecordsEvent()throws Exception{
        var c=customer();var codes=enroll(c).path("codes");var pending=challenge(c,uuid(),false);
        ok(guest(),"POST","/customer/auth/password/forgot",Map.of("email",email(c)),200);
        String link=jdbc.queryForObject("SELECT link FROM customer_mock_email WHERE customer_id=? AND purpose='RESET' ORDER BY created_at DESC LIMIT 1",String.class,c.id());String next="p11-new-test-password-2026";
        ok(guest(),"POST","/customer/auth/password/reset",Map.of("token",link.substring(link.indexOf("#token=")+7),"password",next),200);
        ok(guest(),"POST","/customer/auth/login/mfa",Map.of("challenge",pending.path("challenge").asText(),"code",codes.get(0).asText()),401);
        assertEquals(1,count("SELECT COUNT(*) FROM customer_mfa WHERE customer_id=? AND enabled=TRUE",c.id()));assertEquals(1,count("SELECT COUNT(*) FROM customer_security_event WHERE customer_id=? AND kind='PASSWORD_CHANGED'",c.id()));
        var r=ok(guest(),"POST","/customer/auth/login",credentials(c,uuid(),next),200);assertTrue(data(r).path("mfaRequired").asBoolean());ok(c,"GET","/customer/me",null,401);
    }
    @Test void oidcBothRealmsRequireMfaAndNeverIssueSessionBeforeChallenge()throws Exception{
        var c=customer();String subject=uuid();jdbc.update("INSERT INTO customer_identity(id,customer_id,provider,subject) VALUES(?,?,'google',?)",uuid(),c.id(),subject);var codes=enroll(c).path("codes");
        for(boolean mobile:List.of(false,true)){
            String d=uuid(),verifier="p11-test-pkce-verifier-value-long-enough-2026";String pkce=Base64.getUrlEncoder().withoutPadding().encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
            var input=new HashMap<String,Object>();input.put("intent","LOGIN");input.put("deviceId",d);input.put("returnTo","/shop");if(mobile)input.put("codeChallenge",pkce);
            var start=mobile?app(null,"POST","/auth/oidc/google/start",input,200):ok(guest(),"POST","/customer/auth/oidc/google/start",input,200);
            var authorized=issuer.authorize(data(start).path("authorizationUrl").asText(),subject,email(c));MvcResult callback;
            if(mobile)callback=app(null,"POST","/auth/oidc/google/callback",Map.of("state",authorized.get("state"),"code",authorized.get("code"),"codeVerifier",verifier),200);
            else callback=ok(new Client("",List.of(cookie(start,OidcService.FLOW_COOKIE)),""),"GET","/customer/auth/oidc/google/callback?state="+authorized.get("state")+"&code="+authorized.get("code"),null,200);
            var result=data(callback);assertEquals("MFA_REQUIRED",result.path("status").asText());assertTrue(result.path("mfaRequired").asBoolean());assertTrue(result.path("session").isNull());
            assertNull(redis.opsForValue().get((mobile?"shop:customer:mobile:session:":"shop:customer:session:")+c.id()+":"+d));assertTrue(callback.getResponse().getHeaders("Set-Cookie").stream().noneMatch(v->v.startsWith("customer")));
            var finish=Map.of("challenge",result.path("challenge").asText(),"code",codes.get(mobile?1:0).asText());if(mobile)app(null,"POST","/auth/login/mfa",finish,200);else ok(guest(),"POST","/customer/auth/login/mfa",finish,200);
        }
    }
}
