package dev.jackteng.figura;

import dev.jackteng.figura.config.SandboxSeederV3Demo;
import dev.jackteng.figura.dto.ModelPayloads;
import dev.jackteng.figura.pojo.CustomUserDetails;
import dev.jackteng.figura.service.ImageObjectStore;
import dev.jackteng.figura.service.ProductModelService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Seeder demo 3D model (item G follow-up): the packaged CC0 figure is uploaded, confirmed and activated on the
 * published demo product through {@link ProductModelService}; reruns replay; a retired model is not revived; a
 * product with someone else's model is left alone. S3 is memory only; every fixture uses this run's SKU prefix.
 */
@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
@SpringBootTest(properties={"shop.models.enabled=true","shop.models.write-enabled=true","shop.models.cleanup-delay-ms=3600000"})
class SandboxSeederDemoModelIntegrationTest extends FinanceIntegrationSupport {
    @MockBean ImageObjectStore objects;
    @Autowired SandboxSeederV3Demo base;
    @SpyBean ProductModelService modelService;
    private final Map<String,byte[]> memory=new ConcurrentHashMap<>();
    private final String run=UUID.randomUUID().toString().replace("-","").substring(0,8).toUpperCase(Locale.ROOT);
    private SandboxSeederV3Demo demo;
    private CustomUserDetails actor;

    @BeforeEach void setUp(){
        doAnswer(i->{memory.put(i.getArgument(0),((byte[])i.getArgument(1)).clone());return null;}).when(objects).put(anyString(),any(),anyString());
        demo=base.withNames(new SandboxSeederV3Demo.Names("DEMO-"+run,"demo-"+run+".csv","demo-model-"+run.toLowerCase(Locale.ROOT)+"@example.test",
                "0900000000","示範審核 "+run,"DEMOM"+run+"-"));
        actor=new CustomUserDetails("shop_admin",jdbc.queryForObject("SELECT id FROM user WHERE username='shop_admin'",Integer.class),List.of());
    }
    @AfterEach void restore(){
        // Keep model/audit rows as tombstones; drop only this run's disposable objects and cleanup queue rows.
        for(String product:products)jdbc.update("UPDATE product_model_asset SET status='DELETED' WHERE product_id=?",product);
        for(String key:memory.keySet())jdbc.update("DELETE FROM product_model_cleanup WHERE object_key=?",key);
        memory.clear();
    }
    /** A published AI concept product whose only SKU carries this run's prefix. */
    private String product(String suffix)throws Exception{
        var f=fixture(admin(),0);
        jdbc.update("UPDATE catalog_product SET content_origin='AI_CONCEPT' WHERE id=?",f.product());
        jdbc.update("UPDATE catalog_sku SET code=? WHERE id=?","DEMOM"+run+"-"+suffix,f.sku());
        return f.product();
    }

    @Test void packagedModelIsTheReviewedToolsFile()throws Exception{
        assertArrayEquals(java.nio.file.Files.readAllBytes(java.nio.file.Path.of("tools/models/figura-demo-figure.glb")),SandboxSeederV3Demo.modelFile());
    }

    @Test void activatesTheDemoModelOnceAndNeverRevivesARetiredOne()throws Exception{
        String second=product("002"),first=product("001");   // the lowest SKU code is chosen, not the newest product
        var unsupported=new ArrayList<String>();
        var m=demo.models(SandboxSeederV3Demo.modelFile(),actor,unsupported);
        assertEquals(new SandboxSeederV3Demo.Models(1,true),m);assertEquals(List.of(),unsupported);
        assertEquals(0,count("SELECT COUNT(*) FROM product_model_asset WHERE product_id=?",second));
        var row=jdbc.queryForMap("SELECT id,status,source_type,license_name,license_url,ai_generated,real_scale,ar_enabled,rights_confirmed_by,created_by FROM product_model_asset WHERE product_id=?",first);
        assertEquals("ACTIVE",row.get("status"));assertEquals("SELF_MADE",row.get("source_type"));assertEquals("CC0-1.0",row.get("license_name"));
        assertEquals("https://creativecommons.org/publicdomain/zero/1.0/",row.get("license_url"));
        assertEquals(Boolean.FALSE,row.get("ai_generated"));assertEquals(Boolean.TRUE,row.get("real_scale"));assertEquals(Boolean.TRUE,row.get("ar_enabled"));
        assertEquals(actor.getId(),((Number)row.get("rights_confirmed_by")).intValue());assertEquals(actor.getId(),((Number)row.get("created_by")).intValue());
        assertEquals(List.of("UPLOAD","PATCH","ACTIVATE"),jdbc.queryForList("SELECT action FROM product_model_event WHERE product_id=? ORDER BY after_version",String.class,first));
        var shown=modelService.publicModel(first);
        assertNotNull(shown);assertEquals(row.get("id"),shown.id());assertTrue(shown.arEnabled());assertFalse(shown.aiGenerated());
        assertEquals(List.of(ProductModelService.NOTICE),shown.notices());

        // Rerun: every step replays; no new object, version or event.
        long events=count("SELECT COUNT(*) FROM product_model_event WHERE product_id=?",first);
        assertEquals(m,demo.models(SandboxSeederV3Demo.modelFile(),actor,unsupported));assertEquals(List.of(),unsupported);
        assertEquals(events,count("SELECT COUNT(*) FROM product_model_event WHERE product_id=?",first));
        verify(objects,times(1)).put(anyString(),any(),anyString());

        // Staff retire it: a rerun reports it and does not activate it again.
        String model=(String)row.get("id");int version=jdbc.queryForObject("SELECT version FROM product_model_asset WHERE id=?",Integer.class,model);
        modelService.command(first,model,"RETIRE",new ModelPayloads.Command(uuid(),version),actor);
        assertEquals(new SandboxSeederV3Demo.Models(0,false),demo.models(SandboxSeederV3Demo.modelFile(),actor,unsupported));
        assertEquals("RETIRED",jdbc.queryForObject("SELECT status FROM product_model_asset WHERE id=?",String.class,model));
        assertEquals(List.of(),unsupported);
    }

