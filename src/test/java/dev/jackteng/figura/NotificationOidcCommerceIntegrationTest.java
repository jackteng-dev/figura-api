package dev.jackteng.figura;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jackteng.figura.service.*;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MvcResult;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Opt-in only. Isolated MySQL/Redis; all OIDC HTTP stays at the in-test 127.0.0.1 issuer. */
@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
@SpringBootTest(properties={"shop.oidc.enabled=true","shop.oidc.allow-loopback-http=true","shop.push.worker-enabled=true",
    "shop.push.fixed-delay-ms=3600000","shop.push.web.enabled=false","SHOP_PUSH_DEVICE_KEY=p6-integration-only-private-encryption-secret"})
class NotificationOidcCommerceIntegrationTest extends FinanceIntegrationSupport {
    private static LocalOidcIssuer issuer;
    @DynamicPropertySource static void oidc(DynamicPropertyRegistry registry)throws Exception{
        issuer=new LocalOidcIssuer();registry.add("shop.oidc.google.issuer",issuer::issuer);registry.add("shop.oidc.google.client-id",()->"local-client");registry.add("shop.oidc.google.client-secret",()->"local-secret");
        registry.add("shop.oidc.google.redirect-uri",()->issuer.issuer()+"/callback");registry.add("shop.oidc.google.mobile-redirect-uri",()->"figura-test://oidc/callback");
        registry.add("shop.oidc.line.issuer",issuer::issuer);registry.add("shop.oidc.line.client-id",()->"incomplete");
    }
    @AfterAll static void close(){if(issuer!=null)issuer.close();}
    @Autowired CustomerSessionService customerSessions;
    @Autowired PushDispatcher dispatcher;
    @Autowired PushDeviceCipher cipher;
    @Autowired NotificationCenterService center;
    @Autowired PrivacyService privacy;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;
    @SpyBean MockPushProvider push;
    @SpyBean dev.jackteng.figura.mapper.FulfillmentMapper authorization;
    @AfterEach void notificationCleanup(){reset(push,authorization);var limits=redis.keys("shop:oidc:start-limit:*");if(limits!=null&&!limits.isEmpty())redis.delete(limits);for(String owner:customers){jdbc.update("UPDATE customer_push_device SET enabled=FALSE WHERE customer_id=?",owner);jdbc.update("UPDATE push_delivery p JOIN customer_push_device d ON d.id=p.device_id SET p.status='SKIPPED',p.next_attempt_at=NULL WHERE d.customer_id=? AND p.status IN ('PENDING','FAILED')",owner);var keys=redis.keys("shop:customer:reauth:"+owner+":*");if(keys!=null&&!keys.isEmpty())redis.delete(keys);}}
    // Web flows are bound to the starting browser: keep each flow's binding cookie so callback() can present it.
    private final Map<String,Cookie> flowCookies=new java.util.concurrent.ConcurrentHashMap<>();
    private JsonNode start(Client c,String intent,String device)throws Exception{var r=ok(c,"POST","/customer/auth/oidc/google/start",Map.of("intent",intent,"returnTo","/shop/orders","deviceId",device),200);var started=data(r);flowCookies.put(started.path("state").asText(),cookie(r,"figura_oidc_flow"));return started;}
    private Map<String,String> authorize(JsonNode started,String subject,String email)throws Exception{return issuer.authorize(started.path("authorizationUrl").asText(),subject,email);}
    private MvcResult callback(Client c,Map<String,String> code,int status)throws Exception{var flow=flowCookies.get(code.get("state"));var client=flow==null?c:new Client(c==null?"":c.csrf(),java.util.stream.Stream.concat(c==null?java.util.stream.Stream.<Cookie>empty():c.cookies().stream(),java.util.stream.Stream.of(flow)).toList(),c==null?"":c.id());return ok(client,"GET","/customer/auth/oidc/google/callback?code="+code.get("code")+"&state="+code.get("state"),null,status);}
    @Test void providerKeyRotationRefreshesJwksOnce()throws Exception{
        var c=customer();String subject=link(c);issuer.rotate();
        // The cached JWKS lacks the new kid: one bounded refresh lets the valid login through.
        assertEquals("LOGGED_IN",data(callback(null,authorize(start(guest(),"LOGIN",uuid()),subject,email(c)),200)).path("status").asText());
    }
    @Test void webCallbackFromAnotherBrowserIsRejected()throws Exception{
        // Login CSRF: an attacker's own code+state replayed in a victim browser (no or a different flow cookie) must not sign anyone in.
        var c=customer();String subject=link(c);var code=authorize(start(guest(),"LOGIN",uuid()),subject,email(c));
        var other=ok(guest(),"POST","/customer/auth/oidc/google/start",Map.of("intent","LOGIN","returnTo","/shop","deviceId",uuid()),200);
        // Cookie path must include the servlet context path, or browsers never send it back on the callback.
        assertTrue(other.getResponse().getHeaders("Set-Cookie").stream().anyMatch(v->v.startsWith("figura_oidc_flow=")&&v.contains("Path=/;")&&v.contains("HttpOnly")&&v.contains("SameSite=Lax")));
        var victim=new Client("",List.of(cookie(other,"figura_oidc_flow")),"");
        var r=ok(victim,"GET","/customer/auth/oidc/google/callback?code="+code.get("code")+"&state="+code.get("state"),null,401);
        assertTrue(r.getResponse().getHeaders("Set-Cookie").stream().noneMatch(v->v.startsWith("customerAccessToken=")&&!v.startsWith("customerAccessToken=;")));
        ok(null,"GET","/customer/auth/oidc/google/callback?code="+code.get("code")+"&state="+code.get("state"),null,401);
    }
    private String email(Client c){return jdbc.queryForObject("SELECT email FROM customer WHERE id=?",String.class,c.id());}
    private void reauth(Client c)throws Exception{ok(c,"POST","/customer/auth/reauth",Map.of("password","test-shop-password-2026"),200);}
    private String link(Client c)throws Exception{reauth(c);String subject=uuid();var code=authorize(start(c,"LINK",uuid()),subject,email(c));assertEquals("LINKED",data(callback(null,code,200)).path("status").asText());return subject;}
    private JsonNode device(Client c,String suffix)throws Exception{return data(ok(c,"POST","/customer/push-devices",deviceInput(uuid(),suffix),200));}
    private Map<String,Object> deviceInput(String request,String suffix){return Map.of("requestId",request,"kind","FCM","token","p6-integration-secret-"+suffix,"label","合成裝置");}
    private String notification(Client c,String product,LocalDateTime created){String id=uuid();jdbc.update("INSERT INTO notification_outbox(id,event_kind,source_id,product_id,recipient_ref,payload,created_at) VALUES(?,'RESTOCK',?,?,?,'{}',?)",id,uuid(),product,c.id(),created);return id;}
    private String delivery(String box,String device){return jdbc.queryForObject("SELECT id FROM push_delivery WHERE outbox_id=? AND device_id=?",String.class,box,device);}
    private LocalDateTime databaseNow(){return jdbc.queryForObject("SELECT CURRENT_TIMESTAMP(6)",LocalDateTime.class);}

