package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;

/**
 * Optional free reference-rate updater (TWD per USD / JPY). Off by default; reference display only,
 * checkout and accounting stay in TWD. Sources need no key or payment:
 * <ul>
 *   <li>{@code er-api}: ExchangeRate-API open access endpoint (attribution required, daily).</li>
 *   <li>{@code currency-api}: fawazahmed0/exchange-api via jsDelivr (CC0, daily).</li>
 * </ul>
 * One source is applied; the other (optional) cross-checks it. Nothing is written when the fetch fails,
 * the data is stale, the two sources disagree, or the move exceeds {@code max-change}: the current rate
 * stays in effect and staff can set or confirm a rate in /admin/exchange-rates as before.
 */
@Component
public class FxAutoUpdater {
    private static final Logger log=LoggerFactory.getLogger(FxAutoUpdater.class);
    static final Map<String,String> DEFAULT_URL=Map.of(
        "er-api","https://open.er-api.com/v6/latest/TWD",
        "currency-api","https://cdn.jsdelivr.net/npm/@fawazahmed0/currency-api@latest/v1/currencies/twd.json");
    /**
     * currency-api's documented fallback (Cloudflare Pages) when jsDelivr is unreachable; same data and format.
     * Only for an outage of the primary URL, never for a malformed answer. Set shop.fx.auto.fallback-url= (empty) to disable.
     */
    static final Map<String,String> FALLBACK_URL=Map.of("currency-api","https://latest.currency-api.pages.dev/v1/currencies/twd.json");
    static final Map<String,String> LABEL=Map.of("er-api","ExchangeRate-API","currency-api","fawazahmed0 currency-api");
    static final Map<String,String> HOME=Map.of("er-api","https://www.exchangerate-api.com","currency-api","https://github.com/fawazahmed0/exchange-api");
    private static final UUID NS=UUID.fromString("a4f1f0f2-6f3b-4f0c-8f60-1d2e3c4b5a69");

    /**
     * Published rates come from the CC0 source. ExchangeRate-API's terms forbid redistributing its rates (our public
     * API shows them), so it is used only as the internal cross-check unless an operator explicitly selects it.
     */
    static final String DEFAULT_SOURCE="currency-api";
    /** A response that arrived but is malformed (missing currency, wrong base, implausible): never an outage. */
    static final class InvalidPayload extends IllegalStateException { InvalidPayload(String m){super(m);} }
    public record Quote(String source,Map<String,BigDecimal> twdPerUnit,Instant dataTime) {}
    public enum Outcome { DISABLED, APPLIED, UNCHANGED, FETCH_FAILED, STALE, CROSS_CHECK_MISMATCH, LARGE_CHANGE_REVIEW, NO_ACTOR, INVALID_DATA, MANUAL_HOLD }
    /** Outcomes where nothing (or not everything) was written and a person should look: logged at WARN with a fixed marker. */
    public static final Set<Outcome> ALERT=EnumSet.of(Outcome.FETCH_FAILED,Outcome.STALE,Outcome.CROSS_CHECK_MISMATCH,Outcome.LARGE_CHANGE_REVIEW,Outcome.NO_ACTOR,Outcome.INVALID_DATA);
    public record Run(Instant at,Outcome outcome,Map<String,String> perCurrency,String detail) {}

