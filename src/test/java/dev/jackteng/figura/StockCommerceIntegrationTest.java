package dev.jackteng.figura;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jackteng.figura.dto.StockPayloads;
import dev.jackteng.figura.pojo.CustomUserDetails;
import dev.jackteng.figura.service.PurchasingService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/** Opt-in only. Uses only synthetic fixtures in the isolated ShopIntegrationSupport database. */
@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
@org.springframework.test.context.TestPropertySource(properties={"shop.returns.mock-enabled=true","shop.stock.enabled=true"})
class StockCommerceIntegrationTest extends FinanceIntegrationSupport {
    @Autowired PurchasingService purchasing;
    private final List<Integer> fixtureActors=new ArrayList<>();
    private static final String INV="/admin/inventory",PO="/admin/purchasing";

    @Override protected MvcResult ok(Client c,String method,String path,Object body,int status) throws Exception {
        var result=super.ok(c,method,path,body,status);invariants();return result;
    }
    private void invariants() {
        for(String product:products)for(String sku:jdbc.queryForList("SELECT s.id FROM catalog_sku s JOIN sku_cost c ON c.sku_id=s.id WHERE s.product_id=?",String.class,product)) {
            assertEquals(count("SELECT quantity FROM sku_inventory WHERE sku_id=?",sku),count("SELECT COALESCE(SUM(b.on_hand),0) FROM stock_balance b JOIN stock_warehouse w ON w.id=b.warehouse_id WHERE b.sku_id=? AND w.type='SELLABLE'",sku),sku);
            assertEquals(0,count("SELECT COUNT(*) FROM sku_inventory WHERE sku_id=? AND quantity<reserved",sku));
            assertEquals(count("SELECT basis_qty FROM sku_cost WHERE sku_id=?",sku),count("SELECT COALESCE(SUM(b.on_hand),0) FROM stock_balance b JOIN stock_warehouse w ON w.id=b.warehouse_id WHERE b.sku_id=? AND w.type<>'SCRAP'",sku));
        }
    }
    private int version(String sku) {return (int)count("SELECT version FROM sku_inventory WHERE sku_id=?",sku);}
    private JsonNode init(Client a,Fixture f) throws Exception {return data(ok(a,"POST",INV+"/initializations",Map.of("requestId",uuid(),"skuId",f.sku(),"expectedVersion",version(f.sku()),"note","合成初始化"),200)).path("current");}
    private String warehouse(Client a,String type) throws Exception {
        return data(ok(a,"POST",INV+"/warehouses",Map.of("requestId",uuid(),"expectedVersion",0,"code","T-"+uuid().substring(0,20).toUpperCase(),"name","合成倉庫","type",type,"enabled",true),200)).path("current").path("id").asText();
    }
    private String standard(String code) {return jdbc.queryForObject("SELECT id FROM stock_warehouse WHERE code=?",String.class,code);}
    private Map<String,Object> position(String warehouse) {return Map.of("warehouseId",warehouse);}
    private Map<String,Object> move(Fixture f,String from,String to,int qty) {return new HashMap<>(Map.of("requestId",uuid(),"skuId",f.sku(),"expectedVersion",version(f.sku()),"from",position(from),"to",position(to),"qty",qty,"note","合成測試異動"));}
    private long quantity(Fixture f) {return count("SELECT quantity FROM sku_inventory WHERE sku_id=?",f.sku());}
    private long balance(String sku,String warehouse) {return count("SELECT COALESCE(SUM(on_hand),0) FROM stock_balance WHERE sku_id=? AND warehouse_id=?",sku,warehouse);}
    private String supplier(Client a) throws Exception {
        return data(ok(a,"POST",PO+"/suppliers",Map.of("requestId",uuid(),"expectedVersion",0,"code","S-"+uuid().substring(0,20).toUpperCase(),"name","合成供應商","leadDays",3,"enabled",true),200)).path("current").path("id").asText();
    }
    /** Non-login synthetic principal, no usable password; retains an inactive audit tombstone. */
    private CustomUserDetails creator() {
        String name="p3_fixture_"+uuid().replace("-","");
        jdbc.update("INSERT INTO user(username,password,is_stop) VALUES(?,'!NO_LOGIN_TEST_FIXTURE!','F')",name);
        int id=jdbc.queryForObject("SELECT id FROM user WHERE username=?",Integer.class,name);fixtureActors.add(id);
        jdbc.update("INSERT INTO user_role(user_id,role_id) VALUES(?,1)",id);return new CustomUserDetails(name,id,List.of());
    }
    @AfterEach void retainOnlyInactiveFixtureActors() {for(int id:fixtureActors) {jdbc.update("UPDATE user SET is_stop='T',auth_version=auth_version+1 WHERE id=?",id);jdbc.update("DELETE FROM user_role WHERE user_id=?",id);}}
    private JsonNode po(Client a,String supplier,List<StockPayloads.PoLine> lines) throws Exception {
        // Create through the actual service with a distinct, live-authorized fixture staff principal.
        var result=purchasing.po(null,new StockPayloads.Po(uuid(),0,supplier,LocalDate.now().plusDays(7),lines,"合成採購"),creator());
        var r=json.valueToTree(result.current());return data(ok(a,"GET",PO+"/orders/"+r.path("id").asText(),null,200));
    }
    private JsonNode command(Client a,JsonNode po,String action) throws Exception {return data(ok(a,"POST",PO+"/orders/"+po.path("id").asText()+"/"+action,Map.of("requestId",uuid(),"expectedVersion",po.path("version").asInt(),"note","合成 "+action),200)).path("current");}
    private JsonNode approved(Client a,Fixture f,int qty,long cost) throws Exception {
        var po=po(a,supplier(a),List.of(new StockPayloads.PoLine(f.sku(),qty,cost,null)));return command(a,command(a,po,"submit"),"approve");
    }
    private Map<String,Object> receipt(JsonNode po,String warehouse,int accepted,int defective,int shortQty) {
        return Map.of("requestId",uuid(),"poId",po.path("id").asText(),"expectedVersion",po.path("version").asInt(),"warehouseId",warehouse,"note","合成分批收貨",
            "lines",List.of(Map.of("poLineId",po.path("lines").get(0).path("id").asText(),"accepted",accepted,"defective",defective,"shortQty",shortQty)));
    }
    private JsonNode take(Client a,Fixture f,String warehouse) throws Exception {
        return data(ok(a,"POST",INV+"/stocktakes",Map.of("requestId",uuid(),"warehouseId",warehouse,"lines",List.of(Map.of("skuId",f.sku()))),200)).path("current");
    }
    private JsonNode countTake(Client a,JsonNode take,int qty) throws Exception {
        String id=take.path("id").asText();var t=data(ok(a,"PUT",INV+"/stocktakes/"+id+"/lines",Map.of("requestId",uuid(),"expectedVersion",take.path("version").asInt(),"lines",List.of(Map.of("lineId",take.path("lines").get(0).path("id").asText(),"countedQty",qty))),200)).path("current");
        return data(ok(a,"POST",INV+"/stocktakes/"+id+"/count",Map.of("requestId",uuid(),"expectedVersion",t.path("version").asInt(),"note","完成填數"),200)).path("current");
    }
    private JsonNode postTake(Client a,JsonNode t) throws Exception {return data(ok(a,"POST",INV+"/stocktakes/"+t.path("id").asText()+"/post",Map.of("requestId",uuid(),"expectedVersion",t.path("version").asInt(),"note","合成過帳"),200)).path("current");}

