package dev.jackteng.figura;

import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.jackteng.figura.config.SandboxSeederV3Demo;
import dev.jackteng.figura.dto.MasterPayloads;
import dev.jackteng.figura.dto.StockPayloads;
import dev.jackteng.figura.pojo.CustomUserDetails;
import dev.jackteng.figura.service.CatalogMasterService;
import dev.jackteng.figura.service.ImageDecoder;
import dev.jackteng.figura.service.StockInventoryService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Seeder v3 closeout demo parts (item H) through the normal services: translations, risk rules with one OPEN event,
 * a second sellable warehouse, one completed import and one pending deletion request; reruns change nothing.
 * Uses unique demo identities ({@link SandboxSeederV3Demo.Names}) and SKU prefix, so it touches only its own fixtures.
 */
@SpringBootTest(properties={"shop.i18n.enabled=true","shop.risk.enabled=true","shop.stock.enabled=true","shop.imports.enabled=true",
        "shop.imports.worker-enabled=false","shop.privacy.enabled=true","shop.reviews.enabled=true",
        "shop.checkout.legacy-direct.enabled=false"})
@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
class SandboxSeederV3DemoIntegrationTest extends FinanceIntegrationSupport {
    @Autowired SandboxSeederV3Demo base;
    @Autowired CatalogMasterService masters;
    @Autowired StockInventoryService stock;
    private final String run=UUID.randomUUID().toString().replace("-","").substring(0,8).toUpperCase(Locale.ROOT);
    private SandboxSeederV3Demo.Names names;
    private CustomUserDetails actor;

    @BeforeEach void setUp(){
        String phone=String.format("09%08d",new Random().nextInt(100_000_000));
        names=new SandboxSeederV3Demo.Names("DEMO-"+run,"demo-"+run+".csv","demo-privacy-"+run.toLowerCase(Locale.ROOT)+"@example.test",phone,
                "示範審核 "+run,"DEMOT"+run+"-");
        actor=new CustomUserDetails("shop_admin",jdbc.queryForObject("SELECT id FROM user WHERE username='shop_admin'",Integer.class),List.of());
    }
    @AfterEach void cleanup(){
        // Own rules only: never leave a REVIEW rule enabled for other tests' orders.
        jdbc.update("UPDATE risk_rule SET enabled=FALSE WHERE public_message=?",names.riskMessage());
        // Own warehouse only: move its stock back through the service, then disable it (history is kept).
        var w=jdbc.queryForList("SELECT id,version,enabled FROM stock_warehouse WHERE code=?",names.warehouseCode());
        if(w.isEmpty())return;
        String second=(String)w.get(0).get("id");
        String main=jdbc.queryForObject("SELECT id FROM stock_warehouse WHERE code='MAIN'",String.class);
        for(var b:jdbc.queryForList("SELECT b.sku_id,b.on_hand,i.version FROM stock_balance b JOIN sku_inventory i ON i.sku_id=b.sku_id WHERE b.warehouse_id=? AND b.on_hand>0",second))
            stock.move("transfers",new StockPayloads.Move(uuid(),(String)b.get("sku_id"),((Number)b.get("version")).intValue(),new StockPayloads.Position(second,null),
                    new StockPayloads.Position(main,null),((Number)b.get("on_hand")).intValue(),"測試結束：移回主倉"),actor);
        int version=jdbc.queryForObject("SELECT version FROM stock_warehouse WHERE id=?",Integer.class,second);
        if(Boolean.TRUE.equals(w.get(0).get("enabled"))||Objects.equals(w.get(0).get("enabled"),1))stock.deleteWarehouse(second,new StockPayloads.Command(uuid(),version,"測試結束：停用示範倉"),actor);
    }

    /** Four published AI concept SKUs under this run's prefix: 001–003 at NT$1,000, 004 at NT$6,000 (risk order). */
    private List<String> skus()throws Exception{
        var a=admin();var ids=new ArrayList<String>();
        for(int n=1;n<=4;n++){
            var f=fixture(a,10,n==4?6000:1000);
            jdbc.update("UPDATE catalog_product SET content_origin='AI_CONCEPT' WHERE id=?",f.product());
            jdbc.update("UPDATE catalog_sku SET code=? WHERE id=?",names.skuPrefix()+String.format("%03d",n),f.sku());
            ids.add(f.sku());
        }
        return ids;
    }
    private int quantity(String sku){return jdbc.queryForObject("SELECT quantity FROM sku_inventory WHERE sku_id=?",Integer.class,sku);}

