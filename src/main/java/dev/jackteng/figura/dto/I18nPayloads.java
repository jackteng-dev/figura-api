package dev.jackteng.figura.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;

public final class I18nPayloads {
    private I18nPayloads() {}
    public static final String UUID_PATTERN="[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    public record ProductWrite(@NotNull @Pattern(regexp=UUID_PATTERN) String requestId,
            @NotNull @Min(0) Integer expectedVersion, @Size(max=120) String title,
            @Size(max=8000) String description, @Size(max=2000) String specNote,
            /** Optional: SHA-256 of the Chinese [title,description,specNote] the translation was made from; checked under the product lock. */
            @Pattern(regexp="[0-9a-f]{64}") String expectedSourceSha256) {
        @JsonAnySetter public void unknown(String key,Object value) {throw new IllegalArgumentException("不支援的欄位");}
    }
    public record MasterWrite(@NotNull @Pattern(regexp=UUID_PATTERN) String requestId,
            @NotNull @Min(0) Integer expectedVersion,@Size(max=100) String name,
            /** Optional: the exact Chinese master name the translation was made from; checked under the master lock. */
            @Size(max=100) String expectedSourceName) {
        @JsonAnySetter public void unknown(String key,Object value) {throw new IllegalArgumentException("不支援的欄位");}
    }
    public record RateWrite(@NotNull @Pattern(regexp=UUID_PATTERN) String requestId,
            @NotNull @Pattern(regexp="USD|JPY") String currency,@NotNull BigDecimal twdPerUnit,
            OffsetDateTime effectiveAt,@NotBlank @Size(max=2000) String note,boolean confirmLargeChange) {
        @JsonAnySetter public void unknown(String key,Object value) {throw new IllegalArgumentException("不支援的欄位");}
    }
}
