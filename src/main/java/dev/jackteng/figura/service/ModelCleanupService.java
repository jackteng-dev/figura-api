package dev.jackteng.figura.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.beans.factory.annotation.Value;

@Service
public class ModelCleanupService {
    private final ProductModelStore models;private final ImageObjectStore objects;private final TransactionTemplate tx;private final boolean enabled;
    public ModelCleanupService(ProductModelStore models,ImageObjectStore objects,PlatformTransactionManager manager,
        @Value("${shop.models.write-enabled:false}") boolean enabled){this.models=models;this.objects=objects;this.enabled=enabled;tx=new TransactionTemplate(manager);tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);}
    /** No FK or lock into the outer product transaction. Survives rollback and process interruption. */
    public void reserve(String key){tx.executeWithoutResult(s->models.queue(key));}
    @Scheduled(fixedDelayString="${shop.models.cleanup-delay-ms:60000}",initialDelayString="${shop.models.cleanup-delay-ms:60000}")
    public void run(){if(!enabled)return;for(int i=0;i<25;i++){
        var found=tx.execute(s->{String key=models.nextCleanup();if(key==null)return false;
            if(models.referenced(key)>0){models.unqueue(key);return true;}
            try{objects.delete(key);models.unqueue(key);}catch(RuntimeException e){models.retry(key);}return true;});
        if(!Boolean.TRUE.equals(found))break;
    }}
}
