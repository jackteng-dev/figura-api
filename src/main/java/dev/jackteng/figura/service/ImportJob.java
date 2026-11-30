package dev.jackteng.figura.service;

import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@Component @EnableScheduling
@ConditionalOnProperty(name="shop.imports.worker-enabled",havingValue="true")
public class ImportJob {
    private final ImportWorker worker;
    public ImportJob(ImportWorker worker){this.worker=worker;}
    @Scheduled(fixedDelay=5000,initialDelay=5000)
    public void run(){try{worker.runOne();}catch(RuntimeException e){org.slf4j.LoggerFactory.getLogger(ImportJob.class).error("Import worker failed ({})",e.getClass().getSimpleName());}}
}
