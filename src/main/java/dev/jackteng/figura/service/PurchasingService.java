package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.StockPayloads.*;
import dev.jackteng.figura.pojo.CustomUserDetails;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.util.*;
import static dev.jackteng.figura.service.FinanceSupport.*;
import static dev.jackteng.figura.service.StockSupport.*;

/** Supplier payments are records only: no gateway, bank transfer, or messaging. */
@Service
@Transactional(isolation=Isolation.READ_COMMITTED)
public class PurchasingService {
    private final StockSupport s; private final StockLedger ledger; private final JdbcTemplate db;
    public PurchasingService(StockSupport s,StockLedger ledger) {this.s=s;this.ledger=ledger;this.db=s.db;}
    public List<Map<String,Object>> suppliers() {return view(db.queryForList("SELECT * FROM supplier ORDER BY code LIMIT 500"));}
    public Map<String,Object> supplier(String id) {return camel(s.row("supplier",id,false));}
    public List<Map<String,Object>> items(String supplier) {s.row("supplier",supplier,false);return view(db.queryForList("SELECT * FROM supplier_item WHERE supplier_id=? ORDER BY sku_id LIMIT 500",supplier));}
    public Applied supplier(String target,Supplier in,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,target==null?"purchasing.suppliers.create":"purchasing.suppliers.update",target,in);if(c.replay()!=null)return c.replay();String id=target==null?id():target;
        if(target==null) {
            require(in.expectedVersion()==0,"新供應商版本必須為 0");
            db.update("INSERT INTO supplier(id,code,name,contact,phone,email,payment_terms,lead_days,enabled) VALUES(?,?,?,?,?,?,?,?,?)",id,in.code(),in.name().trim(),in.contact(),in.phone(),in.email(),in.paymentTerms(),in.leadDays(),in.enabled());
        } else {
            var old=s.row("supplier",id,true);version(old,in.expectedVersion());
            db.update("UPDATE supplier SET code=?,name=?,contact=?,phone=?,email=?,payment_terms=?,lead_days=?,enabled=?,version=version+1 WHERE id=?",in.code(),in.name().trim(),in.contact(),in.phone(),in.email(),in.paymentTerms(),in.leadDays(),in.enabled(),id);
        }
        return s.finish(c,id,supplier(id));
    }
    public Applied deleteSupplier(String id,Command in,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,"purchasing.suppliers.delete",id,in);if(c.replay()!=null)return c.replay();
        var old=s.row("supplier",id,true);version(old,in.expectedVersion());db.update("UPDATE supplier SET enabled=FALSE,version=version+1 WHERE id=?",id);return s.finish(c,id,supplier(id));
    }
    public Applied item(String supplier,SupplierItem in,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,"purchasing.items.update",supplier,in);if(c.replay()!=null)return c.replay();
        return item(supplier,in,true,c);
    }
    /** Import adapter: same authorization/locks/version/audit, preserving the ordinary API's replay fingerprint. */
    public Applied item(String supplier,SupplierItem in,boolean enabled,String note,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,"purchasing.items.update",supplier,in,enabled,note);if(c.replay()!=null)return c.replay();
        // Disabling through import requires the same permission as the ordinary disable endpoint (checked before resource locks).
        if(!enabled)s.shared.authorize(actor,"purchasing.items.delete");
        return item(supplier,in,enabled,c);
    }
    private Applied item(String supplier,SupplierItem in,boolean enabled,StockSupport.Context c) {
        ledger.lockSkus(List.of(in.skuId()));s.row("supplier",supplier,true);
        var rows=db.queryForList("SELECT * FROM supplier_item WHERE supplier_id=? AND sku_id=? FOR UPDATE",supplier,in.skuId());
        String id=rows.isEmpty()?id():(String)rows.get(0).get("id");
        if(rows.isEmpty()) {require(in.expectedVersion()==0,"新供應品項版本必須為 0");db.update("INSERT INTO supplier_item(id,supplier_id,sku_id,supplier_sku,unit_cost,moq,lead_days,enabled) VALUES(?,?,?,?,?,?,?,?)",id,supplier,in.skuId(),in.supplierSku(),in.unitCost(),in.moq(),in.leadDays(),enabled);}
        else {version(rows.get(0),in.expectedVersion());db.update("UPDATE supplier_item SET supplier_sku=?,unit_cost=?,moq=?,lead_days=?,enabled=?,version=version+1 WHERE id=?",in.supplierSku(),in.unitCost(),in.moq(),in.leadDays(),enabled,id);}
        return s.finish(c,id,camel(s.row("supplier_item",id,false)));
    }
    public Applied deleteItem(String supplier,String sku,Command in,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,"purchasing.items.delete",supplier,sku,in);if(c.replay()!=null)return c.replay();
        ledger.lockSkus(List.of(sku));s.row("supplier",supplier,true);
        var rows=db.queryForList("SELECT * FROM supplier_item WHERE supplier_id=? AND sku_id=? FOR UPDATE",supplier,sku);if(rows.isEmpty())throw fail(404,"找不到供應品項");
        version(rows.get(0),in.expectedVersion());String id=(String)rows.get(0).get("id");db.update("UPDATE supplier_item SET enabled=FALSE,version=version+1 WHERE id=?",id);
        return s.finish(c,id,camel(s.row("supplier_item",id,false)));
    }
    public List<Map<String,Object>> orders() {return view(db.queryForList("SELECT * FROM purchase_order ORDER BY created_at DESC,id LIMIT 200"));}
    private List<Map<String,Object>> lines(String id) {return db.queryForList("SELECT * FROM purchase_order_line WHERE po_id=? ORDER BY sku_id,id",id);}
    public Map<String,Object> order(String id) {
        var r=camel(s.row("purchase_order",id,false));r.put("lines",view(lines(id)));r.put("payments",view(db.queryForList("SELECT * FROM supplier_payment WHERE po_id=? ORDER BY paid_at,id",id)));
        r.put("receipts",view(db.queryForList("SELECT * FROM goods_receipt WHERE po_id=? ORDER BY created_at,id",id)));
        r.put("returns",view(db.queryForList("SELECT r.* FROM purchase_return r JOIN purchase_order_line l ON l.id=r.po_line_id WHERE l.po_id=? ORDER BY r.created_at,r.id",id)));
        r.put("payableTwd",payable(id));r.put("overpaidTwd",Math.max(0,num(r.get("paidTwd"))-payable(id)));r.put("paymentRecordsOnly",true);return r;
    }
    private long payable(String id) {return db.queryForObject("SELECT COALESCE(SUM((qty-short-returned)*unit_cost),0) FROM purchase_order_line WHERE po_id=?",Long.class,id);}
    private void paymentState(String id) {
        long total=payable(id);db.update("UPDATE purchase_order SET payment_status=CASE WHEN paid_twd=0 THEN 'UNPAID' WHEN paid_twd>=? THEN 'PAID' ELSE 'PARTIAL' END WHERE id=?",total,id);
    }
    private void event(String po,StockSupport.Context cmd,Object before,String note) {
        db.update("INSERT INTO purchase_order_event(id,po_id,request_id,actor_id,action,before_snapshot,after_snapshot,note) VALUES(?,?,?,?,?,?,?,?)",id(),po,cmd.requestId(),cmd.actor(),cmd.action(),before==null?null:s.shared.encode(before),s.shared.encode(order(po)),note.trim());
    }
    private void supplierActive(String id) {
        var r=db.queryForList("SELECT * FROM supplier WHERE id=? FOR SHARE",id);if(r.isEmpty())throw fail(404,"找不到供應商");require(num(r.get(0).get("enabled"))==1,"供應商已停用");
    }
    private void expectedDate(java.time.LocalDate date) {if(date.getYear()<1000||date.getYear()>9999)throw fail(400,"預計到貨日期超過支援範圍");}
    private void validateLines(List<PoLine> lines) {
        var seen=new HashSet<String>();
        for(var l:lines) {
            require(seen.add(l.skuId()),"同一採購單款式不可重複");
            if(l.preorderBatchId()!=null) {
                var rows=db.queryForList("SELECT sku_id FROM preorder_batch WHERE id=?",l.preorderBatchId());require(!rows.isEmpty()&&l.skuId().equals(rows.get(0).get("sku_id")),"預購批次與款式不符");
            }
        }
    }
    private void insertLines(String id,List<PoLine> lines) {
        for(var l:lines) db.update("INSERT INTO purchase_order_line(id,po_id,sku_id,qty,unit_cost,preorder_batch_id) VALUES(?,?,?,?,?,?)",id(),id,l.skuId(),l.qty(),l.unitCost(),l.preorderBatchId());
    }
    public Applied po(String target,Po in,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,target==null?"purchasing.orders.create":"purchasing.orders.update",target,in);if(c.replay()!=null)return c.replay();
        expectedDate(in.expectedAt());var skus=new TreeSet<String>();in.lines().forEach(l->skus.add(l.skuId()));if(target!=null)lines(target).forEach(l->skus.add((String)l.get("sku_id")));
        ledger.lockSkus(skus);validateLines(in.lines());supplierActive(in.supplierId());String id=target==null?id():target;Object before=null;
        if(target==null) {
            require(in.expectedVersion()==0,"新採購單版本必須為 0");db.update("INSERT INTO purchase_order(id,supplier_id,expected_at,created_by) VALUES(?,?,?,?)",id,in.supplierId(),in.expectedAt(),actor.getId());
        } else {
            var old=s.row("purchase_order",id,true);version(old,in.expectedVersion());require(old.get("status").equals("DRAFT"),"僅草稿可修改");before=order(id);
            db.update("DELETE FROM purchase_order_line WHERE po_id=?",id);db.update("UPDATE purchase_order SET supplier_id=?,expected_at=?,version=version+1 WHERE id=?",in.supplierId(),in.expectedAt(),id);
        }
        insertLines(id,in.lines());event(id,c,before,in.note());return s.finish(c,id,order(id));
    }
    public Applied poCommand(String id,String action,Command in,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,"purchasing.orders."+action,id,in);if(c.replay()!=null)return c.replay();
        var old=s.row("purchase_order",id,true);version(old,in.expectedVersion());var before=order(id);
        boolean complete=lines(id).stream().allMatch(l->integer(l,"received")+integer(l,"short")==integer(l,"qty"));
        String state=PurchasingRules.transition((String)old.get("status"),action,integer(old,"created_by"),actor.getId(),complete);
        if(action.equals("approve")) db.update("UPDATE purchase_order SET status=?,approved_by=?,approved_at=CURRENT_TIMESTAMP(6),version=version+1 WHERE id=?",state,actor.getId(),id);
        else db.update("UPDATE purchase_order SET status=?,version=version+1 WHERE id=?",state,id);
        event(id,c,before,in.note());return s.finish(c,id,order(id));
    }
    public List<Map<String,Object>> receipts() {return view(db.queryForList("SELECT * FROM goods_receipt ORDER BY created_at DESC,id LIMIT 200"));}
    public Map<String,Object> receipt(String id) {
        var r=camel(s.row("goods_receipt",id,false));r.put("lines",view(db.queryForList("SELECT * FROM goods_receipt_line WHERE receipt_id=? ORDER BY po_line_id",id)));return r;
    }
    public Applied receive(Receipt in,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,"purchasing.receipts.create",in);if(c.replay()!=null)return c.replay();
        var known=lines(in.poId());require(!known.isEmpty(),"採購單無明細");
        var selected=new TreeMap<String,Map<String,Object>>();var seen=new HashSet<String>();
        for(var l:in.lines()) {
            require(seen.add(l.poLineId()),"收貨明細重複");
            var line=known.stream().filter(x->x.get("id").equals(l.poLineId())).findFirst().orElseThrow(()->fail(400,"明細不屬於此採購單"));
            require(l.accepted()+l.defective()+l.shortQty()>0,"收貨數量不可全為零");selected.put(l.poLineId(),line);
        }
        var inv=ledger.lockSkus(selected.values().stream().map(l->(String)l.get("sku_id")).toList());
        for(var e:inv.entrySet())ledger.initialize(e.getKey(),e.getValue(),actor.getId(),in.requestId());
        String quarantine=in.lines().stream().anyMatch(l->l.defective()>0)?ledger.standardWarehouse("QUARANTINE","QUARANTINE"):null;
        require(ledger.warehouse(new Position(in.warehouseId(),null),true).get("type").equals("SELLABLE"),"良品必須入可售倉");
        for(var e:inv.entrySet()) {
            var positions=new ArrayList<Position>();
            for(var l:in.lines()) if(selected.get(l.poLineId()).get("sku_id").equals(e.getKey())) {
                positions.add(new Position(in.warehouseId(),l.locationId()));if(l.defective()>0)positions.add(new Position(quarantine,null));
            }
            ledger.lockPositions(e.getKey(),positions);
        }
        var po=s.row("purchase_order",in.poId(),true);version(po,in.expectedVersion());var before=order(in.poId());
        // Recheck membership and quantities after all inventory/balance locks, before document writes.
        PurchasingRules.transition((String)po.get("status"),"receipt",integer(po,"created_by"),actor.getId(),false);
        String id=id();db.update("INSERT INTO goods_receipt(id,po_id,warehouse_id,request_id,actor_id,note) VALUES(?,?,?,?,?,?)",id,in.poId(),in.warehouseId(),in.requestId(),actor.getId(),in.note().trim());
        for(var l:in.lines()) {
            var line=s.row("purchase_order_line",l.poLineId(),true);require(in.poId().equals(line.get("po_id")),"採購明細已變更");
            require(integer(line,"received")+integer(line,"short")+l.accepted()+l.defective()+l.shortQty()<=integer(line,"qty"),"收貨與短缺累計不可超過訂購量");
            String sku=(String)line.get("sku_id");long unit=num(line.get("unit_cost"));
            ledger.receive(sku,new Position(in.warehouseId(),l.locationId()),l.accepted(),unit,l.poLineId(),actor.getId(),in.requestId(),id,"RECEIVE");
            if(l.defective()>0)ledger.receive(sku,new Position(quarantine,null),l.defective(),unit,l.poLineId(),actor.getId(),in.requestId(),id,"RECEIVE");
            db.update("UPDATE purchase_order_line SET received=received+?,accepted=accepted+?,defective=defective+?,short=short+? WHERE id=?",l.accepted()+l.defective(),l.accepted(),l.defective(),l.shortQty(),l.poLineId());
            db.update("INSERT INTO goods_receipt_line(receipt_id,po_line_id,location_id,accepted,defective,short) VALUES(?,?,?,?,?,?)",id,l.poLineId(),l.locationId(),l.accepted(),l.defective(),l.shortQty());ledger.invariant(sku);
        }
        boolean complete=lines(in.poId()).stream().allMatch(l->integer(l,"received")+integer(l,"short")==integer(l,"qty"));
        String state=PurchasingRules.transition((String)po.get("status"),"receipt",integer(po,"created_by"),actor.getId(),complete);
        db.update("UPDATE purchase_order SET status=?,version=version+1 WHERE id=?",state,in.poId());paymentState(in.poId());event(in.poId(),c,before,in.note());
        return s.finish(c,id,Map.of("receipt",receipt(id),"order",order(in.poId())));
    }
    public Applied purchaseReturn(PurchaseReturn in,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,"purchasing.returns.create",in);if(c.replay()!=null)return c.replay();
        var known=s.row("purchase_order_line",in.poLineId(),false);String sku=(String)known.get("sku_id"),po=(String)known.get("po_id");
        var inv=ledger.lockSkus(List.of(sku)).get(sku);version(inv,in.inventoryVersion());ledger.initialize(sku,inv,actor.getId(),in.requestId());ledger.lockPositions(sku,List.of(in.from()));
        var old=s.row("purchase_order",po,true);version(old,in.expectedVersion());require(Set.of("PARTIAL","RECEIVED").contains(old.get("status")),"僅已收貨且未結案採購單可退貨");var before=order(po);
        var line=s.row("purchase_order_line",in.poLineId(),true);require(integer(line,"returned")+in.qty()<=integer(line,"received"),"退貨不可超過已收貨數量");
        String type=(String)ledger.warehouse(in.from(),true).get("type");require(!type.equals("SCRAP"),"報廢庫存不可退貨");Long unit=ledger.cost(sku).average();
        ledger.changeBalance(sku,in.from(),-in.qty());if(type.equals("SELLABLE"))ledger.changeInventory(sku,-in.qty());
        ledger.removeLots(sku,in.from(),null,in.qty(),in.poLineId());ledger.saveCost(sku,ledger.cost(sku).remove(in.qty()));if(!type.equals("SELLABLE"))db.update("UPDATE sku_inventory SET version=version+1 WHERE sku_id=?",sku);
        String id=id();db.update("INSERT INTO purchase_return(id,po_line_id,warehouse_id,location_id,qty,request_id,actor_id,note) VALUES(?,?,?,?,?,?,?,?)",id,in.poLineId(),in.from().warehouseId(),in.from().locationId(),in.qty(),in.requestId(),actor.getId(),in.note().trim());
        ledger.movement(sku,in.from(),null,in.qty(),"PURCHASE_RETURN",id,unit,actor.getId(),in.requestId());
        db.update("UPDATE purchase_order_line SET returned=returned+? WHERE id=?",in.qty(),in.poLineId());db.update("UPDATE purchase_order SET version=version+1 WHERE id=?",po);paymentState(po);ledger.invariant(sku);event(po,c,before,in.note());
        return s.finish(c,id,Map.of("id",id,"order",order(po)));
    }
    public Applied payment(SupplierPayment in,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,"purchasing.payments.create",in);if(c.replay()!=null)return c.replay();
        var po=s.row("purchase_order",in.poId(),true);version(po,in.expectedVersion());require(Set.of("APPROVED","PARTIAL","RECEIVED","CLOSED").contains(po.get("status")),"僅審核後可記錄付款");
        require(num(po.get("paid_twd"))+in.amount()<=payable(in.poId()),"付款紀錄不可超過應付採購金額");var before=order(in.poId());String id=id();
        var at=local(in.paidAt());if(at.getYear()<1000||at.getYear()>9999)throw fail(400,"付款日期不正確");
        db.update("INSERT INTO supplier_payment(id,po_id,amount,paid_at,note,request_id,actor_id) VALUES(?,?,?,?,?,?,?)",id,in.poId(),in.amount(),at,in.note().trim(),in.requestId(),actor.getId());
        db.update("UPDATE purchase_order SET paid_twd=paid_twd+?,version=version+1 WHERE id=?",in.amount(),in.poId());paymentState(in.poId());event(in.poId(),c,before,in.note());
        return s.finish(c,id,Map.of("id",id,"paymentRecordsOnly",true,"order",order(in.poId())));
    }
    public List<Map<String,Object>> history(String id) {s.row("purchase_order",id,false);return view(db.queryForList("SELECT * FROM purchase_order_event WHERE po_id=? ORDER BY created_at,id",id));}
    public List<Map<String,Object>> openLines() {
        return view(db.queryForList("""
            SELECT l.*,o.supplier_id,o.status,o.expected_at,o.expected_at<CURRENT_DATE overdue,l.qty-l.received-l.short open_qty
            FROM purchase_order_line l JOIN purchase_order o ON o.id=l.po_id
            WHERE o.status IN ('SUBMITTED','APPROVED','PARTIAL') AND l.qty>l.received+l.short ORDER BY o.expected_at,o.id,l.sku_id LIMIT 500
            """));
    }
    public Map<String,Object> stats(String supplier) {
        s.row("supplier",supplier,false);
        var r=camel(db.queryForMap("""
            SELECT COUNT(*) received_orders,AVG(CASE WHEN d.received_at<DATE_ADD(o.expected_at,INTERVAL 1 DAY) THEN 1 ELSE 0 END) on_time_rate,
              AVG(TIMESTAMPDIFF(SECOND,COALESCE(o.approved_at,o.created_at),d.received_at)/86400.0) average_lead_days
            FROM purchase_order o JOIN (SELECT po_id,MAX(created_at) received_at FROM goods_receipt GROUP BY po_id) d ON d.po_id=o.id
            WHERE o.supplier_id=? AND o.status IN ('RECEIVED','CLOSED')
            """,supplier));
        r.putAll(camel(db.queryForMap("""
            SELECT COALESCE(SUM(l.qty*l.unit_cost),0) purchase_twd,COALESCE(SUM((l.qty-l.short-l.returned)*l.unit_cost),0) net_purchase_twd,
              SUM(l.defective)/NULLIF(SUM(l.received),0) defective_rate,SUM(l.short)/NULLIF(SUM(l.qty),0) short_rate
            FROM purchase_order_line l JOIN purchase_order o ON o.id=l.po_id WHERE o.supplier_id=? AND o.status NOT IN ('DRAFT','CANCELLED')
            """,supplier)));return r;
    }
    public List<Map<String,Object>> requests() {return view(db.queryForList("SELECT * FROM purchase_request ORDER BY created_at DESC,id LIMIT 200"));}
    public Applied request(Request in,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,"purchasing.requests.create",in);if(c.replay()!=null)return c.replay();ledger.lockSkus(List.of(in.skuId()));String id=id();
        db.update("INSERT INTO purchase_request(id,sku_id,qty,reason,created_by) VALUES(?,?,?,?,?)",id,in.skuId(),in.qty(),in.reason().trim(),actor.getId());return s.finish(c,id,camel(s.row("purchase_request",id,false)));
    }
    public Applied reject(String id,Command in,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,"purchasing.requests.reject",id,in);if(c.replay()!=null)return c.replay();var r=s.row("purchase_request",id,true);version(r,in.expectedVersion());require(r.get("status").equals("OPEN"),"需求單已處理");
        db.update("UPDATE purchase_request SET status='REJECTED',version=version+1 WHERE id=?",id);return s.finish(c,id,camel(s.row("purchase_request",id,false)));
    }
    public Applied convert(String id,Convert in,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,"purchasing.requests.convert",id,in);if(c.replay()!=null)return c.replay();var known=s.row("purchase_request",id,false);
        expectedDate(in.expectedAt());ledger.lockSkus(List.of((String)known.get("sku_id")));supplierActive(in.supplierId());var r=s.row("purchase_request",id,true);version(r,in.expectedVersion());require(r.get("status").equals("OPEN"),"需求單已處理");String po=id();
        db.update("INSERT INTO purchase_order(id,supplier_id,expected_at,created_by) VALUES(?,?,?,?)",po,in.supplierId(),in.expectedAt(),actor.getId());
        insertLines(po,List.of(new PoLine((String)r.get("sku_id"),integer(r,"qty"),in.unitCost(),null)));
        db.update("UPDATE purchase_request SET status='CONVERTED',po_id=?,version=version+1 WHERE id=?",po,id);event(po,c,null,in.note());return s.finish(c,po,order(po));
    }
}
