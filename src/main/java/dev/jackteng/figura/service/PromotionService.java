package dev.jackteng.figura.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jackteng.figura.dto.PromotionPayloads.*;
import dev.jackteng.figura.mapper.FulfillmentMapper;
import dev.jackteng.figura.pojo.CustomUserDetails;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Commerce V3 Phase 1：促銷活動、優惠碼、會員優惠券與結帳折扣。
 * <p>
 * 上鎖順序（與既有寫入者一致，促銷永遠最後）：
 * <ul>
 *   <li>結帳：顧客 → 主檔 guard → 商品 → 批次（建立子單時）→ 促銷（ID 排序）→ 會員券。</li>
 *   <li>取消／逾期：顧客 → （批次）→ 訂單 → 使用紀錄 → 促銷 → 會員券。</li>
 *   <li>退款：員工／授權 → 顧客 → 訂單 → 付款 → 庫存 → 使用紀錄 → 促銷。</li>
 *   <li>員工管理：員工／授權 → 促銷。領券：顧客 → 促銷。</li>
 * </ul>
 * 金額全部在伺服器計算，計算規則見 {@link PromotionEngine}。
 */
@Service
public class PromotionService {
    @org.springframework.beans.factory.annotation.Autowired private InvoiceService invoices;
    private static final ZoneOffset TAIPEI = ZoneOffset.ofHours(8);
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final FulfillmentMapper staff;

    /**
     * 顧客端促銷總開關（預設關閉）。關閉時不計算任何折扣、不能領券，因此不會產生含折扣的訂單；
     * 部署時先以關閉狀態上線作為可回退基準，確認後再開啟（見 COMMERCE_V3_SERVER_HANDOFF.md）。
     */
    private final boolean enabled;
    @org.springframework.beans.factory.annotation.Autowired private LoyaltyService loyalty;
    public PromotionService(JdbcTemplate db, ObjectMapper json, FulfillmentMapper staff,
                            @org.springframework.beans.factory.annotation.Value("${shop.promotions.enabled:false}") boolean enabled) {
        this.db = db; this.json = json; this.staff = staff; this.enabled = enabled;
    }
    public boolean enabled() { return enabled; }
    private static ResponseStatusException fail(int status, String message) { return new ResponseStatusException(HttpStatus.valueOf(status), message); }

    // ======================= 定義讀取 =======================

    /** 資料庫中的活動定義（含使用量）。 */
    record Def(String id, String name, String description, String kind, String trigger, String audience, String scope, Map<String, Object> rules,
               Targets targets, long minSubtotal, Long maxDiscount, boolean stackable, int priority, LocalDateTime startsAt, LocalDateTime endsAt,
               Integer couponValidDays, Integer totalLimit, Integer perCustomerLimit, Integer issueLimit, int issuedCount, Long budget,
               int usedCount, long usedTwd, String status, int version) {}

    private Def def(Map<String, Object> r) {
        return new Def((String) r.get("id"), (String) r.get("name"), (String) r.get("description"), (String) r.get("kind"), (String) r.get("trigger_mode"),
                (String) r.get("audience"), (String) r.get("scope"), read(r.get("rules"), new TypeReference<Map<String, Object>>() {}),
                read(r.get("targets"), new TypeReference<Targets>() {}), num(r.get("min_subtotal_twd")), nullableLong(r.get("max_discount_twd")),
                Boolean.TRUE.equals(r.get("stackable")) || Objects.equals(r.get("stackable"), 1), (int) num(r.get("priority")),
                time(r.get("starts_at")), time(r.get("ends_at")), nullableInt(r.get("coupon_valid_days")), nullableInt(r.get("total_limit")),
                nullableInt(r.get("per_customer_limit")), nullableInt(r.get("issue_limit")), (int) num(r.get("issued_count")), nullableLong(r.get("budget_twd")),
                (int) num(r.get("used_count")), num(r.get("used_twd")), (String) r.get("status"), (int) num(r.get("version")));
    }
    private Def load(String id, boolean lock) {
        uuid(id);
        var rows = db.queryForList("SELECT * FROM promotion WHERE id=?" + (lock ? " FOR UPDATE" : ""), id);
        if (rows.isEmpty()) throw fail(404, "找不到促銷活動");
        return def(rows.get(0));
    }
    private LocalDateTime now() { return db.queryForObject("SELECT CURRENT_TIMESTAMP(6)", LocalDateTime.class); }

    static String effective(Def d, LocalDateTime now) {
        if (d.status().equals("ACTIVE")) return now.isBefore(d.startsAt()) ? "SCHEDULED" : now.isBefore(d.endsAt()) ? "ACTIVE" : "ENDED";
        return d.status();
    }

    // ======================= 結帳定價 =======================

    /** 結帳輸入的一行（CheckoutService 由購物車轉成）。 */
    public record CartLine(String group, String kind, String productId, String skuId, long unitPriceTwd, int quantity) {}
    /** 一張子單：運費、可折上限、運費涵蓋的子單。 */
    public record CartGroup(String key, String kind, long shippingTwd, long capTwd, Set<String> carries) {}
    /** 定價結果：顧客看到的摘要、分攤、以及結帳寫入需要的內部資料。 */
    public record Priced(Pricing pricing, Map<String, Long> discountByGroup, List<PromotionEngine.Applied> applied, Map<String, Source> sources,
                         Map<String, Integer> versions, Map<String, Long> shippingDiscountByGroup) {
        public Priced(Pricing pricing, Map<String, Long> discountByGroup, List<PromotionEngine.Applied> applied, Map<String, Source> sources) {
            this(pricing, discountByGroup, applied, sources, Map.of(), Map.of());
        }
    }
    /** 某個套用活動的來源：優惠碼或會員券。 */
    public record Source(String code, String couponId) {}

