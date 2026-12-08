package com.zhyq.park.marketing.job;

import com.zhyq.park.marketing.service.MktPositionReviewService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 岗位自动升级复核(P1→P2→P3→P4):每日 02:30 自动检测，升级前老合同分佣标准不变、升级后新合同按新标准。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MktPositionReviewJob {

    private final MktPositionReviewService reviewService;

    @Scheduled(cron = "0 30 2 * * ?")
    public void run() {
        try {
            int n = reviewService.reviewAll();
            log.info("[mkt] PositionReviewJob 自动升级调整 {} 人", n);
        } catch (Exception e) {
            log.error("[mkt] PositionReviewJob 失败", e);
        }
    }
}
