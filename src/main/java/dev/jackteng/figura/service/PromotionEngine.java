package dev.jackteng.figura.service;

import java.util.*;

/**
 * 促銷計算（純函式，不讀寫資料庫）。輸入購物內容與候選活動，輸出套用結果與每一行的折扣分攤。
 * <p>
 * 規則（詳見 docs/commerce-v3/COMMERCE_V3_API_CONTRACT.md §1）：
 * <ul>
 *   <li>商品折扣與運費折扣分開選擇。運費類（FREE_SHIPPING）只取折抵最多的一個。</li>
 *   <li>商品類：不可疊加的活動各自單獨試算取最優；可疊加的依優先序（數字小者先）在折後金額上依序套用；兩種組合取折抵較多者，同額時偏好不可疊加的單一活動。</li>
 *   <li>每張子單（group）應付至少 1 元；訂金制預購只能折尾款，尾款至少留 1 元。折扣超出可吸收額度時，改分給其他子單；仍分不完就減少折扣。</li>
 *   <li>分攤：先依各子單可折金額比例分到子單，再依品項金額比例分到品項，尾差以最大餘數法處理（同餘數依輸入順序）。</li>
 * </ul>
 */
public final class PromotionEngine {
    private PromotionEngine() {}

    /** 一個購物品項。group＝子單鍵（STOCK 或 PREORDER:batchId）；kind＝STOCK／PREORDER。 */
    public record Line(String group, String kind, String productId, String skuId, String brandId, String workId, String categoryId,
                       long unitPriceTwd, int quantity) {
        long total() { return unitPriceTwd * quantity; }
    }
    /**
     * 一張子單的運費與可折上限。capTwd＝此子單最多能被折掉的金額（全額：總額−1；訂金：尾款−1）。
     * carries＝這筆運費涵蓋的子單（分開寄＝自己；合併寄送時承運子單涵蓋全部）。
     */
    public record Group(String key, String kind, long shippingTwd, long capTwd, Set<String> carries) {}
    /** 指定目標（include 為空＝全部）；排除清單優先。 */
    public record Targets(Set<String> productIds, Set<String> skuIds, Set<String> brandIds, Set<String> workIds, Set<String> categoryIds,
                          Set<String> excludeProductIds, Set<String> excludeSkuIds) {
        public static Targets all() { return new Targets(Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), Set.of()); }
        boolean matches(Line l) {
            if (excluded(l)) return false;
            boolean any = !productIds.isEmpty() || !skuIds.isEmpty() || !brandIds.isEmpty() || !workIds.isEmpty() || !categoryIds.isEmpty();
            // 作品可為空（商品不一定有作品）；Set.of().contains(null) 會丟例外，先排除 null
            return !any || has(productIds, l.productId()) || has(skuIds, l.skuId()) || has(brandIds, l.brandId())
                    || has(workIds, l.workId()) || has(categoryIds, l.categoryId());
        }
        private static boolean has(Set<String> set, String value) { return value != null && set.contains(value); }
        private boolean excluded(Line l) {
            return has(excludeProductIds, l.productId()) || has(excludeSkuIds, l.skuId());
        }
    }
    public record Tier(long threshold, long value) {}
    /** 計算所需的活動定義（資格、期間、次數已由呼叫端核對）。 */
    public record Promo(String id, String name, String kind, String scope, Targets targets, long minSubtotalTwd, Long maxDiscountTwd,
                        boolean stackable, int priority, Long remainingBudgetTwd,
                        long amountTwd, int percent, List<Tier> tiers, int buy, int get, Set<String> bundleProductIds,
                        Map<String, Long> salePrices) {}

    public record Allocation(String group, String skuId, long amountTwd) {}  // skuId==null → 運費
    public record Applied(String promotionId, long goodsTwd, long shippingTwd, List<Allocation> allocations) {
        public long totalTwd() { return goodsTwd + shippingTwd; }
    }
    public record Rejected(String promotionId, String reason) {}
    public record Result(List<Applied> applied, List<Rejected> rejected, long discountTwd) {}

    public static Result evaluate(List<Line> lines, List<Group> groups, List<Promo> candidates) {
        var rejected = new ArrayList<Rejected>();
        var goods = new ArrayList<Promo>();
        var ship = new ArrayList<Promo>();
        for (var p : candidates) (p.kind().equals("FREE_SHIPPING") ? ship : goods).add(p);
        goods.sort(Comparator.comparingInt(Promo::priority).thenComparing(Promo::id));
        ship.sort(Comparator.comparingInt(Promo::priority).thenComparing(Promo::id));

        // 商品類：方案 A＝最佳單一不可疊加；方案 B＝所有可疊加依序。
        List<Applied> best = List.of();
        long bestTotal = 0;
        for (var p : goods) {
            if (p.stackable()) continue;
            var state = new State(lines, groups);
            var a = apply(p, state);
            if (a != null && a.totalTwd() > bestTotal) { best = List.of(a); bestTotal = a.totalTwd(); }
        }
        var stackState = new State(lines, groups);
        var stacked = new ArrayList<Applied>();
        for (var p : goods) {
            if (!p.stackable()) continue;
            var a = apply(p, stackState);
            if (a != null) stacked.add(a);
        }
        long stackedTotal = stacked.stream().mapToLong(Applied::totalTwd).sum();
        List<Applied> chosen = stackedTotal > bestTotal ? stacked : best;

        // 把選中的商品折扣重新套到乾淨狀態（確保額度一致），再算運費。
        var state = new State(lines, groups);
        var out = new ArrayList<Applied>();
        var chosenIds = new HashSet<String>();
        for (var c : chosen) chosenIds.add(c.promotionId());
        for (var p : goods) if (chosenIds.contains(p.id())) { var a = apply(p, state); if (a != null) out.add(a); }
        Applied bestShip = null;
        for (var p : ship) {
            var a = apply(p, state.copy());
            if (a != null && (bestShip == null || a.totalTwd() > bestShip.totalTwd())) bestShip = a;
        }
        if (bestShip != null) {
            String id = bestShip.promotionId();
            out.add(apply(ship.stream().filter(p -> p.id().equals(id)).findFirst().orElseThrow(), state));
        }
        var appliedIds = new HashSet<String>();
        out.forEach(a -> appliedIds.add(a.promotionId()));
        for (var p : candidates) if (!appliedIds.contains(p.id())) rejected.add(new Rejected(p.id(), reasonFor(p, lines, groups, appliedIds)));
        return new Result(out, rejected, out.stream().mapToLong(Applied::totalTwd).sum());
    }

    private static String reasonFor(Promo p, List<Line> lines, List<Group> groups, Set<String> applied) {
        var alone = apply(p, new State(lines, groups));
        if (alone == null) {
            long eligible = lines.stream().filter(l -> inScope(p, l)).mapToLong(Line::total).sum();
            if (eligible == 0) return "購物車沒有適用此優惠的商品";
            if (eligible < p.minSubtotalTwd()) return "未達最低消費 NT$ " + p.minSubtotalTwd();
            return "目前內容不符合此優惠條件";
        }
        return "與其他優惠不可併用，已套用折抵較多的組合";
    }

    static boolean inScope(Promo p, Line l) {
        if (p.scope().equals("STOCK") && !l.kind().equals("STOCK")) return false;
        if (p.scope().equals("PREORDER") && !l.kind().equals("PREORDER")) return false;
        return p.targets().matches(l);
    }

    /** 分攤狀態：各品項剩餘可折金額、各子單剩餘可折額度、各子單剩餘運費。 */
    static final class State {
        final List<Line> lines; final List<Group> groups;
        final long[] lineLeft; final Map<String, Long> capLeft = new LinkedHashMap<>(); final Map<String, Long> shipLeft = new LinkedHashMap<>();
        State(List<Line> lines, List<Group> groups) {
            this.lines = lines; this.groups = groups; lineLeft = new long[lines.size()];
            for (int i = 0; i < lines.size(); i++) lineLeft[i] = lines.get(i).total();
            for (var g : groups) { capLeft.put(g.key(), Math.max(0, g.capTwd())); shipLeft.put(g.key(), g.shippingTwd()); }
        }
        State copy() {
            var s = new State(lines, groups);
            System.arraycopy(lineLeft, 0, s.lineLeft, 0, lineLeft.length);
            s.capLeft.putAll(capLeft); s.shipLeft.putAll(shipLeft);
            return s;
        }
    }

    /** 計算並寫入狀態；無折扣時回 null（狀態不變）。 */
    static Applied apply(Promo p, State s) {
        var idx = new ArrayList<Integer>();
        for (int i = 0; i < s.lines.size(); i++) if (inScope(p, s.lines.get(i))) idx.add(i);
        if (idx.isEmpty()) return null;
        long eligible = 0; int units = 0;
        for (int i : idx) { eligible += s.lines.get(i).total(); units += s.lines.get(i).quantity(); }
        if (eligible < p.minSubtotalTwd()) return null;
        long net = 0;
        for (int i : idx) net += s.lineLeft[i];

        if (p.kind().equals("FREE_SHIPPING")) {
            var groupsInScope = new LinkedHashSet<String>();
            for (int i : idx) groupsInScope.add(s.lines.get(i).group());
            long want = p.maxDiscountTwd() == null ? Long.MAX_VALUE : p.maxDiscountTwd();
            if (p.remainingBudgetTwd() != null) want = Math.min(want, p.remainingBudgetTwd());
            var alloc = new ArrayList<Allocation>();
            long total = 0;
            // 運費記在承運子單；只要該子單（或合併寄送的承運子單）有適用商品就免運
            for (var g : s.groups) {
                long fee = s.shipLeft.get(g.key());
                if (fee <= 0 || want <= 0) continue;
                if (g.carries().stream().noneMatch(groupsInScope::contains)) continue;
                long take = Math.min(Math.min(fee, want), s.capLeft.get(g.key()));
                if (take <= 0) continue;
                alloc.add(new Allocation(g.key(), null, take));
                s.shipLeft.put(g.key(), fee - take); s.capLeft.put(g.key(), s.capLeft.get(g.key()) - take);
                want -= take; total += take;
            }
            return total == 0 ? null : new Applied(p.id(), 0, total, alloc);
        }

        long raw = switch (p.kind()) {
            case "AMOUNT_OFF" -> p.amountTwd();
            case "PERCENT_OFF" -> net * p.percent() / 100;
            case "TIERED" -> {
                long v = 0;
                for (var t : p.tiers()) if (eligible >= t.threshold()) v = Math.max(v, t.value());
                yield v;
            }
            case "MULTI_BUY" -> {
                int pct = 0;
                for (var t : p.tiers()) if (units >= t.threshold()) pct = (int) Math.max(pct, t.value());
                yield net * pct / 100;
            }
            case "BUY_X_GET_Y" -> {
                var prices = new ArrayList<Long>();
                for (int i : idx) for (int k = 0; k < s.lines.get(i).quantity(); k++) prices.add(s.lines.get(i).unitPriceTwd());
                prices.sort(Comparator.reverseOrder());
                int free = (prices.size() / (p.buy() + p.get())) * p.get();
                long v = 0;
                for (int k = 0; k < free; k++) v += prices.get(prices.size() - 1 - k);
                yield v;
            }
            case "BUNDLE" -> {
                int times = Integer.MAX_VALUE;
                for (String pid : p.bundleProductIds()) {
                    int q = 0;
                    for (int i : idx) if (s.lines.get(i).productId().equals(pid)) q += s.lines.get(i).quantity();
                    times = Math.min(times, q);
                }
                yield p.bundleProductIds().isEmpty() || times == Integer.MAX_VALUE ? 0 : p.amountTwd() * times;
            }
            case "SALE_PRICE" -> {
                long v = 0;
                for (int i : idx) {
                    var l = s.lines.get(i);
                    Long sale = p.salePrices().get(l.skuId());
                    if (sale != null && sale < l.unitPriceTwd()) v += (l.unitPriceTwd() - sale) * l.quantity();
                }
                yield v;
            }
            default -> 0L;
        };
        if (p.maxDiscountTwd() != null) raw = Math.min(raw, p.maxDiscountTwd());
        if (p.remainingBudgetTwd() != null) raw = Math.min(raw, p.remainingBudgetTwd());
        raw = Math.min(raw, net);
        if (raw <= 0) return null;

        // SALE_PRICE 的折扣屬於特定 SKU：權重只給有特價的品項
        var weights = new long[s.lines.size()];
        for (int i : idx) {
            var l = s.lines.get(i);
            if (p.kind().equals("SALE_PRICE")) {
                Long sale = p.salePrices().get(l.skuId());
                weights[i] = sale != null && sale < l.unitPriceTwd() ? Math.min(s.lineLeft[i], (l.unitPriceTwd() - sale) * l.quantity()) : 0;
            } else weights[i] = s.lineLeft[i];
        }
        // 第一層：分到子單（權重＝該子單適用品項剩餘金額，容量＝min(權重, 子單剩餘額度)）
        var groupKeys = new ArrayList<String>(s.capLeft.keySet());
        long[] gw = new long[groupKeys.size()], gc = new long[groupKeys.size()];
        for (int g = 0; g < groupKeys.size(); g++) {
            long w = 0;
            for (int i : idx) if (s.lines.get(i).group().equals(groupKeys.get(g))) w += weights[i];
            gw[g] = w; gc[g] = Math.min(w, s.capLeft.get(groupKeys.get(g)));
        }
        long[] perGroup = waterFill(raw, gw, gc);
        var alloc = new ArrayList<Allocation>();
        long total = 0;
        for (int g = 0; g < groupKeys.size(); g++) {
            if (perGroup[g] == 0) continue;
            String key = groupKeys.get(g);
            var members = new ArrayList<Integer>();
            for (int i : idx) if (s.lines.get(i).group().equals(key) && weights[i] > 0) members.add(i);
            long[] w = new long[members.size()];
            for (int m = 0; m < members.size(); m++) w[m] = weights[members.get(m)];
            long[] per = waterFill(perGroup[g], w, w);
            for (int m = 0; m < members.size(); m++) {
                if (per[m] == 0) continue;
                int i = members.get(m);
                s.lineLeft[i] -= per[m];
                alloc.add(new Allocation(key, s.lines.get(i).skuId(), per[m]));
                total += per[m];
            }
            s.capLeft.put(key, s.capLeft.get(key) - perGroup[g]);
        }
        return total == 0 ? null : new Applied(p.id(), total, 0, merge(alloc));
    }

    private static List<Allocation> merge(List<Allocation> in) {
        var m = new LinkedHashMap<String, Allocation>();
        for (var a : in) m.merge(a.group() + "|" + a.skuId(), a, (x, y) -> new Allocation(x.group(), x.skuId(), x.amountTwd() + y.amountTwd()));
        return new ArrayList<>(m.values());
    }

    /**
     * 依權重比例分配 amount，每項不超過 capacity；超出的部分再分給仍有容量的項目，直到分完或無容量。
     * 每輪用最大餘數法取整（同餘數依索引順序），結果總和 ≤ amount。
     */
    static long[] waterFill(long amount, long[] weight, long[] capacity) {
        int n = weight.length;
        long[] out = new long[n];
        long left = amount;
        while (left > 0) {
            long sumW = 0;
            for (int i = 0; i < n; i++) if (out[i] < capacity[i] && weight[i] > 0) sumW += weight[i];
            if (sumW == 0) break;
            long[] share = new long[n];
            double[] rem = new double[n];
            long given = 0;
            for (int i = 0; i < n; i++) {
                if (out[i] >= capacity[i] || weight[i] <= 0) continue;
                // 以 BigInteger 等價的整數運算避免溢位：left*weight/sumW
                java.math.BigInteger num = java.math.BigInteger.valueOf(left).multiply(java.math.BigInteger.valueOf(weight[i]));
                var qr = num.divideAndRemainder(java.math.BigInteger.valueOf(sumW));
                share[i] = qr[0].longValue();
                rem[i] = qr[1].doubleValue() / sumW;
                given += share[i];
            }
            long extra = left - given;
            var order = new ArrayList<Integer>();
            for (int i = 0; i < n; i++) if (out[i] < capacity[i] && weight[i] > 0) order.add(i);
            order.sort((a, b) -> Double.compare(rem[b], rem[a]) != 0 ? Double.compare(rem[b], rem[a]) : Integer.compare(a, b));
            for (int k = 0; k < order.size() && extra > 0; k++, extra--) share[order.get(k)]++;
            long moved = 0;
            for (int i = 0; i < n; i++) {
                long take = Math.min(share[i], capacity[i] - out[i]);
                out[i] += take; moved += take;
            }
            if (moved == 0) break;
            left -= moved;
        }
        return out;
    }
}
