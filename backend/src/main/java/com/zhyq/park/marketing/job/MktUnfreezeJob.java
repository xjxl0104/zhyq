package com.zhyq.park.marketing.job;

import com.zhyq.park.marketing.service.MktCommissionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 历史路径 B 按天数解冻任务（V3.0 第七、八章已升级为「15号货主实收穿透解冻」零垫资机制）：
 * 生产环境默认 {@code zhyq.marketing.time-based-unfreeze-enabled=false} 硬关闭按时自动解冻，
 * 严防货主未回款时满 7 天自动解冻造成平台垫资；保留显式构造器供历史单元测试兼容。
 */
@Slf4j
@Component
public class MktUnfreezeJob {

    private final MktCommissionService commissionService;
    private final boolean timeBasedUnfreezeEnabled;

    public MktUnfreezeJob(MktCommissionService commissionService) {
        this(commissionService, true);
    }

    @Autowired
    public MktUnfreezeJob(MktCommissionService commissionService,
                          @Value("${zhyq.marketing.time-based-unfreeze-enabled:false}") boolean timeBasedUnfreezeEnabled) {
        this.commissionService = commissionService;
        this.timeBasedUnfreezeEnabled = timeBasedUnfreezeEnabled;
    }

    public boolean isTimeBasedUnfreezeEnabled() {
        return timeBasedUnfreezeEnabled;
    }

    @Scheduled(initialDelay = 300_000, fixedDelay = 3_600_000)
    public void run() {
        if (!timeBasedUnfreezeEnabled) {
            return;
        }
        try {
            int n = commissionService.unfreezeDue(LocalDateTime.now());
            if (n > 0) {
                log.info("[mkt] UnfreezeJob 解冻 {} 行", n);
            }
        } catch (Exception e) {
            log.error("[mkt] UnfreezeJob 失败", e);
        }
    }
}
