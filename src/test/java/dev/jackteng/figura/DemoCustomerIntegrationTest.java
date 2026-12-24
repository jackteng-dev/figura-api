package dev.jackteng.figura;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jackteng.figura.config.DemoCustomerSeeder;
import dev.jackteng.figura.service.*;
import org.springframework.web.server.ResponseStatusException;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** 沙盒示範會員：缺少就建立、已存在只核對（含密碼）、不重設、公開示範帳號不能被重設密碼、資料被清空後可補建。 */
@SpringBootTest(properties = {"MOCK_EMAIL_ENABLED=true", "DEMO_CUSTOMER_PASSWORD=" + DemoCustomerIntegrationTest.PASSWORD,
        "DEMO_CUSTOMER_SELF_HEAL=true", "shop.demo.customer-check-delay-ms=3600000"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("demo")
@EnabledIfEnvironmentVariable(named = "SHOP_MYSQL_INTEGRATION", matches = "true")
class DemoCustomerIntegrationTest {
    static final String PASSWORD = "integration-demo-customer-2026";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired DemoCustomerSeeder seeder;
    @Autowired CustomerSessionService sessions;
    @Autowired CustomerMfaService mfa;
    @Autowired CustomerAccountSecurityService security;
    @Autowired PrivacyService privacy;
    @Autowired OidcService oidc;

    @Autowired NotificationCenterService notifications;
    @Autowired EngagementService engagement;

    @Autowired org.springframework.transaction.PlatformTransactionManager manager;

    @Test
    void sharedMemberKeepsSecurityAuditButCannotSeeOrMarkOldAlerts() {
        seeder.ensure();
        String owner = Objects.requireNonNull(demoId());
        // The seeder commits on an independent connection. Open the fixture transaction afterwards.
        new org.springframework.transaction.support.TransactionTemplate(manager).executeWithoutResult(status -> {
            status.setRollbackOnly();
            String event = security.event(owner, "LOGIN_NEW_DEVICE", "WEB", true);
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM customer_security_event WHERE id=?", Integer.class, event));
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM notification_outbox WHERE security_event_id=?", Integer.class, event));
            String old = UUID.randomUUID().toString();
            jdbc.update("INSERT INTO notification_outbox(id,event_kind,source_id,security_event_id,recipient_ref,payload) VALUES(?,'SECURITY_LOGIN_NEW_DEVICE',?,?,?,JSON_OBJECT('clientSummary','hidden'))",
                    old,event,event,owner);
            assertEquals(0, notifications.unread(owner));
            assertEquals(0, engagement.inbox(owner,1,10,false,"ALL").total());
            assertTrue(engagement.inbox(owner,1,10,true,"SECURITY").items().isEmpty());
            assertEquals(0, engagement.markRead(owner,new dev.jackteng.figura.dto.EngagementPayloads.MarkRead(List.of(old),false)).updated());
            assertEquals(0, engagement.markRead(owner,new dev.jackteng.figura.dto.EngagementPayloads.MarkRead(null,true)).updated());
            var readAll = new dev.jackteng.figura.dto.NotificationCenterPayloads.ReadAll(UUID.randomUUID().toString(),java.time.LocalDateTime.now().plusDays(1));
            assertEquals(0, notifications.readAll(owner,readAll).updated());
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM notification_outbox WHERE id=? AND read_at IS NULL",Integer.class,old));
        });
    }

    @Test void sharedMemberCannotChangeSecurityOrRequestDeletion() throws Exception {
        seeder.ensure();
        String id = demoId(), request = UUID.randomUUID().toString();
        assertTrue(sessions.ownProfile(id).sharedDemo());
        var result = post("/customer/auth/login", Map.of("username", DemoCustomerSeeder.EMAIL,
                "password", PASSWORD, "deviceId", request, "rememberMe", false));
        assertTrue(json.readTree(result.getResponse().getContentAsByteArray()).path("data").path("sharedDemo").asBoolean());
        List<Runnable> operations = List.of(
                () -> mfa.status(id), () -> mfa.setup(id, PASSWORD), () -> mfa.enable(id,"unused","000000",request),
                () -> mfa.regenerate(id,"000000",request), () -> mfa.disable(id,PASSWORD,"000000",request),
                () -> security.sessions(id,null), () -> security.events(id), () -> security.revokeOthers(id,null,request),
                () -> privacy.export(id,request,PASSWORD), () -> privacy.download(id,request),
                () -> privacy.requestDeletion(id,request,PASSWORD,"test"), () -> privacy.cancelDeletion(id,request,request),
                () -> oidc.reauth(id,null,PASSWORD));
        for (Runnable op : operations) {
            assertEquals(403,assertThrows(ResponseStatusException.class,op::run).getStatusCode().value());
        }
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM customer_mfa WHERE customer_id=?",Integer.class,id));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM customer_deletion_request WHERE customer_id=?",Integer.class,id));
        assertEquals(200,login(DemoCustomerSeeder.PHONE,PASSWORD));
    }

    private MockHttpServletRequestBuilder path(MockHttpServletRequestBuilder b, String p) { return b.contextPath("/figura").servletPath("/api" + p); }
    private record Guest(String csrf, Cookie cookie) {}
    private Guest guest() throws Exception {
        var r = mvc.perform(path(get("/figura/api/auth/csrf"), "/auth/csrf")).andReturn();
        String h = r.getResponse().getHeaders("Set-Cookie").stream().filter(x -> x.startsWith("XSRF-TOKEN=")).findFirst().orElseThrow();
        return new Guest(json.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data").path("token").asText(),
                new Cookie("XSRF-TOKEN", h.split(";", 2)[0].substring("XSRF-TOKEN=".length())));
    }
    private MvcResult post(String p, Object body) throws Exception {
        var g = guest();
        return mvc.perform(path(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/figura/api" + p), p)
                .cookie(g.cookie()).header("X-XSRF-TOKEN", g.csrf()).contentType("application/json").content(json.writeValueAsBytes(body))).andReturn();
    }
    private int login(String identifier, String password) throws Exception {
        return post("/customer/auth/login", Map.of("username", identifier, "password", password, "deviceId", UUID.randomUUID().toString(), "rememberMe", false)).getResponse().getStatus();
    }
    private String demoId() { return jdbc.queryForList("SELECT id FROM customer WHERE email=?", String.class, DemoCustomerSeeder.EMAIL).stream().findFirst().orElse(null); }
    private void wipeDemo() {
        String id = demoId();
        if (id == null) return;
        jdbc.update("DELETE FROM customer_mock_email WHERE customer_id=?", id);
        jdbc.update("DELETE FROM customer_email_token WHERE customer_id=?", id);
        jdbc.update("DELETE FROM notification_outbox WHERE security_event_id IN (SELECT id FROM customer_security_event WHERE customer_id=?)",id);jdbc.update("DELETE FROM customer_security_event WHERE customer_id=?",id);jdbc.update("DELETE FROM customer_security_command WHERE customer_id=?",id);jdbc.update("DELETE FROM customer_mfa_backup_code WHERE customer_id=?",id);jdbc.update("DELETE FROM customer_mfa WHERE customer_id=?",id);jdbc.update("DELETE FROM customer_login_device WHERE customer_id=?",id);jdbc.update("DELETE FROM customer WHERE id=?", id);
        for (String prefix : List.of("shop:customer:session:", "shop:customer:mobile:session:")) {
            var keys = redis.keys(prefix + id + ":*"); if (keys != null && !keys.isEmpty()) redis.delete(keys);
        }
    }
    @BeforeEach void clean() { wipeDemo(); }
    @AfterEach void cleanup() { wipeDemo(); }

    @Test void createsOnceThenOnlyChecksAndLoginWorksByEmailOrPhone() throws Exception {
        assertEquals(DemoCustomerSeeder.Status.CREATED, seeder.ensure());
        String id = demoId(), hash = jdbc.queryForObject("SELECT password_hash FROM customer WHERE id=?", String.class, id);
        assertEquals(DemoCustomerSeeder.Status.OK, seeder.ensure());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM customer WHERE email=? OR phone=?", Integer.class, DemoCustomerSeeder.EMAIL, DemoCustomerSeeder.PHONE));
        assertEquals(hash, jdbc.queryForObject("SELECT password_hash FROM customer WHERE id=?", String.class, id));
        assertEquals(200, login(DemoCustomerSeeder.EMAIL, PASSWORD));
        assertEquals(200, login("0900-000-000", PASSWORD));
    }

    @Test void passwordOrDataMismatchIsReportedButNeverOverwritten() throws Exception {
        seeder.ensure();
        String id = demoId(), other = new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode("someone-changed-it-2026");
        jdbc.update("UPDATE customer SET password_hash=? WHERE id=?", other, id);
        assertEquals(DemoCustomerSeeder.Status.PASSWORD_MISMATCH, seeder.ensure());
        assertEquals(other, jdbc.queryForObject("SELECT password_hash FROM customer WHERE id=?", String.class, id));
        jdbc.update("UPDATE customer SET phone='0900000009' WHERE id=?", id);
        assertEquals(DemoCustomerSeeder.Status.MISMATCH, seeder.ensure());
        assertThrows(IllegalStateException.class, seeder::ensureAtStartup);
        assertEquals("0900000009", jdbc.queryForObject("SELECT phone FROM customer WHERE id=?", String.class, id));
    }

    @Test void publicDemoAccountCannotBeResetByVisitors() throws Exception {
        seeder.ensure();
        String id = demoId();
        assertEquals(200, post("/customer/auth/password/forgot", Map.of("email", DemoCustomerSeeder.EMAIL)).getResponse().getStatus());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM customer_email_token WHERE customer_id=? AND purpose='RESET'", Integer.class, id));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM customer_mock_email WHERE customer_id=? AND purpose='RESET'", Integer.class, id));
        assertEquals(200, login(DemoCustomerSeeder.EMAIL, PASSWORD));
    }

    @Test void selfHealRecreatesAfterAResetWipedIt() throws Exception {
        seeder.ensure();
        wipeDemo(); // 模擬每日重置清空資料而 API 沒有重啟
        assertNull(demoId());
        seeder.heal();
        assertNotNull(demoId());
        assertEquals(200, login(DemoCustomerSeeder.EMAIL, PASSWORD));
    }

    @Test void existingResetLinkCannotChangeTheDemoPassword() throws Exception {
        seeder.ensure();
        byte[] raw = new byte[32]; new java.security.SecureRandom().nextBytes(raw);
        // 與 CustomerEmailService.issue() 相同格式：32 bytes → Base64 URL 無 padding（43 字元），確保測到的是示範帳號保護而不是格式錯誤
        String id = demoId(), token = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        assertEquals(43, token.length());
        String hash = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        jdbc.update("INSERT INTO customer_email_token(id,customer_id,purpose,token_hash,email,expires_at) VALUES(?,?,'RESET',?,?,?)",
                UUID.randomUUID().toString(), id, hash, DemoCustomerSeeder.EMAIL, java.time.LocalDateTime.now().plusMinutes(30));
        assertEquals(400, post("/customer/auth/password/reset", Map.of("token", token, "password", "visitor-new-password-2026")).getResponse().getStatus());
        assertEquals(200, login(DemoCustomerSeeder.EMAIL, PASSWORD));
    }

    @Test void passwordMismatchDoesNotStopStartup() {
        seeder.ensure();
        jdbc.update("UPDATE customer SET password_hash=? WHERE email=?", new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode("someone-changed-it-2026"), DemoCustomerSeeder.EMAIL);
        assertEquals(DemoCustomerSeeder.Status.PASSWORD_MISMATCH, assertDoesNotThrow(seeder::ensureAtStartup));
    }

    @Test void concurrentChecksCreateExactlyOnceWithoutFalseAlarms() throws Exception {
        var pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            var start = new java.util.concurrent.CountDownLatch(1);
            var futures = new ArrayList<java.util.concurrent.Future<DemoCustomerSeeder.Status>>();
            for (int i = 0; i < 4; i++) futures.add(pool.submit(() -> { start.await(); return seeder.ensure(); }));
            start.countDown();
            var statuses = new ArrayList<DemoCustomerSeeder.Status>();
            for (var f : futures) statuses.add(f.get());
            assertEquals(1, statuses.stream().filter(x -> x == DemoCustomerSeeder.Status.CREATED).count(), statuses.toString());
            assertTrue(statuses.stream().allMatch(x -> x == DemoCustomerSeeder.Status.CREATED || x == DemoCustomerSeeder.Status.OK), statuses.toString());
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM customer WHERE email=? OR phone=?", Integer.class, DemoCustomerSeeder.EMAIL, DemoCustomerSeeder.PHONE));
        } finally { pool.shutdownNow(); }
    }

    @Test void visitorsCannotRegisterTheDemoEmailOrPhone() throws Exception {
        String other = "visitor-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test";
        assertEquals(409, post("/customer/auth/register", Map.of("email", DemoCustomerSeeder.EMAIL, "phone", "09" + String.format("%08d", new Random().nextInt(100_000_000)), "password", "visitor-password-2026")).getResponse().getStatus());
        assertEquals(409, post("/customer/auth/register", Map.of("email", other, "phone", "0900-000-000", "password", "visitor-password-2026")).getResponse().getStatus());
        assertNull(demoId());
    }

    @Test void protectionOnlyAppliesToTheDemoProfileWithAPassword() {
        var demo = new org.springframework.mock.env.MockEnvironment(); demo.setActiveProfiles("demo");
        var prod = new org.springframework.mock.env.MockEnvironment();
        assertTrue(DemoCustomerSeeder.protects(demo, PASSWORD));
        assertFalse(DemoCustomerSeeder.protects(demo, ""));
        assertFalse(DemoCustomerSeeder.protects(prod, PASSWORD));
    }
}
