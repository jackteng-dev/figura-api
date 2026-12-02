package dev.jackteng.figura.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.*;
import java.util.*;

/** Local deterministic rules only. Character recommendations await a character master model. */
@Service
public class RecommendationService {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final boolean jobEnabled;
    private CatalogTranslationService translations;
    @org.springframework.beans.factory.annotation.Autowired
    public RecommendationService(JdbcTemplate db,PlatformTransactionManager manager,@Value("${shop.recommendations.job-enabled:false}") boolean jobEnabled,CatalogTranslationService translations) {
        this(db,manager,jobEnabled);this.translations=translations;
    }
    public RecommendationService(JdbcTemplate db,PlatformTransactionManager manager,@Value("${shop.recommendations.job-enabled:false}") boolean jobEnabled) {
        this.db=db;this.jobEnabled=jobEnabled;tx=new TransactionTemplate(manager);tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
    }
    static final String PUBLIC="p.status='PUBLISHED' AND EXISTS(SELECT 1 FROM catalog_sku s WHERE s.product_id=p.id AND s.enabled=TRUE)";
    static final String BUYABLE=PUBLIC+" AND ("+CatalogService.IN_STOCK+" OR "+CatalogService.OPEN_BATCH+")";
    public record Card(String productId,String title,String reason,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) String contentLocale,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) List<String> translatedFields) {
        public Card(String productId,String title,String reason){this(productId,title,reason,null,null);}
    }
    private Card localize(Card c,String locale) {
        if(translations==null||!translations.enabled())return c;var l=translations.title(c.productId(),c.title(),locale);
        return new Card(c.productId(),l.fields().get("title"),c.reason(),l.contentLocale(),l.translatedFields());
    }
    @Transactional(readOnly=true) public List<Card> recommendations(String id,String locale) {return recommendations(id).stream().map(c->localize(c,locale)).toList();}
    @Transactional(readOnly=true) public List<Card> browsing(String customer,String locale) {return browsing(customer).stream().map(c->localize(c,locale)).toList();}
    @Transactional(readOnly=true) public Home home(CalendarService calendar,String locale) {
        var h=home(calendar);return new Home(h.bestSellers().stream().map(c->localize(c,locale)).toList(),h.newProducts().stream().map(c->localize(c,locale)).toList(),h.upcoming().stream().map(e->calendar.localize(e,locale)).toList(),h.salesNote());
    }
    /** Input lists already have stable SQL ordering; first source wins its reason. */
    public static List<Card> merge(String self,List<List<Card>> sources) {
        var result=new LinkedHashMap<String,Card>();
        for(var source:sources)for(var card:source.stream().limit(8).toList())if(!card.productId().equals(self)&&result.size()<12)result.putIfAbsent(card.productId(),card);
        return List.copyOf(result.values());
    }
    private List<Card> cards(String sql,String reason,Object...args) {return db.query(sql,(rs,i)->new Card(rs.getString("id"),rs.getString("title"),reason),args);}
    @Transactional(readOnly=true) public List<Card> recommendations(String id) {
        var source=db.queryForList("SELECT work_id,brand_id,category_id FROM catalog_product p WHERE p.id=? AND "+PUBLIC,id);
        if(source.isEmpty())throw ReviewService.fail(404,"找不到商品");var p=source.get(0);var groups=new ArrayList<List<Card>>();
        for(var field:List.of("work_id","brand_id","category_id")) {
            String reason=switch(field){case "work_id"->"SAME_WORK";case "brand_id"->"SAME_BRAND";default->"SAME_CATEGORY";};
            groups.add(p.get(field)==null?List.of():cards("SELECT p.id,p.title FROM catalog_product p WHERE p.id<>? AND p."+field+"=? AND "+BUYABLE+" ORDER BY p.created_at DESC,p.id LIMIT 8",reason,id,p.get(field)));
        }
        groups.add(cards("SELECT p.id,p.title FROM product_affinity a JOIN catalog_product p ON p.id=a.other_id WHERE a.product_id=? AND "+BUYABLE+" ORDER BY a.score DESC,p.id LIMIT 8","BOUGHT_TOGETHER",id));
        return merge(id,groups);
    }
    public record Home(List<Card> bestSellers,List<Card> newProducts,List<CalendarService.Event> upcoming,String salesNote) {}
    @Transactional(readOnly=true) public Home home(CalendarService calendar) {
        // Same paid/order-status sources as OpsService: MOCK and ECPAY test payments are included and explicitly labelled.
        var best=cards("""
            SELECT p.id,p.title FROM (
              SELECT product_id,SUM(qty) qty FROM (
                SELECT l.product_id,l.quantity qty FROM customer_order_line l JOIN customer_order o ON o.id=l.order_id
                 WHERE o.status='PAID' AND o.paid_at>=CURRENT_TIMESTAMP(6)-INTERVAL 30 DAY
                UNION ALL SELECT b.product_id,o.quantity FROM preorder_order o JOIN preorder_batch b ON b.id=o.batch_id
                 WHERE o.status='PAID' AND o.paid_at>=CURRENT_TIMESTAMP(6)-INTERVAL 30 DAY
              ) sold_lines GROUP BY product_id
            ) sales JOIN catalog_product p ON p.id=sales.product_id WHERE
            """+BUYABLE+" ORDER BY sales.qty DESC,p.id LIMIT 8","BEST_SELLER");
        var fresh=cards("SELECT p.id,p.title FROM catalog_product p WHERE "+BUYABLE+" ORDER BY p.updated_at DESC,p.id LIMIT 8","NEW_PRODUCT");
        var today=LocalDate.now(ZoneId.of("Asia/Taipei"));
        var upcoming=calendar.events(YearMonth.from(today).toString(),3,null).stream().filter(e->{
            if(e.monthOnly()){var m=YearMonth.parse(e.month());return !m.atEndOfMonth().isBefore(today)&&!m.atDay(1).isAfter(today.plusDays(60));}
            var d=LocalDate.parse(e.start().substring(0,10));return !d.isBefore(today)&&!d.isAfter(today.plusDays(60));
        }).filter(e->e.type().equals("RELEASE")).toList();
        return new Home(best,fresh,upcoming,"依 OpsService 已付款來源計算，包含模擬／綠界測試交易；不代表真實營收。");
    }
    private void lockCustomer(String customer) {if(db.queryForList("SELECT id FROM customer WHERE id=? AND enabled=TRUE FOR UPDATE",customer).isEmpty())throw ReviewService.fail(401,"顧客登入狀態無效");}
    @Transactional(isolation=Isolation.READ_COMMITTED) public void record(String customer,String product) {
        lockCustomer(customer);
        var setting=db.queryForList("SELECT enabled FROM customer_personalization WHERE customer_id=?",Boolean.class,customer);
        if(!setting.isEmpty()&&!setting.get(0))return;
        if(db.queryForList("SELECT p.id FROM catalog_product p WHERE p.id=? AND "+PUBLIC+" FOR SHARE",product).isEmpty())throw ReviewService.fail(404,"找不到商品");
        db.update("INSERT INTO customer_browsing(customer_id,product_id,viewed_at) VALUES(?,?,CURRENT_TIMESTAMP(6)) ON DUPLICATE KEY UPDATE viewed_at=CURRENT_TIMESTAMP(6)",customer,product);
        var stale=db.queryForList("SELECT product_id FROM customer_browsing WHERE customer_id=? ORDER BY viewed_at DESC,product_id DESC LIMIT 100 OFFSET 50",String.class,customer);
        for(String id:stale)db.update("DELETE FROM customer_browsing WHERE customer_id=? AND product_id=?",customer,id);
    }
    @Transactional(readOnly=true) public List<Card> browsing(String customer) {
        return cards("SELECT p.id,p.title FROM customer_browsing b JOIN catalog_product p ON p.id=b.product_id WHERE b.customer_id=? AND "+PUBLIC+" ORDER BY b.viewed_at DESC,b.product_id DESC LIMIT 50","RECENTLY_VIEWED",customer);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED) public void clear(String customer) {lockCustomer(customer);db.update("DELETE FROM customer_browsing WHERE customer_id=?",customer);}
    @Transactional(isolation=Isolation.READ_COMMITTED) public void personalization(String customer,boolean enabled) {
        lockCustomer(customer);db.update("INSERT INTO customer_personalization(customer_id,enabled) VALUES(?,?) ON DUPLICATE KEY UPDATE enabled=?,updated_at=CURRENT_TIMESTAMP(6)",customer,enabled,enabled);
        if(!enabled)db.update("DELETE FROM customer_browsing WHERE customer_id=?",customer);
    }
    @Transactional(readOnly=true) public boolean personalization(String customer) {var values=db.queryForList("SELECT enabled FROM customer_personalization WHERE customer_id=?",Boolean.class,customer);return values.isEmpty()||values.get(0);}

    /** Aggregate without resource locks; replace one bounded set in a short transaction. */
    public void compute(String product) {
        var rows=db.queryForList("""
                WITH purchased AS (
                  SELECT DISTINCT g.group_id,l.product_id FROM checkout_group_order g JOIN customer_order o ON o.id=g.stock_order_id
                   JOIN customer_order_line l ON l.order_id=o.id WHERE o.status='PAID' AND o.paid_at>=CURRENT_TIMESTAMP(6)-INTERVAL 180 DAY
                  UNION
                  SELECT DISTINCT g.group_id,b.product_id FROM checkout_group_order g JOIN preorder_order o ON o.id=g.preorder_order_id
                   JOIN preorder_batch b ON b.id=o.batch_id WHERE o.status='PAID' AND o.paid_at>=CURRENT_TIMESTAMP(6)-INTERVAL 180 DAY
                ) SELECT b.product_id,COUNT(DISTINCT a.group_id) score FROM purchased a JOIN purchased b ON a.group_id=b.group_id
                 WHERE a.product_id=? AND b.product_id<>? GROUP BY b.product_id HAVING COUNT(DISTINCT a.group_id)>=2
                 ORDER BY score DESC,b.product_id LIMIT 8
                """,product,product);
        tx.executeWithoutResult(status->{
            // Acquire source and referenced product FK locks in ID order. Concurrent daily jobs
            // cannot hold A exclusively while waiting on B's FK and vice versa.
            var lockIds=new TreeSet<String>();lockIds.add(product);for(var r:rows)lockIds.add((String)r.get("product_id"));
            for(String id:lockIds)if(db.queryForList("SELECT id FROM catalog_product WHERE id=?"+(id.equals(product)?" FOR UPDATE":" FOR SHARE"),id).isEmpty())return;
            db.update("DELETE FROM product_affinity WHERE product_id=?",product);
            for(var r:rows)db.update("INSERT INTO product_affinity(product_id,other_id,score) VALUES(?,?,?)",product,r.get("product_id"),r.get("score"));
        });
    }
    @Scheduled(cron="${shop.recommendations.cron:0 15 3 * * *}",zone="Asia/Taipei") public void run() {
        if(!jobEnabled)return;String after="";
        while(true) {
            var ids=db.queryForList("SELECT id FROM catalog_product WHERE id>? ORDER BY id LIMIT 100",String.class,after);
            if(ids.isEmpty())return;for(String id:ids)compute(id);after=ids.get(ids.size()-1);
        }
    }
}
