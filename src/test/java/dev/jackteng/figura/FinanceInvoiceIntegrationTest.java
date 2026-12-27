package dev.jackteng.figura;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
class FinanceInvoiceIntegrationTest extends FinanceIntegrationSupport {
    @org.springframework.boot.test.mock.mockito.SpyBean dev.jackteng.figura.service.MockInvoiceProvider invoiceProvider;

    @Test void providerFailureRollsBackPaymentAndRefundWithTheirBusinessLedgers() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,10,1050);var order=stockOrder(c,f,1,1050);String oid=order.path("id").asText();
        var payment=data(ok(c,"POST","/customer/orders/"+oid+"/mock-payments",Map.of("requestId",uuid(),"expectedOrderVersion",order.path("version").asInt()),200)).path("payment");
        String path="/customer/mock-payments/"+payment.path("id").asText()+"/simulate";var event=Map.of("eventId",uuid(),"outcome","SUCCESS");
        org.mockito.Mockito.doThrow(new IllegalStateException("test invoice issue failure")).when(invoiceProvider).issue(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.anyMap());
        assertEquals(500,call(c,"POST",path,event).getResponse().getStatus());
        assertEquals("PENDING_PAYMENT",stock(c,oid).path("status").asText());assertEquals(0,count("SELECT COUNT(*) FROM invoice WHERE order_id=?",oid));
        assertEquals(0,count("SELECT COUNT(*) FROM order_stock_event WHERE order_id=? AND action='CONSUME'",oid));
        org.mockito.Mockito.reset(invoiceProvider);ok(c,"POST",path,event,200);String iid=invoice(a,oid).path("id").asText();
        org.mockito.Mockito.doThrow(new IllegalStateException("test invoice void failure")).when(invoiceProvider).voidInvoice(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyString());
        var fresh=stock(c,oid);var refund=Map.of("requestId",uuid(),"expectedOrderVersion",fresh.path("version").asInt(),"note","模擬退款回滾");String refundPath="/admin/orders/"+oid+"/mock-refund";
        assertEquals(500,call(a,"POST",refundPath,refund).getResponse().getStatus());assertEquals("PAID",stock(c,oid).path("status").asText());assertEquals("ISSUED",invoice(a,oid).path("status").asText());
        assertEquals(0,count("SELECT COUNT(*) FROM mock_refund_event WHERE order_id=?",oid));assertEquals(0,count("SELECT COUNT(*) FROM order_stock_event WHERE order_id=? AND action='RETURN'",oid));
        org.mockito.Mockito.reset(invoiceProvider);ok(a,"POST",refundPath,refund,200);assertEquals("VOIDED",invoice(a,oid).path("status").asText());
    }
    @Test void profileValidationSnapshotPaymentAutoIssueOwnerIsolationAndRefundVoid() throws Exception {
        var a=admin();var c=customer();var other=customer();var f=fixture(a,10,1050);
        assertEquals(0,data(ok(c,"GET","/customer/invoice-profile",null,200)).path("version").asInt());
        var profile=new HashMap<String,Object>(Map.of("expectedVersion",0,"type","COMPANY","carrierType","NONE","taxId","24536806","companyName","模擬公司"));
        assertEquals(1,data(ok(c,"PUT","/customer/invoice-profile",profile,200)).path("version").asInt());
        assertEquals(409,call(c,"PUT","/customer/invoice-profile",profile).getResponse().getStatus());
        profile.put("expectedVersion",1);profile.put("taxId","24536807");assertEquals(400,call(c,"PUT","/customer/invoice-profile",profile).getResponse().getStatus());
        var unknown=new HashMap<>(profile);unknown.put("customerId",other.id());assertEquals(400,call(c,"PUT","/customer/invoice-profile",unknown).getResponse().getStatus());
        assertEquals(400,call(c,"PUT","/customer/invoice-profile",Map.of("expectedVersion",1,"type","PERSONAL","carrierType","MOBILE","carrierId","/abc1234")).getResponse().getStatus());
        assertEquals(400,call(c,"PUT","/customer/invoice-profile",Map.of("expectedVersion",1,"type","PERSONAL","carrierType","CITIZEN","carrierId","AB123")).getResponse().getStatus());
        assertEquals(400,call(c,"PUT","/customer/invoice-profile",Map.of("expectedVersion",1,"type","DONATION","carrierType","NONE","donationCode","12")).getResponse().getStatus());
        var order=checkout(c,f,1);String oid=order.path("id").asText();var p=pay(c,order);var i=invoice(a,oid);String iid=i.path("id").asText();
        assertTrue(i.path("mock").asBoolean());assertTrue(i.path("number").asText().matches("MK[0-9]{8}"));assertTrue(i.path("label").asText().contains("模擬"));
        assertEquals(p.path("amountTwd").asLong(),i.path("amountTwd").asLong());assertEquals(order.path("totalTwd").asLong(),i.path("amountTwd").asLong());
        assertEquals(dev.jackteng.figura.service.InvoiceRules.tax(order.path("totalTwd").asLong()),i.path("taxTwd").asLong());
        assertTrue(i.path("buyerSnapshot").toString().contains("模擬公司"));
        ok(c,"PUT","/customer/invoice-profile",Map.of("expectedVersion",1,"type","PERSONAL","carrierType","NONE"),200);
        assertTrue(invoice(a,oid).path("buyerSnapshot").toString().contains("模擬公司"),"開立後不改買受人快照");
        ok(c,"POST","/customer/mock-payments/"+p.path("id").asText()+"/simulate",Map.of("eventId",uuid(),"outcome","SUCCESS"),200);
        assertEquals(1,count("SELECT COUNT(*) FROM invoice WHERE order_id=?",oid));
        assertEquals(1,data(ok(c,"GET","/customer/invoices",null,200)).size());assertEquals(0,data(ok(other,"GET","/customer/invoices",null,200)).size());
        assertEquals(403,call(other,"GET","/customer/invoices/"+iid,null).getResponse().getStatus());
        refund(a,c,oid);assertEquals("VOIDED",invoice(a,oid).path("status").asText());assertEquals(0,count("SELECT COUNT(*) FROM invoice_allowance WHERE invoice_id=?",iid));
        assertFalse(data(ok(c,"GET","/customer/invoices",null,200)).get(0).has("voidReason"));
    }
    @Test void manualIssueReplayAllowanceLimitsVersionsAndCrossMonthRefund() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,10,1000);var o=stockOrder(c,f,1,1000);String oid=o.path("id").asText();pay(c,o);
        var in=Map.of("requestId",uuid(),"orderKind","STOCK","orderId",oid);
        var issued=data(ok(a,"POST","/admin/finance/invoices/issue",in,200));String id=issued.path("current").path("id").asText();assertEquals(1,count("SELECT COUNT(*) FROM invoice WHERE order_id=?",oid));
        assertTrue(data(ok(a,"POST","/admin/finance/invoices/issue",in,200)).path("replayed").asBoolean());
        var changed=new HashMap<String,Object>(in);changed.put("orderId",uuid());assertEquals(409,call(a,"POST","/admin/finance/invoices/issue",changed).getResponse().getStatus());
        // Only change this test's simulated invoice date to exercise the cross-month branch.
        jdbc.update("UPDATE invoice SET issued_at=DATE_SUB(CURRENT_TIMESTAMP(6),INTERVAL 2 MONTH) WHERE id=?",id);
        var allowance=Map.of("requestId",uuid(),"expectedVersion",1,"amountTwd",100,"note","模擬部分折讓");String path="/admin/finance/invoices/"+id;
        ok(a,"POST",path+"/allowances",allowance,200);assertTrue(data(ok(a,"POST",path+"/allowances",allowance,200)).path("replayed").asBoolean());
        assertEquals(409,call(a,"POST",path+"/allowances",Map.of("requestId",uuid(),"expectedVersion",1,"amountTwd",1,"note","舊版本")).getResponse().getStatus());
        assertEquals(409,call(a,"POST",path+"/allowances",Map.of("requestId",uuid(),"expectedVersion",2,"amountTwd",1000,"note","超額")).getResponse().getStatus());
        refund(a,c,oid);var invoice=invoice(a,oid);assertEquals("ISSUED",invoice.path("status").asText());assertEquals(1000,invoice.path("allowanceTwd").asLong());assertEquals(2,invoice.path("allowances").size());
        assertEquals(2,count("SELECT COUNT(*) FROM invoice_allowance WHERE invoice_id=?",id));
        assertEquals(409,call(a,"POST",path+"/void",Map.of("requestId",uuid(),"expectedVersion",invoice.path("version").asInt(),"note","已有折讓不可作廢")).getResponse().getStatus());
    }
    @Test void preorderFullIssuesImmediatelyDepositOnlyIssuesAfterBalance() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,0,3000);var full=batch(a,f,10,3000,true);
        var fullOrder=preorder(c,full,1,3000);String fullId=fullOrder.path("id").asText();payPre(c,fullId);assertEquals(3000,invoice(a,fullId).path("amountTwd").asLong());
        var now=OffsetDateTime.now(ZoneOffset.ofHours(8)).withNano(0);
        var body=new HashMap<String,Object>(Map.ofEntries(Map.entry("requestId",uuid()),Map.entry("expectedVersion",0),Map.entry("productId",f.product()),Map.entry("skuId",f.sku()),Map.entry("name","模擬訂金 "+uuid()),Map.entry("description","合成測試"),Map.entry("priceTwd",3000),Map.entry("capacity",10),Map.entry("deadlineAt",now.plusDays(1).toString()),Map.entry("arrivalFrom",now.plusDays(30).toLocalDate().toString()),Map.entry("arrivalTo",now.plusDays(40).toLocalDate().toString()),Map.entry("note","模擬測試"),Map.entry("paymentMode","DEPOSIT"),Map.entry("depositTwd",500),Map.entry("balanceDays",7)));
        var b=data(ok(a,"POST","/admin/preorders",body,201)).path("current");String bid=b.path("id").asText();
        b=data(ok(a,"POST","/admin/preorders/"+bid+"/open",Map.of("requestId",uuid(),"expectedVersion",b.path("version").asInt(),"note","開放"),201)).path("current");
        String order=preorder(c,b,1,3000).path("id").asText();payPre(c,order);assertEquals(0,count("SELECT COUNT(*) FROM invoice WHERE order_id=?",order));
        assertEquals(409,call(a,"POST","/admin/finance/invoices/issue",Map.of("requestId",uuid(),"orderKind","PREORDER","orderId",order)).getResponse().getStatus());
        var sup=data(ok(a,"GET","/admin/preorder-arrivals/"+bid,null,200)).path("supply");ok(a,"POST","/admin/preorder-arrivals/"+bid+"/receive",Map.of("requestId",uuid(),"expectedBatchVersion",sup.path("version").asInt(),"quantity",1,"note","模擬到貨"),200);
        b=data(ok(a,"GET","/admin/preorders/"+bid,null,200)).path("batch");ok(a,"POST","/admin/preorders/"+bid+"/balance-call",Map.of("requestId",uuid(),"expectedVersion",b.path("version").asInt(),"publicReason","模擬到貨付尾款","note","模擬通知"),201);
        payPre(c,order);assertEquals(3000,invoice(a,order).path("amountTwd").asLong());assertEquals(1,count("SELECT COUNT(*) FROM invoice WHERE order_id=?",order));
    }
    @Test void staffReadOnlyAndManualVoidRequirePermissionReasonAndCurrentVersion() throws Exception {
        var a=admin();var c=customer();var staff=staffClient();var f=fixture(a,5,1000);var o=stockOrder(c,f,1,1000);String oid=o.path("id").asText();pay(c,o);
        var i=invoice(a,oid);String path="/admin/finance/invoices/"+i.path("id").asText();ok(staff,"GET",path,null,200);
        assertEquals(403,call(staff,"POST","/admin/finance/invoices/issue",Map.of("requestId",uuid(),"orderKind","STOCK","orderId",oid)).getResponse().getStatus());
        var in=Map.of("requestId",uuid(),"expectedVersion",1,"note","模擬作廢");assertEquals(403,call(staff,"POST",path+"/void",in).getResponse().getStatus());
        assertEquals(400,call(a,"POST",path+"/void",Map.of("requestId",uuid(),"expectedVersion",1,"note"," ")).getResponse().getStatus());
        assertEquals(409,call(a,"POST",path+"/void",Map.of("requestId",uuid(),"expectedVersion",2,"note","舊版本")).getResponse().getStatus());
        assertEquals("VOIDED",data(ok(a,"POST",path+"/void",in,200)).path("current").path("status").asText());assertTrue(data(ok(a,"POST",path+"/void",in,200)).path("replayed").asBoolean());
    }
    @Test void checkoutFreezesBothChildrenAndOnlySavesDefaultOnRequest() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,10,1000);var g=fixture(a,0,900);var b=batch(a,g,5,900,true);
        ok(c,"PUT",f.cart(),Map.of("expectedVersion",cart(c).path("version").asInt(),"quantity",1),200);
        ok(c,"PUT","/customer/cart/preorders/"+b.path("id").asText(),Map.of("expectedVersion",cart(c).path("version").asInt(),"quantity",1),200);
        var q=data(ok(c,"GET","/customer/checkout/quote",null,200));
        var body=new HashMap<String,Object>(Map.of("requestId",uuid(),"cartVersion",q.path("cartVersion").asInt(),
                "addressId",newAddress(c),"addressVersion",1,"expectedTotalTwd",q.path("totalTwd").asLong()));
        var profile=new HashMap<String,Object>(Map.of("expectedVersion",0,"type","COMPANY","carrierType","NONE",
                "taxId","24536807","companyName","模擬訂購公司"));
        String path="/customer/checkout", prefs="/customer/invoice-profile";
        body.put("invoice",Map.of("profile",profile,"saveDefault",true));
        profile.put("ownerId",c.id());
        ok(c,"POST",path,body,400);
        profile.remove("ownerId");
        ok(c,"POST",path,body,400);
        assertEquals(0,count("SELECT COUNT(*) FROM checkout_group WHERE customer_id=?",c.id()));
        profile.put("taxId","24536806");
        profile.put("expectedVersion",1);
        ok(c,"POST",path,body,409);
        assertEquals(0,count("SELECT COUNT(*) FROM checkout_group WHERE customer_id=?",c.id()));
        profile.put("expectedVersion",0);
        body.put("expectedTotalTwd",1);
        ok(c,"POST",path,body,409);
        assertEquals(0,data(ok(c,"GET",prefs,null,200)).path("version").asInt());
        body.put("expectedTotalTwd",q.path("totalTwd").asLong());
        var result=data(ok(c,"POST",path,body,200));
        assertEquals(2,result.path("orders").size());
        assertTrue(data(ok(c,"POST",path,body,200)).path("replayed").asBoolean());
        assertEquals(1,data(ok(c,"GET",prefs,null,200)).path("version").asInt());
        body.put("invoice",Map.of("profile",profile,"saveDefault",false));
        ok(c,"POST",path,body,409);
        ok(c,"PUT",prefs,Map.of("expectedVersion",1,"type","PERSONAL","carrierType","NONE"),200);
        for(String shipment:jdbc.queryForList("SELECT id FROM shipment WHERE group_id=?",String.class,result.path("groupId").asText())) {
            var detail=data(ok(a,"GET","/admin/shipments/"+shipment,null,200)).toString();
            assertFalse(detail.contains("_checkoutBuyer")||detail.contains("24536806"));
        }
        for(var order:result.path("orders")){
            String id=order.path("id").asText();
            if(order.path("kind").asText().equals("STOCK"))pay(c,stock(c,id));else payPre(c,id);
            assertEquals("模擬訂購公司",invoice(a,id).path("buyerSnapshot").path("companyName").asText());
        }
        var direct=Map.of("productId",f.product(),"skuId",f.sku(),"quantity",1);
        var single=Map.of("requestId",uuid(),"direct",direct,"addressId",body.get("addressId"),"addressVersion",1,
                "expectedTotalTwd",1120,"invoice",Map.of("profile",Map.of("expectedVersion",0,"type","DONATION","carrierType","NONE","donationCode","12345"),"saveDefault",false));
        var oid=data(ok(c,"POST",path,single,200)).path("orders").get(0).path("id").asText();
        pay(c,stock(c,oid));
        assertEquals("12345",invoice(a,oid).path("buyerSnapshot").path("donationCode").asText());
        assertEquals("PERSONAL",data(ok(c,"GET",prefs,null,200)).path("type").asText());
        assertEquals(2,data(ok(c,"GET",prefs,null,200)).path("version").asInt());
    }
}
