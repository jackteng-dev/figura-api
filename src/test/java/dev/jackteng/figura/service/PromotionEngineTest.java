package dev.jackteng.figura.service;

import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** 促銷計算：類型、門檻、疊加、子單上限、分攤尾差（純函式，不需資料庫）。 */
class PromotionEngineTest {
    static PromotionEngine.Line stock(String sku, String product, long price, int qty) {
        return new PromotionEngine.Line("STOCK", "STOCK", product, sku, "brand-a", "work-a", "cat-a", price, qty);
    }
    static PromotionEngine.Line pre(String batch, String sku, long price, int qty) {
        return new PromotionEngine.Line("PREORDER:" + batch, "PREORDER", "p-" + sku, sku, "brand-b", null, "cat-a", price, qty);
    }
    static PromotionEngine.Group group(String key, String kind, long ship, long cap) { return new PromotionEngine.Group(key, kind, ship, cap, Set.of(key)); }
    static PromotionEngine.Promo promo(String id, String kind, boolean stackable, int priority) {
        return new PromotionEngine.Promo(id, id, kind, "ALL", PromotionEngine.Targets.all(), 0, null, stackable, priority, null, 0, 0, List.of(), 0, 0, Set.of(), Map.of());
    }
    static PromotionEngine.Promo with(PromotionEngine.Promo p, long amount, int percent, List<PromotionEngine.Tier> tiers) {
        return new PromotionEngine.Promo(p.id(), p.name(), p.kind(), p.scope(), p.targets(), p.minSubtotalTwd(), p.maxDiscountTwd(), p.stackable(), p.priority(),
                p.remainingBudgetTwd(), amount, percent, tiers, p.buy(), p.get(), p.bundleProductIds(), p.salePrices());
    }
    static long sum(PromotionEngine.Result r) { return r.applied().stream().flatMap(a -> a.allocations().stream()).mapToLong(PromotionEngine.Allocation::amountTwd).sum(); }

    @Test void amountOffAllocatesProportionallyWithLargestRemainder() {
        var lines = List.of(stock("s1", "p1", 100, 1), stock("s2", "p2", 200, 1), stock("s3", "p3", 300, 1));
        var r = PromotionEngine.evaluate(lines, List.of(group("STOCK", "STOCK", 0, 599)), List.of(with(promo("A", "AMOUNT_OFF", false, 1), 100, 0, List.of())));
        assertEquals(100, r.discountTwd());
        var by = new HashMap<String, Long>();
        r.applied().get(0).allocations().forEach(a -> by.put(a.skuId(), a.amountTwd()));
        // 100×(1/6,2/6,3/6) = 16.67, 33.33, 50 → 17, 33, 50
        assertEquals(Map.of("s1", 17L, "s2", 33L, "s3", 50L), by);
        assertEquals(100, sum(r));
    }

    @Test void percentTieredMultiBuyBuyXGetYBundleAndSalePrice() {
        var lines = List.of(stock("s1", "p1", 1000, 2), stock("s2", "p2", 500, 1));
        var g = List.of(group("STOCK", "STOCK", 0, 2499));
        assertEquals(250, PromotionEngine.evaluate(lines, g, List.of(with(promo("P", "PERCENT_OFF", false, 1), 0, 10, List.of()))).discountTwd());
        var tiers = List.of(new PromotionEngine.Tier(1000, 100), new PromotionEngine.Tier(2000, 300), new PromotionEngine.Tier(3000, 500));
        assertEquals(300, PromotionEngine.evaluate(lines, g, List.of(with(promo("T", "TIERED", false, 1), 0, 0, tiers))).discountTwd());
        var multi = List.of(new PromotionEngine.Tier(2, 5), new PromotionEngine.Tier(3, 10));
        assertEquals(250, PromotionEngine.evaluate(lines, g, List.of(with(promo("M", "MULTI_BUY", false, 1), 0, 0, multi))).discountTwd());
        var bxgy = new PromotionEngine.Promo("B", "B", "BUY_X_GET_Y", "ALL", PromotionEngine.Targets.all(), 0, null, false, 1, null, 0, 0, List.of(), 2, 1, Set.of(), Map.of());
        assertEquals(500, PromotionEngine.evaluate(lines, g, List.of(bxgy)).discountTwd(), "買二送一：三件中最便宜的 500 免費");
        var bundle = new PromotionEngine.Promo("U", "U", "BUNDLE", "ALL", PromotionEngine.Targets.all(), 0, null, false, 1, null, 200, 0, List.of(), 0, 0, Set.of("p1", "p2"), Map.of());
        assertEquals(200, PromotionEngine.evaluate(lines, g, List.of(bundle)).discountTwd(), "p1×2、p2×1 → 組合一次");
        var sale = new PromotionEngine.Promo("S", "S", "SALE_PRICE", "ALL", PromotionEngine.Targets.all(), 0, null, false, 1, null, 0, 0, List.of(), 0, 0, Set.of(), Map.of("s1", 800L));
        var r = PromotionEngine.evaluate(lines, g, List.of(sale));
        assertEquals(400, r.discountTwd());
        assertTrue(r.applied().get(0).allocations().stream().allMatch(a -> a.skuId().equals("s1")), "特價只折該 SKU");
    }

