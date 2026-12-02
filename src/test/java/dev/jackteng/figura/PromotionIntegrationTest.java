package dev.jackteng.figura;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/** Commerce V3 Phase 1：促銷活動管理、結帳折扣、分攤、付款、取消釋放、退款回沖、併發名額。 */
@SpringBootTest(properties = {"shop.orders.expiry-delay-ms=600000", "shop.promotions.enabled=true"}) @AutoConfigureMockMvc(print = MockMvcPrint.NONE) @ActiveProfiles("demo")
@EnabledIfEnvironmentVariable(named = "SHOP_MYSQL_INTEGRATION", matches = "true")
class PromotionIntegrationTest extends ShopIntegrationSupport {
    private final List<String> promotions = new ArrayList<>();

    private Map<String, Object> promo(String kind, String trigger) {
        var now = OffsetDateTime.now(ZoneOffset.ofHours(8)).withNano(0);
        var m = new HashMap<String, Object>();
        m.put("requestId", uuid()); m.put("name", "測試活動 " + kind); m.put("kind", kind); m.put("triggerMode", trigger);
        m.put("startsAt", now.minusHours(1).toString()); m.put("endsAt", now.plusDays(7).toString());
        return m;
    }
    private String code() { return "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT); }
    /** 建立並啟用。限定 targets 為本測試商品，避免影響其他測試或被其他自動活動干擾。 */
    private JsonNode active(Client a, Map<String, Object> body) throws Exception {
        var created = data(ok(a, "POST", "/admin/promotions", body, 200)).path("promotion").path("summary");
        promotions.add(created.path("id").asText());
        return data(ok(a, "POST", "/admin/promotions/" + created.path("id").asText() + "/status",
                Map.of("requestId", uuid(), "expectedVersion", created.path("version").asInt(), "status", "ACTIVE"), 200)).path("promotion").path("summary");
    }
    private Map<String, Object> only(String... products) { return Map.of("productIds", List.of(products)); }
    private void addStock(Client c, Fixture f, int qty) throws Exception { ok(c, "PUT", f.cart(), Map.of("expectedVersion", cart(c).path("version").asInt(), "quantity", qty), 200); }
    private void addPreorder(Client c, JsonNode b, int qty) throws Exception {
        ok(c, "PUT", "/customer/cart/preorders/" + b.path("id").asText(), Map.of("expectedVersion", cart(c).path("version").asInt(), "quantity", qty), 200);
    }
    private JsonNode quote(Client c, String query) throws Exception { return data(ok(c, "GET", "/customer/checkout/quote" + query, null, 200)); }
    private Map<String, Object> placeBody(Client c, JsonNode q, String address) {
        return new HashMap<>(Map.of("requestId", uuid(), "cartVersion", q.path("cartVersion").asInt(), "addressId", address, "addressVersion", 1, "expectedTotalTwd", q.path("totalTwd").asLong()));
    }
    private long count(String sql, Object... args) { return jdbc.queryForObject(sql, Long.class, args); }
    private JsonNode stockOrderOf(Client c, JsonNode placed) throws Exception {
        for (var o : placed.path("orders")) if (o.path("kind").asText().equals("STOCK")) return data(ok(c, "GET", "/customer/orders/" + o.path("id").asText(), null, 200));
        throw new AssertionError("沒有現貨子單");
    }
    private JsonNode pay(Client c, JsonNode order) throws Exception {
        var p = data(ok(c, "POST", "/customer/orders/" + order.path("id").asText() + "/mock-payments", Map.of("requestId", uuid(), "expectedOrderVersion", order.path("version").asInt()), 200)).path("payment");
        ok(c, "POST", "/customer/mock-payments/" + p.path("id").asText() + "/simulate", Map.of("eventId", uuid(), "outcome", "SUCCESS"), 200);
        return p;
    }

    @Test void codePercentDiscountIsQuotedAllocatedPaidAndRefundReversesBudget() throws Exception {
        var a = admin(); var f = fixture(a, 10, 1000); var g = fixture(a, 10, 333);
        String code = code();
        var body = promo("PERCENT_OFF", "CODE"); body.put("percent", 10); body.put("codes", List.of(code.toLowerCase(Locale.ROOT)));
        body.put("targets", only(f.product(), g.product())); body.put("budgetTwd", 100000);
        var p = active(a, body);
        assertEquals("ACTIVE", p.path("effectiveStatus").asText());
        assertEquals(List.of(code), json.convertValue(p.path("codes"), List.class), "優惠碼統一大寫");

        var c = customer(); String address = newAddress(c);
        addStock(c, f, 2); addStock(c, g, 1);
        var plain = quote(c, "");
        assertEquals(0, plain.path("discountTwd").asLong());
        var q = quote(c, "?couponCodes=" + code.toLowerCase(Locale.ROOT));
        long subtotal = 2333, shipping = q.path("shippingTwd").asLong();
        assertEquals(233, q.path("discountTwd").asLong(), "10% of 2333 = 233");
        assertEquals(subtotal + shipping - 233, q.path("totalTwd").asLong());
        assertEquals(code, q.path("promotions").path("applied").get(0).path("code").asText());

        var bad = quote(c, "?couponCodes=NOPE" + code);
        assertEquals("優惠碼不存在", bad.path("promotions").path("rejected").get(0).path("reason").asText());
        var badBody = placeBody(c, bad, address); badBody.put("couponCodes", List.of("NOPE" + code));
        assertEquals(409, call(c, "POST", "/customer/checkout", badBody).getResponse().getStatus(), "無效優惠碼不可下單");

        var input = placeBody(c, q, address); input.put("couponCodes", List.of(code));
        var placed = data(ok(c, "POST", "/customer/checkout", input, 200));
        var replay = data(ok(c, "POST", "/customer/checkout", input, 200));
        assertTrue(replay.path("replayed").asBoolean());
        var order = stockOrderOf(c, placed);
        assertEquals(233, order.path("discountTwd").asLong());
        assertEquals(subtotal + shipping - 233, order.path("totalTwd").asLong());
        String oid = order.path("id").asText();
        assertEquals(233, count("SELECT SUM(amount_twd) FROM order_discount_line WHERE order_id=?", oid), "分攤總和＝訂單折扣");
        assertEquals(2, count("SELECT COUNT(*) FROM order_discount_line WHERE order_id=? AND line_type='GOODS'", oid));
        var redemption = jdbc.queryForMap("SELECT * FROM promotion_redemption WHERE checkout_group_id=?", placed.path("groupId").asText());
        assertEquals("RESERVED", redemption.get("status"));
        assertEquals(1L, count("SELECT used_count FROM promotion WHERE id=?", p.path("id").asText()));
        var discounts = data(ok(c, "GET", "/customer/order-discounts/STOCK/" + oid, null, 200));
        assertEquals(2, discounts.size());
        var other = customer();
        assertEquals(404, call(other, "GET", "/customer/order-discounts/STOCK/" + oid, null).getResponse().getStatus(), "不能看他人訂單折扣");

        var payment = pay(c, order);
        assertEquals(subtotal + shipping - 233, payment.path("amountTwd").asLong(), "付款金額＝折後金額");
        assertEquals("CONSUMED", jdbc.queryForObject("SELECT status FROM promotion_redemption WHERE checkout_group_id=?", String.class, placed.path("groupId").asText()));

        // 退款：回沖這張子單的折扣，預算歸還（名額不歸還）
        order = data(ok(c, "GET", "/customer/orders/" + oid, null, 200));
        ok(a, "POST", "/admin/orders/" + oid + "/mock-refund", Map.of("requestId", uuid(), "expectedOrderVersion", order.path("version").asInt(), "note", "合成退款"), 200);
        assertEquals(233L, count("SELECT reversed_twd FROM promotion_redemption WHERE checkout_group_id=?", placed.path("groupId").asText()));
        assertEquals(0L, count("SELECT used_twd FROM promotion WHERE id=?", p.path("id").asText()));
        assertEquals(1L, count("SELECT used_count FROM promotion WHERE id=?", p.path("id").asText()));
        assertEquals(0L, count("SELECT COUNT(*) FROM order_discount_line WHERE order_id=? AND reversed_at IS NULL", oid));
    }

    @Test void claimedCouponIsReservedAndReleasedWhenOrderCancelled() throws Exception {
        var a = admin(); var f = fixture(a, 10, 800);
        var body = promo("AMOUNT_OFF", "CLAIM"); body.put("amountTwd", 150); body.put("minSubtotalTwd", 500); body.put("targets", only(f.product()));
        body.put("issueLimit", 5); body.put("couponValidDays", 3);
        var p = active(a, body);
        var c = customer();
        var list = data(ok(c, "GET", "/customer/promotions", null, 200));
        assertTrue(json.convertValue(list, List.class).stream().anyMatch(x -> ((Map<?, ?>) x).get("id").equals(p.path("id").asText())));
        String claimReq = uuid();
        var coupon = data(ok(c, "POST", "/customer/promotions/" + p.path("id").asText() + "/claim", Map.of("requestId", claimReq), 200));
        var again = data(ok(c, "POST", "/customer/promotions/" + p.path("id").asText() + "/claim", Map.of("requestId", uuid()), 200));
        assertEquals(coupon.path("id").asText(), again.path("id").asText(), "每人只能領一張");
        assertEquals("AVAILABLE", coupon.path("status").asText());
        assertEquals(1L, count("SELECT issued_count FROM promotion WHERE id=?", p.path("id").asText()));
        String couponId = coupon.path("id").asText();
        var stranger = customer(); addStock(stranger, f, 1);
        assertEquals("找不到本人優惠券", quote(stranger, "?couponIds=" + couponId).path("promotions").path("rejected").get(0).path("reason").asText());

        String address = newAddress(c);
        addStock(c, f, 1);
        var q = quote(c, "?couponIds=" + couponId);
        assertEquals(150, q.path("discountTwd").asLong());
        var input = placeBody(c, q, address); input.put("couponIds", List.of(couponId));
        var placed = data(ok(c, "POST", "/customer/checkout", input, 200));
        assertEquals("RESERVED", jdbc.queryForObject("SELECT status FROM customer_coupon WHERE id=?", String.class, couponId));
        // 同一張券不能再用
        addStock(c, f, 1);
        assertEquals("優惠券已使用或保留中", quote(c, "?couponIds=" + couponId).path("promotions").path("rejected").get(0).path("reason").asText());

        var order = stockOrderOf(c, placed);
        ok(c, "POST", "/customer/orders/" + order.path("id").asText() + "/cancel", Map.of("expectedVersion", order.path("version").asInt()), 200);
        assertEquals("AVAILABLE", jdbc.queryForObject("SELECT status FROM customer_coupon WHERE id=?", String.class, couponId), "取消後優惠券歸還");
        assertEquals("RELEASED", jdbc.queryForObject("SELECT status FROM promotion_redemption WHERE checkout_group_id=?", String.class, placed.path("groupId").asText()));
        assertEquals(0L, count("SELECT used_count FROM promotion WHERE id=?", p.path("id").asText()));
        assertEquals(0L, count("SELECT used_twd FROM promotion WHERE id=?", p.path("id").asText()));
        var wallet = data(ok(c, "GET", "/customer/coupons", null, 200));
        assertTrue(wallet.get(0).path("usable").asBoolean());
    }

    @Test void stockOnlyCouponIsReleasedWhenZeroDiscountSiblingClosesLast() throws Exception {
        var a = admin(); var f = fixture(a, 10, 800); var g = fixture(a, 0, 900);
        var b = batch(a, g, 10, 900, true);
        var body = promo("AMOUNT_OFF", "CLAIM"); body.put("amountTwd", 100); body.put("scope", "STOCK"); body.put("targets", only(f.product()));
        var p = active(a, body);
        var c = customer(); String address = newAddress(c);
        String couponId = data(ok(c, "POST", "/customer/promotions/" + p.path("id").asText() + "/claim", Map.of("requestId", uuid()), 200)).path("id").asText();
        addStock(c, f, 1); addPreorder(c, b, 1);
        var q = quote(c, "?couponIds=" + couponId);
        assertEquals(100, q.path("discountTwd").asLong());
        var input = placeBody(c, q, address); input.put("couponIds", List.of(couponId));
        var placed = data(ok(c, "POST", "/customer/checkout", input, 200));
        String group = placed.path("groupId").asText();
        var order = stockOrderOf(c, placed);
        ok(c, "POST", "/customer/orders/" + order.path("id").asText() + "/cancel", Map.of("expectedVersion", order.path("version").asInt()), 200);
        assertEquals("RESERVED", jdbc.queryForObject("SELECT status FROM promotion_redemption WHERE checkout_group_id=?", String.class, group), "預購子單仍開著");
        assertEquals(100L, count("SELECT reversed_twd FROM promotion_redemption WHERE checkout_group_id=?", group));
        for (var o : placed.path("orders")) if (o.path("kind").asText().equals("PREORDER")) {
            var pre = data(ok(c, "GET", "/customer/preorders/" + o.path("id").asText(), null, 200));
            ok(c, "POST", "/customer/preorders/" + o.path("id").asText() + "/cancel", Map.of("requestId", uuid(), "expectedVersion", pre.path("version").asInt()), 200);
        }
        assertEquals("RELEASED", jdbc.queryForObject("SELECT status FROM promotion_redemption WHERE checkout_group_id=?", String.class, group), "沒有折扣的子單最後關閉也要釋放");
        assertEquals("AVAILABLE", jdbc.queryForObject("SELECT status FROM customer_coupon WHERE id=?", String.class, couponId));
        assertEquals(0L, count("SELECT used_count FROM promotion WHERE id=?", p.path("id").asText()));
        assertEquals(0L, count("SELECT used_twd FROM promotion WHERE id=?", p.path("id").asText()));
    }

    @Test void depositPreorderDiscountComesOffBalanceAndSpillsWithOneDollarFloor() throws Exception {
        var a = admin(); var f = fixture(a, 10, 100); var g = fixture(a, 0, 3000);
        var now = OffsetDateTime.now(ZoneOffset.ofHours(8)).withNano(0);
        var batchBody = new HashMap<String, Object>(Map.ofEntries(Map.entry("productId", g.product()), Map.entry("skuId", g.sku()), Map.entry("name", "Deposit " + uuid()),
                Map.entry("description", "合成訂金預購"), Map.entry("priceTwd", 3000), Map.entry("capacity", 10), Map.entry("deadlineAt", now.plusDays(1).toString()),
                Map.entry("arrivalFrom", now.plusDays(30).toLocalDate().toString()), Map.entry("arrivalTo", now.plusDays(40).toLocalDate().toString()),
                Map.entry("expectedVersion", 0), Map.entry("requestId", uuid()), Map.entry("note", "合成批次"), Map.entry("paymentMode", "DEPOSIT"),
                Map.entry("depositTwd", 500), Map.entry("balanceDays", 7)));
        var b = data(ok(a, "POST", "/admin/preorders", batchBody, 201)).path("current");
        b = data(ok(a, "POST", "/admin/preorders/" + b.path("id").asText() + "/open", Map.of("expectedVersion", b.path("version").asInt(), "requestId", uuid(), "note", "開放"), 201)).path("current");
        var body = promo("AMOUNT_OFF", "AUTO"); body.put("amountTwd", 5000); body.put("targets", only(f.product(), g.product()));
        active(a, body);

        var c = customer(); String address = newAddress(c);
        addStock(c, f, 1); addPreorder(c, b, 1);
        var q = quote(c, "");
        var byKey = new HashMap<String, JsonNode>();
        q.path("groups").forEach(x -> byKey.put(x.path("kind").asText(), x));
        var stock = byKey.get("STOCK"); var pre = byKey.get("PREORDER");
        long stockShip = stock.path("shippingTwd").asLong(), preShip = pre.path("shippingTwd").asLong();
        assertEquals(Math.min(100, 100 + stockShip - 1), stock.path("discountTwd").asLong(), "商品折扣不折運費，且至少留 1 元");
        assertEquals(Math.max(1, stockShip), stock.path("totalTwd").asLong());
        assertEquals(500, pre.path("payNowTwd").asLong(), "訂金不變");
        assertEquals(1, pre.path("payLaterTwd").asLong(), "尾款至少 1 元");
        assertEquals(3000 + preShip - 500 - 1, pre.path("discountTwd").asLong());

        var placed = data(ok(c, "POST", "/customer/checkout", placeBody(c, q, address), 200));
        for (var o : placed.path("orders")) {
            if (!o.path("kind").asText().equals("PREORDER")) continue;
            var detail = data(ok(c, "GET", "/customer/preorders/" + o.path("id").asText(), null, 200));
            assertEquals(500, detail.path("depositTwd").asLong());
            assertEquals(1, detail.path("balanceTwd").asLong());
            assertEquals(501, detail.path("totalTwd").asLong());
            assertEquals(500, detail.path("payNowTwd").asLong());
        }
    }

    @Test void lastRedemptionIsGrantedToExactlyOneConcurrentCheckout() throws Exception {
        var a = admin(); var f = fixture(a, 20, 1000);
        String code = code();
        var body = promo("AMOUNT_OFF", "CODE"); body.put("amountTwd", 100); body.put("codes", List.of(code)); body.put("totalLimit", 1); body.put("targets", only(f.product()));
        var p = active(a, body);
        int n = 4;
        var clients = new ArrayList<Client>(); var bodies = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < n; i++) {
            var c = customer(); String address = newAddress(c); addStock(c, f, 1);
            var q = quote(c, "?couponCodes=" + code);
            assertEquals(100, q.path("discountTwd").asLong());
            var in = placeBody(c, q, address); in.put("couponCodes", List.of(code));
            clients.add(c); bodies.add(in);
        }
        var pool = Executors.newFixedThreadPool(n); var start = new CountDownLatch(1);
        var futures = new ArrayList<Future<Integer>>();
        for (int i = 0; i < n; i++) { int k = i; futures.add(pool.submit(() -> { start.await(); return call(clients.get(k), "POST", "/customer/checkout", bodies.get(k)).getResponse().getStatus(); })); }
        start.countDown();
        var statuses = new ArrayList<Integer>();
        for (var fu : futures) statuses.add(fu.get(60, TimeUnit.SECONDS));
        pool.shutdown();
        assertEquals(1, statuses.stream().filter(s -> s == 200).count(), statuses.toString());
        assertTrue(statuses.stream().allMatch(s -> s == 200 || s == 409), statuses.toString());
        assertEquals(1L, count("SELECT used_count FROM promotion WHERE id=?", p.path("id").asText()));
        assertEquals(1L, count("SELECT COUNT(*) FROM promotion_redemption WHERE promotion_id=? AND status='RESERVED'", p.path("id").asText()));
    }

