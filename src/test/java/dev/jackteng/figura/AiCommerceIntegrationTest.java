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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Explicit opt-in only. This task compiles these tests without accessing DB/Redis. */
@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
@SpringBootTest(properties={"shop.ai.enabled=true","shop.ai.support-enabled=true","shop.ai.image-search-enabled=true","shop.ai.index-worker-enabled=true","shop.ai.index-delay-ms=3600000","shop.ai.embed-model=fake-embed","shop.ai.chat-model=fake-chat","shop.ai.chat-timeout=300ms","shop.ai.semantic-min-score=0.0",
        // Several staff generations per test; the per-account limit itself is covered by AiAdminGenerationGuardTest.
        "shop.ai.staff-generations-per-minute=1000"})
class AiCommerceIntegrationTest extends FinanceIntegrationSupport {
    private static LocalOllama fake;
    @DynamicPropertySource static void ai(DynamicPropertyRegistry registry)throws Exception{fake=new LocalOllama();registry.add("shop.ai.base-url",fake::url);}
    @AfterAll static void stop(){if(fake!=null)fake.close();}
    @Autowired AiIndexJob job;
    @Autowired AiPublicService publicAi;
    @Autowired AiRateLimiter rate;
    @Autowired OllamaAiProvider provider;
    @Autowired AiAdminService aiAdmin;
    @SpyBean AiIndexStore index;
    @SpyBean FulfillmentMapper authorization;
    @SpyBean OpsService opsReports;
    @SpyBean CommerceReportService commerceReports;
    @MockBean ImageObjectStore objects;
    private final List<String> policySlugs=new ArrayList<>();private final Set<String> rateKeys=new HashSet<>();private final List<AiIndexStore.Cover> ownCovers=new ArrayList<>();
    @BeforeEach void resetFake(){fake.reset();org.springframework.test.util.ReflectionTestUtils.setField(provider,"breakers",new java.util.EnumMap<>(java.util.Map.of(AiSettings.Role.CHAT,new AiCircuitBreaker(),AiSettings.Role.EMBED,new AiCircuitBreaker())));doReturn(List.of()).when(index).pendingProducts(anyString());doReturn(List.of()).when(index).policies();doReturn(List.of()).when(index).pendingCovers();}
    @AfterEach void cleanupAi(){
        reset(index,authorization,objects,opsReports,commerceReports);for(String slug:policySlugs){jdbc.update("DELETE FROM ai_knowledge_chunk WHERE slug=?",slug);jdbc.update("DELETE FROM site_page WHERE slug=?",slug);}
        for(String id:products){jdbc.update("DELETE FROM product_embedding WHERE product_id=?",id);jdbc.update("DELETE FROM product_image_signature WHERE product_id=?",id);}
        for(String kind:List.of("semantic","support","image"))rateKeys.add("shop:ai:rl:"+kind+":ip:"+PushDeviceCipher.hash("127.0.0.1"));for(String owner:customers)rateKeys.add("shop:ai:rl:support:customer:"+owner);if(!rateKeys.isEmpty())redis.delete(rateKeys);
    }
    private AiIndexStore.Product indexed(Fixture f){var source=index.product(f.product());assertNotNull(source);assertTrue(index.saveProduct(source,"fake-embed",LocalOllama.hashVector(source.text())));return source;}
    private AiIndexStore.Policy policy(String text)throws Exception{
        String slug="p7-"+uuid().replace("-","");policySlugs.add(slug);
        jdbc.update("INSERT INTO site_page(slug,kind,status,draft_title,draft_body,published_title,published_body,published_revision,published_at) VALUES(?,'POLICY','DRAFT','UNPUBLISHED_SECRET','DRAFT_SECRET','合成政策',?,1,CURRENT_TIMESTAMP(6))",slug,text);
        var p=new AiIndexStore.Policy(slug,"合成政策",1,text);doReturn(List.of(p)).when(index).policies();var chunks=AiChunks.split(p.title()+"\n\n"+text);for(int i=0;i<chunks.size();i++)index.saveChunk(p,i,chunks.get(i),"fake-embed",LocalOllama.hashVector(chunks.get(i)));return p;
    }
    private JsonNode ask(String question)throws Exception{return data(ok(guest(),"POST","/support/ai/ask",Map.of("question",question),200));}
    @Test void semanticHitAndMobileUsePublicProjectionAndExcludeUnpublished()throws Exception{
        var a=admin();var f=fixture(a,1);var source=indexed(f);
        fake.embedding=s->LocalOllama.hashVector(source.text());
        for(String path:List.of("/catalog/semantic-search","/mobile/catalog/semantic-search")){var response=data(ok(null,"GET",path+"?q=Shop",null,200));assertEquals("SEMANTIC",response.path("mode").asText());assertTrue(response.path("items").toString().contains(f.product()));assertFalse(response.toString().contains("vector"));assertFalse(response.toString().contains("score"));}
        fake.embedding=LocalOllama::hashVector;
        jdbc.update("UPDATE catalog_product SET status='DRAFT' WHERE id=?",f.product());assertFalse(publicAi.semantic("合成商品",40).items().stream().anyMatch(p->p.id().equals(f.product())));
    }
    @Test void notIndexedAndModelMismatchFallbackToKeyword()throws Exception{
        var a=admin();var f=fixture(a,1);doReturn(List.of()).when(index).vectors("fake-embed");assertEquals("NOT_INDEXED",publicAi.semantic("Shop",20).fallbackReason());indexed(f);jdbc.update("UPDATE product_embedding SET model='old-model' WHERE product_id=?",f.product());doCallRealMethod().when(index).vectors("fake-embed");assertFalse(index.vectors("fake-embed").stream().anyMatch(v->v.id().equals(f.product())));
    }
    @Test void vectorCacheReloadsWhenPublishedSetIsSwappedWithSameCountAndLatestTime()throws Exception{
        var a=admin();var pa=fixture(a,1);var pb=fixture(a,1);var pc=fixture(a,1);indexed(pa);indexed(pb);indexed(pc);
        jdbc.update("UPDATE product_embedding SET updated_at='2026-01-01 00:00:00' WHERE product_id IN (?,?)",pa.product(),pb.product());
        jdbc.update("UPDATE product_embedding SET updated_at='2026-01-02 00:00:00' WHERE product_id=?",pc.product());
        jdbc.update("UPDATE catalog_product SET status='DRAFT' WHERE id=?",pb.product());
        assertTrue(index.vectors("fake-embed").stream().anyMatch(v->v.id().equals(pa.product())));
        jdbc.update("UPDATE catalog_product SET status='DRAFT' WHERE id=?",pa.product());jdbc.update("UPDATE catalog_product SET status='PUBLISHED' WHERE id=?",pb.product());
        var ids=index.vectors("fake-embed").stream().map(AiIndexStore.Vector::id).toList();
        assertTrue(ids.contains(pb.product()));assertFalse(ids.contains(pa.product()));
    }
    @Test void unavailableFallsBackAndCircuitStopsFurtherCalls()throws Exception{
        var f=fixture(admin(),1);indexed(f);fake.status=500;int before=fake.embeds.size();for(int i=0;i<4;i++)assertEquals("UNAVAILABLE",publicAi.semantic("Shop",20).fallbackReason());assertEquals(3,fake.embeds.size()-before);
    }
    @Test void indexJobSkipsUnchangedAndRebuildsModelWhileRejectingContentRace()throws Exception{
        var f=fixture(admin(),1);var source=index.product(f.product());doReturn(List.of(source)).when(index).pendingProducts("fake-embed");job.runOnce();assertEquals(1,count("SELECT COUNT(*) FROM product_embedding WHERE product_id=? AND model='fake-embed'",f.product()));
        doCallRealMethod().when(index).pendingProducts(anyString());assertFalse(index.pendingProducts("fake-embed").stream().anyMatch(p->p.id().equals(f.product())));assertTrue(index.pendingProducts("changed-model").stream().anyMatch(p->p.id().equals(f.product())));
        var timestamp=jdbc.queryForObject("SELECT updated_at FROM product_embedding WHERE product_id=?",Object.class,f.product());doReturn(List.of(source)).when(index).pendingProducts("fake-embed");fake.beforeEmbed=()->jdbc.update("UPDATE catalog_product SET description='new-public-description' WHERE id=?",f.product());job.runOnce();assertEquals(timestamp,jdbc.queryForObject("SELECT updated_at FROM product_embedding WHERE product_id=?",Object.class,f.product()));
        jdbc.update("UPDATE catalog_product SET status='DRAFT' WHERE id=?",f.product());assertNull(index.product(f.product()));assertFalse(index.saveProduct(source,"fake-embed",LocalOllama.hashVector(source.text())));
    }
    @Test void ragOnlyUsesCurrentPublishedPolicyNeverDraftOrHelpText()throws Exception{
        var p=policy("合成政策配送原文合成政策配送原文");String stale=uuid();jdbc.update("INSERT INTO ai_knowledge_chunk(id,slug,revision,ordinal,text,content_sha256,model,vector) VALUES(?,?,2,0,'STALE_SECRET',?,'fake-embed',?)",stale,p.slug(),AiIndexStore.sha("STALE_SECRET"),AiVectors.encode(LocalOllama.hashVector("STALE_SECRET")));
        for(String kind:List.of("HELP","POLICY")){String slug="p7-"+uuid().replace("-","");policySlugs.add(slug);if(kind.equals("HELP"))jdbc.update("INSERT INTO site_page(slug,kind,draft_title,draft_body,published_title,published_body,published_revision,published_at) VALUES(?,'HELP','HELP_SECRET','HELP_SECRET','HELP_SECRET','HELP_SECRET',1,CURRENT_TIMESTAMP(6))",slug);else jdbc.update("INSERT INTO site_page(slug,kind,draft_title,draft_body) VALUES(?,'POLICY','DRAFT_ONLY_SECRET','DRAFT_ONLY_SECRET')",slug);String secret=kind.equals("HELP")?"HELP_SECRET":"DRAFT_ONLY_SECRET";jdbc.update("INSERT INTO ai_knowledge_chunk(id,slug,revision,ordinal,text,content_sha256,model,vector) VALUES(?,?,1,0,?,?,'fake-embed',?)",uuid(),slug,secret,AiIndexStore.sha(secret),AiVectors.encode(LocalOllama.hashVector("合成政策配送原文")));}
        var result=ask("合成政策配送原文");assertTrue(result.path("answered").asBoolean());assertEquals(1,result.path("citations").get(0).path("revision").asInt());String prompt=fake.chats.toString();assertFalse(prompt.contains("DRAFT_SECRET"));assertFalse(prompt.contains("UNPUBLISHED_SECRET"));assertFalse(prompt.contains("STALE_SECRET"));assertFalse(prompt.contains("HELP_SECRET"));assertFalse(prompt.contains("DRAFT_ONLY_SECRET"));assertTrue(prompt.contains("合成政策配送原文"));index.cleanChunks();assertEquals(0,count("SELECT COUNT(*) FROM ai_knowledge_chunk WHERE id=?",stale));
    }
    @Test void ragNoRetrievedChunksNeverCallsChatAndInvalidOutputsReturnUnanswered()throws Exception{
        doReturn(List.of()).when(index).chunks(anyString());assertFalse(ask("沒有可用政策").path("answered").asBoolean());assertTrue(fake.chats.isEmpty());doCallRealMethod().when(index).chunks(anyString());policy("合成政策配送原文");
        for(String output:List.of("{\"answer\":\"forged\",\"usedChunkIds\":[\"injected-id\"]}","{\"answer\":\"\",\"usedChunkIds\":[]}","invalid JSON")){fake.chat=r->output;assertFalse(ask("合成政策配送原文").path("answered").asBoolean());}
    }
    @Test void ragLowSimilarityAndPolicyPublicationDuringChatReturnUnanswered()throws Exception{
        var p=policy("合成政策配送原文");doCallRealMethod().when(index).policies();fake.embedding=s->new float[]{-1};assertFalse(ask("合成政策配送原文").path("answered").asBoolean());assertTrue(fake.chats.isEmpty());fake.embedding=LocalOllama::hashVector;
        var responder=fake.chat;fake.chat=r->{jdbc.update("UPDATE site_page SET published_revision=2,published_body='新版政策' WHERE slug=?",p.slug());return responder.apply(r);};assertFalse(ask("合成政策配送原文").path("answered").asBoolean());
    }
    @Test void chatTimeoutFailsClosedWithoutDraftWrite()throws Exception{
        var a=admin();fake.delayMs=1000;String request=uuid();ok(a,"POST","/admin/ai/product-drafts",Map.of("requestId",request,"notes","合成事實"),503);assertEquals(0,count("SELECT COUNT(*) FROM ai_product_draft WHERE request_id=?",request));String ops=uuid();ok(a,"POST","/admin/ai/ops-questions",Map.of("requestId",ops,"question","合成問題"),503);assertEquals(0,count("SELECT COUNT(*) FROM ai_ops_query WHERE request_id=?",ops));
    }
    @Test void draftReplayConflictAndConcurrentReplayNeverChangeProducts()throws Exception{
        var a=admin();var f=fixture(a,1);var before=jdbc.queryForMap("SELECT * FROM catalog_product WHERE id=?",f.product());String request=uuid();var input=Map.of("requestId",request,"productId",f.product(),"notes","合成事實");var first=data(ok(a,"POST","/admin/ai/product-drafts",input,200));int calls=fake.chats.size();assertEquals(first,data(ok(a,"POST","/admin/ai/product-drafts",input,200)));assertEquals(calls,fake.chats.size());ok(a,"POST","/admin/ai/product-drafts",Map.of("requestId",request,"productId",f.product(),"notes","不同事實"),409);assertEquals(before,jdbc.queryForMap("SELECT * FROM catalog_product WHERE id=?",f.product()));assertEquals(1,count("SELECT COUNT(*) FROM ai_product_draft WHERE request_id=?",request));assertTrue(data(ok(a,"GET","/admin/ai/product-drafts?productId="+f.product(),null,200)).path("items").get(0).has("actorUsername"));
    }
    @Test void imageSearchRanksMatchingColourAndExcludesOldCoverOrUnpublished()throws Exception{
        var a=admin();var red=fixture(a,1);var blue=fixture(a,1);byte[] r=image(Color.RED),b=image(Color.BLUE);cover(red,r);cover(blue,b);job.runOnce();var found=data(imageRequest(guest(),r,200));assertEquals(red.product(),found.path("items").get(0).path("id").asText());jdbc.update("UPDATE catalog_product SET status='DRAFT' WHERE id=?",red.product());assertFalse(data(imageRequest(guest(),r,200)).path("items").toString().contains(red.product()));jdbc.update("DELETE FROM product_image_cover WHERE product_id=?",blue.product());assertFalse(data(imageRequest(guest(),r,200)).path("items").toString().contains(blue.product()));
    }
    @Test void concurrentDraftRequestsReturnOneRecordAndActorMismatchIs409()throws Exception{
        var a=admin();var actor=new dev.jackteng.figura.pojo.CustomUserDetails("ignored",Integer.parseInt(a.id()),List.of());String request=uuid();var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        try {var results=pool.invokeAll(List.<java.util.concurrent.Callable<AiAdminService.Draft>>of(()->aiAdmin.createDraft(actor,request,null,"合成事實"),()->aiAdmin.createDraft(actor,request,null,"合成事實")));assertEquals(results.get(0).get(10,java.util.concurrent.TimeUnit.SECONDS).id(),results.get(1).get(10,java.util.concurrent.TimeUnit.SECONDS).id());}finally{pool.shutdownNow();}
        assertEquals(1,count("SELECT COUNT(*) FROM ai_product_draft WHERE request_id=?",request));
        var s=staffClient();int staffId=Integer.parseInt(s.id());doReturn(List.of(417)).when(authorization).lockPermission(staffId,"ai.product-drafts.create");var other=new dev.jackteng.figura.pojo.CustomUserDetails("ignored",staffId,List.of());var failure=assertThrows(org.springframework.web.server.ResponseStatusException.class,()->aiAdmin.createDraft(other,request,null,"合成事實"));assertEquals(409,failure.getStatusCode().value());
    }
    private byte[] image(Color c)throws Exception{var image=new BufferedImage(18,16,BufferedImage.TYPE_INT_RGB);var g=image.createGraphics();g.setColor(c);g.fillRect(0,0,18,16);g.dispose();var out=new ByteArrayOutputStream();javax.imageio.ImageIO.write(image,"png",out);return out.toByteArray();}
    private void cover(Fixture f,byte[] bytes){String id=uuid(),key="p7-test/"+id;String sha=ImageDecoder.sha(bytes);jdbc.update("INSERT INTO product_image_asset(id,product_id,object_key,sha256,source_sha256,content_type,alt,width,height,size_bytes) VALUES(?,?,?,?,?,'image/png','合成圖片',18,16,?)",id,f.product(),key,sha,sha,bytes.length);jdbc.update("INSERT INTO product_image_cover(product_id,image_id) VALUES(?,?)",f.product(),id);when(objects.get(key)).thenReturn(bytes);ownCovers.add(new AiIndexStore.Cover(f.product(),id,key));doReturn(ownCovers).when(index).pendingCovers();}
    private MvcResult imageRequest(Client c,byte[] bytes,int status)throws Exception{var r=mvc.perform(multipart("/figura/api/catalog/image-search").file(new MockMultipartFile("file","test.png","image/png",bytes)).header("Content-Length",bytes.length+1024).contextPath("/figura").servletPath("/api/catalog/image-search").cookie(c.cookies().toArray(jakarta.servlet.http.Cookie[]::new)).header("X-XSRF-TOKEN",c.csrf())).andReturn();assertEquals(status,r.getResponse().getStatus(),text(r));return r;}
    @Test void imageDecoderRejectsBadContentAndPublicPostsRequireCsrfIncludingMobile()throws Exception{
        imageRequest(guest(),new byte[]{1,2,3},400);for(String path:List.of("/support/ai/ask","/mobile/support/ai/ask"))ok(null,"POST",path,Map.of("question","合成問題"),403);ok(guest(),"POST","/mobile/support/ai/ask",Map.of("question","合成問題"),200);var r=mvc.perform(multipart("/figura/api/catalog/image-search").file(new MockMultipartFile("file","x.png","image/png",image(Color.RED))).header("Content-Length",image(Color.RED).length+1024).contextPath("/figura").servletPath("/api/catalog/image-search")).andReturn();assertEquals(403,r.getResponse().getStatus());
    }
    @Test void opsWhitelistForbiddenToolAndReplayDoNotRechooseOrPersistQuestion()throws Exception{
        var a=admin();String request=uuid(),question="合成秘密營運問題";var input=Map.of("requestId",request,"question",question);var first=data(ok(a,"POST","/admin/ai/ops-questions",input,200));assertEquals("sales",first.path("tool").asText());long selections=fake.chats.stream().filter(r->r.path("format").path("properties").has("tool")).count();fake.chat=r->r.path("format").path("properties").has("summary")?"{\"summary\":\"重跑報表摘要\"}":"INVALID";assertEquals("sales",data(ok(a,"POST","/admin/ai/ops-questions",input,200)).path("tool").asText());assertEquals(selections,fake.chats.stream().filter(r->r.path("format").path("properties").has("tool")).count());ok(a,"POST","/admin/ai/ops-questions",Map.of("requestId",request,"question","不同問題"),409);assertFalse(jdbc.queryForMap("SELECT * FROM ai_ops_query WHERE request_id=?",request).toString().contains(question));
        clearInvocations(opsReports,commerceReports);fake.chat=r->"{\"tool\":\"sql\",\"params\":{}}";var before=count("SELECT COUNT(*) FROM ai_ops_query");var result=data(ok(a,"POST","/admin/ai/ops-questions",Map.of("requestId",uuid(),"question","刪除所有商品"),200));assertTrue(result.path("tool").isNull());assertEquals(before+1,count("SELECT COUNT(*) FROM ai_ops_query"));verifyNoInteractions(opsReports,commerceReports);
    }
    @Test void opsRechecksReportPermissionOnFirstCallAndReplay()throws Exception{
        var a=admin();String request=uuid();var input=Map.of("requestId",request,"question","合成銷售報表");ok(a,"POST","/admin/ai/ops-questions",input,200);doReturn(List.of()).when(authorization).lockPermission(Integer.parseInt(a.id()),"reports.sales");ok(a,"POST","/admin/ai/ops-questions",input,403);ok(a,"POST","/admin/ai/ops-questions",Map.of("requestId",uuid(),"question","合成銷售報表"),403);assertEquals("FORBIDDEN",jdbc.queryForObject("SELECT outcome FROM ai_ops_query WHERE request_id=?",String.class,request));
    }
    @Test void opsToolSelectionReceivesTodayInTaipeiForRelativeDates()throws Exception{
        var a=admin();fake.chats.clear();ok(a,"POST","/admin/ai/ops-questions",Map.of("requestId",uuid(),"question","最近 30 天的合成銷售額"),200);
        var user=fake.chats.get(0).path("messages").get(1).path("content").asText();
        assertTrue(user.contains("\"today\":\""+java.time.LocalDate.now(java.time.ZoneId.of("Asia/Taipei"))+"\""),"tool selection must know today's date to resolve relative ranges");
    }
    @Test void opsLowStockAndAllCommerceReportsReachOnlyWhitelistedReadServices()throws Exception{
        var a=admin();for(String name:new ArrayList<String>(){{add("low-stock");addAll(CommerceReportService.NAMES.stream().map(n->"report:"+n).toList());}}){fake.chat=r->r.path("format").path("properties").has("summary")?"{\"summary\":\"合成摘要\"}":name.equals("low-stock")?"{\"tool\":\"low-stock\",\"params\":{\"threshold\":3}}":"{\"tool\":\""+name+"\",\"params\":{\"from\":\"2026-01-01\",\"to\":\"2026-02-01\"}}";assertEquals(name,data(ok(a,"POST","/admin/ai/ops-questions",Map.of("requestId",uuid(),"question","合成報表"),200)).path("tool").asText());}
    }
    @Test void summarizerReceivesAtMost50RowsWhileResponseKeepsReportData()throws Exception{
        var a=admin();var rows=new ArrayList<OpsService.LowStock>();for(int i=0;i<60;i++)rows.add(new OpsService.LowStock(uuid(),"合成商品","PUBLISHED",uuid(),"款式",1,0,1));doReturn(rows).when(opsReports).lowStock(3);
        fake.chat=r->r.path("format").path("properties").has("summary")?"{\"summary\":\"合成摘要\"}":"{\"tool\":\"low-stock\",\"params\":{\"threshold\":3}}";var response=data(ok(a,"POST","/admin/ai/ops-questions",Map.of("requestId",uuid(),"question","合成低庫存"),200));assertEquals(60,response.path("data").size());var summaryRequest=fake.chats.get(fake.chats.size()-1);var prompt=json.readTree(summaryRequest.path("messages").get(1).path("content").asText());assertEquals(50,prompt.path("data").size());
    }
    @Test void staffGetsOnlyStatusAndDraftReadPermissions()throws Exception{var s=staffClient();ok(s,"GET","/admin/ai/status",null,200);ok(s,"GET","/admin/ai/product-drafts",null,200);ok(s,"POST","/admin/ai/product-drafts",Map.of("requestId",uuid(),"notes","合成事實"),403);ok(s,"POST","/admin/ai/ops-questions",Map.of("requestId",uuid(),"question","合成問題"),403);assertEquals(2,count("SELECT COUNT(*) FROM role_permission WHERE role_id=2 AND permission_id BETWEEN 416 AND 419"));}
    @Test void redisLimitsSemanticImageAndSupportAndAddsCustomerBudget()throws Exception{
        for(int i=0;i<30;i++)ok(null,"GET","/catalog/semantic-search?q=Shop",null,200);assertEquals("RATE_LIMITED",data(ok(null,"GET","/catalog/semantic-search?q=Shop",null,200)).path("fallbackReason").asText());var guest=guest();for(int i=0;i<10;i++)ok(guest,"POST","/support/ai/ask",Map.of("question","合成問題"),200);ok(guest,"POST","/support/ai/ask",Map.of("question","合成問題"),429);for(int i=0;i<10;i++)imageRequest(guest,new byte[]{0},400);imageRequest(guest,new byte[]{0},429);
        var c=customer();for(int i=0;i<11;i++){String ip="p7-"+c.id()+"-"+i;rateKeys.add("shop:ai:rl:support:ip:"+PushDeviceCipher.hash(ip));if(i<10)rate.check("support",ip,c.id());else {var e=assertThrows(org.springframework.web.server.ResponseStatusException.class,()->rate.check("support",ip,c.id()));assertEquals(429,e.getStatusCode().value());}}
    }
}
