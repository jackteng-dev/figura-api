package dev.jackteng.figura;

import com.sun.net.httpserver.HttpServer;
import dev.jackteng.figura.service.ExchangeRateService;
import dev.jackteng.figura.service.FxAutoUpdater;
import dev.jackteng.figura.service.FxAutoUpdater.Outcome;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated DB only. Both FX sources are a loopback fake; no external request is made. */
@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
@SpringBootTest(properties={"shop.fx.enabled=true","shop.fx.auto.enabled=true","shop.fx.auto.actor-username=shop_admin","shop.fx.auto.attempts=2","shop.fx.auto.timeout=2s","shop.fx.auto.cron=-",
    // Baselines below are staff (manual) rates; the manual hold is tested separately by enabling it at run time.
    "shop.fx.auto.manual-hold=0s",
    // The loopback fakes speak the ExchangeRate-API format first; plain HTTP to loopback must be allowed explicitly.
    "shop.fx.auto.source=er-api","shop.fx.auto.allow-loopback-http=true",
    // Never reach the real currency-api fallback host from tests; the fallback test sets a loopback one.
    "shop.fx.auto.fallback-url=","shop.fx.auto.cross-check-fallback-url="})
@org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc(print=org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE) @org.springframework.test.context.ActiveProfiles("demo")
class FxAutoUpdaterIntegrationTest extends ShopIntegrationSupport {
    static final HttpServer server;static final AtomicReference<String> primary=new AtomicReference<>(),secondary=new AtomicReference<>();static final AtomicInteger primaryStatus=new AtomicInteger(200),primaryCalls=new AtomicInteger();
    static final AtomicReference<String> fallback=new AtomicReference<>();static final java.util.concurrent.atomic.AtomicBoolean secondaryDown=new java.util.concurrent.atomic.AtomicBoolean();
    static {
        try{server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);}catch(Exception e){throw new ExceptionInInitializerError(e);}
        server.createContext("/er",x->{primaryCalls.incrementAndGet();byte[] b=primary.get().getBytes(StandardCharsets.UTF_8);x.sendResponseHeaders(primaryStatus.get(),b.length);x.getResponseBody().write(b);x.close();});
        server.createContext("/cur-fallback",x->{byte[] b=fallback.get().getBytes(StandardCharsets.UTF_8);x.sendResponseHeaders(200,b.length);x.getResponseBody().write(b);x.close();});
        server.createContext("/cur",x->{if(secondaryDown.get()){x.sendResponseHeaders(503,-1);x.close();return;}byte[] b=secondary.get().getBytes(StandardCharsets.UTF_8);x.sendResponseHeaders(200,b.length);x.getResponseBody().write(b);x.close();});
        server.start();
    }
    @DynamicPropertySource static void urls(DynamicPropertyRegistry r){
        r.add("shop.fx.auto.url",()->"http://127.0.0.1:"+server.getAddress().getPort()+"/er");
        r.add("shop.fx.auto.cross-check-url",()->"http://127.0.0.1:"+server.getAddress().getPort()+"/cur");
    }
    @AfterAll static void stop(){server.stop(0);}
    @Autowired FxAutoUpdater updater;
    @Autowired org.springframework.core.env.ConfigurableEnvironment environment;

    private static String er(double usdPerTwd,double jpyPerTwd,Instant time){return "{\"result\":\"success\",\"base_code\":\"TWD\",\"time_last_update_unix\":"+time.getEpochSecond()+",\"rates\":{\"USD\":"+usdPerTwd+",\"JPY\":"+jpyPerTwd+"}}";}
    private static String cur(double usdPerTwd,double jpyPerTwd){return "{\"date\":\""+LocalDate.now(ZoneOffset.UTC)+"\",\"twd\":{\"usd\":"+usdPerTwd+",\"jpy\":"+jpyPerTwd+"}}";}
    private long rows(){return jdbc.queryForObject("SELECT COUNT(*) FROM exchange_rate",Long.class);}
    private void baseline(String currency,String value)throws Exception{
        var last=jdbc.queryForObject("SELECT MAX(effective_at) FROM exchange_rate WHERE currency=?",LocalDateTime.class,currency);
        var now=jdbc.queryForObject("SELECT CURRENT_TIMESTAMP(6)",LocalDateTime.class).withNano(0).plusSeconds(1);
        var at=(last!=null&&!last.isBefore(now)?last.plusSeconds(1):now);
        // Wait until the baseline is in effect so automation compares against it.
        ok(admin(),"POST","/admin/exchange-rates",new HashMap<>(Map.of("requestId",uuid(),"currency",currency,"twdPerUnit",new BigDecimal(value),"effectiveAt",at.atOffset(ZoneOffset.ofHours(8)).toString(),"note","合成基準匯率","confirmLargeChange",true)),200);
        while(jdbc.queryForObject("SELECT CURRENT_TIMESTAMP(6)",LocalDateTime.class).isBefore(at))Thread.sleep(200);
    }

    @Test void appliesWithinBandIsIdempotentAndShowsSourcePublicly()throws Exception{
        baseline("USD","33.000000");baseline("JPY","0.205000");
        primary.set(er(0.0303,4.86,Instant.now().minusSeconds(3600)));secondary.set(cur(0.03031,4.861));
        long before=rows();var run=updater.runOnce();
        assertEquals(Outcome.APPLIED,run.outcome(),run.toString());assertEquals(before+2,rows());
        var usd=jdbc.queryForMap("SELECT twd_per_unit,note,created_by FROM exchange_rate WHERE currency='USD' ORDER BY sequence_no DESC LIMIT 1");
        assertEquals(new BigDecimal("33.003300"),((BigDecimal)usd.get("twd_per_unit")).setScale(6));
        assertTrue(((String)usd.get("note")).startsWith(ExchangeRateService.AUTO_NOTE_PREFIX+"ExchangeRate-API (https://www.exchangerate-api.com)｜資料時間 "),usd.get("note").toString());
        assertTrue(((String)usd.get("note")).contains("交叉核對 fawazahmed0 currency-api"));
        assertEquals(jdbc.queryForObject("SELECT id FROM user WHERE username='shop_admin'",Integer.class),((Number)usd.get("created_by")).intValue());
        var again=updater.runOnce();assertEquals(before+2,rows(),"same source data replays the same request ids");assertNotEquals(Outcome.APPLIED,again.outcome());
        var pub=data(ok(guest(),"GET","/catalog/exchange-rates",null,200)).path("rates");
        var usdView=new ArrayList<com.fasterxml.jackson.databind.JsonNode>();pub.forEach(r->{if(r.path("currency").asText().equals("USD"))usdView.add(r);});
        assertEquals("ExchangeRate-API",usdView.get(0).path("source").asText());assertEquals("https://www.exchangerate-api.com",usdView.get(0).path("sourceUrl").asText());
        assertFalse(pub.toString().contains("合成"),"staff notes are not public");
        var admin=data(ok(admin(),"GET","/admin/exchange-rates?page=1&pageSize=5",null,200)).path("auto");
        assertTrue(admin.path("enabled").asBoolean());assertEquals("er-api",admin.path("source").asText());assertFalse(admin.toString().contains("127.0.0.1"),"no URLs in status");
    }
    @Test void largeMoveMismatchStaleAndOutageWriteNothing()throws Exception{
        baseline("USD","33.000000");baseline("JPY","0.205000");long before=rows();
        primary.set(er(0.0250,4.86,Instant.now()));secondary.set(cur(0.0250,4.86));// USD 40 TWD: +21%
        assertEquals(Outcome.LARGE_CHANGE_REVIEW,updater.runOnce().outcome());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM exchange_rate",Long.class)-before,"JPY within band is applied, USD is left for review");
        before=rows();
        primary.set(er(0.0303,4.86,Instant.now()));secondary.set(cur(0.0320,4.86));// sources disagree by >2%
        assertEquals(Outcome.CROSS_CHECK_MISMATCH,updater.runOnce().outcome());assertEquals(before,rows());
        primary.set(er(0.0303,4.86,Instant.now().minus(Duration.ofDays(5))));
        assertEquals(Outcome.STALE,updater.runOnce().outcome());assertEquals(before,rows());
        primaryStatus.set(503);primaryCalls.set(0);
        assertEquals(Outcome.FETCH_FAILED,updater.runOnce().outcome());assertEquals(before,rows());assertEquals(2,primaryCalls.get(),"retried up to the configured attempts");
        primaryStatus.set(200);
        primary.set(er(0.0303,0.000001,Instant.now()));// JPY implausible (unit mix-up): malformed data, not an outage
        primaryCalls.set(0);assertEquals(Outcome.INVALID_DATA,updater.runOnce().outcome());assertEquals(before,rows());
        assertEquals(1,primaryCalls.get(),"a malformed answer is not retried");
    }
    /** Item D: a rate staff entered recently always wins; automation leaves it in place and says so. */
    @Test void recentManualRateIsNeverReplacedAutomatically()throws Exception{
        baseline("USD","32.000000");baseline("JPY","0.200000");
        var hold=new org.springframework.core.env.MapPropertySource("manual-hold-on",Map.of("shop.fx.auto.manual-hold","7d"));
        environment.getPropertySources().addFirst(hold);
        try{
            primary.set(er(0.03122,4.99,Instant.now().minusSeconds(3600)));secondary.set(cur(0.03123,4.991));
            long before=rows();var run=updater.runOnce();
            assertEquals(Outcome.MANUAL_HOLD,run.outcome(),run.toString());assertEquals(before,rows(),"nothing written over a recent manual rate");
            assertTrue(run.perCurrency().get("USD").startsWith("MANUAL_HOLD"));
            assertEquals("7d",updater.status().manualHold());
        }finally{environment.getPropertySources().remove("manual-hold-on");}
        // Hold off (0s): the same quote now applies.
        assertEquals(Outcome.APPLIED,updater.runOnce().outcome());
    }
    @Test void alertOutcomesAreTheOnesThatNeedAPerson(){
        assertTrue(FxAutoUpdater.ALERT.containsAll(java.util.EnumSet.of(Outcome.FETCH_FAILED,Outcome.STALE,Outcome.CROSS_CHECK_MISMATCH,Outcome.LARGE_CHANGE_REVIEW,Outcome.INVALID_DATA,Outcome.NO_ACTOR)));
        assertFalse(FxAutoUpdater.ALERT.contains(Outcome.APPLIED));assertFalse(FxAutoUpdater.ALERT.contains(Outcome.MANUAL_HOLD));assertFalse(FxAutoUpdater.ALERT.contains(Outcome.UNCHANGED));
    }
    private void withProperty(String key,String value,Runnable body){
        var source=new org.springframework.core.env.MapPropertySource("test-"+key,Map.of(key,value));environment.getPropertySources().addFirst(source);
        try{body.run();}finally{environment.getPropertySources().remove("test-"+key);}
    }
    @Test void manualPriorityIsForeverByDefaultButLargeMovesStillAlert()throws Exception{
        baseline("USD","32.000000");baseline("JPY","0.200000");
        withProperty("shop.fx.auto.manual-hold","forever",()->{
            primary.set(er(0.03122,4.99,Instant.now().minusSeconds(3600)));secondary.set(cur(0.03123,4.991));
            long before=rows();assertEquals(Outcome.MANUAL_HOLD,updater.runOnce().outcome());assertEquals(before,rows());
            // 36 vs 32 (+12.5%): refused AND reported, even though the manual rate would have held anyway.
            primary.set(er(1/36.0,1/0.2,Instant.now().minusSeconds(3600)));secondary.set(cur(1/36.0,1/0.2));
            var run=updater.runOnce();assertEquals(Outcome.LARGE_CHANGE_REVIEW,run.outcome(),run.toString());assertEquals(before,rows());
            assertTrue(FxAutoUpdater.ALERT.contains(run.outcome()));
        });
    }
    @Test void malformedCrossCheckIsAnAnomalyNotAnOutage()throws Exception{
        baseline("USD","33.000000");baseline("JPY","0.205000");
        primary.set(er(0.0303,4.86,Instant.now().minusSeconds(3600)));
        secondary.set("{\"date\":\""+LocalDate.now(ZoneOffset.UTC)+"\",\"twd\":{\"usd\":0.0303}}");   // JPY missing
        long before=rows();var run=updater.runOnce();
        assertEquals(Outcome.INVALID_DATA,run.outcome(),run.toString());assertEquals(before,rows(),"nothing written");
    }
    @Test void plainHttpNeedsTheExplicitLoopbackTestSwitch(){
        withProperty("shop.fx.auto.allow-loopback-http","false",()->{
            var run=updater.runOnce();assertEquals(Outcome.FETCH_FAILED,run.outcome());assertTrue(run.detail().contains("https required"),run.detail());
        });
    }
    @Test void malformedJsonIsInvalidDataForBothSources()throws Exception{
        baseline("USD","33.000000");baseline("JPY","0.205000");
        long before=rows();
        primary.set("<html>maintenance</html>");primaryCalls.set(0);
        var run=updater.runOnce();assertEquals(Outcome.INVALID_DATA,run.outcome(),run.toString());assertEquals(1,primaryCalls.get(),"not retried");
        // Trailing content after a valid object (both sources).
        primary.set(er(0.0303,4.86,Instant.now().minusSeconds(3600))+" {");primaryCalls.set(0);
        run=updater.runOnce();assertEquals(Outcome.INVALID_DATA,run.outcome(),run.toString());assertEquals(1,primaryCalls.get());
        primary.set(er(0.0303,4.86,Instant.now().minusSeconds(3600)));secondary.set(cur(0.03031,4.861)+" {");
        run=updater.runOnce();assertEquals(Outcome.INVALID_DATA,run.outcome(),run.toString());assertEquals(before,rows());
        // Out-of-range values inside a well-formed answer are malformed data, too.
        primary.set("{\"result\":\"success\",\"base_code\":\"TWD\",\"time_last_update_unix\":9223372036854775807,\"rates\":{\"USD\":0.0303,\"JPY\":4.86}}");
        primaryCalls.set(0);run=updater.runOnce();assertEquals(Outcome.INVALID_DATA,run.outcome(),run.toString());assertEquals(1,primaryCalls.get());
        primary.set("x".repeat(600*1024));primaryCalls.set(0);   // answered with something far too large
        run=updater.runOnce();assertEquals(Outcome.INVALID_DATA,run.outcome(),run.toString());assertEquals(1,primaryCalls.get());
        primary.set(er(0.0303,4.86,Instant.now().minusSeconds(3600)));secondary.set("{\"date\":");   // truncated
        run=updater.runOnce();assertEquals(Outcome.INVALID_DATA,run.outcome(),run.toString());assertEquals(before,rows());
    }
    @Test void currencyApiOutageUsesItsFallbackHost()throws Exception{
        baseline("USD","33.000000");baseline("JPY","0.205000");
        primary.set(er(0.0303,4.86,Instant.now().minusSeconds(3600)));fallback.set(cur(0.03031,4.861));
        secondaryDown.set(true);
        try{
            withProperty("shop.fx.auto.cross-check-fallback-url","http://127.0.0.1:"+server.getAddress().getPort()+"/cur-fallback",()->{
                var run=updater.runOnce();assertEquals(Outcome.APPLIED,run.outcome(),run.toString());
                assertTrue(jdbc.queryForObject("SELECT note FROM exchange_rate WHERE currency='USD' ORDER BY sequence_no DESC LIMIT 1",String.class).contains("交叉核對"),"the fallback answered the cross-check");
            });
        }finally{secondaryDown.set(false);}
    }
}
