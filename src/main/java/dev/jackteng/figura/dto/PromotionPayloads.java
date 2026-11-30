package dev.jackteng.figura.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.time.OffsetDateTime;
import java.util.List;

/** Commerce V3 Phase 1：促銷活動、優惠碼、會員優惠券。契約見 docs/commerce-v3/COMMERCE_V3_API_CONTRACT.md §1。 */
public final class PromotionPayloads {
    private PromotionPayloads() {}
    static final String UUID = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    public record Tier(@NotNull @Min(1) @Max(99999999) Long threshold, @NotNull @Min(1) @Max(99999999) Long value) {}
    public record SalePrice(@NotBlank @Pattern(regexp = UUID) String skuId, @NotNull @Min(1) @Max(99999999) Long priceTwd) {}
    public record Targets(@Size(max = 200) List<@Pattern(regexp = UUID) String> productIds,
                          @Size(max = 200) List<@Pattern(regexp = UUID) String> skuIds,
                          @Size(max = 50) List<@Pattern(regexp = UUID) String> brandIds,
                          @Size(max = 50) List<@Pattern(regexp = UUID) String> workIds,
                          @Size(max = 50) List<@Pattern(regexp = UUID) String> categoryIds,
                          @Size(max = 200) List<@Pattern(regexp = UUID) String> excludeProductIds,
                          @Size(max = 200) List<@Pattern(regexp = UUID) String> excludeSkuIds) {
        @JsonAnySetter public void unknown(String name, Object value) { throw new IllegalArgumentException("不支援的欄位"); }
    }

