package dev.jackteng.figura;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jackteng.figura.dto.CustomerPayloads;
import dev.jackteng.figura.service.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.mock.web.MockMultipartFile;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Opt-in isolated MySQL/Redis only. Image method additionally requires the existing isolated image bucket opt-in. */
@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
@SpringBootTest(properties={"shop.reviews.enabled=true","shop.recommendations.job-enabled=false",
    "shop.promotions.enabled=true","shop.loyalty.enabled=true","shop.payments.mock-enabled=true",
    "shop.payments.mock-secret=finance-integration-only-webhook-secret-2026","shop.fulfillment.mock-enabled=true",
    "shop.refunds.mock-enabled=true","shop.returns.mock-enabled=true","shop.orders.expiry-delay-ms=600000"})
class ReviewCommerceIntegrationTest extends FinanceIntegrationSupport {
    @Autowired ReviewService reviews;
    @Autowired RecommendationService recommendations;
    @Autowired CustomerSessionService customerSessions;
    @Autowired ImageObjectStore store;
    @Autowired dev.jackteng.figura.mapper.ImageMapper imageMapper;
    @org.springframework.beans.factory.annotation.Value("${shop.images.endpoint:}") String testEndpoint;
    @SpyBean dev.jackteng.figura.mapper.FulfillmentMapper authorization;
    private final Set<String> ownKeys=new HashSet<>();
    @AfterEach void reviewCleanup() {reset(authorization);for(String key:ownKeys){store.delete(key);} }
    private Map<String,Object> command(int version) {return Map.of("requestId",uuid(),"expectedVersion",version);}
    private Map<String,Object> write(int version) {return new HashMap<>(Map.of("requestId",uuid(),"expectedVersion",version,"rating",5,"title","購買心得","body","這是本人已購買商品的合成評價內容。"));}
    private JsonNode write(Client c,Fixture f,int version) throws Exception {return data(ok(c,"PUT","/customer/reviews/products/"+f.product(),write(version),200));}
    private JsonNode review(String id) {return json.valueToTree(jdbc.queryForMap("SELECT * FROM product_review WHERE id=?",id));}
    private int version(String id) {return (int)count("SELECT version FROM product_review WHERE id=?",id);}
    private void shipped(Client a,Client c,Fixture f) throws Exception {
        var order=stockOrder(c,f,1,1280);pay(c,order);order=stock(c,order.path("id").asText());
        ok(a,"POST","/admin/orders/"+order.path("id").asText()+"/mock-shipment",Map.of("requestId",uuid(),"expectedOrderVersion",order.path("version").asInt(),"note","合成測試出貨"),200);
    }
    private JsonNode approve(Client a,String id) throws Exception {return data(ok(a,"POST","/admin/reviews/"+id+"/moderation",Map.of("requestId",uuid(),"expectedVersion",version(id),"status","APPROVED"),200));}
    private JsonNode visible(Fixture f) throws Exception {return data(ok(null,"GET","/catalog/products/"+f.product()+"/reviews",null,200));}
    private String master(Client a,String kind) throws Exception {return data(ok(a,"POST","/admin/masters/"+kind,Map.of("name","Review integration "+uuid(),"description","合成主檔","enabled",true,"expectedVersion",0,"requestId",uuid(),"note","合成測試"),201)).path("current").path("id").asText();}

