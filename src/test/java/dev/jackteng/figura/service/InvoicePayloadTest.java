package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jackteng.figura.dto.FinancePayloads.*;
import dev.jackteng.figura.utils.JwtAuthenticationFilter;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.springframework.util.AntPathMatcher;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.*;

class InvoicePayloadTest {
    @Test void everyWriteRecordRejectsUnknownFields() throws Exception {
        ObjectMapper json=new ObjectMapper().findAndRegisterModules();
        for(Class<?> c:List.of(ReconCreate.class,Statement.class,VersionCommand.class,ReasonCommand.class,Profile.class,Issue.class,Allowance.class,BatchCreate.class,BatchStatus.class,ShipmentException.class))
            assertThrows(Exception.class,()->json.readValue("{\"unexpected\":true}",c),c.getSimpleName());
        try(var validation=Validation.buildDefaultValidatorFactory()) {
            var v=validation.getValidator();assertFalse(v.validate(new VersionCommand("invalid",0)).isEmpty());
            assertFalse(v.validate(new BatchCreate(UUID.randomUUID().toString(),List.of())).isEmpty());
            assertFalse(v.validate(new Allowance(UUID.randomUUID().toString(),1,-1L," ")).isEmpty());
        }
    }
    @Test void customerAllowlistIsExactAndMobileCanReuseIt() {
        assertEquals(Map.of("orderKind","STOCK","amountTwd",105),FinanceSupport.camel(Map.of("order_kind","STOCK","amount_twd",105)));
        assertTrue(JwtAuthenticationFilter.customerRouteAllowed("/api/customer/invoice-profile","GET"));
        assertTrue(JwtAuthenticationFilter.customerRouteAllowed("/api/customer/invoice-profile","PUT"));
        assertTrue(JwtAuthenticationFilter.customerRouteAllowed("/api/customer/invoices","GET"));
        assertFalse(JwtAuthenticationFilter.customerRouteAllowed("/api/customer/invoices","POST"));
        assertFalse(JwtAuthenticationFilter.customerRouteAllowed("/api/customer/invoices/other-owner","GET"));
    }
    @Test void permissionPatternsDoNotGrantOtherP9Endpoints() throws Exception {
        String sql=Files.readString(Path.of("src/main/resources/db/demo-migration/V37__finance_invoices_fulfillment_batches.sql"));
        var matcher=Pattern.compile("'(/api/admin/[^']+)','(GET|POST|PUT)'[^\\n]*?'([a-z][a-z.]+)'\\)").matcher(sql);
        record Permission(String path,String method,String code) {}
        var permissions=new ArrayList<Permission>();while(matcher.find())permissions.add(new Permission(matcher.group(1),matcher.group(2),matcher.group(3)));
        assertEquals(23,permissions.size());var ant=new AntPathMatcher();
        for(var endpoint:permissions) {
            String path=endpoint.path().replace("*",UUID.randomUUID().toString());
            var matching=permissions.stream().filter(p->p.method().equals(endpoint.method())&&ant.match(p.path(),path)).toList();
            assertEquals(List.of(endpoint),matching,path);
        }
    }
}