    /**
     * 計算折扣（不寫入）。codes／couponIds 為顧客要求的優惠碼與會員券；自動活動一律納入。
     * 無效的優惠碼或會員券列在 rejected，並設定 invalid=true（下單時拒絕）。
     */
    @Transactional(readOnly = true)
    public Priced price(String customer, List<CartLine> lines, List<CartGroup> groups, List<String> codes, List<String> couponIds) {
        if (!enabled) {
            var off = new ArrayList<RejectedPromotion>();
            for (String c : codes == null ? List.<String>of() : codes) off.add(new RejectedPromotion(null, null, normalize(c), null, "優惠功能尚未啟用"));
            for (String c : couponIds == null ? List.<String>of() : couponIds) off.add(new RejectedPromotion(null, null, null, c, "優惠功能尚未啟用"));
            return new Priced(new Pricing(List.of(), off, 0), Map.of(), List.of(), Map.of());
        }
        if (lines.isEmpty()) return new Priced(Pricing.none(), Map.of(), List.of(), Map.of());
        var now = now();
        var rejected = new ArrayList<RejectedPromotion>();
        var defs = new LinkedHashMap<String, Def>();
        var sources = new HashMap<String, Source>();
        for (var r : db.queryForList("SELECT * FROM promotion WHERE status='ACTIVE' AND trigger_mode='AUTO' AND starts_at<=? AND ends_at>? ORDER BY priority,id LIMIT 50", now, now)) {
            var d = def(r);
            defs.put(d.id(), d);
            sources.put(d.id(), new Source(null, null));
        }
        for (String raw : codes == null ? List.<String>of() : codes) {
            String code = normalize(raw);
            var found = db.queryForList("SELECT p.* FROM promotion_code c JOIN promotion p ON p.id=c.promotion_id WHERE c.code=?", code);
            if (found.isEmpty()) { rejected.add(new RejectedPromotion(null, null, code, null, "優惠碼不存在")); continue; }
            var d = def(found.get(0));
            String why = d.trigger().equals("CODE") ? unavailable(d, now) : "此優惠不需輸入優惠碼";
            if (why != null) { rejected.add(new RejectedPromotion(d.id(), d.name(), code, null, why)); continue; }
            if (defs.containsKey(d.id())) continue;
            defs.put(d.id(), d);
            sources.put(d.id(), new Source(code, null));
        }
        for (String id : couponIds == null ? List.<String>of() : couponIds) {
            uuid(id);
            var found = db.queryForList("SELECT c.status cstatus, c.expires_at cexpires, p.* FROM customer_coupon c JOIN promotion p ON p.id=c.promotion_id WHERE c.id=? AND c.customer_id=?", id, customer);
            if (found.isEmpty()) { rejected.add(new RejectedPromotion(null, null, null, id, "找不到本人優惠券")); continue; }
            var d = def(found.get(0));
            String why = !"AVAILABLE".equals(found.get(0).get("cstatus")) ? "優惠券已使用或保留中"
                    : !time(found.get(0).get("cexpires")).isAfter(now) ? "優惠券已過期" : unavailable(d, now);
            if (why != null) { rejected.add(new RejectedPromotion(d.id(), d.name(), null, id, why)); continue; }
            if (defs.containsKey(d.id())) continue;
            defs.put(d.id(), d);
            sources.put(d.id(), new Source(null, id));
        }
        // 對象與次數資格
        var candidates = new ArrayList<PromotionEngine.Promo>();
        for (var d : defs.values()) {
            String why = audienceAndLimits(customer, d);
            if (why != null) {
                // 自動活動不符資格不是顧客的要求，不列入 rejected（否則會被當成無效優惠碼而擋下結帳）
                var src = sources.get(d.id());
                if (src.code() != null || src.couponId() != null) rejected.add(new RejectedPromotion(d.id(), d.name(), src.code(), src.couponId(), why));
                continue;
            }
            candidates.add(promo(d));
        }
        var attrs = attributes(lines.stream().map(CartLine::productId).collect(Collectors.toCollection(TreeSet::new)));
        var engineLines = lines.stream().map(l -> {
            var a = attrs.getOrDefault(l.productId(), new String[3]);
            return new PromotionEngine.Line(l.group(), l.kind(), l.productId(), l.skuId(), a[0], a[1], a[2], l.unitPriceTwd(), l.quantity());
        }).toList();
        var engineGroups = groups.stream().map(g -> new PromotionEngine.Group(g.key(), g.kind(), g.shippingTwd(), g.capTwd(), g.carries())).toList();
        var result = PromotionEngine.evaluate(engineLines, engineGroups, candidates);
        var applied = new ArrayList<AppliedPromotion>();
        var byGroup = new LinkedHashMap<String, Long>();
        var shipByGroup = new LinkedHashMap<String, Long>();
        var versions = new HashMap<String, Integer>();
        for (var a : result.applied()) {
            var d = defs.get(a.promotionId());
            versions.put(d.id(), d.version());
            applied.add(new AppliedPromotion(d.id(), d.name(), d.kind(), sources.get(d.id()).code(), sources.get(d.id()).couponId(), a.goodsTwd(), a.shippingTwd()));
            for (var x : a.allocations()) {
                byGroup.merge(x.group(), x.amountTwd(), Long::sum);
                if (x.skuId() == null) shipByGroup.merge(x.group(), x.amountTwd(), Long::sum);
            }
        }
        for (var r : result.rejected()) {
            var d = defs.get(r.promotionId());
            // 自動活動沒套用到不必告訴顧客（例如購物車沒有適用商品）
            if (sources.get(d.id()).code() == null && sources.get(d.id()).couponId() == null) continue;
            rejected.add(new RejectedPromotion(d.id(), d.name(), sources.get(d.id()).code(), sources.get(d.id()).couponId(), r.reason()));
        }
        return new Priced(new Pricing(applied, rejected, result.discountTwd()), byGroup, result.applied(), sources, versions, shipByGroup);
    }

    /** 顧客要求的優惠碼或優惠券本身無效（不是「不划算沒選上」）。下單時拒絕，避免顧客以為有折扣。 */
    public static boolean hasInvalidRequest(Pricing p) {
        return p.rejected().stream().anyMatch(r -> !r.reason().startsWith("與其他優惠不可併用"));
    }

    /** 活動本身是否可用（狀態與期間）。 */
    private static String unavailable(Def d, LocalDateTime now) {
        if (!d.status().equals("ACTIVE")) return d.status().equals("PAUSED") ? "優惠活動暫停中" : "優惠活動已結束或尚未開放";
        if (now.isBefore(d.startsAt())) return "優惠活動尚未開始";
        if (!now.isBefore(d.endsAt())) return "優惠活動已結束";
        return null;
    }

    /** 對象、總次數、每人次數、預算。 */
    private String audienceAndLimits(String customer, Def d) {
        switch (d.audience()) {
            case "NEW_MEMBER" -> { if (hasPaidOrder(customer)) return "此優惠限首次購物的新會員"; }
            case "BIRTHDAY" -> { if (!loyalty.enabled() || !loyalty.birthdayMonth(customer)) return "此優惠限當月壽星"; }
            case "TIER" -> {
                @SuppressWarnings("unchecked") var tiers = (List<String>) d.rules().getOrDefault("tierIds", List.of());
                String tier = loyalty.enabled() ? loyalty.tierId(customer) : null;
                if (tier == null || !tiers.contains(tier)) return "此優惠限指定會員等級";
            }
            default -> {}
        }
        if (d.totalLimit() != null && d.usedCount() >= d.totalLimit()) return "優惠名額已用完";
        if (d.budget() != null && d.usedTwd() >= d.budget()) return "優惠預算已用完";
        if (d.perCustomerLimit() != null && used(customer, d.id()) >= d.perCustomerLimit()) return "已達每人使用次數上限";
        return null;
    }
    private int used(String customer, String promotion) {
        return db.queryForObject("SELECT COUNT(*) FROM promotion_redemption WHERE customer_id=? AND promotion_id=? AND status<>'RELEASED'", Integer.class, customer, promotion);
    }
    private boolean hasPaidOrder(String customer) {
        return db.queryForObject("SELECT (SELECT COUNT(*) FROM customer_order WHERE customer_id=? AND paid_at IS NOT NULL)+(SELECT COUNT(*) FROM preorder_order WHERE customer_id=? AND status IN ('PAID','REFUNDED'))",
                Integer.class, customer, customer) > 0;
    }

    /** 商品的品牌／作品／分類（給指定對象比對用）。 */
    private Map<String, String[]> attributes(Collection<String> products) {
        var out = new HashMap<String, String[]>();
        if (products.isEmpty()) return out;
        String in = products.stream().map(x -> "?").collect(Collectors.joining(","));
        db.query("SELECT id,brand_id,work_id,category_id FROM catalog_product WHERE id IN (" + in + ")",
                rs -> { out.put(rs.getString(1), new String[]{rs.getString(2), rs.getString(3), rs.getString(4)}); }, products.toArray());
        return out;
    }