    @Test void aModelAddedByStaffBeforeActivationIsNeverRetired()throws Exception{
        String product=product("001");
        int other=jdbc.queryForObject("SELECT id FROM user WHERE username<>'shop_admin' ORDER BY id LIMIT 1",Integer.class);
        // Race: after the first ownership check, another account's model appears before ACTIVATE.
        doAnswer(i->{var applied=i.callRealMethod();
            jdbc.update("INSERT INTO product_model_asset(id,product_id,version_no,status,object_key,sha256,size_bytes,triangle_count,vertex_count,image_count,source_type,created_by) "
                    +"SELECT UUID(),product_id,version_no+1,'DRAFT',CONCAT('models/',UUID(),'.glb'),sha256,size_bytes,triangle_count,vertex_count,image_count,'SELF_MADE',? FROM product_model_asset WHERE product_id=?",other,product);
            return applied;}).when(modelService).patch(anyString(),anyString(),any(),any());
        var unsupported=new ArrayList<String>();
        assertEquals(new SandboxSeederV3Demo.Models(0,false),demo.models(SandboxSeederV3Demo.modelFile(),actor,unsupported));
        assertEquals(1,unsupported.size());assertTrue(unsupported.get(0).contains("不接手"),unsupported.toString());
        assertEquals("DRAFT",jdbc.queryForObject("SELECT status FROM product_model_asset WHERE product_id=? AND created_by=?",String.class,product,actor.getId()),"the activation was rolled back");
        assertEquals(0,count("SELECT COUNT(*) FROM product_model_event WHERE product_id=? AND action='ACTIVATE'",product));
    }

    @Test void leavesAProductWithSomeoneElsesModelAndReportsAMissingProduct()throws Exception{
        var unsupported=new ArrayList<String>();
        assertEquals(new SandboxSeederV3Demo.Models(0,false),demo.models(SandboxSeederV3Demo.modelFile(),actor,unsupported));
        assertEquals(1,unsupported.size());assertTrue(unsupported.get(0).startsWith("models: "),unsupported.toString());

        String product=product("001");
        // Staff (shop_admin) uploaded a draft first; the seeder runs as a different account and must not take over.
        modelService.upload(product,new ModelPayloads.Upload(uuid(),ModelPayloads.Source.SELF_MADE,null,null,null,false,"員工草稿"),
                new org.springframework.mock.web.MockMultipartFile("file",SandboxSeederV3Demo.modelFile()),actor);
        var seeder=new CustomUserDetails("other",jdbc.queryForObject("SELECT id FROM user WHERE username<>'shop_admin' ORDER BY id LIMIT 1",Integer.class),List.of());
        unsupported.clear();
        assertEquals(new SandboxSeederV3Demo.Models(0,false),demo.models(SandboxSeederV3Demo.modelFile(),seeder,unsupported));
        assertEquals(1,unsupported.size());assertTrue(unsupported.get(0).contains("不接手"),unsupported.toString());
        assertEquals(1,count("SELECT COUNT(*) FROM product_model_asset WHERE product_id=?",product));
        assertEquals("DRAFT",jdbc.queryForObject("SELECT status FROM product_model_asset WHERE product_id=?",String.class,product));
    }
}
