package dev.jackteng.figura.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.*;
import org.springframework.stereotype.Component;

@Component @EnableScheduling @ConditionalOnProperty(name="shop.push.worker-enabled",havingValue="true")
public class PushJob {
    private final PushDispatcher dispatcher;private final NotificationCenterService center;
    public PushJob(PushDispatcher dispatcher,NotificationCenterService center){this.dispatcher=dispatcher;this.center=center;}
    @Scheduled(fixedDelayString="${shop.push.fixed-delay-ms:30000}",initialDelayString="${shop.push.fixed-delay-ms:30000}")
    public void run(){try{center.scrubDisabledEndpoints(200);}catch(RuntimeException e){org.slf4j.LoggerFactory.getLogger(PushJob.class).warn("Push endpoint scrub failed ({})",e.getClass().getSimpleName());}
        for(int i=0;i<20;i++)try{boolean expanded=dispatcher.expandOne(),sent=dispatcher.runOne();if(!expanded&&!sent)break;}catch(RuntimeException e){org.slf4j.LoggerFactory.getLogger(PushJob.class).error("Mock push worker failed ({})",e.getClass().getSimpleName());break;}}
}