    @Test void staffLifecycleValidationIdempotencyAndPreview() throws Exception {
        var a = admin(); var f = fixture(a, 5, 1200);
        var draft = promo("TIERED", "AUTO"); draft.put("tiers", List.of(Map.of("threshold", 1000, "value", 100), Map.of("threshold", 2000, "value", 300)));
        draft.put("targets", only(f.product()));
        var created = data(ok(a, "POST", "/admin/promotions", draft, 200)).path("promotion").path("summary");
        promotions.add(created.path("id").asText());
        var replay = data(ok(a, "POST", "/admin/promotions", draft, 200));
        assertTrue(replay.path("replayed").asBoolean());
        assertEquals(created.path("id").asText(), replay.path("promotion").path("summary").path("id").asText());
        var changed = new HashMap<>(draft); changed.put("name", "不同內容");
        assertEquals(409, call(a, "POST", "/admin/promotions", changed).getResponse().getStatus(), "同操作編號不同內容");
        assertEquals("DRAFT", created.path("effectiveStatus").asText());

        var invalid = promo("TIERED", "AUTO"); invalid.put("tiers", List.of(Map.of("threshold", 1000, "value", 1000)));
        assertEquals(400, call(a, "POST", "/admin/promotions", invalid).getResponse().getStatus(), "折抵不能大於等於門檻");
        var noCode = promo("AMOUNT_OFF", "CODE"); noCode.put("amountTwd", 10);
        assertEquals(400, call(a, "POST", "/admin/promotions", noCode).getResponse().getStatus());
        var birthday = promo("AMOUNT_OFF", "AUTO"); birthday.put("amountTwd", 10); birthday.put("audience", "TIER");
        assertEquals(400, call(a, "POST", "/admin/promotions", birthday).getResponse().getStatus(), "會員等級對象需指定等級");
        var unknown = promo("AMOUNT_OFF", "AUTO"); unknown.put("amountTwd", 10); unknown.put("evil", true);
        assertEquals(400, call(a, "POST", "/admin/promotions", unknown).getResponse().getStatus());

        String id = created.path("id").asText();
        var update = new HashMap<>(draft); update.put("requestId", uuid()); update.put("expectedVersion", 1); update.put("name", "滿額折 v2");
        var updated = data(ok(a, "PUT", "/admin/promotions/" + id, update, 200)).path("promotion");
        assertEquals(2, updated.path("summary").path("version").asInt());
        update.put("requestId", uuid());
        assertEquals(409, call(a, "PUT", "/admin/promotions/" + id, update).getResponse().getStatus(), "舊版本");

        var preview = data(ok(a, "POST", "/admin/promotions/preview", Map.of("items", List.of(Map.of("skuId", f.sku(), "quantity", 2)), "promotionIds", List.of(id)), 200));
        assertEquals(300, preview.path("pricing").path("discountTwd").asLong(), "2400 達 2000 級距");

        var on = data(ok(a, "POST", "/admin/promotions/" + id + "/status", Map.of("requestId", uuid(), "expectedVersion", 2, "status", "ACTIVE"), 200)).path("promotion");
        assertEquals("ACTIVE", on.path("summary").path("status").asText());
        update.put("requestId", uuid()); update.put("expectedVersion", 3);
        assertEquals(409, call(a, "PUT", "/admin/promotions/" + id, update).getResponse().getStatus(), "啟用中不能直接修改");
        var paused = data(ok(a, "POST", "/admin/promotions/" + id + "/status", Map.of("requestId", uuid(), "expectedVersion", 3, "status", "PAUSED"), 200)).path("promotion");
        assertEquals("PAUSED", paused.path("summary").path("status").asText());
        var c = customer(); addStock(c, f, 2);
        assertEquals(0, quote(c, "").path("discountTwd").asLong(), "暫停中不套用");
        ok(a, "POST", "/admin/promotions/" + id + "/status", Map.of("requestId", uuid(), "expectedVersion", 4, "status", "ACTIVE"), 200);
        assertEquals(300, quote(c, "").path("discountTwd").asLong());
        ok(a, "POST", "/admin/promotions/" + id + "/status", Map.of("requestId", uuid(), "expectedVersion", 5, "status", "ENDED"), 200);
        assertEquals(409, call(a, "POST", "/admin/promotions/" + id + "/status", Map.of("requestId", uuid(), "expectedVersion", 6, "status", "ACTIVE")).getResponse().getStatus());
        var detail = data(ok(a, "GET", "/admin/promotions/" + id, null, 200));
        assertEquals(6, detail.path("audits").size());
        assertEquals(401, call(guest(), "GET", "/admin/promotions", null).getResponse().getStatus());
        assertEquals(200, call(guest(), "GET", "/catalog/promotions", null).getResponse().getStatus());
    }