    @SuppressWarnings("unchecked")
    private PromotionEngine.Promo promo(Def d) {
        var r = d.rules();
        var tiers = new ArrayList<PromotionEngine.Tier>();
        for (var t : (List<Map<String, Object>>) r.getOrDefault("tiers", List.of())) tiers.add(new PromotionEngine.Tier(num(t.get("threshold")), num(t.get("value"))));
        var sale = new HashMap<String, Long>();
        for (var s : (List<Map<String, Object>>) r.getOrDefault("salePrices", List.of())) sale.put((String) s.get("skuId"), num(s.get("priceTwd")));
        var t = d.targets();
        var targets = new PromotionEngine.Targets(set(t.productIds()), set(t.skuIds()), set(t.brandIds()), set(t.workIds()), set(t.categoryIds()),
                set(t.excludeProductIds()), set(t.excludeSkuIds()));
        Long remaining = d.budget() == null ? null : Math.max(0, d.budget() - d.usedTwd());
        return new PromotionEngine.Promo(d.id(), d.name(), d.kind(), d.scope(), targets, d.minSubtotal(), d.maxDiscount(), d.stackable(), d.priority(), remaining,
                r.get("amountTwd") == null ? 0 : num(r.get("amountTwd")), r.get("percent") == null ? 0 : (int) num(r.get("percent")), tiers,
                r.get("buy") == null ? 0 : (int) num(r.get("buy")), r.get("get") == null ? 0 : (int) num(r.get("get")),
                new LinkedHashSet<>((List<String>) r.getOrDefault("bundleProductIds", List.of())), sale);
    }
    private static Set<String> set(List<String> l) { return l == null ? Set.of() : new HashSet<>(l); }

    // ======================= 結帳寫入與生命週期 =======================

    /** 子單建立後的對應：group key → {kind, orderId}。 */
    public record OrderRef(String kind, String orderId) {}

    /**
     * 結帳交易內，子單都已建立後呼叫：鎖定促銷（ID 排序）與會員券，重新核對名額／預算／每人次數，寫入使用紀錄與分攤。
     * 任何一項不再成立就 409，整筆結帳回滾。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reserve(String customer, String groupId, Priced priced, Map<String, OrderRef> orders) {
        if (priced.applied().isEmpty()) return;
        var now = now();
        var ids = priced.applied().stream().map(PromotionEngine.Applied::promotionId).sorted().toList();
        var locked = new HashMap<String, Def>();
        for (String id : ids) locked.put(id, load(id, true));
        for (var a : priced.applied()) {
            var d = locked.get(a.promotionId());
            String why = unavailable(d, now);
            if (why == null) why = audienceAndLimits(customer, d);
            if (why == null && d.budget() != null && d.usedTwd() + a.totalTwd() > d.budget()) why = "優惠預算已用完";
            // 定價時讀到的定義與上鎖後不同（期間被修改）→ 不以舊規則成立
            if (why == null && !Objects.equals(priced.versions().get(d.id()), d.version())) why = "活動內容已更新";
            if (why != null) throw fail(409, "優惠已變更（" + d.name() + "：" + why + "），請重新核對");
        }
        var couponIds = priced.sources().values().stream().map(Source::couponId).filter(Objects::nonNull).sorted().toList();
        for (String c : couponIds) {
            var row = db.queryForList("SELECT status,expires_at FROM customer_coupon WHERE id=? AND customer_id=? FOR UPDATE", c, customer);
            if (row.isEmpty() || !"AVAILABLE".equals(row.get(0).get("status")) || !time(row.get(0).get("expires_at")).isAfter(now))
                throw fail(409, "優惠券已使用或過期，請重新核對");
        }
        for (var a : priced.applied()) {
            var d = locked.get(a.promotionId());
            var src = priced.sources().get(d.id());
            String id = UUID.randomUUID().toString();
            var snapshot = new LinkedHashMap<String, Object>();
            snapshot.put("name", d.name()); snapshot.put("kind", d.kind()); snapshot.put("version", d.version()); snapshot.put("rules", d.rules());
            snapshot.put("scope", d.scope()); snapshot.put("minSubtotalTwd", d.minSubtotal()); snapshot.put("maxDiscountTwd", d.maxDiscount());
            db.update("INSERT INTO promotion_redemption(id,promotion_id,customer_id,checkout_group_id,coupon_id,code,goods_discount_twd,shipping_discount_twd,snapshot) VALUES(?,?,?,?,?,?,?,?,?)",
                    id, d.id(), customer, groupId, src.couponId(), src.code(), a.goodsTwd(), a.shippingTwd(), write(snapshot));
            for (var x : a.allocations()) {
                var ref = orders.get(x.group());
                if (ref == null) throw new IllegalStateException("折扣分攤找不到子單 " + x.group());
                db.update("INSERT INTO order_discount_line(redemption_id,order_kind,order_id,line_type,sku_id,amount_twd) VALUES(?,?,?,?,?,?)",
                        id, ref.kind(), ref.orderId(), x.skuId() == null ? "SHIPPING" : "GOODS", x.skuId(), x.amountTwd());
            }
            db.update("UPDATE promotion SET used_count=used_count+1,used_twd=used_twd+? WHERE id=?", a.totalTwd(), d.id());
            if (src.couponId() != null && db.update("UPDATE customer_coupon SET status='RESERVED',version=version+1 WHERE id=? AND status='AVAILABLE'", src.couponId()) != 1)
                throw fail(409, "優惠券已使用，請重新核對");
        }
        db.update("UPDATE checkout_group SET discount_twd=? WHERE id=?", priced.pricing().discountTwd(), groupId);
    }

    /** 任一子單首次付款成功：保留轉為已使用，會員券轉為已使用。在付款交易內呼叫。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void onPaid(String kind, String orderId) {
        for (var r : redemptionsOf(kind, orderId, true)) {
            if (!"RESERVED".equals(r.get("status"))) continue;
            db.update("UPDATE promotion_redemption SET status='CONSUMED',updated_at=CURRENT_TIMESTAMP(6) WHERE id=?", r.get("id"));
            if (r.get("coupon_id") != null)
                db.update("UPDATE customer_coupon SET status='USED',used_at=CURRENT_TIMESTAMP(6),version=version+1 WHERE id=? AND status='RESERVED'", r.get("coupon_id"));
        }
    }

    /**
     * 子單未付款關閉（取消或逾期）：同一結帳的子單全部未付款關閉時釋放（名額、預算、會員券歸還）；
     * 否則只回沖這張子單的折扣（預算歸還）。在關閉交易內呼叫，每張子單最多回沖一次。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void onClosed(String kind, String orderId) {
        loyalty.restoreTenders(kind, orderId, false);
        for (var r : redemptionsOf(kind, orderId, true)) {
            String id = (String) r.get("id"), group = (String) r.get("checkout_group_id");
            long reversed = reverseLines(id, kind, orderId);
            boolean allClosedUnpaid = "RESERVED".equals(r.get("status")) && db.queryForObject("""
                    SELECT COUNT(*) FROM checkout_group_order g
                    LEFT JOIN customer_order o ON o.id=g.stock_order_id
                    LEFT JOIN preorder_order p ON p.id=g.preorder_order_id
                    WHERE g.group_id=? AND NOT ((o.id IS NOT NULL AND o.status IN ('CANCELLED','EXPIRED')) OR (p.id IS NOT NULL AND p.status IN ('CANCELLED','EXPIRED')))""",
                    Integer.class, group) == 0;
            load((String) r.get("promotion_id"), true);
            if (allClosedUnpaid) {
                long total = num(r.get("goods_discount_twd")) + num(r.get("shipping_discount_twd")), already = num(r.get("reversed_twd"));
                // 這次之前已回沖的部分當時已退回預算；剩下的（含本次）一次退回
                db.update("UPDATE promotion SET used_count=used_count-1,used_twd=used_twd-? WHERE id=?", total - already, r.get("promotion_id"));
                db.update("UPDATE promotion_redemption SET status='RELEASED',reversed_twd=?,updated_at=CURRENT_TIMESTAMP(6) WHERE id=?", total, id);
                db.update("UPDATE order_discount_line SET reversed_at=COALESCE(reversed_at,CURRENT_TIMESTAMP(6)) WHERE redemption_id=?", id);
                if (r.get("coupon_id") != null)
                    db.update("UPDATE customer_coupon SET status='AVAILABLE',version=version+1 WHERE id=? AND status='RESERVED'", r.get("coupon_id"));
            } else if (reversed > 0) {
                db.update("UPDATE promotion SET used_twd=used_twd-? WHERE id=?", reversed, r.get("promotion_id"));
                db.update("UPDATE promotion_redemption SET reversed_twd=reversed_twd+?,updated_at=CURRENT_TIMESTAMP(6) WHERE id=?", reversed, id);
            }
        }
    }

    /** 子單整筆退款：回沖這張子單的折扣（預算歸還），會員券不重新發放。在退款交易內呼叫。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void onRefunded(String kind, String orderId) {
        invoices.onRefunded(kind, orderId);
        String owner = db.queryForObject("SELECT customer_id FROM " + (kind.equals("STOCK") ? "customer_order" : "preorder_order") + " WHERE id=?", String.class, orderId);
        loyalty.onRefund(owner, kind, orderId);
        for (var r : redemptionsOf(kind, orderId, true)) {
            long reversed = reverseLines((String) r.get("id"), kind, orderId);
            if (reversed == 0) continue;
            load((String) r.get("promotion_id"), true);
            db.update("UPDATE promotion SET used_twd=used_twd-? WHERE id=?", reversed, r.get("promotion_id"));
            db.update("UPDATE promotion_redemption SET reversed_twd=reversed_twd+?,updated_at=CURRENT_TIMESTAMP(6) WHERE id=?", reversed, r.get("id"));
        }
    }

    /** 這張子單所屬結帳的所有使用紀錄（即使這張子單本身沒有分到折扣，也要能釋放或轉為已使用）。 */
    private List<Map<String, Object>> redemptionsOf(String kind, String orderId, boolean lock) {
        String column = kind.equals("STOCK") ? "stock_order_id" : "preorder_order_id";
        return db.queryForList("SELECT r.* FROM promotion_redemption r WHERE r.checkout_group_id=(SELECT group_id FROM checkout_group_order WHERE " + column + "=?) ORDER BY r.promotion_id"
                + (lock ? " FOR UPDATE" : ""), orderId);
    }
    private long reverseLines(String redemption, String kind, String orderId) {
        Long sum = db.queryForObject("SELECT COALESCE(SUM(amount_twd),0) FROM order_discount_line WHERE redemption_id=? AND order_kind=? AND order_id=? AND reversed_at IS NULL",
                Long.class, redemption, kind, orderId);
        db.update("UPDATE order_discount_line SET reversed_at=CURRENT_TIMESTAMP(6) WHERE redemption_id=? AND order_kind=? AND order_id=? AND reversed_at IS NULL", redemption, kind, orderId);
        return sum == null ? 0 : sum;
    }

