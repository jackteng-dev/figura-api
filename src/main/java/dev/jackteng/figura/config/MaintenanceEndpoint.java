package dev.jackteng.figura.config;

import org.springframework.boot.actuate.endpoint.InvalidEndpointRequestException;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.annotation.Selector;
import org.springframework.boot.actuate.endpoint.annotation.WriteOperation;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Item B management API, on the management port only (default {@code 127.0.0.1:9091}, never through the public proxy):
 * <ul>
 * <li>{@code GET  /actuator/maintenance/status}</li>
 * <li>{@code POST /actuator/maintenance/read-only} with {@code {"mode":"on","ttlMinutes":45}} or {@code {"mode":"off"}}</li>
 * </ul>
 * Switching does not restart the API and does not write to the database.
 */
@Component
@Endpoint(id = "maintenance")
public class MaintenanceEndpoint {
    private final MaintenanceMode mode;
    public MaintenanceEndpoint(MaintenanceMode mode) { this.mode = mode; }

    @ReadOperation
    public Map<String, Object> read(@Selector String name) {
        if (!"status".equals(name)) throw new InvalidEndpointRequestException("unknown", "unknown maintenance resource");
        return mode.status();
    }

    @WriteOperation
    public Map<String, Object> write(@Selector String name, String mode, @Nullable Integer ttlMinutes) {
        if (!"read-only".equals(name)) throw new InvalidEndpointRequestException("unknown", "unknown maintenance resource");
        switch (mode == null ? "" : mode) {
            case "on" -> {
                if (ttlMinutes == null) throw new InvalidEndpointRequestException("ttlMinutes required", "ttlMinutes is required for mode=on");
                try { this.mode.on(ttlMinutes, "MANAGEMENT"); }
                catch (IllegalArgumentException e) { throw new InvalidEndpointRequestException(e.getMessage(), e.getMessage()); }
            }
            case "off" -> this.mode.off("MANAGEMENT");
            default -> throw new InvalidEndpointRequestException("mode must be on or off", "mode must be on or off");
        }
        return this.mode.status();
    }
}
