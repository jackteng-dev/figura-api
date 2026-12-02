package dev.jackteng.figura.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.math.*;
import java.time.*;
import java.util.*;
import static dev.jackteng.figura.service.FinanceSupport.*;
import static dev.jackteng.figura.service.StockSupport.*;

/** Current lots for aging; immutable movements/cost snapshots for historical sales. */
@Service
@Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
public class StockReportService {
    private final JdbcTemplate db;
    public StockReportService(JdbcTemplate db) {this.db=db;}
    public List<Map<String,Object>> aging() {
        return view(db.queryForList("""
            SELECT l.sku_id,l.warehouse_id,w.code warehouse_code,w.type,
              SUM(CASE WHEN DATEDIFF(CURRENT_DATE,l.received_at)<=30 THEN l.qty_remaining ELSE 0 END) days_0_30,
              SUM(CASE WHEN DATEDIFF(CURRENT_DATE,l.received_at) BETWEEN 31 AND 90 THEN l.qty_remaining ELSE 0 END) days_31_90,
              SUM(CASE WHEN DATEDIFF(CURRENT_DATE,l.received_at) BETWEEN 91 AND 180 THEN l.qty_remaining ELSE 0 END) days_91_180,
              SUM(CASE WHEN DATEDIFF(CURRENT_DATE,l.received_at)>180 THEN l.qty_remaining ELSE 0 END) days_over_180,
              SUM(l.qty_remaining) on_hand,SUM(CASE WHEN l.unit_cost IS NULL THEN l.qty_remaining ELSE 0 END) missing_cost_qty
            FROM stock_lot l JOIN stock_warehouse w ON w.id=l.warehouse_id
            WHERE l.qty_remaining>0 AND w.type<>'SCRAP' GROUP BY l.sku_id,l.warehouse_id,w.code,w.type ORDER BY l.sku_id,l.warehouse_id
            """));
    }
    public List<Map<String,Object>> slowMoving(int days) {
        if(days<1||days>3650)throw fail(400,"天數需介於 1 與 3650");
        return view(db.queryForList("""
            SELECT k.id sku_id,k.product_id,k.code,p.title,i.quantity,i.reserved,
              (SELECT MAX(created_at) FROM stock_movement WHERE sku_id=k.id AND kind='SALE') last_sale_at,
              (SELECT MIN(created_at) FROM stock_movement WHERE sku_id=k.id AND kind='INIT') tracked_since
            FROM catalog_sku k JOIN sku_inventory i ON i.sku_id=k.id JOIN catalog_product p ON p.id=k.product_id JOIN sku_cost c ON c.sku_id=k.id
            WHERE i.quantity>0 AND EXISTS (SELECT 1 FROM stock_lot l WHERE l.sku_id=k.id AND l.qty_remaining>0 AND l.received_at<=TIMESTAMPADD(DAY,-?,CURRENT_TIMESTAMP(6)))
              AND NOT EXISTS (SELECT 1 FROM stock_movement m WHERE m.sku_id=k.id AND m.kind='SALE' AND m.created_at>=TIMESTAMPADD(DAY,-?,CURRENT_TIMESTAMP(6)))
            ORDER BY last_sale_at,k.id LIMIT 500
            """,days,days));
    }
    public List<Map<String,Object>> turnover(OffsetDateTime from,OffsetDateTime to) {
        period(from,to);var out=new ArrayList<Map<String,Object>>();
        for(var r:db.queryForList("SELECT c.sku_id,i.quantity,(SELECT MIN(created_at) FROM stock_movement WHERE sku_id=c.sku_id AND kind='INIT') tracked_since FROM sku_cost c JOIN sku_inventory i ON i.sku_id=c.sku_id ORDER BY c.sku_id")) {
            String sku=(String)r.get("sku_id");long current=num(r.get("quantity"));
            long opening=current-deltaAfter(sku,local(from)),closing=current-deltaAfter(sku,local(to));
            long sold=db.queryForObject("SELECT COALESCE(SUM(qty),0) FROM stock_movement WHERE sku_id=? AND kind='SALE' AND created_at>=? AND created_at<?",Long.class,sku,local(from),local(to));
            var row=new LinkedHashMap<String,Object>();row.put("skuId",sku);row.put("openingQty",opening);row.put("closingQty",closing);row.put("soldQty",sold);
            row.put("averageQty",BigDecimal.valueOf(opening).add(BigDecimal.valueOf(closing)).divide(BigDecimal.valueOf(2)));
            row.put("turnover",opening+closing==0?null:BigDecimal.valueOf(sold).multiply(BigDecimal.valueOf(2)).divide(BigDecimal.valueOf(opening+closing),6,RoundingMode.HALF_UP));
            row.put("trackedSince",r.get("tracked_since"));row.put("incompleteHistory",r.get("tracked_since")==null||local(r.get("tracked_since")).isAfter(local(from)));out.add(row);
        }
        return out;
    }
    private long deltaAfter(String sku,LocalDateTime at) {
        return db.queryForObject("""
            SELECT COALESCE(SUM((CASE WHEN t.type='SELLABLE' THEN m.qty ELSE 0 END)-(CASE WHEN f.type='SELLABLE' THEN m.qty ELSE 0 END)),0)
            FROM stock_movement m LEFT JOIN stock_warehouse f ON f.id=m.from_warehouse_id LEFT JOIN stock_warehouse t ON t.id=m.to_warehouse_id
            WHERE m.sku_id=? AND m.created_at>=?
            """,Long.class,sku,at);
    }
    /** Largest remainder allocation; sums exactly to the payment, including shipping/discounts. */
    static long[] allocate(long total,List<Long> weights) {
        if(total<0||weights.isEmpty()||weights.stream().anyMatch(w->w<0))throw new IllegalArgumentException();
        BigInteger sum=weights.stream().map(BigInteger::valueOf).reduce(BigInteger.ZERO,BigInteger::add);
        if(sum.signum()==0)return allocate(total,Collections.nCopies(weights.size(),1L));
        var amounts=new long[weights.size()];var remainder=new BigInteger[weights.size()];long assigned=0;
        for(int i=0;i<weights.size();i++) {var qr=BigInteger.valueOf(total).multiply(BigInteger.valueOf(weights.get(i))).divideAndRemainder(sum);amounts[i]=qr[0].longValueExact();remainder[i]=qr[1];assigned+=amounts[i];}
        var order=new ArrayList<Integer>();for(int i=0;i<amounts.length;i++)order.add(i);order.sort(Comparator.<Integer,BigInteger>comparing(i->remainder[i]).reversed().thenComparingInt(i->i));
        for(int i=0;i<total-assigned;i++)amounts[order.get(i)]++;return amounts;
    }
    public Map<String,Object> margin(OffsetDateTime from,OffsetDateTime to) {
        period(from,to);
        // Refunds are period events too. REVIEW_REFUND returns an anomalous receipt, not a sale.
        var events=db.queryForList("""
            SELECT 'STOCK' kind,p.order_id,p.amount_twd amount,p.provider,1 revenue_sign,1 cost_sign,FALSE cost_pending FROM mock_payment p
              WHERE p.status='SUCCEEDED' AND p.settled_at>=? AND p.settled_at<?
            UNION ALL
            SELECT 'STOCK',r.order_id,r.amount_twd,p.provider,-1,CASE WHEN EXISTS(SELECT 1 FROM order_stock_event e WHERE e.order_id=r.order_id AND e.action='RETURN') THEN -1 ELSE 0 END,FALSE
              FROM mock_refund_event r JOIN mock_payment p ON p.id=r.payment_id WHERE r.action IN ('ORDER_REFUND','RETURN_REFUND') AND r.created_at>=? AND r.created_at<?
            UNION ALL
            SELECT 'PREORDER',p.order_id,p.amount_twd,'MOCK',1,CASE WHEN p.stage='DEPOSIT' THEN 0 ELSE 1 END,
              p.stage='DEPOSIT' AND o.balance_status<>'PAID' AND o.status<>'REFUNDED'
              FROM preorder_mock_payment p JOIN preorder_order o ON o.id=p.order_id WHERE p.status='SUCCEEDED' AND p.settled_at>=? AND p.settled_at<?
            UNION ALL
            SELECT 'PREORDER',r.order_id,r.amount_twd,'MOCK',-1,CASE WHEN p.stage='DEPOSIT' THEN 0 ELSE -1 END,FALSE
              FROM preorder_refund_event r JOIN preorder_mock_payment p ON p.id=r.payment_id WHERE r.action='ORDER_REFUND' AND r.created_at>=? AND r.created_at<?
            """,local(from),local(to),local(from),local(to),local(from),local(to),local(from),local(to));
        var product=new TreeMap<String,MarginRow>();var brand=new TreeMap<String,MarginRow>();var category=new TreeMap<String,MarginRow>();MarginRow total=new MarginRow("ALL","合計");
        for(var event:events) {
            boolean stock=event.get("kind").equals("STOCK");String id=(String)event.get("order_id");
            var lines=db.queryForList(stock?"""
                SELECT l.sku_id,l.product_id,l.title,l.quantity qty,l.quantity*l.unit_price_twd weight,p.brand_id,p.category_id,
                  b.name brand_name,c.name category_name,k.unit_cost
                FROM customer_order_line l JOIN catalog_product p ON p.id=l.product_id
                LEFT JOIN catalog_brand b ON b.id=p.brand_id LEFT JOIN catalog_category c ON c.id=p.category_id
                LEFT JOIN order_line_cost k ON k.order_kind='STOCK' AND k.order_id=l.order_id AND k.sku_id=l.sku_id WHERE l.order_id=? ORDER BY l.sku_id
                """:"""
                SELECT batch.sku_id,batch.product_id,o.product_title title,o.quantity qty,o.subtotal_twd weight,p.brand_id,p.category_id,
                  b.name brand_name,c.name category_name,k.unit_cost
                FROM preorder_order o JOIN preorder_batch batch ON batch.id=o.batch_id JOIN catalog_product p ON p.id=batch.product_id
                LEFT JOIN catalog_brand b ON b.id=p.brand_id LEFT JOIN catalog_category c ON c.id=p.category_id
                LEFT JOIN order_line_cost k ON k.order_kind='PREORDER' AND k.order_id=o.id AND k.sku_id=batch.sku_id WHERE o.id=?
                """,id);
            if(lines.isEmpty())continue;
            long[] revenue=allocate(num(event.get("amount")),lines.stream().map(l->num(l.get("weight"))).toList());
            // Only the ECPay stage gateway exists; never infer "real" from current config. Real column stays 0 until per-transaction environment is stored.
            int column="MOCK".equals(event.get("provider"))?0:1;
            for(int i=0;i<lines.size();i++) {
                var line=lines.get(i);long rev=revenue[i]*num(event.get("revenue_sign")),qty=num(line.get("qty"))*num(event.get("cost_sign"));
                Long unit=line.get("unit_cost")==null?null:num(line.get("unit_cost"));boolean pending=num(event.get("cost_pending"))==1;
                var targets=List.of(total,product.computeIfAbsent((String)line.get("product_id"),key->new MarginRow(key,(String)line.get("title"))),
                    brand.computeIfAbsent((String)line.get("brand_id"),key->new MarginRow(key,(String)line.get("brand_name"))),
                    category.computeIfAbsent((String)line.get("category_id"),key->new MarginRow(key,(String)line.get("category_name"))));
                for(var target:targets)target.add(column,rev,qty,unit,pending);
            }
        }
        return Map.of("from",from,"to",to,"total",total.view(),"products",product.values().stream().map(MarginRow::view).toList(),"brands",brand.values().stream().map(MarginRow::view).toList(),"categories",category.values().stream().map(MarginRow::view).toList(),
            "note","模擬、綠界測試與真實交易分欄。成本缺漏或未付尾款時毛利為 null；預購以付清時連結的已審核 PO 單價快照計算，不動現貨庫存。");
    }
    private static final class MarginRow {
        final String id,name;final long[] revenue=new long[3],cost=new long[3],missing=new long[3];final boolean[] pending=new boolean[3];
        MarginRow(String id,String name) {this.id=id;this.name=name;}
        void add(int c,long amount,long qty,Long unit,boolean incomplete) {revenue[c]=Math.addExact(revenue[c],amount);if(unit==null)missing[c]=Math.addExact(missing[c],Math.abs(qty));else cost[c]=Math.addExact(cost[c],Math.multiplyExact(qty,unit));pending[c]|=incomplete;}
        Map<String,Object> view() {
            var out=new LinkedHashMap<String,Object>();out.put("id",id);out.put("name",name);
            for(int c=0;c<3;c++) {
                String prefix=List.of("mock","test","real").get(c);boolean complete=missing[c]==0&&!pending[c];long profit=revenue[c]-cost[c];
                out.put(prefix+"RevenueTwd",revenue[c]);out.put(prefix+"KnownCostTwd",cost[c]);out.put(prefix+"MissingCostQty",missing[c]);out.put(prefix+"CostPending",pending[c]);
                out.put(prefix+"CostTwd",complete?cost[c]:null);out.put(prefix+"MarginTwd",complete?profit:null);out.put(prefix+"MarginRate",complete&&revenue[c]!=0?BigDecimal.valueOf(profit).divide(BigDecimal.valueOf(revenue[c]),6,RoundingMode.HALF_UP):null);
            }return out;
        }
    }
    public String export(String report,int days,OffsetDateTime from,OffsetDateTime to) {
        List<Map<String,Object>> rows=switch(report) {
            case "aging" -> aging();case "slow-moving" -> slowMoving(days);case "turnover" -> turnover(from,to);
            case "margin" -> {
                var data=margin(from,to);var result=new ArrayList<Map<String,Object>>();
                for(String dim:List.of("products","brands","categories"))for(Object entry:(List<?>)data.get(dim)) {
                    @SuppressWarnings("unchecked") var row=new LinkedHashMap<>((Map<String,Object>)entry);row.put("dimension",dim);result.add(row);
                }yield result;
            }
            default -> throw fail(404,"找不到報表");
        };
        if(rows.isEmpty())return FinanceCsv.line("report",report);
        var keys=new LinkedHashSet<String>();rows.forEach(r->keys.addAll(r.keySet()));var out=new StringBuilder(FinanceCsv.line(keys.toArray()));
        for(var row:rows)out.append(FinanceCsv.line(keys.stream().map(row::get).toArray()));return out.toString();
    }
}
