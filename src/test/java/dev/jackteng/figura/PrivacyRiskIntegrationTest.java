package dev.jackteng.figura;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jackteng.figura.service.PrivacyService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Opt-in isolated MySQL + Redis. P11 Part B: consent, export, deletion, risk rules. */
@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
@SpringBootTest(properties={"shop.privacy.enabled=true","shop.risk.enabled=true"})
class PrivacyRiskIntegrationTest extends FinanceIntegrationSupport {
    private static final String PASSWORD="test-shop-password-2026";
    @Autowired PrivacyService privacy;
    private final List<String> rules=new ArrayList<>();
    @AfterEach void disableRules(){for(String r:rules)jdbc.update("UPDATE risk_rule SET enabled=FALSE WHERE id=?",r);rules.clear();}

    private String rule(Client a,String type,Map<String,Object> params,String action,String message)throws Exception{
        var r=data(ok(a,"POST","/admin/risk/rules",Map.of("requestId",uuid(),"type",type,"params",params,"action",action,"publicMessage",message),200));
        rules.add(r.path("id").asText());return r.path("id").asText();
    }
    private JsonNode openEvent(String kind,String order){
        String id=jdbc.queryForObject("SELECT id FROM risk_event WHERE order_kind=? AND order_id=? AND status='OPEN'",String.class,kind,order);
        return json.valueToTree(Map.of("id",id,"version",jdbc.queryForObject("SELECT version FROM risk_event WHERE id=?",Integer.class,id)));
    }

    @Test void consentDefaultsOffIsIdempotentAndGatesPromotion()throws Exception{
        var c=customer();var initial=data(ok(c,"GET","/customer/privacy/consents",null,200));
        assertFalse(initial.path("marketingEmail").asBoolean());assertEquals(0,initial.path("version").asInt());assertFalse(privacy.marketingAllowed(c.id(),"EMAIL"));
        String request=uuid();var body=Map.of("requestId",request,"marketingEmail",true,"marketingPush",false);
        var saved=data(ok(c,"PUT","/customer/privacy/consents",body,200));assertTrue(saved.path("marketingEmail").asBoolean());assertEquals(1,saved.path("version").asInt());
        assertEquals(saved.path("version"),data(ok(c,"PUT","/customer/privacy/consents",body,200)).path("version"));
        ok(c,"PUT","/customer/privacy/consents",Map.of("requestId",request,"marketingEmail",false,"marketingPush",false),409);
        assertTrue(privacy.marketingAllowed(c.id(),"EMAIL"));assertFalse(privacy.marketingAllowed(c.id(),"PUSH"));
        assertEquals(1,count("SELECT COUNT(*) FROM customer_marketing_consent_history WHERE customer_id=?",c.id()));
        assertEquals("WEB",jdbc.queryForObject("SELECT source FROM customer_marketing_consent_history WHERE request_id=?",String.class,request));
    }

