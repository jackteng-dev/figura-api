package dev.jackteng.figura.service;

import dev.jackteng.figura.dto.CatalogPayloads.*;
import dev.jackteng.figura.pojo.CustomUserDetails;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ImportRowHandlersTest {
    final JdbcTemplate db=mock(JdbcTemplate.class);
    @Test void inventoryValidatesSignReasonAndNoteAndNormalizesDedupKey() {
        var h=new ImportRowHandlers.Inventory(db,mock(InventoryService.class));
        var r=h.normalize(Map.of("skuCode"," abc ","delta","1","reason","RESTOCK","note"," restock "));assertEquals("ABC",h.key(r));assertEquals("restock",r.get("note"));
        for(var pair:List.of(List.of("0","CORRECTION"),List.of("-1","RESTOCK"),List.of("1","DAMAGE"),List.of("1.2","RESTOCK"),List.of("1000001","RESTOCK"),List.of("1","UNKNOWN")))
            assertThrows(ResponseStatusException.class,()->h.normalize(Map.of("skuCode","ABC","delta",pair.get(0),"reason",pair.get(1),"note","x")));
        assertThrows(ResponseStatusException.class,()->h.normalize(Map.of("skuCode","ABC","delta","1","reason","RESTOCK","note","x".repeat(421))));
        assertThrows(ResponseStatusException.class,()->h.normalize(Map.of("skuCode","ABC","delta","1","reason","RESTOCK","note","x","expectedVersion","1")));
    }
    @Test void priceSupplierAndPromotionFieldsAreStrictlyTyped() {
        var p=new ImportRowHandlers.Price(db,mock(CatalogService.class));
        for(String v:List.of("0","-1","1.0","100000000"))assertThrows(ResponseStatusException.class,()->p.normalize(Map.of("skuCode","ABC","priceTwd",v)));
        var s=new ImportRowHandlers.Supplier(db,mock(PurchasingService.class));
        var row=s.normalize(Map.of("supplierCode","s","skuCode","k","unitCost","0","leadDays","3650","enabled","FALSE"));assertEquals("S:K",s.key(row));assertEquals("false",row.get("enabled"));
        assertThrows(ResponseStatusException.class,()->s.normalize(Map.of("supplierCode","s","skuCode","k","unitCost","0","leadDays","1","enabled","1")));
        var c=new ImportRowHandlers.Promotion(db,mock(PromotionService.class));
        assertEquals("ABC",c.key(c.normalize(Map.of("promotionId",UUID.randomUUID().toString(),"code","abc"))));
        assertThrows(ResponseStatusException.class,()->c.normalize(Map.of("promotionId","bad","code","abc")));
    }
    @Test void referencesMustExistAndNewTypesAreNotSilentlyAccepted() {
        var p=new ImportRowHandlers.Price(db,mock(CatalogService.class));when(db.queryForList(anyString(),any(Object[].class))).thenReturn(List.of());
        assertThrows(ResponseStatusException.class,()->p.references(Map.of("skuCode","MISSING")));
        assertThrows(ResponseStatusException.class,()->new ImportRowHandlers(List.of(p)).get("UNKNOWN"));
    }
    @Test void rowIdsAreDeterministicAcrossRestartsAndSeparateByJobAndRow() {
        String id="00000000-0000-0000-0000-000000000001";
        assertEquals(UUID.nameUUIDFromBytes(("figura-import:"+id+":1").getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString(),ImportRowHandlers.requestId(id,1));
        assertNotEquals(ImportRowHandlers.requestId(id,1),ImportRowHandlers.requestId(id,2));assertNotEquals(ImportRowHandlers.requestId(id,1),ImportRowHandlers.requestId(UUID.randomUUID().toString(),1));
    }
    @Test void priceUsesWholeProductServiceChangingOnlyTheTargetSkuAndKeepsItsOwnError() {
        var service=mock(CatalogService.class);var h=new ImportRowHandlers.Price(db,service);var actor=new CustomUserDetails("test",1,List.of());
        when(db.queryForList(anyString(),eq("ABC"))).thenReturn(List.of(Map.of("id","sku","product_id","p")));
        var original=new AdminView("p","title","brand","category","description","PUBLISHED",3,List.of(new Sku("sku","ABC","one",100,true),new Sku("other","DEF","two",200,false)),null,"brandId","catId",null,null,null,"REAL");
        when(service.adminDetail("p")).thenReturn(original);when(service.update(eq("p"),any(),eq(actor))).thenThrow(FinanceSupport.fail(409,"只有草稿可編輯或封存，請先下架"));
        var error=assertThrows(ResponseStatusException.class,()->h.apply(Map.of("skuCode","ABC","priceTwd","123"),"request","note",actor));assertEquals("只有草稿可編輯或封存，請先下架",error.getReason());
        var in=ArgumentCaptor.forClass(Write.class);verify(service).update(eq("p"),in.capture(),eq(actor));
        assertEquals(123,in.getValue().skus().get(0).priceTwd());assertEquals(original.skus().get(1),in.getValue().skus().get(1));assertNull(in.getValue().specs());assertEquals(3,in.getValue().expectedVersion());
    }
}
