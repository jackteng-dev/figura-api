package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.ImportPayloads.*;
import dev.jackteng.figura.dto.StockPayloads.Applied;
import dev.jackteng.figura.pojo.CustomUserDetails;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.util.*;
import static dev.jackteng.figura.service.FinanceSupport.*;

@Service
@Transactional(isolation=Isolation.READ_COMMITTED)
public class ImportService {
    private final JdbcTemplate db;private final FinanceSupport shared;private final ImportRowHandlers handlers;private final boolean enabled;
    public ImportService(JdbcTemplate db,FinanceSupport shared,ImportRowHandlers handlers,@Value("${shop.imports.enabled:false}") boolean enabled) {this.db=db;this.shared=shared;this.handlers=handlers;this.enabled=enabled;}
    public void gate(){if(!enabled)throw fail(404,"匯入功能尚未啟用");}
    private record Command(String request,int actor,String action,String fp,Applied replay) {}
    private Command begin(String request,CustomUserDetails actor,String action,Object... body) {
        gate();if(request==null||!request.matches(dev.jackteng.figura.dto.FinancePayloads.UUID))throw fail(400,"requestId 格式不正確");
        shared.authorize(actor,action);String fp=shared.hash(body);var rows=db.queryForList("SELECT * FROM import_command WHERE request_id=?",request);Applied replay=null;
        if(!rows.isEmpty()) {
            var r=rows.get(0);if(num(r.get("actor_id"))!=actor.getId()||!action.equals(r.get("action"))||!fp.equals(r.get("fingerprint")))throw fail(409,"操作編號已用於不同內容或員工");
            replay=new Applied(shared.decode(r.get("result_json").toString()),true);
        }
        return new Command(request,actor.getId(),action,fp,replay);
    }
    private Applied finish(Command c,String id) {
        Object result=job(id);
        try{db.update("INSERT INTO import_command(request_id,actor_id,action,fingerprint,target_id,result_json) VALUES(?,?,?,?,?,?)",c.request(),c.actor(),c.action(),c.fp(),id,shared.encode(result));}
        catch(DuplicateKeyException e){throw fail(409,"操作編號已被使用，請以原操作重試核對");}
        return new Applied(result,false);
    }
    public Applied upload(String type,String request,String filename,byte[] bytes,CustomUserDetails actor) {
        gate();var handler=handlers.get(type);String sha=ImportFiles.sha(bytes);String name=filename(filename);
        var cmd=begin(request,actor,"imports.upload",type,name,sha);if(cmd.replay()!=null)return cmd.replay();
        var file=ImportFiles.parse(filename,bytes);
        if(!new HashSet<>(file.headers()).equals(new HashSet<>(handler.headers())))throw fail(400,"欄位必須為 "+String.join(",",handler.headers()));
        record Row(Map<String,String> data,String error) {}
        var checked=new ArrayList<Row>();var counts=new HashMap<String,Integer>();
        // Validate first, then mark EVERY occurrence of a duplicate (never silently choose a winning row).
        // Dedup keys come from the canonical RAW row (trim + upper case), independent of other field validation,
        // so an invalid duplicate still invalidates its valid twin.
        var rawKeys=new ArrayList<String>();
        for(var raw:file.rows()){String k=rawKey(handler,raw);rawKeys.add(k);if(k!=null)counts.merge(k,1,Integer::sum);}
        for(var raw:file.rows()) {
            Map<String,String> data=raw;String error=null;
            try{data=handler.normalize(raw);handler.references(data);}
            catch(org.springframework.web.server.ResponseStatusException e){error=e.getReason();}
            checked.add(new Row(data,error));
        }
        String id=UUID.randomUUID().toString();String duplicate=duplicate(type,sha);int valid=0;
        for(int i=0;i<checked.size();i++)if(checked.get(i).error()==null&&(rawKeys.get(i)==null||counts.get(rawKeys.get(i))==1))valid++;
        db.update("INSERT INTO import_job(id,type,status,file_name,file_sha256,row_count,valid_count,duplicate_of,created_by) VALUES(?,?,'VALIDATED',?,?,?,?,?,?)",id,type,name,sha,checked.size(),valid,duplicate,actor.getId());
        for(int i=0;i<checked.size();i++) {
            var row=checked.get(i);String error=row.error();if(rawKeys.get(i)!=null&&counts.get(rawKeys.get(i))>1)error="檔案內去重鍵重複";
            db.update("INSERT INTO import_row(job_id,row_no,status,data_json,error,request_id) VALUES(?,?,?,?,?,?)",id,i+1,error==null?"VALID":"INVALID",shared.encode(row.data()),error,ImportRowHandlers.requestId(id,i+1));
        }
        return finish(cmd,id);
    }
    static String rawKey(ImportRowHandler handler,Map<String,String> raw) {
        var canonical=new HashMap<String,String>();
        for(var e:raw.entrySet())canonical.put(e.getKey(),e.getValue()==null?null:e.getValue().trim().toUpperCase(Locale.ROOT));
        String key=handler.key(canonical);return key==null||key.contains("null")||key.isBlank()?null:key;
    }
    private String duplicate(String type,String sha) {
        var r=db.queryForList("SELECT id FROM import_job WHERE type=? AND file_sha256=? AND status IN ('COMPLETED','COMPLETED_WITH_ERRORS') AND completed_at>=TIMESTAMPADD(DAY,-30,CURRENT_TIMESTAMP(6)) ORDER BY completed_at DESC,id LIMIT 1",String.class,type,sha);
        return r.isEmpty()?null:r.get(0);
    }
    private static String filename(String name) {
        if(name==null)return "upload";name=name.replace('\\','/');name=name.substring(name.lastIndexOf('/')+1).replaceAll("[\\p{Cntrl}]","");return name.substring(0,Math.min(name.length(),200));
    }
    private Map<String,Object> row(String id,boolean lock) {
        var rows=db.queryForList("SELECT * FROM import_job WHERE id=?"+(lock?" FOR UPDATE":""),id);if(rows.isEmpty())throw fail(404,"找不到匯入工作");return rows.get(0);
    }
    private Map<String,Object> view(Map<String,Object> row) {
        var out=camel(row);out.remove("leaseToken");out.remove("leaseUntil");out.put("duplicateOfJobId",out.remove("duplicateOf"));
        out.put("note","每列獨立交易；預覽後的人工修改可能被覆寫。已完成列在取消時不回滾。");return out;
    }
    @Transactional(readOnly=true) public Map<String,Object> job(String id){return view(row(id,false));}
    @Transactional(readOnly=true) public Object list(int page) {
        page(page);return Map.of("items",db.queryForList("SELECT * FROM import_job ORDER BY created_at DESC,id LIMIT 50 OFFSET ?",(page-1)*50).stream().map(this::view).toList(),"page",page,"pageSize",50,"total",db.queryForObject("SELECT COUNT(*) FROM import_job",Long.class));
    }
    static void page(int page){if(page<1||page>100000)throw fail(400,"分頁範圍不正確");}
    @SuppressWarnings("unchecked") Map<String,String> data(Object json){return (Map<String,String>)shared.decode(json.toString());}
    @Transactional(readOnly=true) public Object rows(String id,String status,int page) {
        page(page);var job=row(id,false);var handler=handlers.get((String)job.get("type"));
        if(status!=null&&!Set.of("VALID","INVALID","PENDING","DONE","FAILED","SKIPPED").contains(status))throw fail(400,"狀態篩選不正確");
        String where=" WHERE job_id=?"+(status==null?"":" AND status=?");Object[] filter=status==null?new Object[]{id}:new Object[]{id,status};
        var args=new ArrayList<Object>(Arrays.asList(filter));args.add((page-1)*50);
        var result=new ArrayList<Map<String,Object>>();
        for(var r:db.queryForList("SELECT row_no,status,data_json,error,result_ref,request_id FROM import_row"+where+" ORDER BY row_no LIMIT 50 OFFSET ?",args.toArray())) {
            var out=camel(r);var newValues=data(r.get("data_json"));out.remove("dataJson");out.put("newValues",newValues);
            try{Object current=handler.current(newValues);out.put("currentValues",current);out.put("newValues",handler.proposed(newValues,current));}catch(org.springframework.web.server.ResponseStatusException e){out.put("currentValues",null);out.put("currentError",e.getReason());}
            if(r.get("result_ref")!=null)out.put("resultRef",shared.decode(r.get("result_ref").toString()));result.add(out);
        }
        return Map.of("items",result,"page",page,"pageSize",50,"total",db.queryForObject("SELECT COUNT(*) FROM import_row"+where,Long.class,filter),"note","目前值於讀取時計算；執行時讀取當下版本，確認後的人工修改可能被覆寫。每列獨立交易。");
    }
    public Applied confirm(String id,Confirm in,CustomUserDetails actor) {
        var c=begin(in.requestId(),actor,"imports.confirm",id,in);if(c.replay()!=null)return c.replay();
        // Business permission BEFORE import_job, as with every business service's actor-first lock order.
        var snapshot=row(id,false);shared.authorize(actor,handlers.get((String)snapshot.get("type")).permission());
        if("SUPPLIER_ITEM".equals(snapshot.get("type"))&&db.queryForObject("SELECT COUNT(*) FROM import_row WHERE job_id=? AND status='VALID' AND JSON_UNQUOTE(JSON_EXTRACT(data_json,'$.enabled'))='false'",Long.class,id)>0)
            shared.authorize(actor,"purchasing.items.delete");
        var old=row(id,true);version(old,in.expectedVersion());if(!old.get("status").equals("VALIDATED"))throw fail(409,"僅已驗證工作可確認");
        String duplicate=duplicate((String)old.get("type"),(String)old.get("file_sha256"));
        if((duplicate!=null||old.get("duplicate_of")!=null)&&!Boolean.TRUE.equals(in.acknowledgeDuplicate()))throw fail(409,"相同檔案已匯入，請確認重複匯入");
        db.update("UPDATE import_row SET status='PENDING' WHERE job_id=? AND status='VALID'",id);
        db.update("UPDATE import_job SET status='QUEUED',confirmed_by=?,confirmed_at=CURRENT_TIMESTAMP(6),duplicate_of=COALESCE(?,duplicate_of),version=version+1,updated_at=CURRENT_TIMESTAMP(6) WHERE id=?",actor.getId(),duplicate,id);
        return finish(c,id);
    }
    public Applied cancel(String id,Cancel in,CustomUserDetails actor) {
        var c=begin(in.requestId(),actor,"imports.cancel",id,in);if(c.replay()!=null)return c.replay();
        var old=row(id,true);version(old,in.expectedVersion());if(!Set.of("VALIDATED","QUEUED","RUNNING").contains(old.get("status")))throw fail(409,"工作目前不可取消");
        db.update("UPDATE import_row SET status='SKIPPED',claim_token=NULL,claimed_until=NULL,updated_at=CURRENT_TIMESTAMP(6) WHERE job_id=? AND status IN ('VALID','PENDING')",id);
        db.update("UPDATE import_job SET status='CANCELLED',lease_token=NULL,lease_until=NULL,version=version+1,completed_at=CURRENT_TIMESTAMP(6),updated_at=CURRENT_TIMESTAMP(6),done_count=(SELECT COUNT(*) FROM import_row WHERE job_id=? AND status='DONE'),failed_count=(SELECT COUNT(*) FROM import_row WHERE job_id=? AND status IN ('INVALID','FAILED')) WHERE id=?",id,id,id);
        return finish(c,id);
    }
    @Transactional(readOnly=true) public String errors(String id) {
        var job=row(id,false);var headers=handlers.get((String)job.get("type")).headers();var cols=new ArrayList<Object>(headers);cols.add("error");var csv=new StringBuilder("\ufeff").append(FinanceCsv.line(cols.toArray()));
        for(var r:db.queryForList("SELECT data_json,error FROM import_row WHERE job_id=? AND status IN ('INVALID','FAILED') ORDER BY row_no",id)) {
            var values=data(r.get("data_json"));var line=new ArrayList<Object>();for(String h:headers)line.add(values.get(h));line.add(r.get("error"));csv.append(FinanceCsv.line(line.toArray()));
        }return csv.toString();
    }
    public String template(String type){return "\ufeff"+FinanceCsv.line(handlers.get(type).headers().toArray());}
}