    @Test void exportNeedsPasswordContainsOwnDataOnlyAndIsRateLimited()throws Exception{
        var c=customer();var other=customer();newAddress(c);
        ok(c,"POST","/customer/privacy/exports",Map.of("requestId",uuid(),"password","wrong-password"),400);
        String request=uuid();var first=data(ok(c,"POST","/customer/privacy/exports",Map.of("requestId",request,"password",PASSWORD),200));
        assertEquals("READY",first.path("status").asText());
        assertEquals(first.path("id"),data(ok(c,"POST","/customer/privacy/exports",Map.of("requestId",request,"password",PASSWORD),200)).path("id"));
        ok(c,"POST","/customer/privacy/exports",Map.of("requestId",uuid(),"password",PASSWORD),429);
        var download=ok(c,"GET","/customer/privacy/exports/"+first.path("id").asText()+"/download",null,200);
        assertTrue(download.getResponse().getHeader("Content-Disposition").startsWith("attachment"));
        assertEquals("no-store",download.getResponse().getHeader("Cache-Control"));
        var content=json.readTree(download.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertEquals(c.id(),content.path("profile").get(0).path("id").asText());
        assertEquals(1,content.path("data").path("customer_address").size());
        assertTrue(content.path("data").has("refunds"));assertTrue(content.path("data").has("preorder_refunds"));
        String raw=content.toString();assertFalse(raw.contains("password_hash"));assertFalse(raw.contains("$2a$"));assertFalse(raw.contains(other.id()));
        ok(other,"GET","/customer/privacy/exports/"+first.path("id").asText()+"/download",null,404);
        assertEquals(1,count("SELECT COUNT(*) FROM customer_security_event WHERE customer_id=? AND kind='PRIVACY_EXPORT'",c.id()));
    }

    @Test void deletionCoolingReviewBlockersAndAnonymization()throws Exception{
        var a=admin();var staff=staffClient();var c=customer();var f=fixture(a,5);String address=newAddress(c);
        String request=uuid();var d=data(ok(c,"POST","/customer/privacy/deletion-requests",Map.of("requestId",request,"password",PASSWORD,"reason","不再使用"),200));
        assertEquals("REQUESTED",d.path("status").asText());
        ok(c,"POST","/customer/privacy/deletion-requests",Map.of("requestId",uuid(),"password",PASSWORD),409);
        String cancelRequest=uuid();
        var cancelled=data(ok(c,"POST","/customer/privacy/deletion-requests/"+d.path("id").asText()+"/cancel",Map.of("requestId",cancelRequest),200));
        assertEquals("CANCELLED",cancelled.path("status").asText());
        // Review fix: another customer replaying the same command id gets nothing back.
        var intruder=customer();ok(intruder,"POST","/customer/privacy/deletion-requests/"+d.path("id").asText()+"/cancel",Map.of("requestId",cancelRequest),409);
        d=data(ok(c,"POST","/customer/privacy/deletion-requests",Map.of("requestId",uuid(),"password",PASSWORD),200));String id=d.path("id").asText();
        // Ordinary staff read only.
        ok(staff,"GET","/admin/privacy/deletion-requests/"+id,null,200);
        ok(staff,"POST","/admin/privacy/deletion-requests/"+id+"/approve",Map.of("requestId",uuid(),"expectedVersion",1),403);
        var approved=data(ok(a,"POST","/admin/privacy/deletion-requests/"+id+"/approve",Map.of("requestId",uuid(),"expectedVersion",1,"note","核准"),200)).path("request");
        assertEquals("APPROVED",approved.path("status").asText());
        ok(a,"POST","/admin/privacy/deletion-requests/"+id+"/execute",Map.of("requestId",uuid(),"expectedVersion",2,"confirm",true),409); // cooling period
        jdbc.update("UPDATE customer_deletion_request SET cooling_until=CURRENT_TIMESTAMP(6)-INTERVAL 1 SECOND WHERE id=?",id);
        ok(a,"POST","/admin/privacy/deletion-requests/"+id+"/execute",Map.of("requestId",uuid(),"expectedVersion",2),400); // confirm required
        var order=stockOrder(c,f,1,1280);
        var blocked=ok(a,"POST","/admin/privacy/deletion-requests/"+id+"/execute",Map.of("requestId",uuid(),"expectedVersion",2,"confirm",true),409);
        assertTrue(text(blocked).contains("現貨訂單"));
        ok(c,"POST","/customer/orders/"+order.path("id").asText()+"/cancel",Map.of("expectedVersion",order.path("version").asInt()),200);
        jdbc.update("UPDATE customer SET birthday='1990-01-01',birthday_set_at=CURRENT_TIMESTAMP(6) WHERE id=?",c.id());
        // Item E: a device-registration replay snapshot holding a personal label is scrubbed by the deletion.
        String command=uuid();jdbc.update("INSERT INTO notification_command(customer_id,request_id,fingerprint,result_json) VALUES(?,?,?,?)",c.id(),command,"0".repeat(64),"{\"label\":\"王小明的手機\",\"endpoint\":\"******abcdef\"}");
        String execute=uuid();var done=data(ok(a,"POST","/admin/privacy/deletion-requests/"+id+"/execute",Map.of("requestId",execute,"expectedVersion",2,"confirm",true),200)).path("request");
        assertEquals("EXECUTED",done.path("status").asText());assertFalse(done.path("retentionUntil").isNull());
        assertFalse(jdbc.queryForObject("SELECT result_json FROM notification_command WHERE customer_id=? AND request_id=?",String.class,c.id(),command).contains("王小明"));
        assertEquals(done,data(ok(a,"POST","/admin/privacy/deletion-requests/"+id+"/execute",Map.of("requestId",execute,"expectedVersion",2,"confirm",true),200)).path("request"));
        var row=jdbc.queryForMap("SELECT email,phone,display_name,enabled,password_hash FROM customer WHERE id=?",c.id());
        assertNull(jdbc.queryForObject("SELECT birthday FROM customer WHERE id=?",java.sql.Date.class,c.id()));
        assertEquals(0,count("SELECT COUNT(*) FROM customer_email_token WHERE customer_id=?",c.id()));assertEquals(0,count("SELECT COUNT(*) FROM customer_mock_email WHERE customer_id=?",c.id()));
        assertNull(row.get("email"));assertNull(row.get("phone"));assertEquals("已刪除會員",row.get("display_name"));assertEquals(Boolean.FALSE,row.get("enabled"));assertEquals("!deleted",row.get("password_hash"));
        assertEquals(0,count("SELECT COUNT(*) FROM customer_address WHERE customer_id=? AND deleted=FALSE",c.id()));
        assertEquals("",jdbc.queryForObject("SELECT street FROM customer_address WHERE id=?",String.class,address));
        assertEquals(1,count("SELECT COUNT(*) FROM customer_retention WHERE customer_id=?",c.id()));
        String parent=uuid(),source=uuid();
        for(String sid:List.of(parent,source)) jdbc.update("INSERT INTO shipment(id,customer_id,method,strategy,destination,fee_twd,goods_twd) VALUES(?,?,'HOME','SPLIT',JSON_OBJECT('_checkoutBuyer',JSON_OBJECT('companyName','BILLING_ONLY')),0,100)",sid,c.id());
        jdbc.update("UPDATE shipment SET merged_into=? WHERE id=?",parent,source);
        // Retained order snapshot stays until retention expires, then the worker anonymizes it.
        assertNotEquals("已刪除會員",jdbc.queryForObject("SELECT recipient_name FROM customer_order WHERE id=?",String.class,order.path("id").asText()));
        jdbc.update("UPDATE customer_retention SET retention_until=CURRENT_DATE-INTERVAL 1 DAY WHERE customer_id=?",c.id());
        assertTrue(privacy.anonymizeRetained(c.id()));assertFalse(privacy.anonymizeRetained(c.id()));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM shipment WHERE customer_id=? AND JSON_CONTAINS_PATH(destination,'one','$._checkoutBuyer')",Integer.class,c.id()));
        assertEquals("已刪除會員",jdbc.queryForObject("SELECT recipient_name FROM customer_order WHERE id=?",String.class,order.path("id").asText()));
        // The old session no longer works.
        ok(c,"GET","/customer/privacy/consents",null,401);
    }

    @Test void productLimitBlocksAndVelocityReviewHoldsPaymentUntilApproved()throws Exception{
        var a=admin();var c=customer();var f=fixture(a,20);
        ok(a,"POST","/admin/risk/rules",Map.of("requestId",uuid(),"type","PRODUCT_LIMIT","params",Map.of("productId",f.product(),"unknown",1),"action","BLOCK","publicMessage","x"),400);
        rule(a,"PRODUCT_LIMIT",Map.of("productId",f.product(),"maxPerOrder",2),"BLOCK","此商品每筆限購 2 件");
        var r=ok(c,"POST","/customer/orders/direct",Map.of("requestId",uuid(),"productId",f.product(),"skuId",f.sku(),"quantity",3,"addressId",newAddress(c),"addressVersion",1,"expectedSubtotalTwd",1280L*3),409);
        assertTrue(text(r).contains("RISK_BLOCKED"));assertTrue(text(r).contains("此商品每筆限購 2 件"));
        assertEquals(0,count("SELECT COUNT(*) FROM customer_order WHERE customer_id=?",c.id()));
        rule(a,"ORDER_VELOCITY",Map.of("maxOrders",1,"windowMinutes",60),"REVIEW","訂單審核中");
        var first=stockOrder(c,f,1,1280);assertEquals(0,count("SELECT COUNT(*) FROM risk_event WHERE order_id=?",first.path("id").asText()));
        var second=stockOrder(c,f,1,1280);String sid=second.path("id").asText();
        assertEquals(1,count("SELECT COUNT(*) FROM risk_event WHERE order_kind='STOCK' AND order_id=? AND status='OPEN'",sid));
        var held=ok(c,"POST","/customer/orders/"+sid+"/mock-payments",Map.of("requestId",uuid(),"expectedOrderVersion",second.path("version").asInt()),409);
        assertTrue(text(held).contains("RISK_REVIEW"));
        var event=openEvent("STOCK",sid);
        var staff=staffClient();ok(staff,"GET","/admin/risk/events?status=OPEN",null,200);
        ok(staff,"POST","/admin/risk/events/"+event.path("id").asText()+"/approve",Map.of("requestId",uuid(),"expectedVersion",1),403);
        String approve=uuid();var approved=data(ok(a,"POST","/admin/risk/events/"+event.path("id").asText()+"/approve",Map.of("requestId",approve,"expectedVersion",1,"note","已核對"),200));
        assertEquals("APPROVED",approved.path("status").asText());
        assertEquals(approved,data(ok(a,"POST","/admin/risk/events/"+event.path("id").asText()+"/approve",Map.of("requestId",approve,"expectedVersion",1,"note","已核對"),200)));
        ok(a,"POST","/admin/risk/events/"+event.path("id").asText()+"/approve",Map.of("requestId",approve,"expectedVersion",1,"note","不同內容"),409);
        pay(c,stock(c,sid));assertEquals("PAID",stock(c,sid).path("status").asText());
    }

    @Test void sharedAddressCountsPreorderSnapshotsToo()throws Exception{
        var a=admin();var f=fixture(a,10);var b=batch(a,f,10,1500,true);
        var first=customer();preorder(first,b,1,1500);
        rule(a,"SHARED_ADDRESS",Map.of("maxCustomers",1,"windowDays",1),"REVIEW","收件地址需人工確認");
        var second=customer();var pre=preorder(second,b,1,1500);
        // The fixture address is the same for every test customer; the earlier preorder alone must count.
        assertEquals(1,count("SELECT COUNT(*) FROM risk_event WHERE order_kind='PREORDER' AND order_id=? AND status='OPEN'",pre.path("id").asText()));
    }
    @Test void rejectCancelsStockAndPreorderAndReleasesHolds()throws Exception{
        var a=admin();var c=customer();var f=fixture(a,10);
        rule(a,"PRODUCT_LIMIT",Map.of("productId",f.product(),"maxPerCustomer",1,"windowDays",30),"REVIEW","需人工審核");
        var order=stockOrder(c,f,2,1280);String oid=order.path("id").asText();var event=openEvent("STOCK",oid);
        ok(a,"POST","/admin/risk/events/"+event.path("id").asText()+"/reject",Map.of("requestId",uuid(),"expectedVersion",1,"note","超過限購"),200);
        assertEquals("CANCELLED",stock(c,oid).path("status").asText());
        assertEquals(0,count("SELECT COUNT(*) FROM risk_event WHERE order_id=? AND status='OPEN'",oid));
        var b=batch(a,f,10,1500,true);var pre=preorder(c,b,2,1500);String pid=pre.path("id").asText();
        var pevent=openEvent("PREORDER",pid);
        var held=ok(c,"POST","/customer/preorders/"+pid+"/mock-payments",Map.of("requestId",uuid(),"expectedOrderVersion",pre.path("version").asInt()),409);
        assertTrue(text(held).contains("RISK_REVIEW"));
        ok(a,"POST","/admin/risk/events/"+pevent.path("id").asText()+"/reject",Map.of("requestId",uuid(),"expectedVersion",1,"note","超過限購"),200);
        assertEquals("CANCELLED",data(ok(c,"GET","/customer/preorders/"+pid,null,200)).path("status").asText());
        assertEquals(0,(int)jdbc.queryForObject("SELECT held_quantity FROM preorder_batch WHERE id=?",Integer.class,b.path("id").asText()));
    }
}
