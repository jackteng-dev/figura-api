package dev.jackteng.figura;

import dev.jackteng.figura.service.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
@SpringBootTest(properties={"shop.oidc.enabled=false","shop.push.worker-enabled=false","shop.push.web.enabled=false","SHOP_PUSH_DEVICE_KEY="})
class NotificationOidcDisabledIntegrationTest extends FinanceIntegrationSupport {
    @Autowired PushDispatcher dispatcher;
    @Test void disabledGatesHideProvidersRejectRegistrationAndDoNotDispatch()throws Exception{
        var c=customer();assertTrue(data(ok(null,"GET","/customer/auth/oidc/providers",null,200)).isEmpty());
        ok(c,"POST","/customer/auth/oidc/google/start",Map.of("intent","LOGIN"),404);ok(c,"POST","/customer/auth/reauth",Map.of("password","test-shop-password-2026"),404);ok(c,"GET","/customer/identities",null,404);
        ok(c,"POST","/customer/push-devices",Map.of("requestId",uuid(),"kind","FCM","token","disabled-test-token","label","test"),404);assertFalse(data(ok(c,"GET","/customer/push/config",null,200)).path("enabled").asBoolean());assertFalse(dispatcher.expandOne());assertFalse(dispatcher.runOne());
    }
}