    @Test void createsEachDemoPartOnceThroughTheServices()throws Exception{
        Assumptions.assumeTrue(count("SELECT COUNT(*) FROM import_job WHERE status IN ('QUEUED','RUNNING')")==0,
                "another test left a queued import; the demo import runs the worker and would process it");
        var skus=skus();var buyer=customer();var demo=base.withNames(names);var unsupported=new ArrayList<String>();

        // Stock: a second sellable warehouse and 2 units of each of three SKUs moved into it.
        var s=demo.stock(actor,unsupported);
        assertEquals(3,s.splitSkus());assertTrue(s.sellableWarehouses()>=2);
        String second=jdbc.queryForObject("SELECT id FROM stock_warehouse WHERE code=?",String.class,names.warehouseCode());
        for(String sku:skus.subList(0,3))assertEquals(2,count("SELECT on_hand FROM stock_balance WHERE sku_id=? AND warehouse_id=?",sku,second));
        assertEquals(10,quantity(skus.get(0)),"a transfer does not change the sellable total");

        // Import: one completed INVENTORY_ADJUST job (+1 RESTOCK on the first two SKUs), run by the worker.
        var i=demo.imports(actor);
        assertEquals(1,i.completed());assertEquals(11,quantity(skus.get(0)));assertEquals(11,quantity(skus.get(1)));assertEquals(10,quantity(skus.get(2)));

        // Risk: R1–R3 as REVIEW (R1 disabled) and one OPEN NEW_ACCOUNT_HIGH_VALUE event from a pending demo order (4 × NT$6,000).
        var r=demo.risk(actor,List.of(buyer.id()),unsupported);
        assertEquals(3,r.rules());assertEquals(2,r.enabledRules());assertEquals(List.of("ORDER_VELOCITY"),r.disabledTypes());assertTrue(r.openEvents()>=1);
        assertEquals(0,count("SELECT COUNT(*) FROM risk_rule WHERE public_message=? AND type='ORDER_VELOCITY' AND enabled=TRUE",names.riskMessage()),"R1 is created disabled");
        assertEquals(3,count("SELECT COUNT(*) FROM risk_rule WHERE public_message=? AND action='REVIEW'",names.riskMessage()));
        String order=jdbc.queryForObject("SELECT id FROM customer_order WHERE customer_id=?",String.class,buyer.id());
        assertEquals(1,count("SELECT COUNT(*) FROM risk_event e JOIN risk_rule r ON r.id=e.rule_id WHERE e.order_id=? AND r.type='NEW_ACCOUNT_HIGH_VALUE' AND e.status='OPEN'",order));
        assertEquals(4,count("SELECT quantity FROM customer_order_line WHERE order_id=? AND sku_id=?",order,skus.get(3)));

        // Privacy: one pending deletion request for a fictional account; demo consent stays at the default (false).
        var p=demo.privacy(List.of(buyer.id()),unsupported);
        assertEquals(new SandboxSeederV3Demo.Privacy(1,0),p);
        assertEquals(List.of(),unsupported);

        // Rerun: identical summaries and no new writes.
        long transfers=count("SELECT COUNT(*) FROM stock_movement WHERE sku_id IN (?,?,?)",skus.get(0),skus.get(1),skus.get(2));
        long jobs=count("SELECT COUNT(*) FROM import_job WHERE file_name=?",names.importFile());
        long orders=count("SELECT COUNT(*) FROM customer_order WHERE customer_id=?",buyer.id());
        long deletions=count("SELECT COUNT(*) FROM customer_deletion_request r JOIN customer c ON c.id=r.customer_id WHERE c.email=?",names.privacyEmail());
        assertEquals(s,demo.stock(actor,unsupported));assertEquals(i,demo.imports(actor));
        assertEquals(r,demo.risk(actor,List.of(buyer.id()),unsupported));assertEquals(p,demo.privacy(List.of(buyer.id()),unsupported));
        assertEquals(List.of(),unsupported);
        assertEquals(transfers,count("SELECT COUNT(*) FROM stock_movement WHERE sku_id IN (?,?,?)",skus.get(0),skus.get(1),skus.get(2)));
        assertEquals(jobs,count("SELECT COUNT(*) FROM import_job WHERE file_name=?",names.importFile()));
        assertEquals(orders,count("SELECT COUNT(*) FROM customer_order WHERE customer_id=?",buyer.id()));
        assertEquals(deletions,count("SELECT COUNT(*) FROM customer_deletion_request r JOIN customer c ON c.id=r.customer_id WHERE c.email=?",names.privacyEmail()));
        assertEquals(11,quantity(skus.get(0)),"the import is not applied twice");
    }

