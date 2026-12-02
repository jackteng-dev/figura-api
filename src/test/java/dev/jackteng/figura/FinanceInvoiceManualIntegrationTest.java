package dev.jackteng.figura;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"shop.orders.expiry-delay-ms=600000","shop.finance.enabled=true","shop.invoices.auto-issue=false",
        "shop.promotions.enabled=true","shop.loyalty.enabled=true","shop.payments.mock-enabled=true",
        "shop.payments.mock-secret=finance-integration-only-webhook-secret-2026","shop.fulfillment.mock-enabled=true","shop.refunds.mock-enabled=true"})
@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
class FinanceInvoiceManualIntegrationTest extends FinanceIntegrationSupport {
    @Test void optOutOfAutoIssueStillAllowsStaffToIssueOneInvoiceForPaidOrder() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,10,1000);var order=stockOrder(c,f,1,1000);String id=order.path("id").asText();
        var in=Map.of("requestId",uuid(),"orderKind","STOCK","orderId",id);
        assertEquals(409,call(a,"POST","/admin/finance/invoices/issue",in).getResponse().getStatus());
        pay(c,order);assertEquals(0,count("SELECT COUNT(*) FROM invoice WHERE order_id=?",id));
        var issued=data(ok(a,"POST","/admin/finance/invoices/issue",in,200));assertEquals("ISSUED",issued.path("current").path("status").asText());
        assertEquals(1000,issued.path("current").path("amountTwd").asLong());assertTrue(data(ok(a,"POST","/admin/finance/invoices/issue",in,200)).path("replayed").asBoolean());
        ok(a,"POST","/admin/finance/invoices/issue",Map.of("requestId",uuid(),"orderKind","STOCK","orderId",id),200);
        assertEquals(1,count("SELECT COUNT(*) FROM invoice WHERE order_id=?",id));
    }
}
