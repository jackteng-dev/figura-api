package dev.jackteng.figura;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** Item I: outdated App builds get 426 APP_UPDATE_REQUIRED on mobile routes; the config endpoint stays public. */
@SpringBootTest(properties = {"shop.app.min-version-code=5", "shop.app.update-url=https://example.test/figura.apk"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE) @ActiveProfiles("demo")
@EnabledIfEnvironmentVariable(named = "SHOP_MYSQL_INTEGRATION", matches = "true")
class AppVersionIntegrationTest extends ShopIntegrationSupport {
    private org.springframework.test.web.servlet.MvcResult mobile(String path, String version) throws Exception {
        var b = get("/figura/api" + path).contextPath("/figura").servletPath("/api" + path);
        if (version != null) b.header("X-App-Version-Code", version);
        return mvc.perform(b).andReturn();
    }
    @Test void outdatedBuildsAreAskedToUpdate() throws Exception {
        var anonymous = mobile("/mobile/app-config", null);
        assertEquals(200, anonymous.getResponse().getStatus(), "public: no login needed " + text(anonymous));
        var config = mobile("/mobile/app-config", "1");
        assertEquals(200, config.getResponse().getStatus(), text(config));
        assertEquals(5, data(config).path("minVersionCode").asInt());
        assertEquals("https://example.test/figura.apk", data(config).path("updateUrl").asText());

        var old = mobile("/mobile/catalog/products", "4");
        assertEquals(426, old.getResponse().getStatus());
        var body = json.readTree(text(old));
        assertEquals("APP_UPDATE_REQUIRED", body.path("errorCode").asText());
        assertEquals(5, body.path("data").path("minVersionCode").asInt());
        assertEquals("no-store", old.getResponse().getHeader("Cache-Control"));

        assertEquals(200, mobile("/mobile/catalog/products", "5").getResponse().getStatus());
        assertEquals(200, mobile("/mobile/catalog/products", null).getResponse().getStatus(), "builds before this mechanism keep working unless required");
        var web = mvc.perform(get("/figura/api/catalog/products").contextPath("/figura").servletPath("/api/catalog/products").header("X-App-Version-Code", "1")).andReturn();
        assertEquals(200, web.getResponse().getStatus(), "the website is never affected");
    }
}
