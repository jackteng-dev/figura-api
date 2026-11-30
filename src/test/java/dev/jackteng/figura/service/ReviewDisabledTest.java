package dev.jackteng.figura.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jackteng.figura.dto.ReviewPayloads.*;
import dev.jackteng.figura.mapper.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReviewDisabledTest {
    @Test void disabledWritesFail404BeforeAnyDatabaseImageDecodeOrObjectIo() {
        var db=mock(JdbcTemplate.class);var staff=mock(FulfillmentMapper.class);var images=mock(ImageMapper.class);var decoder=mock(ImageDecoder.class);var store=mock(ImageObjectStore.class);var cleanup=mock(ImageCleanupService.class);var manager=mock(PlatformTransactionManager.class);
        var service=new ReviewService(db,staff,images,decoder,store,cleanup,new ObjectMapper(),manager,false);
        String request=UUID.randomUUID().toString();var command=new Command(request,1);
        for(Runnable operation:List.<Runnable>of(()->service.write("c","p",new Write(request,0,5,"t","ten characters body")),()->service.delete("c","r",command),
                ()->service.upload("c","r",command,null),()->service.deleteImage("c","r",0,command),()->service.vote("c","r",new Vote(request,1,true)),
                ()->service.report("c","r",new Report(request,1,"SPAM","")),()->service.moderate("r",new Moderate(request,1,"APPROVED"),null),
                ()->service.reply("r",new Reply(request,1,"body"),null),()->service.handle("r","report",new Handle(request,1,"HIDE"),null))) {
            assertEquals(404,assertThrows(ResponseStatusException.class,operation::run).getStatusCode().value());
        }
        assertTrue(service.publicList("p",1).isEmpty());assertEquals(0,service.summary("p").total());
        verifyNoInteractions(db,staff,images,decoder,store,cleanup,manager);
    }
    @Test void disabledAffinityJobDoesNotTouchDatabaseOrTransactions() {
        var db=mock(JdbcTemplate.class);var manager=mock(PlatformTransactionManager.class);new RecommendationService(db,manager,false).run();verifyNoInteractions(db,manager);
    }
}
