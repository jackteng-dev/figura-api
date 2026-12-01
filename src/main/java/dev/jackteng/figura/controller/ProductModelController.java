package dev.jackteng.figura.controller;

import dev.jackteng.figura.dto.ModelPayloads.*;
import dev.jackteng.figura.pojo.*;
import dev.jackteng.figura.service.ProductModelService;
import jakarta.validation.Valid;
import jakarta.servlet.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.*;
import java.util.*;

@RestController
public class ProductModelController {
    private final ProductModelService models;
    private final java.util.concurrent.Semaphore downloads=new java.util.concurrent.Semaphore(4);
    public ProductModelController(ProductModelService models){this.models=models;}
    @GetMapping("/admin/products/{productId}/models") public Result<?> list(@PathVariable String productId,@AuthenticationPrincipal CustomUserDetails actor){return Result.success(models.list(productId,actor));}
    @PostMapping(value="/admin/products/{productId}/models",consumes="multipart/form-data")
    public Result<?> upload(@PathVariable String productId,@RequestPart("file") MultipartFile file,@Valid @RequestPart("meta") Upload meta,@AuthenticationPrincipal CustomUserDetails actor,HttpServletRequest request)throws Exception{
        var multipart=org.springframework.web.util.WebUtils.getNativeRequest(request,org.springframework.web.multipart.MultipartHttpServletRequest.class);
        if(multipart==null||request.getParameterMap().entrySet().stream().anyMatch(e->!e.getKey().equals("meta")||e.getValue().length!=1)
            ||multipart.getFiles("file").size()!=1||multipart.getFiles("meta").size()>1
            ||(request.getParameter("meta")!=null&&!multipart.getFiles("meta").isEmpty())
            ||multipart.getMultiFileMap().keySet().stream().anyMatch(k->!Set.of("file","meta").contains(k)))throw invalidParts();
        var parts=request.getParts();
        if(parts.stream().anyMatch(p->!Set.of("file","meta").contains(p.getName()))
            ||parts.stream().filter(p->p.getName().equals("meta")).count()>1)throw invalidParts();
        return Result.success(models.upload(productId,meta,file,actor));
    }
    private static org.springframework.web.server.ResponseStatusException invalidParts(){return new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST,"只接受一個模型檔案與 meta JSON");}
    @PatchMapping("/admin/products/{productId}/models/{id}") public Result<?> patch(@PathVariable String productId,@PathVariable String id,@Valid @RequestBody Patch input,@AuthenticationPrincipal CustomUserDetails actor){return Result.success(models.patch(productId,id,input,actor));}
    @PostMapping("/admin/products/{productId}/models/{id}/activate") public Result<?> activate(@PathVariable String productId,@PathVariable String id,@Valid @RequestBody Command input,@AuthenticationPrincipal CustomUserDetails actor){return Result.success(models.command(productId,id,"ACTIVATE",input,actor));}
    @PostMapping("/admin/products/{productId}/models/{id}/retire") public Result<?> retire(@PathVariable String productId,@PathVariable String id,@Valid @RequestBody Command input,@AuthenticationPrincipal CustomUserDetails actor){return Result.success(models.command(productId,id,"RETIRE",input,actor));}
    @DeleteMapping("/admin/products/{productId}/models/{id}") public Result<?> delete(@PathVariable String productId,@PathVariable String id,@Valid @RequestBody Command input,@AuthenticationPrincipal CustomUserDetails actor){return Result.success(models.command(productId,id,"DELETE",input,actor));}
    /** Public, credential-free GLB read: any origin may fetch it (native model_viewer_plus serves from a loopback origin). No cookies are accepted or exposed. */
    @CrossOrigin(origins="*",methods=RequestMethod.GET,allowCredentials="false",allowedHeaders={"Range","If-None-Match","If-Range"},exposedHeaders={"Content-Range","Accept-Ranges","ETag","Content-Length"},maxAge=86400)
    @GetMapping({"/catalog/products/{productId}/model/{id}","/mobile/catalog/products/{productId}/model/{id}"})
    public void content(@PathVariable String productId,@PathVariable String id,HttpServletRequest request,HttpServletResponse response)throws java.io.IOException{
        var asset=models.published(productId,id);String etag='"'+asset.sha256()+'"';
        response.setHeader("ETag",etag);response.setHeader("Accept-Ranges","bytes");
        response.setHeader("X-Content-Type-Options","nosniff");response.setHeader("Content-Disposition","inline");
        String match=request.getHeader("If-None-Match");if(match!=null&&Arrays.stream(match.split(",")).map(String::trim).anyMatch(s->s.equals("*")||s.equals(etag)||s.equals("W/"+etag))){response.setHeader("Cache-Control","public, max-age=86400");response.setStatus(304);return;}
        long length=asset.view().sizeBytes(),start=0,end=length-1;String range=request.getHeader("Range"),ifRange=request.getHeader("If-Range");
        if(range!=null&&(ifRange==null||ifRange.equals(etag))){try{var ranges=HttpRange.parseRanges(range);if(ranges.size()!=1)throw new IllegalArgumentException();start=ranges.get(0).getRangeStart(length);end=ranges.get(0).getRangeEnd(length);if(start>=length||end<start)throw new IllegalArgumentException();response.setStatus(206);response.setHeader("Content-Range","bytes "+start+"-"+end+"/"+length);}catch(IllegalArgumentException e){response.setStatus(416);response.setHeader("Content-Range","bytes */"+length);return;}}
        if("HEAD".equals(request.getMethod())){response.setContentType("model/gltf-binary");response.setContentLengthLong(end-start+1);response.setHeader("Cache-Control","public, max-age=86400");return;}
        if(!downloads.tryAcquire()){response.setStatus(503);response.setHeader("Retry-After","1");response.setHeader("Cache-Control","no-store");response.setContentType("text/plain;charset=UTF-8");response.getWriter().write("服務忙碌，請稍後再試");return;}
        try{response.setHeader("Cache-Control","public, max-age=86400");response.setContentType("model/gltf-binary");response.setContentLengthLong(end-start+1);models.content(asset,start,end,response.getOutputStream());}
        catch(java.io.IOException|RuntimeException e){if(!response.isCommitted()){response.reset();response.setHeader("Cache-Control","no-store");}throw e;}
        finally{downloads.release();}
    }
}
