package dev.jackteng.figura;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
class ReconciliationIntegrationTest extends FinanceIntegrationSupport {
    @org.springframework.beans.factory.annotation.Autowired dev.jackteng.figura.service.ReconciliationService recon;
    private static final String ROOT="/admin/finance/recon-batches";
    @Test void matchesMismatchesBothMissingSidesResolveAndCloseWithReplayAndVersionChecks() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,10,1050);
        var ps=new ArrayList<JsonNode>();for(int i=0;i<3;i++)ps.add(pay(c,stockOrder(c,f,1,1050)));
        var at=OffsetDateTime.parse(now());String from=at.minusHours(1).toString(),to=at.plusHours(1).toString();
        var in=Map.of("requestId",uuid(),"provider","MOCK","from",from,"to",to);
        var created=data(ok(a,"POST",ROOT,in,200));String id=created.path("current").path("id").asText();assertFalse(id.isBlank());
        assertTrue(data(ok(a,"POST",ROOT,in,200)).path("replayed").asBoolean());
        var changed=new HashMap<String,Object>(in);changed.put("provider","ECPAY_TEST");assertEquals(409,call(a,"POST",ROOT,changed).getResponse().getStatus());
        String transaction0=jdbc.queryForObject("SELECT transaction_id FROM mock_payment WHERE id=?",String.class,ps.get(0).path("id").asText());
        String transaction1=jdbc.queryForObject("SELECT transaction_id FROM mock_payment WHERE id=?",String.class,ps.get(1).path("id").asText());
        String transaction2=jdbc.queryForObject("SELECT transaction_id FROM mock_payment WHERE id=?",String.class,ps.get(2).path("id").asText());
        String unknown="stmt-"+uuid();
        String csv="transaction_id,amount_twd,fee_twd,settled_at\n"+transaction0+",1050,10,"+now()+"\n"+transaction1+",1000,10,"+now()+"\n"+unknown+",100,1,"+now()+"\n";
        var imported=Map.of("requestId",uuid(),"expectedVersion",1,"csv",csv);
        var cur=data(ok(a,"POST",ROOT+"/"+id+"/statement",imported,200)).path("current");
        assertTrue(data(ok(a,"POST",ROOT+"/"+id+"/statement",imported,200)).path("replayed").asBoolean());
        assertEquals(409,call(a,"POST",ROOT+"/"+id+"/statement",Map.of("requestId",uuid(),"expectedVersion",1,"csv",csv)).getResponse().getStatus());
        assertEquals("MATCHED",find(cur,transaction0).path("status").asText());
        assertEquals("AMOUNT_MISMATCH",find(cur,transaction1).path("status").asText());assertEquals("MISSING_IN_SYSTEM",find(cur,unknown).path("status").asText());
        assertEquals("MISSING_IN_STATEMENT",find(cur,transaction2).path("status").asText());
        assertEquals(409,call(a,"POST",ROOT+"/"+id+"/close",Map.of("requestId",uuid(),"expectedVersion",cur.path("version").asInt())).getResponse().getStatus());
        for(var item:cur.path("items"))if(!"MATCHED".equals(item.path("status").asText())) {
            var resolve=Map.of("requestId",uuid(),"expectedVersion",item.path("version").asInt(),"note","人工核對：模擬差異");String path="/admin/finance/recon-items/"+item.path("id").asText()+"/resolve";
            ok(a,"POST",path,resolve,200);assertTrue(data(ok(a,"POST",path,resolve,200)).path("replayed").asBoolean());
        }
        cur=data(ok(a,"GET",ROOT+"/"+id,null,200));
        assertTrue(cur.path("items").findValuesAsText("status").contains("MISSING_IN_STATEMENT"));
        var close=Map.of("requestId",uuid(),"expectedVersion",cur.path("version").asInt());
        assertEquals("CLOSED",data(ok(a,"POST",ROOT+"/"+id+"/close",close,200)).path("current").path("status").asText());
        assertTrue(data(ok(a,"POST",ROOT+"/"+id+"/close",close,200)).path("replayed").asBoolean());
        assertTrue(text(ok(a,"GET",ROOT+"/"+id+"/export.csv",null,200)).contains("模擬"));
        var summary=data(ok(a,"GET","/admin/finance/summary?from=2026-01-01T00:00:00Z&to=2027-01-01T00:00:00Z",null,200));assertEquals("REAL",summary.get(2).path("provider").asText());assertEquals(0,summary.get(2).path("netTwd").asLong());
    }
    private JsonNode find(JsonNode batch,String transaction) {for(var r:batch.path("items"))if(transaction.equals(r.path("transactionId").asText()))return r;throw new AssertionError(transaction);}
    @Test void malformedStatementDoesNotMutateBatchAndStaffCannotWrite() throws Exception {
        var a=admin();var staff=staffClient();var in=Map.of("requestId",uuid(),"provider","MOCK","from","2090-01-01T00:00:00Z","to","2090-02-01T00:00:00Z");
        var b=data(ok(a,"POST",ROOT,in,200)).path("current");String id=b.path("id").asText();
        assertEquals(403,call(staff,"POST",ROOT,in).getResponse().getStatus());ok(staff,"GET",ROOT+"/"+id,null,200);
        String csv="transaction_id,amount_twd,fee_twd,settled_at\nok,10,0,2090-01-02T00:00:00Z\nbad,1.5,0,2090-01-02T00:00:00Z";
        var r=call(a,"POST",ROOT+"/"+id+"/statement",Map.of("requestId",uuid(),"expectedVersion",1,"csv",csv));assertEquals(400,r.getResponse().getStatus());assertTrue(text(r).contains("第 3 行"));
        assertEquals(0,count("SELECT COUNT(*) FROM recon_item WHERE batch_id=?",id));assertEquals(1,count("SELECT version FROM recon_batch WHERE id=?",id));
        var unexpected=new HashMap<String,Object>(in);unexpected.put("ownerId",uuid());assertEquals(400,call(a,"POST",ROOT,unexpected).getResponse().getStatus());
        assertEquals(403,call(staff,"POST",ROOT+"/"+id+"/statement",Map.of("requestId",uuid(),"expectedVersion",1,"csv",csv)).getResponse().getStatus());
        // Direct service invocation also rechecks the live grant inside its transaction.
        var actor=new dev.jackteng.figura.pojo.CustomUserDetails("shop_staff",Integer.parseInt(staff.id()),List.of());
        var error=assertThrows(org.springframework.web.server.ResponseStatusException.class,()->recon.create(new dev.jackteng.figura.dto.FinancePayloads.ReconCreate(uuid(),"MOCK",OffsetDateTime.parse("2090-01-01T00:00:00Z"),OffsetDateTime.parse("2090-02-01T00:00:00Z")),actor));
        assertEquals(403,error.getStatusCode().value());
    }
}