    /** 直接購買（不經購物車）與購物車結帳同一套運費／優惠計價，且不讀取、不清除購物車。 */
    @Test void directBuyUsesTheSameShippingAndPromotionPricingWithoutTouchingTheCart() throws Exception {
        var a = admin(); var f = fixture(a, 10, 1000); var other = fixture(a, 10, 200);
        String code = code();
        var body = promo("PERCENT_OFF", "CODE"); body.put("percent", 10); body.put("codes", List.of(code)); body.put("targets", only(f.product())); body.put("budgetTwd", 100000);
        active(a, body);
        var c = customer(); String address = newAddress(c);
        addStock(c, other, 1); int cartVersion = cart(c).path("version").asInt();
        String direct = "productId=" + f.product() + "&skuId=" + f.sku() + "&quantity=2";
        var q = quote(c, "?" + direct + "&couponCodes=" + code);
        assertEquals(0, q.path("cartVersion").asInt());
        assertEquals(1, q.path("groups").size(), "只報價直接購買的品項，不含購物車");
        assertEquals(2000, q.path("subtotalTwd").asLong()); assertEquals(200, q.path("discountTwd").asLong());
        long shipping = q.path("shippingTwd").asLong();
        assertEquals(2000 + shipping - 200, q.path("totalTwd").asLong());

        var place = new HashMap<String, Object>(Map.of("requestId", uuid(), "addressId", address, "addressVersion", 1, "expectedTotalTwd", q.path("totalTwd").asLong(),
                "couponCodes", List.of(code), "direct", Map.of("productId", f.product(), "skuId", f.sku(), "quantity", 2)));
        var placed = data(ok(c, "POST", "/customer/checkout", place, 200));
        assertEquals(q.path("totalTwd").asLong(), placed.path("totalTwd").asLong());
        var order = stockOrderOf(c, placed);
        assertEquals(200, order.path("discountTwd").asLong()); assertEquals(shipping, order.path("shippingTwd").asLong());
        assertEquals(0, count("SELECT cart_version FROM customer_order WHERE id=?", order.path("id").asText()), "標記為直接訂單");
        assertEquals(1, count("SELECT COUNT(*) FROM promotion_redemption WHERE checkout_group_id=?", placed.path("groupId").asText()));
        var after = cart(c);
        assertEquals(cartVersion, after.path("version").asInt(), "購物車版本不變"); assertEquals(1, after.path("items").size());
        assertEquals(other.sku(), after.path("items").get(0).path("skuId").asText());
        // 重送同一操作：回同一組；改數量則 409
        assertTrue(data(ok(c, "POST", "/customer/checkout", place, 200)).path("replayed").asBoolean());
        var changed = new HashMap<>(place); changed.put("direct", Map.of("productId", f.product(), "skuId", f.sku(), "quantity", 3));
        assertEquals(409, call(c, "POST", "/customer/checkout", changed).getResponse().getStatus());
    }

