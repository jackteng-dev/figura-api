package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.StockPayloads.*;
import dev.jackteng.figura.pojo.CustomUserDetails;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.util.*;
import static dev.jackteng.figura.service.FinanceSupport.*;
import static dev.jackteng.figura.service.StockSupport.*;

@Service
@Transactional(isolation=Isolation.READ_COMMITTED)
public class StockInventoryService {
    private final StockSupport s; private final StockLedger ledger; private final JdbcTemplate db;
    public StockInventoryService(StockSupport s,StockLedger ledger) {this.s=s;this.ledger=ledger;this.db=s.db;}
    public List<Map<String,Object>> warehouses() {return view(db.queryForList("SELECT * FROM stock_warehouse ORDER BY code LIMIT 500"));}
    public List<Map<String,Object>> locations(String warehouse) {return view(db.queryForList("SELECT * FROM stock_location WHERE warehouse_id=? ORDER BY code LIMIT 500",warehouse));}
    public Applied warehouse(String target,Warehouse in,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,target==null?"stock.warehouses.create":"stock.warehouses.update",target,in);if(c.replay()!=null)return c.replay();
        String id=target==null?id():target;
        if(target==null) {
            require(in.expectedVersion()==0,"新倉庫版本必須為 0");
            if(Set.of("MAIN","QUARANTINE","SCRAP").contains(in.code())) require(in.enabled()&&in.type().equals(in.code().equals("MAIN")?"SELLABLE":in.code()),"系統倉庫類型或狀態不正確");
            db.update("INSERT INTO stock_warehouse(id,code,name,type,enabled) VALUES(?,?,?,?,?)",id,in.code(),in.name().trim(),in.type(),in.enabled());
        } else {
            var old=s.row("stock_warehouse",id,true);version(old,in.expectedVersion());
            require(old.get("type").equals(in.type())&&old.get("code").equals(in.code()),"倉庫代碼與類型不可變更");
            if(!in.enabled()) canDisableWarehouse(old);
            db.update("UPDATE stock_warehouse SET name=?,enabled=?,version=version+1 WHERE id=?",in.name().trim(),in.enabled(),id);
        }
        return s.finish(c,id,camel(s.row("stock_warehouse",id,false)));
    }
    private void canDisableWarehouse(Map<String,Object> old) {
        require(!Set.of("MAIN","QUARANTINE","SCRAP").contains(old.get("code")),"系統倉庫不可停用");
        require(db.queryForObject("SELECT COUNT(*) FROM stock_balance WHERE warehouse_id=? AND on_hand<>0",Long.class,old.get("id"))==0,"尚有庫存的倉庫不可停用");
    }
    public Applied deleteWarehouse(String id,Command in,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,"stock.warehouses.delete",id,in);if(c.replay()!=null)return c.replay();
        var old=s.row("stock_warehouse",id,true);version(old,in.expectedVersion());canDisableWarehouse(old);
        db.update("UPDATE stock_warehouse SET enabled=FALSE,version=version+1 WHERE id=?",id);
        return s.finish(c,id,camel(s.row("stock_warehouse",id,false)));
    }
    public Applied location(String target,Location in,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,target==null?"stock.locations.create":"stock.locations.update",target,in);if(c.replay()!=null)return c.replay();
        String id=target==null?id():target;ledger.warehouse(new Position(in.warehouseId(),null),true);
        if(target==null) {
            require(in.expectedVersion()==0,"新儲位版本必須為 0");db.update("INSERT INTO stock_location(id,warehouse_id,code,enabled) VALUES(?,?,?,?)",id,in.warehouseId(),in.code(),in.enabled());
        } else {
            var old=s.row("stock_location",id,true);version(old,in.expectedVersion());require(old.get("warehouse_id").equals(in.warehouseId())&&old.get("code").equals(in.code()),"儲位倉庫與代碼不可變更");
            if(!in.enabled()) canDisableLocation(id);
            db.update("UPDATE stock_location SET enabled=?,version=version+1 WHERE id=?",in.enabled(),id);
        }
        return s.finish(c,id,camel(s.row("stock_location",id,false)));
    }
    private void canDisableLocation(String id) {require(db.queryForObject("SELECT COUNT(*) FROM stock_balance WHERE location_id=? AND on_hand<>0",Long.class,id)==0,"尚有庫存的儲位不可停用");}
    public Applied deleteLocation(String id,Command in,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,"stock.locations.delete",id,in);if(c.replay()!=null)return c.replay();
        var old=s.row("stock_location",id,true);version(old,in.expectedVersion());canDisableLocation(id);db.update("UPDATE stock_location SET enabled=FALSE,version=version+1 WHERE id=?",id);
        return s.finish(c,id,camel(s.row("stock_location",id,false)));
    }
    public Map<String,Object> balances(String sku,String warehouse) {
        var result=new LinkedHashMap<String,Object>();
        result.put("balances",view(db.queryForList("SELECT b.*,w.code warehouse_code,w.type,l.code location_code FROM stock_balance b JOIN stock_warehouse w ON w.id=b.warehouse_id LEFT JOIN stock_location l ON l.id=b.location_id WHERE (? IS NULL OR b.sku_id=?) AND (? IS NULL OR b.warehouse_id=?) ORDER BY b.sku_id,b.warehouse_id,b.location_key LIMIT 500",sku,sku,warehouse,warehouse)));
        if(sku!=null) {result.put("initialized",ledger.initialized(sku));result.put("inventory",camel(inventory(sku)));result.put("avgCost",ledger.initialized(sku)?ledger.cost(sku).average():null);}
        return result;
    }
    private Map<String,Object> inventory(String sku) {
        var rows=db.queryForList("SELECT *,quantity-reserved available FROM sku_inventory WHERE sku_id=?",sku);if(rows.isEmpty())throw fail(404,"找不到款式庫存");return rows.get(0);
    }
    public Applied initialize(Initialize in,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,"stock.initialize",in);if(c.replay()!=null)return c.replay();
        var inv=ledger.lockSkus(List.of(in.skuId())).get(in.skuId());version(inv,in.expectedVersion());ledger.initialize(in.skuId(),inv,actor.getId(),in.requestId());
        return s.finish(c,in.skuId(),balances(in.skuId(),null));
    }
    public Applied move(String action,Move in,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,"stock."+action,in);if(c.replay()!=null)return c.replay();
        var inv=ledger.lockSkus(List.of(in.skuId())).get(in.skuId());version(inv,in.expectedVersion());ledger.initialize(in.skuId(),inv,actor.getId(),in.requestId());
        ledger.lockPositions(in.skuId(),List.of(in.from(),in.to()));ledger.move(in.skuId(),in.from(),in.to(),in.qty(),action.equals("transfers")?"TRANSFER":action.toUpperCase(Locale.ROOT),actor.getId(),in.requestId(),in.requestId());
        return s.finish(c,in.skuId(),balances(in.skuId(),null));
    }
    public Applied policy(String sku,Policy in,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,"stock.policies.update",sku,in);if(c.replay()!=null)return c.replay();
        var inv=ledger.lockSkus(List.of(sku)).get(sku);ledger.initialize(sku,inv,actor.getId(),in.requestId());
        var rows=db.queryForList("SELECT * FROM sku_stock_policy WHERE sku_id=? FOR UPDATE",sku);
        if(rows.isEmpty()) {require(in.expectedVersion()==0,"新政策版本必須為 0");db.update("INSERT INTO sku_stock_policy(sku_id,safety_stock,reorder_point,reorder_qty) VALUES(?,?,?,?)",sku,in.safetyStock(),in.reorderPoint(),in.reorderQty());}
        else {version(rows.get(0),in.expectedVersion());db.update("UPDATE sku_stock_policy SET safety_stock=?,reorder_point=?,reorder_qty=?,version=version+1 WHERE sku_id=?",in.safetyStock(),in.reorderPoint(),in.reorderQty(),sku);}
        return s.finish(c,sku,camel(db.queryForMap("SELECT * FROM sku_stock_policy WHERE sku_id=?",sku)));
    }
    public List<Map<String,Object>> lowStock() {
        return view(db.queryForList("""
            SELECT x.*,GREATEST(reorder_qty,reorder_point-available-in_transit) suggested_qty FROM (
              SELECT k.id sku_id,k.product_id,p.title,k.label,i.quantity,i.reserved,i.quantity-i.reserved available,
                COALESCE(s.safety_stock,0) safety_stock,COALESCE(s.reorder_point,0) reorder_point,COALESCE(s.reorder_qty,0) reorder_qty,COALESCE(s.version,0) policy_version,
                COALESCE((SELECT SUM(l.qty-l.received-l.short) FROM purchase_order_line l JOIN purchase_order o ON o.id=l.po_id WHERE l.sku_id=k.id AND o.status IN ('APPROVED','PARTIAL')),0) in_transit
              FROM catalog_sku k JOIN catalog_product p ON p.id=k.product_id JOIN sku_inventory i ON i.sku_id=k.id LEFT JOIN sku_stock_policy s ON s.sku_id=k.id
              WHERE k.enabled=TRUE AND p.status IN ('DRAFT','PUBLISHED')
            ) x WHERE available<=safety_stock OR available<=reorder_point ORDER BY available,sku_id LIMIT 500
            """));
    }
    public List<Map<String,Object>> movements(String sku) {return view(db.queryForList("SELECT * FROM stock_movement WHERE (? IS NULL OR sku_id=?) ORDER BY created_at DESC,id DESC LIMIT 500",sku,sku));}
    public List<Map<String,Object>> stocktakes() {return view(db.queryForList("SELECT * FROM stocktake ORDER BY created_at DESC,id LIMIT 200"));}
    public Map<String,Object> take(String id) {
        var result=camel(s.row("stocktake",id,false));result.put("lines",view(db.queryForList("SELECT * FROM stocktake_line WHERE stocktake_id=? ORDER BY sku_id,location_key",id)));return result;
    }
    public Applied createTake(TakeCreate in,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,"stock.stocktakes.create",in);if(c.replay()!=null)return c.replay();
        var inv=ledger.lockSkus(in.lines().stream().map(TakeLine::skuId).toList());
        for(var e:inv.entrySet()) ledger.initialize(e.getKey(),e.getValue(),actor.getId(),in.requestId());
        require(new HashSet<>(in.lines()).size()==in.lines().size(),"盤點明細重複");
        for(var e:inv.entrySet()) ledger.lockPositions(e.getKey(),in.lines().stream().filter(l->l.skuId().equals(e.getKey())).map(l->new Position(in.warehouseId(),l.locationId())).toList());
        var wh=ledger.warehouse(new Position(in.warehouseId(),null),true);require(!wh.get("type").equals("SCRAP"),"報廢倉不可盤盈復活");
        String id=id();db.update("INSERT INTO stocktake(id,warehouse_id,created_by) VALUES(?,?,?)",id,in.warehouseId(),actor.getId());
        for(var l:in.lines()) db.update("INSERT INTO stocktake_line(id,stocktake_id,sku_id,location_id,system_qty) VALUES(?,?,?,?,?)",id(),id,l.skuId(),l.locationId(),ledger.onHand(l.skuId(),new Position(in.warehouseId(),l.locationId())));
        return s.finish(c,id,take(id));
    }
    public Applied counts(String id,Counts in,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,"stock.stocktakes.lines",id,in);if(c.replay()!=null)return c.replay();
        var old=s.row("stocktake",id,true);version(old,in.expectedVersion());require(old.get("status").equals("OPEN"),"僅 OPEN 盤點可填數");
        var seen=new HashSet<String>();
        for(var l:in.lines()) {
            require(seen.add(l.lineId()),"盤點明細重複");
            if(db.update("UPDATE stocktake_line SET counted_qty=? WHERE id=? AND stocktake_id=?",l.countedQty(),l.lineId(),id)!=1)throw fail(400,"盤點明細不屬於此單");
        }
        db.update("UPDATE stocktake SET version=version+1 WHERE id=?",id);return s.finish(c,id,take(id));
    }
    public Applied takeCommand(String id,String action,Command in,CustomUserDetails actor) {
        var c=s.begin(in.requestId(),actor,"stock.stocktakes."+action,id,in);if(c.replay()!=null)return c.replay();
        var known=s.row("stocktake",id,false);var lines=db.queryForList("SELECT * FROM stocktake_line WHERE stocktake_id=? ORDER BY sku_id,location_key",id);
        if(action.equals("post")) {
            ledger.lockSkus(lines.stream().map(l->(String)l.get("sku_id")).toList());
            for(var l:lines) ledger.lockPositions((String)l.get("sku_id"),List.of(new Position((String)known.get("warehouse_id"),(String)l.get("location_id"))));
        }
        var old=s.row("stocktake",id,true);version(old,in.expectedVersion());
        lines=db.queryForList("SELECT * FROM stocktake_line WHERE stocktake_id=? ORDER BY sku_id,location_key",id);
        boolean complete=lines.stream().allMatch(l->l.get("counted_qty")!=null);
        String state=PurchasingRules.stocktake((String)old.get("status"),action,complete);
        if(action.equals("post")) {
            var currentByLine=new HashMap<String,Integer>();var deltaBySku=new TreeMap<String,Integer>();var unitBySku=new HashMap<String,StockCost>();
            for(var l:lines) {
                String sku=(String)l.get("sku_id");Position p=new Position((String)old.get("warehouse_id"),(String)l.get("location_id"));int current=ledger.onHand(sku,p);
                currentByLine.put((String)l.get("id"),current);deltaBySku.merge(sku,integer(l,"counted_qty")-current,Math::addExact);unitBySku.put(sku,ledger.cost(sku).unit());
            }
            boolean sellable=ledger.warehouse(new Position((String)old.get("warehouse_id"),null),true).get("type").equals("SELLABLE");
            for(var e:deltaBySku.entrySet()) {
                if(sellable&&e.getValue()!=0)ledger.changeInventory(e.getKey(),e.getValue());
                else db.update("UPDATE sku_inventory SET version=version+1 WHERE sku_id=?",e.getKey());
            }
            // Losses first retain the old exact unit cost even when gains and losses net to zero.
            var posting=new ArrayList<>(lines);posting.sort(Comparator.comparingInt(l->Integer.compare(integer(l,"counted_qty")-currentByLine.get((String)l.get("id")),0)));
            for(var l:posting) {
                String sku=(String)l.get("sku_id");Position p=new Position((String)old.get("warehouse_id"),(String)l.get("location_id"));int current=currentByLine.get((String)l.get("id")),delta=integer(l,"counted_qty")-current;
                var unit=unitBySku.get(sku);Long rounded=unit==null?null:unit.average();
                if(delta>0) {
                    ledger.changeBalance(sku,p,delta);ledger.saveCost(sku,ledger.cost(sku).receiveExact(delta,unit==null?null:unit.numerator(),unit==null?java.math.BigInteger.ONE:unit.denominator()));
                    ledger.lot(sku,p,delta,rounded,null,null);ledger.movement(sku,null,p,delta,"COUNT_GAIN",id,rounded,actor.getId(),in.requestId());
                }
                if(delta<0) {
                    ledger.changeBalance(sku,p,delta);ledger.removeLots(sku,p,null,-delta,null);ledger.saveCost(sku,ledger.cost(sku).remove(-delta));ledger.movement(sku,p,null,-delta,"COUNT_LOSS",id,rounded,actor.getId(),in.requestId());
                }
                db.update("UPDATE stocktake_line SET posting_qty=?,posted_delta=?,intervening_movement=? WHERE id=?",current,delta,current!=integer(l,"system_qty")||db.queryForObject("SELECT COUNT(*) FROM stock_movement WHERE sku_id=? AND created_at>=? AND request_id<>? AND kind<>'INIT' AND (from_warehouse_id=? OR to_warehouse_id=?)",Long.class,sku,old.get("created_at"),in.requestId(),p.warehouseId(),p.warehouseId())>0,l.get("id"));
            }
            deltaBySku.keySet().forEach(ledger::invariant);
        }
        db.update("UPDATE stocktake SET status=?,version=version+1 WHERE id=?",state,id);return s.finish(c,id,take(id));
    }
}
