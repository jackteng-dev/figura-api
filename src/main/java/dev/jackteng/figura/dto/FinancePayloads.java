package dev.jackteng.figura.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;
import java.util.List;

/** Commerce V3 §3. All monetary inputs are integer TWD. */
public final class FinancePayloads {
    private FinancePayloads() {}
    public static final String UUID = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    public record ReconCreate(@NotBlank @Pattern(regexp=UUID) String requestId,
            @NotBlank @Pattern(regexp="MOCK|ECPAY_TEST") String provider, @NotNull OffsetDateTime from, @NotNull OffsetDateTime to) {
        @JsonAnySetter public void unknown(String k,Object v) { throw new IllegalArgumentException("不支援的欄位"); }
    }
    public record Statement(@NotBlank @Pattern(regexp=UUID) String requestId, @NotNull @Min(1) Integer expectedVersion,
            @NotBlank @Size(max=1048576) String csv) {
        @JsonAnySetter public void unknown(String k,Object v) { throw new IllegalArgumentException("不支援的欄位"); }
    }
    public record VersionCommand(@NotBlank @Pattern(regexp=UUID) String requestId, @NotNull @Min(1) Integer expectedVersion) {
        @JsonAnySetter public void unknown(String k,Object v) { throw new IllegalArgumentException("不支援的欄位"); }
    }
    public record ReasonCommand(@NotBlank @Pattern(regexp=UUID) String requestId, @NotNull @Min(1) Integer expectedVersion,
            @NotBlank @Size(max=500) String note) {
        @JsonAnySetter public void unknown(String k,Object v) { throw new IllegalArgumentException("不支援的欄位"); }
    }
    public record Profile(@NotNull @Min(0) Integer expectedVersion, @NotBlank @Pattern(regexp="PERSONAL|COMPANY|DONATION") String type,
            @NotBlank @Pattern(regexp="NONE|MOBILE|CITIZEN|MEMBER") String carrierType, @Size(max=64) String carrierId,
            @Size(max=8) String taxId, @Size(max=120) String companyName, @Size(max=7) String donationCode) {
        @JsonAnySetter public void unknown(String k,Object v) { throw new IllegalArgumentException("不支援的欄位"); }
    }
    public record Issue(@NotBlank @Pattern(regexp=UUID) String requestId, @NotBlank @Pattern(regexp="STOCK|PREORDER") String orderKind,
            @NotBlank @Pattern(regexp=UUID) String orderId) {
        @JsonAnySetter public void unknown(String k,Object v) { throw new IllegalArgumentException("不支援的欄位"); }
    }
    public record Allowance(@NotBlank @Pattern(regexp=UUID) String requestId, @NotNull @Min(1) Integer expectedVersion,
            @NotNull @Min(1) @Max(100000000000L) Long amountTwd, @NotBlank @Size(max=500) String note) {
        @JsonAnySetter public void unknown(String k,Object v) { throw new IllegalArgumentException("不支援的欄位"); }
    }
    public record BatchCreate(@NotBlank @Pattern(regexp=UUID) String requestId,
            @NotNull @Size(min=1,max=200) List<@NotBlank @Pattern(regexp=UUID) String> shipmentIds) {
        @JsonAnySetter public void unknown(String k,Object v) { throw new IllegalArgumentException("不支援的欄位"); }
    }
    public record BatchStatus(@NotBlank @Pattern(regexp=UUID) String requestId, @NotNull @Min(1) Integer expectedVersion,
            @NotBlank @Pattern(regexp="PICKING|SHIPPED|CANCELLED") String status) {
        @JsonAnySetter public void unknown(String k,Object v) { throw new IllegalArgumentException("不支援的欄位"); }
    }
    public record ShipmentException(@NotBlank @Pattern(regexp=UUID) String requestId, @NotBlank @Pattern(regexp=UUID) String shipmentId,
            @NotNull @Min(1) Integer expectedVersion, @NotBlank @Pattern(regexp="DAMAGED|LOST|RETURNED|ADDRESS|OTHER") String type,
            @NotBlank @Size(max=500) String note) {
        @JsonAnySetter public void unknown(String k,Object v) { throw new IllegalArgumentException("不支援的欄位"); }
    }
    public record Applied(Object current, boolean replayed, boolean mock, String label) {
        public Applied(Object current, boolean replayed) { this(current,replayed,true,"模擬"); }
    }
}
