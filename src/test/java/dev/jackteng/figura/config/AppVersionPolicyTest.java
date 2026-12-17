package dev.jackteng.figura.config;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Item I: which mobile requests count as an outdated App. */
class AppVersionPolicyTest {
    @Test void offByDefault() {
        var p = new AppVersionPolicy(0, "", false);
        assertFalse(p.outdated("/api/mobile/catalog/products", "1"));
        assertFalse(p.outdated("/api/mobile/catalog/products", null));
    }
    @Test void belowMinimumIsOutdatedOnlyOnMobilePaths() {
        var p = new AppVersionPolicy(5, "https://example.test/figura.apk", false);
        assertTrue(p.outdated("/api/mobile/catalog/products", "4"));
        assertFalse(p.outdated("/api/mobile/catalog/products", "5"));
        assertFalse(p.outdated("/api/mobile/catalog/products", " 9 "));
        assertTrue(p.outdated("/api/mobile/catalog/products", "abc"), "a malformed build number is not trusted");
        assertFalse(p.outdated("/api/mobile/app-config", "1"), "the config endpoint always answers");
        assertFalse(p.outdated("/api/catalog/products", "1"), "the website is unaffected");
        assertFalse(p.outdated("/api/mobile/catalog/products", null), "builds without the header pass unless required");
        assertTrue(new AppVersionPolicy(5, "", true).outdated("/api/mobile/catalog/products", null));
        assertEquals(5, p.config().get("minVersionCode")); assertEquals("https://example.test/figura.apk", p.config().get("updateUrl"));
    }
    @Test void invalidSettingsFailAtStartUp() {
        assertThrows(IllegalArgumentException.class, () -> new AppVersionPolicy(-1, "", false));
        assertThrows(IllegalArgumentException.class, () -> new AppVersionPolicy(5, "http://example.test/a.apk", false));
        assertThrows(IllegalArgumentException.class, () -> new AppVersionPolicy(5, "https://user@example.test/a.apk", false));
    }
    @Test void preflightAndViewerModelFilesAreNeverRefused() {
        var p = new AppVersionPolicy(5, "", true);
        assertFalse(p.outdated("OPTIONS", "/api/mobile/catalog/products", null));
        assertFalse(p.outdated("GET", "/api/mobile/catalog/products/p1/model/m1", null));
        assertFalse(p.outdated("HEAD", "/api/mobile/catalog/products/p1/model/m1", null));
        assertTrue(p.outdated("GET", "/api/mobile/catalog/products/p1", null));
        assertTrue(p.outdated("POST", "/api/mobile/catalog/products/p1/model/m1", null));
    }
}
