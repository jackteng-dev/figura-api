package dev.jackteng.figura.config;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.env.Environment;
import java.util.Map;

/**
 * Commerce V3 P12: monitoring defaults, set as Spring "default properties" (lowest precedence,
 * so environment variables such as MANAGEMENT_SERVER_PORT / MANAGEMENT_SERVER_ADDRESS override them).
 * Kept in code because src/main/resources is a protected CD path.
 *
 * Actuator runs on its own port bound to loopback, so it is never reachable through the public
 * reverse proxy, and only health + prometheus + maintenance (item B read-only switch) are exposed. To let a Prometheus container on the
 * internal Docker network scrape it, set MANAGEMENT_SERVER_ADDRESS=0.0.0.0 and do NOT publish the port.
 */
public final class ManagementDefaults {
    private ManagementDefaults() {}
    public static final Map<String,Object> PROPERTIES = Map.of(
        "management.server.port", "9091",
        "management.server.address", "127.0.0.1",
        "management.endpoints.web.exposure.include", "health,prometheus,maintenance",
        "management.endpoint.health.show-details", "never",
        "management.endpoint.health.probes.enabled", "true",
        "management.info.env.enabled", "false",
        "management.metrics.tags.application", "figura-api",
        "management.metrics.distribution.percentiles-histogram.http.server.requests", "true");

    /**
     * True only for requests that arrived on the dedicated management port (which must differ from the
     * application port). Actuator paths on the public port are never treated as management requests.
     */
    public static boolean isManagementRequest(HttpServletRequest request, Environment env) {
        String path = request.getRequestURI();
        if (path == null || !(path.equals("/actuator/health") || path.startsWith("/actuator/health/") || path.equals("/actuator/prometheus")
                || path.equals("/actuator/maintenance/status") || path.equals("/actuator/maintenance/read-only"))) return false;
        Integer management = env.getProperty("management.server.port", Integer.class);
        Integer server = env.getProperty("server.port", Integer.class, 8080);
        return management != null && management > 0 && !management.equals(server) && request.getLocalPort() == management;
    }
}