    /** 訂單的折扣明細（顧客與員工訂單詳情用）。 */
    public record OrderDiscount(String promotionId, String name, String code, String lineType, String skuId, long amountTwd, boolean reversed) {}
    @Transactional(readOnly = true)
    public List<OrderDiscount> forOrder(String kind, String orderId) {
        return db.query("SELECT l.*,r.promotion_id,r.code,JSON_UNQUOTE(JSON_EXTRACT(r.snapshot,'$.name')) name FROM order_discount_line l JOIN promotion_redemption r ON r.id=l.redemption_id WHERE l.order_kind=? AND l.order_id=? ORDER BY l.id",
                (rs, n) -> new OrderDiscount(rs.getString("promotion_id"), rs.getString("name"), rs.getString("code"), rs.getString("line_type"), rs.getString("sku_id"),
                        rs.getLong("amount_twd"), rs.getTimestamp("reversed_at") != null), kind, orderId);
    }

    // ======================= 顧客：活動、領券、我的優惠券 =======================

    /** 公開活動：已啟用、在期間內、非 DRAFT。customer 可為 null（未登入）。 */
    @Transactional(readOnly = true)
    public List<Public> publicList(String customer) {
        if (!enabled) return List.of();
        var now = now();
        var out = new ArrayList<Public>();
        for (var r : db.queryForList("SELECT * FROM promotion WHERE status='ACTIVE' AND starts_at<=? AND ends_at>? AND trigger_mode IN ('AUTO','CLAIM') ORDER BY priority,starts_at,id LIMIT 100", now, now)) {
            var d = def(r);
            boolean claimed = customer != null && d.trigger().equals("CLAIM")
                    && db.queryForObject("SELECT COUNT(*) FROM customer_coupon WHERE promotion_id=? AND customer_id=? AND source='CLAIM'", Integer.class, d.id(), customer) > 0;
            boolean soldOut = (d.issueLimit() != null && d.issuedCount() >= d.issueLimit()) || (d.totalLimit() != null && d.usedCount() >= d.totalLimit())
                    || (d.budget() != null && d.usedTwd() >= d.budget());
            out.add(toPublic(d, claimed, soldOut));
        }
        return out;
    }
    @SuppressWarnings("unchecked")
    private Public toPublic(Def d, boolean claimed, boolean soldOut) {
        var r = d.rules();
        return new Public(d.id(), d.name(), d.description(), d.kind(), d.trigger(), d.scope(), d.audience(), d.startsAt().atOffset(TAIPEI), d.endsAt().atOffset(TAIPEI),
                d.minSubtotal(), d.maxDiscount(), r.get("amountTwd") == null ? null : num(r.get("amountTwd")), r.get("percent") == null ? null : (int) num(r.get("percent")),
                tiers(r), r.get("buy") == null ? null : (int) num(r.get("buy")), r.get("get") == null ? null : (int) num(r.get("get")), d.stackable(), claimed, soldOut);
    }

