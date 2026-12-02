package dev.jackteng.figura.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.*;
import org.springframework.stereotype.Component;

@Component @EnableScheduling @ConditionalOnProperty(name="shop.push.worker-enabled",havingValue="true")
public class PushJob {
    private final PushDispatcher dispatcher;
    public PushJob(PushDispatcher dispatcher){this.dispatcher=dispatcher;}
    @Scheduled(fixedDelayString="${shop.push.fixed-delay-ms:30000}",initialDelayString="${shop.push.fixed-delay-ms:30000}")
    public void run(){for(int i=0;i<20;i++)try{boolean expanded=dispatcher.expandOne(),sent=dispatcher.runOne();if(!expanded&&!sent)break;}catch(RuntimeException e){org.slf4j.LoggerFactory.getLogger(PushJob.class).error("Mock push worker failed ({})",e.getClass().getSimpleName());break;}}
}
