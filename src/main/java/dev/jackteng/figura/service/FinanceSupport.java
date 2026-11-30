package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jackteng.figura.mapper.FulfillmentMapper;
import dev.jackteng.figura.pojo.CustomUserDetails;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/** Domain audit helpers; callers own the transaction and resource locks. */
@Component
public class FinanceSupport {
    static final ZoneOffset TAIPEI=ZoneOffset.ofHours(8);
    final JdbcTemplate db; private final ObjectMapper json; private final FulfillmentMapper staff;
    public FinanceSupport(JdbcTemplate db,ObjectMapper json,FulfillmentMapper staff) { this.db=db;this.json=json;this.staff=staff; }
    static ResponseStatusException fail(int status,String message) { return new ResponseStatusException(HttpStatus.valueOf(status),message); }
    String authorize(CustomUserDetails actor,String code) {
        String name=lockActor(actor);
        if(staff.lockPermission(actor.getId(),code).isEmpty()) throw fail(403,"員工或操作授權已失效");
        return name;
    }
    /** Worker prelocks only the actor; the business service retains its own live permission check and message. */
    String lockActor(CustomUserDetails actor) {
        String name=actor==null?null:staff.lockActor(actor.getId());
        if(name==null)throw fail(403,"員工或操作授權已失效");return name;
    }
    String encode(Object value) { try { return json.writeValueAsString(value); } catch(Exception e) { throw new IllegalStateException(e); } }
    Object decode(String value) { try { return json.readValue(value,Object.class); } catch(Exception e) { throw new IllegalStateException(e); } }
    String hash(Object... values) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(values))); } catch(Exception e) { throw new IllegalStateException(e); } }
    private String auditTable(String domain) {
        return switch(domain) { case "recon" -> "recon_audit"; case "invoice" -> "invoice_audit"; case "ship_batch" -> "ship_batch_audit"; default -> throw new IllegalArgumentException(); };
    }
    String replay(String domain,String request,int actor,String action,String fp) {
        var rows=db.queryForList("SELECT * FROM "+auditTable(domain)+" WHERE request_id=?",request);
        if(rows.isEmpty()) return null;
        var r=rows.get(0);
        if(num(r.get("actor_id"))!=actor||!action.equals(r.get("action"))||!fp.equals(r.get("fingerprint"))) throw fail(409,"操作編號已用於不同內容");
        return (String)r.get("target_id");
    }
    void audit(String domain,String request,String target,Integer actor,String name,String action,String fp,Integer before,int after,String note) {
        try { db.update("INSERT INTO "+auditTable(domain)+"(request_id,target_id,actor_id,actor_username,action,fingerprint,before_version,after_version,note) VALUES(?,?,?,?,?,?,?,?,?)",
                request,target,actor,name,action,fp,before,after,note); }
        catch(DuplicateKeyException e) { throw fail(409,"操作編號已被使用，請以原操作核對"); }
    }
    Map<String,Object> row(String table,String id,boolean lock) {
        if(!Set.of("recon_batch","recon_item","invoice","ship_batch","shipment_exception","shipment").contains(table)) throw new IllegalArgumentException();
        var rows=db.queryForList("SELECT * FROM "+table+" WHERE id=?"+(lock?" FOR UPDATE":""),id);
        if(rows.isEmpty()) throw fail(404,"找不到資料"); return rows.get(0);
    }
    void customer(String id) { if(db.queryForList("SELECT id FROM customer WHERE id=? FOR UPDATE",id).isEmpty()) throw fail(404,"找不到顧客"); }
    static long num(Object v) { return v instanceof Boolean b?(b?1:0):v==null?0:((Number)v).longValue(); }
    static void version(Map<String,Object> r,int expected) { if(num(r.get("version"))!=expected) throw fail(409,"資料已變更，請重新核對"); }
    static LocalDateTime local(Object v) { return v instanceof Timestamp t?t.toLocalDateTime():(LocalDateTime)v; }
    static LocalDateTime local(OffsetDateTime v) { return v.withOffsetSameInstant(TAIPEI).toLocalDateTime(); }
    static void period(OffsetDateTime from,OffsetDateTime to) {
        if(from==null||to==null||!from.isBefore(to)||Duration.between(from,to).compareTo(Duration.ofDays(366))>0)
            throw fail(400,"期間需遞增且不超過 366 天（起含迄不含）");
        if(from.getYear()<1000||from.getYear()>9999||to.getYear()<1000||to.getYear()>9999||local(from).getYear()<1000||local(from).getYear()>9999||local(to).getYear()<1000||local(to).getYear()>9999)throw fail(400,"時間超過支援範圍");
    }
    static Map<String,Object> camel(Map<String,Object> row) {
        var out=new LinkedHashMap<String,Object>();
        row.forEach((key,value)->{var name=new StringBuilder();boolean upper=false;for(char c:key.toCharArray()){if(c=='_')upper=true;else {name.append(upper?Character.toUpperCase(c):c);upper=false;}}out.put(name.toString(),value);});return out;
    }
    static Map<String,Object> mock(Map<String,Object> row) { var out=camel(row);out.put("mock",true);out.put("label","模擬");return out; }
}
