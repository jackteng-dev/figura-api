package dev.jackteng.figura;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
@SpringBootTest(properties={"shop.customer-mfa.enabled=false","shop.security.login-alerts.enabled=false","shop.security.login-lockout.enabled=false",
    "MFA_ENCRYPTION_KEY=p11-integration-only-private-encryption-key-2026"})
class CustomerAccountSecurityDisabledIntegrationTest extends FinanceIntegrationSupport {
    @Test void flagsOffRetainPasswordLoginAndDoNotAlertOrLock()throws Exception{
        var c=customer();String email=jdbc.queryForObject("SELECT email FROM customer WHERE id=?",String.class,c.id());
        var status=data(ok(c,"GET","/customer/security/mfa",null,200));assertFalse(status.path("available").asBoolean());assertFalse(status.path("enabled").asBoolean());
        ok(c,"POST","/customer/security/mfa/setup",Map.of("password","test-shop-password-2026"),503);
        for(int i=0;i<11;i++)ok(guest(),"POST","/customer/auth/login",Map.of("username",email,"password","wrong","deviceId",uuid()),401);
        var web=ok(guest(),"POST","/customer/auth/login",Map.of("username",email,"password","test-shop-password-2026","deviceId",uuid()),200);
        assertEquals(c.id(),data(web).path("id").asText());assertFalse(data(web).has("mfaRequired"));assertNotNull(cookie(web,"customerAccessToken"));
        String path="/api/mobile/customer/auth/login";var app=mvc.perform(post("/figura"+path).contextPath("/figura").servletPath(path).contentType("application/json").content(json.writeValueAsBytes(Map.of("username",email,"password","test-shop-password-2026","deviceId",uuid())))).andReturn();
        assertEquals(200,app.getResponse().getStatus(),text(app));assertTrue(data(app).hasNonNull("accessToken"));assertFalse(data(app).has("mfaRequired"));
        assertEquals(0,count("SELECT COUNT(*) FROM customer_security_event WHERE customer_id=?",c.id()));assertEquals(0,count("SELECT COUNT(*) FROM notification_outbox WHERE recipient_ref=? AND event_kind LIKE 'SECURITY_%'",c.id()));
        assertEquals(3,count("SELECT COUNT(*) FROM customer_login_device WHERE customer_id=?",c.id()));
    }
    @Test void accountsThatAlreadyHaveMfaStillNeedItWhenEnrolmentIsOff()throws Exception{
        var c=customer();String email=jdbc.queryForObject("SELECT email FROM customer WHERE id=?",String.class,c.id());
        // The challenge step does not decrypt the secret, so a synthetic envelope is enough here.
        jdbc.update("INSERT INTO customer_mfa(customer_id,secret_enc,enabled,generation,last_step) VALUES(?,'v1:synthetic',TRUE,?,0)",c.id(),uuid());
        try{
            var web=ok(guest(),"POST","/customer/auth/login",Map.of("username",email,"password","test-shop-password-2026","deviceId",uuid()),200);
            assertTrue(data(web).path("mfaRequired").asBoolean());assertTrue(web.getResponse().getHeaders("Set-Cookie").stream().noneMatch(v->v.startsWith("customerAccessToken")));
            assertTrue(data(ok(c,"GET","/customer/security/mfa",null,200)).path("enabled").asBoolean());
        }finally{jdbc.update("DELETE FROM customer_mfa WHERE customer_id=?",c.id());}
    }
}
