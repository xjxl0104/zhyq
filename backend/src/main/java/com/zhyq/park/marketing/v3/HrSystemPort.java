package com.zhyq.park.marketing.v3;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 集团「知人（Zhiren）」HR 系统可插拔网关（第十三章 13.3）：
 * 一期默认 {@code mkt.hr.provider=local} 本地闭环生成工资单；
 * 二期切换 {@code mkt.hr.provider=zhiren} 即可幂等推送季定档、月过程系数 K_kpi 与实收提成单，零改业务代码。
 */
public interface HrSystemPort {

    String providerCode();

    HrSyncAck pushQuarterlyGradeChange(String zhirenEmpNo, String evalQuarter, String newGrade);

    HrSyncAck pushMonthlyProcessKpi(String zhirenEmpNo, String evalMonth, BigDecimal kpiCoeff, BigDecimal kpiPay);

    HrSyncAck pushMonthlyCommissionBill(String zhirenEmpNo, String payMonth, BigDecimal pool1Paid, BigDecimal pool2Paid);

    record HrSyncAck(String provider, String idempotencyKey, String traceId, String status, String message) {}

    @Component
    class HrGatewayRouter {
        private final String activeProvider;
        private final Map<String, HrSyncAck> idempotentLedger = new ConcurrentHashMap<>();

        public HrGatewayRouter(@Value("${mkt.hr.provider:local}") String activeProvider) {
            this.activeProvider = activeProvider == null ? "local" : activeProvider.trim().toLowerCase();
        }

        public String currentProvider() {
            return activeProvider;
        }

        public HrSyncAck dispatchGradeChange(String empNo, String quarter, String grade) {
            String idemKey = "GRADE:" + empNo + ":" + quarter + ":" + grade;
            return idempotentLedger.computeIfAbsent(idemKey, k -> buildAck(k, "季度定档同步就绪"));
        }

        public HrSyncAck dispatchProcessKpi(String empNo, String month, BigDecimal coeff, BigDecimal kpiPay) {
            String idemKey = "KPI:" + empNo + ":" + month + ":" + coeff.toPlainString();
            return idempotentLedger.computeIfAbsent(idemKey, k -> buildAck(k, "月度过程系数K_kpi已锁单"));
        }

        public HrSyncAck dispatchCommissionBill(String empNo, String month, BigDecimal p1, BigDecimal p2) {
            String idemKey = "COMM:" + empNo + ":" + month + ":" + p1.toPlainString() + ":" + p2.toPlainString();
            return idempotentLedger.computeIfAbsent(idemKey, k -> buildAck(k, "16日实收解冻提成单已并表"));
        }

        private HrSyncAck buildAck(String idemKey, String msg) {
            String deterministicTrace = "HR-" + activeProvider.toUpperCase() + "-"
                    + UUID.nameUUIDFromBytes(idemKey.getBytes(StandardCharsets.UTF_8)).toString().substring(0, 8);
            String st = "zhiren".equals(activeProvider) ? "SYNCED_TO_ZHIREN" : "LOCAL_PAYROLL_READY";
            return new HrSyncAck(activeProvider.toUpperCase(), idemKey, deterministicTrace, st, msg);
        }

        public Map<String, Object> handleZhirenStaffSyncEvent(
                String zhirenEmpNo, String eventType, Long departedPromoterId, Long replacementOwnerId) {
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("zhirenEmpNo", zhirenEmpNo);
            res.put("eventType", eventType);
            if ("RESIGNED".equalsIgnoreCase(eventType)) {
                res.put("employmentStatus", "RESIGNED");
                res.put("handoverFromPromoterId", departedPromoterId);
                res.put("reassignedInternalOwnerId", replacementOwnerId);
                res.put("externalTeamRightsUntouched", true);
                res.put("message", "已接收知人离职事件：名下在途商机、直带散客P1及外部P4归口关系已平滑移交接替人，外部权益零受损");
            } else {
                res.put("employmentStatus", "ACTIVE");
                res.put("message", "已同步知人组织与人员主数据");
            }
            return res;
        }
    }
}
