package dev.jackteng.figura.service;

import dev.jackteng.figura.pojo.CustomUserDetails;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static dev.jackteng.figura.service.FinanceSupport.*;

/** Every claim commits before calling a business service. No business call holds import_job. */
@Service
public class ImportWorker {
    private final JdbcTemplate db;private final FinanceSupport shared;private final ImportService imports;private final ImportRowHandlers handlers;
    private final TransactionTemplate tx;private final boolean enabled;
    public ImportWorker(JdbcTemplate db,FinanceSupport shared,ImportService imports,ImportRowHandlers handlers,PlatformTransactionManager manager,
                        @Value("${shop.imports.enabled:false}") boolean enabled) {
        this.db=db;this.shared=shared;this.imports=imports;this.handlers=handlers;this.enabled=enabled;
        tx=new TransactionTemplate(manager);tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }
    public String runOne() {
        if(!enabled)return null;
        String token=UUID.randomUUID().toString();
        var job=tx.execute(status->{
            var jobs=db.queryForList("SELECT * FROM import_job WHERE status IN ('QUEUED','RUNNING') AND (lease_until IS NULL OR lease_until<CURRENT_TIMESTAMP(6)) ORDER BY created_at,id LIMIT 1 FOR UPDATE SKIP LOCKED");
            if(jobs.isEmpty())return null;var j=jobs.get(0);
            db.update("UPDATE import_job SET status='RUNNING',lease_token=?,lease_until=TIMESTAMPADD(MINUTE,5,CURRENT_TIMESTAMP(6)),version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE id=?",token,j.get("id"));return j;
        });
        if(job==null)return null;
        String id=(String)job.get("id");var actor=new CustomUserDetails("import-confirming-staff",(int)num(job.get("confirmed_by")),List.of());var handler=handlers.get((String)job.get("type"));
        try {
            for(int i=0;i<100;i++) {
                var claimed=tx.execute(status->{
                    var rows=db.queryForList("SELECT * FROM import_row WHERE job_id=? AND status='PENDING' AND (claimed_until IS NULL OR claimed_until<CURRENT_TIMESTAMP(6)) ORDER BY row_no LIMIT 1 FOR UPDATE SKIP LOCKED",id);
                    if(rows.isEmpty())return null;var r=rows.get(0);
                    db.update("UPDATE import_row SET claim_token=?,claimed_until=TIMESTAMPADD(MINUTE,5,CURRENT_TIMESTAMP(6)) WHERE job_id=? AND row_no=?",token,id,r.get("row_no"));return r;
                });
                if(claimed==null)break;
                int rowNo=(int)num(claimed.get("row_no"));
                try {
                    tx.executeWithoutResult(status->{
                        shared.lockActor(actor);
                        var rows=db.queryForList("SELECT * FROM import_row WHERE job_id=? AND row_no=? FOR UPDATE",id,rowNo);var r=rows.get(0);
                        if(!r.get("status").equals("PENDING")||!token.equals(r.get("claim_token")))return;
                        // Nonlocking read: cancellation may wait for this row, but this transaction never waits for its job.
                        if(!db.queryForObject("SELECT status FROM import_job WHERE id=?",String.class,id).equals("RUNNING"))return;
                        Object result=handler.apply(imports.data(r.get("data_json")),(String)r.get("request_id"),ImportRowHandlers.note(id,rowNo),actor);
                        db.update("UPDATE import_row SET status='DONE',result_ref=?,error=NULL,claim_token=NULL,claimed_until=NULL,updated_at=CURRENT_TIMESTAMP(6) WHERE job_id=? AND row_no=?",shared.encode(Map.of("result",result,"note",ImportRowHandlers.note(id,rowNo))),id,rowNo);
                        // Business write + DONE commit atomically, including legacy CatalogService without native replay.
                    });
                } catch(org.springframework.dao.TransientDataAccessException e) {
                    // Deadlock / lock timeout: leave the row PENDING; the same deterministic requestId is retried later.
                    break;
                } catch(RuntimeException e) {
                    // Business rejection rolls the entire row transaction back, including any audit/stock writes.
                    // Any other non-transient error is recorded as FAILED so one poison row cannot stall the job forever.
                    String message=e instanceof ResponseStatusException r&&r.getReason()!=null?r.getReason():"系統錯誤，此列未寫入（"+e.getClass().getSimpleName()+"）";
                    tx.executeWithoutResult(status->db.update("UPDATE import_row SET status='FAILED',error=?,claim_token=NULL,claimed_until=NULL,updated_at=CURRENT_TIMESTAMP(6) WHERE job_id=? AND row_no=? AND status='PENDING' AND claim_token=?",message.substring(0,Math.min(1000,message.length())),id,rowNo,token));
                }
                Boolean renewed=tx.execute(status->db.update("UPDATE import_job SET lease_until=TIMESTAMPADD(MINUTE,5,CURRENT_TIMESTAMP(6)) WHERE id=? AND status='RUNNING' AND lease_token=?",id,token)==1);
                if(!Boolean.TRUE.equals(renewed))break;
            }
        } finally {
            tx.executeWithoutResult(status->{
                db.queryForList("SELECT id FROM import_job WHERE id=? FOR UPDATE",id);
                db.update("UPDATE import_row SET claim_token=NULL,claimed_until=NULL WHERE job_id=? AND status='PENDING' AND claim_token=?",id,token);
                var counts=db.queryForMap("SELECT COUNT(CASE WHEN status='DONE' THEN 1 END) done,COUNT(CASE WHEN status IN ('INVALID','FAILED') THEN 1 END) failed,COUNT(CASE WHEN status='PENDING' THEN 1 END) pending FROM import_row WHERE job_id=?",id);
                db.update("UPDATE import_job SET done_count=?,failed_count=?,status=CASE WHEN status='CANCELLED' THEN status WHEN ?=0 THEN CASE WHEN ?=0 THEN 'COMPLETED' ELSE 'COMPLETED_WITH_ERRORS' END ELSE status END,completed_at=CASE WHEN ?=0 THEN COALESCE(completed_at,CURRENT_TIMESTAMP(6)) ELSE completed_at END,lease_token=NULL,lease_until=NULL,version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE id=? AND (lease_token=? OR status='CANCELLED')",num(counts.get("done")),num(counts.get("failed")),num(counts.get("pending")),num(counts.get("failed")),num(counts.get("pending")),id,token);
            });
        }
        return id;
    }
}
