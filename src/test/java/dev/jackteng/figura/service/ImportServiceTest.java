package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jackteng.figura.dto.ImportPayloads.*;
import dev.jackteng.figura.mapper.FulfillmentMapper;
import dev.jackteng.figura.pojo.CustomUserDetails;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ImportServiceTest {
    final JdbcTemplate db=mock(JdbcTemplate.class);
    final FulfillmentMapper staff=mock(FulfillmentMapper.class);
    final FinanceSupport shared=new FinanceSupport(db,new ObjectMapper().findAndRegisterModules(),staff);
    final ImportRowHandlers handlers=mock(ImportRowHandlers.class);
    final CustomUserDetails actor=new CustomUserDetails("test",1,List.of());
    final ImportService service=new ImportService(db,shared,handlers,true);
    ImportServiceTest(){when(staff.lockActor(anyInt())).thenReturn("test");when(staff.lockPermission(anyInt(),anyString())).thenReturn(List.of(1));}
    @Test void globalReplayChecksActorActionAndFingerprintBeforeTouchingJob() {
        String id=UUID.randomUUID().toString(),request=UUID.randomUUID().toString();var in=new Cancel(request,1);
        var stored=Map.<String,Object>of("actor_id",1,"action","imports.cancel","fingerprint",shared.hash(id,in),"result_json","{\"id\":\"saved\"}");
        when(db.queryForList("SELECT * FROM import_command WHERE request_id=?",request)).thenReturn(List.of(stored));
        var replay=service.cancel(id,in,actor);assertTrue(replay.replayed());assertEquals(Map.of("id","saved"),replay.current());
        assertEquals(409,assertThrows(ResponseStatusException.class,()->service.cancel(id,new Cancel(request,2),actor)).getStatusCode().value());
        assertEquals(409,assertThrows(ResponseStatusException.class,()->service.cancel(id,in,new CustomUserDetails("other",2,List.of()))).getStatusCode().value());
        assertEquals(409,assertThrows(ResponseStatusException.class,()->service.confirm(id,new Confirm(request,1,false),actor)).getStatusCode().value());
        verify(db,never()).queryForList("SELECT * FROM import_job WHERE id=? FOR UPDATE",id);
    }
    @Test void versionConflictDoesNotWriteOrOverwrite() {
        String id=UUID.randomUUID().toString();when(db.queryForList("SELECT * FROM import_job WHERE id=? FOR UPDATE",id)).thenReturn(List.of(Map.of("version",2,"status","VALIDATED")));
        var e=assertThrows(ResponseStatusException.class,()->service.cancel(id,new Cancel(UUID.randomUUID().toString(),1),actor));assertEquals(409,e.getStatusCode().value());
        verify(db,never()).update(anyString(),any(Object[].class));
    }
    @Test void confirmMustHaveTheRowTypesBusinessPermissionBeforeTakingJobLock() {
        String id=UUID.randomUUID().toString();var handler=mock(ImportRowHandler.class);when(handlers.get("INVENTORY_ADJUST")).thenReturn(handler);when(handler.permission()).thenReturn("inventory.adjust");
        when(db.queryForList("SELECT * FROM import_job WHERE id=?",id)).thenReturn(List.of(Map.of("type","INVENTORY_ADJUST")));
        when(staff.lockPermission(1,"inventory.adjust")).thenReturn(List.of());
        assertEquals(403,assertThrows(ResponseStatusException.class,()->service.confirm(id,new Confirm(UUID.randomUUID().toString(),1,false),actor)).getStatusCode().value());
        verify(db,never()).queryForList("SELECT * FROM import_job WHERE id=? FOR UPDATE",id);
    }
    @Test void disabledGatePrecedesAnyDatabaseAccessForEveryWrite() {
        var disabled=new ImportService(db,shared,handlers,false);String request=UUID.randomUUID().toString();
        for(org.junit.jupiter.api.function.Executable action:List.<org.junit.jupiter.api.function.Executable>of(
            ()->disabled.upload("INVENTORY_ADJUST",request,"input.csv",new byte[0],actor),
            ()->disabled.confirm("id",new Confirm(request,1,false),actor),()->disabled.cancel("id",new Cancel(request,1),actor))) {
            var e=assertThrows(ResponseStatusException.class,action);assertEquals(404,e.getStatusCode().value());assertEquals("匯入功能尚未啟用",e.getReason());
        }
        verifyNoInteractions(db,handlers,staff);
    }
}
