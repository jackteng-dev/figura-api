package dev.jackteng.figura;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jackteng.figura.config.MaintenanceMode;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Item B: the read-only switch exists only on the management port (real HTTP, no CSRF, loopback), never on the
 * application port; switching changes behaviour immediately without a restart.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"server.address=127.0.0.1", "management.server.address=127.0.0.1",
        // FiguraApplication.main applies ManagementDefaults; @SpringBootTest does not run main (exposure checked in ManagementDefaultsTest).
        "management.endpoints.web.exposure.include=health,prometheus,maintenance"})
@ActiveProfiles("demo")
@EnabledIfEnvironmentVariable(named = "SHOP_MYSQL_INTEGRATION", matches = "true")
class MaintenanceManagementPortIntegrationTest {
    static final int MANAGEMENT = freePort();
    static int freePort() { try (var s = new ServerSocket(0)) { return s.getLocalPort(); } catch (Exception e) { throw new IllegalStateException(e); } }
    @DynamicPropertySource static void management(DynamicPropertyRegistry r) { r.add("management.server.port", () -> MANAGEMENT); }

    @LocalServerPort int port;
    @Autowired MaintenanceMode mode;
    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    @AfterEach void off() { mode.off("TEST"); }

    private HttpResponse<String> send(String method, int p, String path, String body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + p + path)).header("Content-Type", "application/json");
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test void switchesOnlyThroughTheManagementPort() throws Exception {
        var status = send("GET", MANAGEMENT, "/actuator/maintenance/status", null);
        assertEquals(200, status.statusCode(), status.body());
        assertFalse(json.readTree(status.body()).path("readOnly").asBoolean());
        assertTrue(json.readTree(status.body()).path("workers").has("OrderExpiryJob.run"));

        assertEquals(400, send("POST", MANAGEMENT, "/actuator/maintenance/read-only", "{\"mode\":\"on\"}").statusCode(), "TTL is required");
        assertEquals(400, send("POST", MANAGEMENT, "/actuator/maintenance/read-only", "{\"mode\":\"on\",\"ttlMinutes\":100000}").statusCode());
        var on = send("POST", MANAGEMENT, "/actuator/maintenance/read-only", "{\"mode\":\"on\",\"ttlMinutes\":5}");
        assertEquals(200, on.statusCode(), on.body());
        assertTrue(json.readTree(on.body()).path("readOnly").asBoolean());
        assertTrue(json.readTree(on.body()).path("remainingSeconds").asLong() > 290);

        // Application port: writes refused immediately, reads served, the switch itself does not exist there.
        var write = send("POST", port, "/figura/api/customer/auth/login", "{}");
        assertEquals(503, write.statusCode());
        assertTrue(write.body().contains(MaintenanceMode.ERROR_CODE));
        assertTrue(Long.parseLong(write.headers().firstValue("Retry-After").orElseThrow()) >= 30);
        assertEquals(200, send("GET", port, "/figura/api/catalog/products", null).statusCode());
        for (String path : new String[]{"/figura/actuator/maintenance/status", "/actuator/maintenance/status", "/figura/api/actuator/maintenance/status"})
            assertNotEquals(200, send("GET", port, path, null).statusCode(), path);
        assertNotEquals(200, send("POST", port, "/figura/actuator/maintenance/read-only", "{\"mode\":\"off\"}").statusCode());
        assertTrue(mode.readOnly(), "the application port cannot switch it off");

        var off = send("POST", MANAGEMENT, "/actuator/maintenance/read-only", "{\"mode\":\"off\"}");
        assertEquals(200, off.statusCode());
        assertFalse(json.readTree(off.body()).path("readOnly").asBoolean());
        assertNotEquals(503, send("POST", port, "/figura/api/customer/auth/login", "{}").statusCode());
    }
}
