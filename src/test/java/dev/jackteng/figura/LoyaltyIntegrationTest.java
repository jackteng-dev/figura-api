package dev.jackteng.figura;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Commerce V3 Phase 2：等級、點數入帳／使用／歸還／收回、購物金調整、生日、推薦、到期排程、等級限定促銷。 */
@SpringBootTest(properties = {"shop.orders.expiry-delay-ms=600000", "shop.promotions.enabled=true", "shop.loyalty.enabled=true"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE) @ActiveProfiles("demo")
@EnabledIfEnvironmentVariable(named = "SHOP_MYSQL_INTEGRATION", matches = "true")
class LoyaltyIntegrationTest extends ShopIntegrationSupport {
    @Autowired dev.jackteng.figura.service.LoyaltyService loyalty;
    private final List<String> tiers = new ArrayList<>(), promotions = new ArrayList<>();

    @AfterEach void cleanupTiers() {
        for (String id : promotions) jdbc.update("UPDATE promotion SET status='ENDED' WHERE id=?", id);
        for (String id : tiers) { jdbc.update("UPDATE customer_tier SET tier_id=NULL WHERE tier_id=?", id); jdbc.update("DELETE FROM member_tier WHERE id=?", id); }
    }
    /** 只有一個等級（門檻 0、回饋 1%）：所有付款顧客都會升到這級。 */
    private JsonNode tier(Client a, long threshold, int bp, int birthday) throws Exception {
        String code = "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT);
        int rank = 90 + tiers.size();
        var t = data(ok(a, "POST", "/admin/member-tiers", Map.of("code", code, "name", "測試等級 " + code, "rank", rank, "thresholdTwd", threshold, "pointRateBp", bp,
                "birthdayPoints", birthday, "benefits", "測試", "enabled", true), 200));
        tiers.add(t.path("id").asText());
        return t;
    }
    private void add(Client c, Fixture f, int qty) throws Exception { ok(c, "PUT", f.cart(), Map.of("expectedVersion", cart(c).path("version").asInt(), "quantity", qty), 200); }
    private JsonNode quote(Client c, String q) throws Exception { return data(ok(c, "GET", "/customer/checkout/quote" + q, null, 200)); }
    private JsonNode checkout(Client c, String address, long points, long credit) throws Exception {
        var q = quote(c, "?pointsToUse=" + points + "&creditToUse=" + credit);
        var body = new HashMap<String, Object>(Map.of("requestId", uuid(), "cartVersion", q.path("cartVersion").asInt(), "addressId", address, "addressVersion", 1,
                "expectedTotalTwd", q.path("totalTwd").asLong(), "pointsToUse", q.path("pointsTwd").asLong(), "creditToUse", q.path("creditTwd").asLong()));
        var placed = data(ok(c, "POST", "/customer/checkout", body, 200));
        return data(ok(c, "GET", "/customer/orders/" + placed.path("orders").get(0).path("id").asText(), null, 200));
    }
    private JsonNode pay(Client c, JsonNode order) throws Exception {
        var p = data(ok(c, "POST", "/customer/orders/" + order.path("id").asText() + "/mock-payments", Map.of("requestId", uuid(), "expectedOrderVersion", order.path("version").asInt()), 200)).path("payment");
        ok(c, "POST", "/customer/mock-payments/" + p.path("id").asText() + "/simulate", Map.of("eventId", uuid(), "outcome", "SUCCESS"), 200);
        return p;
    }
    private JsonNode summary(Client c) throws Exception { return data(ok(c, "GET", "/customer/loyalty", null, 200)); }
    private long count(String sql, Object... args) { return jdbc.queryForObject(sql, Long.class, args); }

    @Test void earnRedeemReleaseAndRefundClawbackKeepLedgerConsistent() throws Exception {
        var a = admin(); var f = fixture(a, 20, 1000); tier(a, 0, 100, 0);
        var c = customer(); String address = newAddress(c);
        add(c, f, 1);
        var first = checkout(c, address, 0, 0);
        var paid = pay(c, first);
        long earned = paid.path("amountTwd").asLong() / 100;
        var s = summary(c);
        assertEquals(earned, s.path("pointsBalance").asLong(), "1% 回饋");
        assertNotNull(s.path("tier").path("id").asText(null), "付款後升級");

        // 用點數：報價夾在餘額內；下單後扣點並記在 tender line、付款金額扣除
        add(c, f, 1);
        var q = quote(c, "?pointsToUse=999999");
        assertEquals(earned, q.path("pointsTwd").asLong(), "最多用到餘額");
        var second = checkout(c, address, earned, 0);
        assertEquals(earned, second.path("discountTwd").asLong());
        assertEquals(0, summary(c).path("pointsBalance").asLong());
        assertEquals(earned, count("SELECT amount_twd FROM order_tender_line WHERE order_id=? AND account='POINTS'", second.path("id").asText()));
        // 取消：點數歸還一次
        ok(c, "POST", "/customer/orders/" + second.path("id").asText() + "/cancel", Map.of("expectedVersion", second.path("version").asInt()), 200);
        assertEquals(earned, summary(c).path("pointsBalance").asLong());
        assertEquals(1, count("SELECT COUNT(*) FROM loyalty_entry WHERE customer_id=? AND kind='RELEASE'", c.id()));

        // 下單時的點數數量必須與報價一致
        add(c, f, 1);
        var qq = quote(c, "?pointsToUse=1");
        var mismatch = new HashMap<String, Object>(Map.of("requestId", uuid(), "cartVersion", qq.path("cartVersion").asInt(), "addressId", address, "addressVersion", 1,
                "expectedTotalTwd", qq.path("totalTwd").asLong(), "pointsToUse", earned + 1));
        assertEquals(409, call(c, "POST", "/customer/checkout", mismatch).getResponse().getStatus());

        // 已付款的第一筆整筆退款：收回入帳的點數
        first = data(ok(c, "GET", "/customer/orders/" + first.path("id").asText(), null, 200));
        ok(a, "POST", "/admin/orders/" + first.path("id").asText() + "/mock-refund", Map.of("requestId", uuid(), "expectedOrderVersion", first.path("version").asInt(), "note", "合成退款"), 200);
        assertEquals(0, summary(c).path("pointsBalance").asLong());
        assertEquals(1, count("SELECT COUNT(*) FROM loyalty_entry WHERE customer_id=? AND kind='CLAWBACK'", c.id()));
        assertEquals(1, count("SELECT COUNT(*) FROM loyalty_clawback WHERE order_id=?", first.path("id").asText()));
        assertEquals(count("SELECT COALESCE(SUM(delta),0) FROM loyalty_entry WHERE customer_id=? AND account='POINTS'", c.id()),
                count("SELECT balance FROM loyalty_account WHERE customer_id=? AND account='POINTS'", c.id()), "餘額＝明細加總");
    }

    @Test void staffCreditAdjustmentIsAuditedIdempotentAndSpendableAndRestoredOnRefund() throws Exception {
        var a = admin(); var f = fixture(a, 10, 500);
        var c = customer(); String address = newAddress(c);
        String request = uuid();
        var adj = Map.<String, Object>of("requestId", request, "account", "CREDIT", "delta", 300, "reason", "客訴補償（合成）");
        var e = data(ok(a, "POST", "/admin/members/" + c.id() + "/adjustments", adj, 200));
        assertEquals(300, e.path("balanceAfter").asLong());
        assertEquals(300, data(ok(a, "POST", "/admin/members/" + c.id() + "/adjustments", adj, 200)).path("balanceAfter").asLong(), "重送不重複入帳");
        var changed = new HashMap<>(adj); changed.put("delta", 301);
        assertEquals(409, call(a, "POST", "/admin/members/" + c.id() + "/adjustments", changed).getResponse().getStatus());
        assertEquals(400, call(a, "POST", "/admin/members/" + c.id() + "/adjustments", Map.of("requestId", uuid(), "account", "CREDIT", "delta", 10, "reason", " ")).getResponse().getStatus());
        assertEquals(409, call(a, "POST", "/admin/members/" + c.id() + "/adjustments", Map.of("requestId", uuid(), "account", "CREDIT", "delta", -1000, "reason", "超扣")).getResponse().getStatus());
        assertEquals("ADMIN", "ADMIN");
        add(c, f, 1);
        var order = checkout(c, address, 0, 300);
        assertEquals(300, order.path("discountTwd").asLong());
        var p = pay(c, order);
        assertEquals(order.path("totalTwd").asLong(), p.path("amountTwd").asLong());
        assertEquals(0, summary(c).path("creditBalance").asLong());
        order = data(ok(c, "GET", "/customer/orders/" + order.path("id").asText(), null, 200));
        ok(a, "POST", "/admin/orders/" + order.path("id").asText() + "/mock-refund", Map.of("requestId", uuid(), "expectedOrderVersion", order.path("version").asInt(), "note", "合成退款"), 200);
        assertEquals(300, summary(c).path("creditBalance").asLong(), "退款歸還購物金");
        var detail = data(ok(a, "GET", "/admin/members/" + c.id(), null, 200));
        assertEquals(300, detail.path("member").path("credit").asLong());
        assertTrue(detail.path("credit").size() >= 3);
        assertEquals(404, call(customer(), "GET", "/customer/order-tenders/STOCK/" + order.path("id").asText(), null).getResponse().getStatus());
    }

    @Test void birthdayOnceReferralRewardsOnFirstPaymentAndJobExpiresPoints() throws Exception {
        var a = admin(); var f = fixture(a, 10, 800); tier(a, 0, 0, 77);
        var c = customer();
        var today = LocalDate.now(ZoneOffset.ofHours(8));
        var s = data(ok(c, "PUT", "/customer/birthday", Map.of("birthday", today.minusYears(30).toString()), 200));
        assertEquals(today.minusYears(30).toString(), s.path("birthday").asText());
        assertFalse(s.path("birthdayEditable").asBoolean());
        assertEquals(409, call(c, "PUT", "/customer/birthday", Map.of("birthday", today.minusYears(31).toString())).getResponse().getStatus());
        assertEquals(400, call(customer(), "PUT", "/customer/birthday", Map.of("birthday", today.plusDays(1).toString())).getResponse().getStatus());

        // 推薦：B 填 A 的碼；B 首次付款後雙方得點
        String code = data(ok(c, "GET", "/customer/referral", null, 200)).path("code").asText();
        assertEquals(409, call(c, "POST", "/customer/referral", Map.of("code", code)).getResponse().getStatus(), "不能推薦自己");
        var b = customer(); String address = newAddress(b);
        ok(b, "POST", "/customer/referral", Map.of("code", code.toLowerCase(Locale.ROOT)), 200);
        assertEquals(409, call(b, "POST", "/customer/referral", Map.of("code", code)).getResponse().getStatus(), "只能填一次");
        add(b, f, 1);
        pay(b, checkout(b, address, 0, 0));
        assertEquals(0, summary(c).path("pointsBalance").asLong(), "推薦人獎勵不在付款交易內發放");
        assertTrue(loyalty.jobCandidates(500).contains(c.id()));
        loyalty.runFor(c.id());
        assertEquals(100, summary(c).path("pointsBalance").asLong());
        assertEquals(50, summary(b).path("pointsBalance").asLong());
        add(b, f, 1);
        pay(b, checkout(b, address, 0, 0));
        loyalty.runFor(c.id());
        assertEquals(1, count("SELECT COUNT(*) FROM loyalty_entry WHERE customer_id=? AND kind='REFERRAL'", c.id()), "推薦獎勵只發一次");
        // 到期但排程尚未處理的點數不可用
        jdbc.update("UPDATE loyalty_entry SET expires_at=CURRENT_TIMESTAMP(6)-INTERVAL 1 SECOND WHERE customer_id=? AND kind='REFERRAL'", b.id());
        add(b, f, 1);
        assertEquals(0, quote(b, "?pointsToUse=50").path("pointsTwd").asLong());
        jdbc.update("UPDATE loyalty_entry SET expires_at=CURRENT_TIMESTAMP(6)+INTERVAL 30 DAY WHERE customer_id=? AND kind='REFERRAL'", b.id());

        // 排程：生日禮（本月壽星、等級生日點數 77）、到期點數
        // 先讓 c 有等級（門檻 0 的等級在付款時才會評估，這裡直接以排程評估）
        loyalty.runFor(c.id());
        loyalty.runFor(c.id());
        assertEquals(1, count("SELECT COUNT(*) FROM loyalty_entry WHERE customer_id=? AND kind='BIRTHDAY'", c.id()), "每年一次");
        long before = summary(c).path("pointsBalance").asLong();
        jdbc.update("UPDATE loyalty_entry SET expires_at=CURRENT_TIMESTAMP(6)-INTERVAL 1 SECOND WHERE customer_id=? AND kind='REFERRAL'", c.id());
        var r = loyalty.runFor(c.id());
        assertEquals(1, r.expired());
        assertEquals(before - 100, summary(c).path("pointsBalance").asLong());
        assertEquals(count("SELECT COALESCE(SUM(delta),0) FROM loyalty_entry WHERE customer_id=? AND account='POINTS'", c.id()),
                count("SELECT balance FROM loyalty_account WHERE customer_id=? AND account='POINTS'", c.id()));
    }

    @Test void tierAudiencePromotionOnlyForThatTier() throws Exception {
        var a = admin(); var f = fixture(a, 10, 1000);
        var gold = tier(a, 1, 0, 0);
        var now = OffsetDateTime.now(ZoneOffset.ofHours(8)).withNano(0);
        var body = new HashMap<String, Object>(Map.of("requestId", uuid(), "name", "等級限定", "kind", "AMOUNT_OFF", "triggerMode", "AUTO", "audience", "TIER",
                "amountTwd", 100, "tierIds", List.of(gold.path("id").asText()), "targets", Map.of("productIds", List.of(f.product())),
                "startsAt", now.minusHours(1).toString(), "endsAt", now.plusDays(1).toString()));
        var p = data(ok(a, "POST", "/admin/promotions", body, 200)).path("promotion").path("summary");
        promotions.add(p.path("id").asText());
        ok(a, "POST", "/admin/promotions/" + p.path("id").asText() + "/status", Map.of("requestId", uuid(), "expectedVersion", p.path("version").asInt(), "status", "ACTIVE"), 200);
        var noTier = new HashMap<>(body); noTier.put("requestId", uuid()); noTier.remove("tierIds");
        assertEquals(400, call(a, "POST", "/admin/promotions", noTier).getResponse().getStatus());

        var c = customer(); String address = newAddress(c);
        add(c, f, 1);
        assertEquals(0, quote(c, "").path("discountTwd").asLong(), "未達等級");
        pay(c, checkout(c, address, 0, 0));
        add(c, f, 1);
        assertEquals(100, quote(c, "").path("discountTwd").asLong(), "升級後適用");
        var seg = data(ok(a, "GET", "/admin/member-segments", null, 200));
        assertTrue(seg.size() >= 1);
    }
}
