package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.*;
import dev.jackteng.figura.dto.StockPayloads;
import dev.jackteng.figura.controller.StockCommerceController;
import org.junit.jupiter.api.Test;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.bind.annotation.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.*;

class StockContractTest {
    @Test void allPayloadsRejectUnknownFieldsEvenWhenJacksonGloballyIgnoresThem() throws Exception {
        var json=new ObjectMapper().findAndRegisterModules().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        for(Class<?> type:StockPayloads.class.getDeclaredClasses())if(StockPayloads.Strict.class.isAssignableFrom(type)&&type.isRecord()) {
            assertThrows(com.fasterxml.jackson.core.JsonProcessingException.class,()->json.readValue("{\"unexpected\":1}",type),type.getSimpleName());
        }
        assertThrows(com.fasterxml.jackson.core.JsonProcessingException.class,()->json.readValue("{\"from\":{\"warehouseId\":\"a\",\"ownerId\":\"b\"}}",StockPayloads.Move.class));
    }
    @Test void everyP3RouteHasExactlyOnePermissionWithoutWildcardOverlaps() throws Exception {
        String sql;
        try(var in=getClass().getResourceAsStream("/db/demo-migration/V38__suppliers_purchasing_multi_warehouse.sql")) {assertNotNull(in);sql=new String(in.readAllBytes(),StandardCharsets.UTF_8);}
        var rows=new ArrayList<String[]>();var regex=Pattern.compile("\\((3[2-9][0-9]),'[^']+','[^']+',NULL,1,'([^']+)','([^']+)',(?:NULL|'/admin/[a-z-]+'),'([^']+)'\\)").matcher(sql);
        while(regex.find())rows.add(new String[]{regex.group(1),regex.group(2),regex.group(3),regex.group(4)});
        assertEquals(57,rows.size());var matcher=new AntPathMatcher();int mappings=0;
        for(var method:StockCommerceController.class.getDeclaredMethods()) {
            String verb=null,path=null;
            if(method.isAnnotationPresent(GetMapping.class)) {verb="GET";path=method.getAnnotation(GetMapping.class).value()[0];}
            if(method.isAnnotationPresent(PostMapping.class)) {verb="POST";path=method.getAnnotation(PostMapping.class).value()[0];}
            if(method.isAnnotationPresent(PutMapping.class)) {verb="PUT";path=method.getAnnotation(PutMapping.class).value()[0];}
            if(method.isAnnotationPresent(DeleteMapping.class)) {verb="DELETE";path=method.getAnnotation(DeleteMapping.class).value()[0];}
            if(verb==null)continue;mappings++;String route="/api"+path.replaceAll("\\{[^}]+}","example-id");String v=verb;
            assertEquals(1,rows.stream().filter(row->row[2].equals(v)&&matcher.match(row[1],route)).count(),v+" "+route);
        }
        assertEquals(rows.size(),mappings);
        // Every ordinary-staff write is exclusively counting; exports and all other grants are reads.
        var grant=Pattern.compile("WHERE id IN \\(([^)]+)\\)").matcher(sql);assertTrue(grant.find());
        var ids=Arrays.asList(grant.group(1).split(","));
        for(var row:rows)if(ids.contains(row[0])&&!row[2].equals("GET"))assertTrue(Set.of("stock.stocktakes.lines","stock.stocktakes.count").contains(row[3]));
    }
    @Test void paymentAllocationIsExactAndDeterministicWithoutFloatingPoint() {
        assertArrayEquals(new long[]{4,3,3},StockReportService.allocate(10,List.of(1L,1L,1L)));
        assertArrayEquals(new long[]{5,5},StockReportService.allocate(10,List.of(0L,0L)));
        var random=new Random(38);for(int i=0;i<500;i++) {
            long total=random.nextInt(100000000);var a=StockReportService.allocate(total,List.of((long)random.nextInt(100000),(long)random.nextInt(100000),(long)random.nextInt(100000)));
            assertEquals(total,Arrays.stream(a).sum());assertTrue(Arrays.stream(a).allMatch(n->n>=0));
        }
    }
    @Test void exportsGuardAllDangerousCellPrefixesAndQuoteEmbeddedDelimiters() {
        for(String input:List.of("=SUM(A1)","+1","-2","@cmd","  =cmd","\tcmd","\rcmd","\ncmd"))assertTrue(FinanceCsv.cell(input).startsWith("\"'"));
        assertEquals("\"a,\"\"b\"\"\"",FinanceCsv.cell("a,\"b\""));
    }
}
