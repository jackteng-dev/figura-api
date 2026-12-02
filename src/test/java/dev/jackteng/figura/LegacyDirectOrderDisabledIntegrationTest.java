package dev.jackteng.figura;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** shop.checkout.legacy-direct.enabled=false：舊版直接下單／直接預購不再建立新訂單（原價免運繞過統一計價）。 */
@SpringBootTest(properties = {"shop.orders.expiry-delay-ms=600000", "shop.checkout.legacy-direct.enabled=false"}) @AutoConfigureMockMvc(print = MockMvcPrint.NONE) @ActiveProfiles("demo")
@EnabledIfEnvironmentVariable(named = "SHOP_MYSQL_INTEGRATION", matches = "true")
class LegacyDirectOrderDisabledIntegrationTest extends ShopIntegrationSupport {
    @Test void legacyDirectEndpointsRefuseNewOrders() throws Exception {
        var a = admin(); var f = fixture(a, 10, 500); var g = fixture(a, 0, 900); var b = batch(a, g, 10, 900, true);
        var c = customer(); String address = newAddress(c);
        var stock = call(c, "POST", "/customer/orders/direct", Map.of("requestId", uuid(), "productId", f.product(), "skuId", f.sku(), "quantity", 1,
                "addressId", address, "addressVersion", 1, "expectedSubtotalTwd", 500));
        assertEquals(410, stock.getResponse().getStatus(), text(stock));
        var pre = call(c, "POST", "/customer/preorders", Map.of("requestId", uuid(), "batchId", b.path("id").asText(), "quantity", 1,
                "addressId", address, "addressVersion", 1, "expectedSubtotalTwd", 900));
        assertEquals(410, pre.getResponse().getStatus(), text(pre));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM customer_order WHERE customer_id=?", Integer.class, c.id()));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM preorder_order WHERE customer_id=?", Integer.class, c.id()));
    }
}
