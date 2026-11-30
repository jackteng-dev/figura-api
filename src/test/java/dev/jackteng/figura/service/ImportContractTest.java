package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.*;
import dev.jackteng.figura.controller.ImportCommerceController;
import dev.jackteng.figura.dto.ImportPayloads;
import org.junit.jupiter.api.Test;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.bind.annotation.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.*;

class ImportContractTest {
    @Test void jsonCommandsRejectUnknownFieldsWithGloballyLenientJackson() {
        var json=new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        for(var type:List.of(ImportPayloads.Confirm.class,ImportPayloads.Cancel.class))assertThrows(com.fasterxml.jackson.core.JsonProcessingException.class,()->json.readValue("{\"ownerId\":1}",type));
    }
    @Test void everyConcreteP4RouteHasExactlyOnePermissionAndMenusAndStaffGrantsAreCorrect() throws Exception {
        String sql;try(var in=getClass().getResourceAsStream("/db/demo-migration/V39__imports_exports_reports.sql")){assertNotNull(in);sql=new String(in.readAllBytes(),StandardCharsets.UTF_8);}
        var permissions=new ArrayList<String[]>();var regex=Pattern.compile("\\((\\d+),'[^']+','[^']+',NULL,1,'([^']+)','([^']+)',(NULL|'/admin/[a-z-]+'),'([^']+)'\\)").matcher(sql);
        while(regex.find())permissions.add(new String[]{regex.group(1),regex.group(2),regex.group(3),regex.group(4),regex.group(5)});assertEquals(24,permissions.size());
        var matcher=new AntPathMatcher();var exercised=new HashSet<String>();
        for(var method:ImportCommerceController.class.getDeclaredMethods()) {
            String path,verb;
            if(method.isAnnotationPresent(GetMapping.class)){path=method.getAnnotation(GetMapping.class).value()[0];verb="GET";}
            else if(method.isAnnotationPresent(PostMapping.class)){path=method.getAnnotation(PostMapping.class).value()[0];verb="POST";}else continue;
            var expanded=new ArrayList<String>();
            List<String> variants=path.contains("{kind}")?CommerceExportService.KINDS:path.contains("{name}")?CommerceReportService.NAMES:path.contains("{type}")?List.of("INVENTORY_ADJUST","SKU_PRICE","SUPPLIER_ITEM","PROMOTION_CODE"):List.of("example-id");
            for(String v:variants)expanded.add("/api"+path.replace("{kind}",v).replace("{name}",v).replace("{type}",v).replaceAll("\\{id(?::[^}]+)?}",UUID.randomUUID().toString()));
            for(String route:expanded){var matches=permissions.stream().filter(p->p[2].equals(verb)&&matcher.match(p[1],route)).toList();assertEquals(1,matches.size(),verb+" "+route);exercised.add(matches.get(0)[0]);}
        }
        assertEquals(24,exercised.size());
        // Even unsupported template names cannot be authorized through the errors/rows permissions.
        var adversarial=permissions.stream().filter(p->p[2].equals("GET")&&matcher.match(p[1],"/api/admin/imports/templates/errors.csv")).toList();
        assertEquals(1,adversarial.size());assertEquals("imports.templates",adversarial.get(0)[4]);
        assertEquals(0,permissions.stream().filter(p->p[2].equals("GET")&&matcher.match(p[1],"/api/admin/imports/templates/rows")).count());
        assertEquals("'/admin/imports'",permissions.stream().filter(p->p[4].equals("imports.list")).findFirst().orElseThrow()[3]);
        assertEquals(1,permissions.stream().filter(p->p[3].equals("'/admin/business-reports'")).count());
        var grant=Pattern.compile("WHERE id IN \\(([^)]+)\\)").matcher(sql);assertTrue(grant.find());var ids=Set.of(grant.group(1).split(","));
        for(var p:permissions)if(ids.contains(p[0])){assertEquals("GET",p[2]);assertNotEquals("exports.orders",p[4]);}
        assertFalse(ids.contains("393"));assertEquals(20,ids.size());
    }
    @Test void csvGuardBomLimitAndExplicitExportProjectionsExcludePiiAndCosts() {
        for(String s:List.of("=SUM(A1)","+1","-2","@cmd","\tcmd","\rcmd","  =cmd"))assertTrue(FinanceCsv.cell(s).startsWith("\"'"));
        var csv=CommerceExportService.csv(List.of(Map.of("title","=1,\"x\"")),List.of("title"));assertTrue(csv.startsWith("\ufeff"));assertTrue(csv.contains("\"'=1,\"\"x\"\"\""));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->CommerceReportService.limit(Collections.nCopies(50001,"x")));
        for(String kind:CommerceExportService.KINDS)for(String h:CommerceExportService.headers(kind))assertFalse(h.matches(".*(recipient|phone|address|email|customer_id|unit_cost|actor).*"),h);
        var now=java.time.OffsetDateTime.now();assertThrows(org.springframework.web.server.ResponseStatusException.class,()->FinanceSupport.period(now,now.plusDays(367)));
    }
}