    /** 領取 CLAIM 類活動的優惠券。每位會員每個活動最多領一次；requestId 重送回原結果。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Coupon claim(String customer, String promotionId, Claim in) {
        if (!enabled) throw fail(409, "優惠功能尚未啟用");
        if (db.queryForList("SELECT id FROM customer WHERE id=? AND enabled=TRUE FOR UPDATE", customer).isEmpty()) throw fail(401, "顧客登入狀態無效");
        var existing = db.queryForList("SELECT id FROM customer_coupon WHERE promotion_id=? AND customer_id=? AND source='CLAIM'", promotionId, customer);
        if (!existing.isEmpty()) return coupon(customer, (String) existing.get(0).get("id"));
        var d = load(promotionId, true);
        var now = now();
        if (!d.trigger().equals("CLAIM")) throw fail(409, "此活動不需領券");
        String why = unavailable(d, now);
        if (why == null && d.issueLimit() != null && d.issuedCount() >= d.issueLimit()) why = "優惠券已領完";
        if (why == null) why = audienceAndLimits(customer, d);
        if (why != null) throw fail(409, why);
        String id = UUID.randomUUID().toString();
        db.update("INSERT INTO customer_coupon(id,promotion_id,customer_id,source,source_ref,expires_at) VALUES(?,?,?,'CLAIM','CLAIM',?)", id, d.id(), customer, couponExpiry(d, now));
        db.update("UPDATE promotion SET issued_count=issued_count+1 WHERE id=?", d.id());
        return coupon(customer, id);
    }
    private static LocalDateTime couponExpiry(Def d, LocalDateTime now) {
        var end = d.endsAt();
        if (d.couponValidDays() != null && now.plusDays(d.couponValidDays()).isBefore(end)) end = now.plusDays(d.couponValidDays());
        return end;
    }

    @Transactional(readOnly = true)
    public List<Coupon> coupons(String customer) {
        var now = now();
        var out = new ArrayList<Coupon>();
        for (var r : db.queryForList("SELECT c.id cid,c.status cstatus,c.expires_at cexpires,c.claimed_at,c.used_at,p.* FROM customer_coupon c JOIN promotion p ON p.id=c.promotion_id WHERE c.customer_id=? ORDER BY c.status='AVAILABLE' DESC,c.expires_at,c.id LIMIT 200", customer))
            out.add(toCoupon(r, now));
        return out;
    }
    private Coupon coupon(String customer, String id) {
        var r = db.queryForList("SELECT c.id cid,c.status cstatus,c.expires_at cexpires,c.claimed_at,c.used_at,p.* FROM customer_coupon c JOIN promotion p ON p.id=c.promotion_id WHERE c.id=? AND c.customer_id=?", id, customer);
        if (r.isEmpty()) throw fail(404, "找不到優惠券");
        return toCoupon(r.get(0), now());
    }
    private Coupon toCoupon(Map<String, Object> r, LocalDateTime now) {
        var d = def(r);
        var expires = time(r.get("cexpires"));
        String status = (String) r.get("cstatus");
        if (status.equals("AVAILABLE") && !expires.isAfter(now)) status = "EXPIRED";
        boolean usable = status.equals("AVAILABLE") && unavailable(d, now) == null;
        var rules = d.rules();
        return new Coupon((String) r.get("cid"), d.id(), d.name(), d.description(), d.kind(), d.scope(), status, expires.atOffset(TAIPEI),
                time(r.get("claimed_at")).atOffset(TAIPEI), r.get("used_at") == null ? null : time(r.get("used_at")).atOffset(TAIPEI), d.minSubtotal(),
                rules.get("amountTwd") == null ? null : num(rules.get("amountTwd")), rules.get("percent") == null ? null : (int) num(rules.get("percent")), d.maxDiscount(), usable);
    }

    // ======================= 員工 =======================

    private String authorize(CustomUserDetails actor, String code) {
        String name = actor == null ? null : staff.lockActor(actor.getId());
        if (name == null || staff.lockPermission(actor.getId(), code).isEmpty()) throw fail(403, "員工或促銷授權已失效");
        return name;
    }

    @Transactional(readOnly = true)
    public List<Summary> list(String status) {
        if (status != null && !status.matches("DRAFT|ACTIVE|PAUSED|ENDED")) throw fail(400, "狀態篩選不正確");
        var now = now();
        return db.queryForList("SELECT * FROM promotion" + (status == null ? "" : " WHERE status=?") + " ORDER BY created_at DESC,id LIMIT 500",
                status == null ? new Object[0] : new Object[]{status}).stream().map(r -> summary(def(r), now)).toList();
    }
    private Summary summary(Def d, LocalDateTime now) {
        var codes = db.queryForList("SELECT code FROM promotion_code WHERE promotion_id=? ORDER BY code", String.class, d.id());
        return new Summary(d.id(), d.name(), d.kind(), d.trigger(), d.audience(), d.scope(), d.status(), effective(d, now), d.startsAt().atOffset(TAIPEI),
                d.endsAt().atOffset(TAIPEI), d.usedCount(), d.totalLimit(), d.usedTwd(), d.budget(), d.issuedCount(), d.issueLimit(), d.version(), codes);
    }

    @Transactional(readOnly = true)
    public Detail detail(String id) { return detail(load(id, false)); }
    @SuppressWarnings("unchecked")
    private Detail detail(Def d) {
        var r = d.rules();
        var stats = db.queryForMap("""
                SELECT COALESCE(SUM(status='RESERVED'),0) reserved, COALESCE(SUM(status='CONSUMED'),0) consumed, COALESCE(SUM(status='RELEASED'),0) released,
                       COALESCE(SUM(CASE WHEN status<>'RELEASED' THEN goods_discount_twd+shipping_discount_twd ELSE 0 END),0) discount,
                       COALESCE(SUM(CASE WHEN status<>'RELEASED' THEN reversed_twd ELSE 0 END),0) reversed
                FROM promotion_redemption WHERE promotion_id=?""", d.id());
        Long orders = db.queryForObject("""
                SELECT COALESCE(SUM(o.subtotal_twd+o.shipping_twd-o.discount_twd),0)+COALESCE(SUM(p.subtotal_twd+p.shipping_twd-p.discount_twd),0)
                FROM promotion_redemption r JOIN checkout_group_order g ON g.group_id=r.checkout_group_id
                LEFT JOIN customer_order o ON o.id=g.stock_order_id AND o.paid_at IS NOT NULL
                LEFT JOIN preorder_order p ON p.id=g.preorder_order_id AND p.status IN ('PAID','REFUNDED')
                WHERE r.promotion_id=? AND r.status='CONSUMED'""", Long.class, d.id());
        var audits = db.query("SELECT * FROM promotion_audit WHERE promotion_id=? ORDER BY created_at DESC,request_id LIMIT 100", (rs, n) -> new Audit(rs.getString("request_id"),
                rs.getString("action"), rs.getString("actor_username"), (Integer) rs.getObject("before_version"), rs.getInt("after_version"), rs.getString("note"),
                rs.getTimestamp("created_at").toLocalDateTime().atOffset(TAIPEI)), d.id());
        var sale = new ArrayList<SalePrice>();
        for (var s : (List<Map<String, Object>>) r.getOrDefault("salePrices", List.of())) sale.add(new SalePrice((String) s.get("skuId"), num(s.get("priceTwd"))));
        return new Detail(summary(d, now()), d.description(), r.get("amountTwd") == null ? null : num(r.get("amountTwd")), r.get("percent") == null ? null : (int) num(r.get("percent")),
                tiers(r), r.get("buy") == null ? null : (int) num(r.get("buy")), r.get("get") == null ? null : (int) num(r.get("get")),
                (List<String>) r.getOrDefault("bundleProductIds", List.of()), sale, d.targets(), d.minSubtotal(), d.maxDiscount(), d.stackable(), d.priority(),
                d.couponValidDays(), d.perCustomerLimit(),
                new Stats(num(stats.get("reserved")), num(stats.get("consumed")), num(stats.get("released")), num(stats.get("discount")), num(stats.get("reversed")), orders == null ? 0 : orders),
                audits);
    }

    /** 建立草稿。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Applied create(Write in, CustomUserDetails actor) {
        String username = authorize(actor, "promotions.create");
        String fingerprint = sha256("CREATE|" + write(in.withoutRequest()));
        var replay = replay(in.requestId(), "CREATE", fingerprint, actor);
        if (replay != null) return replay;
        var rules = validate(in);
        var codes = normalizeCodes(in.codes());
        String id = UUID.randomUUID().toString();
        db.update("""
                INSERT INTO promotion(id,name,description,kind,trigger_mode,audience,scope,rules,targets,min_subtotal_twd,max_discount_twd,stackable,priority,
                starts_at,ends_at,coupon_valid_days,total_limit,per_customer_limit,issue_limit,budget_twd,created_by) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
                id, in.name().trim(), blank(in.description()), in.kind(), in.triggerMode(), or(in.audience(), "ALL"), or(in.scope(), "ALL"), write(rules), write(targets(in.targets())),
                in.minSubtotalTwd() == null ? 0 : in.minSubtotalTwd(), in.maxDiscountTwd(), Boolean.TRUE.equals(in.stackable()), in.priority() == null ? 100 : in.priority(),
                local(in.startsAt()), local(in.endsAt()), in.couponValidDays(), in.totalLimit(), in.perCustomerLimit(), in.issueLimit(), in.budgetTwd(), actor.getId());
        insertCodes(id, codes);
        var d = load(id, false);
        audit(in.requestId(), d, actor, username, "CREATE", fingerprint, null, null);
        return new Applied(detail(d), false);
    }

    /** 修改：只有草稿與暫停中的活動可改；版本不符 409。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Applied update(String id, Write in, CustomUserDetails actor) {
        String username = authorize(actor, "promotions.update");
        if (in.expectedVersion() == null) throw fail(400, "需要 expectedVersion");
        if (in.codes() != null && !in.codes().isEmpty()) throw fail(400, "修改活動時請用新增優惠碼功能");
        String fingerprint = sha256("UPDATE|" + id + "|" + write(in.withoutRequest()));
        var replay = replay(in.requestId(), "UPDATE", fingerprint, actor);
        if (replay != null) return replay;
        var d = load(id, true);
        if (d.version() != in.expectedVersion()) throw fail(409, "活動已被修改，請重新讀取");
        if (!d.status().matches("DRAFT|PAUSED")) throw fail(409, "只有草稿或暫停中的活動可以修改");
        if (!d.kind().equals(in.kind()) || !d.trigger().equals(in.triggerMode())) {
            if (!d.status().equals("DRAFT")) throw fail(409, "已啟用過的活動不能更改類型或取得方式");
        }
        var rules = validate(in);
        db.update("""
                UPDATE promotion SET name=?,description=?,kind=?,trigger_mode=?,audience=?,scope=?,rules=?,targets=?,min_subtotal_twd=?,max_discount_twd=?,stackable=?,priority=?,
                starts_at=?,ends_at=?,coupon_valid_days=?,total_limit=?,per_customer_limit=?,issue_limit=?,budget_twd=?,version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE id=?""",
                in.name().trim(), blank(in.description()), in.kind(), in.triggerMode(), or(in.audience(), "ALL"), or(in.scope(), "ALL"), write(rules), write(targets(in.targets())),
                in.minSubtotalTwd() == null ? 0 : in.minSubtotalTwd(), in.maxDiscountTwd(), Boolean.TRUE.equals(in.stackable()), in.priority() == null ? 100 : in.priority(),
                local(in.startsAt()), local(in.endsAt()), in.couponValidDays(), in.totalLimit(), in.perCustomerLimit(), in.issueLimit(), in.budgetTwd(), id);
        var after = load(id, false);
        audit(in.requestId(), after, actor, username, "UPDATE", fingerprint, d.version(), null);
        return new Applied(detail(after), false);
    }

    /** 狀態：DRAFT→ACTIVE；ACTIVE⇄PAUSED；任何非 ENDED→ENDED。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Applied status(String id, StatusChange in, CustomUserDetails actor) {
        String username = authorize(actor, "promotions.status");
        String fingerprint = sha256("STATUS|" + id + "|" + in.expectedVersion() + "|" + in.status() + "|" + Objects.toString(blank(in.note()), ""));
        var replay = replay(in.requestId(), "STATUS_" + in.status(), fingerprint, actor);
        if (replay != null) return replay;
        var d = load(id, true);
        if (d.version() != in.expectedVersion()) throw fail(409, "活動已被修改，請重新讀取");
        boolean ok = switch (in.status()) {
            case "ACTIVE" -> d.status().equals("DRAFT") || d.status().equals("PAUSED");
            case "PAUSED" -> d.status().equals("ACTIVE");
            default -> !d.status().equals("ENDED");
        };
        if (!ok) throw fail(409, "目前狀態不能改為 " + in.status());
        if (in.status().equals("ACTIVE") && !now().isBefore(d.endsAt())) throw fail(409, "活動結束時間已過，請先修改期間");
        if (in.status().equals("ACTIVE") && d.trigger().equals("CODE") && db.queryForObject("SELECT COUNT(*) FROM promotion_code WHERE promotion_id=?", Integer.class, id) == 0)
            throw fail(409, "優惠碼活動需要至少一個優惠碼");
        db.update("UPDATE promotion SET status=?,version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE id=?", in.status(), id);
        var after = load(id, false);
        audit(in.requestId(), after, actor, username, "STATUS_" + in.status(), fingerprint, d.version(), blank(in.note()));
        return new Applied(detail(after), false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Applied addCodes(String id, AddCodes in, CustomUserDetails actor) {
        return addCodes(id,in,actor,null);
    }

    /** Import origin is recorded in the existing immutable business audit. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Applied addCodes(String id, AddCodes in, CustomUserDetails actor, String importNote) {
        String username = authorize(actor, "promotions.codes");
        var codes = normalizeCodes(in.codes());
        String fingerprint = sha256("CODES|" + id + "|" + in.expectedVersion() + "|" + String.join(",", new TreeSet<>(codes))+(importNote==null?"":"|"+importNote));
        var replay = replay(in.requestId(), "CODES", fingerprint, actor);
        if (replay != null) return replay;
        var d = load(id, true);
        if (d.version() != in.expectedVersion()) throw fail(409, "活動已被修改，請重新讀取");
        if (!d.trigger().equals("CODE")) throw fail(409, "只有優惠碼活動可以新增優惠碼");
        if (d.status().equals("ENDED")) throw fail(409, "活動已結束");
        insertCodes(id, codes);
        db.update("UPDATE promotion SET version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE id=?", id);
        var after = load(id, false);
        audit(in.requestId(), after, actor, username, "CODES", fingerprint, d.version(), importNote==null?"新增 " + codes.size() + " 個優惠碼":importNote);
        return new Applied(detail(after), false);
    }

    /** 發放 CLAIM 類活動的優惠券給指定會員（已持有同一次發放者略過）。受發放上限限制。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Granted grant(String id, Grant in, CustomUserDetails actor) {
        String username = authorize(actor, "promotions.grant");
        var ids = new TreeSet<>(in.customerIds());
        String fingerprint = sha256("GRANT|" + id + "|" + in.expectedVersion() + "|" + String.join(",", ids) + "|" + Objects.toString(blank(in.note()), ""));
        var prior = db.queryForList("SELECT promotion_id,fingerprint,actor_id,snapshot FROM promotion_audit WHERE request_id=?", in.requestId());
        if (!prior.isEmpty()) {
            if (!fingerprint.equals(prior.get(0).get("fingerprint")) || !Objects.equals(num(prior.get(0).get("actor_id")), (long) actor.getId()))
                throw fail(409, "操作編號已用於不同內容");
            var snap = read(prior.get(0).get("snapshot"), new TypeReference<Map<String, Object>>() {});
            return new Granted((int) num(snap.get("granted")), (int) num(snap.get("skipped")), true);
        }
        // 上鎖順序與領券、結帳一致：顧客（排序）→ 促銷
        for (String c : ids) if (db.queryForList("SELECT id FROM customer WHERE id=? FOR UPDATE", c).isEmpty()) throw fail(404, "找不到會員 " + c);
        var d = load(id, true);
        if (d.version() != in.expectedVersion()) throw fail(409, "活動已被修改，請重新讀取");
        if (!d.trigger().equals("CLAIM")) throw fail(409, "只有會員領券活動可以發放優惠券");
        var now = now();
        if (d.status().equals("ENDED") || d.status().equals("DRAFT") || !now.isBefore(d.endsAt())) throw fail(409, "活動未啟用或已結束");
        int granted = 0, skipped = 0;
        var expiry = couponExpiry(d, now);
        for (String c : ids) {
            if (db.queryForObject("SELECT COUNT(*) FROM customer_coupon WHERE promotion_id=? AND customer_id=? AND source='GRANT' AND source_ref=?", Integer.class, id, c, in.requestId()) > 0) { skipped++; continue; }
            if (d.issueLimit() != null && d.issuedCount() + granted >= d.issueLimit()) throw fail(409, "超過發放上限");
            db.update("INSERT INTO customer_coupon(id,promotion_id,customer_id,source,source_ref,expires_at) VALUES(?,?,?,'GRANT',?,?)", UUID.randomUUID().toString(), id, c, in.requestId(), expiry);
            granted++;
        }
        db.update("UPDATE promotion SET issued_count=issued_count+?,version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE id=?", granted, id);
        var after = load(id, false);
        var snap = new LinkedHashMap<String, Object>();
        snap.put("granted", granted); snap.put("skipped", skipped); snap.put("customers", ids.size());
        db.update("INSERT INTO promotion_audit(request_id,promotion_id,actor_id,actor_username,action,fingerprint,before_version,after_version,note,snapshot) VALUES(?,?,?,?,?,?,?,?,?,?)",
                in.requestId(), id, actor.getId(), username, "GRANT", fingerprint, d.version(), after.version(), blank(in.note()), write(snap));
        return new Granted(granted, skipped, false);
    }

    /** 試算：以指定 SKU 與運費，對指定活動（不論狀態與期間）或目前所有自動活動計算折扣。不寫入。 */
    @Transactional(readOnly = true)
    public PreviewResult preview(Preview in, CustomUserDetails actor) {
        var lines = new ArrayList<PromotionEngine.Line>();
        long subtotal = 0;
        for (var item : in.items()) {
            var row = db.queryForList("SELECT s.id,s.product_id,s.price_twd,p.brand_id,p.work_id,p.category_id FROM catalog_sku s JOIN catalog_product p ON p.id=s.product_id WHERE s.id=?", item.skuId());
            if (row.isEmpty()) throw fail(404, "找不到款式 " + item.skuId());
            var r = row.get(0);
            boolean pre = Boolean.TRUE.equals(item.preorder());
            String group = pre ? "PREORDER:" + item.skuId() : "STOCK";
            lines.add(new PromotionEngine.Line(group, pre ? "PREORDER" : "STOCK", (String) r.get("product_id"), item.skuId(), (String) r.get("brand_id"),
                    (String) r.get("work_id"), (String) r.get("category_id"), num(r.get("price_twd")), item.quantity()));
            subtotal += num(r.get("price_twd")) * item.quantity();
        }
        int shipping = in.shippingTwd() == null ? 0 : in.shippingTwd();
        var groups = new ArrayList<PromotionEngine.Group>();
        var keys = lines.stream().map(PromotionEngine.Line::group).distinct().toList();
        for (int i = 0; i < keys.size(); i++) {
            String k = keys.get(i);
            long goods = lines.stream().filter(l -> l.group().equals(k)).mapToLong(l -> l.unitPriceTwd() * l.quantity()).sum();
            long fee = i == 0 ? shipping : 0;
            groups.add(new PromotionEngine.Group(k, k.equals("STOCK") ? "STOCK" : "PREORDER", fee, goods + fee - 1, i == 0 ? new HashSet<>(keys) : Set.of(k)));
        }
        var now = now();
        List<Def> defs = in.promotionIds() == null || in.promotionIds().isEmpty()
                ? db.queryForList("SELECT * FROM promotion WHERE status='ACTIVE' AND trigger_mode='AUTO' AND starts_at<=? AND ends_at>?", now, now).stream().map(this::def).toList()
                : in.promotionIds().stream().map(id -> load(id, false)).toList();
        var byId = defs.stream().collect(Collectors.toMap(Def::id, d -> d));
        var result = PromotionEngine.evaluate(lines, groups, defs.stream().map(this::promo).toList());
        var applied = result.applied().stream().map(a -> new AppliedPromotion(a.promotionId(), byId.get(a.promotionId()).name(), byId.get(a.promotionId()).kind(), null, null,
                a.goodsTwd(), a.shippingTwd())).toList();
        var rejected = result.rejected().stream().map(r -> new RejectedPromotion(r.promotionId(), byId.get(r.promotionId()).name(), null, null, r.reason())).toList();
        return new PreviewResult(new Pricing(applied, rejected, result.discountTwd()), subtotal, shipping, subtotal + shipping - result.discountTwd());
    }

