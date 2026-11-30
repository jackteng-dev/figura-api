package dev.jackteng.figura;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
@SpringBootTest(properties={"shop.reviews.enabled=false","shop.recommendations.job-enabled=false"})
class ReviewDisabledIntegrationTest extends FinanceIntegrationSupport {
    @Test void disabledGateRejectsCustomerWritesAndPublicListsAreEmptyButDiscoveryWorks() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,1);
        ok(c,"PUT","/customer/reviews/products/"+f.product(),Map.of("requestId",uuid(),"expectedVersion",0,"rating",5,"title","合成","body","這是至少十個字的合成評價內文"),404);
        assertEquals(0,data(ok(null,"GET","/catalog/products/"+f.product()+"/reviews",null,200)).size());
        assertEquals(0,data(ok(null,"GET","/catalog/products/"+f.product(),null,200)).path("ratingSummary").path("total").asInt());
        ok(null,"GET","/catalog/calendar",null,200);ok(null,"GET","/catalog/products/"+f.product()+"/recommendations",null,200);
        assertEquals(0,count("SELECT COUNT(*) FROM product_review WHERE product_id=?",f.product()));
    }
}
