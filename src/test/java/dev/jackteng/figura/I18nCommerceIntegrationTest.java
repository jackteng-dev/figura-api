package dev.jackteng.figura;

import dev.jackteng.figura.service.*;
import dev.jackteng.figura.mapper.FulfillmentMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Author opt-in only: isolated fresh MySQL/Redis with V44, no external FX/translation services. */
@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
@SpringBootTest(properties={"shop.i18n.enabled=true","shop.fx.enabled=true"})
class I18nCommerceIntegrationTest extends FinanceIntegrationSupport {
    @org.springframework.beans.factory.annotation.Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
    @SpyBean CatalogTranslationService translations;
    @SpyBean ExchangeRateService rates;
    @SpyBean FulfillmentMapper authorization;
    @AfterEach void resetSpies(){reset(translations,rates,authorization);}
    @Override protected Fixture fixture(Client admin,int stock,int price)throws Exception {
        var ids=new HashMap<String,String>();
        for(String kind:List.of("BRAND","CATEGORY")) {
            var master=data(ok(admin,"POST","/admin/masters/"+kind,Map.of("requestId",uuid(),"expectedVersion",0,"name","I18N "+uuid(),"description","合成主檔","enabled",true,"note","獨立翻譯測試"),201)).path("current");
            ids.put(kind,master.path("id").asText());
        }
        var p=data(ok(admin,"POST","/admin/products",Map.of("title","Shop "+uuid(),"brandId",ids.get("BRAND"),"categoryId",ids.get("CATEGORY"),"description","合成商品","expectedVersion",0,"skus",List.of(Map.of("code","I18N-"+uuid(),"label","標準款","priceTwd",price,"enabled",true))),201));
        var f=new Fixture(p.path("id").asText(),p.path("skus").get(0).path("id").asText());products.add(f.product());
        if(stock>0)ok(admin,"POST","/admin/products/"+f.product()+"/skus/"+f.sku()+"/inventory/adjustments",Map.of("requestId",uuid(),"expectedVersion",0,"delta",stock,"reason","RESTOCK","note","合成測試入庫"),201);
        ok(admin,"PATCH","/admin/products/"+f.product()+"/publication",Map.of("expectedVersion",0,"published",true),200);return f;
    }
    private String path(Fixture f){return "/admin/products/"+f.product()+"/translations";}
    private Map<String,Object> product(String title,int version){return new HashMap<>(Map.of("requestId",uuid(),"expectedVersion",version,"title",title));}
    private String master(Fixture f,String column){return jdbc.queryForObject("SELECT "+column+" FROM catalog_product WHERE id=?",String.class,f.product());}
    private String effective(String currency) {
        var last=jdbc.queryForObject("SELECT MAX(effective_at) FROM exchange_rate WHERE currency=?",LocalDateTime.class,currency);
        var now=jdbc.queryForObject("SELECT CURRENT_TIMESTAMP(6)",LocalDateTime.class).withNano(0).plusSeconds(1);
        return (last!=null&&!last.isBefore(now)?last.plusSeconds(1):now).atOffset(ZoneOffset.ofHours(8)).toString();
    }
    private Map<String,Object> rate(String currency,String value) {
        return new HashMap<>(Map.of("requestId",uuid(),"currency",currency,"twdPerUnit",new BigDecimal(value),"effectiveAt",effective(currency),"note","合成參考匯率","confirmLargeChange",true));
    }
    @Test void translationReplaysOriginalResultAndChecksGlobalTargetContentLocaleAndVersion()throws Exception {
        var a=admin();var f=fixture(a,1);String path=path(f)+"/en";
        var absent=data(ok(a,"GET",path(f),null,200));assertEquals(2,absent.size());assertEquals(0,absent.get(0).path("version").asInt());assertTrue(absent.get(0).path("title").isNull());
        var body=product(" English ",0);var first=data(ok(a,"PUT",path,body,200));assertEquals("English",first.path("translation").path("title").asText());
        body.put("title","English");assertTrue(data(ok(a,"PUT",path,body,200)).path("replayed").asBoolean());
        ok(a,"PUT",path,product("second",1),200);assertEquals(first.path("translation"),data(ok(a,"PUT",path,body,200)).path("translation"));
        var changed=new HashMap<>(body);changed.put("title","different");ok(a,"PUT",path,changed,409);
        ok(a,"PUT",path(f)+"/ja",body,409);ok(a,"PUT",path(fixture(a,1))+"/en",body,409);
        ok(a,"PUT",path,product("stale",1),409);ok(a,"PUT",path(f)+"/fr",product("x",0),400);
        assertEquals(2,count("SELECT COUNT(*) FROM catalog_translation_event WHERE target_id=?",f.product()));
    }
    @Test void blankClearsTranslationsWithoutDeletingRowsAndUtf16LimitsAreEnforced()throws Exception {
        var a=admin();var f=fixture(a,0);ok(a,"PUT",path(f)+"/en",product("English",0),200);
        var cleared=data(ok(a,"PUT",path(f)+"/en",product(" \t\n",1),200));assertTrue(cleared.path("translation").path("title").isNull());assertEquals(2,cleared.path("translation").path("version").asInt());
        ok(a,"PUT",path(f)+"/en",product("😀".repeat(61),2),400);var unknown=product("x",2);unknown.put("priceTwd",1);ok(a,"PUT",path(f)+"/en",unknown,400);
        assertEquals(1,count("SELECT COUNT(*) FROM product_translation WHERE product_id=?",f.product()));
    }
    @Test void masterTranslationsHaveTheSameIdempotencyAndVersionRules()throws Exception {
        var a=admin();var f=fixture(a,0);String id=master(f,"brand_id"),path="/admin/masters/"+id+"/translations";
        var before=data(ok(a,"GET",path,null,200)).get(1);var body=Map.of("requestId",uuid(),"expectedVersion",before.path("version").asInt(),"name","合成日本語");
        ok(a,"PUT",path+"/ja",body,200);assertTrue(data(ok(a,"PUT",path+"/ja",body,200)).path("replayed").asBoolean());
        var changed=new HashMap<String,Object>(body);changed.put("requestId",uuid());ok(a,"PUT",path+"/ja",changed,409);changed.put("requestId",body.get("requestId"));changed.put("name","different");ok(a,"PUT",path+"/ja",changed,409);
    }
    @Test void keywordSearchIgnoresOneCharacterSegmentsThatNgramCannotIndex()throws Exception {
        var a=admin();var f=fixture(a,0);String title=data(ok(null,"GET","/catalog/products/"+f.product(),null,200)).path("title").asText();
        // ngram 最短 2 字：「-0」「 Ver.2」的 1 字片段若被列為必要詞，整個查詢會落空。
        for(String q:List.of(title,title+"-0",title+" .2")){
            var found=data(ok(null,"GET","/catalog/products?q="+java.net.URLEncoder.encode(q,java.nio.charset.StandardCharsets.UTF_8),null,200));
            assertEquals(1,found.path("total").asInt(),q);assertEquals(f.product(),found.path("items").get(0).path("id").asText());
        }
    }
    @Test void publicFieldFallbackSearchAndFacetsMatchOnlyRequestedLocaleIncludingMobile()throws Exception {
        var a=admin();var f=fixture(a,1);String term="Translated"+uuid().replace("-","");ok(a,"PUT",path(f)+"/en",product(term,0),200);
        var detail=data(ok(null,"GET","/catalog/products/"+f.product()+"?locale=en",null,200));assertEquals(term,detail.path("title").asText());assertEquals("合成商品",detail.path("description").asText());assertEquals("zh-Hant",detail.path("contentLocale").asText());assertTrue(detail.path("translatedFields").toString().contains("title"));
        assertEquals(detail,data(ok(null,"GET","/mobile/catalog/products/"+f.product()+"?locale=en",null,200)));
        var english=data(ok(null,"GET","/catalog/products?q="+term+"&locale=en",null,200));assertEquals(f.product(),english.path("items").get(0).path("id").asText());
        assertEquals(0,data(ok(null,"GET","/catalog/products?q="+term+"&locale=ja",null,200)).path("total").asInt());
        assertNotEquals(term,data(ok(null,"GET","/catalog/products/"+f.product()+"?locale=EN",null,200)).path("title").asText());
        for(String column:List.of("brand_id","category_id")) {
            String id=master(f,column),p="/admin/masters/"+id+"/translations";int version=data(ok(a,"GET",p,null,200)).get(0).path("version").asInt();
            ok(a,"PUT",p+"/en",Map.of("requestId",uuid(),"expectedVersion",version,"name","English "+column),200);
        }
        var full=product(term,1);full.put("description","Human description");ok(a,"PUT",path(f)+"/en",full,200);
        assertEquals("en",data(ok(null,"GET","/catalog/products/"+f.product()+"?locale=en",null,200)).path("contentLocale").asText());
        var facets=data(ok(null,"GET","/mobile/catalog/facets?q="+term+"&locale=en",null,200));assertEquals("English brand_id",facets.path("brands").get(0).path("label").asText());assertEquals("en",facets.path("brands").get(0).path("contentLocale").asText());
    }
    @Test void calendarRecommendationsAndHomeLocalizeTitlesWithMobileAliases()throws Exception {
        var a=admin();var f=fixture(a,1);String title="Calendar "+uuid();ok(a,"PUT",path(f)+"/en",product(title,0),200);
        jdbc.update("UPDATE catalog_product SET release_date=? WHERE id=?",LocalDate.now(ZoneOffset.ofHours(8)),f.product());
        var events=data(ok(null,"GET","/mobile/catalog/calendar?locale=en",null,200));boolean found=false;for(var e:events)if(e.path("productId").asText().equals(f.product())){assertEquals(title,e.path("title").asText());assertEquals("en",e.path("contentLocale").asText());found=true;}assertTrue(found);
        assertTrue(text(ok(null,"GET","/mobile/catalog/calendar.ics?locale=en",null,200)).contains(title));
        var source=fixture(a,1);jdbc.update("UPDATE catalog_product SET brand_id=? WHERE id=?",master(f,"brand_id"),source.product());var cards=data(ok(null,"GET","/mobile/catalog/products/"+source.product()+"/recommendations?locale=en",null,200));found=false;for(var c:cards)if(c.path("productId").asText().equals(f.product())){assertEquals(title,c.path("title").asText());found=true;}assertTrue(found);
        assertTrue(text(ok(null,"GET","/mobile/catalog/home-sections?locale=en",null,200)).contains(title));
    }
    @Test void seoIndexabilityDependsOnTitleAndSitemapAlternatesAreNamespaced()throws Exception {
        var a=admin();var f=fixture(a,0);String title="SEO "+uuid();ok(a,"PUT",path(f)+"/en",product(title,0),200);String route="/shop/products/"+f.product();
        var head=text(ok(null,"GET","/seo/head?path="+route+"&lang=en",null,200));assertTrue(head.contains("<html lang=\"en\">"));assertTrue(head.contains(title));assertTrue(head.contains("hreflang=\"en\""));assertTrue(head.contains("hreflang=\"x-default\""));assertTrue(head.contains(route+"?lang=en\""));assertFalse(head.contains("noindex"));
        String ja=text(ok(null,"GET","/seo/head?path="+route+"&lang=ja",null,200));assertTrue(ja.contains("noindex,follow"));assertTrue(ja.contains("href=\"https://figura.jackteng.dev"+route+"\""));
        String xml=text(ok(null,"GET","/seo/sitemap.xml",null,200));assertTrue(xml.contains("xmlns:xhtml="));assertTrue(xml.contains(route+"?lang=en</loc>"));assertFalse(xml.contains(route+"?lang=ja</loc>"));
        assertTrue(text(ok(null,"GET","/seo/sitemap-1.xml",null,200)).contains(route+"?lang=en</loc>"));
        ok(null,"GET","/seo/sitemap-0.xml",null,404);ok(null,"GET","/seo/sitemap-2147483647.xml",null,404);
        var factory=javax.xml.parsers.DocumentBuilderFactory.newInstance();factory.setNamespaceAware(true);assertTrue(factory.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8))).getElementsByTagNameNS("http://www.w3.org/1999/xhtml","link").getLength()>0);
    }
    @Test void roleTwoIsReadOnlyAndLiveGrantRevocationAlsoBlocksReplay()throws Exception {
        var a=admin();var s=staffClient();var f=fixture(a,0);var body=product("Title",0);ok(a,"PUT",path(f)+"/en",body,200);
        ok(s,"GET",path(f),null,200);ok(s,"GET","/admin/masters/"+master(f,"brand_id")+"/translations",null,200);ok(s,"GET","/admin/exchange-rates",null,200);
        ok(s,"PUT",path(f)+"/en",product("x",1),403);ok(s,"PUT","/admin/masters/"+master(f,"brand_id")+"/translations/en",Map.of("requestId",uuid(),"expectedVersion",0,"name","x"),403);ok(s,"POST","/admin/exchange-rates",rate("USD","30"),403);
        doReturn(List.of()).when(authorization).lockPermission(Integer.parseInt(a.id()),"i18n.write");ok(a,"PUT",path(f)+"/en",body,403);
        assertEquals(3,count("SELECT COUNT(*) FROM role_permission WHERE role_id=2 AND permission_id BETWEEN 426 AND 431"));
    }
    @Test void translationAuditFailureRollsBackNewRow()throws Exception {
        var a=admin();var f=fixture(a,0);doThrow(new IllegalStateException("synthetic audit failure")).when(translations).append(anyString(),anyInt(),anyString(),anyString(),anyString(),anyInt(),anyString(),any());
        ok(a,"PUT",path(f)+"/en",product("rollback",0),500);assertEquals(0,count("SELECT COUNT(*) FROM product_translation WHERE product_id=?",f.product()));assertEquals(0,count("SELECT COUNT(*) FROM catalog_translation_event WHERE target_id=?",f.product()));
    }
    @Test void concurrentTranslationRequestAddsOneVersionAndDifferentStaleCommandConflicts()throws Exception {
        var a=admin();var f=fixture(a,0);var body=product("parallel",0);var executor=Executors.newFixedThreadPool(2);var start=new CountDownLatch(1);
        try {var tasks=new ArrayList<Future<Integer>>();for(int i=0;i<2;i++)tasks.add(executor.submit(()->{start.await();return call(a,"PUT",path(f)+"/en",body).getResponse().getStatus();}));start.countDown();for(var t:tasks)assertEquals(200,t.get(30,TimeUnit.SECONDS));}
        finally{executor.shutdownNow();}
        assertEquals(1,count("SELECT COUNT(*) FROM catalog_translation_event WHERE target_id=?",f.product()));ok(a,"PUT",path(f)+"/en",product("stale",0),409);
    }
    @Test void fxIdempotencyPrecisionLargeChangeAndHistoryStayImmutable()throws Exception {
        var a=admin();var initial=rate("USD","100");var first=data(ok(a,"POST","/admin/exchange-rates",initial,200)).path("rate");
        assertTrue(data(ok(a,"POST","/admin/exchange-rates",initial,200)).path("replayed").asBoolean());var mismatch=new HashMap<>(initial);mismatch.put("note","different");ok(a,"POST","/admin/exchange-rates",mismatch,409);
        var large=rate("USD","120.000001");large.put("confirmLargeChange",false);assertTrue(text(ok(a,"POST","/admin/exchange-rates",large,409)).contains("LARGE_CHANGE_CONFIRM_REQUIRED"));large.put("confirmLargeChange",true);ok(a,"POST","/admin/exchange-rates",large,200);
        var replay=data(ok(a,"POST","/admin/exchange-rates",initial,200)).path("rate");
        // scheduled is evaluated at read time; the stored audit fields stay immutable.
        var originalFields=(com.fasterxml.jackson.databind.node.ObjectNode)first.deepCopy();originalFields.remove("scheduled");
        var replayFields=(com.fasterxml.jackson.databind.node.ObjectNode)replay.deepCopy();replayFields.remove("scheduled");assertEquals(originalFields,replayFields);
        var current=data(ok(a,"GET","/admin/exchange-rates?page=1&pageSize=1",null,200));assertEquals(1,current.path("history").path("items").size());assertTrue(current.path("history").path("total").asLong()>=2);
        assertEquals(new BigDecimal("100.00000000"),jdbc.queryForObject("SELECT twd_per_unit FROM exchange_rate WHERE id=?",BigDecimal.class,first.path("id").asText()));
        ok(a,"PUT","/admin/exchange-rates",initial,403);ok(a,"DELETE","/admin/exchange-rates",initial,403);
        for(String value:List.of("0","-1","0.1234567","0.123456789")){var invalid=rate("JPY",value);ok(a,"POST","/admin/exchange-rates",invalid,400);}
        var publicRates=data(ok(null,"GET","/catalog/exchange-rates",null,200));assertEquals("TWD",publicRates.path("base").asText());assertTrue(publicRates.path("notice").asText().contains("實際以新台幣結帳"));assertEquals(2,publicRates.path("rounding").path("USD").asInt());assertEquals(publicRates,data(ok(null,"GET","/mobile/catalog/exchange-rates",null,200)));
    }
    @Test void fxEffectiveBoundsAndExactTwentyPercentDoNotRequireConfirmation()throws Exception {
        var a=admin();ok(a,"POST","/admin/exchange-rates",rate("JPY","1"),200);var exact=rate("JPY","1.2");exact.put("confirmLargeChange",false);ok(a,"POST","/admin/exchange-rates",exact,200);
        var old=rate("JPY","1");old.put("effectiveAt","2020-01-01T00:00:00Z");ok(a,"POST","/admin/exchange-rates",old,409);
        var future=rate("JPY","1");future.put("effectiveAt",OffsetDateTime.now(ZoneOffset.UTC).plusDays(31).withNano(0).toString());ok(a,"POST","/admin/exchange-rates",future,400);
        var omitted=rate("USD","30");omitted.remove("effectiveAt"); // If current value has a future timestamp, omitted now must reject rather than move backwards.
        int expected=jdbc.queryForObject("SELECT COUNT(*) FROM exchange_rate WHERE currency='USD' AND effective_at>CURRENT_TIMESTAMP(6)",Integer.class)>0?409:200;
        ok(a,"POST","/admin/exchange-rates",omitted,expected);
    }
    @Test void concurrentSameCurrencyCommandsSerializeAndDuplicateCommandAddsOneHistoryRow()throws Exception {
        var a=admin();var body=rate("USD","30");var pool=Executors.newFixedThreadPool(2);var start=new CountDownLatch(1);
        try {var tasks=new ArrayList<Future<Integer>>();for(int i=0;i<2;i++)tasks.add(pool.submit(()->{start.await();return call(a,"POST","/admin/exchange-rates",body).getResponse().getStatus();}));start.countDown();for(var f:tasks)assertEquals(200,f.get(30,TimeUnit.SECONDS));}
        finally{pool.shutdownNow();}assertEquals(1,count("SELECT COUNT(*) FROM exchange_rate WHERE request_id=?",body.get("requestId")));
        var left=rate("USD","31");var right=rate("USD","32");right.put("effectiveAt",left.get("effectiveAt"));var writers=Executors.newFixedThreadPool(2);
        try{var l=writers.submit(()->call(a,"POST","/admin/exchange-rates",left).getResponse().getStatus());var r=writers.submit(()->call(a,"POST","/admin/exchange-rates",right).getResponse().getStatus());assertEquals(200,l.get(30,TimeUnit.SECONDS));assertEquals(200,r.get(30,TimeUnit.SECONDS));}finally{writers.shutdownNow();}
        assertEquals(2,count("SELECT COUNT(*) FROM exchange_rate WHERE request_id IN (?,?)",left.get("requestId"),right.get("requestId")));
    }
    @Test void fxAuditFailureLeavesNoNewRowAndReplaysRequireLiveGrant()throws Exception {
        var a=admin();var body=rate("USD","30");doThrow(new IllegalStateException("synthetic audit failure")).when(rates).append(anyString(),anyString(),any(),any(),anyString(),anyInt(),anyString(),anyString(),any(),anyLong());
        ok(a,"POST","/admin/exchange-rates",body,500);assertEquals(0,count("SELECT COUNT(*) FROM exchange_rate WHERE request_id=?",body.get("requestId")));reset(rates);
        ok(a,"POST","/admin/exchange-rates",body,200);doReturn(List.of()).when(authorization).lockPermission(Integer.parseInt(a.id()),"fx.write");ok(a,"POST","/admin/exchange-rates",body,403);
    }

    private void databaseTime(LocalDateTime time) {
        // MySQL's session clock also drives the service's CURRENT_TIMESTAMP(6), on this transaction's connection.
        jdbc.execute("SET timestamp="+time.toEpochSecond(ZoneOffset.ofHours(8)));
    }
    private String currentId(String endpoint)throws Exception {
        var result=data(ok(null,"GET",endpoint,null,200));
        for(var rate:result.path("rates"))if(rate.path("currency").asText().equals("JPY"))return rate.path("rateId").asText();
        return null;
    }
    @Test void futureRatesWaitForDatabaseClockThenActivateAutomaticallyWithStableTies()throws Exception {
        var a=admin();
        new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(status->{
            status.setRollbackOnly();
            try {
                // Move beyond any other test's scheduled row, without editing or deleting their history.
                var now=jdbc.queryForObject("SELECT CURRENT_TIMESTAMP(6)",LocalDateTime.class).withNano(0);
                var latest=jdbc.queryForObject("SELECT MAX(effective_at) FROM exchange_rate WHERE currency='JPY'",LocalDateTime.class);
                if(latest!=null&&!latest.isBefore(now))now=latest.withNano(0).plusSeconds(2);
                databaseTime(now);
                var initial=rate("JPY","100");initial.put("effectiveAt",now.atOffset(ZoneOffset.ofHours(8)).toString());
                var initialId=data(ok(a,"POST","/admin/exchange-rates",initial,200)).path("rate").path("id").asText();
                var at=now.plusHours(1);var future=rate("JPY","110");future.put("effectiveAt",at.atOffset(ZoneOffset.ofHours(8)).toString());
                var saved=data(ok(a,"POST","/admin/exchange-rates",future,200)).path("rate");String futureId=saved.path("id").asText();assertTrue(saved.path("scheduled").asBoolean());
                assertEquals(initialId,currentId("/catalog/exchange-rates"));assertEquals(initialId,currentId("/mobile/catalog/exchange-rates"));
                var admin=data(ok(a,"GET","/admin/exchange-rates?pageSize=50",null,200));
                assertTrue(admin.path("current").findValuesAsText("rateId").contains(initialId));assertFalse(admin.path("current").findValuesAsText("rateId").contains(futureId));
                assertTrue(admin.path("history").path("items").findValuesAsText("id").contains(futureId));
                for(var row:admin.path("history").path("items"))if(row.path("id").asText().equals(futureId))assertTrue(row.path("scheduled").asBoolean());
                var earlier=rate("JPY","111");earlier.put("effectiveAt",at.minusSeconds(1).atOffset(ZoneOffset.ofHours(8)).toString());ok(a,"POST","/admin/exchange-rates",earlier,409);
                // 121 is >20% above current 100, but only 10% above preceding scheduled 110.
                var later=rate("JPY","121");later.put("confirmLargeChange",false);later.put("effectiveAt",at.plusHours(1).atOffset(ZoneOffset.ofHours(8)).toString());
                String laterId=data(ok(a,"POST","/admin/exchange-rates",later,200)).path("rate").path("id").asText();
                databaseTime(at.minusSeconds(1));assertEquals(initialId,currentId("/catalog/exchange-rates"));
                databaseTime(at);assertEquals(futureId,currentId("/catalog/exchange-rates"));
                admin=data(ok(a,"GET","/admin/exchange-rates?pageSize=50",null,200));assertTrue(admin.path("current").findValuesAsText("rateId").contains(futureId));
                for(var row:admin.path("history").path("items"))if(row.path("id").asText().equals(futureId))assertFalse(row.path("scheduled").asBoolean());
                databaseTime(at.plusHours(1));assertEquals(laterId,currentId("/catalog/exchange-rates"));
                var tie=rate("JPY","122");tie.put("effectiveAt",later.get("effectiveAt"));
                String tieId=data(ok(a,"POST","/admin/exchange-rates",tie,200)).path("rate").path("id").asText();assertEquals(tieId,currentId("/catalog/exchange-rates"));
                var earliest=jdbc.queryForObject("SELECT MIN(effective_at) FROM exchange_rate WHERE currency='JPY'",LocalDateTime.class);
                databaseTime(earliest.minusSeconds(1));
                assertNull(currentId("/catalog/exchange-rates"));
                assertNull(currentId("/mobile/catalog/exchange-rates"));
                admin=data(ok(a,"GET","/admin/exchange-rates?pageSize=50",null,200));
                assertFalse(admin.path("current").findValuesAsText("currency").contains("JPY"));
            } catch(Exception e) {throw new RuntimeException(e);}
            finally {jdbc.execute("SET timestamp=0");}
        });
    }
}
