package dev.jackteng.figura.service;

import dev.jackteng.figura.pojo.CustomUserDetails;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.time.OffsetDateTime;
import java.util.*;
import static dev.jackteng.figura.service.FinanceSupport.*;

@Service
@Transactional(isolation=Isolation.REPEATABLE_READ)
public class CommerceExportService {
    public static final List<String> KINDS=List.of("products","inventory","orders","promotion-redemptions");
    private final JdbcTemplate db;private final FinanceSupport shared;private final CommerceReportService reports;
    public CommerceExportService(JdbcTemplate db,FinanceSupport shared,CommerceReportService reports){this.db=db;this.shared=shared;this.reports=reports;}
    public String export(String kind,OffsetDateTime from,OffsetDateTime to,CustomUserDetails actor) {
        if(!KINDS.contains(kind))throw fail(404,"找不到匯出類型");
        if(Set.of("orders","promotion-redemptions").contains(kind)||from!=null||to!=null)period(from,to);
        shared.authorize(actor,"exports."+kind);
        List<Map<String,Object>> rows=switch(kind) {
            case "products" -> db.queryForList("""
                SELECT p.id product_id,p.title,p.status,s.id sku_id,s.code,s.label,s.price_twd,s.enabled,
                  b.name brand,w.name work,c.name category FROM catalog_product p JOIN catalog_sku s ON s.product_id=p.id
                LEFT JOIN catalog_brand b ON b.id=p.brand_id LEFT JOIN catalog_work w ON w.id=p.work_id LEFT JOIN catalog_category c ON c.id=p.category_id
                ORDER BY p.id,s.id LIMIT 50001
                """);
            case "inventory" -> db.queryForList("""
                SELECT s.id sku_id,s.code,i.quantity,i.reserved,i.quantity-i.reserved available,w.code warehouse,w.type warehouse_type,SUM(b.on_hand) warehouse_quantity
                FROM catalog_sku s JOIN sku_inventory i ON i.sku_id=s.id
                LEFT JOIN stock_balance b ON b.sku_id=s.id LEFT JOIN stock_warehouse w ON w.id=b.warehouse_id
                GROUP BY s.id,s.code,i.quantity,i.reserved,w.code,w.type ORDER BY s.id,w.code LIMIT 50001
                """);
            case "orders" -> orders(from,to);
            case "promotion-redemptions" -> db.queryForList("""
                SELECT r.promotion_id,p.name promotion,r.code,r.checkout_group_id,d.order_kind,d.order_id,
                  SUM(d.amount_twd) discount_twd,r.reversed_twd redemption_reversed_twd,r.status,r.created_at
                FROM promotion_redemption r JOIN promotion p ON p.id=r.promotion_id
                LEFT JOIN order_discount_line d ON d.redemption_id=r.id WHERE r.created_at>=? AND r.created_at<?
                GROUP BY r.id,r.promotion_id,p.name,r.code,r.checkout_group_id,d.order_kind,d.order_id,r.reversed_twd,r.status,r.created_at
                ORDER BY r.created_at,r.id,d.order_kind,d.order_id LIMIT 50001
                """,local(from),local(to));
            default -> throw new IllegalStateException();
        };
        return audited(kind,from,to,rows,headers(kind),actor);
    }
    private List<Map<String,Object>> orders(OffsetDateTime from,OffsetDateTime to) {
        // Explicit projection only. discount_twd already includes points/credit, so separate it for a reconcilable breakdown.
        return db.queryForList("""
            WITH orders AS (
              SELECT 'STOCK' kind,id,created_at,status,subtotal_twd,shipping_twd,discount_twd FROM customer_order WHERE created_at>=? AND created_at<?
              UNION ALL SELECT 'PREORDER',id,created_at,status,subtotal_twd,shipping_twd,discount_twd FROM preorder_order WHERE created_at>=? AND created_at<?
            ), tenders AS (
              SELECT order_kind,order_id,SUM(CASE WHEN account='POINTS' THEN amount_twd ELSE 0 END) points_twd,
                SUM(CASE WHEN account='CREDIT' THEN amount_twd ELSE 0 END) credit_twd FROM order_tender_line GROUP BY order_kind,order_id
            ), payments AS (
            """+CommerceReportService.PAYMENTS+"""
            ) SELECT o.kind,o.id order_id,o.created_at,o.status,o.subtotal_twd,o.shipping_twd,
              o.discount_twd-COALESCE(t.points_twd,0)-COALESCE(t.credit_twd,0) promotion_discount_twd,
              COALESCE(t.points_twd,0) points_twd,COALESCE(t.credit_twd,0) credit_twd,
              o.subtotal_twd+o.shipping_twd-o.discount_twd payable_twd,
              COALESCE((SELECT GROUP_CONCAT(DISTINCT source ORDER BY source) FROM payments p WHERE p.kind=o.kind AND p.order_id=o.id),'UNPAID') payment_source
            FROM orders o LEFT JOIN tenders t ON t.order_kind=o.kind AND t.order_id=o.id ORDER BY o.created_at,o.id LIMIT 50001
            """,local(from),local(to),local(from),local(to));
    }
    static List<String> headers(String kind) {
        return switch(kind) {
            case "products" -> List.of("product_id","title","status","sku_id","code","label","price_twd","enabled","brand","work","category");
            case "inventory" -> List.of("sku_id","code","quantity","reserved","available","warehouse","warehouse_type","warehouse_quantity");
            case "orders" -> List.of("kind","order_id","created_at","status","subtotal_twd","shipping_twd","promotion_discount_twd","points_twd","credit_twd","payable_twd","payment_source");
            case "promotion-redemptions" -> List.of("promotion_id","promotion","code","checkout_group_id","order_kind","order_id","discount_twd","redemption_reversed_twd","status","created_at");
            default -> throw new IllegalArgumentException();
        };
    }
    @SuppressWarnings("unchecked") public String report(String name,OffsetDateTime from,OffsetDateTime to,CustomUserDetails actor) {
        if(!CommerceReportService.NAMES.contains(name))throw fail(404,"找不到報表");period(from,to);shared.authorize(actor,"reports."+name+".export");
        var data=reports.report(name,from,to);var rows=(List<Map<String,Object>>)data.get("rows");
        // Even empty reports keep their source columns; report semantics are included in every data row.
        var projected=new ArrayList<Map<String,Object>>();for(var row:rows){var r=new LinkedHashMap<>(row);r.put("note",data.get("note"));projected.add(r);}
        var columns=new LinkedHashSet<String>();rows.forEach(r->columns.addAll(r.keySet()));columns.addAll(List.of("mockRevenueTwd","testRevenueTwd","realRevenueTwd","note"));
        return audited("reports."+name,from,to,projected,new ArrayList<>(columns),actor);
    }
    private String audited(String kind,OffsetDateTime from,OffsetDateTime to,List<Map<String,Object>> rows,List<String> columns,CustomUserDetails actor) {
        CommerceReportService.limit(rows);String csv=csv(rows,columns);
        var conditions=new LinkedHashMap<String,Object>();conditions.put("from",from);conditions.put("to",to);
        db.update("INSERT INTO export_audit(id,actor_id,kind,conditions_json,row_count) VALUES(?,?,?,?,?)",UUID.randomUUID().toString(),actor.getId(),kind,shared.encode(conditions),rows.size());return csv;
    }
    static String csv(List<Map<String,Object>> rows,List<String> columns) {
        CommerceReportService.limit(rows);var out=new StringBuilder("\ufeff").append(FinanceCsv.line(columns.toArray()));
        for(var row:rows)out.append(FinanceCsv.line(columns.stream().map(row::get).toArray()));return out.toString();
    }
}
