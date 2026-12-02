package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.*;
import dev.jackteng.figura.controller.*;
import dev.jackteng.figura.dto.*;
import dev.jackteng.figura.utils.JwtAuthenticationFilter;
import org.junit.jupiter.api.Test;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.bind.annotation.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.*;

class NotificationOidcContractTest {
    @Test void strictCommandsRejectOwnerOrSecretOverridesEvenWithLenientJackson(){var json=new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);for(var type:List.of(NotificationCenterPayloads.Device.class,NotificationCenterPayloads.ReadAll.class,OidcPayloads.Start.class,OidcPayloads.Callback.class,OidcPayloads.Reauth.class,EngagementPayloads.PreferencesWrite.class,EngagementPayloads.ChannelPreference.class))assertThrows(Exception.class,()->json.readValue("{\"customerId\":\"forged\"}",type),type.getName());}
    @Test void v41StaffPermissionsAreDistinctReadOnlyAndStartAt414()throws Exception{
        String sql;try(var in=getClass().getResourceAsStream("/db/demo-migration/V41__notification_center_and_oidc.sql")){assertNotNull(in);sql=new String(in.readAllBytes(),StandardCharsets.UTF_8);}
        var regex=Pattern.compile("\\((\\d+),'[^']+','[^']+',NULL,1,'([^']+)','([^']+)',(NULL|'/admin/[a-z-]+'),'([^']+)'\\)");var permissions=new ArrayList<String[]>();var m=regex.matcher(sql);while(m.find())permissions.add(new String[]{m.group(1),m.group(2),m.group(3),m.group(4),m.group(5)});
        assertEquals(2,permissions.size());assertEquals("414",permissions.get(0)[0]);assertEquals("415",permissions.get(1)[0]);assertEquals("'/admin/push-deliveries'",permissions.get(0)[3]);
        try(var in=getClass().getResourceAsStream("/db/demo-migration/V40__calendar_reviews_recommendations.sql")){assertNotNull(in);var prior=regex.matcher(new String(in.readAllBytes(),StandardCharsets.UTF_8));int max=0;while(prior.find())max=Math.max(max,Integer.parseInt(prior.group(1)));assertEquals(max+1,Integer.parseInt(permissions.get(0)[0]));}
        var matcher=new AntPathMatcher();var exercised=new HashSet<String>();
        for(var c:List.of(NotificationCenterController.class,OidcController.class))for(var method:c.getDeclaredMethods())if(method.isAnnotationPresent(GetMapping.class)){
            String route=method.getAnnotation(GetMapping.class).value()[0];if(!route.startsWith("/admin/"))continue;route="/api"+route.replace("{customer}",UUID.randomUUID().toString());final String path=route;
            var matches=permissions.stream().filter(p->matcher.match(p[1],path)&&p[2].equals("GET")).toList();assertEquals(1,matches.size(),route);exercised.add(matches.get(0)[0]);
        }
        assertEquals(2,exercised.size());assertTrue(sql.contains("SELECT 1,id FROM permissions_backend WHERE id BETWEEN 414 AND 415"));assertTrue(sql.contains("SELECT 2,id FROM permissions_backend WHERE id BETWEEN 414 AND 415"));for(var p:permissions)assertEquals("GET",p[2]);
        assertFalse(matcher.match(permissions.get(1)[1],"/api/admin/customers/x/identities/secret"));
    }
    @Test void publicAuthRoutesDoNotExposeReauthOrIdentityWritesAndHaveExactVerbs(){
        for(String prefix:List.of("/api/customer","/api/mobile/customer")){
            assertTrue(JwtAuthenticationFilter.oidcPublicRoute(prefix+"/auth/oidc/providers","GET"));assertTrue(JwtAuthenticationFilter.oidcPublicRoute(prefix+"/auth/oidc/google/start","POST"));
            assertFalse(JwtAuthenticationFilter.oidcPublicRoute(prefix+"/auth/reauth","POST"));assertFalse(JwtAuthenticationFilter.oidcPublicRoute(prefix+"/identities/google","DELETE"));assertFalse(JwtAuthenticationFilter.oidcPublicRoute(prefix+"/auth/oidc/google/start/extra","POST"));
        }
        assertTrue(JwtAuthenticationFilter.oidcPublicRoute("/api/customer/auth/oidc/google/callback","GET"));assertFalse(JwtAuthenticationFilter.oidcPublicRoute("/api/customer/auth/oidc/google/callback","POST"));assertTrue(JwtAuthenticationFilter.oidcPublicRoute("/api/mobile/customer/auth/oidc/google/callback","POST"));assertFalse(JwtAuthenticationFilter.oidcPublicRoute("/api/mobile/customer/auth/oidc/google/callback","GET"));
    }
    @Test void allNewCustomerRoutesHaveCookieAndBearerAllowlistCoverage(){
        for(var c:List.of(NotificationCenterController.class,OidcController.class))for(var method:c.getDeclaredMethods()){
            String[] paths;String verb;
            if(method.isAnnotationPresent(GetMapping.class)){paths=method.getAnnotation(GetMapping.class).value();verb="GET";}
            else if(method.isAnnotationPresent(PostMapping.class)){paths=method.getAnnotation(PostMapping.class).value();verb="POST";}
            else if(method.isAnnotationPresent(DeleteMapping.class)){paths=method.getAnnotation(DeleteMapping.class).value();verb="DELETE";}else continue;
            for(String path:paths)if(path.startsWith("/customer/")||path.startsWith("/mobile/customer/")){String raw="/api"+path.replace("{id}","example").replace("{provider}","google");String normalized=raw.replace("/api/mobile/customer/","/api/customer/");assertTrue(JwtAuthenticationFilter.oidcPublicRoute(raw,verb)||JwtAuthenticationFilter.customerRouteAllowed(normalized,verb),verb+" "+path);}
        }
    }
}