    @Test void providersHideIncompleteAndUnconfiguredWithoutNetworkCalls()throws Exception{var p=data(ok(null,"GET","/customer/auth/oidc/providers",null,200));assertEquals(List.of("google"),json.convertValue(p,new com.fasterxml.jackson.core.type.TypeReference<List<String>>(){}));ok(guest(),"POST","/customer/auth/oidc/line/start",Map.of("intent","LOGIN"),404);}
    @Test void linkedLoginIssuesNormalCookieSessionAndStateIsOneUse()throws Exception{
        var c=customer();String subject=link(c),device=uuid();var code=authorize(start(guest(),"LOGIN",device),subject,email(c));var result=callback(null,code,200);
        assertEquals("LOGGED_IN",data(result).path("status").asText());assertEquals(c.id(),data(result).path("session").path("id").asText());
        var guest=guest();var signed=new Client(guest.csrf(),List.of(guest.cookies().get(0),cookie(result,"customerAccessToken"),cookie(result,"customerRefreshToken")),c.id());sessions.add("shop:customer:session:"+c.id()+":"+device);
        assertEquals(c.id(),data(ok(signed,"GET","/customer/me",null,200)).path("id").asText());callback(null,code,401);
        var refreshed=ok(signed,"POST","/customer/auth/refresh",null,200);var rotated=new Client(signed.csrf(),List.of(signed.cookies().get(0),cookie(refreshed,"customerAccessToken"),cookie(refreshed,"customerRefreshToken")),c.id());ok(rotated,"POST","/customer/auth/logout",null,200);ok(rotated,"GET","/customer/me",null,401);assertEquals(1,count("SELECT COUNT(*) FROM customer_identity_audit WHERE customer_id=? AND action='LOGIN'",c.id()));
    }
    @Test void unlinkedLoginDoesNotCreateOrMergeEvenWhenEmailMatches()throws Exception{
        var c=customer();long before=count("SELECT COUNT(*) FROM customer");var code=authorize(start(guest(),"LOGIN",uuid()),uuid(),email(c));var result=callback(null,code,200);
        assertEquals("UNLINKED",data(result).path("status").asText());assertEquals(email(c),data(result).path("email").asText());assertTrue(result.getResponse().getHeaders("Set-Cookie").stream().noneMatch(v->v.startsWith("customer")));
        assertEquals(before,count("SELECT COUNT(*) FROM customer"));assertEquals(0,count("SELECT COUNT(*) FROM customer_identity WHERE customer_id=?",c.id()));callback(null,code,401);
    }
    @Test void tokenTamperingRejectsLoginWithoutIdentityOrAuditWrites()throws Exception{
        var c=customer();String subject=link(c);for(String mode:List.of("nonce","audience","issuer","expired","signature")){
            var flow=start(guest(),"LOGIN",uuid());var code=issuer.authorize(flow.path("authorizationUrl").asText()+"&mode="+mode,subject,email(c));callback(null,code,401);callback(null,code,401);
        }assertEquals(0,count("SELECT COUNT(*) FROM customer_identity_audit WHERE customer_id=? AND action='LOGIN'",c.id()));
    }
    @Test void linkRequiresRecentPasswordReauthAndCannotStealOrReplaceIdentity()throws Exception{
        var c=customer();ok(c,"POST","/customer/auth/oidc/google/start",Map.of("intent","LINK"),403);ok(guest(),"POST","/customer/auth/oidc/google/start",Map.of("intent","LINK"),401);
        ok(c,"POST","/customer/auth/reauth",Map.of("password","wrong"),400);ok(c,"GET","/customer/me",null,200);String subject=link(c);
        var other=customer();reauth(other);callback(null,authorize(start(other,"LINK",uuid()),subject,email(c)),401);
        reauth(c);callback(null,authorize(start(c,"LINK",uuid()),uuid(),email(c)),401);assertEquals(1,count("SELECT COUNT(*) FROM customer_identity WHERE customer_id=?",c.id()));
        var keys=redis.keys("shop:customer:reauth:"+c.id()+":*");assertNotNull(keys);redis.delete(keys);ok(c,"DELETE","/customer/identities/google",null,403);
    }
    @Test void revokedSessionInvalidatesInFlightLinkAndDisablesPushDevices()throws Exception{
        var c=customer();device(c,uuid());reauth(c);var code=authorize(start(c,"LINK",uuid()),uuid(),email(c));customerSessions.revokeAll(c.id());
        callback(null,code,401);assertEquals(0,count("SELECT COUNT(*) FROM customer_identity WHERE customer_id=?",c.id()));assertEquals(0,count("SELECT COUNT(*) FROM customer_push_device WHERE customer_id=? AND enabled=TRUE",c.id()));ok(c,"GET","/customer/me",null,401);
    }
    @Test void unlinkRequiresReauthAndPreservesAtLeastOneLoginMethod()throws Exception{
        var c=customer();link(c);reauth(c);String binding=customerSessions.sessionBinding(c.cookies().stream().filter(v->v.getName().equals("customerAccessToken")).findFirst().orElseThrow().getValue(),false);
        String original=jdbc.queryForObject("SELECT password_hash FROM customer WHERE id=?",String.class,c.id());
        try{
            // Synthetic passwordless fixture. Seed only its reauth marker to reach the last-method invariant.
            jdbc.update("UPDATE customer SET password_hash='' WHERE id=?",c.id());redis.opsForValue().set("shop:customer:reauth:"+c.id()+":"+PushDeviceCipher.hash(binding),customerSessions.passwordStamp(c.id()),Duration.ofMinutes(10));
            ok(c,"DELETE","/customer/identities/google",null,409);assertEquals(1,count("SELECT COUNT(*) FROM customer_identity WHERE customer_id=?",c.id()));
        }finally{jdbc.update("UPDATE customer SET password_hash=? WHERE id=?",original,c.id());}
        reauth(c);ok(c,"DELETE","/customer/identities/google",null,200);assertEquals(0,count("SELECT COUNT(*) FROM customer_identity WHERE customer_id=?",c.id()));assertEquals(1,count("SELECT COUNT(*) FROM customer_identity_audit WHERE customer_id=? AND action='UNLINK'",c.id()));
    }
    @Test void mobilePkceChallengeIssuesNormalBearerTokensAndRejectsWrongVerifier()throws Exception{
        var c=customer();String subject=link(c),verifier="v".repeat(43),device=uuid();
        var body=Map.of("intent","LOGIN","deviceId",device,"codeChallenge",OidcTokens.pkce(verifier));
        var started=data(ok(null,"POST","/mobile/customer/auth/oidc/google/start",body,200));var code=authorize(started,subject,email(c));
        var result=ok(null,"POST","/mobile/customer/auth/oidc/google/callback",Map.of("code",code.get("code"),"state",code.get("state"),"codeVerifier",verifier),200);
        var tokens=data(result).path("session");assertEquals(c.id(),tokens.path("customer").path("id").asText());assertFalse(tokens.path("accessToken").asText().isBlank());assertTrue(result.getResponse().getHeaders("Set-Cookie").isEmpty());
        sessions.add("shop:customer:mobile:session:"+c.id()+":"+device);
        var me=mvc.perform(get("/figura/api/mobile/customer/me").contextPath("/figura").servletPath("/api/mobile/customer/me").header("Authorization","Bearer "+tokens.path("accessToken").asText())).andReturn();assertEquals(200,me.getResponse().getStatus());
        var next=data(ok(null,"POST","/mobile/customer/auth/refresh",Map.of("refreshToken",tokens.path("refreshToken").asText()),200));ok(null,"POST","/mobile/customer/auth/logout",Map.of("refreshToken",next.path("refreshToken").asText()),200);
        var second=data(ok(null,"POST","/mobile/customer/auth/oidc/google/start",body,200));var bad=authorize(second,subject,email(c));ok(null,"POST","/mobile/customer/auth/oidc/google/callback",Map.of("code",bad.get("code"),"state",bad.get("state"),"codeVerifier","x".repeat(43)),401);
    }
    @Test void inboxGroupsFilterBeforePaginationAndKeepGlobalBadge() throws Exception {
        var a=admin(); var c=customer(); var f=fixture(a,1);
        notification(c,f.product(),LocalDateTime.now().minusMinutes(2));
        notification(c,f.product(),LocalDateTime.now().minusMinutes(1));
        var products=data(ok(c,"GET","/customer/notifications?group=PRODUCT&pageSize=1&page=2",null,200));
        assertEquals(2,products.path("total").asInt());
        assertEquals(1,products.path("items").size());
        var orders=data(ok(c,"GET","/customer/notifications?group=ORDERS",null,200));
        assertEquals(0,orders.path("total").asInt());
        assertEquals(2,orders.path("unread").asInt());
        ok(c,"GET","/customer/notifications?group=invalid",null,400);
    }
    @Test void readAllHonorsCutoffReplaysOriginalResultAndIsOwnerScoped()throws Exception{
        var a=admin();var c=customer();var stranger=customer();var f=fixture(a,1);var before=LocalDateTime.now().minusMinutes(1);
        String old=notification(c,f.product(),before.minusSeconds(1)),recent=notification(c,f.product(),before.plusSeconds(1));notification(stranger,f.product(),before.minusSeconds(1));
        assertEquals(2,data(ok(c,"GET","/customer/notifications/unread-count",null,200)).path("unread").asInt());var command=Map.of("requestId",uuid(),"before",before.toString());
        var first=data(ok(c,"POST","/customer/notifications/read-all",command,200));assertEquals(1,first.path("updated").asInt());assertEquals(1,first.path("unread").asInt());notification(c,f.product(),before.minusSeconds(2));
        assertEquals(first,data(ok(c,"POST","/customer/notifications/read-all",command,200)));assertEquals(2,data(ok(c,"GET","/customer/notifications/unread-count",null,200)).path("unread").asInt());
        ok(c,"POST","/customer/notifications/read-all",Map.of("requestId",command.get("requestId"),"before",before.plusDays(1).toString()),409);
        assertNotNull(jdbc.queryForObject("SELECT read_at FROM notification_outbox WHERE id=?",java.sql.Timestamp.class,old));assertNull(jdbc.queryForObject("SELECT read_at FROM notification_outbox WHERE id=?",java.sql.Timestamp.class,recent));assertEquals(1,data(ok(stranger,"GET","/customer/notifications/unread-count",null,200)).path("unread").asInt());
    }
    @Test void concurrentReadAllSameRequestReturnsOneOriginalResult()throws Exception{
        var a=admin();var c=customer();var f=fixture(a,1);LocalDateTime cutoff=databaseNow();notification(c,f.product(),cutoff.minusSeconds(1));notification(c,f.product(),cutoff.minusSeconds(2));
        var command=new dev.jackteng.figura.dto.NotificationCenterPayloads.ReadAll(uuid(),cutoff);var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        try{var results=pool.invokeAll(List.<java.util.concurrent.Callable<dev.jackteng.figura.dto.EngagementPayloads.ReadResult>>of(()->center.readAll(c.id(),command),()->center.readAll(c.id(),command)));
            var first=results.get(0).get(10,java.util.concurrent.TimeUnit.SECONDS);var second=results.get(1).get(10,java.util.concurrent.TimeUnit.SECONDS);assertEquals(first,second);assertEquals(2,first.updated());assertEquals(0,first.unread());
        }finally{pool.shutdownNow();}
        assertEquals(1,count("SELECT COUNT(*) FROM notification_command WHERE customer_id=? AND request_id=?",c.id(),command.requestId()));
    }
    @Test void categoryPreferencesVersionRulesAndLegacyColumnsStayInSync()throws Exception{
        var c=customer();var prefs=data(ok(c,"GET","/customer/notification-preferences",null,200));assertEquals(18,prefs.path("channels").size());for(var channel:prefs.path("channels"))if(channel.path("category").asText().equals("PROMOTION"))assertFalse(channel.path("enabled").asBoolean());
        for(String category:List.of("ORDER","PREORDER"))ok(c,"PUT","/customer/notification-preferences",Map.of("expectedVersion",0,"channels",List.of(Map.of("category",category,"channel","INBOX","enabled",false))),409);
        var next=data(ok(c,"PUT","/customer/notification-preferences",Map.of("expectedVersion",0,"channels",List.of(Map.of("category","PREORDER","channel","EMAIL","enabled",true),Map.of("category","PRODUCT_ALERT","channel","INBOX","enabled",false))),200));assertEquals(1,next.path("version").asInt());assertTrue(next.path("emailEnabled").asBoolean());assertTrue(next.path("orderUpdates").asBoolean());
        ok(c,"PUT","/customer/notification-preferences",Map.of("expectedVersion",0,"emailEnabled",false,"orderUpdates",true,"productAlerts",true),409);
        var legacy=data(ok(c,"PUT","/customer/notification-preferences",Map.of("expectedVersion",1,"emailEnabled",false,"orderUpdates",true,"productAlerts",true),200));for(var channel:legacy.path("channels"))if(channel.path("channel").asText().equals("EMAIL")&&!java.util.Set.of("PROMOTION","SECURITY").contains(channel.path("category").asText()))assertFalse(channel.path("enabled").asBoolean());
    }
    @Test void deviceCapMaskEncryptionOwnershipAndCommandReplay()throws Exception{
        var c=customer();String suffix=uuid(),request=uuid();var input=deviceInput(request,suffix);var first=data(ok(c,"POST","/customer/push-devices",input,200));assertEquals(first,data(ok(c,"POST","/customer/push-devices",input,200)));assertEquals("******"+suffix.substring(suffix.length()-6),first.path("endpoint").asText());
        String stored=jdbc.queryForObject("SELECT endpoint_ciphertext FROM customer_push_device WHERE id=?",String.class,first.path("id").asText());assertFalse(stored.contains("p6-integration-secret"));assertTrue(cipher.decrypt(c.id(),first.path("id").asText(),stored).contains("p6-integration-secret-"+suffix));
        for(int i=1;i<10;i++)device(c,uuid());ok(c,"POST","/customer/push-devices",deviceInput(uuid(),uuid()),409);var other=customer();ok(other,"DELETE","/customer/push-devices/"+first.path("id").asText(),null,404);ok(other,"POST","/customer/push-devices",deviceInput(uuid(),suffix),409);
        ok(c,"POST","/customer/push-devices",deviceInput(request,uuid()),409);ok(c,"DELETE","/customer/push-devices/"+first.path("id").asText(),null,200);device(c,uuid());assertEquals(10,count("SELECT COUNT(*) FROM customer_push_device WHERE customer_id=? AND enabled=TRUE",c.id()));
    }
    @Test void dispatcherMockIsIdempotentAndGoneDisablesDevice()throws Exception{
        var a=admin();var c=customer();var f=fixture(a,1);String d=device(c,uuid()).path("id").asText(),box=notification(c,f.product(),databaseNow());assertTrue(dispatcher.expandOne(box));assertFalse(dispatcher.expandOne(box));String id=delivery(box,d);
        assertTrue(dispatcher.runOne(id));assertFalse(dispatcher.runOne(id));assertEquals(1,count("SELECT COUNT(*) FROM mock_push_receipt WHERE delivery_key=?",id));assertEquals("SENT",jdbc.queryForObject("SELECT status FROM push_delivery WHERE id=?",String.class,id));
        String second=notification(c,f.product(),databaseNow());dispatcher.expandOne(second);String gone=delivery(second,d);doReturn(PushProvider.Outcome.GONE).when(push).send(eq(gone),anyString(),anyString());assertTrue(dispatcher.runOne(gone));assertEquals("DEAD",jdbc.queryForObject("SELECT status FROM push_delivery WHERE id=?",String.class,gone));assertFalse(jdbc.queryForObject("SELECT enabled FROM customer_push_device WHERE id=?",Boolean.class,d));assertFalse(dispatcher.runOne(gone));
    }
    @Test void webPushEncryptsEndpointP256dhAndAuthAndOnlyReturnsMaskedSuffix()throws Exception{
        var c=customer();byte[] key=new byte[65],auth=new byte[16];new java.security.SecureRandom().nextBytes(key);key[0]=4;new java.security.SecureRandom().nextBytes(auth);
        String p256dh=Base64.getUrlEncoder().withoutPadding().encodeToString(key),secret=Base64.getUrlEncoder().withoutPadding().encodeToString(auth),endpoint="https://push.example.test/subscription/"+uuid();
        var response=ok(c,"POST","/customer/push-devices",Map.of("requestId",uuid(),"kind","WEB_PUSH","endpoint",endpoint,"p256dh",p256dh,"auth",secret,"label","合成瀏覽器訂閱"),200);var view=data(response);String body=text(response);
        assertFalse(body.contains(endpoint));assertFalse(body.contains(p256dh));assertFalse(body.contains(secret));assertEquals(PushDeviceCipher.mask(endpoint),view.path("endpoint").asText());
        String ciphertext=jdbc.queryForObject("SELECT endpoint_ciphertext FROM customer_push_device WHERE id=?",String.class,view.path("id").asText());String plain=cipher.decrypt(c.id(),view.path("id").asText(),ciphertext);
        assertTrue(plain.contains(endpoint));assertTrue(plain.contains(p256dh));assertTrue(plain.contains(secret));assertFalse(ciphertext.contains(endpoint));assertFalse(ciphertext.contains(p256dh));assertFalse(ciphertext.contains(secret));
        ok(c,"POST","/customer/push-devices",Map.of("requestId",uuid(),"kind","WEB_PUSH","endpoint","http://invalid.test","p256dh",p256dh,"auth",secret,"label","invalid"),400);
    }
    @Test void dispatcherBackoffStopsAtFiveAndPreferencesSkipDelivery()throws Exception{
        var a=admin();var c=customer();var f=fixture(a,1);String d=device(c,uuid()).path("id").asText(),box=notification(c,f.product(),databaseNow());dispatcher.expandOne(box);String id=delivery(box,d);doReturn(PushProvider.Outcome.RETRY).when(push).send(eq(id),anyString(),anyString());
        for(int attempt=1;attempt<=5;attempt++){if(attempt>1)jdbc.update("UPDATE push_delivery SET next_attempt_at=CURRENT_TIMESTAMP(6) WHERE id=?",id);assertTrue(dispatcher.runOne(id));assertEquals(attempt,count("SELECT attempts FROM push_delivery WHERE id=?",id));if(attempt<5)assertFalse(dispatcher.runOne(id));}assertEquals("DEAD",jdbc.queryForObject("SELECT status FROM push_delivery WHERE id=?",String.class,id));assertFalse(dispatcher.runOne(id));
        String second=notification(c,f.product(),databaseNow());dispatcher.expandOne(second);String skipped=delivery(second,d);ok(c,"PUT","/customer/notification-preferences",Map.of("expectedVersion",0,"channels",List.of(Map.of("category","PRODUCT_ALERT","channel","PUSH","enabled",false))),200);assertTrue(dispatcher.runOne(skipped));assertEquals("SKIPPED",jdbc.queryForObject("SELECT status FROM push_delivery WHERE id=?",String.class,skipped));
    }
    @Test void providerAcceptanceSurvivesCallerRollbackAndRetriesSameDeliveryKey()throws Exception{
        var a=admin();var c=customer();var f=fixture(a,1);String d=device(c,uuid()).path("id").asText(),box=notification(c,f.product(),databaseNow());dispatcher.expandOne(box);String id=delivery(box,d);
        new org.springframework.transaction.support.TransactionTemplate(transactions).executeWithoutResult(status->{assertTrue(dispatcher.runOne(id));status.setRollbackOnly();});
        assertEquals("PENDING",jdbc.queryForObject("SELECT status FROM push_delivery WHERE id=?",String.class,id));assertEquals(1,count("SELECT COUNT(*) FROM mock_push_receipt WHERE delivery_key=?",id));
        assertTrue(dispatcher.runOne(id));assertEquals("SENT",jdbc.queryForObject("SELECT status FROM push_delivery WHERE id=?",String.class,id));assertEquals(1,count("SELECT COUNT(*) FROM mock_push_receipt WHERE delivery_key=?",id));assertEquals(1,count("SELECT attempts FROM push_delivery WHERE id=?",id));
    }
    @Test void staffReadOnlyRoutesRecheckPermissionsAndNeverReturnIdentitySubject()throws Exception{
        var c=customer();String subject=link(c);var admin=admin();var staff=staffClient();ok(staff,"GET","/admin/push-deliveries",null,200);
        String view=text(ok(staff,"GET","/admin/customers/"+c.id()+"/identities",null,200));assertTrue(view.contains("google"));assertFalse(view.contains(subject));assertFalse(view.contains(email(c)));ok(c,"GET","/admin/push-deliveries",null,401);
        doReturn(List.of()).when(authorization).lockPermission(Integer.parseInt(admin.id()),"identities.read");ok(admin,"GET","/admin/customers/"+c.id()+"/identities",null,403);
        doReturn(List.of()).when(authorization).lockPermission(Integer.parseInt(admin.id()),"push.deliveries.list");ok(admin,"GET","/admin/push-deliveries",null,403);
    }
    /** Item F: an email the provider has not verified is never returned for prefill and never stored on a link. */
    @Test void unverifiedProviderEmailIsIgnored()throws Exception{
        var c=customer();
        var login=start(guest(),"LOGIN",uuid());
        var code=issuer.authorize(login.path("authorizationUrl").asText()+"&email_verified=false",uuid(),email(c));
        var result=data(callback(null,code,200));
        assertEquals("UNLINKED",result.path("status").asText());assertTrue(result.path("email").isNull()||result.path("email").isMissingNode(),"no prefill from an unverified email");
        reauth(c);var link=start(c,"LINK",uuid());String subject=uuid();
        var linkCode=issuer.authorize(link.path("authorizationUrl").asText()+"&email_verified=false",subject,email(c));
        assertEquals("LINKED",data(callback(null,linkCode,200)).path("status").asText());
        assertNull(jdbc.queryForObject("SELECT email FROM customer_identity WHERE customer_id=? AND subject=?",String.class,c.id(),subject));
        assertFalse(jdbc.queryForObject("SELECT email_verified FROM customer_identity WHERE customer_id=? AND subject=?",Boolean.class,c.id(),subject));
    }

