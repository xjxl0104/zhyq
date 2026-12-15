package com.zhyq.park.marketing.job;

import com.zhyq.park.marketing.service.MktAlertService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 云仓 ERP 心跳断连告警（开发手册第九章第 1 条、第十三章第 28 条：心跳断连超过 6 小时自动告警停派）。
 *
 * <p>停派已在询价与分派两个入口按 6 小时心跳校验执行；本任务补上告警：每小时检查一次已连接的云仓，
 * 最后一次心跳早于 6 小时的，经运营告警通道推送一次，断连期间每 12 小时重复提醒一次；心跳恢复后推送恢复通知。
 * 告警通道沿用 {@link MktAlertService}（Bark 或 Webhook，由环境变量配置；未配置时只写错误日志）。</p>
 *
 * <p>开关 {@code zhyq.marketing.v31.erp-offline-alert-enabled} 默认关闭。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "zhyq.marketing.v31.erp-offline-alert-enabled", havingValue = "true")
public class ErpHeartbeatAlertJob {

    public static final int HEARTBEAT_TIMEOUT_HOURS = 6;

    private final JdbcTemplate jdbc;
    private final MktAlertService alerts;
    /** 本次运行期间已推送过断连告警的云仓，用于在其恢复时推送恢复通知。 */
    private final Set<Long> alertedOffline = ConcurrentHashMap.newKeySet();

    /** 纯函数：已连接过的云仓，最后一次心跳不在近 6 小时内（含心跳时间晚于当前时间的异常值）即为断连。 */
    public static boolean isOffline(LocalDateTime lastHeartbeatAt, LocalDateTime now) {
        if (lastHeartbeatAt == null) return false;
        return !lastHeartbeatAt.isAfter(now.minusHours(HEARTBEAT_TIMEOUT_HOURS)) || lastHeartbeatAt.isAfter(now);
    }

    /** 每小时第 20 分钟检查一次。 */
    @Scheduled(cron = "0 20 * * * ?", zone = "Asia/Shanghai")
    public void check() {
        // 心跳时间由 ErpConnectionService 按 JVM 默认时钟写入，这里必须用同一时钟比较。
        LocalDateTime now = LocalDateTime.now();
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT e.warehouse_id, e.last_heartbeat_at, w.name
                  FROM crm_warehouse_erp e
                  JOIN crm_warehouse w ON w.id=e.warehouse_id
                 WHERE e.status=1 AND e.env IN (1,2)
                 ORDER BY e.warehouse_id
                """);
        int offline = 0;
        for (Map<String, Object> row : rows) {
            long warehouseId = ((Number) row.get("warehouse_id")).longValue();
            Object raw = row.get("last_heartbeat_at");
            LocalDateTime lastHeartbeatAt = raw instanceof java.sql.Timestamp timestamp ? timestamp.toLocalDateTime()
                    : raw instanceof LocalDateTime time ? time : null;
            String name = String.valueOf(row.get("name"));
            if (isOffline(lastHeartbeatAt, now)) {
                offline++;
                alertedOffline.add(warehouseId);
                alerts.alert("erp-heartbeat-offline:" + warehouseId, "云仓 ERP 心跳断连",
                        "「" + name + "」已超过 6 小时没有心跳，最后一次心跳 " + lastHeartbeatAt + "；询价与客户分派已暂停，恢复须由云仓发送带签名的心跳");
            } else if (alertedOffline.remove(warehouseId)) {
                alerts.notify("云仓 ERP 心跳恢复", "「" + name + "」心跳已恢复，最后一次心跳 " + lastHeartbeatAt + "，询价与客户分派按准入规则恢复");
            }
        }
        log.info("[erp-heartbeat-alert] 已检查 {} 个已连接的云仓，断连 {} 个", rows.size(), offline);
    }
}
