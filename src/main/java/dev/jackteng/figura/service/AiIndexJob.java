package dev.jackteng.figura.service;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.util.*;

@Component
public class AiIndexJob {
    private final AiSettings settings;private final AiProvider provider;private final AiIndexStore index;private final ImageObjectStore objects;
    public AiIndexJob(AiSettings settings,AiProvider provider,AiIndexStore index,ImageObjectStore objects){this.settings=settings;this.provider=provider;this.index=index;this.objects=objects;}
    @Scheduled(fixedDelayString="${shop.ai.index-delay-ms:60000}",initialDelayString="${shop.ai.index-delay-ms:60000}")
    public synchronized void runOnce() {
        if(!settings.indexWorkerEnabled())return;
        if(settings.enabled()&&!settings.embedModel().isBlank()) {
            try {
                String model=settings.embedIndexKey();var products=index.pendingProducts(model);
                for(int i=0;i<products.size();i+=16){var batch=products.subList(i,Math.min(i+16,products.size()));var vectors=provider.embed(batch.stream().map(AiIndexStore.Product::text).toList());for(int n=0;n<batch.size();n++)index.saveProduct(batch.get(n),model,vectors.get(n));}
                index.cleanChunks();
                record Work(AiIndexStore.Policy policy,int ordinal,String text) {}
                var work=new ArrayList<Work>();
                outer:for(var policy:index.policies()){var chunks=AiChunks.split(policy.title()+"\n\n"+policy.body());for(int ordinal=0;ordinal<chunks.size();ordinal++)if(!index.hasChunk(policy,ordinal,chunks.get(ordinal),model)){work.add(new Work(policy,ordinal,chunks.get(ordinal)));if(work.size()==64)break outer;}}
                for(int i=0;i<work.size();i+=16){var batch=work.subList(i,Math.min(i+16,work.size()));var vectors=provider.embed(batch.stream().map(Work::text).toList());for(int n=0;n<batch.size();n++){var w=batch.get(n);index.saveChunk(w.policy(),w.ordinal(),w.text(),model,vectors.get(n));}}
            } catch(RuntimeException ignored){ /* Next scheduled pass retries. No content or model output in logs. */ }
        }
        if(settings.imageSearchEnabled())for(var cover:index.pendingCovers())try{index.saveCover(cover,AiImageSignature.of(objects.get(cover.key())));}catch(RuntimeException ignored){ /* Derived image can be retried independently. */ }
    }
}
