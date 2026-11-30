package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.FinancePayloads.*;
import dev.jackteng.figura.dto.ShippingPayloads;
import dev.jackteng.figura.pojo.CustomUserDetails;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.util.HtmlUtils;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static dev.jackteng.figura.service.FinanceSupport.*;

/** Operational batches reuse shipment as the delivery aggregate; no inventory/state duplication. */
@Service
public class FulfillmentBatchService {
    private final FinanceSupport ops;private final JdbcTemplate db;private final ShipmentService shipments;private final ShipmentReader reader;
    public FulfillmentBatchService(FinanceSupport ops,ShipmentService shipments,ShipmentReader reader) {this.ops=ops;db=ops.db;this.shipments=shipments;this.reader=reader;}
    private List<String> ids(String batch) {return db.queryForList("SELECT shipment_id FROM ship_batch_item WHERE batch_id=? ORDER BY shipment_id",String.class,batch);}
    /**
     * Lock the entire union before calling single-shipment commands: sorted customers -> stock orders ->
     * sorted preorder batches -> preorder orders -> sorted shipments -> operational batch.
     * Customer locks also serialize merges/holds; membership is re-read after acquiring them.
     */
    private void lockResources(List<String> ids) {
        var customers=new TreeSet<String>();
        for(String id:ids)customers.add((String)ops.row("shipment",id,false).get("customer_id"));
        customers.forEach(ops::customer);
        var stocks=new TreeSet<String>();var pres=new TreeSet<String>();var batches=new TreeSet<String>();
        for(String id:ids)for(var r:db.queryForList("SELECT stock_order_id,preorder_order_id FROM shipment_item WHERE shipment_id=?",id)) {
            if(r.get("stock_order_id")!=null)stocks.add((String)r.get("stock_order_id"));
            if(r.get("preorder_order_id")!=null)pres.add((String)r.get("preorder_order_id"));
        }
        for(String id:stocks)db.queryForList("SELECT id FROM customer_order WHERE id=? FOR UPDATE",id);
        for(String id:pres)batches.add(db.queryForObject("SELECT batch_id FROM preorder_order WHERE id=?",String.class,id));
        for(String id:batches)db.queryForList("SELECT id FROM preorder_batch WHERE id=? FOR UPDATE",id);
        for(String id:pres)db.queryForList("SELECT id FROM preorder_order WHERE id=? FOR UPDATE",id);
        for(String id:ids)ops.row("shipment",id,true);
    }
    @Transactional(readOnly=true) public List<Map<String,Object>> list() {return db.queryForList("SELECT * FROM ship_batch ORDER BY created_at DESC,id LIMIT 500").stream().map(FinanceSupport::mock).toList();}
    @Transactional(readOnly=true) public Map<String,Object> detail(String id) {
        var out=mock(ops.row("ship_batch",id,false));out.put("shipments",ids(id).stream().map(s->reader.view(db.queryForMap(ShipmentReader.SELECT+" WHERE s.id=?",s))).toList());
        out.put("audit",db.queryForList("SELECT * FROM ship_batch_audit WHERE target_id=? ORDER BY created_at,request_id",id).stream().map(FinanceSupport::camel).toList());return out;
    }
    @Transactional(isolation=Isolation.READ_COMMITTED) public Applied create(BatchCreate in,CustomUserDetails actor) {
        String name=ops.authorize(actor,"fulfillment.batches.create");var sorted=new TreeSet<>(in.shipmentIds());
        if(sorted.size()!=in.shipmentIds().size())throw fail(400,"出貨單不可重複");var ids=List.copyOf(sorted);
        String fp=ops.hash(ids);String old=ops.replay("ship_batch",in.requestId(),actor.getId(),"CREATE",fp);if(old!=null)return new Applied(detail(old),true);
        lockResources(ids);
        String id=UUID.randomUUID().toString();db.update("INSERT INTO ship_batch(id,created_by) VALUES(?,?)",id,actor.getId());
        for(String shipment:ids) {
            var v=reader.view(db.queryForMap(ShipmentReader.SELECT+" WHERE s.id=?",shipment));
            if(!v.status().equals("READY")||v.heldAt()!=null||v.mergedInto()!=null)throw fail(409,"只接受未暫存且待出貨的出貨單");
            try {db.update("INSERT INTO ship_batch_item(batch_id,shipment_id) VALUES(?,?)",id,shipment);}catch(DuplicateKeyException e){throw fail(409,"出貨單已在未結束的批次中");}
        }
        ops.audit("ship_batch",in.requestId(),id,actor.getId(),name,"CREATE",fp,null,1,"建立模擬出貨批次");return new Applied(detail(id),false);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED) public Applied status(String id,BatchStatus in,CustomUserDetails actor) {
        String name=ops.authorize(actor,"fulfillment.batches.status");
        // Acquire the existing ship grant before locking business resources, including on replay.
        if(in.status().equals("SHIPPED"))ops.authorize(actor,"shipments.ship.mock");
        String fp=ops.hash(id,in.expectedVersion(),in.status());String old=ops.replay("ship_batch",in.requestId(),actor.getId(),"STATUS",fp);if(old!=null)return new Applied(detail(old),true);
        ops.row("ship_batch",id,false);var ids=ids(id);lockResources(ids);var batch=ops.row("ship_batch",id,true);version(batch,in.expectedVersion());
        String before=(String)batch.get("status");
        if(!(before.equals("OPEN")&&(in.status().equals("PICKING")||in.status().equals("CANCELLED")))&&!(before.equals("PICKING")&&(in.status().equals("SHIPPED")||in.status().equals("CANCELLED"))))throw fail(409,"批次狀態轉換不正確");
        // 既有出貨指令會以 FOR UPDATE 鎖該配送方式列；批次先依代碼順序鎖全部配送方式，避免兩個批次以相反順序互等
        if(in.status().equals("SHIPPED"))db.queryForList("SELECT code FROM shipping_method ORDER BY code FOR UPDATE");
        if(in.status().equals("SHIPPED"))for(String shipment:ids) {
            var s=ops.row("shipment",shipment,false);String request=UUID.nameUUIDFromBytes(("SHIP_BATCH|"+in.requestId()+"|"+shipment).getBytes(StandardCharsets.UTF_8)).toString();
            // Proxied REQUIRED transaction joins this batch transaction; any failure rolls back all shipments and audits.
            shipments.command(shipment,"SHIP",new ShippingPayloads.Command(request,(int)num(s.get("version")),"模擬出貨批次 "+id,false),actor);
        }
        db.update("UPDATE ship_batch SET status=?,version=version+1 WHERE id=?",in.status(),id);
        if(Set.of("SHIPPED","CANCELLED").contains(in.status()))db.update("UPDATE ship_batch_item SET active=FALSE WHERE batch_id=?",id);
        ops.audit("ship_batch",in.requestId(),id,actor.getId(),name,"STATUS",fp,in.expectedVersion(),in.expectedVersion()+1,"模擬批次 "+before+" → "+in.status());return new Applied(detail(id),false);
    }
    private List<Map<String,Object>> lines(String shipment) {
        return db.queryForList("""
            SELECT i.shipment_id,l.sku_id,s.code sku_code,l.title,l.label,l.quantity,l.order_id,'STOCK' order_kind
              FROM shipment_item i JOIN customer_order o ON o.id=i.stock_order_id
              JOIN customer_order_line l ON l.order_id=o.id JOIN catalog_sku s ON s.id=l.sku_id
             WHERE i.shipment_id=? AND NOT(o.status IN ('CANCELLED','EXPIRED','REFUNDED') AND o.fulfillment_status='UNFULFILLED')
            UNION ALL
            SELECT i.shipment_id,b.sku_id,s.code,p.product_title,p.sku_label,p.quantity,p.id,'PREORDER'
              FROM shipment_item i JOIN preorder_order p ON p.id=i.preorder_order_id
              JOIN preorder_batch b ON b.id=p.batch_id JOIN catalog_sku s ON s.id=b.sku_id
             WHERE i.shipment_id=? AND NOT(p.status IN ('CANCELLED','EXPIRED','REFUNDED') AND p.fulfillment_status='UNFULFILLED')
            ORDER BY sku_id,order_id
            """,shipment,shipment);
    }
    @Transactional(readOnly=true) public Map<String,Object> pickList(String id) {
        ops.row("ship_batch",id,false);var totals=new TreeMap<String,Map<String,Object>>();var details=new ArrayList<Map<String,Object>>();
        for(String shipment:ids(id)) {
            var lines=lines(shipment);details.add(Map.of("shipmentId",shipment,"items",lines.stream().map(FinanceSupport::camel).toList()));
            for(var line:lines) {
                String sku=(String)line.get("sku_id");var total=totals.computeIfAbsent(sku,k->{var m=new LinkedHashMap<String,Object>(line);m.remove("shipment_id");m.remove("order_id");m.remove("order_kind");m.put("quantity",0L);return m;});
                total.put("quantity",Math.addExact(num(total.get("quantity")),num(line.get("quantity"))));
            }
        }
        return Map.of("batchId",id,"mock",true,"label","模擬揀貨清單","skus",totals.values().stream().map(FinanceSupport::camel).toList(),"shipments",details);
    }
    private static String html(Object v) {return HtmlUtils.htmlEscape(v==null?"":v.toString());}
    @Transactional(readOnly=true) public String labels(String id) {
        ops.row("ship_batch",id,false);StringBuilder out=new StringBuilder("<!doctype html><html lang=\"zh-Hant\"><meta charset=\"UTF-8\"><title>模擬物流標籤</title><style>body{font-family:sans-serif}article{position:relative;border:2px dashed #666;padding:24px;margin:12px;break-after:page}article::after{content:'模擬物流標籤，非真實託運單';position:absolute;top:45%;left:5%;width:90%;color:#a00;opacity:.18;font-size:28px;transform:rotate(-15deg);pointer-events:none}h2{color:#a00}pre{white-space:pre-wrap;overflow-wrap:anywhere}</style><body>");
        for(String shipment:ids(id)) {
            var v=reader.view(db.queryForMap(ShipmentReader.SELECT+" WHERE s.id=?",shipment));
            out.append("<article><h2>模擬物流標籤，非真實託運單</h2><p>出貨單 ").append(html(shipment)).append("</p><p>").append(html(v.methodName())).append("</p><pre>");
            v.destination().forEach((key,value)->out.append(html(key)).append(": ").append(html(value)).append("\n"));
            out.append("</pre><p>模擬貨件號：").append(html(v.trackingNumber())).append("</p></article>");
        }
        return out.append("</body></html>").toString();
    }
    @Transactional(readOnly=true) public String export(String id) {
        ops.row("ship_batch",id,false);StringBuilder out=new StringBuilder(FinanceCsv.line("模擬出貨","shipment_id","order_kind","order_id","sku_id","sku_code","title","label","quantity"));
        for(String shipment:ids(id))for(var l:lines(shipment))out.append(FinanceCsv.line("模擬",shipment,l.get("order_kind"),l.get("order_id"),l.get("sku_id"),l.get("sku_code"),l.get("title"),l.get("label"),l.get("quantity")));return out.toString();
    }
    @Transactional(readOnly=true) public List<Map<String,Object>> exceptions() {return db.queryForList("SELECT * FROM shipment_exception ORDER BY created_at DESC,id LIMIT 500").stream().map(FinanceSupport::mock).toList();}
    @Transactional(isolation=Isolation.READ_COMMITTED) public Applied exception(ShipmentException in,CustomUserDetails actor) {
        String name=ops.authorize(actor,"fulfillment.exceptions.create"),note=in.note().trim(),fp=ops.hash(in.shipmentId(),in.expectedVersion(),in.type(),note);
        String old=ops.replay("ship_batch",in.requestId(),actor.getId(),"EXCEPTION",fp);if(old!=null)return new Applied(mock(ops.row("shipment_exception",old,false)),true);
        var known=ops.row("shipment",in.shipmentId(),false);ops.customer((String)known.get("customer_id"));var s=ops.row("shipment",in.shipmentId(),true);version(s,in.expectedVersion());
        String id=UUID.randomUUID().toString();db.update("INSERT INTO shipment_exception(id,shipment_id,type,note,created_by) VALUES(?,?,?,?,?)",id,in.shipmentId(),in.type(),note,actor.getId());
        db.update("UPDATE shipment SET version=version+1 WHERE id=?",in.shipmentId());
        ops.audit("ship_batch",in.requestId(),id,actor.getId(),name,"EXCEPTION",fp,in.expectedVersion(),1,note);return new Applied(mock(ops.row("shipment_exception",id,false)),false);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED) public Applied resolve(String id,ReasonCommand in,CustomUserDetails actor) {
        String name=ops.authorize(actor,"fulfillment.exceptions.resolve"),note=in.note().trim(),fp=ops.hash(id,in.expectedVersion(),note);
        String old=ops.replay("ship_batch",in.requestId(),actor.getId(),"RESOLVE",fp);if(old!=null)return new Applied(mock(ops.row("shipment_exception",old,false)),true);
        var r=ops.row("shipment_exception",id,true);version(r,in.expectedVersion());if(!"OPEN".equals(r.get("status")))throw fail(409,"例外已處理");
        db.update("UPDATE shipment_exception SET status='RESOLVED',resolution_note=?,resolved_by=?,resolved_at=CURRENT_TIMESTAMP(6),version=version+1 WHERE id=?",note,actor.getId(),id);
        ops.audit("ship_batch",in.requestId(),id,actor.getId(),name,"RESOLVE",fp,in.expectedVersion(),in.expectedVersion()+1,note);return new Applied(mock(ops.row("shipment_exception",id,false)),false);
    }
}
