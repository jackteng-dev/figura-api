package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.StockPayloads.Position;
import dev.jackteng.figura.mapper.CatalogMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.math.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static dev.jackteng.figura.service.FinanceSupport.*;
import static dev.jackteng.figura.service.StockSupport.*;

/** Warehouse ledger; every entry point requires the caller's existing SQL transaction. */
@Service
@Transactional(propagation=Propagation.MANDATORY)
public class StockLedger {
    final JdbcTemplate db; private final CatalogMapper catalog; private final String defaultWarehouse;
    public StockLedger(JdbcTemplate db,CatalogMapper catalog,@Value("${shop.inventory.default-warehouse:${SHOP_INVENTORY_DEFAULT_WAREHOUSE:MAIN}}") String defaultWarehouse) {
        this.db=db;this.catalog=catalog;this.defaultWarehouse=defaultWarehouse;
        if(!defaultWarehouse.matches("[A-Z0-9_-]{1,32}")) throw new IllegalArgumentException("Invalid default warehouse");
    }
    /** Lock ALL products, then all inventory rows before touching any balances or documents. */
    Map<String,Map<String,Object>> lockSkus(Collection<String> skuIds) {
        var products=new TreeSet<String>();
        for(String sku:new TreeSet<>(skuIds)) {
            var rows=db.queryForList("SELECT product_id FROM catalog_sku WHERE id=?",sku);
            if(rows.isEmpty()) throw fail(404,"找不到商品款式庫存");products.add((String)rows.get(0).get("product_id"));
        }
        for(String product:products) if(catalog.lock(product)==null) throw fail(404,"找不到商品");
        var out=new TreeMap<String,Map<String,Object>>();
        for(String sku:new TreeSet<>(skuIds)) {
            var r=db.queryForList("SELECT * FROM sku_inventory WHERE sku_id=? FOR UPDATE",sku);
            if(r.isEmpty()) throw fail(404,"找不到商品款式庫存");out.put(sku,r.get(0));
        }
        return out;
    }
    String standardWarehouse(String code,String type) {
        db.queryForList("SELECT id FROM stock_warehouse_guard WHERE id=1 FOR UPDATE");
        var rows=db.queryForList("SELECT * FROM stock_warehouse WHERE code=?",code);
        if(rows.isEmpty()) {
            String id=UUID.nameUUIDFromBytes(("figura-stock-warehouse:"+code).getBytes(StandardCharsets.UTF_8)).toString();
            db.update("INSERT IGNORE INTO stock_warehouse(id,code,name,type) VALUES(?,?,?,?)",id,code,code,type);
            rows=db.queryForList("SELECT * FROM stock_warehouse WHERE code=?",code);
        }
        var r=rows.get(0);require(type.equals(r.get("type"))&&num(r.get("enabled"))==1,"系統倉庫類型或啟用狀態不正確");return (String)r.get("id");
    }
    boolean initialized(String sku) {return !db.queryForList("SELECT sku_id FROM sku_cost WHERE sku_id=?",sku).isEmpty();}
    void initialize(String sku,Map<String,Object> inventory,Integer actor,String request) {
        if(initialized(sku)) return;
        // Caller holds sku_inventory FOR UPDATE, so payment cannot pass between snapshot and INIT.
        int quantity=integer(inventory,"quantity");String main=standardWarehouse("MAIN","SELLABLE");
        db.update("INSERT INTO sku_cost(sku_id,basis_qty,cost_known) VALUES(?,?,?)",sku,quantity,quantity==0);
        Position to=new Position(main,null);lockPositions(sku,List.of(to));changeBalance(sku,to,quantity);
        movement(sku,null,to,quantity,"INIT",sku,null,actor,request);
        if(quantity>0) lot(sku,to,quantity,null,null,null);
        invariant(sku);
    }
    Map<String,Object> warehouse(Position p,boolean enabled) {
        var rows=db.queryForList("SELECT * FROM stock_warehouse WHERE id=? FOR SHARE",p.warehouseId());
        if(rows.isEmpty()) throw fail(404,"找不到倉庫");var wh=rows.get(0);
        if(enabled) require(num(wh.get("enabled"))==1,"倉庫已停用");
        if(p.locationId()!=null) {
            var locations=db.queryForList("SELECT * FROM stock_location WHERE id=? AND warehouse_id=? FOR SHARE",p.locationId(),p.warehouseId());
            if(locations.isEmpty()) throw fail(400,"儲位不屬於指定倉庫");
            if(enabled) require(num(locations.get(0).get("enabled"))==1,"儲位已停用");
        }
        return wh;
    }
    void lockPositions(String sku,Collection<Position> positions) {
        for(Position p:positions.stream().distinct().sorted(Comparator.comparing(Position::warehouseId).thenComparing(p->p.locationId()==null?"":p.locationId())).toList()) {
            warehouse(p,true);
            // INSERT IGNORE is protected by the SKU lock; generated location_key also makes NULL unique.
            db.update("INSERT IGNORE INTO stock_balance(id,sku_id,warehouse_id,location_id) VALUES(?,?,?,?)",id(),sku,p.warehouseId(),p.locationId());
            db.queryForList("SELECT id FROM stock_balance WHERE sku_id=? AND warehouse_id=? AND location_id<=>? FOR UPDATE",sku,p.warehouseId(),p.locationId());
        }
    }
    int onHand(String sku,Position p) {return db.queryForObject("SELECT on_hand FROM stock_balance WHERE sku_id=? AND warehouse_id=? AND location_id<=>?",Integer.class,sku,p.warehouseId(),p.locationId());}
    void changeBalance(String sku,Position p,int delta) {
        if(db.update("UPDATE stock_balance SET on_hand=on_hand+?,version=version+1 WHERE sku_id=? AND warehouse_id=? AND location_id<=>? AND on_hand+? BETWEEN 0 AND 1000000",delta,sku,p.warehouseId(),p.locationId(),delta)!=1)
            throw fail(409,"指定倉庫／儲位庫存不足或超過上限，請先調撥核對");
    }
    void changeInventory(String sku,int delta) {
        if(delta==0) return;
        if(db.update("UPDATE sku_inventory SET quantity=quantity+?,version=version+1 WHERE sku_id=? AND quantity+? BETWEEN reserved AND 1000000",delta,sku,delta)!=1)
            throw fail(409,"可售庫存不可低於保留量或超過上限");
    }
    StockCost cost(String sku) {
        var r=db.queryForMap("SELECT * FROM sku_cost WHERE sku_id=?",sku);
        return new StockCost(new BigDecimal(r.get("total_cost_numerator").toString()).toBigIntegerExact(),new BigDecimal(r.get("total_cost_denominator").toString()).toBigIntegerExact(),num(r.get("basis_qty")),num(r.get("cost_known"))==1);
    }
    void saveCost(String sku,StockCost c) {db.update("UPDATE sku_cost SET total_cost_numerator=?,total_cost_denominator=?,basis_qty=?,cost_known=? WHERE sku_id=?",c.numerator().toString(),c.denominator().toString(),c.quantity(),c.known(),sku);}
    void movement(String sku,Position from,Position to,int qty,String kind,String ref,Long cost,Integer actor,String request) {
        db.update("INSERT INTO stock_movement(id,sku_id,from_warehouse_id,from_location_id,to_warehouse_id,to_location_id,qty,kind,ref,unit_cost,actor_id,request_id) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",id(),sku,from==null?null:from.warehouseId(),from==null?null:from.locationId(),to==null?null:to.warehouseId(),to==null?null:to.locationId(),qty,kind,ref,cost,actor,request);
    }
    void lot(String sku,Position to,int qty,Long unitCost,String poLine,Object receivedAt) {
        if(qty==0) return;
        db.update("INSERT INTO stock_lot(id,sku_id,warehouse_id,location_id,qty_remaining,unit_cost,po_line_id,received_at) VALUES(?,?,?,?,?,?,?,COALESCE(?,CURRENT_TIMESTAMP(6)))",id(),sku,to.warehouseId(),to.locationId(),qty,unitCost,poLine,receivedAt);
    }
    /** FIFO attribution only; valuation is moving average. Transfer keeps original age and PO lineage. */
    void removeLots(String sku,Position from,Position to,int qty,String requiredPoLine) {
        var lots=db.queryForList("SELECT * FROM stock_lot WHERE sku_id=? AND warehouse_id=? AND location_id<=>? AND qty_remaining>0 AND (? IS NULL OR po_line_id=?) ORDER BY received_at,id FOR UPDATE",sku,from.warehouseId(),from.locationId(),requiredPoLine,requiredPoLine);
        int remaining=qty;
        for(var l:lots) {
            int take=Math.min(remaining,integer(l,"qty_remaining"));if(take==0) break;
            db.update("UPDATE stock_lot SET qty_remaining=qty_remaining-? WHERE id=?",take,l.get("id"));
            if(to!=null) lot(sku,to,take,l.get("unit_cost")==null?null:num(l.get("unit_cost")),(String)l.get("po_line_id"),l.get("received_at"));remaining-=take;
        }
        require(remaining==0,"來源批次庫存不足，請核對入庫與調撥紀錄");
    }
    void receive(String sku,Position to,int qty,Long unitCost,String poLine,Integer actor,String request,String ref,String kind) {
        if(qty==0) return;
        String type=(String)warehouse(to,true).get("type");require(!"SCRAP".equals(type),"不可入庫至報廢倉");
        changeBalance(sku,to,qty);if("SELLABLE".equals(type)) changeInventory(sku,qty);else db.update("UPDATE sku_inventory SET version=version+1 WHERE sku_id=?",sku);
        saveCost(sku,cost(sku).receive(qty,unitCost));lot(sku,to,qty,unitCost,poLine,null);movement(sku,null,to,qty,kind,ref,unitCost,actor,request);
    }
    void move(String sku,Position from,Position to,int qty,String kind,Integer actor,String request,String ref) {
        String source=(String)warehouse(from,true).get("type"),target=(String)warehouse(to,true).get("type");
        require(!from.equals(to)&&!"SCRAP".equals(source),"來源與目標須不同，報廢倉不可移出");
        boolean valid=switch(kind) {
            case "TRANSFER" -> source.equals(target)&&!source.equals("SCRAP");
            case "QUARANTINE" -> source.equals("SELLABLE")&&target.equals("QUARANTINE");
            case "RELEASE" -> source.equals("QUARANTINE")&&target.equals("SELLABLE");
            case "SCRAP" -> target.equals("SCRAP"); default -> false;
        };require(valid,"倉庫類型不符合此操作");
        Long unit=cost(sku).average();changeBalance(sku,from,-qty);changeBalance(sku,to,qty);
        int delta=(target.equals("SELLABLE")?qty:0)-(source.equals("SELLABLE")?qty:0);changeInventory(sku,delta);
        if(delta==0)db.update("UPDATE sku_inventory SET version=version+1 WHERE sku_id=?",sku);
        removeLots(sku,from,to,qty,null);if(target.equals("SCRAP")) saveCost(sku,cost(sku).remove(qty));
        movement(sku,from,to,qty,kind,ref,unit,actor,request);invariant(sku);
    }
    void invariant(String sku) {
        var r=db.queryForMap("SELECT i.quantity,COALESCE((SELECT SUM(b.on_hand) FROM stock_balance b JOIN stock_warehouse w ON w.id=b.warehouse_id WHERE b.sku_id=i.sku_id AND w.type='SELLABLE'),0) sellable FROM sku_inventory i WHERE i.sku_id=?",sku);
        if(num(r.get("quantity"))!=num(r.get("sellable"))) throw new IllegalStateException("多倉可售庫存不一致");
        long physical=db.queryForObject("SELECT COALESCE(SUM(b.on_hand),0) FROM stock_balance b JOIN stock_warehouse w ON w.id=b.warehouse_id WHERE b.sku_id=? AND w.type<>'SCRAP'",Long.class,sku);
        if(cost(sku).quantity()!=physical) throw new IllegalStateException("多倉成本數量不一致");
    }
    /** Existing quantity writers call BEFORE their update, under their existing product/inventory locks.
     * No initialization here: untouched SKUs retain the legacy behavior and errors. */
    public void legacyChange(String sku,int delta,String kind,String ref,String request,Integer actor) {
        if(!initialized(sku)) return;
        var rows=db.queryForList("SELECT id FROM stock_warehouse WHERE code=? AND type='SELLABLE' AND enabled=TRUE",defaultWarehouse);
        require(!rows.isEmpty(),"出貨倉未啟用，請先設定或調撥");Position p=new Position((String)rows.get(0).get("id"),null);
        var positions=new ArrayList<Position>();positions.add(p);
        if(delta<0)for(var b:db.queryForList("SELECT b.location_id FROM stock_balance b LEFT JOIN stock_location l ON l.id=b.location_id WHERE b.sku_id=? AND b.warehouse_id=? AND b.location_id IS NOT NULL AND (b.on_hand>0 OR l.enabled=TRUE) ORDER BY b.location_key",sku,p.warehouseId()))positions.add(new Position(p.warehouseId(),(String)b.get("location_id")));
        lockPositions(sku,positions);
        StockCost before=cost(sku);Long unit=before.average();BigInteger returnNumerator=null,returnDenominator=BigInteger.ONE;
        if("RETURN".equals(kind)) {
            var snapshots=db.queryForList("SELECT unit_cost,unit_cost_numerator,unit_cost_denominator FROM order_line_cost WHERE order_kind='STOCK' AND order_id=? AND sku_id=?",ref,sku);
            unit=snapshots.isEmpty()||snapshots.get(0).get("unit_cost")==null?null:num(snapshots.get(0).get("unit_cost"));
            if(!snapshots.isEmpty()&&snapshots.get(0).get("unit_cost_numerator")!=null) {
                returnNumerator=new BigDecimal(snapshots.get(0).get("unit_cost_numerator").toString()).toBigIntegerExact();returnDenominator=new BigDecimal(snapshots.get(0).get("unit_cost_denominator").toString()).toBigIntegerExact();
            }
        }
        if(delta>0) {
            changeBalance(sku,p,delta);saveCost(sku,before.receiveExact(delta,returnNumerator,returnDenominator));lot(sku,p,delta,"RETURN".equals(kind)?unit:null,null,null);
            movement(sku,null,p,delta,kind,ref,unit,actor,request);
        } else {
            int remaining=-delta;
            for(Position source:positions.stream().distinct().sorted(Comparator.comparing(x->x.locationId()==null?"":x.locationId())).toList()) {
                int take=Math.min(remaining,onHand(sku,source));if(take==0)continue;
                changeBalance(sku,source,-take);removeLots(sku,source,null,take,null);movement(sku,source,null,take,kind,ref,unit,actor,request);remaining-=take;
            }
            require(remaining==0,"出貨倉庫存不足，請先調撥後重試");saveCost(sku,before.remove(-delta));
        }
    }
    /** Snapshot even an uninitialized SKU (null cost); never initializes a legacy SKU at payment. */
    public void sale(String sku,int qty,String order,String request) {
        StockCost before=initialized(sku)?cost(sku):null;StockCost exact=before==null?null:before.unit();Long unit=before==null?null:before.average();
        legacyChange(sku,-qty,"SALE",order,request,null);
        db.update("INSERT INTO order_line_cost(order_kind,order_id,sku_id,qty,unit_cost,cost_missing,unit_cost_numerator,unit_cost_denominator) VALUES('STOCK',?,?,?,?,?,?,?)",order,sku,qty,unit,unit==null,exact==null?null:exact.numerator().toString(),exact==null?null:exact.denominator().toString());
    }
    public void checkIfInitialized(String sku) {if(initialized(sku)) invariant(sku);}
    /** Preorders have no sku_inventory. Snapshot linked approved PO quotation at final payment only. */
    public void preorderCost(String order) {
        var o=db.queryForMap("SELECT b.sku_id,o.batch_id,o.quantity FROM preorder_order o JOIN preorder_batch b ON b.id=o.batch_id WHERE o.id=?",order);
        var lines=db.queryForList("SELECT l.unit_cost,l.qty-l.short-l.returned qty FROM purchase_order_line l JOIN purchase_order p ON p.id=l.po_id WHERE l.preorder_batch_id=? AND p.status IN ('APPROVED','PARTIAL','RECEIVED','CLOSED') ORDER BY l.id",o.get("batch_id"));
        StockCost c=StockCost.empty();for(var l:lines)if(num(l.get("qty"))>0)c=c.receive(num(l.get("qty")),num(l.get("unit_cost")));
        Long unit=c.average();
        db.update("INSERT INTO order_line_cost(order_kind,order_id,sku_id,qty,unit_cost,cost_missing) VALUES('PREORDER',?,?,?,?,?)",order,o.get("sku_id"),o.get("quantity"),unit,unit==null);
    }
}
