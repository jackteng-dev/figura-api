package dev.jackteng.figura;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 多倉總開關關閉（預設）：任何 P3 寫入都 404，款式不會被初始化，既有庫存調整照舊（可回退基準）。 */
@SpringBootTest(properties = "shop.orders.expiry-delay-ms=600000") @AutoConfigureMockMvc(print = MockMvcPrint.NONE) @ActiveProfiles("demo")
@EnabledIfEnvironmentVariable(named = "SHOP_MYSQL_INTEGRATION", matches = "true")
class StockDisabledIntegrationTest extends ShopIntegrationSupport {
    
    private long count(String sql, Object... args) { return jdbc.queryForObject(sql, Long.class, args); }
    @Test void disabledStockNeverInitializes() throws Exception {
        var a = admin(); var f = fixture(a, 5, 1000);
        long version = count("SELECT version FROM sku_inventory WHERE sku_id=?", f.sku());
        assertEquals(404, call(a, "POST", "/admin/inventory/initializations", Map.of("requestId", uuid(), "skuId", f.sku(), "expectedVersion", version, "note", "合成")).getResponse().getStatus());
        assertEquals(404, call(a, "PUT", "/admin/inventory/policies/" + f.sku(), Map.of("requestId", uuid(), "expectedVersion", 0, "safetyStock", 1, "reorderPoint", 2, "reorderQty", 3)).getResponse().getStatus());
        assertEquals(0, count("SELECT COUNT(*) FROM sku_cost WHERE sku_id=?", f.sku()));
        ok(a, "GET", "/admin/inventory/warehouses", null, 200);
    }
}