    @Test void minimumScopeTargetsAndExclusions() {
        var lines = List.of(stock("s1", "p1", 1000, 1), pre("b1", "s2", 2000, 1));
        var groups = List.of(group("STOCK", "STOCK", 0, 999), group("PREORDER:b1", "PREORDER", 0, 1999));
        var stockOnly = new PromotionEngine.Promo("A", "A", "PERCENT_OFF", "STOCK", PromotionEngine.Targets.all(), 0, null, false, 1, null, 0, 10, List.of(), 0, 0, Set.of(), Map.of());
        assertEquals(100, PromotionEngine.evaluate(lines, groups, List.of(stockOnly)).discountTwd());
        var high = new PromotionEngine.Promo("H", "H", "AMOUNT_OFF", "ALL", PromotionEngine.Targets.all(), 5000, null, false, 1, null, 300, 0, List.of(), 0, 0, Set.of(), Map.of());
        var r = PromotionEngine.evaluate(lines, groups, List.of(high));
        assertEquals(0, r.discountTwd());
        assertTrue(r.rejected().get(0).reason().contains("最低消費"));
        var brand = new PromotionEngine.Targets(Set.of(), Set.of(), Set.of("brand-b"), Set.of(), Set.of(), Set.of(), Set.of());
        var byBrand = new PromotionEngine.Promo("Br", "Br", "PERCENT_OFF", "ALL", brand, 0, null, false, 1, null, 0, 10, List.of(), 0, 0, Set.of(), Map.of());
        assertEquals(200, PromotionEngine.evaluate(lines, groups, List.of(byBrand)).discountTwd());
        var excl = new PromotionEngine.Targets(Set.of(), Set.of(), Set.of(), Set.of(), Set.of("cat-a"), Set.of("p1"), Set.of());
        var excluded = new PromotionEngine.Promo("E", "E", "PERCENT_OFF", "ALL", excl, 0, null, false, 1, null, 0, 10, List.of(), 0, 0, Set.of(), Map.of());
        assertEquals(200, PromotionEngine.evaluate(lines, groups, List.of(excluded)).discountTwd(), "排除清單優先於分類");
    }

    @Test void exclusiveVersusStackableChoosesLargerTotalAndCapsAndBudget() {
        var lines = List.of(stock("s1", "p1", 1000, 1));
        var g = List.of(group("STOCK", "STOCK", 0, 999));
        var exclusive = with(promo("X", "AMOUNT_OFF", false, 1), 150, 0, List.of());
        var s1 = with(promo("S1", "PERCENT_OFF", true, 1), 0, 10, List.of());
        var s2 = with(promo("S2", "AMOUNT_OFF", true, 2), 100, 0, List.of());
        var r = PromotionEngine.evaluate(lines, g, List.of(exclusive, s1, s2));
        assertEquals(200, r.discountTwd(), "10% → 100，再折 100 = 200 > 單一 150");
        assertEquals(Set.of("S1", "S2"), new HashSet<>(r.applied().stream().map(PromotionEngine.Applied::promotionId).toList()));
        assertTrue(r.rejected().stream().anyMatch(x -> x.promotionId().equals("X") && x.reason().contains("不可併用")));
        var capped = new PromotionEngine.Promo("C", "C", "PERCENT_OFF", "ALL", PromotionEngine.Targets.all(), 0, 50L, false, 1, 30L, 0, 50, List.of(), 0, 0, Set.of(), Map.of());
        assertEquals(30, PromotionEngine.evaluate(lines, g, List.of(capped)).discountTwd(), "上限 50、剩餘預算 30 → 30");
    }

