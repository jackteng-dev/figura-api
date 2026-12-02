package dev.jackteng.figura;

import dev.jackteng.figura.service.ImportWorker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
@SpringBootTest(properties={"shop.imports.enabled=false","shop.imports.worker-enabled=false","shop.orders.expiry-delay-ms=600000"})
class ImportDisabledIntegrationTest extends FinanceIntegrationSupport {
    @Autowired ImportWorker worker;
    @Test void allImportWritesAre404ButReadsExportsAndReportsRemainAvailable() throws Exception {
        var a=admin();var response=mvc.perform(multipart("/figura/api/admin/imports").file(new MockMultipartFile("file","test.csv","text/csv","x\ny".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
            .header("Content-Length",2048).contextPath("/figura").servletPath("/api/admin/imports")
            .param("type","INVENTORY_ADJUST").param("requestId",uuid()).cookie(a.cookies().toArray(jakarta.servlet.http.Cookie[]::new)).header("X-XSRF-TOKEN",a.csrf())).andReturn();
        assertEquals(404,response.getResponse().getStatus());assertTrue(text(response).contains("匯入功能尚未啟用"));String id=uuid();
        ok(a,"POST","/admin/imports/"+id+"/confirm",Map.of("requestId",uuid(),"expectedVersion",1,"acknowledgeDuplicate",false),404);
        ok(a,"POST","/admin/imports/"+id+"/cancel",Map.of("requestId",uuid(),"expectedVersion",1),404);
        assertNull(worker.runOne());ok(a,"GET","/admin/imports",null,200);ok(a,"GET","/admin/exports/products.csv",null,200);
        ok(a,"GET","/admin/reports/refunds?from=2026-01-01T00:00:00Z&to=2026-01-02T00:00:00Z",null,200);
    }
}