    @Test void eligibilityUsesOwnShippedStockOrPreorderAndRejectsRefundedAndConcept() throws Exception {
        var a=admin();var c=customer();var stranger=customer();var f=fixture(a,4);
        ok(c,"PUT","/customer/reviews/products/"+f.product(),write(0),409);
        var order=stockOrder(c,f,1,1280);pay(c,order);
        ok(c,"PUT","/customer/reviews/products/"+f.product(),write(0),409);
        order=stock(c,order.path("id").asText());ok(a,"POST","/admin/orders/"+order.path("id").asText()+"/mock-shipment",Map.of("requestId",uuid(),"expectedOrderVersion",order.path("version").asInt(),"note","合成出貨"),200);
        assertEquals("PENDING",write(c,f,0).path("status").asText());ok(stranger,"PUT","/customer/reviews/products/"+f.product(),write(0),409);
        var refunded=fixture(a,3);var ro=stockOrder(c,refunded,1,1280);pay(c,ro);refund(a,c,ro.path("id").asText());ok(c,"PUT","/customer/reviews/products/"+refunded.product(),write(0),409);
        var returned=fixture(a,3);ro=stockOrder(c,returned,1,1280);pay(c,ro);String returnedId=ro.path("id").asText();
        ok(a,"POST","/admin/orders/"+returnedId+"/mock-shipment",Map.of("requestId",uuid(),"expectedOrderVersion",stock(c,returnedId).path("version").asInt(),"note","合成退貨出貨"),200);
        ok(c,"POST","/customer/orders/"+returnedId+"/mock-return",Map.of("requestId",uuid(),"expectedOrderVersion",stock(c,returnedId).path("version").asInt(),"reason","合成退貨"),200);
        ok(a,"POST","/admin/orders/"+returnedId+"/mock-return-receipt",Map.of("requestId",uuid(),"expectedOrderVersion",stock(c,returnedId).path("version").asInt(),"note","合成驗收","disposition","RESTOCK"),200);
        ok(a,"POST","/admin/orders/"+returnedId+"/mock-return-refund",Map.of("requestId",uuid(),"expectedOrderVersion",stock(c,returnedId).path("version").asInt(),"note","合成退款"),200);
        assertEquals("SHIPPED",stock(c,returnedId).path("fulfillment").path("status").asText());ok(c,"PUT","/customer/reviews/products/"+returned.product(),write(0),409);
        var ai=fixture(a,3);jdbc.update("UPDATE catalog_product SET content_origin='AI_CONCEPT' WHERE id=?",ai.product());
        assertTrue(text(ok(c,"PUT","/customer/reviews/products/"+ai.product(),write(0),409)).contains("概念展示商品不開放評價"));
    }
    @Test void shippedPreorderQualifiesWithoutAnyStockOrder() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,0);var b=batch(a,f,5,1280,true);var o=preorder(c,b,1,1280);String id=o.path("id").asText(),batch=b.path("id").asText();payPre(c,id);
        ok(c,"PUT","/customer/reviews/products/"+f.product(),write(0),409);
        int bv=(int)count("SELECT version FROM preorder_batch WHERE id=?",batch);
        ok(a,"POST","/admin/preorder-arrivals/"+batch+"/receive",Map.of("requestId",uuid(),"expectedBatchVersion",bv,"quantity",1,"note","合成到貨"),200);
        ok(a,"POST","/admin/preorder-orders/"+id+"/allocate",Map.of("requestId",uuid(),"expectedBatchVersion",bv+1,"expectedOrderVersion",count("SELECT version FROM preorder_order WHERE id=?",id),"note","合成分配"),200);
        ok(a,"POST","/admin/preorder-orders/"+id+"/mock-ship",Map.of("requestId",uuid(),"expectedOrderVersion",count("SELECT version FROM preorder_order WHERE id=?",id),"note","合成出貨"),200);
        assertEquals("PENDING",write(c,f,0).path("status").asText());
    }
    @Test void moderationVisibilityEditRemoderationTombstoneReplayAndSafeProjection() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,3);shipped(a,c,f);jdbc.update("UPDATE customer SET display_name='王小明測試' WHERE id=?",c.id());
        var input=write(0);var created=data(ok(c,"PUT","/customer/reviews/products/"+f.product(),input,200));String id=created.path("id").asText();
        assertTrue(data(ok(c,"PUT","/customer/reviews/products/"+f.product(),input,200)).path("replayed").asBoolean());assertEquals(0,visible(f).size());
        approve(a,id);assertEquals(version(id),data(ok(c,"PUT","/customer/reviews/products/"+f.product(),input,200)).path("version").asInt());
        ok(customer(),"DELETE","/customer/reviews/"+id,command(version(id)),404);
        var pub=visible(f).get(0);assertEquals("王***",pub.path("displayName").asText());assertTrue(pub.path("purchased").asBoolean());
        for(String key:List.of("customerId","customer_id","email","orderId","replyBy","reply_by"))assertFalse(pub.has(key));
        var summary=data(ok(null,"GET","/catalog/products/"+f.product(),null,200)).path("ratingSummary");assertEquals(1,summary.path("total").asInt());assertEquals("5.0",summary.path("average").asText());
        var reply=Map.of("requestId",uuid(),"expectedVersion",version(id),"body","謝謝您的評價");
        ok(a,"PUT","/admin/reviews/"+id+"/reply",reply,200);pub=visible(f).get(0);assertEquals("商家回覆",pub.path("replyLabel").asText());assertFalse(pub.toString().contains("shop_admin"));
        ok(a,"PUT","/admin/reviews/"+id+"/reply",reply,200);
        ok(c,"PUT","/customer/reviews/products/"+f.product(),write(0),409);write(c,f,version(id));assertEquals(0,visible(f).size());
        approve(a,id);jdbc.update("UPDATE product_review SET is_demo=TRUE WHERE id=?",id);assertEquals("示範評價（虛構）",visible(f).get(0).path("demoLabel").asText());
        var del=command(version(id));ok(c,"DELETE","/customer/reviews/"+id,del,200);ok(c,"DELETE","/customer/reviews/"+id,del,200);
        assertEquals("",review(id).path("body").asText());assertEquals("DELETED",review(id).path("status").asText());assertEquals(0,visible(f).size());
        ok(c,"PUT","/customer/reviews/products/"+f.product(),write(version(id)),409);assertEquals(1,count("SELECT COUNT(*) FROM product_review WHERE product_id=? AND customer_id=?",f.product(),c.id()));
        assertEquals("DELETED",data(ok(c,"PUT","/customer/reviews/products/"+f.product(),input,200)).path("status").asText());
    }
    @Test void votesRejectSelfDeduplicateWithdrawAndRejectStaleVersions() throws Exception {
        var a=admin();var c=customer();var other=customer();var f=fixture(a,3);shipped(a,c,f);String id=write(c,f,0).path("id").asText();approve(a,id);
        ok(c,"PUT","/customer/reviews/"+id+"/vote",Map.of("requestId",uuid(),"expectedVersion",version(id),"helpful",true),409);
        int v=version(id);var vote=Map.of("requestId",uuid(),"expectedVersion",v,"helpful",true);ok(other,"PUT","/customer/reviews/"+id+"/vote",vote,200);ok(other,"PUT","/customer/reviews/"+id+"/vote",vote,200);
        ok(other,"PUT","/customer/reviews/"+id+"/vote",Map.of("requestId",uuid(),"expectedVersion",v,"helpful",true),409);
        ok(other,"PUT","/customer/reviews/"+id+"/vote",Map.of("requestId",uuid(),"expectedVersion",version(id),"helpful",true),200);
        assertEquals(1,count("SELECT helpful_count FROM product_review WHERE id=?",id));assertEquals(1,count("SELECT COUNT(*) FROM review_vote WHERE review_id=?",id));
        ok(other,"PUT","/customer/reviews/"+id+"/vote",Map.of("requestId",uuid(),"expectedVersion",version(id),"helpful",false),200);assertEquals(0,count("SELECT helpful_count FROM product_review WHERE id=?",id));
    }
    @Test void reportsOnADeletedReviewRemainHandleable() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,3);shipped(a,c,f);String id=write(c,f,0).path("id").asText();approve(a,id);
        ok(customer(),"POST","/customer/reviews/"+id+"/reports",Map.of("requestId",uuid(),"expectedVersion",version(id),"reason","SPAM","note","合成檢舉"),200);
        ok(c,"DELETE","/customer/reviews/"+id,command(version(id)),200);assertEquals("DELETED",review(id).path("status").asText());
        String report=jdbc.queryForObject("SELECT id FROM review_report WHERE review_id=?",String.class,id);
        ok(a,"POST","/admin/reviews/"+id+"/reports/"+report+"/handle",Map.of("requestId",uuid(),"expectedVersion",version(id),"action","DISMISS"),200);
        assertEquals("DELETED",review(id).path("status").asText());assertEquals(0,count("SELECT report_open_count FROM product_review WHERE id=?",id));
        ok(a,"POST","/admin/reviews/"+id+"/moderation",Map.of("requestId",uuid(),"expectedVersion",version(id),"status","APPROVED"),409);
    }
    @Test void threeOpenReportsRemoderateAndStaffCanDismissOrHideWithGlobalReplay() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,3);shipped(a,c,f);String id=write(c,f,0).path("id").asText();approve(a,id);
        var reporters=List.of(customer(),customer(),customer());
        for(var reporter:reporters) {
            var input=Map.of("requestId",uuid(),"expectedVersion",version(id),"reason","SPAM","note","合成檢舉");
            ok(reporter,"POST","/customer/reviews/"+id+"/reports",input,200);ok(reporter,"POST","/customer/reviews/"+id+"/reports",input,200);
            if(!reporter.equals(reporters.get(2)))ok(reporter,"POST","/customer/reviews/"+id+"/reports",Map.of("requestId",uuid(),"expectedVersion",version(id),"reason","SPAM","note","再次檢舉"),409);
        }
        assertEquals("PENDING",review(id).path("status").asText());assertEquals(0,visible(f).size());assertEquals(3,count("SELECT report_open_count FROM product_review WHERE id=?",id));
        var reports=jdbc.queryForList("SELECT id FROM review_report WHERE review_id=? ORDER BY id",String.class,id);
        var dismiss=Map.of("requestId",uuid(),"expectedVersion",version(id),"action","DISMISS");
        ok(a,"POST","/admin/reviews/"+id+"/reports/"+reports.get(0)+"/handle",dismiss,200);ok(a,"POST","/admin/reviews/"+id+"/reports/"+reports.get(0)+"/handle",dismiss,200);
        ok(a,"POST","/admin/reviews/"+id+"/reports/"+reports.get(1)+"/handle",Map.of("requestId",dismiss.get("requestId"),"expectedVersion",version(id),"action","HIDE"),409);
        approve(a,id);assertEquals(1,visible(f).size());
        ok(a,"POST","/admin/reviews/"+id+"/reports/"+reports.get(1)+"/handle",Map.of("requestId",uuid(),"expectedVersion",version(id),"action","HIDE"),200);
        assertEquals("HIDDEN",review(id).path("status").asText());assertEquals(0,visible(f).size());assertEquals(1,count("SELECT report_open_count FROM product_review WHERE id=?",id));
    }
    @Test void staffReadOnlyPermissionsLiveRevocationAndUnknownFields() throws Exception {
        var a=admin();var staff=staffClient();var c=customer();var f=fixture(a,3);shipped(a,c,f);String id=write(c,f,0).path("id").asText();
        ok(staff,"GET","/admin/reviews",null,200);ok(staff,"GET","/admin/review-reports",null,200);
        ok(staff,"GET","/admin/reviews/"+id,null,200);
        ok(staff,"POST","/admin/reviews/"+id+"/moderation",Map.of("requestId",uuid(),"expectedVersion",version(id),"status","APPROVED"),403);
        ok(staff,"PUT","/admin/reviews/"+id+"/reply",Map.of("requestId",uuid(),"expectedVersion",version(id),"body","合成回覆"),403);
        ok(staff,"POST","/admin/reviews/"+id+"/reports/"+uuid()+"/handle",Map.of("requestId",uuid(),"expectedVersion",version(id),"action","DISMISS"),403);
        doReturn(List.of()).when(authorization).lockPermission(Integer.parseInt(a.id()),"reviews.moderate");
        try {ok(a,"POST","/admin/reviews/"+id+"/moderation",Map.of("requestId",uuid(),"expectedVersion",version(id),"status","APPROVED"),403);}finally{reset(authorization);}
        var bad=write(version(id));bad.put("customerId",c.id());ok(c,"PUT","/customer/reviews/products/"+f.product(),bad,400);
        assertEquals(0,count("SELECT COUNT(*) FROM review_audit WHERE review_id=?",id));
    }
    @Test void browsingDeduplicatesCapsClearsAndPersonalizationOffStopsRecording() throws Exception {
        var a=admin();var c=customer();var fs=new ArrayList<Fixture>();for(int i=0;i<51;i++){var f=fixture(a,1);fs.add(f);ok(c,"POST","/customer/browsing/"+f.product(),null,200);}
        assertEquals(50,count("SELECT COUNT(*) FROM customer_browsing WHERE customer_id=?",c.id()));
        var last=fs.get(50);
        // Detail GETs are read-only: neither the public nor the customer detail records a view.
        ok(c,"GET","/catalog/products/"+fs.get(0).product(),null,200);ok(c,"GET","/customer/catalog/products/"+fs.get(0).product(),null,200);
        assertEquals(0,count("SELECT COUNT(*) FROM customer_browsing WHERE customer_id=? AND product_id=?",c.id(),fs.get(0).product()));
        ok(c,"POST","/customer/browsing/"+last.product(),null,200);assertEquals(50,data(ok(c,"GET","/customer/browsing",null,200)).size());
        assertEquals(0,data(ok(customer(),"GET","/customer/browsing",null,200)).size());
        ok(c,"DELETE","/customer/browsing",null,200);assertEquals(0,count("SELECT COUNT(*) FROM customer_browsing WHERE customer_id=?",c.id()));
        ok(c,"PUT","/customer/personalization",Map.of("enabled",false),200);
        ok(c,"POST","/customer/browsing/"+last.product(),null,200);assertEquals(0,count("SELECT COUNT(*) FROM customer_browsing WHERE customer_id=?",c.id()));
        ok(c,"PUT","/customer/personalization",Map.of("enabled",true),200);ok(c,"POST","/customer/browsing/"+last.product(),null,200);assertEquals(1,count("SELECT COUNT(*) FROM customer_browsing WHERE customer_id=?",c.id()));
    }
    @Test void calendarJsonIcsAndPrivateIcsContainOnlyOwnersPreordersAndNoPii() throws Exception {
        var a=admin();var c=customer();var other=customer();var exact=fixture(a,0);var month=fixture(a,0);var hidden=fixture(a,0);
        var today=LocalDate.now(ZoneId.of("Asia/Taipei"));String from=YearMonth.from(today).toString();
        jdbc.update("UPDATE catalog_product SET release_date=?,content_origin='AI_CONCEPT' WHERE id=?",today,exact.product());
        jdbc.update("UPDATE catalog_product SET release_month=? WHERE id=?",from,month.product());jdbc.update("UPDATE catalog_product SET release_date=?,status='DRAFT' WHERE id=?",today,hidden.product());
        var b=batch(a,exact,10,1280,true);var own=preorder(c,b,1,1280);var notOwn=preorder(other,b,1,1280);
        var events=data(ok(null,"GET","/catalog/calendar?from="+from+"&months=3",null,200));assertTrue(events.toString().contains("概念展示"));assertFalse(events.toString().contains(hidden.product()));
        boolean monthFound=false;for(var event:events)if(event.path("id").asText().equals(month.product())){monthFound=true;assertTrue(event.path("monthOnly").asBoolean());assertTrue(event.path("start").isNull());assertEquals(from,event.path("month").asText());}assertTrue(monthFound);
        var pub=ok(null,"GET","/catalog/calendar.ics?from="+from+"&months=3",null,200);assertTrue(pub.getResponse().getContentType().startsWith("text/calendar"));assertTrue(text(pub).contains("BEGIN:VCALENDAR\r\n"));
        var privateIcs=ok(c,"GET","/customer/calendar.ics?from="+from+"&months=3",null,200);assertEquals("private, no-store",privateIcs.getResponse().getHeader("Cache-Control"));String out=text(privateIcs).replace("\r\n ","");
        assertTrue(out.contains("MY_PREORDER_ARRIVAL-"+own.path("id").asText()+"@figura"));assertFalse(out.contains(notOwn.path("id").asText()));assertFalse(text(pub).contains(own.path("id").asText()));
        assertFalse(out.contains(c.id()));assertFalse(out.contains("合成收件人"));assertFalse(out.contains("0912345678"));
        ok(null,"GET","/customer/calendar.ics",null,401);ok(null,"GET","/catalog/calendar?months=7",null,400);
    }
    @Test void mobileBearerMatchesCookieForDetailBrowsingReviewsAndCalendar() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,3);shipped(a,c,f);String email=jdbc.queryForObject("SELECT email FROM customer WHERE id=?",String.class,c.id()),device=uuid();
        var tokens=customerSessions.mobileLogin(new CustomerPayloads.Login(email,"test-shop-password-2026",device,false));sessions.add("shop:customer:mobile:session:"+c.id()+":"+device);
        String path="/api/mobile/customer/reviews/products/"+f.product();var r=mvc.perform(put("/figura"+path).contextPath("/figura").servletPath(path).header("Authorization","Bearer "+tokens.accessToken()).contentType("application/json").content(json.writeValueAsBytes(write(0)))).andReturn();assertEquals(200,r.getResponse().getStatus(),text(r));
        for(String suffix:List.of("/calendar.ics","/browsing","/reviews","/catalog/products/"+f.product())) {
            path="/api/mobile/customer"+suffix;r=mvc.perform(get("/figura"+path).contextPath("/figura").servletPath(path).header("Authorization","Bearer "+tokens.accessToken())).andReturn();assertEquals(200,r.getResponse().getStatus(),suffix+text(r));
        }
    }
    @Test void privateCalendarIncludesOnlyOwnersOutstandingBalanceDeadlines() throws Exception {
        var a=admin();var c=customer();var other=customer();var f=fixture(a,0);var t=OffsetDateTime.now(ZoneOffset.ofHours(8)).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var body=Map.ofEntries(Map.entry("productId",f.product()),Map.entry("skuId",f.sku()),Map.entry("name","合成訂金批次"),Map.entry("description","合成"),Map.entry("priceTwd",1280),Map.entry("capacity",10),
                Map.entry("deadlineAt",t.plusDays(1).toString()),Map.entry("arrivalFrom",t.plusDays(30).toLocalDate().toString()),Map.entry("arrivalTo",t.plusDays(40).toLocalDate().toString()),
                Map.entry("expectedVersion",0),Map.entry("requestId",uuid()),Map.entry("note","合成批次"),Map.entry("paymentMode","DEPOSIT"),Map.entry("depositTwd",300),Map.entry("balanceDays",7));
        var b=data(ok(a,"POST","/admin/preorders",body,201)).path("current");String batch=b.path("id").asText();
        b=data(ok(a,"POST","/admin/preorders/"+batch+"/open",Map.of("requestId",uuid(),"expectedVersion",b.path("version").asInt(),"note","合成開放"),201)).path("current");
        var own=preorder(c,b,1,1280);var foreign=preorder(other,b,1,1280);payPre(c,own.path("id").asText());payPre(other,foreign.path("id").asText());
        ok(a,"POST","/admin/preorder-arrivals/"+batch+"/receive",Map.of("requestId",uuid(),"expectedBatchVersion",count("SELECT version FROM preorder_batch WHERE id=?",batch),"quantity",2,"note","合成到貨"),200);
        ok(a,"POST","/admin/preorders/"+batch+"/balance-call",Map.of("requestId",uuid(),"expectedVersion",count("SELECT version FROM preorder_batch WHERE id=?",batch),"publicReason","合成尾款通知","note","合成"),201);
        String out=text(ok(c,"GET","/customer/calendar.ics?months=3",null,200)).replace("\r\n ","");
        assertTrue(out.contains("BALANCE_DEADLINE-"+own.path("id").asText()+"@figura"));assertFalse(out.contains(foreign.path("id").asText()));
    }
    @Test void recommendationsProvideReasonsFilterUnavailableAndAffinityCountsPaidGroups() throws Exception {
        var a=admin();var c=customer();var base=fixture(a,4);var paired=fixture(a,4);var soldOut=fixture(a,0);
        var sameWork=fixture(a,2);var sameBrand=fixture(a,2);var sameCategory=fixture(a,2);
        String brand1=master(a,"BRAND"),brand2=master(a,"BRAND"),category1=master(a,"CATEGORY"),category2=master(a,"CATEGORY"),work=master(a,"WORK");
        jdbc.update("UPDATE catalog_product SET brand_id=?,category_id=?,work_id=? WHERE id=?",brand1,category1,work,base.product());
        jdbc.update("UPDATE catalog_product SET brand_id=?,category_id=?,work_id=? WHERE id=?",brand2,category2,work,sameWork.product());
        jdbc.update("UPDATE catalog_product SET brand_id=?,category_id=?,work_id=NULL WHERE id=?",brand1,category2,sameBrand.product());
        jdbc.update("UPDATE catalog_product SET brand_id=?,category_id=?,work_id=NULL WHERE id=?",brand2,category1,sameCategory.product());
        jdbc.update("UPDATE catalog_product SET brand_id=?,category_id=?,work_id=NULL WHERE id=?",brand2,category2,paired.product());
        jdbc.update("UPDATE catalog_product SET brand_id=?,category_id=? WHERE id=?",brand1,category1,soldOut.product());
        String firstOrder=null;
        for(int i=0;i<2;i++) {
            ok(c,"PUT",base.cart(),Map.of("expectedVersion",cart(c).path("version").asInt(),"quantity",1),200);
            ok(c,"PUT",paired.cart(),Map.of("expectedVersion",cart(c).path("version").asInt(),"quantity",1),200);
            var quote=data(ok(c,"GET","/customer/checkout/quote",null,200));var group=data(ok(c,"POST","/customer/checkout",Map.of("requestId",uuid(),"cartVersion",quote.path("cartVersion").asInt(),"addressId",newAddress(c),"addressVersion",1,"expectedTotalTwd",quote.path("totalTwd").asLong()),200));
            for(var o:group.path("orders")){pay(c,stock(c,o.path("id").asText()));if(firstOrder==null)firstOrder=o.path("id").asText();}
        }
        recommendations.compute(base.product());assertEquals(2,count("SELECT score FROM product_affinity WHERE product_id=? AND other_id=?",base.product(),paired.product()));
        var result=data(ok(null,"GET","/catalog/products/"+base.product()+"/recommendations",null,200));assertTrue(result.size()<=12);
        for(var item:result){assertTrue(Set.of("SAME_WORK","SAME_BRAND","SAME_CATEGORY","BOUGHT_TOGETHER").contains(item.path("reason").asText()));assertNotEquals(base.product(),item.path("productId").asText());assertNotEquals(soldOut.product(),item.path("productId").asText());}
        var reasons=new HashMap<String,String>();for(var item:result)reasons.put(item.path("productId").asText(),item.path("reason").asText());
        assertEquals("SAME_WORK",reasons.get(sameWork.product()));assertEquals("SAME_BRAND",reasons.get(sameBrand.product()));assertEquals("SAME_CATEGORY",reasons.get(sameCategory.product()));assertEquals("BOUGHT_TOGETHER",reasons.get(paired.product()));
        ok(null,"GET","/catalog/home-sections",null,200);refund(a,c,firstOrder);recommendations.compute(base.product());
        assertEquals(0,count("SELECT COUNT(*) FROM product_affinity WHERE product_id=? AND other_id=?",base.product(),paired.product()));
    }
    @Test @EnabledIfEnvironmentVariable(named="SHOP_IMAGES_INTEGRATION",matches="true")
    void imagesUseDecodedBytesPrivateStorageMaxThreeAndCleanupReferences() throws Exception {
        assertTrue(testEndpoint.startsWith("http://127.0.0.1:")||testEndpoint.startsWith("http://localhost:"),"Image integration requires the isolated loopback object store");
        var a=admin();var c=customer();var f=fixture(a,3);shipped(a,c,f);String id=write(c,f,0).path("id").asText();
        var image=new java.awt.image.BufferedImage(8,6,java.awt.image.BufferedImage.TYPE_INT_ARGB);var output=new java.io.ByteArrayOutputStream();javax.imageio.ImageIO.write(image,"png",output);byte[] png=output.toByteArray();
        for(int i=0;i<3;i++) {
            String path="/api/customer/reviews/"+id+"/images";var input=command(version(id));
            var r=mvc.perform(multipart("/figura"+path).file(new MockMultipartFile("file","../../untrusted.exe","image/png",png)).file(new MockMultipartFile("command","","application/json",json.writeValueAsBytes(input)))
                    .header("Content-Length",png.length+json.writeValueAsBytes(input).length+1024).contextPath("/figura").servletPath(path).cookie(c.cookies().toArray(jakarta.servlet.http.Cookie[]::new)).header("X-XSRF-TOKEN",c.csrf())).andReturn();assertEquals(200,r.getResponse().getStatus(),text(r));
        }
        var keys=jdbc.queryForList("SELECT object_key FROM product_review_image WHERE review_id=?",String.class,id);ownKeys.addAll(keys);assertEquals(3,keys.size());for(String key:keys){assertEquals(1,imageMapper.referenced(key));assertFalse(key.contains("untrusted"));}
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->reviews.upload(c.id(),id,new dev.jackteng.figura.dto.ReviewPayloads.Command(uuid(),version(id)),new MockMultipartFile("file","x.png","image/png",png)));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->reviews.upload(c.id(),id,new dev.jackteng.figura.dto.ReviewPayloads.Command(uuid(),version(id)),new MockMultipartFile("file","x.png","image/png","bad".getBytes(StandardCharsets.UTF_8))));
        ok(null,"GET","/catalog/reviews/"+id+"/images/0",null,404);ok(c,"GET","/customer/reviews/"+id+"/images/0",null,200);
        ok(customer(),"GET","/customer/reviews/"+id+"/images/0",null,404);ok(a,"GET","/admin/reviews/"+id+"/images/0",null,200);
        approve(a,id);ok(null,"GET","/catalog/reviews/"+id+"/images/0",null,200);
        ok(c,"DELETE","/customer/reviews/"+id,command(version(id)),200);assertEquals(0,count("SELECT COUNT(*) FROM product_review_image WHERE review_id=?",id));
        for(String key:keys){assertEquals(0,imageMapper.referenced(key));assertEquals(1,count("SELECT COUNT(*) FROM product_image_cleanup WHERE object_key=?",key));}
    }
}
