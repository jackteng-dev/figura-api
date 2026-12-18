package dev.jackteng.figura.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** The packaged sandbox translation file (tools/i18n via pom resources): format, coverage and the two added masters. */
class SandboxDemoTranslationsResourceTest {
    private JsonNode file() throws Exception {
        try (var in = SandboxSeederV3Demo.class.getResourceAsStream(SandboxSeederV3Demo.TRANSLATIONS)) {
            assertNotNull(in, "translation resource is packaged");
            return new ObjectMapper().readTree(in);
        }
    }
    @Test void coversTheDemoCatalogueAndTheAddedMasters() throws Exception {
        var f = file();
        assertEquals("figura-catalog-i18n/1", f.path("schema").asText());
        assertEquals(95, f.path("products").size());
        var titles = new HashSet<String>();
        for (var p : f.path("products")) {
            assertTrue(titles.add(p.path("sourceTitle").asText()), "unique source title");
            assertTrue(p.path("sourceSha").asText().matches("[0-9a-f]{64}"));
            for (String lang : List.of("en", "ja")) assertFalse(p.path(lang).path("title").asText().isBlank());
        }
        var masters = new HashMap<String, JsonNode>();
        for (var m : f.path("masters")) assertNull(masters.put(m.path("kind").asText() + "|" + m.path("sourceName").asText(), m));
        assertEquals(19, masters.size());
        assertEquals("Figura", masters.get("BRAND|Figura").path("en").path("name").asText());
        assertEquals("Figura", masters.get("BRAND|Figura").path("ja").path("name").asText());
        assertEquals("Figures", masters.get("CATEGORY|公仔").path("en").path("name").asText());
        assertEquals("フィギュア", masters.get("CATEGORY|公仔").path("ja").path("name").asText());
        // 95 products × 2 locales + 19 masters × 2 locales
        assertEquals(228, f.path("products").size() * 2 + masters.size() * 2);
    }
}
