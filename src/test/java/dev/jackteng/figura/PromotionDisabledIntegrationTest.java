package dev.jackteng.figura;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 促銷總開關關閉（預設）：不計算折扣、不能領券、有優惠碼的下單被拒，因此不會產生含折扣的訂單（可回退基準）。 */
@SpringBootTest(properties = "shop.orders.expiry-delay-ms=600000") @AutoConfigureMockMvc(print = MockMvcPrint.NONE) @ActiveProfiles("demo")
@EnabledIfEnvironmentVariable(named = "SHOP_MYSQL_INTEGRATION", matches = "true")
class PromotionDisabledIntegrationTest extends ShopIntegrationSupport {
    @Test void disabledPromotionsNeverDiscount() throws Exception {
        var a = admin(); var f = fixture(a, 5, 1000);
        var c = customer(); String address = newAddress(c);
        ok(c, "PUT", f.cart(), Map.of("expectedVersion", cart(c).path("version").asInt(), "quantity", 1), 200);
        var q = data(ok(c, "GET", "/customer/checkout/quote?couponCodes=ANYCODE", null, 200));
        assertEquals(0, q.path("discountTwd").asLong());
        assertEquals("優惠功能尚未啟用", q.path("promotions").path("rejected").get(0).path("reason").asText());
        var body = new java.util.HashMap<String, Object>(Map.of("requestId", uuid(), "cartVersion", q.path("cartVersion").asInt(), "addressId", address, "addressVersion", 1,
                "expectedTotalTwd", q.path("totalTwd").asLong(), "couponCodes", java.util.List.of("ANYCODE")));
        assertEquals(409, call(c, "POST", "/customer/checkout", body).getResponse().getStatus());
        assertEquals(0, data(ok(c, "GET", "/catalog/promotions", null, 200)).size());
        assertEquals(409, call(c, "POST", "/customer/promotions/" + uuid() + "/claim", Map.of("requestId", uuid())).getResponse().getStatus());
    }
}
