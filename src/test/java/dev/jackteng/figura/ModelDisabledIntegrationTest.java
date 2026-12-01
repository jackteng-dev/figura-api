package dev.jackteng.figura;

import dev.jackteng.figura.service.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.mock.web.MockMultipartFile;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

@EnabledIfEnvironmentVariable(named="SHOP_MYSQL_INTEGRATION",matches="true")
@SpringBootTest(properties={"shop.models.enabled=false","shop.models.write-enabled=false"})
class ModelDisabledIntegrationTest extends FinanceIntegrationSupport {
    @MockBean ImageObjectStore objects;
    @Autowired ModelCleanupService collector;
    @Test void disabledPublicAndWriteGatesLeaveImagesAndReadListAvailable()throws Exception{
        var a=admin();var f=fixture(a,0);String path="/admin/products/"+f.product()+"/models";String model=uuid();
        // A real ACTIVE row must stay hidden, not merely an unknown model id.
        jdbc.update("INSERT INTO product_model_asset(id,product_id,version_no,status,object_key,sha256,size_bytes,triangle_count,vertex_count,image_count,source_type,rights_confirmed_by,rights_confirmed_at,created_by) VALUES(?,?,1,'ACTIVE',?,?,100,1,3,1,'SELF_MADE',?,CURRENT_TIMESTAMP(6),?)",model,f.product(),"models/"+uuid()+".glb","0".repeat(64),Integer.parseInt(a.id()),Integer.parseInt(a.id()));
        assertTrue(data(ok(null,"GET","/catalog/products/"+f.product(),null,200)).path("model").isNull());assertTrue(data(ok(null,"GET","/mobile/catalog/products/"+f.product(),null,200)).path("model").isNull());ok(null,"GET","/catalog/products/"+f.product()+"/model/"+model,null,404);ok(a,"GET",path,null,200);
        var meta=Map.of("requestId",uuid(),"sourceType","SELF_MADE","aiGenerated",false);var request=multipart("/figura/api"+path).file(new MockMultipartFile("file","a.glb","model/gltf-binary",GlbFixtures.minimal())).file(new MockMultipartFile("meta","","application/json",json.writeValueAsBytes(meta))).header("Content-Length",GlbFixtures.minimal().length+json.writeValueAsBytes(meta).length+1024).contextPath("/figura").servletPath("/api"+path).cookie(a.cookies().toArray(jakarta.servlet.http.Cookie[]::new)).header("X-XSRF-TOKEN",a.csrf());assertEquals(404,mvc.perform(request).andReturn().getResponse().getStatus());
        ok(a,"POST",path+"/"+model+"/activate",Map.of("requestId",uuid(),"expectedVersion",1),404);ok(a,"POST",path+"/"+model+"/retire",Map.of("requestId",uuid(),"expectedVersion",1),404);ok(a,"PATCH",path+"/"+model,Map.of("requestId",uuid(),"expectedVersion",1,"sourceType","SELF_MADE","aiGenerated",false,"realScale",false,"arEnabled",false,"rightsConfirmed",false),404);ok(a,"DELETE",path+"/"+model,Map.of("requestId",uuid(),"expectedVersion",1),404);collector.run();verifyNoInteractions(objects);
    }
}
