package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.I18nPayloads.RateWrite;
import dev.jackteng.figura.dto.CatalogPayloads.Page;
import dev.jackteng.figura.pojo.CustomUserDetails;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.math.*;
import java.time.*;
import java.util.*;
import static dev.jackteng.figura.service.FinanceSupport.*;

@Service
public class ExchangeRateService {
    public static final String NOTICE="外幣金額僅供參考，依 {生效時間} 匯率換算，實際以新台幣結帳";
    public static final Map<String,Integer> ROUNDING=Map.of("USD",2,"JPY",0);
    private final JdbcTemplate db;private final FinanceSupport support;private final boolean enabled;
    public ExchangeRateService(JdbcTemplate db,FinanceSupport support,@Value("${shop.fx.enabled:false}") boolean enabled) {this.db=db;this.support=support;this.enabled=enabled;}
    /** source: "MANUAL" or the automatic source name; sourceUrl only for automatic rows (public attribution). */
    public record Rate(String currency,BigDecimal twdPerUnit,OffsetDateTime effectiveAt,String rateId,String source,String sourceUrl) {}
    /** Prefix written by {@link FxAutoUpdater}; anything else is a staff-entered rate. */
    public static final String AUTO_NOTE_PREFIX="自動更新｜來源 ";
    static String[] source(String note){
        if(note==null||!note.startsWith(AUTO_NOTE_PREFIX))return new String[]{"MANUAL",null};
        String rest=note.substring(AUTO_NOTE_PREFIX.length());int open=rest.indexOf(" (");int close=open<0?-1:rest.indexOf(')',open);
        if(open<=0||close<0)return new String[]{"MANUAL",null};
        return new String[]{rest.substring(0,open),rest.substring(open+2,close)};
    }
    public record PublicRates(String base,List<Rate> rates,String notice,Map<String,Integer> rounding) {}
    public record History(String id,String currency,BigDecimal twdPerUnit,OffsetDateTime effectiveAt,String note,int createdBy,OffsetDateTime createdAt,BigDecimal previousTwdPerUnit,boolean scheduled) {}
    /** auto: automatic-update settings and last run of this instance (null until the controller adds it). */
    public record AdminRates(List<Rate> current,Page<History> history,FxAutoUpdater.Status auto) {
        public AdminRates withAuto(FxAutoUpdater.Status status){return new AdminRates(current,history,status);}
    }
    public record Applied(History rate,boolean replayed) {}
    static BigDecimal rate(BigDecimal value) {
        // Contract: at most six significant fractional places; storage allows eight, never rounds input.
        if(value==null||value.signum()<=0||value.scale()>8||value.stripTrailingZeros().scale()>6||value.compareTo(new BigDecimal("9999999999.99999999"))>0)throw fail(400,"匯率需為正數，最多六位有效小數且輸入不超過八位小數");
        return value.setScale(8,RoundingMode.UNNECESSARY);
    }
    public static BigDecimal reference(BigDecimal twd,BigDecimal perUnit,String currency) {
        Integer scale=ROUNDING.get(currency);if(scale==null)throw fail(400,"不支援的參考幣別");
        return twd.divide(rate(perUnit),scale,RoundingMode.HALF_UP);
    }
    static boolean large(BigDecimal before,BigDecimal after) {return before!=null&&after.subtract(before).abs().compareTo(before.multiply(new BigDecimal("0.20")))>0;}
    static LocalDateTime effective(OffsetDateTime value) {
        if(value==null)return null;
        try {
            var normalized=local(value);
            if(normalized.getYear()<1000||normalized.getYear()>9999||normalized.getNano()%1000!=0)throw fail(400,"生效時間超過支援精度或範圍");
            return normalized;
        } catch(DateTimeException e) {throw fail(400,"生效時間超過支援範圍");}
    }
    private Rate publicRate(Map<String,Object> r) {var src=source((String)r.get("note"));return new Rate((String)r.get("currency"),(BigDecimal)r.get("twd_per_unit"),local(r.get("effective_at")).atOffset(TAIPEI),(String)r.get("id"),src[0],src[1]);}
    private History history(Map<String,Object> r,LocalDateTime now) {return new History((String)r.get("id"),(String)r.get("currency"),(BigDecimal)r.get("twd_per_unit"),local(r.get("effective_at")).atOffset(TAIPEI),(String)r.get("note"),((Number)r.get("created_by")).intValue(),local(r.get("created_at")).atOffset(TAIPEI),(BigDecimal)r.get("previous_twd_per_unit"),local(r.get("effective_at")).isAfter(now));}
    private LocalDateTime now() {return db.queryForObject("SELECT CURRENT_TIMESTAMP(6)",LocalDateTime.class);}
    private List<Rate> current(LocalDateTime now) {
        // Two permanent currency guards; each lookup uses the existing (currency,effective_at) index.
        // sequence_no records serialized creation order, including equal effective timestamps.
        return db.queryForList("SELECT r.* FROM exchange_rate_guard g JOIN exchange_rate r ON r.id=(SELECT n.id FROM exchange_rate n WHERE n.currency=g.currency AND n.effective_at<=? ORDER BY n.effective_at DESC,n.sequence_no DESC,n.id DESC LIMIT 1) ORDER BY r.currency",now).stream().map(this::publicRate).toList();
    }
    @Transactional(readOnly=true) public PublicRates publicRates() {return new PublicRates("TWD",enabled?current(now()):List.of(),NOTICE,ROUNDING);}
    @Transactional(readOnly=true) public AdminRates admin(int page,int size) {
        if(page<1||page>100000||size<1||size>50)throw fail(400,"分頁範圍不正確");
        LocalDateTime now=now();
        return new AdminRates(current(now),new Page<>(db.queryForList("SELECT * FROM exchange_rate ORDER BY created_at DESC,currency,sequence_no DESC,id DESC LIMIT ? OFFSET ?",size,(page-1)*size).stream().map(r->history(r,now)).toList(),page,size,db.queryForObject("SELECT COUNT(*) FROM exchange_rate",Long.class)),null);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED) public Applied save(RateWrite in,CustomUserDetails actor) {
        support.authorize(actor,"fx.write");if(!ROUNDING.containsKey(in.currency()))throw fail(400,"不支援的參考幣別");
        BigDecimal value=rate(in.twdPerUnit());String note=CatalogTranslationService.text(in.note(),2000);if(note==null)throw fail(400,"原因不可空白");
        // The automatic prefix is what makes a public "source" label; staff notes may not imitate it.
        if(note.startsWith(AUTO_NOTE_PREFIX))throw fail(400,"原因不可使用自動更新的前置文字");
        LocalDateTime supplied=effective(in.effectiveAt());
        // Both currencies' permanent guard rows exist from V44. Cross-currency UUID races use UNIQUE.
        db.queryForObject("SELECT currency FROM exchange_rate_guard WHERE currency=? FOR UPDATE",String.class,in.currency());
        LocalDateTime now=now();
        String fp=support.hash(in.currency(),value.toPlainString(),supplied,note,in.confirmLargeChange());
        var prior=db.queryForList("SELECT * FROM exchange_rate WHERE request_id=?",in.requestId());
        if(!prior.isEmpty()) {
            var r=prior.get(0);if(((Number)r.get("created_by")).intValue()!=actor.getId()||!fp.equals(r.get("fingerprint")))throw fail(409,"操作編號已用於不同內容");
            return new Applied(history(r,now),true);
        }
        var previous=db.queryForList("SELECT * FROM exchange_rate WHERE currency=? ORDER BY effective_at DESC,sequence_no DESC,id DESC LIMIT 1",in.currency());
        var before=previous.isEmpty()?null:previous.get(0);BigDecimal old=before==null?null:(BigDecimal)before.get("twd_per_unit");
        LocalDateTime effective=supplied==null?now:supplied;
        if(effective.isAfter(now.plusDays(30)))throw fail(400,"生效時間不可超過現在三十天");
        if(before!=null&&effective.isBefore(local(before.get("effective_at"))))throw fail(409,"生效時間不可早於最新一筆匯率的生效時間");
        if(large(old,value)&&!in.confirmLargeChange())throw fail(409,"LARGE_CHANGE_CONFIRM_REQUIRED");
        String id=UUID.randomUUID().toString();long sequence=before==null?1:((Number)before.get("sequence_no")).longValue()+1;
        try {append(id,in.currency(),value,effective,note,actor.getId(),in.requestId(),fp,old,sequence);}
        catch(DuplicateKeyException e) {throw fail(409,"操作編號已用於不同內容");}
        return new Applied(history(db.queryForMap("SELECT * FROM exchange_rate WHERE id=?",id),now),false);
    }
    public enum AutoResult { APPLIED, REPLAYED, UNCHANGED, LARGE_CHANGE_REVIEW, MANUAL_HOLD }
    /**
     * Scheduled-source write path (no HTTP actor). Same guard lock, request-id replay and append as
     * {@link #save}; a change above {@code maxChange} is never applied automatically and is left for
     * a person to confirm in the admin page.
     */
    @Transactional(isolation=Isolation.READ_COMMITTED) public AutoResult autoAppend(String currency,BigDecimal raw,String note,int actor,String requestId,BigDecimal maxChange) {
        return autoAppend(currency,raw,note,actor,requestId,maxChange,java.time.Duration.ZERO);
    }
    /**
     * @param manualHold a current manual rate (staff entry) that took effect within this window is never replaced
     *                   automatically; {@code null} means forever (manual input always wins). A deviation above
     *                   {@code maxChange} is still reported first, so a held rate never hides an anomaly.
     */
    @Transactional(isolation=Isolation.READ_COMMITTED) public AutoResult autoAppend(String currency,BigDecimal raw,String note,int actor,String requestId,BigDecimal maxChange,java.time.Duration manualHold) {
        if(!ROUNDING.containsKey(currency))throw fail(400,"不支援的參考幣別");
        BigDecimal value=rate(raw);
        db.queryForObject("SELECT currency FROM exchange_rate_guard WHERE currency=? FOR UPDATE",String.class,currency);
        if(!db.queryForList("SELECT id FROM exchange_rate WHERE request_id=?",requestId).isEmpty())return AutoResult.REPLAYED;
        LocalDateTime now=now();
        var previous=db.queryForList("SELECT * FROM exchange_rate WHERE currency=? AND effective_at<=? ORDER BY effective_at DESC,sequence_no DESC,id DESC LIMIT 1",currency,now);
        var latest=db.queryForList("SELECT * FROM exchange_rate WHERE currency=? ORDER BY effective_at DESC,sequence_no DESC,id DESC LIMIT 1",currency);
        BigDecimal old=previous.isEmpty()?null:(BigDecimal)previous.get(0).get("twd_per_unit");
        if(old!=null&&old.compareTo(value)==0)return AutoResult.UNCHANGED;
        // Anomaly first: a large move is always reported, even when writing is not allowed anyway.
        if(old!=null&&value.subtract(old).abs().compareTo(old.multiply(maxChange))>0)return AutoResult.LARGE_CHANGE_REVIEW;
        // A manually scheduled future rate wins: automation never inserts before it.
        if(!latest.isEmpty()&&local(latest.get(0).get("effective_at")).isAfter(now))return AutoResult.MANUAL_HOLD;
        // A current manual rate wins: forever by default (manualHold null), or for the configured window.
        if(!previous.isEmpty()&&"MANUAL".equals(source((String)previous.get(0).get("note"))[0])
                &&(manualHold==null||local(previous.get(0).get("effective_at")).isAfter(now.minus(manualHold))))return AutoResult.MANUAL_HOLD;
        long sequence=latest.isEmpty()?1:((Number)latest.get(0).get("sequence_no")).longValue()+1;
        String fp=support.hash(currency,value.toPlainString(),null,note,false);
        try {append(UUID.randomUUID().toString(),currency,value,now,note,actor,requestId,fp,old,sequence);}
        catch(DuplicateKeyException e) {return AutoResult.REPLAYED;}
        return AutoResult.APPLIED;
    }
    /** The immutable rate row is also its audit: actor, previous/new values, reason and command fingerprint. */
    public void append(String id,String currency,BigDecimal value,LocalDateTime effective,String note,int actor,String request,String fp,BigDecimal previous,long sequence) {
        db.update("INSERT INTO exchange_rate(id,currency,twd_per_unit,effective_at,note,created_by,request_id,fingerprint,previous_twd_per_unit,sequence_no) VALUES(?,?,?,?,?,?,?,?,?,?)",id,currency,value,effective,note,actor,request,fp,previous,sequence);
    }
}
