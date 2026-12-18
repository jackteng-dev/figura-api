package dev.jackteng.figura.config;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;
import java.util.*;
import java.time.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

/** Item B: read-only state, TTL expiry, start-up modes, job guard and write-request classification (no database). */
class MaintenanceModeTest {
    static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-17T00:00:00Z");
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return now; }
    }

    @Test void offByDefaultAndTimedPeriodsExpireByThemselves() {
        var clock = new MutableClock(); var m = new MaintenanceMode(clock, false, false, 45, 240);
        assertFalse(m.readOnly()); assertNull(m.remainingSeconds());
        m.on(10, "TEST");
        assertTrue(m.readOnly()); assertEquals(600L, m.remainingSeconds());
        assertEquals(true, m.status().get("readOnly")); assertEquals("TEST", m.status().get("source"));
        clock.now = clock.now.plusSeconds(599); assertTrue(m.readOnly());
        clock.now = clock.now.plusSeconds(1); assertFalse(m.readOnly(), "TTL reached: read-only ends");
        assertEquals(false, m.status().get("readOnly")); assertNull(m.status().get("until"));
        m.on(5, "TEST"); m.off("TEST"); assertFalse(m.readOnly());
    }
    @Test void ttlIsBounded() {
        var m = new MaintenanceMode(new MutableClock(), false, false, 45, 240);
        assertThrows(IllegalArgumentException.class, () -> m.on(0, "T"));
        assertThrows(IllegalArgumentException.class, () -> m.on(241, "T"));
        assertFalse(m.readOnly());
    }
    @Test void startUpModes() {
        var clock = new MutableClock();
        var atStart = new MaintenanceMode(clock, false, true, 45, 240);
        assertTrue(atStart.readOnly()); assertEquals("STARTUP", atStart.status().get("source")); assertEquals(45 * 60L, atStart.remainingSeconds());
        clock.now = clock.now.plus(Duration.ofMinutes(45)); assertFalse(atStart.readOnly(), "start-up read-only also expires");
        var configured = new MaintenanceMode(clock, true, false, 45, 240);
        clock.now = clock.now.plus(Duration.ofDays(30));
        assertTrue(configured.readOnly(), "configured read-only has no TTL"); assertNull(configured.remainingSeconds());
        configured.off("MANAGEMENT"); assertFalse(configured.readOnly());
    }
    @Test void admissionIsAtomicWithSwitchingOn() throws Exception {
        var m = new MaintenanceMode(new MutableClock(), false, false, 45, 240);
        assertTrue(m.admitWrite());
        m.on(10, "T");
        assertFalse(m.admitWrite(), "no request admitted after on() returns");
        assertEquals(1, m.status().get("activeWriteRequests"), "the request admitted before on() is still counted");
        assertEquals(false, m.status().get("idle"));
        m.exitWrite(); assertEquals(true, m.status().get("idle"));
        assertTrue(new MaintenanceMode(new MutableClock(), false, true, 45, 240).startedReadOnly());
        assertFalse(m.startedReadOnly());
    }
    @Test void jobsAreSkippedWhileReadOnlyAndTrackedWhileRunning() {
        var m = new MaintenanceMode(new MutableClock(), false, false, 45, 240); var runs = new AtomicInteger();
        assertEquals(MaintenanceMode.JOBS.size(), m.workers().size(), "every known job is listed before its first run");
        assertTrue(m.beginJob("OrderExpiryJob.run"));
        assertEquals(1, m.status().get("runningJobs")); assertEquals(false, m.status().get("idle"));
        m.on(10, "T");
        assertTrue(m.workers().get("OrderExpiryJob.run").running(), "a run that started before read-only is still reported");
        m.endJob("OrderExpiryJob.run");
        assertEquals(0, m.status().get("runningJobs")); assertEquals(true, m.status().get("idle"));
        assertFalse(m.beginJob("OrderExpiryJob.run"));
        assertNotNull(m.workers().get("OrderExpiryJob.run").lastSkippedAt());
        m.off("T"); assertTrue(m.beginJob("OrderExpiryJob.run")); m.endJob("OrderExpiryJob.run");
        assertTrue(MaintenanceMode.begin(null, "x"), "beans built without the mode still run");
    }
    @Test void writingRequestsAreClassified() {
        for (String method : new String[]{"POST", "PUT", "PATCH", "DELETE"}) assertTrue(MaintenanceFilter.writes(method, "/api/catalog/products"));
        assertFalse(MaintenanceFilter.writes("GET", "/api/catalog/products"));
        assertFalse(MaintenanceFilter.writes("HEAD", "/api/catalog/products"));
        assertFalse(MaintenanceFilter.writes("OPTIONS", "/api/admin/products"));
        assertTrue(MaintenanceFilter.writes("GET", "/api/customer/auth/oidc/google/callback"));
        assertTrue(MaintenanceFilter.writes("GET", "/api/admin/exports/orders.csv"));
        assertTrue(MaintenanceFilter.writes("GET", "/api/admin/reports/sales.csv"));
        assertFalse(MaintenanceFilter.writes("GET", "/api/admin/reports/sales"), "JSON report only reads");
        assertFalse(MaintenanceFilter.writes("GET", "/api/customer/auth/oidc/providers"));
        assertTrue(MaintenanceFilter.writes("GET", "/api/customer/referral"), "referral code is created on first read");
        assertTrue(MaintenanceFilter.writes("GET", "/api/mobile/customer/referral"));
        assertFalse(MaintenanceFilter.writes("GET", "/api/customer/referral/history"));
    }
    @Test void theJobListIsExactlyEveryScheduledMethodInTheCodebase() throws Exception {
        // Raw class scan: conditional job beans (@ConditionalOnProperty) are included too.
        var resolver = new org.springframework.core.io.support.PathMatchingResourcePatternResolver();
        var readers = new org.springframework.core.type.classreading.SimpleMetadataReaderFactory();
        var found = new TreeSet<String>();
        for (var res : resolver.getResources("classpath*:dev/jackteng/figura/**/*.class")) {
            var type = Class.forName(readers.getMetadataReader(res).getClassMetadata().getClassName(), false, getClass().getClassLoader());
            for (var m : type.getDeclaredMethods()) if (m.isAnnotationPresent(Scheduled.class)) found.add(type.getSimpleName() + "." + m.getName());
        }
        assertEquals(new TreeSet<>(MaintenanceMode.JOBS), found, "add every new @Scheduled job to MaintenanceMode.JOBS");
    }
}
