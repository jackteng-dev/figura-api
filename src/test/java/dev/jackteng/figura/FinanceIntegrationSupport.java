package dev.jackteng.figura;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Compiled locally; subclasses run only with the explicit isolated MySQL integration opt-in. */
@SpringBootTest(properties={"shop.orders.expiry-delay-ms=600000","shop.finance.enabled=true","shop.invoices.auto-issue=true",
        "shop.promotions.enabled=true","shop.loyalty.enabled=true","shop.payments.mock-enabled=true",
        "shop.payments.mock-secret=finance-integration-only-webhook-secret-2026","shop.fulfillment.mock-enabled=true","shop.refunds.mock-enabled=true"})
@AutoConfigureMockMvc(print=MockMvcPrint.NONE) @ActiveProfiles("demo")
abstract class FinanceIntegrationSupport extends ShopIntegrationSupport {
    protected JsonNode checkout(Client c,Fixture f,int qty) throws Exception {
        ok(c,"PUT",f.cart(),Map.of("expectedVersion",cart(c).path("version").asInt(),"quantity",qty),200);
        String address=newAddress(c);var q=data(ok(c,"GET","/customer/checkout/quote",null,200));
        var placed=data(ok(c,"POST","/customer/checkout",Map.of("requestId",uuid(),"cartVersion",q.path("cartVersion").asInt(),"addressId",address,"addressVersion",1,"expectedTotalTwd",q.path("totalTwd").asLong()),200));
        return stock(c,placed.path("orders").get(0).path("id").asText());
    }
    protected JsonNode stock(Client c,String id) throws Exception {return data(ok(c,"GET","/customer/orders/"+id,null,200));}
    protected JsonNode pay(Client c,JsonNode order) throws Exception {
        var p=data(ok(c,"POST","/customer/orders/"+order.path("id").asText()+"/mock-payments",Map.of("requestId",uuid(),"expectedOrderVersion",order.path("version").asInt()),200)).path("payment");
        ok(c,"POST","/customer/mock-payments/"+p.path("id").asText()+"/simulate",Map.of("eventId",uuid(),"outcome","SUCCESS"),200);return p;
    }
    protected JsonNode payPre(Client c,String id) throws Exception {
        var o=data(ok(c,"GET","/customer/preorders/"+id,null,200));
        var p=data(ok(c,"POST","/customer/preorders/"+id+"/mock-payments",Map.of("requestId",uuid(),"expectedOrderVersion",o.path("version").asInt()),200)).path("payment");
        ok(c,"POST","/customer/preorder-payments/"+p.path("id").asText()+"/simulate",Map.of("eventId",uuid(),"outcome","SUCCESS"),200);return p;
    }
    protected JsonNode invoice(Client a,String order) throws Exception {
        String id=jdbc.queryForObject("SELECT id FROM invoice WHERE order_id=?",String.class,order);
        return data(ok(a,"GET","/admin/finance/invoices/"+id,null,200));
    }
    protected void refund(Client a,Client c,String order) throws Exception {
        var o=stock(c,order);ok(a,"POST","/admin/orders/"+order+"/mock-refund",Map.of("requestId",uuid(),"expectedOrderVersion",o.path("version").asInt(),"note","整筆模擬退款"),200);
    }
    protected long count(String sql,Object... args) {return jdbc.queryForObject(sql,Long.class,args);}
    protected Client staffClient() throws Exception {
        var c=guest();String device=uuid();
        var r=StaffLogin.complete(mvc,()->mvc.perform(post("/figura/api/admin/login").contextPath("/figura").servletPath("/api/admin/login").cookie(c.cookies().toArray(jakarta.servlet.http.Cookie[]::new)).header("X-XSRF-TOKEN",c.csrf())
                .param("username","shop_staff").param("password",System.getenv("DEMO_STAFF_PASSWORD")).param("deviceId",device)).andReturn());
        assertEquals(200,r.getResponse().getStatus());String id=data(r).path("id").asText();sessions.add("shop:session:"+id+":"+device);
        return new Client(c.csrf(),List.of(c.cookies().get(0),cookie(r,"accessToken"),cookie(r,"refreshToken")),id);
    }
    protected String now() {return jdbc.queryForObject("SELECT CURRENT_TIMESTAMP(6)",LocalDateTime.class).atOffset(ZoneOffset.ofHours(8)).toString();}
}
