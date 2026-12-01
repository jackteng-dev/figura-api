package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.*;
import dev.jackteng.figura.controller.AiController;
import dev.jackteng.figura.utils.JwtAuthenticationFilter;
import org.junit.jupiter.api.Test;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.bind.annotation.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.*;

class AiContractTest {
    @Test void v42PermissionsStartAt416AndEveryAdminEndpointHasOneDistinctMatch() throws Exception {
        String sql;try(var in=getClass().getResourceAsStream("/db/demo-migration/V42__local_ai.sql")){assertNotNull(in);sql=new String(in.readAllBytes(),StandardCharsets.UTF_8);}
        var pattern=Pattern.compile("\\((\\d+),'[^']+','[^']+',NULL,1,'([^']+)','([^']+)',(NULL|'/admin/[a-z-]+'),'([^']+)'\\)");var entries=new ArrayList<String[]>();var m=pattern.matcher(sql);while(m.find())entries.add(new String[]{m.group(1),m.group(2),m.group(3),m.group(4),m.group(5)});assertEquals(4,entries.size());assertEquals("416",entries.get(0)[0]);assertEquals("419",entries.get(3)[0]);assertEquals("'/admin/ai'",entries.get(0)[3]);
        try(var in=getClass().getResourceAsStream("/db/demo-migration/V41__notification_center_and_oidc.sql")){assertNotNull(in);var previous=pattern.matcher(new String(in.readAllBytes(),StandardCharsets.UTF_8));int max=0;while(previous.find())max=Math.max(max,Integer.parseInt(previous.group(1)));assertEquals(max+1,Integer.parseInt(entries.get(0)[0]));}
        assertTrue(sql.contains("SELECT 1,id FROM permissions_backend WHERE id BETWEEN 416 AND 419"));assertTrue(sql.contains("SELECT 2,id FROM permissions_backend WHERE id IN (416,418)"));
        var matcher=new AntPathMatcher();Set<String> exercised=new HashSet<>();
        for(var method:AiController.class.getDeclaredMethods()){
            String verb;String[] paths;
            if(method.isAnnotationPresent(GetMapping.class)){verb="GET";paths=method.getAnnotation(GetMapping.class).value();}else if(method.isAnnotationPresent(PostMapping.class)){verb="POST";paths=method.getAnnotation(PostMapping.class).value();}else continue;
            for(String path:paths)if(path.startsWith("/admin/")){var matches=entries.stream().filter(p->p[2].equals(verb)&&matcher.match(p[1],"/api"+path)).toList();assertEquals(1,matches.size(),path);exercised.add(matches.get(0)[0]);}else assertTrue(JwtAuthenticationFilter.aiPublicRoute("/api"+path,verb),path);
        }assertEquals(4,exercised.size());for(var entry:entries)assertFalse(matcher.match(entry[1],entry[1]+"/extra"));
    }
    @Test void publicAllowlistHasExactVerbsAndNoAdminRoutes(){for(String prefix:List.of("/api","/api/mobile")){assertTrue(JwtAuthenticationFilter.aiPublicRoute(prefix+"/catalog/semantic-search","GET"));assertFalse(JwtAuthenticationFilter.aiPublicRoute(prefix+"/catalog/semantic-search","POST"));for(String path:List.of("/catalog/image-search","/support/ai/ask")){assertTrue(JwtAuthenticationFilter.aiPublicRoute(prefix+path,"POST"));assertFalse(JwtAuthenticationFilter.aiPublicRoute(prefix+path,"GET"));assertFalse(JwtAuthenticationFilter.aiPublicRoute(prefix+path+"/extra","POST"));}assertFalse(JwtAuthenticationFilter.aiPublicRoute(prefix+"/admin/ai/status","GET"));}}
    @Test void strictCommandsAndToStringNeverExposeQuestionsOrNotes(){var json=new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);for(var type:List.of(AiController.Ask.class,AiController.Draft.class,AiController.OpsQuestion.class))assertThrows(Exception.class,()->json.readValue("{\"actorId\":123}",type));assertFalse(new AiController.Ask("secret").toString().contains("secret"));assertFalse(new AiController.Draft("id",null,"secret").toString().contains("secret"));assertFalse(new AiController.OpsQuestion("id","secret").toString().contains("secret"));}
}
