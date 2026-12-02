package dev.jackteng.figura.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import static dev.jackteng.figura.dto.FinancePayloads.UUID;

public final class StockPayloads {
    private StockPayloads() {}
    public interface Strict {
        @JsonAnySetter default void unknown(String key,Object value) { throw new IllegalArgumentException("不支援的欄位: "+key); }
    }
    public record Applied(Object current,boolean replayed) {}
    public record Initialize(@NotBlank @Pattern(regexp=UUID) String requestId,@NotBlank @Pattern(regexp=UUID) String skuId,
        @NotNull @Min(0) Integer expectedVersion,@NotBlank @Size(max=500) String note) implements Strict {}
    public record Command(@NotBlank @Pattern(regexp=UUID) String requestId,@NotNull @Min(1) Integer expectedVersion,@NotBlank @Size(max=500) String note) implements Strict {}
    public record Warehouse(@NotBlank @Pattern(regexp=UUID) String requestId,@NotNull @Min(0) Integer expectedVersion,
        @NotBlank @Pattern(regexp="[A-Z0-9_-]{1,32}") String code,@NotBlank @Size(max=120) String name,
        @NotBlank @Pattern(regexp="SELLABLE|QUARANTINE|SCRAP") String type,@NotNull Boolean enabled) implements Strict {}
    public record Location(@NotBlank @Pattern(regexp=UUID) String requestId,@NotNull @Min(0) Integer expectedVersion,
        @NotBlank @Pattern(regexp=UUID) String warehouseId,@NotBlank @Pattern(regexp="[A-Z0-9_-]{1,32}") String code,@NotNull Boolean enabled) implements Strict {}
    public record Position(@NotBlank @Pattern(regexp=UUID) String warehouseId,@Pattern(regexp=UUID) String locationId) implements Strict {}
    public record Move(@NotBlank @Pattern(regexp=UUID) String requestId,@NotBlank @Pattern(regexp=UUID) String skuId,
        @NotNull @Min(0) Integer expectedVersion,@NotNull @Valid Position from,@NotNull @Valid Position to,
        @NotNull @Min(1) @Max(1000000) Integer qty,@NotBlank @Size(max=500) String note) implements Strict {}
    public record Policy(@NotBlank @Pattern(regexp=UUID) String requestId,@NotNull @Min(0) Integer expectedVersion,
        @Min(0) @Max(1000000) int safetyStock,@Min(0) @Max(1000000) int reorderPoint,@Min(0) @Max(1000000) int reorderQty) implements Strict {}
    public record TakeLine(@NotBlank @Pattern(regexp=UUID) String skuId,@Pattern(regexp=UUID) String locationId) implements Strict {}
    public record TakeCreate(@NotBlank @Pattern(regexp=UUID) String requestId,@NotBlank @Pattern(regexp=UUID) String warehouseId,
        @NotEmpty @Size(max=200) List<@NotNull @Valid TakeLine> lines) implements Strict {}
    public record CountLine(@NotBlank @Pattern(regexp=UUID) String lineId,@NotNull @Min(0) @Max(1000000) Integer countedQty) implements Strict {}
    public record Counts(@NotBlank @Pattern(regexp=UUID) String requestId,@NotNull @Min(1) Integer expectedVersion,
        @NotEmpty @Size(max=200) List<@NotNull @Valid CountLine> lines) implements Strict {}
    public record Supplier(@NotBlank @Pattern(regexp=UUID) String requestId,@NotNull @Min(0) Integer expectedVersion,
        @NotBlank @Pattern(regexp="[A-Z0-9_-]{1,32}") String code,@NotBlank @Size(max=120) String name,
        @Size(max=120) String contact,@Size(max=40) String phone,@Email @Size(max=254) String email,
        @Size(max=200) String paymentTerms,@Min(0) @Max(3650) int leadDays,@NotNull Boolean enabled) implements Strict {}
    public record SupplierItem(@NotBlank @Pattern(regexp=UUID) String requestId,@NotNull @Min(0) Integer expectedVersion,
        @NotBlank @Pattern(regexp=UUID) String skuId,@NotBlank @Size(max=80) String supplierSku,
        @Min(0) @Max(100000000) long unitCost,@Min(1) @Max(1000000) int moq,@Min(0) @Max(3650) int leadDays) implements Strict {}
    public record PoLine(@NotBlank @Pattern(regexp=UUID) String skuId,@Min(1) @Max(1000000) int qty,
        @Min(0) @Max(100000000) long unitCost,@Pattern(regexp=UUID) String preorderBatchId) implements Strict {}
    public record Po(@NotBlank @Pattern(regexp=UUID) String requestId,@NotNull @Min(0) Integer expectedVersion,
        @NotBlank @Pattern(regexp=UUID) String supplierId,@NotNull LocalDate expectedAt,
        @NotEmpty @Size(max=200) List<@NotNull @Valid PoLine> lines,@NotBlank @Size(max=500) String note) implements Strict {}
    public record ReceiptLine(@NotBlank @Pattern(regexp=UUID) String poLineId,@Min(0) @Max(1000000) int accepted,
        @Min(0) @Max(1000000) int defective,@Min(0) @Max(1000000) int shortQty,@Pattern(regexp=UUID) String locationId) implements Strict {}
    public record Receipt(@NotBlank @Pattern(regexp=UUID) String requestId,@NotBlank @Pattern(regexp=UUID) String poId,
        @NotNull @Min(1) Integer expectedVersion,@NotBlank @Pattern(regexp=UUID) String warehouseId,
        @NotEmpty @Size(max=200) List<@NotNull @Valid ReceiptLine> lines,@NotBlank @Size(max=500) String note) implements Strict {}
    public record PurchaseReturn(@NotBlank @Pattern(regexp=UUID) String requestId,@NotBlank @Pattern(regexp=UUID) String poLineId,
        @NotNull @Min(1) Integer expectedVersion,@NotNull @Min(0) Integer inventoryVersion,@NotNull @Valid Position from,
        @Min(1) @Max(1000000) int qty,@NotBlank @Size(max=500) String note) implements Strict {}
    public record SupplierPayment(@NotBlank @Pattern(regexp=UUID) String requestId,@NotBlank @Pattern(regexp=UUID) String poId,
        @NotNull @Min(1) Integer expectedVersion,@Min(1) @Max(100000000000000L) long amount,@NotNull OffsetDateTime paidAt,
        @NotBlank @Size(max=500) String note) implements Strict {}
    public record Request(@NotBlank @Pattern(regexp=UUID) String requestId,@NotBlank @Pattern(regexp=UUID) String skuId,
        @Min(1) @Max(1000000) int qty,@NotBlank @Size(max=500) String reason) implements Strict {}
    public record Convert(@NotBlank @Pattern(regexp=UUID) String requestId,@NotNull @Min(1) Integer expectedVersion,
        @NotBlank @Pattern(regexp=UUID) String supplierId,@Min(0) @Max(100000000) long unitCost,@NotNull LocalDate expectedAt,
        @NotBlank @Size(max=500) String note) implements Strict {}
}
