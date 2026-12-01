package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.*;
import dev.jackteng.figura.controller.I18nController;
import dev.jackteng.figura.dto.*;
import dev.jackteng.figura.utils.JwtAuthenticationFilter;
import org.junit.jupiter.api.Test;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.bind.annotation.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.*;

class I18nContractTest {
    @Test void writesRejectUnknownFieldsAndOffPublicProjectionKeepsItsKeys()throws Exception {
        var json=new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        for(var type:List.of(I18nPayloads.ProductWrite.class,I18nPayloads.MasterWrite.class,I18nPayloads.RateWrite.class))assertThrows(Exception.class,()->json.readValue("{\"ownerId\":1}",type));
        var view=new CatalogPayloads.PublicView("id","title","brand","category","desc",List.of(),null,null,null,"REAL","SOLD_OUT",null,null,null,null,null);
        var tree=json.valueToTree(view);assertFalse(tree.has("contentLocale"));assertFalse(tree.has("translatedFields"));
        assertFalse(json.valueToTree(new CatalogPayloads.FacetValue("id","label",1)).has("contentLocale"));
    }
    @Test void staffRoutesHaveDistinctExactVerbGrantsAndReadOnlyRoleTwo()throws Exception {
        String sql;try(var in=getClass().getResourceAsStream("/db/demo-migration/V44__i18n_and_exchange_rates.sql")){assertNotNull(in);sql=new String(in.readAllBytes(),StandardCharsets.UTF_8);}
        var matcher=Pattern.compile("\\((\\d+),'[^']+','[^']+',NULL,1,'([^']+)','([^']+)',(NULL|'/admin/[a-z-]+'),'([^']+)'\\)").matcher(sql);var grants=new ArrayList<String[]>();while(matcher.find())grants.add(new String[]{matcher.group(1),matcher.group(2),matcher.group(3),matcher.group(5)});
        assertEquals(6,grants.size());assertEquals("426",grants.get(0)[0]);assertEquals(6,grants.stream().map(g->g[3]).distinct().count());
        var paths=new AntPathMatcher();var seen=new HashSet<String>();
        for(var method:I18nController.class.getDeclaredMethods()) {
            String[] routes;String verb;
            if(method.isAnnotationPresent(GetMapping.class)){routes=method.getAnnotation(GetMapping.class).value();verb="GET";}
            else if(method.isAnnotationPresent(PutMapping.class)){routes=method.getAnnotation(PutMapping.class).value();verb="PUT";}
            else if(method.isAnnotationPresent(PostMapping.class)){routes=method.getAnnotation(PostMapping.class).value();verb="POST";}else continue;
            for(String route:routes)if(route.startsWith("/admin/")) {
                String path="/api"+route.replace("{id}",UUID.randomUUID().toString()).replace("{locale}","en");var matching=grants.stream().filter(g->g[2].equals(verb)&&paths.match(g[1],path)).toList();assertEquals(1,matching.size(),path);seen.add(matching.get(0)[0]);
            }
        }
        assertEquals(6,seen.size());assertTrue(sql.contains("WHERE id IN (426,428,430)"));
        assertTrue(grants.stream().filter(g->Set.of("426","428","430").contains(g[0])).allMatch(g->g[2].equals("GET")));
    }
    @Test void mobilePublicAllowlistIncludesOnlyReadVariants() {
        for(String path:List.of("exchange-rates","facets","calendar","calendar.ics","home-sections","products/id/recommendations")) {
            assertTrue(JwtAuthenticationFilter.mobileCatalogRoute("/api/mobile/catalog/"+path,"GET"));assertFalse(JwtAuthenticationFilter.mobileCatalogRoute("/api/mobile/catalog/"+path,"POST"));
        }
    }
}