    // ---- 驗證 ----
    private Map<String, Object> validate(Write in) {
        if (!in.endsAt().isAfter(in.startsAt())) throw fail(400, "結束時間必須晚於開始時間");
        if (in.endsAt().isAfter(in.startsAt().plusYears(2))) throw fail(400, "活動期間最長兩年");
        String audience = or(in.audience(), "ALL");
        if (audience.equals("TIER")) {
            if (in.tierIds() == null || in.tierIds().isEmpty()) throw fail(400, "會員等級優惠需指定等級");
            for (String t : in.tierIds()) if (db.queryForObject("SELECT COUNT(*) FROM member_tier WHERE id=?", Integer.class, t) == 0) throw fail(400, "會員等級不存在");
        } else if (in.tierIds() != null && !in.tierIds().isEmpty()) throw fail(400, "只有會員等級對象可以指定等級");
        var rules = new LinkedHashMap<String, Object>();
        if (audience.equals("TIER")) rules.put("tierIds", new ArrayList<>(new LinkedHashSet<>(in.tierIds())));
        switch (in.kind()) {
            case "AMOUNT_OFF" -> rules.put("amountTwd", require(in.amountTwd(), "請輸入折抵金額"));
            case "PERCENT_OFF" -> rules.put("percent", require(in.percent(), "請輸入折扣百分比"));
            case "TIERED" -> rules.put("tiers", tiersOf(in.tiers(), false));
            case "FREE_SHIPPING" -> {}
            case "MULTI_BUY" -> rules.put("tiers", tiersOf(in.tiers(), true));
            case "BUY_X_GET_Y" -> { rules.put("buy", require(in.buy(), "請輸入購買件數")); rules.put("get", require(in.get(), "請輸入贈送件數")); }
            case "BUNDLE" -> {
                var ids = new LinkedHashSet<>(require(in.bundleProductIds(), "請選擇組合商品"));
                if (ids.size() < 2) throw fail(400, "組合優惠至少需要兩件不同商品");
                rules.put("bundleProductIds", new ArrayList<>(ids));
                rules.put("amountTwd", require(in.amountTwd(), "請輸入組合折抵金額"));
                for (String p : ids) if (db.queryForObject("SELECT COUNT(*) FROM catalog_product WHERE id=?", Integer.class, p) == 0) throw fail(400, "組合商品不存在");
            }
            case "SALE_PRICE" -> {
                if (!in.triggerMode().equals("AUTO")) throw fail(400, "限時特價必須是自動套用");
                var list = require(in.salePrices(), "請設定特價款式");
                var seen = new HashSet<String>();
                var out = new ArrayList<Map<String, Object>>();
                for (var s : list) {
                    if (!seen.add(s.skuId())) throw fail(400, "特價款式重複");
                    var price = db.queryForList("SELECT price_twd FROM catalog_sku WHERE id=?", Long.class, s.skuId());
                    if (price.isEmpty()) throw fail(400, "特價款式不存在");
                    if (s.priceTwd() >= price.get(0)) throw fail(400, "特價必須低於原價");
                    out.add(Map.of("skuId", s.skuId(), "priceTwd", s.priceTwd()));
                }
                rules.put("salePrices", out);
            }
            default -> throw fail(400, "不支援的優惠類型");
        }
        if (in.triggerMode().equals("CODE") && (in.codes() == null || in.codes().isEmpty()) && in.expectedVersion() == null)
            throw fail(400, "優惠碼活動需要至少一個優惠碼");
        if (!in.triggerMode().equals("CODE") && in.codes() != null && !in.codes().isEmpty()) throw fail(400, "只有優惠碼活動可以設定優惠碼");
        if (!in.triggerMode().equals("CLAIM") && (in.issueLimit() != null || in.couponValidDays() != null)) throw fail(400, "發放上限與領券有效天數只適用於會員領券活動");
        return rules;
    }
    private static <T> T require(T v, String message) { if (v == null) throw fail(400, message); return v; }
    private static List<Map<String, Object>> tiersOf(List<Tier> tiers, boolean quantity) {
        if (tiers == null || tiers.isEmpty()) throw fail(400, "請設定至少一個級距");
        var sorted = new ArrayList<>(tiers);
        sorted.sort(Comparator.comparingLong(Tier::threshold));
        var out = new ArrayList<Map<String, Object>>();
        long lastT = 0, lastV = 0;
        for (var t : sorted) {
            if (t.threshold() == lastT) throw fail(400, "級距門檻重複");
            if (t.value() <= lastV) throw fail(400, "級距越高，折扣必須越大");
            if (quantity && (t.threshold() < 2 || t.threshold() > 100 || t.value() > 99)) throw fail(400, "多件折扣：件數 2–100、折扣 1–99%");
            if (!quantity && t.value() >= t.threshold()) throw fail(400, "折抵金額必須低於門檻");
            out.add(Map.of("threshold", t.threshold(), "value", t.value()));
            lastT = t.threshold(); lastV = t.value();
        }
        return out;
    }
    private static Targets targets(Targets t) {
        return t == null ? new Targets(List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of())
                : new Targets(dedupe(t.productIds()), dedupe(t.skuIds()), dedupe(t.brandIds()), dedupe(t.workIds()), dedupe(t.categoryIds()),
                dedupe(t.excludeProductIds()), dedupe(t.excludeSkuIds()));
    }
    private static List<String> dedupe(List<String> l) { return l == null ? List.of() : new ArrayList<>(new LinkedHashSet<>(l)); }
    private static List<String> normalizeCodes(List<String> codes) {
        if (codes == null) return List.of();
        var out = new LinkedHashSet<String>();
        for (String c : codes) if (!out.add(normalize(c))) throw fail(400, "優惠碼重複");
        return new ArrayList<>(out);
    }
    static String normalize(String code) { return code == null ? "" : code.trim().toUpperCase(Locale.ROOT); }
    private void insertCodes(String id, List<String> codes) {
        for (String c : codes) {
            if (!c.matches("[A-Z0-9][A-Z0-9_-]{2,31}")) throw fail(400, "優惠碼格式不正確");
            if (db.queryForObject("SELECT COUNT(*) FROM promotion_code WHERE code=?", Integer.class, c) > 0) throw fail(409, "優惠碼 " + c + " 已被使用");
            db.update("INSERT INTO promotion_code(code,promotion_id) VALUES(?,?)", c, id);
        }
    }

