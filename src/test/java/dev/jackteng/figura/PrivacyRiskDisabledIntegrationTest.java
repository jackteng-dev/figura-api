package dev.jackteng.figura;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

/** Flags off (defaults): privacy endpoints 404, risk rules never evaluated, checkout unchanged. */
@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
@SpringBootTest
class PrivacyRiskDisabledIntegrationTest extends FinanceIntegrationSupport {
    @org.springframework.beans.factory.annotation.Autowired dev.jackteng.figura.service.PrivacyService privacy;
    @Test void recordedConsentIsHonouredAfterThePrivacyFeatureIsSwitchedOff()throws Exception{
        var c=customer();assertTrue(privacy.marketingAllowed(c.id(),"EMAIL"),"no record: legacy behaviour while off");
        jdbc.update("INSERT INTO customer_marketing_consent(customer_id,marketing_email,marketing_push) VALUES(?,FALSE,TRUE)",c.id());
        try{assertFalse(privacy.marketingAllowed(c.id(),"EMAIL"));assertTrue(privacy.marketingAllowed(c.id(),"PUSH"));}
        finally{jdbc.update("DELETE FROM customer_marketing_consent WHERE customer_id=?",c.id());}
    }
    @Test void privacyOffAndRiskOffLeaveExistingFlowsUnchanged()throws Exception{
        var c=customer();var a=admin();var f=fixture(a,5);
        ok(c,"GET","/customer/privacy/consents",null,404);
        ok(c,"POST","/customer/privacy/exports",Map.of("requestId",uuid(),"password","test-shop-password-2026"),404);
        ok(c,"POST","/customer/privacy/deletion-requests",Map.of("requestId",uuid(),"password","test-shop-password-2026"),404);
        // A BLOCK rule stored while the feature is off is ignored by checkout.
        String rule=uuid();
        jdbc.update("INSERT INTO risk_rule(id,type,params,action,public_message,enabled,created_by) VALUES(?,'PRODUCT_LIMIT',JSON_OBJECT('productId',?,'maxPerOrder',1),'BLOCK','x',TRUE,(SELECT id FROM user WHERE username='shop_admin'))",rule,f.product());
        try{var order=stockOrder(c,f,2,1280);assertEquals("PENDING_PAYMENT",order.path("status").asText());}
        finally{jdbc.update("UPDATE risk_rule SET enabled=FALSE WHERE id=?",rule);}
    }
}