    // ---------------------------------------------------------------- item E: push token lifecycle and marketing consent
    private String ciphertext(String device){return jdbc.queryForObject("SELECT endpoint_ciphertext FROM customer_push_device WHERE id=?",String.class,device);}
    private boolean enabled(String device){return Boolean.TRUE.equals(jdbc.queryForObject("SELECT enabled FROM customer_push_device WHERE id=?",Boolean.class,device));}

    @Test void logoutDisablesOnlyTheCallersListedDevicesAndDropsTheirEndpoints()throws Exception{
        var c=customer();var other=customer();
        String mine=device(c,uuid()).path("id").asText(),kept=device(c,uuid()).path("id").asText(),foreign=device(other,uuid()).path("id").asText();
        assertFalse(ciphertext(mine).isEmpty());
        ok(c,"POST","/customer/auth/logout",Map.of("pushDeviceIds",List.of(mine,foreign,"not-a-uuid")),200);
        assertFalse(enabled(mine));assertEquals("",ciphertext(mine),"a logged-out browser's token is unusable, not just skipped");
        assertTrue(enabled(kept),"devices not listed by this browser stay active");
        assertTrue(enabled(foreign));assertFalse(ciphertext(foreign).isEmpty(),"another customer's device is never touched");
        // A stale refresh token (already logged out) cannot disable devices.
        var e=customer();String x=device(e,uuid()).path("id").asText(),y=device(e,uuid()).path("id").asText();
        ok(e,"POST","/customer/auth/logout",Map.of("pushDeviceIds",List.of(x)),200);assertFalse(enabled(x));
        ok(e,"POST","/customer/auth/logout",Map.of("pushDeviceIds",List.of(y)),200);
        assertTrue(enabled(y),"replaying an old refresh token after logout changes nothing");
        // Old clients send no body: logout still works and changes no device.
        var d=customer();String untouched=device(d,uuid()).path("id").asText();
        ok(d,"POST","/customer/auth/logout",null,200);assertTrue(enabled(untouched));
    }
    @Test void disablingAlwaysDropsTheEncryptedEndpointAndReRegisteringRestoresIt()throws Exception{
        var c=customer();String suffix=uuid();String id=data(ok(c,"POST","/customer/push-devices",deviceInput(uuid(),suffix),200)).path("id").asText();
        ok(c,"DELETE","/customer/push-devices/"+id,null,200);
        assertFalse(enabled(id));assertEquals("",ciphertext(id));
        assertEquals(id,data(ok(c,"POST","/customer/push-devices",deviceInput(uuid(),suffix),200)).path("id").asText(),"same token: same device row");
        assertTrue(enabled(id));assertFalse(ciphertext(id).isEmpty());
        customerSessions.revokeAll(c.id());
        assertFalse(enabled(id));assertEquals("",ciphertext(id),"revoke-all (password reset) also drops the endpoint");
    }
    @Test void legacyDisabledDevicesLoseTheirEndpointInBoundedBatches()throws Exception{
        var c=customer();String d=device(c,uuid()).path("id").asText();
        jdbc.update("UPDATE customer_push_device SET enabled=FALSE WHERE id=?",d);   // disabled by an older version: ciphertext kept
        assertFalse(ciphertext(d).isEmpty());
        for(int i=0;i<50&&!ciphertext(d).isEmpty();i++)privacy.expireExports();   // runs regardless of push/privacy flags
        assertEquals("",ciphertext(d));
    }
    @Test void promotionPushNeedsRecordedMarketingPushConsent()throws Exception{
        var c=customer();var f=fixture(admin(),1);String d=device(c,uuid()).path("id").asText();
        jdbc.update("INSERT INTO customer_notification_channel(customer_id,category,channel,enabled) VALUES(?,'PROMOTION','PUSH',TRUE)",c.id());
        // An outbox needs exactly one parent; the PROMOTION_ event kind decides the category before product_id does.
        java.util.function.Supplier<String> promo=()->{String id=uuid();jdbc.update("INSERT INTO notification_outbox(id,event_kind,source_id,product_id,recipient_ref,payload,created_at) VALUES(?,'PROMOTION_STARTED',?,?,?,'{}',?)",id,uuid(),f.product(),c.id(),databaseNow());return id;};
        String first=promo.get();assertTrue(dispatcher.expandOne(first));
        assertEquals(0,count("SELECT COUNT(*) FROM push_delivery WHERE outbox_id=?",first),"channel preference alone is not marketing consent");
        jdbc.update("INSERT INTO customer_marketing_consent(customer_id,marketing_email,marketing_push) VALUES(?,FALSE,FALSE)",c.id());
        String second=promo.get();dispatcher.expandOne(second);assertEquals(0,count("SELECT COUNT(*) FROM push_delivery WHERE outbox_id=?",second));
        jdbc.update("UPDATE customer_marketing_consent SET marketing_push=TRUE WHERE customer_id=?",c.id());
        String third=promo.get();dispatcher.expandOne(third);assertEquals(1,count("SELECT COUNT(*) FROM push_delivery WHERE outbox_id=? AND device_id=?",third,d));
        // Withdrawn before sending: the pending delivery is skipped, not sent.
        jdbc.update("UPDATE customer_marketing_consent SET marketing_push=FALSE WHERE customer_id=?",c.id());
        String id=delivery(third,d);assertTrue(dispatcher.runOne(id));
        assertEquals("SKIPPED",jdbc.queryForObject("SELECT status FROM push_delivery WHERE id=?",String.class,id));
        assertEquals(0,count("SELECT COUNT(*) FROM mock_push_receipt WHERE delivery_key=?",id));
    }
}
