package dev.jackteng.figura.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;

class ManagementDefaultsTest {
    private static MockHttpServletRequest req(String uri,int port){var r=new MockHttpServletRequest("GET",uri);r.setLocalPort(port);return r;}
    private static MockEnvironment env(String management,String server){var e=new MockEnvironment();if(management!=null)e.setProperty("management.server.port",management);if(server!=null)e.setProperty("server.port",server);return e;}

    @Test void defaultsAreLoopbackOnlyAndExposeOnlyHealthAndPrometheus(){
        assertEquals("127.0.0.1",ManagementDefaults.PROPERTIES.get("management.server.address"));
        assertEquals("health,prometheus,maintenance",ManagementDefaults.PROPERTIES.get("management.endpoints.web.exposure.include"));
        assertEquals("never",ManagementDefaults.PROPERTIES.get("management.endpoint.health.show-details"));
        assertNotEquals("8080",ManagementDefaults.PROPERTIES.get("management.server.port"));
    }
    @Test void onlyTheDedicatedPortAndWhitelistedPathsBypassAuthentication(){
        var e=env("9091","8080");
        assertTrue(ManagementDefaults.isManagementRequest(req("/actuator/prometheus",9091),e));
        assertTrue(ManagementDefaults.isManagementRequest(req("/actuator/health/readiness",9091),e));
        assertFalse(ManagementDefaults.isManagementRequest(req("/actuator/prometheus",8080),e),"public port never bypasses");
        assertFalse(ManagementDefaults.isManagementRequest(req("/actuator/env",9091),e),"other endpoints never bypass");
        assertTrue(ManagementDefaults.isManagementRequest(req("/actuator/maintenance/status",9091),e));
        assertTrue(ManagementDefaults.isManagementRequest(req("/actuator/maintenance/read-only",9091),e));
        assertFalse(ManagementDefaults.isManagementRequest(req("/actuator/maintenance/read-only",8080),e),"maintenance switch is never on the public port");
        assertFalse(ManagementDefaults.isManagementRequest(req("/actuator/maintenance/other",9091),e));
        assertFalse(ManagementDefaults.isManagementRequest(req("/api/admin/products",9091),e));
        assertFalse(ManagementDefaults.isManagementRequest(req("/actuator/prometheus",8080),env("8080","8080")),"same port is a misconfiguration");
        assertFalse(ManagementDefaults.isManagementRequest(req("/actuator/prometheus",9091),env(null,"8080")),"no management port configured");
    }
}
