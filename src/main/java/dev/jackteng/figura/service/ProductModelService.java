package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.ModelPayloads.*;
import dev.jackteng.figura.mapper.*;
import dev.jackteng.figura.pojo.CustomUserDetails;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.multipart.MultipartFile;
import java.util.*;
import java.net.URI;

@Service
public class ProductModelService {
    public static final String NOTICE="3D 模型僅供參考，實際商品以實物為準";
    public static final String AI_NOTICE="此 3D 模型由 AI 生成，為示意用途，不代表實際商品結構或細節";
    private final ProductModelStore models;private final CatalogMapper products;private final CatalogMasterService masters;
    private final FulfillmentMapper staff;private final ImageObjectStore objects;private final GlbValidator glb;
    private final ModelCleanupService cleanup;private final TransactionTemplate tx;private final jakarta.validation.Validator validation;
    private final boolean enabled,writeEnabled;private final long maxBytes;
    public ProductModelService(ProductModelStore models,CatalogMapper products,CatalogMasterService masters,FulfillmentMapper staff,
        ImageObjectStore objects,GlbValidator glb,ModelCleanupService cleanup,PlatformTransactionManager manager,jakarta.validation.Validator validation,
        @Value("${shop.models.enabled:false}") boolean enabled,@Value("${shop.models.write-enabled:false}") boolean writeEnabled,
        @Value("${shop.models.max-bytes:15728640}") long maxBytes){
        this.models=models;this.products=products;this.masters=masters;this.staff=staff;this.objects=objects;this.glb=glb;this.cleanup=cleanup;this.validation=validation;
        this.enabled=enabled;this.writeEnabled=writeEnabled;this.maxBytes=maxBytes;
        if(maxBytes<1||maxBytes>Integer.MAX_VALUE-1)throw new IllegalArgumentException("Invalid model byte limit");
        tx=new TransactionTemplate(manager);tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }
    private static ResponseStatusException fail(int status,String text){return new ResponseStatusException(HttpStatus.valueOf(status),text);}
    private static void id(String id){try{if(!UUID.fromString(id).toString().equals(id))throw new IllegalArgumentException();}catch(RuntimeException e){throw fail(400,"模型操作編號不正確");}}
    private <T> T valid(T value){if(value==null||!validation.validate(value).isEmpty())throw fail(400,"模型欄位不正確");return value;}
    private static String trim(String s){return s==null||s.isBlank()?null:s.trim();}
    private static void metadata(Source source,String license,String url,String attribution,boolean ai,boolean real,boolean ar){
        if(source==null||(source!=Source.SELF_MADE&&license==null)||((source==Source.OFFICIAL||source==Source.LICENSED)&&attribution==null))throw fail(400,"請填寫模型來源與授權");
        if(source==Source.AI_GENERATED&&!ai)throw fail(400,"AI 生成模型必須標示");
        if(ar&&!real)throw fail(400,"AR 需先核對模型公尺比例");
        if(url!=null){try{URI uri=URI.create(url);if(!Set.of("https","http").contains(uri.getScheme())||uri.getHost()==null||uri.getUserInfo()!=null)throw new IllegalArgumentException();}catch(RuntimeException e){throw fail(400,"授權網址不正確");}}
    }
    private String authorize(CustomUserDetails actor,String... codes){
        if(actor==null)throw fail(401,"員工登入狀態無效");String name=staff.lockActor(actor.getId());if(name==null)throw fail(401,"員工登入狀態無效");
        for(String code:codes)if(staff.lockPermission(actor.getId(),code).isEmpty())throw fail(403,"沒有模型操作權限");return name;
    }
    private void writable(){if(!writeEnabled)throw fail(404,"模型寫入未啟用");}
    private static String fingerprint(Object... parts){try{return ImageDecoder.sha(new ObjectMapper().writeValueAsBytes(parts));}catch(Exception e){throw new IllegalStateException(e);}}
    @Transactional
    public List<View> list(String product,CustomUserDetails actor){id(product);authorize(actor,"models.read");if(products.find(product)==null)throw fail(404,"找不到商品");return models.list(product,false).stream().map(ProductModelStore.Asset::view).toList();}
    public Applied upload(String product,Upload input,MultipartFile file,CustomUserDetails actor){
        writable();id(product);valid(input);id(input.requestId());
        var meta=new Upload(input.requestId(),input.sourceType(),trim(input.licenseName()),trim(input.licenseUrl()),trim(input.attribution()),input.aiGenerated(),trim(input.note()));
        metadata(meta.sourceType(),meta.licenseName(),meta.licenseUrl(),meta.attribution(),meta.aiGenerated(),false,false);
        if(file==null||file.isEmpty()||file.getSize()>maxBytes)throw fail(400,"模型檔案超過大小限制");byte[] bytes;
        try(var in=file.getInputStream()){bytes=in.readNBytes((int)maxBytes+1);}catch(java.io.IOException e){throw fail(400,"無法讀取模型檔案");}
        var counts=glb.validate(bytes,maxBytes);String sha=ImageDecoder.sha(bytes),fp=fingerprint("UPLOAD",product,sha,meta);
        return mutate(()->tx.execute(s->{String name=authorize(actor,"models.write");masters.lock();if(products.lock(product)==null)throw fail(404,"找不到商品");var rows=models.list(product,true);
            var prior=replay(meta.requestId(),product,null,"UPLOAD",fp,actor);if(prior!=null)return prior;
            if(rows.stream().filter(a->!a.view().status().equals("DELETED")).count()>=10)throw fail(409,"每件商品最多十個模型版本");
            int no=rows.stream().mapToInt(a->a.view().versionNo()).max().orElse(0)+1;
            String model=UUID.randomUUID().toString(),key="models/"+UUID.randomUUID()+".glb";
            cleanup.reserve(key);if(models.lockQueue(key)==null)throw fail(409,"模型上傳保留已逾時，請重試");
            try{objects.put(key,bytes,"model/gltf-binary");}catch(RuntimeException e){throw fail(503,"模型儲存暫時無法使用，請重試同一操作");}
            models.insert(model,product,no,key,sha,bytes.length,counts,meta,actor.getId());models.unqueue(key);
            models.append(new Event(meta.requestId(),actor.getId(),name,product,model,"UPLOAD",0,1,fp,meta.note(),null,null,null,null));return applied(meta.requestId(),false);
        }));
    }
    public Applied patch(String product,String model,Patch input,CustomUserDetails actor){
        writable();valid(input);id(input.requestId());var meta=new Patch(input.requestId(),input.expectedVersion(),input.sourceType(),trim(input.licenseName()),trim(input.licenseUrl()),trim(input.attribution()),input.aiGenerated(),input.realScale(),input.arEnabled(),input.rightsConfirmed(),trim(input.note()));
        metadata(meta.sourceType(),meta.licenseName(),meta.licenseUrl(),meta.attribution(),meta.aiGenerated(),meta.realScale(),meta.arEnabled());
        return change(product,model,meta.requestId(),meta.expectedVersion(),"PATCH",fingerprint("PATCH",product,model,meta),meta,actor);
    }
    public Applied command(String product,String model,String action,Command input,CustomUserDetails actor){
        writable();valid(input);id(input.requestId());if(!Set.of("ACTIVATE","RETIRE","DELETE").contains(action))throw fail(400,"模型操作不正確");
        return change(product,model,input.requestId(),input.expectedVersion(),action,fingerprint(action,product,model,input),null,actor);
    }
    private Applied change(String product,String model,String request,int version,String action,String fp,Patch patch,CustomUserDetails actor){
        id(product);id(model);
        return mutate(()->tx.execute(s->{
            var codes=new ArrayList<String>();codes.add(action.equals("PATCH")||action.equals("DELETE")?"models.write":"models.activate");
            if(action.equals("PATCH"))codes.add("models.write.patch");if(action.equals("DELETE"))codes.add("models.write.delete");if(action.equals("RETIRE"))codes.add("models.activate.retire");if(patch!=null&&patch.rightsConfirmed())codes.add("models.activate");
            String name=authorize(actor,codes.toArray(String[]::new));masters.lock();if(products.lock(product)==null)throw fail(404,"找不到商品");var rows=models.list(product,true);
            var prior=replay(request,product,model,action,fp,actor);if(prior!=null)return prior;
            var asset=rows.stream().filter(a->a.view().id().equals(model)).findFirst().orElseThrow(()->fail(404,"找不到模型"));var current=asset.view();
            if(current.version()!=version)throw fail(409,"模型已被修改，請重新核對");if(current.status().equals("DELETED"))throw fail(409,"模型已刪除");
            View retired=null;
            if(action.equals("PATCH")){if(!current.status().equals("DRAFT"))throw fail(409,"只能修改草稿模型");if(models.patch(model,patch,actor.getId())!=1)throw fail(409,"模型已被修改");}
            else if(action.equals("ACTIVATE")){
                if(!Set.of("DRAFT","RETIRED").contains(current.status()))throw fail(409,"模型已啟用");
                if(current.rightsConfirmedBy()==null)throw fail(409,"啟用前須確認有權公開模型");
                metadata(current.sourceType(),current.licenseName(),current.licenseUrl(),current.attribution(),current.aiGenerated(),current.realScale(),current.arEnabled());
                retired=rows.stream().map(ProductModelStore.Asset::view).filter(a->a.status().equals("ACTIVE")).findFirst().orElse(null);
                if(retired!=null&&models.state(retired,"RETIRED")!=1)throw fail(409,"模型已被修改");
                if(models.state(current,"ACTIVE")!=1)throw fail(409,"模型已被修改");
            }else{
                if(action.equals("RETIRE")&&!Set.of("ACTIVE","DRAFT").contains(current.status()))throw fail(409,"模型已退役");
                if(action.equals("DELETE")&&!Set.of("DRAFT","RETIRED").contains(current.status()))throw fail(409,"啟用中的模型不可刪除");
                if(models.state(current,action.equals("DELETE")?"DELETED":"RETIRED")!=1)throw fail(409,"模型已被修改");
                if(action.equals("DELETE"))models.queue(asset.objectKey());
            }
            models.append(new Event(request,actor.getId(),name,product,model,action,version,version+1,fp,patch==null?null:patch.note(),retired==null?null:retired.id(),retired==null?null:retired.version(),retired==null?null:retired.version()+1,null));return applied(request,false);
        }));
    }
    private Applied mutate(java.util.function.Supplier<Applied> change){try{return change.get();}catch(DuplicateKeyException e){throw fail(409,"模型操作編號或版本已被使用，請重新核對");}}
    private Applied replay(String request,String product,String model,String action,String fp,CustomUserDetails actor){
        var e=models.request(request);if(e==null)return null;
        if(e.actorId()!=actor.getId()||!e.productId().equals(product)||(model!=null&&!e.modelId().equals(model))||!e.action().equals(action)||!e.fingerprint().equals(fp))throw fail(409,"模型操作編號已用於不同內容");return applied(request,true);
    }
    private Applied applied(String request,boolean replayed){var event=models.request(request);return new Applied(event,models.find(event.modelId()).view(),replayed);}
    @Transactional(readOnly=true)
    public PublicModel publicModel(String product){if(!enabled)return null;var a=models.active(product);if(a==null)return null;var v=a.view();return new PublicModel(v.id(),"/api/catalog/products/"+product+"/model/"+v.id(),v.sizeBytes(),v.aiGenerated(),v.sourceType(),v.attribution(),v.licenseName(),v.licenseUrl(),v.arEnabled(),v.aiGenerated()?List.of(NOTICE,AI_NOTICE):List.of(NOTICE));}
    @Transactional(readOnly=true)
    public ProductModelStore.Asset published(String product,String model){if(!enabled)throw fail(404,"找不到模型");id(product);id(model);var a=models.active(product);if(a==null||!a.view().id().equals(model))throw fail(404,"找不到模型");return a;}
    public void content(ProductModelStore.Asset asset,long start,long end,java.io.OutputStream output)throws java.io.IOException {
        if(start<0||end<start||end>=asset.view().sizeBytes())throw new IllegalArgumentException("Invalid model range");
        try(var input=objects.getRange(asset.objectKey(),start,end)) {
            byte[] buffer=new byte[8192];long remaining=end-start+1;
            while(remaining>0){int n=input.read(buffer,0,(int)Math.min(buffer.length,remaining));if(n<0)throw new java.io.EOFException("Incomplete model range");output.write(buffer,0,n);remaining-=n;}
        }catch(RuntimeException e){throw fail(503,"模型暫時無法載入");}
    }
}
