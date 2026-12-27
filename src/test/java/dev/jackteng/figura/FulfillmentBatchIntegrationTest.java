package dev.jackteng.figura;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
class FulfillmentBatchIntegrationTest extends FinanceIntegrationSupport {
    private static final String ROOT="/admin/fulfillment/batches";
    private JsonNode batch(Client a,List<String> ids) throws Exception {return data(ok(a,"POST",ROOT,Map.of("requestId",uuid(),"shipmentIds",ids),200)).path("current");}
    private String shipment(JsonNode o) {return o.path("shipment").path("id").asText();}
    private Map<String,Object> status(int version,String status) {return Map.of("requestId",uuid(),"expectedVersion",version,"status",status);}
    @Test void createPickLabelsShipViaExistingFlowAndResolveException() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,20,1000);var o=checkout(c,f,2);pay(c,o);String sid=shipment(o);
        var in=Map.of("requestId",uuid(),"shipmentIds",List.of(sid));
        var created=data(ok(a,"POST",ROOT,in,200));String id=created.path("current").path("id").asText(),path=ROOT+"/"+id;
        assertTrue(data(ok(a,"POST",ROOT,in,200)).path("replayed").asBoolean());
        assertEquals(409,call(a,"POST",ROOT,Map.of("requestId",uuid(),"shipmentIds",List.of(sid))).getResponse().getStatus());
        var pick=data(ok(a,"GET",path+"/pick-list",null,200));assertTrue(pick.path("mock").asBoolean());assertEquals(2,pick.path("skus").get(0).path("quantity").asLong());assertEquals(sid,pick.path("shipments").get(0).path("shipmentId").asText());
        // Only our private test destination is changed to verify HTML escaping.
        jdbc.update("UPDATE shipment SET destination=JSON_SET(destination,'$.recipientName',?) WHERE id=?","<script>alert(1)</script>",sid);
        assertTrue(jdbc.queryForObject("SELECT destination FROM shipment WHERE id=?",String.class,sid).contains("_checkoutBuyer"));
        var labels=ok(a,"GET",path+"/labels",null,200);String html=text(labels);
        assertFalse(html.contains("_checkoutBuyer")||html.contains("carrierType"));
        assertTrue(html.contains("模擬物流標籤，非真實託運單"));assertFalse(html.contains("<script>"));assertTrue(html.contains("&lt;script&gt;"));assertEquals("no-store",labels.getResponse().getHeader("Cache-Control"));
        assertTrue(text(ok(a,"GET",path+"/export.csv",null,200)).contains("模擬"));
        var picking=status(1,"PICKING");assertEquals("PICKING",data(ok(a,"POST",path+"/status",picking,200)).path("current").path("status").asText());
        assertEquals(409,call(a,"POST",path+"/status",status(1,"SHIPPED")).getResponse().getStatus());
        var shipped=status(2,"SHIPPED");var result=data(ok(a,"POST",path+"/status",shipped,200));assertEquals("SHIPPED",result.path("current").path("status").asText());
        assertTrue(data(ok(a,"POST",path+"/status",shipped,200)).path("replayed").asBoolean());
        assertEquals(1,count("SELECT COUNT(*) FROM shipment_event WHERE shipment_id=? AND action='SHIP'",sid));assertEquals(1,count("SELECT COUNT(*) FROM order_fulfillment_event WHERE order_id=? AND action='SHIP'",o.path("id").asText()));
        var current=stock(c,o.path("id").asText());assertEquals("SHIPPED",current.path("shipment").path("status").asText());assertTrue(current.path("shipment").path("trackingNumber").asText().startsWith("MOCK-"));
        var ex=Map.of("requestId",uuid(),"shipmentId",sid,"expectedVersion",current.path("shipment").path("version").asInt(),"type","ADDRESS","note","模擬地址待核對");
        var exception=data(ok(a,"POST","/admin/fulfillment/exceptions",ex,200)).path("current");String eid=exception.path("id").asText();assertTrue(data(ok(a,"POST","/admin/fulfillment/exceptions",ex,200)).path("replayed").asBoolean());
        var resolve=Map.of("requestId",uuid(),"expectedVersion",1,"note","模擬核對完成");String epath="/admin/fulfillment/exceptions/"+eid+"/resolve";
        assertEquals("RESOLVED",data(ok(a,"POST",epath,resolve,200)).path("current").path("status").asText());assertTrue(data(ok(a,"POST",epath,resolve,200)).path("replayed").asBoolean());
        assertEquals(409,call(a,"POST",epath,Map.of("requestId",uuid(),"expectedVersion",1,"note","舊版本")).getResponse().getStatus());
    }
    @Test void oneFailedShipmentRollsBackEarlierShipmentAuditAndBatchState() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,10,1000);var orders=new TreeMap<String,JsonNode>();
        for(int n=0;n<2;n++){var o=checkout(c,f,1);pay(c,o);orders.put(shipment(o),o);}
        var b=batch(a,List.copyOf(orders.keySet()));String id=b.path("id").asText();ok(a,"POST",ROOT+"/"+id+"/status",status(1,"PICKING"),200);
        // Make the second sorted shipment fail using the real customer warehouse flow.
        String blocked=orders.lastKey();var s=stock(c,orders.get(blocked).path("id").asText()).path("shipment");
        ok(c,"POST","/customer/shipments/"+blocked+"/hold",Map.of("requestId",uuid(),"expectedVersion",s.path("version").asInt()),200);
        assertEquals(409,call(a,"POST",ROOT+"/"+id+"/status",status(2,"SHIPPED")).getResponse().getStatus());
        assertEquals("PICKING",data(ok(a,"GET",ROOT+"/"+id,null,200)).path("status").asText());
        for(var e:orders.entrySet()) {
            assertEquals(0,count("SELECT COUNT(*) FROM shipment_event WHERE shipment_id=?",e.getKey()));
            assertEquals(0,count("SELECT COUNT(*) FROM order_fulfillment_event WHERE order_id=?",e.getValue().path("id").asText()));
            assertEquals("UNFULFILLED",jdbc.queryForObject("SELECT fulfillment_status FROM customer_order WHERE id=?",String.class,e.getValue().path("id").asText()));
        }
        var cancel=status(2,"CANCELLED");ok(a,"POST",ROOT+"/"+id+"/status",cancel,200);
        assertEquals(0,count("SELECT COUNT(*) FROM ship_batch_item WHERE batch_id=? AND active=TRUE",id));
        assertEquals("OPEN",batch(a,List.of(orders.firstKey())).path("status").asText(),"取消釋放 active 唯一限制，原批次歷史保留");
    }
    @Test void staffCanPickReadLabelsButCannotCreateChangeOrResolve() throws Exception {
        var a=admin();var staff=staffClient();var c=customer();var f=fixture(a,10,1000);var o=checkout(c,f,1);String sid=shipment(o);
        assertEquals(409,call(a,"POST",ROOT,Map.of("requestId",uuid(),"shipmentIds",List.of(sid))).getResponse().getStatus(),"未付款不能建批次");pay(c,o);
        var b=batch(a,List.of(sid));String path=ROOT+"/"+b.path("id").asText();
        for(String suffix:List.of("","/pick-list","/labels","/export.csv"))ok(staff,"GET",path+suffix,null,200);
        assertEquals(403,call(staff,"POST",ROOT,Map.of("requestId",uuid(),"shipmentIds",List.of(sid))).getResponse().getStatus());
        assertEquals(403,call(staff,"POST",path+"/status",status(1,"PICKING")).getResponse().getStatus());
        assertEquals(403,call(staff,"POST","/admin/fulfillment/exceptions",Map.of("requestId",uuid(),"shipmentId",sid,"expectedVersion",1,"type","OTHER","note","模擬")).getResponse().getStatus());
        assertEquals(403,call(staff,"POST","/admin/fulfillment/exceptions/"+uuid()+"/resolve",Map.of("requestId",uuid(),"expectedVersion",1,"note","模擬")).getResponse().getStatus());
        assertEquals(400,call(a,"POST",ROOT,Map.of("requestId",uuid(),"shipmentIds",List.of(sid),"unknown",true)).getResponse().getStatus());
    }
}