    // ---- 稽核與冪等 ----
    private Applied replay(String requestId, String action, String fingerprint, CustomUserDetails actor) {
        var prior = db.queryForList("SELECT promotion_id,action,fingerprint,actor_id FROM promotion_audit WHERE request_id=?", requestId);
        if (prior.isEmpty()) return null;
        var p = prior.get(0);
        if (!action.equals(p.get("action")) || !fingerprint.equals(p.get("fingerprint")) || num(p.get("actor_id")) != actor.getId())
            throw fail(409, "操作編號已用於不同內容");
        return new Applied(detail((String) p.get("promotion_id")), true);
    }
    private void audit(String requestId, Def after, CustomUserDetails actor, String username, String action, String fingerprint, Integer before, String note) {
        var snap = new LinkedHashMap<String, Object>();
        snap.put("name", after.name()); snap.put("kind", after.kind()); snap.put("trigger", after.trigger()); snap.put("status", after.status());
        snap.put("rules", after.rules()); snap.put("targets", after.targets()); snap.put("startsAt", after.startsAt().toString()); snap.put("endsAt", after.endsAt().toString());
        snap.put("codes", db.queryForList("SELECT code FROM promotion_code WHERE promotion_id=? ORDER BY code", String.class, after.id()));
        db.update("INSERT INTO promotion_audit(request_id,promotion_id,actor_id,actor_username,action,fingerprint,before_version,after_version,note,snapshot) VALUES(?,?,?,?,?,?,?,?,?,?)",
                requestId, after.id(), actor.getId(), username, action, fingerprint, before, after.version(), note, write(snap));
    }

