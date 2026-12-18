package dev.jackteng.figura;

import dev.jackteng.figura.config.MaintenanceMode;
import dev.jackteng.figura.config.SchedulingConfig;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.scheduling.support.ScheduledMethodRunnable;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Item B: maintenance read-only mode on the real application context.
 * Every @Scheduled job is known and paused, every write request is refused with 503, reads keep working,
 * and the tables those requests would write are unchanged; after switching off, jobs run again.
 * (A whole-schema CHECKSUM is not stable in a shared test DB with other cached contexts; the CD checks it in production.)
 */
@org.springframework.boot.test.context.SpringBootTest(properties = "shop.orders.expiry-delay-ms=600000")
@org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE)
@org.springframework.test.context.ActiveProfiles("demo")
@EnabledIfEnvironmentVariable(named = "SHOP_MYSQL_INTEGRATION", matches = "true")
class MaintenanceIntegrationTest extends ShopIntegrationSupport {
    @Autowired MaintenanceMode mode;
    @Autowired List<ScheduledTaskHolder> holders;

    @AfterEach void off() { mode.off("TEST"); }

    private Map<String, Runnable> jobs() {
        var out = new TreeMap<String, Runnable>();
        for (var h : holders) for (var t : h.getScheduledTasks())
            if (t.getTask().getRunnable() instanceof ScheduledMethodRunnable r) out.put(SchedulingConfig.jobName(r), r);
        return out;
    }
    private long count(String table) { return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class); }
    /** Tables the refused requests below would write; background jobs of other cached test contexts never touch them. */
    private static final List<String> TOUCHED = List.of("customer", "customer_login_device", "customer_security_event", "export_audit", "customer_referral");
    private Map<String, Long> counts() {
        var existing = new HashSet<>(jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE()", String.class));
        var out = new TreeMap<String, Long>();
        for (String t : TOUCHED) if (existing.contains(t)) out.put(t, count(t));
        return out;
    }

    @Test void theRealSchedulerRunsJobsThroughTheGuard() throws Exception {
        // ImageCleanupService.run has no initial delay: the context's own scheduler has already started it via the wrapper.
        long deadline = System.currentTimeMillis() + 10_000;
        while (mode.workers().get("ImageCleanupService.run").lastStartedAt() == null && System.currentTimeMillis() < deadline) Thread.sleep(100);
        assertNotNull(mode.workers().get("ImageCleanupService.run").lastStartedAt(), "a real scheduled run was tracked by the maintenance guard");
    }

    @Test void everyScheduledJobIsKnownToTheMaintenanceList() {
        var found = jobs().keySet();
        assertFalse(found.isEmpty());
        assertTrue(MaintenanceMode.JOBS.containsAll(found), "unlisted @Scheduled job(s): " + new TreeSet<>(found) + " vs " + MaintenanceMode.JOBS);
        // Exact equality (including conditional job beans absent here) is checked by MaintenanceModeTest's classpath scan.
    }

    @Test void readOnlyRefusesWritesSkipsJobsAndKeepsEveryTableUnchanged() throws Exception {
        var guest = guest();
        mode.on(10, "TEST");
        // Let any run admitted before on() finish, as the CD does before taking its fingerprint.
        long deadline = System.currentTimeMillis() + 30_000;
        while (!Boolean.TRUE.equals(mode.status().get("idle")) && System.currentTimeMillis() < deadline) Thread.sleep(100);
        assertEquals(true, mode.status().get("idle"));
        var before = counts();
        var jobs = jobs();
        for (var e : jobs.entrySet()) {
            var started = mode.workers().get(e.getKey()).lastStartedAt();
            SchedulingConfig.guard(e.getValue(), mode).run();
            assertNotNull(mode.workers().get(e.getKey()).lastSkippedAt(), e.getKey() + " skipped");
            assertEquals(started, mode.workers().get(e.getKey()).lastStartedAt(), e.getKey() + " did not start while read-only");
        }
        var login = call(guest, "POST", "/customer/auth/login", Map.of("identifier", "nobody@example.test", "password", "not-a-real-password-1"));
        assertEquals(503, login.getResponse().getStatus());
        assertNotNull(login.getResponse().getHeader("Retry-After"));
        assertEquals(MaintenanceMode.ERROR_CODE, json.readTree(text(login)).path("errorCode").asText());
        assertEquals(503, call(guest, "POST", "/admin/login", Map.of()).getResponse().getStatus());
        assertEquals(503, call(guest, "POST", "/customer/auth/register", Map.of()).getResponse().getStatus());
        assertEquals(503, call(guest, "PUT", "/customer/cart/items/" + uuid(), Map.of()).getResponse().getStatus());
        assertEquals(503, call(guest, "POST", "/payments/mock/callback", Map.of()).getResponse().getStatus());
        assertEquals(503, call(guest, "GET", "/customer/auth/oidc/google/callback?code=x&state=y", null).getResponse().getStatus());
        assertEquals(503, call(guest, "GET", "/admin/exports/orders.csv", null).getResponse().getStatus());
        assertEquals(200, call(guest, "GET", "/catalog/products", null).getResponse().getStatus(), "reads keep working");
        assertEquals(200, call(null, "GET", "/auth/csrf", null).getResponse().getStatus());
        var status = mode.status();
        assertEquals(true, status.get("readOnly")); assertEquals(true, status.get("idle")); assertEquals(0, status.get("activeWriteRequests"));
        assertEquals(503, call(guest, "GET", "/customer/referral", null).getResponse().getStatus());
        assertEquals(before, counts(), "no refused request wrote anything");

        // Switched off: the same jobs run again (the guard lets them start).
        mode.off("TEST");
        assertTrue(mode.beginJob("PrivacyService.expireExports")); mode.endJob("PrivacyService.expireExports");
        assertNotNull(mode.workers().get("PrivacyService.expireExports").lastStartedAt());
        assertNotEquals(503, call(guest(), "POST", "/customer/auth/login", Map.of("identifier", "nobody@example.test", "password", "not-a-real-password-1")).getResponse().getStatus());
    }
}