    @Test void groupCapsKeepOneDollarAndSpillToOtherGroupsDepositOnlyBalance() {
        // 現貨 100（上限 99），訂金預購 3000（訂金 500 → 尾款 2500，上限 2499）
        var lines = List.of(stock("s1", "p1", 100, 1), pre("b1", "s2", 3000, 1));
        var groups = List.of(group("STOCK", "STOCK", 0, 99), group("PREORDER:b1", "PREORDER", 0, 2499));
        var r = PromotionEngine.evaluate(lines, groups, List.of(with(promo("A", "AMOUNT_OFF", false, 1), 3000, 0, List.of())));
        var by = new HashMap<String, Long>();
        r.applied().get(0).allocations().forEach(a -> by.merge(a.group(), a.amountTwd(), Long::sum));
        assertEquals(99, by.get("STOCK"));
        assertEquals(2499, by.get("PREORDER:b1"));
        assertEquals(2598, r.discountTwd(), "超出可吸收額度的部分不給");
    }

    @Test void freeShippingCoversCarrierOfCombinedShipmentAndPicksBest() {
        var lines = List.of(stock("s1", "p1", 500, 1), pre("b1", "s2", 900, 1));
        // 合併寄送：運費 120 記在現貨組，涵蓋兩組
        var groups = List.of(new PromotionEngine.Group("STOCK", "STOCK", 120, 619, Set.of("STOCK", "PREORDER:b1")), group("PREORDER:b1", "PREORDER", 0, 899));
        var preorderOnly = new PromotionEngine.Promo("F", "F", "FREE_SHIPPING", "PREORDER", PromotionEngine.Targets.all(), 0, null, false, 1, null, 0, 0, List.of(), 0, 0, Set.of(), Map.of());
        var capped = new PromotionEngine.Promo("F2", "F2", "FREE_SHIPPING", "ALL", PromotionEngine.Targets.all(), 0, 60L, false, 1, null, 0, 0, List.of(), 0, 0, Set.of(), Map.of());
        var goods = with(promo("G", "AMOUNT_OFF", false, 1), 100, 0, List.of());
        var r = PromotionEngine.evaluate(lines, groups, List.of(preorderOnly, capped, goods));
        assertEquals(220, r.discountTwd(), "商品 100＋運費 120（取較多的免運）");
        var ship = r.applied().stream().filter(a -> a.shippingTwd() > 0).findFirst().orElseThrow();
        assertEquals("F", ship.promotionId());
        assertNull(ship.allocations().get(0).skuId());
        assertEquals("STOCK", ship.allocations().get(0).group());
    }

    @Test void waterFillNeverExceedsAmountOrCapacity() {
        var rnd = new Random(7);
        for (int t = 0; t < 2000; t++) {
            int n = 1 + rnd.nextInt(6);
            long[] w = new long[n], c = new long[n];
            for (int i = 0; i < n; i++) { w[i] = rnd.nextInt(5000); c[i] = rnd.nextInt(5000); }
            long amount = rnd.nextInt(20000);
            long[] out = PromotionEngine.waterFill(amount, w, c);
            long total = 0, cap = 0;
            for (int i = 0; i < n; i++) { assertTrue(out[i] >= 0 && out[i] <= c[i]); if (w[i] == 0) assertEquals(0, out[i]); total += out[i]; if (w[i] > 0) cap += c[i]; }
            assertEquals(Math.min(amount, cap), total);
        }
    }
}
