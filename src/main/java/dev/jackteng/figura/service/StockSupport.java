package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.StockPayloads.Applied;
import dev.jackteng.figura.pojo.CustomUserDetails;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.util.*;
import static dev.jackteng.figura.service.FinanceSupport.*;

/** Callers own a READ_COMMITTED transaction. No independent commit or external I/O. */
@Component
public class StockSupport {
    final JdbcTemplate db; final FinanceSupport shared; final boolean enabled;
    public StockSupport(JdbcTemplate db,FinanceSupport shared,@org.springframework.beans.factory.annotation.Value("${shop.stock.enabled:false}") boolean enabled) {this.db=db;this.shared=shared;this.enabled=enabled;}
    record Context(String requestId,int actor,String action,String fingerprint,String inputJson,Applied replay) {}
    Context begin(String request,CustomUserDetails actor,String permission,Object... body) {
        // Rollback baseline: with the gate off no SKU can be newly initialized and no P3 document is written.
        // Hooks in payment/refund/adjust still maintain SKUs that were initialized before the gate was turned off.
        if(!enabled) throw fail(404,"多倉進銷存尚未啟用");
        shared.authorize(actor,permission);
        String fp=shared.hash(body);
        var rows=db.queryForList("SELECT * FROM stock_command WHERE request_id=?",request);
        Applied replay=null;
        if(!rows.isEmpty()) {
            var r=rows.get(0);
            if(num(r.get("actor_id"))!=actor.getId()||!permission.equals(r.get("action"))||!fp.equals(r.get("fingerprint"))) throw fail(409,"操作編號已用於不同內容或員工");
            replay=new Applied(shared.decode(r.get("result_json").toString()),true);
        }
        return new Context(request,actor.getId(),permission,fp,shared.encode(body),replay);
    }
    Applied finish(Context cmd,String target,Object result) {
        try { db.update("INSERT INTO stock_command(request_id,actor_id,action,fingerprint,target_id,input_json,result_json) VALUES(?,?,?,?,?,?,?)",cmd.requestId(),cmd.actor(),cmd.action(),cmd.fingerprint(),target,cmd.inputJson(),shared.encode(result)); }
        catch(DuplicateKeyException e) {throw fail(409,"操作編號已被使用，請以原操作重試核對");}
        return new Applied(result,false);
    }
    Map<String,Object> row(String table,String id,boolean lock) {
        if(!Set.of("stock_warehouse","stock_location","supplier","supplier_item","purchase_request","purchase_order","purchase_order_line","goods_receipt","stocktake","stocktake_line").contains(table)) throw new IllegalArgumentException();
        var rows=db.queryForList("SELECT * FROM "+table+" WHERE id=?"+(lock?" FOR UPDATE":""),id);
        if(rows.isEmpty()) throw fail(404,"找不到資料");return rows.get(0);
    }
    static String id() {return UUID.randomUUID().toString();}
    static void require(boolean condition,String message) {if(!condition) throw fail(409,message);}
    static int integer(Map<String,Object> r,String key) {return Math.toIntExact(num(r.get(key)));}
    static List<Map<String,Object>> view(List<Map<String,Object>> rows) {return rows.stream().map(FinanceSupport::camel).toList();}
}
