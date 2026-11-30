package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.*;
import dev.jackteng.figura.controller.*;
import dev.jackteng.figura.dto.ReviewPayloads;
import dev.jackteng.figura.utils.JwtAuthenticationFilter;
import org.junit.jupiter.api.Test;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.bind.annotation.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.*;

class ReviewContractTest {
    @Test void everyWriteRejectsUnknownFieldsEvenWhenJacksonIsLenient() {
        var json=new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        for(var type:List.of(ReviewPayloads.Write.class,ReviewPayloads.Command.class,ReviewPayloads.Vote.class,ReviewPayloads.Report.class,ReviewPayloads.Moderate.class,ReviewPayloads.Reply.class,ReviewPayloads.Handle.class,ReviewPayloads.Personalization.class))
            assertThrows(com.fasterxml.jackson.core.JsonProcessingException.class,()->json.readValue("{\"customerId\":1}",type),type.getName());
    }
    @Test void allStaffRoutesHaveOneDistinctPermissionAndOnlyReadGrantsForStaff() throws Exception {
        String sql;try(var in=getClass().getResourceAsStream("/db/demo-migration/V40__calendar_reviews_recommendations.sql")){assertNotNull(in);sql=new String(in.readAllBytes(),StandardCharsets.UTF_8);}
        var permissions=new ArrayList<String[]>();var regex=Pattern.compile("\\((\\d+),'[^']+','[^']+',NULL,1,'([^']+)','([^']+)',(NULL|'/admin/[a-z-]+'),'([^']+)'\\)").matcher(sql);
        while(regex.find())permissions.add(new String[]{regex.group(1),regex.group(2),regex.group(3),regex.group(4),regex.group(5)});
        try(var in=getClass().getResourceAsStream("/db/demo-migration/V39__imports_exports_reports.sql")) {
            assertNotNull(in);var prior=regex.pattern().matcher(new String(in.readAllBytes(),StandardCharsets.UTF_8));int max=0;while(prior.find())max=Math.max(max,Integer.parseInt(prior.group(1)));
            assertEquals(max+1,Integer.parseInt(permissions.get(0)[0]));
        }
        assertEquals(7,permissions.size());assertEquals("407",permissions.get(0)[0]);var matcher=new AntPathMatcher();var exercised=new HashSet<String>();
        for(var method:ReviewController.class.getDeclaredMethods()) {
            String path,verb;
            if(method.isAnnotationPresent(GetMapping.class)){path=method.getAnnotation(GetMapping.class).value()[0];verb="GET";}
            else if(method.isAnnotationPresent(PostMapping.class)){path=method.getAnnotation(PostMapping.class).value()[0];verb="POST";}
            else if(method.isAnnotationPresent(PutMapping.class)){path=method.getAnnotation(PutMapping.class).value()[0];verb="PUT";}else continue;
            if(!path.startsWith("/admin/"))continue;
            String route="/api"+path.replace("{id}",UUID.randomUUID().toString()).replace("{report}",UUID.randomUUID().toString()).replace("{position}","0");
            var matches=permissions.stream().filter(p->p[2].equals(verb)&&matcher.match(p[1],route)).toList();assertEquals(1,matches.size(),verb+" "+route);exercised.add(matches.get(0)[0]);
        }
        assertEquals(7,exercised.size());assertEquals("'/admin/reviews'",permissions.get(0)[3]);
        assertTrue(sql.contains("WHERE id BETWEEN 407 AND 413"));assertTrue(sql.contains("WHERE id IN (407,410,412,413)"));
        for(var p:permissions)if(Set.of("407","410","412","413").contains(p[0]))assertEquals("GET",p[2]);
        assertEquals(0,permissions.stream().filter(p->p[2].equals("POST")&&matcher.match(p[1],"/api/admin/reviews/reports/moderation/handle")).count());
    }
    @Test void customerRoutesWorkThroughSharedCookieAndBearerAllowlist() {
        for(var controller:List.of(ReviewController.class,DiscoveryController.class))for(var method:controller.getDeclaredMethods()) {
            String[] paths;String verb;
            if(method.isAnnotationPresent(GetMapping.class)){paths=method.getAnnotation(GetMapping.class).value();verb="GET";}
            else if(method.isAnnotationPresent(PostMapping.class)){paths=method.getAnnotation(PostMapping.class).value();verb="POST";}
            else if(method.isAnnotationPresent(PutMapping.class)){paths=method.getAnnotation(PutMapping.class).value();verb="PUT";}
            else if(method.isAnnotationPresent(DeleteMapping.class)){paths=method.getAnnotation(DeleteMapping.class).value();verb="DELETE";}else continue;
            if(paths.length==0||!paths[0].startsWith("/customer/"))continue;assertEquals(2,paths.length);
            for(String path:paths){String normalized=path.replace("/mobile/customer/","/customer/").replaceAll("\\{[^}]+}","example");assertTrue(JwtAuthenticationFilter.customerRouteAllowed("/api"+normalized,verb),verb+" "+path);}
        }
        assertFalse(JwtAuthenticationFilter.customerRouteAllowed("/api/customer/reviews/x/moderation","POST"));
    }
}