    private final Environment env;private final ExchangeRateService rates;private final JdbcTemplate db;private final ObjectMapper json;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NORMAL).build();
    private volatile Run last;
    public FxAutoUpdater(Environment env,ExchangeRateService rates,JdbcTemplate db,ObjectMapper json){this.env=env;this.rates=rates;this.db=db;this.json=json;}
    public Run lastRun(){return last;}
    public record Status(boolean enabled,String source,String crossCheckSource,String maxChange,String cron,Run lastRun,String manualHold) {}
    /** Settings shown to staff; never URLs with credentials (none are used) or the actor id. */
    public Status status(){return new Status(enabled(),prop("source",DEFAULT_SOURCE),prop("cross-check-source",prop("source",DEFAULT_SOURCE).equals("er-api")?"currency-api":"er-api"),prop("max-change","0.05"),prop("cron","0 40 9 * * *"),last,prop("manual-hold","forever"));}

    private String prop(String key,String fallback){return env.getProperty("shop.fx.auto."+key,fallback).trim();}
    boolean enabled(){return Boolean.parseBoolean(env.getProperty("shop.fx.enabled","false"))&&Boolean.parseBoolean(prop("enabled","false"));}

    @Scheduled(cron="${shop.fx.auto.cron:0 40 9 * * *}",zone="Asia/Taipei")
    public void scheduled(){if(enabled())runOnce();}

    public synchronized Run runOnce(){
        Run run;
        try{run=enabled()?attempt():new Run(Instant.now(),Outcome.DISABLED,Map.of(),"shop.fx.enabled and shop.fx.auto.enabled must both be true");}
        catch(RuntimeException e){run=new Run(Instant.now(),Outcome.FETCH_FAILED,Map.of(),"unexpected: "+e.getClass().getSimpleName());}
        last=run;
        // Fixed marker for the server's log alerting (homelab-alert). Never contains URLs with credentials (none are used).
        if(ALERT.contains(run.outcome()))log.warn("FX_AUTO_ALERT outcome={} perCurrency={} detail={}",run.outcome(),run.perCurrency(),run.detail());
        else log.info("FX auto update: {} {} {}",run.outcome(),run.perCurrency(),run.detail());
        return run;
    }

    private Run attempt(){
        String source=prop("source",DEFAULT_SOURCE);
        if(!DEFAULT_URL.containsKey(source))return new Run(Instant.now(),Outcome.INVALID_DATA,Map.of(),"unknown source");
        String actorName=prop("actor-username","");
        var actor=actorName.isEmpty()?List.<Integer>of():db.queryForList("SELECT id FROM user WHERE username=?",Integer.class,actorName);
        if(actor.size()!=1)return new Run(Instant.now(),Outcome.NO_ACTOR,Map.of(),"shop.fx.auto.actor-username must name one existing staff record");
        Quote quote;
        // shop.fx.auto.source-url (preferred) or the older shop.fx.auto.url; HTTPS only. The server's SNI egress lets the
        // API connect to the original host name, so no proxy setting is needed.
        try{quote=fetchWithFallback(source,prop("source-url",prop("url",DEFAULT_URL.get(source))),prop("fallback-url",FALLBACK_URL.getOrDefault(source,"")));}
        catch(InvalidPayload e){return new Run(Instant.now(),Outcome.INVALID_DATA,Map.of(),source+": "+e.getMessage());}
        catch(RuntimeException e){return new Run(Instant.now(),Outcome.FETCH_FAILED,Map.of(),source+": "+e.getMessage());}
        Duration maxAge=org.springframework.boot.convert.DurationStyle.detectAndParse(prop("max-age","48h"));
        if(quote.dataTime().isBefore(Instant.now().minus(maxAge)))return new Run(Instant.now(),Outcome.STALE,Map.of(),"source data time "+quote.dataTime());
        String check=prop("cross-check-source",source.equals("er-api")?"currency-api":"er-api");
        String crossNote="";
        if(!check.isEmpty()&&!check.equals(source)&&DEFAULT_URL.containsKey(check)){
            try{
                var other=fetchWithFallback(check,prop("cross-check-url",DEFAULT_URL.get(check)),prop("cross-check-fallback-url",FALLBACK_URL.getOrDefault(check,"")));
                BigDecimal tolerance=new BigDecimal(prop("cross-check-tolerance","0.02"));
                var diffs=new ArrayList<String>();
                for(var c:quote.twdPerUnit().keySet()){
                    BigDecimal a=quote.twdPerUnit().get(c),b=other.twdPerUnit().get(c);
                    BigDecimal diff=a.subtract(b).abs().divide(b,8,RoundingMode.HALF_UP);
                    if(diff.compareTo(tolerance)>0)return new Run(Instant.now(),Outcome.CROSS_CHECK_MISMATCH,Map.of(c,a+" vs "+b),"difference "+diff+" > "+tolerance);
                    diffs.add(c+" "+diff.movePointRight(2).setScale(2,RoundingMode.HALF_UP)+"%");
                }
                crossNote="｜交叉核對 "+LABEL.get(check)+" 差異 "+String.join("、",diffs);
            }catch(InvalidPayload e){
                // The second source answered with malformed data: that is an anomaly, not an outage. Write nothing.
                return new Run(Instant.now(),Outcome.INVALID_DATA,Map.of(),"cross-check "+check+": "+e.getMessage());
            }catch(RuntimeException e){
                // A missing second opinion (outage) does not block the update unless explicitly required.
                if(Boolean.parseBoolean(prop("cross-check-required","false")))return new Run(Instant.now(),Outcome.FETCH_FAILED,Map.of(),"cross-check "+check+": "+e.getMessage());
                crossNote="｜交叉核對來源暫時無法取得";
            }
        }
        BigDecimal maxChange=new BigDecimal(prop("max-change","0.05"));
        // "forever" (default): a current manual rate is never replaced automatically; a duration limits that window.
        String holdSetting=prop("manual-hold","forever");
        Duration manualHold=holdSetting.equalsIgnoreCase("forever")?null:org.springframework.boot.convert.DurationStyle.detectAndParse(holdSetting);
        var per=new LinkedHashMap<String,String>();boolean review=false,applied=false,held=false;
        for(var e:new TreeMap<>(quote.twdPerUnit()).entrySet()){
            String note=ExchangeRateService.AUTO_NOTE_PREFIX+LABEL.get(source)+" ("+HOME.get(source)+")｜資料時間 "+quote.dataTime()+crossNote;
            if(note.length()>2000)note=note.substring(0,2000);
            String requestId=UUID.nameUUIDFromBytes((NS+"|"+source+"|"+e.getKey()+"|"+quote.dataTime()+"|"+e.getValue().toPlainString()).getBytes(StandardCharsets.UTF_8)).toString();
            var result=rates.autoAppend(e.getKey(),e.getValue(),note,actor.get(0),requestId,maxChange,manualHold);
            per.put(e.getKey(),result+" "+e.getValue().toPlainString());
            review|=result==ExchangeRateService.AutoResult.LARGE_CHANGE_REVIEW;applied|=result==ExchangeRateService.AutoResult.APPLIED;
            held|=result==ExchangeRateService.AutoResult.MANUAL_HOLD;
        }
        Outcome outcome=review?Outcome.LARGE_CHANGE_REVIEW:applied?Outcome.APPLIED:held?Outcome.MANUAL_HOLD:Outcome.UNCHANGED;
        return new Run(Instant.now(),outcome,per,LABEL.get(source)+" @ "+quote.dataTime());
    }

    /** Primary URL first; on an outage (not malformed data) the source's fallback URL, when configured. */
    Quote fetchWithFallback(String source,String url,String fallback){
        try{return fetch(source,url);}
        catch(InvalidPayload e){throw e;}
        catch(RuntimeException e){
            if(fallback==null||fallback.isBlank()||fallback.equals(url))throw e;
            log.info("FX source {} unavailable at its primary URL, trying its fallback",source);
            return fetch(source,fallback);
        }
    }
    Quote fetch(String source,String url){
        URI uri=URI.create(url);
        // HTTPS only. Plain-HTTP loopback exists solely for tests and must be enabled explicitly.
        boolean loopbackTest=Boolean.parseBoolean(prop("allow-loopback-http","false"))&&List.of("127.0.0.1","localhost").contains(uri.getHost());
        if(!"https".equals(uri.getScheme())&&!loopbackTest)throw new IllegalArgumentException("https required");
        int attempts=Math.max(1,Math.min(5,Integer.parseInt(prop("attempts","3"))));
        Duration timeout=org.springframework.boot.convert.DurationStyle.detectAndParse(prop("timeout","10s"));
        RuntimeException failure=null;
        for(int i=0;i<attempts;i++){
            try{
                var response=http.send(HttpRequest.newBuilder(uri).timeout(timeout).header("Accept","application/json").header("User-Agent","figura-fx/1").GET().build(),HttpResponse.BodyHandlers.ofInputStream());
                byte[] body;try(var in=response.body()){body=in.readNBytes(512*1024+1);}
                if(response.statusCode()!=200)throw new IllegalStateException("HTTP "+response.statusCode());
                if(body.length>512*1024)throw new InvalidPayload("response too large");   // answered, but not a rate file
                JsonNode root;
                // Whole body must be exactly one JSON value: trailing content (e.g. a truncated second object) is malformed.
                try{root=json.reader().with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(body);}
                catch(java.io.IOException e){throw new InvalidPayload("malformed JSON");}
                if(root==null||!root.isObject())throw new InvalidPayload("malformed JSON");
                // Any conversion failure inside an answered payload (e.g. out-of-range time or number) is malformed data.
                try{return parse(source,root);}catch(InvalidPayload e){throw e;}catch(RuntimeException e){throw new InvalidPayload("malformed value");}
            }catch(InvalidPayload e){throw e;   // a malformed answer does not improve by retrying
            }catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException("interrupted");}
            catch(Exception e){failure=e instanceof RuntimeException r?r:new IllegalStateException(e.getClass().getSimpleName());}
            if(i+1<attempts)try{Thread.sleep(2000L*(i+1));}catch(InterruptedException e){Thread.currentThread().interrupt();break;}
        }
        throw failure==null?new IllegalStateException("fetch failed"):failure;
    }

    /** Units of foreign currency per 1 TWD in both sources; inverted to TWD per unit, 6 decimals (rate contract). */
    static Quote parse(String source,JsonNode root){
        JsonNode usd,jpy;Instant time;
        switch(source){
            case "er-api" -> {
                if(!"success".equals(root.path("result").asText())||!"TWD".equals(root.path("base_code").asText()))throw new InvalidPayload("unexpected payload");
                usd=root.path("rates").path("USD");jpy=root.path("rates").path("JPY");
                if(!root.path("time_last_update_unix").canConvertToLong())throw new InvalidPayload("no data time");
                time=Instant.ofEpochSecond(root.path("time_last_update_unix").asLong());
            }
            case "currency-api" -> {
                usd=root.path("twd").path("usd");jpy=root.path("twd").path("jpy");
                try{time=LocalDate.parse(root.path("date").asText()).atStartOfDay().toInstant(ZoneOffset.UTC);}catch(Exception e){throw new InvalidPayload("no data time");}
            }
            default -> throw new InvalidPayload("unknown source");
        }
        var out=new LinkedHashMap<String,BigDecimal>();
        out.put("USD",invert(usd,new BigDecimal("10"),new BigDecimal("100")));
        out.put("JPY",invert(jpy,new BigDecimal("0.05"),new BigDecimal("1")));
        if(time.isAfter(Instant.now().plus(Duration.ofHours(1))))throw new InvalidPayload("data time in the future");
        return new Quote(source,out,time);
    }
    /** Plausibility band guards against unit or base mix-ups (e.g. TWD per JPY must be well below 1). */
    private static BigDecimal invert(JsonNode perTwd,BigDecimal min,BigDecimal max){
        if(!perTwd.isNumber())throw new InvalidPayload("missing rate");
        BigDecimal v=perTwd.decimalValue();if(v.signum()<=0)throw new InvalidPayload("non-positive rate");
        BigDecimal twdPerUnit=BigDecimal.ONE.divide(v,MathContext.DECIMAL64).setScale(6,RoundingMode.HALF_UP);
        if(twdPerUnit.compareTo(min)<0||twdPerUnit.compareTo(max)>0)throw new InvalidPayload("implausible rate "+twdPerUnit);
        return twdPerUnit;
    }
}
