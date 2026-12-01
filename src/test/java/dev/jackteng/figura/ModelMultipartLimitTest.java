package dev.jackteng.figura;

import dev.jackteng.figura.config.MultipartRequestLimitFilter;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;

class ModelMultipartLimitTest {
    private void check(String method,String uri,String length,String transfer,int status,boolean passed)throws Exception {
        var request=new MockHttpServletRequest(method,"/figura"+uri){
            @Override public jakarta.servlet.ServletInputStream getInputStream(){throw new AssertionError("Filter must not read multipart content");}
            @Override public String getParameter(String name){throw new AssertionError("Filter must not parse parameters");}
            @Override public java.util.Collection<jakarta.servlet.http.Part> getParts(){throw new AssertionError("Filter must not parse parts");}
        };
        request.setContextPath("/figura");request.setContentType("multipart/form-data; boundary=test");
        if(length!=null)request.addHeader("Content-Length",length);if(transfer!=null)request.addHeader("Transfer-Encoding",transfer);
        var response=new MockHttpServletResponse();var invoked=new AtomicBoolean();
        new MultipartRequestLimitFilter().doFilter(request,response,(req,res)->invoked.set(true));
        assertEquals(status,response.getStatus(),method+" "+uri);assertEquals(passed,invoked.get());
    }
    @Test void exactPostModelRouteAllows15MiBAndCapsAt16MiB()throws Exception {
        for(long length:new long[]{15L*1048576,16L*1048576})check("POST","/api/admin/products/p/models",""+length,null,200,true);
        check("POST","/api/admin/products/p/models",""+(16L*1048576+1),null,413,false);
    }
    @Test void allOtherMultipartPathsAndMethodsKeep6MiBCap()throws Exception {
        for(String path:new String[]{"/api/catalog/image-search","/api/mobile/catalog/image-search","/api/admin/products/p/models/","/api/admin/products/p/models/extra","/api/admin/products/p/images","/api/admin/products/p/models;extra"})
            check("POST",path,""+(7L*1048576),null,413,false);
        check("PUT","/api/admin/products/p/models",""+(7L*1048576),null,413,false);
        check("POST","/api/catalog/image-search",""+(6L*1048576),null,200,true);
    }
    @Test void unknownChunkedMalformedAndOverflowLengthsAreRejectedWithoutReading()throws Exception {
        for(String length:new String[]{null,"-1","abc","1,2"})check("POST","/api/admin/products/p/models",length,null,411,false);
        check("POST","/api/admin/products/p/models",null,"chunked",411,false);
        check("POST","/api/admin/products/p/models","1","chunked",411,false);
        check("POST","/api/admin/products/p/models","999999999999999999999999",null,413,false);
    }
}
