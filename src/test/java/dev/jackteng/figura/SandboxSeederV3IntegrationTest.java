package dev.jackteng.figura;

import dev.jackteng.figura.config.SandboxSeederV3;
import dev.jackteng.figura.pojo.CustomUserDetails;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Commerce V3 P14: Seeder v3 additions (demo promotion + coupon, demo points, demo reference rates).
 * Uses the finance integration context (promotions and loyalty enabled). Cleans up only what this test created.
 */
@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
class SandboxSeederV3IntegrationTest extends FinanceIntegrationSupport {
    @Autowired SandboxSeederV3 v3;
    private final List<String> createdRates=new ArrayList<>();
    private Set<String> preexisting=Set.of();
    @BeforeEach void refuseSharedState(){
        // Never touch demo promotions this test did not create.
        preexisting=new HashSet<>(jdbc.queryForList("SELECT id FROM promotion WHERE name=?",String.class,"沙盒示範：全館 9 折（虛構）"));
        Assumptions.assumeTrue(preexisting.isEmpty(),"a demo promotion already exists in this database; skipping to avoid modifying it");
    }

    private CustomUserDetails adminActor(){
        int id=jdbc.queryForObject("SELECT id FROM user WHERE username='shop_admin'",Integer.class);
        return new CustomUserDetails("shop_admin",id,List.of());
    }
    @AfterEach void cleanup(){
        // Retire only promotions created during this test (exact ids), keeping their audit history.
        for(String id:jdbc.queryForList("SELECT id FROM promotion WHERE name=?",String.class,"沙盒示範：全館 9 折（虛構）")){
            if(preexisting.contains(id))continue;
            jdbc.update("UPDATE promotion SET status='ENDED',name=? WHERE id=?","沙盒示範（測試已結束 "+id.substring(0,8)+"）",id);
            jdbc.update("UPDATE promotion_code SET code=? WHERE promotion_id=? AND code='SANDBOX10'","T"+UUID.randomUUID().toString().replace("-","").substring(0,12).toUpperCase(),id);
        }
        for(String r:createdRates)jdbc.update("DELETE FROM exchange_rate WHERE request_id=?",r);
    }

    @Test void addsDemoDataOnceAndReportsItSeparately()throws Exception{
        var a=customer();var b=customer();
        boolean usdBefore=count("SELECT COUNT(*) FROM exchange_rate WHERE currency='USD'")>0,jpyBefore=count("SELECT COUNT(*) FROM exchange_rate WHERE currency='JPY'")>0;
        var first=v3.populate(adminActor(),List.of(a.id(),b.id()));
        if(!usdBefore)createdRates.addAll(jdbc.queryForList("SELECT request_id FROM exchange_rate WHERE currency='USD' AND note LIKE '沙盒示範匯率%'",String.class));
        if(!jpyBefore)createdRates.addAll(jdbc.queryForList("SELECT request_id FROM exchange_rate WHERE currency='JPY' AND note LIKE '沙盒示範匯率%'",String.class));
        // Accepted v3 baseline keys are unchanged; the closeout demo parts are off in this context and reported as skipped.
        assertEquals(List.of(1,1,2,2),List.of(first.promotions(),first.couponCodes(),first.loyaltyGrants(),first.exchangeRates()));
        assertTrue(first.skipped().stream().noneMatch(s->s.startsWith("promotions:")||s.startsWith("loyalty:")),first.skipped().toString());
        assertNull(first.translations());assertNull(first.riskRules());
        assertEquals("ACTIVE",jdbc.queryForObject("SELECT status FROM promotion WHERE name='沙盒示範：全館 9 折（虛構）'",String.class));
        assertEquals(500,count("SELECT COALESCE(SUM(delta),0) FROM loyalty_command WHERE customer_id=? AND reason LIKE '沙盒示範點數%'",a.id()));

        // Rerun: nothing duplicated, same baseline.
        var again=v3.populate(adminActor(),List.of(a.id(),b.id()));
        assertEquals(first,again);
        assertEquals(1,count("SELECT COUNT(*) FROM promotion WHERE name='沙盒示範：全館 9 折（虛構）'"));
        assertEquals(1,count("SELECT COUNT(*) FROM loyalty_command WHERE customer_id=? AND reason LIKE '沙盒示範點數%'",a.id()));

        // A demo promotion ended on purpose is never revived; this is reported, not an error.
        jdbc.update("UPDATE promotion SET status='ENDED' WHERE name='沙盒示範：全館 9 折（虛構）'");
        var ended=v3.populate(adminActor(),List.of(a.id(),b.id()));
        assertEquals(0,ended.promotions());assertTrue(ended.skipped().stream().anyMatch(s->s.startsWith("promotions:")));
    }
    @Test void refusesToTakeOverASameNamedPromotionItDidNotCreate()throws Exception{
        var c=customer();int other=jdbc.queryForObject("SELECT id FROM user WHERE username='shop_staff'",Integer.class);
        String foreign=UUID.randomUUID().toString();
        jdbc.update("INSERT INTO promotion(id,name,kind,trigger_mode,audience,scope,rules,targets,min_subtotal_twd,stackable,priority,starts_at,ends_at,created_by) "
            +"VALUES(?,?,'PERCENT_OFF','AUTO','ALL','ALL','{\"percent\":50}','{}',0,FALSE,100,CURRENT_TIMESTAMP(6),CURRENT_TIMESTAMP(6)+INTERVAL 1 DAY,?)",foreign,"沙盒示範：全館 9 折（虛構）",other);
        try{
            var e=assertThrows(IllegalStateException.class,()->v3.populate(adminActor(),List.of(c.id())));
            assertTrue(e.getMessage().contains("拒絕接手"));
            assertEquals("DRAFT",jdbc.queryForObject("SELECT status FROM promotion WHERE id=?",String.class,foreign),"the foreign promotion is not activated");
        }finally{jdbc.update("UPDATE promotion SET status='ENDED',name=? WHERE id=?","外部測試活動 "+foreign.substring(0,8),foreign);}
    }
}
