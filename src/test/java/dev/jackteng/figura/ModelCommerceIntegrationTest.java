package dev.jackteng.figura;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jackteng.figura.service.*;
import dev.jackteng.figura.mapper.FulfillmentMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.*;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Opt-in isolated MySQL/Redis, real HTTP security/transactions; S3 is memory only. */
@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
@SpringBootTest(properties={"shop.models.enabled=true","shop.models.write-enabled=true","shop.models.cleanup-delay-ms=3600000"})
class ModelCommerceIntegrationTest extends FinanceIntegrationSupport {
    @MockBean ImageObjectStore objects;
    @SpyBean ProductModelStore models;
    @SpyBean FulfillmentMapper authorization;
    @Autowired ModelCleanupService collector;
    @Autowired ProductModelService modelService;
    private final Map<String,byte[]> memory=new ConcurrentHashMap<>();
    private final Set<String> ownKeys=ConcurrentHashMap.newKeySet();
    @BeforeEach void storage(){
        doAnswer(i->{String key=i.getArgument(0);ownKeys.add(key);memory.put(key,((byte[])i.getArgument(1)).clone());return null;}).when(objects).put(anyString(),any(),anyString());
        doAnswer(i->{byte[] value=memory.get(i.getArgument(0));if(value==null)throw new IllegalStateException("synthetic missing object");return value.clone();}).when(objects).get(anyString());
        doAnswer(i->{byte[] value=memory.get(i.getArgument(0));if(value==null)throw new IllegalStateException("synthetic missing object");long start=i.getArgument(1),end=i.getArgument(2);return new java.io.ByteArrayInputStream(value,(int)start,(int)(end-start+1));}).when(objects).getRange(anyString(),anyLong(),anyLong());
        doAnswer(i->{memory.remove(i.getArgument(0));return null;}).when(objects).delete(anyString());
        // The explicit worker invocation must never process another test's queue entries.
        doAnswer(i->{if(ownKeys.isEmpty())return null;var keys=new ArrayList<>(ownKeys);return jdbc.query("SELECT object_key FROM product_model_cleanup WHERE object_key IN ("+String.join(",",Collections.nCopies(keys.size(),"?"))+") AND not_before<=CURRENT_TIMESTAMP(6) ORDER BY not_before,object_key LIMIT 1 FOR UPDATE SKIP LOCKED",(r,n)->r.getString(1),keys.toArray()).stream().findFirst().orElse(null);}).when(models).nextCleanup();
    }
    @AfterEach void restore(){
        // Retain model/audit tombstones, and clean only our disposable fixture objects/queue rows.
        for(String product:products)jdbc.update("UPDATE product_model_asset SET status='DELETED' WHERE product_id=?",product);
        for(String key:ownKeys){memory.remove(key);jdbc.update("DELETE FROM product_model_cleanup WHERE object_key=?",key);}
        reset(objects,models,authorization);
    }
    private String path(Fixture f){return "/admin/products/"+f.product()+"/models";}
    private Map<String,Object> meta(){return new HashMap<>(Map.of("requestId",uuid(),"sourceType","SELF_MADE","aiGenerated",false,"note","合成模型"));}
    private MvcResult upload(Client a,Fixture f,Map<String,Object> meta,byte[] bytes,int status)throws Exception{
        var b=multipart("/figura/api"+path(f)).file(new MockMultipartFile("file","../../ignored.glb","application/octet-stream",bytes)).file(new MockMultipartFile("meta","","application/json",json.writeValueAsBytes(meta))).header("Content-Length",bytes.length+json.writeValueAsBytes(meta).length+1024).contextPath("/figura").servletPath("/api"+path(f));
        if(a!=null)b.cookie(a.cookies().toArray(jakarta.servlet.http.Cookie[]::new)).header("X-XSRF-TOKEN",a.csrf());var result=mvc.perform(b).andReturn();assertEquals(status,result.getResponse().getStatus(),text(result));return result;
    }
    private JsonNode upload(Client a,Fixture f)throws Exception{return data(upload(a,f,meta(),GlbFixtures.minimal(),200)).path("current");}
    private Map<String,Object> patch(JsonNode model,boolean rights){var body=new HashMap<String,Object>(Map.of("requestId",uuid(),"expectedVersion",model.path("version").asInt(),"sourceType","SELF_MADE","aiGenerated",false,"realScale",true,"arEnabled",true,"rightsConfirmed",rights));body.put("note","確認合成模型");return body;}
    private JsonNode confirm(Client a,Fixture f,JsonNode model)throws Exception{return data(ok(a,"PATCH",path(f)+"/"+model.path("id").asText(),patch(model,true),200)).path("current");}
    private JsonNode command(Client a,Fixture f,JsonNode model,String action,int status)throws Exception{return data(ok(a,action.equals("delete")?"DELETE":"POST",path(f)+"/"+model.path("id").asText()+(action.equals("delete")?"":"/"+action),Map.of("requestId",uuid(),"expectedVersion",model.path("version").asInt()),status)).path("current");}
    private String url(Fixture f,JsonNode model){return "/catalog/products/"+f.product()+"/model/"+model.path("id").asText();}
    private void due(){for(String key:ownKeys)jdbc.update("UPDATE product_model_cleanup SET not_before=CURRENT_TIMESTAMP(6)-INTERVAL 1 SECOND WHERE object_key=?",key);}
    @Test void uploadReplaysAndRejectsChangedMetaBytesOrProduct()throws Exception{
        var a=admin();var f=fixture(a,0);var m=meta();byte[] bytes=GlbFixtures.minimal();var first=data(upload(a,f,m,bytes,200));var again=data(upload(a,f,m,bytes,200));assertTrue(again.path("replayed").asBoolean());assertEquals(first.path("current").path("id"),again.path("current").path("id"));verify(objects,times(1)).put(anyString(),any(),anyString());
        m.put("note","changed");upload(a,f,m,bytes,409);m.put("note","合成模型");byte[] image=GlbFixtures.png(3,3);upload(a,f,m,GlbFixtures.glb(GlbFixtures.json(image.length),GlbFixtures.bin(image)),409);upload(a,fixture(a,0),m,bytes,409);assertEquals(1,count("SELECT COUNT(*) FROM product_model_event WHERE product_id=?",f.product()));
    }
    @Test void draftVersionRightsAndArRulesAndReplayAfterLaterTransitions()throws Exception{
        var a=admin();var f=fixture(a,0);var model=upload(a,f);command(a,f,model,"activate",409);
        var invalid=patch(model,true);invalid.put("realScale",false);ok(a,"PATCH",path(f)+"/"+model.path("id").asText(),invalid,400);
        var body=patch(model,true);var confirmed=data(ok(a,"PATCH",path(f)+"/"+model.path("id").asText(),body,200)).path("current");assertEquals(Integer.parseInt(a.id()),confirmed.path("rightsConfirmedBy").asInt());assertFalse(confirmed.path("rightsConfirmedAt").isNull());
        ok(a,"PATCH",path(f)+"/"+model.path("id").asText(),patch(model,true),409);model=command(a,f,confirmed,"activate",200);
        var replay=data(ok(a,"PATCH",path(f)+"/"+model.path("id").asText(),body,200));assertTrue(replay.path("replayed").asBoolean());assertEquals("ACTIVE",replay.path("current").path("status").asText());ok(a,"PATCH",path(f)+"/"+model.path("id").asText(),patch(model,true),409);command(a,f,model,"delete",409);
    }
    @Test void activationRetiresOldModelAtomicallyAndPublicProjectionMatchesMobile()throws Exception{
        var a=admin();var f=fixture(a,0);var one=command(a,f,confirm(a,f,upload(a,f)),"activate",200);var two=confirm(a,f,upload(a,f));assertEquals(404,call(null,"GET",url(f,two),null).getResponse().getStatus());two=command(a,f,two,"activate",200);
        assertEquals(1,count("SELECT COUNT(*) FROM product_model_asset WHERE product_id=? AND status='ACTIVE'",f.product()));assertEquals("RETIRED",jdbc.queryForObject("SELECT status FROM product_model_asset WHERE id=?",String.class,one.path("id").asText()));assertEquals(4,jdbc.queryForObject("SELECT version FROM product_model_asset WHERE id=?",Integer.class,one.path("id").asText()));
        assertEquals(1,count("SELECT COUNT(*) FROM product_model_event WHERE model_id=? AND retired_model_id=? AND retired_before_version=3 AND retired_after_version=4",two.path("id").asText(),one.path("id").asText()));ok(null,"GET",url(f,one),null,404);
        String old=one.path("id").asText();assertThrows(org.springframework.dao.DuplicateKeyException.class,()->jdbc.update("UPDATE product_model_asset SET status='ACTIVE' WHERE id=?",old));
        var web=data(ok(null,"GET","/catalog/products/"+f.product(),null,200)).path("model");var mobile=data(ok(null,"GET","/mobile/catalog/products/"+f.product(),null,200)).path("model");assertEquals(web,mobile);assertEquals(two.path("id"),web.path("id"));assertEquals(ProductModelService.NOTICE,web.path("notices").get(0).asText());assertFalse(web.has("objectKey"));assertFalse(web.has("note"));assertFalse(web.has("rightsConfirmedBy"));
        assertTrue(data(ok(null,"GET","/mobile/catalog/products",null,200)).path("items").isArray());
    }
    @Test void publicStreamingHasRangeEtagAndRetiredOrUnpublishedAre404()throws Exception{
        var a=admin();var f=fixture(a,0);var model=command(a,f,confirm(a,f,upload(a,f)),"activate",200);String url=url(f,model);byte[] bytes=GlbFixtures.minimal();var full=ok(null,"GET",url,null,200).getResponse();assertArrayEquals(bytes,full.getContentAsByteArray());assertEquals("model/gltf-binary",full.getContentType());assertEquals("nosniff",full.getHeader("X-Content-Type-Options"));assertEquals("inline",full.getHeader("Content-Disposition"));assertEquals("public, max-age=86400",full.getHeader("Cache-Control"));String etag=full.getHeader("ETag");assertEquals('"'+ImageDecoder.sha(bytes)+'"',etag);
        var partial=mvc.perform(get("/figura/api"+url).contextPath("/figura").servletPath("/api"+url).header("Range","bytes=0-3")).andReturn().getResponse();assertEquals(206,partial.getStatus());assertArrayEquals(Arrays.copyOf(bytes,4),partial.getContentAsByteArray());
        assertEquals(304,mvc.perform(get("/figura/api"+url).contextPath("/figura").servletPath("/api"+url).header("If-None-Match",etag)).andReturn().getResponse().getStatus());ok(null,"GET",url.replace("/catalog/","/mobile/catalog/"),null,200);
        jdbc.update("UPDATE catalog_product SET status='DRAFT' WHERE id=?",f.product());ok(null,"GET",url,null,404);assertNull(modelService.publicModel(f.product()));jdbc.update("UPDATE catalog_product SET status='PUBLISHED' WHERE id=?",f.product());command(a,f,model,"retire",200);ok(null,"GET",url,null,404);assertTrue(data(ok(null,"GET","/catalog/products/"+f.product(),null,200)).path("model").isNull());
    }
    @Test void deleteLeavesTombstoneAndAuditAndOnlyCleanupDeletesBytes()throws Exception{
        var a=admin();var f=fixture(a,0);var meta=meta();var model=data(upload(a,f,meta,GlbFixtures.minimal(),200)).path("current");String id=model.path("id").asText(),key=jdbc.queryForObject("SELECT object_key FROM product_model_asset WHERE id=?",String.class,id);var body=Map.of("requestId",uuid(),"expectedVersion",1);String path=path(f)+"/"+id;
        ok(a,"DELETE",path,body,200);assertTrue(data(ok(a,"DELETE",path,body,200)).path("replayed").asBoolean());assertEquals("DELETED",jdbc.queryForObject("SELECT status FROM product_model_asset WHERE id=?",String.class,id));assertEquals(2,count("SELECT COUNT(*) FROM product_model_event WHERE model_id=?",id));assertTrue(memory.containsKey(key));assertEquals(1,count("SELECT COUNT(*) FROM product_model_cleanup WHERE object_key=?",key));due();collector.run();assertFalse(memory.containsKey(key));assertEquals(0,count("SELECT COUNT(*) FROM product_model_cleanup WHERE object_key=?",key));assertEquals(1,count("SELECT COUNT(*) FROM product_model_asset WHERE id=?",id));
        assertEquals("DELETED",data(upload(a,f,meta,GlbFixtures.minimal(),200)).path("current").path("status").asText());assertEquals(2,count("SELECT COUNT(*) FROM product_model_event WHERE model_id=?",id));
    }
    @Test void tenLiveVersionCapAllowsNewVersionAfterDeletionWithoutReusingNumber()throws Exception{
        var a=admin();var f=fixture(a,0);var first=upload(a,f);for(int i=1;i<10;i++)upload(a,f);upload(a,f,meta(),GlbFixtures.minimal(),409);command(a,f,first,"delete",200);assertEquals(11,upload(a,f).path("versionNo").asInt());assertEquals(10,count("SELECT COUNT(*) FROM product_model_asset WHERE product_id=? AND status<>'DELETED'",f.product()));
    }
    @Test void auditFailureRollsBackUploadAndActivationAndKeepsOrphanReservation()throws Exception{
        var a=admin();var f=fixture(a,0);doThrow(new IllegalStateException("synthetic audit failure")).when(models).append(any());upload(a,f,meta(),GlbFixtures.minimal(),500);assertEquals(0,count("SELECT COUNT(*) FROM product_model_asset WHERE product_id=?",f.product()));assertEquals(1,memory.size());due();collector.run();assertTrue(memory.isEmpty());doCallRealMethod().when(models).append(any());
        var one=command(a,f,confirm(a,f,upload(a,f)),"activate",200);var two=confirm(a,f,upload(a,f));doThrow(new IllegalStateException("synthetic audit failure")).when(models).append(any());command(a,f,two,"activate",500);assertEquals("ACTIVE",jdbc.queryForObject("SELECT status FROM product_model_asset WHERE id=?",String.class,one.path("id").asText()));assertEquals("DRAFT",jdbc.queryForObject("SELECT status FROM product_model_asset WHERE id=?",String.class,two.path("id").asText()));assertEquals(3,jdbc.queryForObject("SELECT version FROM product_model_asset WHERE id=?",Integer.class,one.path("id").asText()));
    }
    @Test void cleanupProtectsReferencedDraftAndRetriesStorageFailures()throws Exception{
        var a=admin();var f=fixture(a,0);var model=upload(a,f);String key=ownKeys.iterator().next();models.queue(key);due();collector.run();assertTrue(memory.containsKey(key));assertEquals(0,count("SELECT COUNT(*) FROM product_model_cleanup WHERE object_key=?",key));command(a,f,model,"delete",200);due();doThrow(new IllegalStateException("synthetic delete failure")).when(objects).delete(key);collector.run();assertEquals(1,count("SELECT attempts FROM product_model_cleanup WHERE object_key=?",key));assertTrue(memory.containsKey(key));
        doAnswer(i->{memory.remove(key);return null;}).when(objects).delete(key);due();collector.run();assertFalse(memory.containsKey(key));assertEquals(0,count("SELECT COUNT(*) FROM product_model_cleanup WHERE object_key=?",key));
    }
    @Test void staffIsReadOnlyAndLiveGrantIsRecheckedEvenForReplays()throws Exception{
        var a=admin();var s=staffClient();var f=fixture(a,0);var meta=meta();var model=data(upload(a,f,meta,GlbFixtures.minimal(),200)).path("current");ok(s,"GET",path(f),null,200);upload(s,f,meta(),GlbFixtures.minimal(),403);ok(s,"PATCH",path(f)+"/"+model.path("id").asText(),patch(model,true),403);command(s,f,model,"activate",403);command(s,f,model,"retire",403);command(s,f,model,"delete",403);assertEquals(1,count("SELECT COUNT(*) FROM role_permission WHERE role_id=2 AND permission_id BETWEEN 420 AND 425"));
        doReturn(List.of()).when(authorization).lockPermission(Integer.parseInt(a.id()),"models.write");upload(a,f,meta,GlbFixtures.minimal(),403);
    }
    @Test void concurrentSameRequestUploadsOnceAndConcurrentActivationsLeaveOneActive()throws Exception{
        var a=admin();var f=fixture(a,0);var m=meta();byte[] bytes=GlbFixtures.minimal();var pool=Executors.newFixedThreadPool(2);try{
            var gate=new CountDownLatch(1);Callable<JsonNode> upload=()->{gate.await();return data(upload(a,f,m,bytes,200));};var one=pool.submit(upload);var two=pool.submit(upload);gate.countDown();var x=one.get(30,TimeUnit.SECONDS);var y=two.get(30,TimeUnit.SECONDS);assertEquals(x.path("current").path("id"),y.path("current").path("id"));assertTrue(x.path("replayed").asBoolean()^y.path("replayed").asBoolean());assertEquals(1,memory.size());
            var first=confirm(a,f,x.path("current"));var second=confirm(a,f,upload(a,f));var start=new CountDownLatch(1);var r1=pool.submit(()->{start.await();return command(a,f,first,"activate",200);});var r2=pool.submit(()->{start.await();return command(a,f,second,"activate",200);});start.countDown();r1.get(30,TimeUnit.SECONDS);r2.get(30,TimeUnit.SECONDS);assertEquals(1,count("SELECT COUNT(*) FROM product_model_asset WHERE product_id=? AND status='ACTIVE'",f.product()));
        }finally{pool.shutdownNow();}
    }
    @Test void failedPutKeepsDurableReservationAndRetryUsesSameCommand()throws Exception{
        var a=admin();var f=fixture(a,0);var input=meta();byte[] bytes=GlbFixtures.minimal();
        doAnswer(i->{String key=i.getArgument(0);ownKeys.add(key);memory.put(key,((byte[])i.getArgument(1)).clone());throw new IllegalStateException("synthetic lost PUT acknowledgement");}).when(objects).put(anyString(),any(),anyString());
        upload(a,f,input,bytes,503);assertEquals(0,count("SELECT COUNT(*) FROM product_model_asset WHERE product_id=?",f.product()));assertEquals(0,count("SELECT COUNT(*) FROM product_model_event WHERE product_id=?",f.product()));String orphan=ownKeys.iterator().next();assertEquals(1,count("SELECT COUNT(*) FROM product_model_cleanup WHERE object_key=?",orphan));
        doAnswer(i->{String key=i.getArgument(0);ownKeys.add(key);memory.put(key,((byte[])i.getArgument(1)).clone());return null;}).when(objects).put(anyString(),any(),anyString());upload(a,f,input,bytes,200);due();collector.run();assertFalse(memory.containsKey(orphan));assertEquals(1,memory.size());
    }
    @Test void liveRightsGrantAndLicensingAreRequiredAndClearingConfirmationBlocksActivation()throws Exception{
        var a=admin();var f=fixture(a,0);var input=meta();input.put("sourceType","LICENSED");upload(a,f,input,GlbFixtures.minimal(),400);input.put("licenseName","synthetic license");upload(a,f,input,GlbFixtures.minimal(),400);input.put("attribution","synthetic author");var model=data(upload(a,f,input,GlbFixtures.minimal(),200)).path("current");String path=path(f)+"/"+model.path("id").asText();
        doReturn(List.of()).when(authorization).lockPermission(Integer.parseInt(a.id()),"models.activate");ok(a,"PATCH",path,patch(model,true),403);reset(authorization);model=confirm(a,f,model);model=data(ok(a,"PATCH",path,patch(model,false),200)).path("current");assertTrue(model.path("rightsConfirmedBy").isNull());assertTrue(model.path("rightsConfirmedAt").isNull());command(a,f,model,"activate",409);
    }
    @Test void aiLabelLicenseUrlAndSafePublicShapeAreEnforced()throws Exception {
        var a=admin();var f=fixture(a,0);var input=meta();input.put("sourceType","AI_GENERATED");input.put("aiGenerated",true);upload(a,f,input,GlbFixtures.minimal(),400);input.put("licenseName","Synthetic license");input.put("aiGenerated",false);upload(a,f,input,GlbFixtures.minimal(),400);input.put("aiGenerated",true);input.put("licenseUrl","javascript:alert(1)");upload(a,f,input,GlbFixtures.minimal(),400);input.put("licenseUrl","https://example.test/license");
        var model=data(upload(a,f,input,GlbFixtures.minimal(),200)).path("current");var body=patch(model,true);body.put("sourceType","AI_GENERATED");body.put("aiGenerated",true);body.put("licenseName","Synthetic license");body.put("licenseUrl","https://example.test/license");model=data(ok(a,"PATCH",path(f)+"/"+model.path("id").asText(),body,200)).path("current");command(a,f,model,"activate",200);
        var p=data(ok(null,"GET","/catalog/products/"+f.product(),null,200)).path("model");assertEquals(List.of(ProductModelService.NOTICE,ProductModelService.AI_NOTICE),json.convertValue(p.path("notices"),List.class));assertEquals(Set.of("id","url","sizeBytes","aiGenerated","sourceType","attribution","licenseName","licenseUrl","arEnabled","notices"),json.convertValue(p,Map.class).keySet());
        input=meta();input.put("actorId",1);upload(a,f,input,GlbFixtures.minimal(),400);
    }
}
