package dev.jackteng.figura.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 每日：點數到期、生日禮、等級到期重算。預設關閉（shop.loyalty.job-enabled）；每位顧客獨立短交易，重啟後依 DB 狀態繼續。 */
@Component
public class LoyaltyJob {
    private final LoyaltyService loyalty;
    private final boolean enabled;
    public LoyaltyJob(LoyaltyService loyalty, @Value("${shop.loyalty.job-enabled:false}") boolean enabled) { this.loyalty = loyalty; this.enabled = enabled; }
    @Scheduled(fixedDelayString = "${shop.loyalty.job-delay-ms:3600000}", initialDelayString = "${shop.loyalty.job-delay-ms:3600000}")
    public void run() {
        if (!enabled || !loyalty.enabled()) return;
        for (String customer : loyalty.jobCandidates(500)) {
            try { loyalty.runFor(customer); } catch (RuntimeException e) { org.slf4j.LoggerFactory.getLogger(LoyaltyJob.class).warn("loyalty job failed for one customer", e); }
        }
    }
}
