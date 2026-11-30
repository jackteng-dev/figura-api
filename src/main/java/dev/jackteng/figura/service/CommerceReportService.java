package dev.jackteng.figura.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.math.*;
import java.time.OffsetDateTime;
import java.util.*;
import static dev.jackteng.figura.service.FinanceSupport.*;

/** Aggregate-only reporting: never returns customer IDs or recipient snapshots. ECPay is always TEST. */
@Service
@Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
public class CommerceReportService {
    public static final List<String> NAMES=List.of("repurchase","conversion","promotions","preorders","refunds","supplier-lead-time");
    static final List<String> SOURCES=List.of("mock","test","real");
    private final JdbcTemplate db;
    public CommerceReportService(JdbcTemplate db){this.db=db;}
    // UNION ALL preserves individual successful payment events, including deposit and balance (§5.5).
    static final String PAYMENTS="""
        SELECT 'STOCK' kind,p.order_id,p.customer_id,p.amount_twd,p.settled_at,
          CASE WHEN p.provider='MOCK' THEN 'mock' ELSE 'test' END source,g.group_id
        FROM mock_payment p LEFT JOIN checkout_group_order g ON g.stock_order_id=p.order_id WHERE p.status='SUCCEEDED'
        UNION ALL
        SELECT 'PREORDER',p.order_id,p.customer_id,p.amount_twd,p.settled_at,'mock',g.group_id
        FROM preorder_mock_payment p LEFT JOIN checkout_group_order g ON g.preorder_order_id=p.order_id WHERE p.status='SUCCEEDED'
        """;
    static final String REFUNDS="""
        SELECT 'STOCK' kind,r.order_id,r.action,r.amount_twd,r.created_at,
          CASE WHEN p.provider='MOCK' THEN 'mock' ELSE 'test' END source,g.group_id
        FROM mock_refund_event r JOIN mock_payment p ON p.id=r.payment_id LEFT JOIN checkout_group_order g ON g.stock_order_id=r.order_id
        UNION ALL
        SELECT 'PREORDER',r.order_id,r.action,r.amount_twd,r.created_at,'mock',g.group_id
        FROM preorder_refund_event r LEFT JOIN checkout_group_order g ON g.preorder_order_id=r.order_id
        """;
    static void limit(List<?> rows){if(rows.size()>50000)throw fail(409,"請縮小日期範圍");}
    static BigDecimal rate(long n,long d){return d==0?BigDecimal.ZERO:BigDecimal.valueOf(n).divide(BigDecimal.valueOf(d),6,RoundingMode.HALF_UP);}
    static Map<String,Object> sources(String... metrics) {
        var out=new LinkedHashMap<String,Object>();for(String source:SOURCES)for(String metric:metrics)out.put(source+metric,0L);return out;
    }
    static void revenue(Map<String,Object> row){for(String source:SOURCES)row.putIfAbsent(source+"RevenueTwd",0L);}
    public Map<String,Object> report(String name,OffsetDateTime from,OffsetDateTime to) {
        period(from,to);
        List<Map<String,Object>> rows=switch(name) {
            case "repurchase" -> repurchase(from,to);case "conversion" -> conversion(from,to);case "promotions" -> promotions(from,to);
            case "preorders" -> preorders(from,to);case "refunds" -> refunds(from,to);case "supplier-lead-time" -> leadTime(from,to);
            default -> throw fail(404,"找不到報表");
        };
        limit(rows);rows.forEach(CommerceReportService::revenue);
        var columns=new LinkedHashSet<String>();rows.forEach(r->columns.addAll(r.keySet()));columns.addAll(List.of("mockRevenueTwd","testRevenueTwd","realRevenueTwd"));
        return Map.of("from",from,"to",to,"rows",rows,"columns",new ArrayList<>(columns),"note",note(name));
    }
    private static String note(String name) {
        return "起含迄不含；模擬／測試／真實分欄，綠界一律為測試，真實欄為 0。"+switch(name) {
            case "conversion" -> "以期間建立的結帳群組為母體，付款及退款觀察至 to；不含瀏覽轉換。";
            case "preorders" -> "期間建立的批次，目前配額／付款／到貨／出貨快照；退款件數只計期間事件，不含核對退款。";
            case "supplier-lead-time" -> "期間審核的採購單，目前收貨進度；收齊含已確認短少。供應資料與付款來源無關，營收欄均為 0。";
            case "promotions" -> "期間建立的使用紀錄與目前釋放狀態；相關訂單營收只計期間成功付款，同活動同筆付款只算一次，未扣退款。";
            case "repurchase" -> "依來源分別計算：期間至少一筆成功付款，且期間至少兩筆成功付款或期間前已有成功付款；包含訂金與尾款付款事件。";
            default -> "依期間退款事件及業務原因統計；核對退款不視為銷售退款。";
        };
    }
    private List<Map<String,Object>> repurchase(OffsetDateTime from,OffsetDateTime to) {
        var out=sources("PayingCustomers","RepeatCustomers","RepurchaseRate","RevenueTwd");
        var rows=db.queryForList("WITH payments AS ("+PAYMENTS+") "+"""
            SELECT source,COUNT(*) paying,SUM(period_payments>=2 OR prior_paid=1) repeats,SUM(revenue) revenue FROM (
              SELECT source,customer_id,COUNT(CASE WHEN settled_at>=? THEN 1 END) period_payments,
                MAX(settled_at<?) prior_paid,SUM(CASE WHEN settled_at>=? THEN amount_twd ELSE 0 END) revenue
              FROM payments WHERE settled_at<? GROUP BY source,customer_id HAVING period_payments>0
            ) x GROUP BY source
            """,local(from),local(from),local(from),local(to));
        for(var row:rows){String s=(String)row.get("source");long n=num(row.get("paying")),repeat=num(row.get("repeats"));out.put(s+"PayingCustomers",n);out.put(s+"RepeatCustomers",repeat);out.put(s+"RepurchaseRate",rate(repeat,n));out.put(s+"RevenueTwd",num(row.get("revenue")));}
        var total=db.queryForMap("WITH payments AS ("+PAYMENTS+") "+"""
            SELECT COUNT(*) paying,COALESCE(SUM(period_payments>=2 OR prior_paid=1),0) repeats FROM (
              SELECT customer_id,COUNT(CASE WHEN settled_at>=? THEN 1 END) period_payments,
                MAX(settled_at<?) prior_paid FROM payments WHERE settled_at<? GROUP BY customer_id HAVING period_payments>0
            ) x
            """,local(from),local(from),local(to));
        out.put("payingCustomers",num(total.get("paying")));out.put("repeatCustomers",num(total.get("repeats")));out.put("repurchaseRate",rate(num(total.get("repeats")),num(total.get("paying"))));
        return List.of(out);
    }
    private List<Map<String,Object>> conversion(OffsetDateTime from,OffsetDateTime to) {
        var out=sources("PaidGroups","RefundedGroups","ConversionRate","RevenueTwd");
        long created=db.queryForObject("SELECT COUNT(*) FROM checkout_group WHERE created_at>=? AND created_at<?",Long.class,local(from),local(to));out.put("createdGroups",created);
        for(var row:db.queryForList("WITH payments AS ("+PAYMENTS+") "+"""
            SELECT p.source,COUNT(DISTINCT p.group_id) paid,SUM(p.amount_twd) revenue
            FROM payments p JOIN checkout_group g ON g.id=p.group_id
            WHERE g.created_at>=? AND g.created_at<? AND p.settled_at<? GROUP BY p.source
            """,local(from),local(to),local(to))) {
            String s=(String)row.get("source");out.put(s+"PaidGroups",num(row.get("paid")));out.put(s+"RevenueTwd",num(row.get("revenue")));out.put(s+"ConversionRate",rate(num(row.get("paid")),created));
        }
        for(var row:db.queryForList("WITH refunds AS ("+REFUNDS+") "+"""
            SELECT r.source,COUNT(DISTINCT r.group_id) n FROM refunds r JOIN checkout_group g ON g.id=r.group_id
            WHERE g.created_at>=? AND g.created_at<? AND r.created_at<? AND r.action<>'REVIEW_REFUND' GROUP BY r.source
            """,local(from),local(to),local(to)))out.put(row.get("source")+"RefundedGroups",num(row.get("n")));
        long paid=db.queryForObject("WITH payments AS ("+PAYMENTS+") SELECT COUNT(DISTINCT p.group_id) FROM payments p JOIN checkout_group g ON g.id=p.group_id WHERE g.created_at>=? AND g.created_at<? AND p.settled_at<?",Long.class,local(from),local(to),local(to));
        long refunded=db.queryForObject("WITH refunds AS ("+REFUNDS+") SELECT COUNT(DISTINCT r.group_id) FROM refunds r JOIN checkout_group g ON g.id=r.group_id WHERE g.created_at>=? AND g.created_at<? AND r.created_at<? AND r.action<>'REVIEW_REFUND'",Long.class,local(from),local(to),local(to));
        out.put("paidGroups",paid);out.put("refundedGroups",refunded);out.put("conversionRate",rate(paid,created));
        return List.of(out);
    }
    private List<Map<String,Object>> promotions(OffsetDateTime from,OffsetDateTime to) {
        var out=new LinkedHashMap<String,Map<String,Object>>();
        for(var row:db.queryForList("""
            SELECT p.id,p.name,COUNT(*) redemption_count,SUM(r.status='CONSUMED') use_count,SUM(r.status='RESERVED') reserved_count,
              COALESCE(SUM(CASE WHEN r.status='CONSUMED' THEN r.goods_discount_twd+r.shipping_discount_twd-r.reversed_twd ELSE 0 END),0) discount_twd,
              COALESCE(SUM(CASE WHEN r.status='CONSUMED' THEN r.goods_discount_twd+r.shipping_discount_twd ELSE 0 END),0) gross_discount_twd,
              SUM(r.status='RELEASED') released_count,SUM(r.reversed_twd>0) reversed_count
            FROM promotion p JOIN promotion_redemption r ON r.promotion_id=p.id
            WHERE r.created_at>=? AND r.created_at<? GROUP BY p.id,p.name ORDER BY p.id LIMIT 50001
            """,local(from),local(to))) {
            var v=camel(row);v.putAll(sources("RevenueTwd"));out.put((String)row.get("id"),v);
        }
        limit(out.values().stream().toList());
        for(var row:db.queryForList("WITH payments AS ("+PAYMENTS+") "+"""
            SELECT x.promotion_id,p.source,SUM(p.amount_twd) revenue FROM payments p JOIN (
              SELECT DISTINCT r.promotion_id,d.order_kind,d.order_id FROM promotion_redemption r JOIN order_discount_line d ON d.redemption_id=r.id
              WHERE r.created_at>=? AND r.created_at<?
            ) x ON x.order_kind=p.kind AND x.order_id=p.order_id
            WHERE p.settled_at>=? AND p.settled_at<? GROUP BY x.promotion_id,p.source
            """,local(from),local(to),local(from),local(to))) {
            var v=out.get(row.get("promotion_id"));if(v!=null)v.put(row.get("source")+"RevenueTwd",num(row.get("revenue")));
        }
        return new ArrayList<>(out.values());
    }
    private List<Map<String,Object>> preorders(OffsetDateTime from,OffsetDateTime to) {
        var rows=db.queryForList("""
            SELECT b.id,b.name,b.capacity,b.paid_quantity,b.received_quantity,b.shipped_quantity,
              COALESCE((SELECT SUM(e.quantity) FROM preorder_order_event e WHERE e.batch_id=b.id AND e.action='REFUND' AND e.created_at>=? AND e.created_at<?),0) refund_quantity,
              COALESCE((SELECT SUM(p.amount_twd) FROM preorder_mock_payment p JOIN preorder_order o ON o.id=p.order_id
                WHERE o.batch_id=b.id AND p.status='SUCCEEDED' AND p.settled_at>=? AND p.settled_at<?),0) mock_revenue_twd
            FROM preorder_batch b WHERE b.created_at>=? AND b.created_at<? ORDER BY b.id LIMIT 50001
            """,local(from),local(to),local(from),local(to),local(from),local(to)).stream().map(FinanceSupport::camel).toList();
        for(var row:rows)row.put("achievementRate",rate(num(row.get("paidQuantity")),num(row.get("capacity"))));return rows;
    }
    private List<Map<String,Object>> refunds(OffsetDateTime from,OffsetDateTime to) {
        var out=new LinkedHashMap<String,Map<String,Object>>();
        for(String action:List.of("ORDER_REFUND","REVIEW_REFUND","RETURN_REFUND")) {var r=sources("Count","AmountTwd");r.put("reason",action);out.put(action,r);}
        for(var row:db.queryForList("WITH refunds AS ("+REFUNDS+") SELECT action,source,COUNT(*) n,SUM(amount_twd) amount FROM refunds WHERE created_at>=? AND created_at<? GROUP BY action,source",local(from),local(to))) {
            var r=out.get(row.get("action"));r.put(row.get("source")+"Count",num(row.get("n")));r.put(row.get("source")+"AmountTwd",num(row.get("amount")));
        }return new ArrayList<>(out.values());
    }
    private List<Map<String,Object>> leadTime(OffsetDateTime from,OffsetDateTime to) {
        return db.queryForList("""
            SELECT s.id,s.name,COUNT(*) approved_orders,COUNT(x.first_at) received_orders,SUM(x.complete) completed_orders,
              AVG(TIMESTAMPDIFF(SECOND,p.approved_at,x.first_at)/86400.0) average_first_days,
              MAX(TIMESTAMPDIFF(SECOND,p.approved_at,x.first_at)/86400.0) longest_first_days,
              AVG(CASE WHEN x.complete THEN TIMESTAMPDIFF(SECOND,p.approved_at,x.last_at)/86400.0 END) average_complete_days,
              MAX(CASE WHEN x.complete THEN TIMESTAMPDIFF(SECOND,p.approved_at,x.last_at)/86400.0 END) longest_complete_days,
              COALESCE(SUM(x.short_qty)/NULLIF(SUM(x.ordered),0),0) shortage_ratio,
              COALESCE(SUM(x.defective)/NULLIF(SUM(x.received),0),0) defective_ratio
            FROM purchase_order p JOIN supplier s ON s.id=p.supplier_id JOIN (
              SELECT l.po_id,SUM(l.qty) ordered,SUM(l.short) short_qty,SUM(l.received) received,SUM(l.defective) defective,
                MIN(l.received+l.short=l.qty) complete,
                (SELECT MIN(created_at) FROM goods_receipt WHERE po_id=l.po_id) first_at,
                (SELECT MAX(created_at) FROM goods_receipt WHERE po_id=l.po_id) last_at
              FROM purchase_order_line l GROUP BY l.po_id
            ) x ON x.po_id=p.id WHERE p.approved_at>=? AND p.approved_at<? GROUP BY s.id,s.name ORDER BY s.id LIMIT 50001
            """,local(from),local(to)).stream().map(FinanceSupport::camel).toList();
    }
}