    // ---- 小工具 ----
    @SuppressWarnings("unchecked")
    private static List<Tier> tiers(Map<String, Object> r) {
        var out = new ArrayList<Tier>();
        for (var t : (List<Map<String, Object>>) r.getOrDefault("tiers", List.of())) out.add(new Tier(num(t.get("threshold")), num(t.get("value"))));
        return out;
    }
    private static long num(Object o) { return o == null ? 0 : o instanceof Boolean b ? (b ? 1 : 0) : ((Number) o).longValue(); }
    private static Long nullableLong(Object o) { return o == null ? null : ((Number) o).longValue(); }
    private static Integer nullableInt(Object o) { return o == null ? null : ((Number) o).intValue(); }
    private static LocalDateTime time(Object o) { return o instanceof Timestamp t ? t.toLocalDateTime() : (LocalDateTime) o; }
    private static LocalDateTime local(OffsetDateTime t) { return t.atZoneSameInstant(TAIPEI).toLocalDateTime(); }
    private static String or(String v, String d) { return v == null ? d : v; }
    private static String blank(String v) { return v == null || v.isBlank() ? null : v.trim(); }
    private static void uuid(String id) { if (id == null || !id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) throw fail(404, "找不到資料"); }
    private String write(Object o) { try { return json.writeValueAsString(o); } catch (Exception e) { throw new IllegalStateException(e); } }
    private <T> T read(Object raw, TypeReference<T> type) {
        try { return json.readValue(raw instanceof byte[] b ? new String(b, StandardCharsets.UTF_8) : raw.toString(), type); } catch (Exception e) { throw new IllegalStateException(e); }
    }
    private static String sha256(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
}