    @Test void lazyInitializationAndAllLegacyQuantityWritersStayAtomic() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,10,1000);
        assertEquals(0,count("SELECT COUNT(*) FROM sku_cost WHERE sku_id=?",f.sku()));init(a,f);String main=standard("MAIN");assertEquals(10,balance(f.sku(),main));
        var order=stockOrder(c,f,2,1000);assertEquals(10,balance(f.sku(),main));assertEquals(2,count("SELECT reserved FROM sku_inventory WHERE sku_id=?",f.sku()));
        ok(c,"POST","/customer/orders/"+order.path("id").asText()+"/cancel",Map.of("expectedVersion",order.path("version").asInt()),200);
        assertEquals(10,balance(f.sku(),main));
        order=stockOrder(c,f,2,1000);pay(c,order);assertEquals(8,balance(f.sku(),main));assertEquals(8,quantity(f));
        assertEquals(1,count("SELECT COUNT(*) FROM order_line_cost WHERE order_id=? AND cost_missing=TRUE",order.path("id").asText()));
        refund(a,c,order.path("id").asText());assertEquals(10,balance(f.sku(),main));
        ok(a,"POST","/admin/products/"+f.product()+"/skus/"+f.sku()+"/inventory/adjustments",Map.of("requestId",uuid(),"expectedVersion",version(f.sku()),"delta",3,"reason","RESTOCK","note","合成舊流程補貨"),201);
        assertEquals(13,balance(f.sku(),main));assertEquals(1,count("SELECT COUNT(*) FROM stock_movement WHERE sku_id=? AND kind='INIT'",f.sku()));
    }
    @Test void partialReceiptDefectiveShortCostSnapshotRefundAndSupplierPaymentRecords() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,0,1000);init(a,f);String main=standard("MAIN");var po=approved(a,f,10,301);
        var body=receipt(po,main,4,1,1);var received=data(ok(a,"POST",PO+"/receipts",body,200));po=received.path("current").path("order");assertEquals("PARTIAL",po.path("status").asText());
        assertEquals(4,quantity(f));assertEquals(1,balance(f.sku(),standard("QUARANTINE")));
        assertTrue(data(ok(a,"POST",PO+"/receipts",body,200)).path("replayed").asBoolean());assertEquals(4,quantity(f));
        po=data(ok(a,"POST",PO+"/receipts",receipt(po,main,4,0,0),200)).path("current").path("order");assertEquals("RECEIVED",po.path("status").asText());
        var line=po.path("lines").get(0);assertEquals(9,line.path("received").asInt());assertEquals(1,line.path("short").asInt());assertEquals(8,line.path("accepted").asInt());
        var order=stockOrder(c,f,2,1000);var payment=pay(c,order);String oid=order.path("id").asText();
        assertEquals(301,count("SELECT unit_cost FROM order_line_cost WHERE order_id=? AND sku_id=?",oid,f.sku()));assertEquals(6,quantity(f));assertEquals(6,balance(f.sku(),main));
        assertEquals(1,count("SELECT COUNT(*) FROM stock_movement WHERE sku_id=? AND kind='SALE'",f.sku()));
        ok(c,"POST","/customer/mock-payments/"+payment.path("id").asText()+"/simulate",Map.of("eventId",uuid(),"outcome","SUCCESS"),200);assertEquals(6,quantity(f));
        refund(a,c,oid);assertEquals(8,quantity(f));
        long amount=po.path("payableTwd").asLong();var paymentBody=Map.of("requestId",uuid(),"poId",po.path("id").asText(),"expectedVersion",po.path("version").asInt(),"amount",amount,"paidAt",OffsetDateTime.now().toString(),"note","僅合成付款紀錄");
        var recorded=data(ok(a,"POST",PO+"/payments",paymentBody,200)).path("current");assertTrue(recorded.path("paymentRecordsOnly").asBoolean());assertEquals("PAID",recorded.path("order").path("paymentStatus").asText());
        assertTrue(data(ok(a,"POST",PO+"/payments",paymentBody,200)).path("replayed").asBoolean());assertEquals(1,count("SELECT COUNT(*) FROM supplier_payment WHERE po_id=?",po.path("id").asText()));
        ok(a,"GET",PO+"/suppliers/"+po.path("supplierId").asText()+"/stats",null,200);ok(a,"GET",PO+"/order-history/"+po.path("id").asText(),null,200);
    }
    @Test void transfersReservedGuardsAndDefaultWarehouseShortageRollBackPayment() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,10,1000);init(a,f);String main=standard("MAIN"),other=warehouse(a,"SELLABLE"),q=warehouse(a,"QUARANTINE"),scrap=warehouse(a,"SCRAP");
        var order=stockOrder(c,f,8,1000);String oid=order.path("id").asText();
        assertEquals(409,call(a,"POST",INV+"/quarantine",move(f,main,q,3)).getResponse().getStatus());invariants();assertEquals(10,quantity(f));
        ok(a,"POST",INV+"/quarantine",move(f,main,q,2),200);assertEquals(8,quantity(f));
        assertEquals(409,call(a,"POST",INV+"/scrap",move(f,main,scrap,1)).getResponse().getStatus());invariants();
        ok(a,"POST",INV+"/scrap",move(f,q,scrap,1),200);assertEquals(8,quantity(f));
        ok(a,"POST",INV+"/release",move(f,q,main,1),200);assertEquals(9,quantity(f));
        ok(a,"POST",INV+"/transfers",move(f,main,other,5),200);assertEquals(9,quantity(f));
        var p=data(ok(c,"POST","/customer/orders/"+oid+"/mock-payments",Map.of("requestId",uuid(),"expectedOrderVersion",order.path("version").asInt()),200)).path("payment");
        var event=Map.of("eventId",uuid(),"outcome","SUCCESS");String payPath="/customer/mock-payments/"+p.path("id").asText()+"/simulate";
        assertEquals(409,call(c,"POST",payPath,event).getResponse().getStatus());invariants();assertEquals(9,quantity(f));assertEquals(8,count("SELECT reserved FROM sku_inventory WHERE sku_id=?",f.sku()));assertEquals(0,count("SELECT COUNT(*) FROM order_line_cost WHERE order_id=?",oid));
        ok(a,"POST",INV+"/transfers",move(f,other,main,5),200);ok(c,"POST",payPath,event,200);assertEquals(1,quantity(f));
    }
    @Test void stocktakeGainLossUsesCurrentQuantityAndOrdinaryStaffCanOnlyCount() throws Exception {
        var a=admin();var staff=staffClient();var f=fixture(a,10);init(a,f);String main=standard("MAIN"),other=warehouse(a,"SELLABLE");var t=take(a,f,main);t=countTake(staff,t,12);
        ok(a,"POST",INV+"/transfers",move(f,main,other,2),200);
        var command=Map.of("requestId",uuid(),"expectedVersion",t.path("version").asInt(),"note","合成過帳");String path=INV+"/stocktakes/"+t.path("id").asText()+"/post";
        assertEquals(403,call(staff,"POST",path,command).getResponse().getStatus());t=data(ok(a,"POST",path,command,200)).path("current");assertEquals(14,quantity(f));assertEquals(4,t.path("lines").get(0).path("postedDelta").asInt());assertTrue(t.path("lines").get(0).path("interveningMovement").asBoolean());
        assertTrue(data(ok(a,"POST",path,command,200)).path("replayed").asBoolean());
        t=postTake(a,countTake(staff,take(a,f,main),3));assertEquals(5,quantity(f));assertEquals(-9,t.path("lines").get(0).path("postedDelta").asInt());
        assertEquals(403,call(staff,"POST",INV+"/transfers",move(f,main,other,1)).getResponse().getStatus());
    }
    @Test void purchaseReturnsUseOriginalPoLotsAndReservedGuard() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,0,1000);init(a,f);String main=standard("MAIN");var po=approved(a,f,5,400);
        po=data(ok(a,"POST",PO+"/receipts",receipt(po,main,5,0,0),200)).path("current").path("order");var order=stockOrder(c,f,4,1000);
        var body=new HashMap<String,Object>(Map.of("requestId",uuid(),"poLineId",po.path("lines").get(0).path("id").asText(),"expectedVersion",po.path("version").asInt(),"inventoryVersion",version(f.sku()),"from",position(main),"qty",2,"note","合成採購退貨"));
        assertEquals(409,call(a,"POST",PO+"/returns",body).getResponse().getStatus());invariants();assertEquals(5,quantity(f));body.put("qty",1);
        ok(a,"POST",PO+"/returns",body,200);assertEquals(4,quantity(f));assertTrue(data(ok(a,"POST",PO+"/returns",body,200)).path("replayed").asBoolean());
        assertEquals(1,count("SELECT COUNT(*) FROM purchase_return WHERE po_line_id=?",po.path("lines").get(0).path("id").asText()));
    }
    @Test void poSameUserApprovalCancelRulesGlobalReplayPermissionsAndUnknownFields() throws Exception {
        var a=admin();var staff=staffClient();var f=fixture(a,1);String supplier=supplier(a);
        var body=new HashMap<String,Object>(Map.of("requestId",uuid(),"expectedVersion",0,"supplierId",supplier,"expectedAt",LocalDate.now().plusDays(5).toString(),"lines",List.of(Map.of("skuId",f.sku(),"qty",3,"unitCost",100)),"note","合成草稿"));
        var po=data(ok(a,"POST",PO+"/orders",body,200)).path("current");assertTrue(data(ok(a,"POST",PO+"/orders",body,200)).path("replayed").asBoolean());
        var unknown=new HashMap<>(body);unknown.put("ownerId",uuid());assertEquals(400,call(a,"POST",PO+"/orders",unknown).getResponse().getStatus());
        po=command(a,po,"submit");var cmd=Map.of("requestId",uuid(),"expectedVersion",po.path("version").asInt(),"note","合成審核");String path=PO+"/orders/"+po.path("id").asText();
        assertEquals(409,call(a,"POST",path+"/approve",cmd).getResponse().getStatus());assertEquals(403,call(staff,"POST",path+"/approve",cmd).getResponse().getStatus());
        assertEquals("CANCELLED",command(a,po,"cancel").path("status").asText());
        po=approved(a,f,3,100);assertEquals(409,call(a,"POST",PO+"/orders/"+po.path("id").asText()+"/cancel",Map.of("requestId",uuid(),"expectedVersion",po.path("version").asInt(),"note","不可取消" )).getResponse().getStatus());
        // Global UUID, even across unrelated P3 resources/actions.
        assertEquals(409,call(a,"POST",INV+"/warehouses",Map.of("requestId",body.get("requestId"),"expectedVersion",0,"code","X-"+uuid().substring(0,20).toUpperCase(),"name","合成","type","SELLABLE","enabled",true)).getResponse().getStatus());
        ok(staff,"GET",PO+"/orders/"+po.path("id").asText(),null,200);ok(staff,"GET",PO+"/open-lines",null,200);
        assertEquals(403,call(staff,"POST",PO+"/payments",Map.of("requestId",uuid(),"poId",po.path("id").asText(),"expectedVersion",po.path("version").asInt(),"amount",1,"paidAt",OffsetDateTime.now().toString(),"note","禁止付款紀錄")).getResponse().getStatus());
    }
    @Test void failedSecondReceiptLineRollsBackInitFirstLineCostsAndDocument() throws Exception {
        var a=admin();var f=fixture(a,0);var g=fixture(a,0);String main=warehouse(a,"SELLABLE");var po=po(a,supplier(a),List.of(new StockPayloads.PoLine(f.sku(),2,100,null),new StockPayloads.PoLine(g.sku(),2,200,null)));po=command(a,command(a,po,"submit"),"approve");
        var ids=new HashMap<String,String>();for(var l:po.path("lines"))ids.put(l.path("skuId").asText(),l.path("id").asText());
        var body=Map.of("requestId",uuid(),"poId",po.path("id").asText(),"expectedVersion",po.path("version").asInt(),"warehouseId",main,"note","合成故障回滾","lines",List.of(Map.of("poLineId",ids.get(f.sku()),"accepted",1,"defective",0,"shortQty",0),Map.of("poLineId",ids.get(g.sku()),"accepted",3,"defective",0,"shortQty",0)));
        assertEquals(409,call(a,"POST",PO+"/receipts",body).getResponse().getStatus());invariants();assertEquals(0,quantity(f));assertEquals(0,count("SELECT COUNT(*) FROM sku_cost WHERE sku_id IN (?,?)",f.sku(),g.sku()));
        assertEquals(0,count("SELECT COUNT(*) FROM goods_receipt WHERE po_id=?",po.path("id").asText()));assertEquals(0,count("SELECT COUNT(*) FROM stock_command WHERE request_id=?",body.get("requestId")));
    }
    @Test void concurrentInitializationCreatesOneOpeningMovement() throws Exception {
        var a=admin();var f=fixture(a,7);int version=version(f.sku());var pool=Executors.newFixedThreadPool(2);var start=new CountDownLatch(1);
        try {
            var results=new ArrayList<Future<Integer>>();for(int i=0;i<2;i++)results.add(pool.submit(()->{start.await();return call(a,"POST",INV+"/initializations",Map.of("requestId",uuid(),"skuId",f.sku(),"expectedVersion",version,"note","並發初始化")).getResponse().getStatus();}));
            start.countDown();for(var result:results)assertEquals(200,result.get(30,TimeUnit.SECONDS));
        }finally{pool.shutdownNow();}
        invariants();assertEquals(7,balance(f.sku(),standard("MAIN")));assertEquals(1,count("SELECT COUNT(*) FROM stock_movement WHERE sku_id=? AND kind='INIT'",f.sku()));
    }
    @Test void reportsExposeMissingPreorderCostsAndSeparateMockRealWithSafeCsv() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,0,1000);var batch=batch(a,f,4,1000,true);var order=preorder(c,batch,1,1000);payPre(c,order.path("id").asText());
        assertEquals(1,count("SELECT COUNT(*) FROM order_line_cost WHERE order_kind='PREORDER' AND order_id=? AND unit_cost IS NULL AND cost_missing=TRUE",order.path("id").asText()));
        assertEquals(0,count("SELECT COUNT(*) FROM sku_cost WHERE sku_id=?",f.sku()));
        var from=OffsetDateTime.now(ZoneOffset.UTC).minusDays(1).toString();var to=OffsetDateTime.now(ZoneOffset.UTC).plusDays(1).toString();String query="?from="+from+"&to="+to;
        var margin=data(ok(a,"GET",INV+"/reports/margin"+query,null,200));assertEquals(0,margin.path("total").path("realRevenueTwd").asLong());assertTrue(margin.path("total").path("mockMissingCostQty").asLong()>0);
        for(String report:List.of("aging","slow-moving","turnover"))ok(a,"GET",INV+"/reports/"+report+(report.equals("turnover")?query:""),null,200);
        ok(a,"GET",INV+"/report-exports/margin"+query,null,200);
    }
    @Test void shippedReturnOnlyRestocksOnRestockDispositionAndOnlyAtRefund() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,0,1000);init(a,f);String main=standard("MAIN");var po=approved(a,f,4,333);
        ok(a,"POST",PO+"/receipts",receipt(po,main,4,0,0),200);
        for(String disposition:List.of("RESTOCK","NO_RESTOCK")) {
            var order=stockOrder(c,f,1,1000);String id=order.path("id").asText();pay(c,order);long before=quantity(f);
            order=stock(c,id);ok(a,"POST","/admin/orders/"+id+"/mock-shipment",Map.of("requestId",uuid(),"expectedOrderVersion",order.path("version").asInt(),"note","合成出貨"),200);
            order=stock(c,id);ok(c,"POST","/customer/orders/"+id+"/mock-return",Map.of("requestId",uuid(),"expectedOrderVersion",order.path("version").asInt(),"reason","合成退貨"),200);
            order=stock(c,id);ok(a,"POST","/admin/orders/"+id+"/mock-return-receipt",Map.of("requestId",uuid(),"expectedOrderVersion",order.path("version").asInt(),"note","合成驗收","disposition",disposition),200);assertEquals(before,quantity(f));
            order=stock(c,id);var body=Map.of("requestId",uuid(),"expectedOrderVersion",order.path("version").asInt(),"note","合成退貨退款");String path="/admin/orders/"+id+"/mock-return-refund";
            ok(a,"POST",path,body,200);assertEquals(before+(disposition.equals("RESTOCK")?1:0),quantity(f));ok(a,"POST",path,body,200);assertEquals(before+(disposition.equals("RESTOCK")?1:0),quantity(f));
        }
    }
    @Test void disabledEmptyLocationDoesNotBlockLegacyFlows() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,10,1000);init(a,f);String main=standard("MAIN");
        var loc=data(ok(a,"POST",INV+"/locations",Map.of("requestId",uuid(),"expectedVersion",0,"warehouseId",main,"code","L-"+uuid().substring(0,20).toUpperCase(),"enabled",true),200)).path("current");
        String location=loc.path("id").asText();
        var in=move(f,main,main,3);in.put("to",Map.of("warehouseId",main,"locationId",location));ok(a,"POST",INV+"/transfers",in,200);
        var back=move(f,main,main,3);back.put("from",Map.of("warehouseId",main,"locationId",location));ok(a,"POST",INV+"/transfers",back,200);
        ok(a,"DELETE",INV+"/locations/"+location,Map.of("requestId",uuid(),"expectedVersion",loc.path("version").asInt(),"note","合成停用空儲位"),200);
        var order=stockOrder(c,f,1,1000);pay(c,order);assertEquals(9,quantity(f));
    }
    @Test void stocktakeAcrossLocationsPostsNetDeltaAndRejectsLossBelowReserved() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,10,1000);init(a,f);String main=standard("MAIN");
        String location=data(ok(a,"POST",INV+"/locations",Map.of("requestId",uuid(),"expectedVersion",0,"warehouseId",main,"code","L-"+uuid().substring(0,20).toUpperCase(),"enabled",true),200)).path("current").path("id").asText();
        var order=stockOrder(c,f,10,1000);
        var t=data(ok(a,"POST",INV+"/stocktakes",Map.of("requestId",uuid(),"warehouseId",main,"lines",List.of(Map.of("skuId",f.sku()),Map.of("skuId",f.sku(),"locationId",location))),200)).path("current");
        var counted=new ArrayList<Map<String,Object>>();for(var line:t.path("lines"))counted.add(Map.of("lineId",line.path("id").asText(),"countedQty",line.path("locationId").isNull()?0:10));
        t=data(ok(a,"PUT",INV+"/stocktakes/"+t.path("id").asText()+"/lines",Map.of("requestId",uuid(),"expectedVersion",t.path("version").asInt(),"lines",counted),200)).path("current");
        t=data(ok(a,"POST",INV+"/stocktakes/"+t.path("id").asText()+"/count",Map.of("requestId",uuid(),"expectedVersion",t.path("version").asInt(),"note","合成數量"),200)).path("current");postTake(a,t);assertEquals(10,quantity(f));
        t=data(ok(a,"POST",INV+"/stocktakes",Map.of("requestId",uuid(),"warehouseId",main,"lines",List.of(Map.of("skuId",f.sku(),"locationId",location))),200)).path("current");t=countTake(a,t,9);
        String takeId=t.path("id").asText();assertEquals(409,call(a,"POST",INV+"/stocktakes/"+takeId+"/post",Map.of("requestId",uuid(),"expectedVersion",t.path("version").asInt(),"note","不可少於保留")).getResponse().getStatus());invariants();
        assertEquals("COUNTED",jdbc.queryForObject("SELECT status FROM stocktake WHERE id=?",String.class,takeId));assertEquals(10,quantity(f));
        // MAIN contains stock in a location: the legacy payment must consume that location too.
        pay(c,order);assertEquals(0,quantity(f));
    }
    @Test void requestsSupplierItemsPoliciesAndOpenLinesKeepVersionsAndHistory() throws Exception {
        var a=admin();var f=fixture(a,0);String supplier=supplier(a);
        var item=Map.of("requestId",uuid(),"expectedVersion",0,"skuId",f.sku(),"supplierSku","SYNTHETIC","unitCost",99,"moq",1,"leadDays",2);
        ok(a,"PUT",PO+"/supplier-items/"+supplier,item,200);
        var deleted=data(ok(a,"DELETE",PO+"/supplier-items/"+supplier+"/"+f.sku(),Map.of("requestId",uuid(),"expectedVersion",1,"note","合成停用品項"),200)).path("current");assertFalse(deleted.path("enabled").asBoolean());
        var restored=new HashMap<String,Object>(item);restored.put("requestId",uuid());restored.put("expectedVersion",2);ok(a,"PUT",PO+"/supplier-items/"+supplier,restored,200);
        String request=data(ok(a,"POST",PO+"/requests",Map.of("requestId",uuid(),"skuId",f.sku(),"qty",7,"reason","合成需求"),200)).path("current").path("id").asText();
        var convert=Map.of("requestId",uuid(),"expectedVersion",1,"supplierId",supplier,"unitCost",99,"expectedAt",LocalDate.now().plusDays(1).toString(),"note","合成轉單");
        var po=data(ok(a,"POST",PO+"/requests/"+request+"/convert",convert,200)).path("current");assertTrue(data(ok(a,"POST",PO+"/requests/"+request+"/convert",convert,200)).path("replayed").asBoolean());command(a,po,"cancel");
        request=data(ok(a,"POST",PO+"/requests",Map.of("requestId",uuid(),"skuId",f.sku(),"qty",2,"reason","合成拒絕需求"),200)).path("current").path("id").asText();
        ok(a,"POST",PO+"/requests/"+request+"/reject",Map.of("requestId",uuid(),"expectedVersion",1,"note","合成拒絕"),200);
        var approved=approved(a,f,7,99);ok(a,"PUT",INV+"/policies/"+f.sku(),Map.of("requestId",uuid(),"expectedVersion",0,"safetyStock",5,"reorderPoint",10,"reorderQty",3),200);
        JsonNode low=null;for(var r:data(ok(a,"GET",INV+"/low-stock",null,200)))if(r.path("skuId").asText().equals(f.sku()))low=r;
        assertNotNull(low);assertEquals(7,low.path("inTransit").asInt());assertEquals(3,low.path("suggestedQty").asInt());
        var main=standard("MAIN");approved=data(ok(a,"POST",PO+"/receipts",receipt(approved,main,0,0,7),200)).path("current").path("order");assertEquals("RECEIVED",approved.path("status").asText());assertEquals("CLOSED",command(a,approved,"close").path("status").asText());
    }
    @Test void preorderCogsUsesLinkedPoCostWithoutInitializingPhysicalStock() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,0,1000);var batch=batch(a,f,5,1000,true);
        var po=po(a,supplier(a),List.of(new StockPayloads.PoLine(f.sku(),5,321,batch.path("id").asText())));po=command(a,command(a,po,"submit"),"approve");
        var order=preorder(c,batch,1,1000);payPre(c,order.path("id").asText());assertEquals(321,count("SELECT unit_cost FROM order_line_cost WHERE order_kind='PREORDER' AND order_id=?",order.path("id").asText()));assertEquals(0,count("SELECT COUNT(*) FROM sku_cost WHERE sku_id=?",f.sku()));assertEquals(0,quantity(f));
    }
}
