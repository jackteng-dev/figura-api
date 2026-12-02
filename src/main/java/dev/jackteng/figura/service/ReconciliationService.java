package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.FinancePayloads.*;
import dev.jackteng.figura.pojo.CustomUserDetails;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.time.OffsetDateTime;
import java.util.*;
import static dev.jackteng.figura.service.FinanceSupport.*;

/** Immutable system snapshot + one atomic statement import. Periods are Taipei, [from,to). */
@Service
public class ReconciliationService {
    private final FinanceSupport ops; private final JdbcTemplate db; private final boolean enabled;
    public ReconciliationService(FinanceSupport ops,@Value("${shop.finance.enabled:false}") boolean enabled) {this.ops=ops;this.db=ops.db;this.enabled=enabled;}
    private void enabled() {if(!enabled) throw fail(404,"模擬財務未啟用");}
    public static String match(Long system,Long statement) {
        if(system==null) return "MISSING_IN_SYSTEM";
        if(statement==null) return "MISSING_IN_STATEMENT";
        return system.equals(statement)?"MATCHED":"AMOUNT_MISMATCH";
    }
    @Transactional(readOnly=true) public List<Map<String,Object>> list() {
        return db.queryForList("SELECT * FROM recon_batch ORDER BY created_at DESC,id LIMIT 500").stream().map(FinanceSupport::mock).toList();
    }
    @Transactional(readOnly=true) public Map<String,Object> detail(String id) {
        var out=mock(ops.row("recon_batch",id,false));
        out.put("items",db.queryForList("SELECT * FROM recon_item WHERE batch_id=? ORDER BY transaction_id",id).stream().map(FinanceSupport::mock).toList());
        out.put("audit",db.queryForList("SELECT * FROM recon_audit WHERE target_id=? OR target_id IN (SELECT id FROM recon_item WHERE batch_id=?) ORDER BY created_at,request_id",id,id).stream().map(FinanceSupport::camel).toList());return out;
    }
    @Transactional(isolation=Isolation.READ_COMMITTED) public Applied create(ReconCreate in,CustomUserDetails actor) {
        enabled();String name=ops.authorize(actor,"finance.recon.create");period(in.from(),in.to());
        String fp=ops.hash(in.provider(),in.from().toInstant(),in.to().toInstant());
        String old=ops.replay("recon",in.requestId(),actor.getId(),"CREATE",fp);if(old!=null)return new Applied(detail(old),true);
        String id=UUID.randomUUID().toString();
        db.update("INSERT INTO recon_batch(id,provider,from_at,to_at,created_by) VALUES(?,?,?,?,?)",id,in.provider(),local(in.from()),local(in.to()),actor.getId());
        // Existing ECPAY implementation is stage-only. Never classify it as real revenue.
        var system=db.queryForList("""
            SELECT 'STOCK' source,id payment_id,order_id,transaction_id,amount_twd FROM mock_payment
             WHERE status='SUCCEEDED' AND provider=? AND settled_at>=? AND settled_at<?
            UNION ALL
            SELECT 'PREORDER',id,order_id,transaction_id,amount_twd FROM preorder_mock_payment
             WHERE status='SUCCEEDED' AND ?='MOCK' AND settled_at>=? AND settled_at<?
            """,in.provider().equals("MOCK")?"MOCK":"ECPAY",local(in.from()),local(in.to()),in.provider(),local(in.from()),local(in.to()));
        long total=0;
        for(var r:system) {
            total=Math.addExact(total,num(r.get("amount_twd")));
            db.update("INSERT INTO recon_item(id,batch_id,source,payment_id,order_id,transaction_id,system_twd) VALUES(?,?,?,?,?,?,?)",
                    UUID.randomUUID().toString(),id,r.get("source"),r.get("payment_id"),r.get("order_id"),r.get("transaction_id"),r.get("amount_twd"));
        }
        db.update("UPDATE recon_batch SET system_count=?,system_twd=? WHERE id=?",system.size(),total,id);
        ops.audit("recon",in.requestId(),id,actor.getId(),name,"CREATE",fp,null,1,"模擬系統端快照");return new Applied(detail(id),false);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED) public Applied statement(String id,Statement in,CustomUserDetails actor) {
        enabled();String name=ops.authorize(actor,"finance.recon.import");
        String fp=ops.hash(id,in.expectedVersion(),in.csv());
        String old=ops.replay("recon",in.requestId(),actor.getId(),"IMPORT",fp);if(old!=null)return new Applied(detail(old),true);
        var parsed=FinanceCsv.parse(in.csv());
        var batch=ops.row("recon_batch",id,true);version(batch,in.expectedVersion());draft(batch);
        if(num(batch.get("statement_imported"))!=0)throw fail(409,"對帳單已匯入，請建立新批次核對");
        long amount=0,fees=0;
        for(var r:parsed) {
            var settled=local(r.settledAt());
            if(settled.isBefore(local(batch.get("from_at")))||!settled.isBefore(local(batch.get("to_at"))))throw fail(400,"CSV 交易時間不在批次期間："+r.transactionId());
            var rows=db.queryForList("SELECT id,system_twd FROM recon_item WHERE batch_id=? AND transaction_id=?",id,r.transactionId());
            if(rows.isEmpty())db.update("INSERT INTO recon_item(id,batch_id,transaction_id,statement_twd,fee_twd,settled_at,status) VALUES(?,?,?,?,?,?,'MISSING_IN_SYSTEM')",
                    UUID.randomUUID().toString(),id,r.transactionId(),r.amountTwd(),r.feeTwd(),settled);
            else db.update("UPDATE recon_item SET statement_twd=?,fee_twd=?,settled_at=?,status=?,version=version+1 WHERE id=?",
                    r.amountTwd(),r.feeTwd(),settled,match(num(rows.get(0).get("system_twd")),r.amountTwd()),rows.get(0).get("id"));
            amount=Math.addExact(amount,r.amountTwd());fees=Math.addExact(fees,r.feeTwd());
        }
        db.update("UPDATE recon_batch SET statement_imported=TRUE,statement_count=?,statement_twd=?,fee_twd=?,version=version+1 WHERE id=?",parsed.size(),amount,fees,id);
        ops.audit("recon",in.requestId(),id,actor.getId(),name,"IMPORT",fp,in.expectedVersion(),in.expectedVersion()+1,"模擬對帳單匯入");return new Applied(detail(id),false);
    }
    private static void draft(Map<String,Object> b) {if(!"DRAFT".equals(b.get("status")))throw fail(409,"批次已結案");}
    @Transactional(isolation=Isolation.READ_COMMITTED) public Applied resolve(String id,ReasonCommand in,CustomUserDetails actor) {
        enabled();String name=ops.authorize(actor,"finance.recon.resolve"),note=in.note().trim();String fp=ops.hash(id,in.expectedVersion(),note);
        String old=ops.replay("recon",in.requestId(),actor.getId(),"RESOLVE",fp);if(old!=null)return new Applied(mock(ops.row("recon_item",old,false)),true);
        var known=ops.row("recon_item",id,false);var batch=ops.row("recon_batch",(String)known.get("batch_id"),true);draft(batch);
        if(num(batch.get("statement_imported"))==0)throw fail(409,"請先匯入對帳單再處理差異");
        var r=ops.row("recon_item",id,true);version(r,in.expectedVersion());
        if("MATCHED".equals(r.get("status"))||"RESOLVED".equals(r.get("resolution")))throw fail(409,"此列不需處理");
        db.update("UPDATE recon_item SET resolution='RESOLVED',note=?,resolved_by=?,resolved_at=CURRENT_TIMESTAMP(6),version=version+1 WHERE id=?",note,actor.getId(),id);
        db.update("UPDATE recon_batch SET version=version+1 WHERE id=?",r.get("batch_id"));
        ops.audit("recon",in.requestId(),id,actor.getId(),name,"RESOLVE",fp,in.expectedVersion(),in.expectedVersion()+1,note);return new Applied(mock(ops.row("recon_item",id,false)),false);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED) public Applied close(String id,VersionCommand in,CustomUserDetails actor) {
        enabled();String name=ops.authorize(actor,"finance.recon.close"),fp=ops.hash(id,in.expectedVersion());
        String old=ops.replay("recon",in.requestId(),actor.getId(),"CLOSE",fp);if(old!=null)return new Applied(detail(old),true);
        var b=ops.row("recon_batch",id,true);version(b,in.expectedVersion());draft(b);
        if(num(b.get("statement_imported"))==0||db.queryForObject("SELECT COUNT(*) FROM recon_item WHERE batch_id=? AND status<>'MATCHED' AND resolution='OPEN'",Long.class,id)>0)throw fail(409,"仍有未處理差異或尚未匯入對帳單，不能結案");
        db.update("UPDATE recon_batch SET status='CLOSED',closed_at=CURRENT_TIMESTAMP(6),version=version+1 WHERE id=?",id);
        ops.audit("recon",in.requestId(),id,actor.getId(),name,"CLOSE",fp,in.expectedVersion(),in.expectedVersion()+1,"模擬對帳結案");return new Applied(detail(id),false);
    }
    @Transactional(readOnly=true) public String export(String id) {
        ops.row("recon_batch",id,false);StringBuilder out=new StringBuilder(FinanceCsv.line("模擬對帳","transaction_id","system_twd","statement_twd","fee_twd","status","resolution","note"));
        for(var r:db.queryForList("SELECT * FROM recon_item WHERE batch_id=? ORDER BY transaction_id",id))out.append(FinanceCsv.line("模擬",r.get("transaction_id"),r.get("system_twd"),r.get("statement_twd"),r.get("fee_twd"),r.get("status"),r.get("resolution"),r.get("note")));return out.toString();
    }
    @Transactional(readOnly=true) public List<Map<String,Object>> summary(OffsetDateTime from,OffsetDateTime to) {
        period(from,to);var out=new ArrayList<Map<String,Object>>();
        for(String provider:List.of("MOCK","ECPAY_TEST")) {
            String stored=provider.equals("MOCK")?"MOCK":"ECPAY";
            long receipts=db.queryForObject("SELECT COALESCE(SUM(amount_twd),0) FROM mock_payment WHERE status='SUCCEEDED' AND provider=? AND settled_at>=? AND settled_at<?",Long.class,stored,local(from),local(to));
            long refunds=db.queryForObject("SELECT COALESCE(SUM(r.amount_twd),0) FROM mock_refund_event r JOIN mock_payment p ON p.id=r.payment_id WHERE p.provider=? AND r.created_at>=? AND r.created_at<?",Long.class,stored,local(from),local(to));
            // 待核對付款（晚到的成功通知）若已核對退款，代表確實收過款：收款與退款都要計入，淨額才不會變負
            receipts+=db.queryForObject("SELECT COALESCE(SUM(p.amount_twd),0) FROM mock_payment p WHERE p.status='REVIEW_REQUIRED' AND p.provider=? AND p.settled_at>=? AND p.settled_at<? AND EXISTS(SELECT 1 FROM mock_refund_event r WHERE r.payment_id=p.id)",Long.class,stored,local(from),local(to));
            if(provider.equals("MOCK")) {
                receipts+=db.queryForObject("SELECT COALESCE(SUM(amount_twd),0) FROM preorder_mock_payment WHERE status='SUCCEEDED' AND settled_at>=? AND settled_at<?",Long.class,local(from),local(to));
                refunds+=db.queryForObject("SELECT COALESCE(SUM(amount_twd),0) FROM preorder_refund_event WHERE created_at>=? AND created_at<?",Long.class,local(from),local(to));
                receipts+=db.queryForObject("SELECT COALESCE(SUM(p.amount_twd),0) FROM preorder_mock_payment p WHERE p.status='REVIEW_REQUIRED' AND p.settled_at>=? AND p.settled_at<? AND EXISTS(SELECT 1 FROM preorder_refund_event r WHERE r.payment_id=p.id)",Long.class,local(from),local(to));
            }
            // Overlapping batches must not multiply fees. Only closed statements contribute, once per transaction.
            long fees=db.queryForObject("SELECT COALESCE(SUM(fee),0) FROM (SELECT i.transaction_id,MAX(i.fee_twd) fee FROM recon_item i JOIN recon_batch b ON b.id=i.batch_id WHERE b.provider=? AND b.status='CLOSED' AND i.settled_at>=? AND i.settled_at<? GROUP BY i.transaction_id) x",Long.class,provider,local(from),local(to));
            out.add(Map.of("provider",provider,"receiptsTwd",receipts,"refundsTwd",refunds,"feesTwd",fees,"netTwd",receipts-refunds-fees,"mock",true,"label",provider.equals("MOCK")?"模擬":"模擬／綠界測試"));
        }
        out.add(Map.of("provider","REAL","receiptsTwd",0,"refundsTwd",0,"feesTwd",0,"netTwd",0,"mock",false,"label","真實收款（未接入）"));return out;
    }
}
