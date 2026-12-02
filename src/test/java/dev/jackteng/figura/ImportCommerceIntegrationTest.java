package dev.jackteng.figura;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jackteng.figura.mapper.FulfillmentMapper;
import dev.jackteng.figura.service.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

/** Opt-in only; no DB is touched by compiling or by the unit-test command. */
@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
@SpringBootTest(properties={"shop.imports.enabled=true","shop.imports.worker-enabled=false","shop.stock.enabled=true",
    "shop.finance.enabled=true","shop.promotions.enabled=true","shop.loyalty.enabled=true","shop.payments.mock-enabled=true",
    "shop.payments.mock-secret=finance-integration-only-webhook-secret-2026","shop.orders.expiry-delay-ms=600000"})
class ImportCommerceIntegrationTest extends FinanceIntegrationSupport {
    @Autowired ImportWorker worker;
    @SpyBean FulfillmentMapper staffAuthorization;
    private final Set<String> jobs=new HashSet<>();
    private MvcResult upload(Client actor,String type,String request,String csv) throws Exception {
        return mvc.perform(multipart("/figura/api/admin/imports").file(new MockMultipartFile("file","input.csv","text/csv",csv.getBytes(StandardCharsets.UTF_8)))
            .header("Content-Length",csv.getBytes(StandardCharsets.UTF_8).length+2048).contextPath("/figura").servletPath("/api/admin/imports")
            .param("type",type).param("requestId",request).cookie(actor.cookies().toArray(jakarta.servlet.http.Cookie[]::new)).header("X-XSRF-TOKEN",actor.csrf())).andReturn();
    }
    private JsonNode upload(Client a,String type,String csv) throws Exception {
        var response=upload(a,type,uuid(),csv);assertEquals(200,response.getResponse().getStatus(),text(response));var job=data(response).path("current");jobs.add(job.path("id").asText());return job;
    }
    private String code(Fixture f){return jdbc.queryForObject("SELECT code FROM catalog_sku WHERE id=?",String.class,f.sku());}
    private JsonNode job(Client a,String id) throws Exception {return data(ok(a,"GET","/admin/imports/"+id,null,200));}
    private JsonNode confirm(Client a,JsonNode job,boolean ack) throws Exception {
        return data(ok(a,"POST","/admin/imports/"+job.path("id").asText()+"/confirm",Map.of("requestId",uuid(),"expectedVersion",job.path("version").asInt(),"acknowledgeDuplicate",ack),200)).path("current");
    }
    private void finishOwn(String id) {
        // Worker claims oldest available job. Finish pending work without depending on fixture execution order.
        for(int i=0;i<100;i++){String status=jdbc.queryForObject("SELECT status FROM import_job WHERE id=?",String.class,id);if(!Set.of("QUEUED","RUNNING").contains(status))return;if(worker.runOne()==null)break;}
        assertFalse(Set.of("QUEUED","RUNNING").contains(jdbc.queryForObject("SELECT status FROM import_job WHERE id=?",String.class,id)));
    }
    @AfterEach void cancelOnlyOwnRemainingJobs() {
        reset(staffAuthorization);
        for(String id:jobs){jdbc.update("UPDATE import_row SET status='SKIPPED',claim_token=NULL,claimed_until=NULL WHERE job_id=? AND status IN ('VALID','PENDING')",id);jdbc.update("UPDATE import_job SET status='CANCELLED',lease_until=NULL,lease_token=NULL WHERE id=? AND status IN ('VALIDATED','QUEUED','RUNNING')",id);}
    }
    @Test void inventoryUploadPreviewConfirmWorkerReplayAndDuplicateAcknowledgement() throws Exception {
        var a=admin();var f=fixture(a,5);String csv="skuCode,delta,reason,note\r\n"+code(f)+",2,RESTOCK,import test\r\n";
        String request=uuid();var first=upload(a,"INVENTORY_ADJUST",request,csv);assertEquals(200,first.getResponse().getStatus(),text(first));var j=data(first).path("current");String id=j.path("id").asText();jobs.add(id);
        assertTrue(data(upload(a,"INVENTORY_ADJUST",request,csv)).path("replayed").asBoolean());
        assertEquals(409,upload(a,"INVENTORY_ADJUST",request,csv.replace(",2,",",3,")).getResponse().getStatus());
        var preview=data(ok(a,"GET","/admin/imports/"+id+"/rows?page=1",null,200)).path("items").get(0);
        assertEquals(5,preview.path("currentValues").path("quantity").asInt());assertEquals("2",preview.path("newValues").path("delta").asText());assertEquals(7,preview.path("newValues").path("quantity").asInt());
        var body=Map.of("requestId",uuid(),"expectedVersion",j.path("version").asInt(),"acknowledgeDuplicate",false);
        ok(a,"POST","/admin/imports/"+id+"/confirm",body,200);assertTrue(data(ok(a,"POST","/admin/imports/"+id+"/confirm",body,200)).path("replayed").asBoolean());
        finishOwn(id);assertEquals("COMPLETED",job(a,id).path("status").asText());assertEquals(7,count("SELECT quantity FROM sku_inventory WHERE sku_id=?",f.sku()));
        worker.runOne();assertEquals(7,count("SELECT quantity FROM sku_inventory WHERE sku_id=?",f.sku()));
        assertEquals(1,count("SELECT COUNT(*) FROM inventory_adjustment WHERE request_id=?",UUID.nameUUIDFromBytes(("figura-import:"+id+":1").getBytes(StandardCharsets.UTF_8)).toString()));
        var duplicate=upload(a,"INVENTORY_ADJUST",csv);assertEquals(id,duplicate.path("duplicateOfJobId").asText());String dup=duplicate.path("id").asText();
        ok(a,"POST","/admin/imports/"+dup+"/confirm",Map.of("requestId",uuid(),"expectedVersion",duplicate.path("version").asInt(),"acknowledgeDuplicate",false),409);
        confirm(a,duplicate,true);finishOwn(dup);assertEquals(9,count("SELECT quantity FROM sku_inventory WHERE sku_id=?",f.sku()));
    }
    @Test void supplierItemCreatesThenUpdatesEnabledThroughExistingServiceAndDoesNotReapply() throws Exception {
        var a=admin();var f=fixture(a,0);String supplierCode="S-"+uuid().substring(0,12).toUpperCase();
        var supplier=data(ok(a,"POST","/admin/purchasing/suppliers",Map.of("requestId",uuid(),"expectedVersion",0,"code",supplierCode,"name","Import supplier","leadDays",1,"enabled",true),200)).path("current");
        String csv="supplierCode,skuCode,unitCost,leadDays,enabled\n"+supplierCode+","+code(f)+",123,7,false\n";
        var j=upload(a,"SUPPLIER_ITEM",csv);String id=j.path("id").asText();confirm(a,j,false);finishOwn(id);
        assertEquals("COMPLETED",job(a,id).path("status").asText());assertEquals(123,count("SELECT unit_cost FROM supplier_item WHERE supplier_id=? AND sku_id=?",supplier.path("id").asText(),f.sku()));
        assertEquals(0,count("SELECT enabled FROM supplier_item WHERE supplier_id=? AND sku_id=?",supplier.path("id").asText(),f.sku()));
        worker.runOne();assertEquals(1,count("SELECT version FROM supplier_item WHERE supplier_id=? AND sku_id=?",supplier.path("id").asText(),f.sku()));
        j=upload(a,"SUPPLIER_ITEM",csv.replace(",123,7,false",",234,8,true"));id=j.path("id").asText();confirm(a,j,false);finishOwn(id);
        assertEquals(2,count("SELECT version FROM supplier_item WHERE supplier_id=? AND sku_id=?",supplier.path("id").asText(),f.sku()));
    }
    @Test void disablingSupplierItemByImportNeedsTheDisablePermission() throws Exception {
        var a=admin();var f=fixture(a,0);String supplierCode="S-"+uuid().substring(0,12).toUpperCase();
        ok(a,"POST","/admin/purchasing/suppliers",Map.of("requestId",uuid(),"expectedVersion",0,"code",supplierCode,"name","Import supplier","leadDays",1,"enabled",true),200);
        var j=upload(a,"SUPPLIER_ITEM","supplierCode,skuCode,unitCost,leadDays,enabled\n"+supplierCode+","+code(f)+",100,3,false\n");
        doReturn(List.of()).when(staffAuthorization).lockPermission(Integer.parseInt(a.id()),"purchasing.items.delete");
        try{ok(a,"POST","/admin/imports/"+j.path("id").asText()+"/confirm",Map.of("requestId",uuid(),"expectedVersion",j.path("version").asInt(),"acknowledgeDuplicate",false),403);}
        finally{reset(staffAuthorization);}
        assertEquals("VALIDATED",job(a,j.path("id").asText()).path("status").asText());
    }
    @Test void invalidTwinStillInvalidatesItsValidDuplicate() throws Exception {
        var a=admin();var f=fixture(a,1);String c=code(f);
        var j=upload(a,"INVENTORY_ADJUST","skuCode,delta,reason,note\n"+c+",1,RESTOCK,ok\n"+c+",notanumber,RESTOCK,bad\n");
        assertEquals(0,j.path("validCount").asInt());
    }
    @Test void invalidRowsAreReportedAllDuplicateKeysFailAndErrorCsvGuardsFormulas() throws Exception {
        var a=admin();var f=fixture(a,1);String c=code(f);
        var j=upload(a,"INVENTORY_ADJUST","skuCode,delta,reason,note\n"+c+",2,RESTOCK,=FORMULA\n"+c.toLowerCase()+",3,RESTOCK,other\nMISSING,1,RESTOCK,\tbad\n");String id=j.path("id").asText();
        assertEquals(0,j.path("validCount").asInt());String csv=text(ok(a,"GET","/admin/imports/"+id+"/errors.csv",null,200));assertTrue(csv.startsWith("\ufeff"));assertTrue(csv.contains("'=FORMULA"));assertTrue(csv.contains("檔案內去重鍵重複"));
        confirm(a,j,false);finishOwn(id);assertEquals("COMPLETED_WITH_ERRORS",job(a,id).path("status").asText());assertEquals(1,count("SELECT quantity FROM sku_inventory WHERE sku_id=?",f.sku()));
    }
    @Test void revokedLivePermissionFailsRowsWithoutEffectsAndKeepsBusinessMessage() throws Exception {
        var a=admin();var f=fixture(a,1);var j=upload(a,"INVENTORY_ADJUST","skuCode,delta,reason,note\n"+code(f)+",1,RESTOCK,test\n");String id=j.path("id").asText();confirm(a,j,false);
        // Simulate the mapper's actual result after revocation, without removing shared demo grants.
        doReturn(List.of()).when(staffAuthorization).lockPermission(Integer.parseInt(a.id()),"inventory.adjust");
        try{finishOwn(id);}finally{reset(staffAuthorization);}
        assertEquals("COMPLETED_WITH_ERRORS",job(a,id).path("status").asText());assertEquals(1,job(a,id).path("failedCount").asInt());assertEquals(1,count("SELECT quantity FROM sku_inventory WHERE sku_id=?",f.sku()));
        assertTrue(text(ok(a,"GET","/admin/imports/"+id+"/errors.csv",null,200)).contains("無庫存調整權限"));
    }
    @Test void cancelRemainingRowsAndRestartExpiredClaimsDoesNotDoubleApply() throws Exception {
        var a=admin();var f=fixture(a,1);var g=fixture(a,1);var j=upload(a,"INVENTORY_ADJUST","skuCode,delta,reason,note\n"+code(f)+",1,RESTOCK,test\n"+code(g)+",1,RESTOCK,test\n");String id=j.path("id").asText();confirm(a,j,false);
        // Interrupted after committed claim, before a business service ran.
        jdbc.update("UPDATE import_job SET status='RUNNING',lease_token=?,lease_until=CURRENT_TIMESTAMP(6)-INTERVAL 1 SECOND WHERE id=?",uuid(),id);
        jdbc.update("UPDATE import_row SET claim_token=?,claimed_until=CURRENT_TIMESTAMP(6)-INTERVAL 1 SECOND WHERE job_id=? AND row_no=1",uuid(),id);
        finishOwn(id);assertEquals(2,count("SELECT quantity FROM sku_inventory WHERE sku_id=?",f.sku()));assertEquals(2,count("SELECT quantity FROM sku_inventory WHERE sku_id=?",g.sku()));
        worker.runOne();assertEquals(2,count("SELECT quantity FROM sku_inventory WHERE sku_id=?",f.sku()));
        j=upload(a,"INVENTORY_ADJUST","skuCode,delta,reason,note\n"+code(f)+",1,RESTOCK,cancel\n");id=j.path("id").asText();j=confirm(a,j,false);
        ok(a,"POST","/admin/imports/"+id+"/cancel",Map.of("requestId",uuid(),"expectedVersion",j.path("version").asInt()),200);
        worker.runOne();assertEquals("CANCELLED",job(a,id).path("status").asText());assertEquals(1,count("SELECT COUNT(*) FROM import_row WHERE job_id=? AND status='SKIPPED'",id));assertEquals(2,count("SELECT quantity FROM sku_inventory WHERE sku_id=?",f.sku()));
    }
    @Test void exportPrivacyFormulaGuardAuditsReportsSourceColumnsAndReadOnlyStaff() throws Exception {
        var a=admin();var c=customer();var f=fixture(a,3);jdbc.update("UPDATE catalog_product SET title='=IMPORT_TEST' WHERE id=?",f.product());var order=checkout(c,f,1);pay(c,order);
        String from=OffsetDateTime.now(java.time.ZoneOffset.UTC).minusDays(1).toString(),to=OffsetDateTime.now(java.time.ZoneOffset.UTC).plusDays(1).toString(),range="?from="+from+"&to="+to;
        String csv=text(ok(a,"GET","/admin/exports/products.csv",null,200));assertTrue(csv.startsWith("\ufeff"));assertTrue(csv.contains("'=IMPORT_TEST"));
        csv=text(ok(a,"GET","/admin/exports/orders.csv"+range,null,200));for(String pii:List.of("recipient_name","phone","street","customer_id","example.test","合成收件人"))assertFalse(csv.contains(pii));assertTrue(csv.contains("mock"));
        for(String name:List.of("repurchase","conversion","promotions","preorders","refunds","supplier-lead-time")) {
            var report=data(ok(a,"GET","/admin/reports/"+name+range,null,200));assertTrue(report.path("rows").isArray());assertTrue(report.path("columns").toString().contains("realRevenueTwd"));
            for(var row:report.path("rows")){assertTrue(row.has("mockRevenueTwd"));assertTrue(row.has("testRevenueTwd"));assertEquals(0,row.path("realRevenueTwd").asLong());}
            String reportCsv=text(ok(a,"GET","/admin/reports/"+name+".csv"+range,null,200));assertTrue(reportCsv.startsWith("\ufeff"));assertTrue(reportCsv.contains("realRevenueTwd"));
        }
        assertTrue(count("SELECT COUNT(*) FROM export_audit WHERE actor_id=?",Integer.parseInt(a.id()))>=8);
        ok(a,"GET","/admin/exports/orders.csv",null,400);var staff=staffClient();ok(staff,"GET","/admin/exports/products.csv",null,200);ok(staff,"GET","/admin/exports/orders.csv"+range,null,403);ok(staff,"GET","/admin/imports",null,200);
    }
    @Test void skuPriceRetainsDraftRuleAndOtherRowsContinueAfterBusiness409() throws Exception {
        var a=admin();var published=fixture(a,1);var draft=fixture(a,1);
        int version=(int)count("SELECT version FROM catalog_product WHERE id=?",draft.product());
        ok(a,"PATCH","/admin/products/"+draft.product()+"/publication",Map.of("expectedVersion",version,"published",false),200);
        var j=upload(a,"SKU_PRICE","skuCode,priceTwd\n"+code(published)+",111\n"+code(draft)+",222\n");String id=j.path("id").asText();confirm(a,j,false);finishOwn(id);
        assertEquals("COMPLETED_WITH_ERRORS",job(a,id).path("status").asText());assertEquals(1,job(a,id).path("doneCount").asInt());assertEquals(1,job(a,id).path("failedCount").asInt());
        assertEquals(1280,count("SELECT price_twd FROM catalog_sku WHERE id=?",published.sku()));assertEquals(222,count("SELECT price_twd FROM catalog_sku WHERE id=?",draft.sku()));
        assertTrue(text(ok(a,"GET","/admin/imports/"+id+"/errors.csv",null,200)).contains("只有草稿可編輯或封存，請先下架"));
    }
    @Test void workerProcessesAtMost100RowsAndCancelPreservesCompletedCodes() throws Exception {
        var a=admin();String seed="SEED"+uuid().replace("-","").substring(0,16).toUpperCase();
        var p=data(ok(a,"POST","/admin/promotions",Map.of("requestId",uuid(),"name","Import code fixture","kind","AMOUNT_OFF","triggerMode","CODE","amountTwd",10,
            "codes",List.of(seed),"startsAt",OffsetDateTime.now().minusHours(1).toString(),"endsAt",OffsetDateTime.now().plusDays(1).toString()),200)).path("promotion").path("summary");
        String promotion=p.path("id").asText();var csv=new StringBuilder("promotionId,code\n");for(int i=0;i<101;i++)csv.append(promotion).append(',').append(seed).append('-').append(i).append('\n');
        var j=upload(a,"PROMOTION_CODE",csv.toString());String id=j.path("id").asText();confirm(a,j,false);
        for(int i=0;i<100;i++)if(id.equals(worker.runOne()))break;
        j=job(a,id);assertEquals("RUNNING",j.path("status").asText());assertEquals(100,j.path("doneCount").asInt());assertEquals(1,count("SELECT COUNT(*) FROM import_row WHERE job_id=? AND status='PENDING'",id));
        ok(a,"POST","/admin/imports/"+id+"/cancel",Map.of("requestId",uuid(),"expectedVersion",j.path("version").asInt()),200);
        assertEquals(100,count("SELECT COUNT(*) FROM import_row WHERE job_id=? AND status='DONE'",id));assertEquals(1,count("SELECT COUNT(*) FROM import_row WHERE job_id=? AND status='SKIPPED'",id));
        assertEquals(101,count("SELECT COUNT(*) FROM promotion_code WHERE promotion_id=?",promotion));worker.runOne();assertEquals(101,count("SELECT COUNT(*) FROM promotion_code WHERE promotion_id=?",promotion));
        assertEquals(100,count("SELECT COUNT(*) FROM promotion_audit WHERE promotion_id=? AND note LIKE ?",promotion,"匯入工作 "+id+"%"));
    }
    @Test void confirmChecksBusinessPermissionVersionAndUnknownFields() throws Exception {
        var a=admin();var f=fixture(a,1);var j=upload(a,"INVENTORY_ADJUST","skuCode,delta,reason,note\n"+code(f)+",1,RESTOCK,test\n");String id=j.path("id").asText();
        var body=new HashMap<String,Object>(Map.of("requestId",uuid(),"expectedVersion",j.path("version").asInt(),"acknowledgeDuplicate",false));
        body.put("ownerId",a.id());ok(a,"POST","/admin/imports/"+id+"/confirm",body,400);body.remove("ownerId");body.put("expectedVersion",999);ok(a,"POST","/admin/imports/"+id+"/confirm",body,409);
        body.put("expectedVersion",j.path("version").asInt());doReturn(List.of()).when(staffAuthorization).lockPermission(Integer.parseInt(a.id()),"inventory.adjust");
        try{ok(a,"POST","/admin/imports/"+id+"/confirm",body,403);}finally{reset(staffAuthorization);}assertEquals("VALIDATED",job(a,id).path("status").asText());
    }
}
