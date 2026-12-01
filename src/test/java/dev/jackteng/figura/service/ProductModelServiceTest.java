package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.ModelPayloads.*;
import dev.jackteng.figura.mapper.*;
import dev.jackteng.figura.pojo.*;
import org.junit.jupiter.api.*;
import org.springframework.transaction.*;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;
import jakarta.validation.Validation;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ProductModelServiceTest {
    final ProductModelStore store=mock(ProductModelStore.class);final CatalogMapper products=mock(CatalogMapper.class);
    final CatalogMasterService masters=mock(CatalogMasterService.class);final FulfillmentMapper auth=mock(FulfillmentMapper.class);
    final ImageObjectStore objects=mock(ImageObjectStore.class);final ModelCleanupService cleanup=mock(ModelCleanupService.class);
    final PlatformTransactionManager tx=mock(PlatformTransactionManager.class);
    final CustomUserDetails actor=new CustomUserDetails("untrusted-name",1,List.of());
    final String product=UUID.randomUUID().toString(),model=UUID.randomUUID().toString();
    static jakarta.validation.ValidatorFactory factory;
    ProductModelService service;
    @BeforeAll static void validation(){factory=Validation.buildDefaultValidatorFactory();}
    @AfterAll static void close(){factory.close();}
    ProductModelService service(boolean enabled,boolean write){return new ProductModelService(store,products,masters,auth,objects,new GlbValidator(new ImageDecoder()),cleanup,tx,factory.getValidator(),enabled,write,15728640);}
    @BeforeEach void setup(){when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());when(auth.lockActor(1)).thenReturn("database-actor");when(auth.lockPermission(eq(1),anyString())).thenReturn(List.of(420));when(products.lock(product)).thenReturn(new CatalogProduct());service=service(true,true);}
    View view(String status,int version,boolean rights){return new View(model,product,1,version,status,100,1,3,1,Source.SELF_MADE,null,null,null,false,false,false,rights?1:null,null,null,1,null,null);}
    void status(int status,org.junit.jupiter.api.function.Executable action){assertEquals(status,assertThrows(ResponseStatusException.class,action).getStatusCode().value());}
    @Test void defaultGatesRejectBeforeDatabaseAndStorage(){var s=service(false,false);assertNull(s.publicModel(product));status(404,()->s.published(product,model));status(404,()->s.upload(null,null,null,null));status(404,()->s.patch(null,null,null,null));status(404,()->s.command(null,null,"DELETE",null,null));verifyNoInteractions(store,objects,products,cleanup);new ModelCleanupService(store,objects,tx,false).run();verifyNoInteractions(store,objects);}
    @Test void arNeedsScaleAndSourceFieldsAreRequiredBeforeAnyWrites(){for(var p:List.of(new Patch(UUID.randomUUID().toString(),1,Source.SELF_MADE,null,null,null,false,false,true,false,null),new Patch(UUID.randomUUID().toString(),1,Source.LICENSED,"license",null,null,false,false,false,false,null),new Patch(UUID.randomUUID().toString(),1,Source.AI_GENERATED,"license",null,null,false,false,false,false,null)))status(400,()->service.patch(product,model,p,actor));verifyNoInteractions(store,products,objects);}
    @Test void rightsConfirmationRequiresLiveActivationGrantBeforeResourceLocks(){when(auth.lockPermission(1,"models.activate")).thenReturn(List.of());var p=new Patch(UUID.randomUUID().toString(),1,Source.SELF_MADE,null,null,null,false,true,true,true,null);status(403,()->service.patch(product,model,p,actor));verifyNoInteractions(masters,products,store);}
    @Test void activationLocksInOrderAndRequiresRightsAndCurrentVersion(){when(store.list(product,true)).thenReturn(List.of(new ProductModelStore.Asset(view("DRAFT",1,false),"key","sha")));status(409,()->service.command(product,model,"ACTIVATE",new Command(UUID.randomUUID().toString(),1),actor));var order=inOrder(auth,masters,products,store);order.verify(auth).lockActor(1);order.verify(auth).lockPermission(1,"models.activate");order.verify(masters).lock();order.verify(products).lock(product);order.verify(store).list(product,true);verify(store,never()).state(any(),anyString());status(409,()->service.command(product,model,"DELETE",new Command(UUID.randomUUID().toString(),2),actor));}
    @Test void publicProjectionHasFixedNoticesAndOmitsPrivateFields()throws Exception{when(store.active(product)).thenReturn(new ProductModelStore.Asset(new View(model,product,1,2,"ACTIVE",100,1,3,1,Source.AI_GENERATED,"license",null,null,true,true,true,1,null,"PRIVATE_NOTE",1,null,null),"PRIVATE_KEY","sha"));var p=service.publicModel(product);assertEquals(List.of(ProductModelService.NOTICE,ProductModelService.AI_NOTICE),p.notices());String json=new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(p);assertFalse(json.contains("PRIVATE"));assertFalse(json.contains("rightsConfirmed"));assertFalse(json.contains("createdBy"));assertTrue(p.arEnabled());}
    @Test void globalRequestIdCannotBeReplayedByAnotherActor()throws Exception {
        String request=UUID.randomUUID().toString();when(store.list(product,true)).thenReturn(List.of(new ProductModelStore.Asset(view("DRAFT",1,false),"key","sha")));
        when(store.request(request)).thenReturn(new Event(request,2,"other",product,model,"DELETE",1,2,"different",null,null,null,null,null));
        status(409,()->service.command(product,model,"DELETE",new Command(request,1),actor));verify(store,never()).state(any(),anyString());
    }
    @Test void tinyDownloadUsesOnlyStoreRangeAndAlwaysClosesStream()throws Exception {
        var asset=new ProductModelStore.Asset(view("ACTIVE",1,true),"key","stored-sha-without-rehash");
        var input=spy(new java.io.ByteArrayInputStream(new byte[]{42}));when(objects.getRange("key",10,10)).thenReturn(input);
        var output=new java.io.ByteArrayOutputStream();service.content(asset,10,10,output);
        assertArrayEquals(new byte[]{42},output.toByteArray());verify(input).close();verify(objects,never()).get(anyString());verifyNoInteractions(store);
    }
    @Test void fullDownloadUsesBoundedReadsAndClosesEvenWhenClientDisconnects()throws Exception {
        var asset=new ProductModelStore.Asset(view("ACTIVE",1,true),"key","sha");
        class BoundedInput extends java.io.ByteArrayInputStream {
            boolean closed;BoundedInput(){super(new byte[100]);}
            @Override public synchronized int read(byte[] b,int off,int len){assertTrue(b.length<=8192);return super.read(b,off,len);}
            @Override public void close(){closed=true;}
        }
        var input=new BoundedInput();when(objects.getRange("key",0,99)).thenReturn(input);
        var broken=new java.io.OutputStream(){@Override public void write(int b)throws java.io.IOException{throw new java.io.IOException("disconnected");}};
        assertThrows(java.io.IOException.class,()->service.content(asset,0,99,broken));assertTrue(input.closed);
        when(objects.getRange("key",0,99)).thenReturn(new java.io.ByteArrayInputStream(new byte[1]));
        assertThrows(java.io.EOFException.class,()->service.content(asset,0,99,new java.io.ByteArrayOutputStream()));
        verify(objects,never()).get(anyString());
    }
}
