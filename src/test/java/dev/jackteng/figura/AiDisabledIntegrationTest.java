package dev.jackteng.figura;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import dev.jackteng.figura.service.*;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
@SpringBootTest
class AiDisabledIntegrationTest extends FinanceIntegrationSupport {
    @SpyBean OllamaAiProvider provider;
    @SpyBean AiIndexStore index;
    @org.springframework.beans.factory.annotation.Autowired AiIndexJob job;
    @org.junit.jupiter.api.AfterEach void cleanupLimits(){for(String kind:java.util.List.of("semantic","support","image"))redis.delete("shop:ai:rl:"+kind+":ip:"+PushDeviceCipher.hash("127.0.0.1"));reset(provider,index);}
    @Test void everythingDefaultsOffAndNeverCallsProviderOrIndexes()throws Exception{
        var a=admin();var s=data(ok(a,"GET","/admin/ai/status",null,200));for(String key:java.util.List.of("enabled","supportEnabled","imageSearchEnabled","indexWorkerEnabled"))assertFalse(s.path(key).asBoolean(true));assertEquals("",s.path("embedModel").asText());assertEquals("",s.path("chatModel").asText());assertFalse(s.has("baseUrl"));
        assertEquals("DISABLED",data(ok(null,"GET","/catalog/semantic-search?q=Shop",null,200)).path("fallbackReason").asText());var g=guest();assertFalse(data(ok(g,"POST","/support/ai/ask",Map.of("question","合成問題"),200)).path("answered").asBoolean());assertTrue(data(ok(g,"POST","/mobile/support/ai/ask",Map.of("question","合成問題"),200)).has("links"));
        ok(a,"POST","/admin/ai/product-drafts",Map.of("requestId",uuid(),"notes","合成事實"),503);ok(a,"POST","/admin/ai/ops-questions",Map.of("requestId",uuid(),"question","合成問題"),503);
        var response=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/figura/api/catalog/image-search").file(new org.springframework.mock.web.MockMultipartFile("file","x.png","image/png",new byte[]{0})).header("Content-Length",1024).contextPath("/figura").servletPath("/api/catalog/image-search").cookie(g.cookies().toArray(jakarta.servlet.http.Cookie[]::new)).header("X-XSRF-TOKEN",g.csrf())).andReturn();assertEquals(404,response.getResponse().getStatus());
        clearInvocations(provider,index);job.runOnce();verifyNoInteractions(provider,index);
    }
}
