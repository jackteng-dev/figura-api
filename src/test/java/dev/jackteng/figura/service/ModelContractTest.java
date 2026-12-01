package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.*;
import dev.jackteng.figura.config.MultipartMemoryConfig;
import dev.jackteng.figura.controller.ProductModelController;
import dev.jackteng.figura.dto.ModelPayloads;
import dev.jackteng.figura.utils.JwtAuthenticationFilter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.web.servlet.MultipartProperties;
import org.springframework.util.AntPathMatcher;
import org.springframework.util.unit.DataSize;
import org.springframework.web.bind.annotation.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.*;

class ModelContractTest {
    private String migration(String name)throws Exception {try(var in=getClass().getResourceAsStream("/db/demo-migration/"+name)){assertNotNull(in);return new String(in.readAllBytes(),StandardCharsets.UTF_8);}}
    @Test void permissionsStartAfterV42AndEveryAdminEndpointHasOneDistinctVerbAndPattern()throws Exception {
        String sql=migration("V43__product_3d_models.sql");
        var pattern=Pattern.compile("\\((\\d+),'[^']+','[^']+',NULL,1,'([^']+)','([^']+)',(NULL|'/admin/products'),'([^']+)'\\)");
        var entries=new ArrayList<String[]>();var m=pattern.matcher(sql);while(m.find())entries.add(new String[]{m.group(1),m.group(2),m.group(3),m.group(4),m.group(5)});
        assertEquals(6,entries.size());assertEquals("420",entries.get(0)[0]);assertEquals("425",entries.get(5)[0]);
        var previous=Pattern.compile("\\((\\d+),'").matcher(migration("V42__local_ai.sql"));int max=0;while(previous.find())max=Math.max(max,Integer.parseInt(previous.group(1)));assertEquals(max+1,Integer.parseInt(entries.get(0)[0]));
        assertTrue(sql.contains("SELECT 1,id FROM permissions_backend WHERE id BETWEEN 420 AND 425"));assertTrue(sql.contains("SELECT 2,id FROM permissions_backend WHERE id=420"));
        assertEquals(Set.of("models.read","models.write","models.write.patch","models.write.delete","models.activate","models.activate.retire"),new HashSet<>(entries.stream().map(e->e[4]).toList()));
        var matcher=new AntPathMatcher();Set<String> seen=new HashSet<>();
        for(var method:ProductModelController.class.getDeclaredMethods()){
            String verb;String[] paths;
            if(method.isAnnotationPresent(GetMapping.class)){verb="GET";paths=method.getAnnotation(GetMapping.class).value();}
            else if(method.isAnnotationPresent(PostMapping.class)){verb="POST";paths=method.getAnnotation(PostMapping.class).value();}
            else if(method.isAnnotationPresent(PatchMapping.class)){verb="PATCH";paths=method.getAnnotation(PatchMapping.class).value();}
            else if(method.isAnnotationPresent(DeleteMapping.class)){verb="DELETE";paths=method.getAnnotation(DeleteMapping.class).value();}else continue;
            for(String path:paths)if(path.startsWith("/admin/")){
                var matches=entries.stream().filter(e->e[2].equals(verb)&&matcher.match(e[1],"/api"+path)).toList();assertEquals(1,matches.size(),verb+" "+path);seen.add(matches.get(0)[0]);
            }else assertTrue(JwtAuthenticationFilter.modelPublicRoute("/api"+path,verb));
        }
        assertEquals(6,seen.size());for(var e:entries){assertFalse(matcher.match(e[1],e[1]+"/extra"));assertEquals("NULL",e[3]);}
        assertTrue(sql.contains("GENERATED ALWAYS AS"));assertTrue(sql.contains("UNIQUE(active_product_id)"));
    }
    @Test void publicMatchersAllowOnlyExactGetPaths() {
        for(String prefix:List.of("/api","/api/mobile")){
            String path=prefix+"/catalog/products/p/model/m";assertTrue(JwtAuthenticationFilter.modelPublicRoute(path,"GET"));
            assertTrue(JwtAuthenticationFilter.modelPublicRoute(path,"HEAD"));
            for(String verb:List.of("POST","PATCH","DELETE","PUT"))assertFalse(JwtAuthenticationFilter.modelPublicRoute(path,verb));
            for(String path2:List.of(path+"/extra",prefix+"/admin/products/p/models",prefix+"/catalog/products/p/model"))assertFalse(JwtAuthenticationFilter.modelPublicRoute(path2,"GET"));
        }
        assertTrue(JwtAuthenticationFilter.mobileCatalogRoute("/api/mobile/catalog/products","GET"));assertTrue(JwtAuthenticationFilter.mobileCatalogRoute("/api/mobile/catalog/products/p","GET"));
        assertFalse(JwtAuthenticationFilter.mobileCatalogRoute("/api/mobile/catalog/products/p/models","GET"));assertFalse(JwtAuthenticationFilter.mobileCatalogRoute("/api/mobile/catalog/products","POST"));
    }
    @Test void multipartStaysInMemoryAt15MiBAndPreservesLargerConfiguredLimits() {
        var p=new MultipartProperties();p.setMaxFileSize(DataSize.ofMegabytes(5));p.setMaxRequestSize(DataSize.ofMegabytes(6));
        var config=new MultipartMemoryConfig().multipartConfigElement(p);assertEquals(15728640,config.getMaxFileSize());assertEquals(16777216,config.getMaxRequestSize());assertTrue(config.getFileSizeThreshold()>=config.getMaxRequestSize());
        assertEquals(DataSize.ofMegabytes(5),p.getMaxFileSize());assertEquals(DataSize.ofMegabytes(6),p.getMaxRequestSize());
        p.setMaxRequestSize(DataSize.ofMegabytes(22));p.setFileSizeThreshold(DataSize.ofBytes(0));
        assertEquals(22*1048576,new MultipartMemoryConfig().multipartConfigElement(p).getFileSizeThreshold());
        p.setMaxFileSize(DataSize.ofMegabytes(20));p.setMaxRequestSize(DataSize.ofMegabytes(22));p.setFileSizeThreshold(DataSize.ofMegabytes(24));
        config=new MultipartMemoryConfig().multipartConfigElement(p);assertEquals(20*1048576,config.getMaxFileSize());assertEquals(22*1048576,config.getMaxRequestSize());assertEquals(24*1048576,config.getFileSizeThreshold());
        p.setMaxRequestSize(DataSize.ofBytes(-1));assertThrows(IllegalArgumentException.class,()->new MultipartMemoryConfig().multipartConfigElement(p));
    }
    @Test void unknownCommandFieldsCannotSupplyActorOrObjectKey() {
        var json=new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        for(var type:List.of(ModelPayloads.Upload.class,ModelPayloads.Patch.class,ModelPayloads.Command.class))for(String field:List.of("actorId","objectKey","status","rightsConfirmedBy"))assertThrows(Exception.class,()->json.readValue("{\""+field+"\":123}",type));
    }
}