    @Test void directPreorderUsesUnifiedPricingAndRejectsAmbiguousTargets() throws Exception {
        var a = admin(); var g = fixture(a, 0, 900); var b = batch(a, g, 10, 900, true);
        var c = customer(); String address = newAddress(c);
        var q = quote(c, "?batchId=" + b.path("id").asText() + "&quantity=1");
        assertEquals("PREORDER", q.path("groups").get(0).path("kind").asText());
        long shipping = q.path("shippingTwd").asLong();
        assertTrue(shipping > 0, "900 元未達免運，直接預購也收運費");
        var place = new HashMap<String, Object>(Map.of("requestId", uuid(), "addressId", address, "addressVersion", 1, "expectedTotalTwd", q.path("totalTwd").asLong(),
                "direct", Map.of("batchId", b.path("id").asText(), "quantity", 1)));
        var placed = data(ok(c, "POST", "/customer/checkout", place, 200));
        assertEquals(900 + shipping, placed.path("totalTwd").asLong());
        assertEquals(1, jdbc.queryForObject("SELECT held_quantity FROM preorder_batch WHERE id=?", Integer.class, b.path("id").asText()));
        // 同時指定現貨與批次、或購物車版本與 direct 並存都拒絕
        var both = new HashMap<String, Object>(place); both.put("requestId", uuid()); both.put("direct", Map.of("batchId", b.path("id").asText(), "productId", g.product(), "skuId", g.sku(), "quantity", 1));
        assertEquals(400, call(c, "POST", "/customer/checkout", both).getResponse().getStatus());
        var withCart = new HashMap<String, Object>(place); withCart.put("requestId", uuid()); withCart.put("cartVersion", 1);
        assertEquals(400, call(c, "POST", "/customer/checkout", withCart).getResponse().getStatus());
        assertEquals(400, call(c, "GET", "/customer/checkout/quote?batchId=" + b.path("id").asText() + "&quantity=0", null).getResponse().getStatus());
        assertEquals(404, call(c, "GET", "/customer/checkout/quote?batchId=" + uuid() + "&quantity=1", null).getResponse().getStatus());
    }

    @org.junit.jupiter.api.AfterEach void endPromotions() {
        for (String id : promotions) jdbc.update("UPDATE promotion SET status='ENDED' WHERE id=?", id);
    }
}