    /** 建立／修改活動。expectedVersion 只在修改時需要；codes 只在建立時使用。 */
    public record Write(@NotBlank @Pattern(regexp = UUID) String requestId,
                        @Min(1) Integer expectedVersion,
                        @NotBlank @Size(max = 80) String name,
                        @Size(max = 500) String description,
                        @NotBlank @Pattern(regexp = "AMOUNT_OFF|PERCENT_OFF|TIERED|FREE_SHIPPING|MULTI_BUY|BUY_X_GET_Y|BUNDLE|SALE_PRICE") String kind,
                        @NotBlank @Pattern(regexp = "AUTO|CODE|CLAIM") String triggerMode,
                        @Pattern(regexp = "ALL|NEW_MEMBER|BIRTHDAY|TIER") String audience,
                        @Pattern(regexp = "ALL|STOCK|PREORDER") String scope,
                        @Min(1) @Max(99999999) Long amountTwd,
                        @Min(1) @Max(99) Integer percent,
                        @Size(max = 10) List<@Valid Tier> tiers,
                        @Min(1) @Max(20) Integer buy,
                        @Min(1) @Max(20) Integer get,
                        @Size(max = 10) List<@Pattern(regexp = UUID) String> bundleProductIds,
                        @Size(max = 200) List<@Valid SalePrice> salePrices,
                        @Valid Targets targets,
                        @Min(0) @Max(99999999) Long minSubtotalTwd,
                        @Min(1) @Max(99999999) Long maxDiscountTwd,
                        Boolean stackable,
                        @Min(0) @Max(10000) Integer priority,
                        @NotNull OffsetDateTime startsAt,
                        @NotNull OffsetDateTime endsAt,
                        @Min(1) @Max(365) Integer couponValidDays,
                        @Min(1) @Max(10000000) Integer totalLimit,
                        @Min(1) @Max(1000) Integer perCustomerLimit,
                        @Min(1) @Max(10000000) Integer issueLimit,
                        @Min(1) @Max(9999999999L) Long budgetTwd,
                        @Size(max = 20) List<@Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9_-]{2,31}") String> codes,
                        @Size(max = 20) List<@Pattern(regexp = UUID) String> tierIds) {
        @JsonAnySetter public void unknown(String name, Object value) { throw new IllegalArgumentException("不支援的欄位"); }
        /** 指紋用：去掉操作編號後的內容。 */
        public Write withoutRequest() {
            return new Write(null, expectedVersion, name, description, kind, triggerMode, audience, scope, amountTwd, percent, tiers, buy, get, bundleProductIds,
                    salePrices, targets, minSubtotalTwd, maxDiscountTwd, stackable, priority, startsAt == null ? null : startsAt.toInstant().atOffset(java.time.ZoneOffset.UTC),
                    endsAt == null ? null : endsAt.toInstant().atOffset(java.time.ZoneOffset.UTC), couponValidDays, totalLimit, perCustomerLimit, issueLimit, budgetTwd, codes, tierIds);
        }
    }
    public record StatusChange(@NotBlank @Pattern(regexp = UUID) String requestId, @NotNull @Min(1) Integer expectedVersion,
                               @NotBlank @Pattern(regexp = "ACTIVE|PAUSED|ENDED") String status, @Size(max = 500) String note) {}
    public record AddCodes(@NotBlank @Pattern(regexp = UUID) String requestId, @NotNull @Min(1) Integer expectedVersion,
                           @NotEmpty @Size(max = 20) List<@Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9_-]{2,31}") String> codes) {}
    public record Grant(@NotBlank @Pattern(regexp = UUID) String requestId, @NotNull @Min(1) Integer expectedVersion,
                        @NotEmpty @Size(max = 100) List<@Pattern(regexp = UUID) String> customerIds, @Size(max = 500) String note) {}
    public record PreviewItem(@NotBlank @Pattern(regexp = UUID) String skuId, @NotNull @Min(1) @Max(100) Integer quantity, Boolean preorder) {}
    public record Preview(@NotEmpty @Size(max = 50) List<@Valid PreviewItem> items, @Min(0) @Max(100000) Integer shippingTwd,
                          @Size(max = 20) List<@Pattern(regexp = UUID) String> promotionIds) {}
    public record Claim(@NotBlank @Pattern(regexp = UUID) String requestId) {}

    // ---- 回應 ----
    /** effectiveStatus：DRAFT／SCHEDULED（已啟用但未開始）／ACTIVE／PAUSED／ENDED（含已過期）。 */
    public record Summary(String id, String name, String kind, String triggerMode, String audience, String scope, String status, String effectiveStatus,
                          OffsetDateTime startsAt, OffsetDateTime endsAt, int usedCount, Integer totalLimit, long usedTwd, Long budgetTwd,
                          int issuedCount, Integer issueLimit, int version, List<String> codes) {}
    public record Detail(Summary summary, String description, Long amountTwd, Integer percent, List<Tier> tiers, Integer buy, Integer get,
                         List<String> bundleProductIds, List<SalePrice> salePrices, Targets targets, long minSubtotalTwd, Long maxDiscountTwd,
                         boolean stackable, int priority, Integer couponValidDays, Integer perCustomerLimit, Stats stats, List<Audit> audits) {}
    public record Stats(long reserved, long consumed, long released, long discountTwd, long reversedTwd, long ordersTwd) {}
    public record Audit(String requestId, String action, String actorUsername, Integer beforeVersion, int afterVersion, String note, OffsetDateTime createdAt) {}
    public record Applied(Detail promotion, boolean replayed) {}
    public record Granted(int granted, int skipped, boolean replayed) {}

    /** 顧客看到的活動（不含預算、使用量等內部資訊）。 */
    public record Public(String id, String name, String description, String kind, String triggerMode, String scope, String audience,
                         OffsetDateTime startsAt, OffsetDateTime endsAt, long minSubtotalTwd, Long maxDiscountTwd, Long amountTwd, Integer percent,
                         List<Tier> tiers, Integer buy, Integer get, boolean stackable, boolean claimed, boolean soldOut) {}
    public record Coupon(String id, String promotionId, String name, String description, String kind, String scope, String status,
                         OffsetDateTime expiresAt, OffsetDateTime claimedAt, OffsetDateTime usedAt, long minSubtotalTwd, Long amountTwd, Integer percent,
                         Long maxDiscountTwd, boolean usable) {}

    /** 結帳報價中的優惠結果。 */
    public record AppliedPromotion(String promotionId, String name, String kind, String code, String couponId, long goodsDiscountTwd, long shippingDiscountTwd) {}
    public record RejectedPromotion(String promotionId, String name, String code, String couponId, String reason) {}
    public record Pricing(List<AppliedPromotion> applied, List<RejectedPromotion> rejected, long discountTwd) {
        public static Pricing none() { return new Pricing(List.of(), List.of(), 0); }
    }
    public record PreviewResult(Pricing pricing, long subtotalTwd, int shippingTwd, long totalTwd) {}
}
