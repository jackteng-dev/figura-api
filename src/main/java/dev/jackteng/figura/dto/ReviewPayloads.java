package dev.jackteng.figura.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.*;

public final class ReviewPayloads {
    private ReviewPayloads() {}
    public interface Strict {
        @JsonAnySetter default void unknown(String key,Object value) { throw new IllegalArgumentException("不支援的欄位: "+key); }
    }
    public static final String UUID="[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    public record Write(@NotBlank @Pattern(regexp=UUID) String requestId,@NotNull @Min(0) Integer expectedVersion,
                        @NotNull @Min(1) @Max(5) Integer rating,@NotNull @Size(max=60) String title,
                        @NotBlank @Size(min=10,max=2000) String body) implements Strict {}
    public record Command(@NotBlank @Pattern(regexp=UUID) String requestId,@NotNull @Min(1) Integer expectedVersion) implements Strict {}
    public record Vote(@NotBlank @Pattern(regexp=UUID) String requestId,@NotNull @Min(1) Integer expectedVersion,@NotNull Boolean helpful) implements Strict {}
    public record Report(@NotBlank @Pattern(regexp=UUID) String requestId,@NotNull @Min(1) Integer expectedVersion,
                         @NotNull @Pattern(regexp="SPAM|ABUSE|INAPPROPRIATE|OTHER") String reason,@NotNull @Size(max=500) String note) implements Strict {}
    public record Moderate(@NotBlank @Pattern(regexp=UUID) String requestId,@NotNull @Min(1) Integer expectedVersion,
                           @NotNull @Pattern(regexp="APPROVED|REJECTED|HIDDEN") String status) implements Strict {}
    public record Reply(@NotBlank @Pattern(regexp=UUID) String requestId,@NotNull @Min(1) Integer expectedVersion,
                        @NotBlank @Size(max=2000) String body) implements Strict {}
    public record Handle(@NotBlank @Pattern(regexp=UUID) String requestId,@NotNull @Min(1) Integer expectedVersion,
                         @NotNull @Pattern(regexp="DISMISS|HIDE") String action) implements Strict {}
    public record Personalization(@NotNull Boolean enabled) implements Strict {}
}