    @Test void writesOnlyMissingTranslationsForExactSources()throws Exception{
        var skus=skus();var demo=base.withNames(names);
        String product=jdbc.queryForObject("SELECT product_id FROM catalog_sku WHERE id=?",String.class,skus.get(0));
        String changed=jdbc.queryForObject("SELECT product_id FROM catalog_sku WHERE id=?",String.class,skus.get(1));
        String title="示範譯文 "+run,description="AI 生成概念圖｜展示商品\n\n測試用中文原文。",changedTitle="示範譯文已改 "+run;
        jdbc.update("UPDATE catalog_product SET title=?,description=?,spec_note=NULL WHERE id=?",title,description,product);
        jdbc.update("UPDATE catalog_product SET title=?,description='現在的中文原文',spec_note=NULL WHERE id=?",changedTitle,changed);
        String sha=ImageDecoder.sha(json.writeValueAsBytes(List.of(title,description,"")));
        String brand="示範品牌"+run;
        masters.save("BRAND",null,new MasterPayloads.Write(brand,"測試主檔",true,0,uuid(),"測試建立"),actor);

        var file=json.createObjectNode();file.put("schema","figura-catalog-i18n/1");
        var products=file.putArray("products");
        products.add(entry(title,sha,"Demo translation "+run));
        products.add(entry(changedTitle,"0".repeat(64),"Stale translation"));
        products.add(entry("不存在的商品 "+run,sha,"Missing"));
        var ms=file.putArray("masters");
        ms.add(master("BRAND",brand,"Demo Brand","デモブランド"));
        ms.add(master("CATEGORY","不存在的分類 "+run,"None","なし"));

        var first=demo.translations(file,actor);
        assertEquals(2,first.products());assertEquals(2,first.masters());
        assertEquals(List.of("PRODUCT "+changedTitle+"（中文原文已變更）","PRODUCT 不存在的商品 "+run,"CATEGORY 不存在的分類 "+run),first.unmatched());
        assertEquals("Demo translation "+run+" (ja)",jdbc.queryForObject("SELECT title FROM product_translation WHERE product_id=? AND locale='ja'",String.class,product));
        assertEquals(0,count("SELECT COUNT(*) FROM product_translation WHERE product_id=?",changed),"a stale translation is never written");

        // A staff edit is kept; a rerun writes nothing and reports the same numbers.
        jdbc.update("UPDATE product_translation SET title='Staff edit',version=version+1 WHERE product_id=? AND locale='en'",product);
        long events=count("SELECT COUNT(*) FROM catalog_translation_event WHERE target_id=?",product);
        assertEquals(first,demo.translations(file,actor));
        assertEquals(events,count("SELECT COUNT(*) FROM catalog_translation_event WHERE target_id=?",product));
        assertEquals("Staff edit",jdbc.queryForObject("SELECT title FROM product_translation WHERE product_id=? AND locale='en'",String.class,product));
    }

    private ObjectNode entry(String title,String sha,String en){
        var e=json.createObjectNode();e.put("sourceTitle",title);e.put("sourceSha",sha);
        e.putObject("en").put("title",en).put("description","Demo description").putNull("specNote");
        e.putObject("ja").put("title",en+" (ja)").put("description","デモ説明").putNull("specNote");
        return e;
    }
    private ObjectNode master(String kind,String name,String en,String ja){
        var m=json.createObjectNode();m.put("kind",kind);m.put("sourceName",name);m.putObject("en").put("name",en);m.putObject("ja").put("name",ja);return m;
    }
}
