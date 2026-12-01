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
    private String renamedTo;

    private CustomUserDetails adminActor(){
        int id=jdbc.queryForObject("SELECT id FROM user WHERE username='shop_admin'",Integer.class);
        return new CustomUserDetails("shop_admin",id,List.of());
    }
    @AfterEach void cleanup(){
        // Retire the demo promotion created here so other tests (and reruns) start clean; keep its audit history.
        renamedTo="沙盒示範（測試已結束 "+UUID.randomUUID().toString().substring(0,8)+"）";
        for(String id:jdbc.queryForList("SELECT id FROM promotion WHERE name=?",String.class,"沙盒示範：全館 9 折（虛構）")){
            jdbc.update("UPDATE promotion SET status='ENDED',name=? WHERE id=?",renamedTo,id);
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
        assertEquals(new SandboxSeederV3.Baseline(1,1,2,2,List.of()),first);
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
}
