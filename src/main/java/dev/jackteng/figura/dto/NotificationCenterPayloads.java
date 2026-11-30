package dev.jackteng.figura.dto;

import jakarta.validation.constraints.*;
import java.time.LocalDateTime;

public final class NotificationCenterPayloads {
    private NotificationCenterPayloads() {}
    public record ReadAll(@NotBlank @Pattern(regexp=ReviewPayloads.UUID) String requestId,
                          @NotNull LocalDateTime before) implements ReviewPayloads.Strict {}
    // Deliberately no generated toString: subscription credentials must never enter logs.
    public static final class Device implements ReviewPayloads.Strict {
        @NotBlank @Pattern(regexp=ReviewPayloads.UUID) public String requestId;
        @NotBlank @Pattern(regexp="WEB_PUSH|FCM") public String kind;
        @com.fasterxml.jackson.annotation.JsonProperty(access=com.fasterxml.jackson.annotation.JsonProperty.Access.WRITE_ONLY) @Size(max=4096) public String endpoint;
        @com.fasterxml.jackson.annotation.JsonProperty(access=com.fasterxml.jackson.annotation.JsonProperty.Access.WRITE_ONLY) @Size(max=4096) public String token;
        @com.fasterxml.jackson.annotation.JsonProperty(access=com.fasterxml.jackson.annotation.JsonProperty.Access.WRITE_ONLY) @Size(max=256) public String p256dh;
        @com.fasterxml.jackson.annotation.JsonProperty(access=com.fasterxml.jackson.annotation.JsonProperty.Access.WRITE_ONLY) @Size(max=256) public String auth;
        @NotNull @Size(max=80) public String label;
    }
    public record DeviceView(String id,String kind,String endpoint,String label,boolean enabled,
                             LocalDateTime createdAt,LocalDateTime lastSeenAt) {}
}
