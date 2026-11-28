package com.zhyq.park.marketing;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.governance.MktScaleBarriersP2Service;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V143 SQL 合规守卫 + 云仓标准体系收官批次（DEV-20~24 · Sheet 11~15）全链路回归单测。
 */
class V143AndScaleBarriersP2Test {

    @Test
    void v143MigrationIsPurelyAdditiveWithZeroAlterAndUtf8mb4UnicodeCi() throws Exception {
        Path p = Path.of("src/main/resources/db/migration/V160__cloud_warehouse_scale_barriers_p2_p3.sql");
        if (!Files.exists(p)) {
            p = Path.of("backend/src/main/resources/db/migration/V160__cloud_warehouse_scale_barriers_p2_p3.sql");
        }
        assertThat(Files.exists(p)).isTrue();
        String sql = Files.readString(p, StandardCharsets.UTF_8);
        String upper = sql.replaceAll("(?m)^\\s*--.*$", "").toUpperCase(Locale.ROOT);
        assertThat(upper).contains(
                "CREATE TABLE IF NOT EXISTS CRM_WAREHOUSE_RELOCATION_ORDER",
                "CREATE TABLE IF NOT EXISTS CRM_PEAK_CAPACITY_LOCK",
                "CREATE TABLE IF NOT EXISTS CRM_WAREHOUSE_INSURANCE_PRIVACY_AUDIT",
                "CREATE TABLE IF NOT EXISTS CRM_CONTRACT_ESIGN_EVIDENCE",
                "CREATE TABLE IF NOT EXISTS CRM_HQ_COURIER_POOL_PLAN"
        );
        assertThat(upper).doesNotContain("ALTER TABLE", "DROP TABLE", "TRUNCATE TABLE");
        assertThat(sql).contains("utf8mb4_general_ci");
    }

    @Test
    void dev20RelocationHandles15DayNoticeAndZeroWaitBreachDeduction() {
        LocalDate issue = LocalDate.of(2026, 11, 27);
        // 常规 15 天换仓：等待期 15 天，干线车费 3800 不扣原仓，50万货值千分之一免赔 500 -> 1200 盘亏净赔 700
        var normal = MktScaleBarriersP2Service.evaluateRelocationPure(
                "NORMAL_15D", issue, new BigDecimal("3800"), new BigDecimal("500000"), new BigDecimal("1200"));
        assertThat(normal.noticeDays()).isEqualTo(15);
        assertThat(normal.cutoverDate()).isEqualTo(LocalDate.of(2026, 12, 12));
        assertThat(normal.naturalLossAllowance()).isEqualByComparingTo("500.00");
        assertThat(normal.netShortageClaim()).isEqualByComparingTo("700.00");
        assertThat(normal.fromWhDeductTotal()).isEqualByComparingTo("700.00");

        // 违约 0 等待强切：等待期 0 天，干线车费 3800 + 净盘亏 700 = 4500 元全挂原仓尾款直扣！
        var breach = MktScaleBarriersP2Service.evaluateRelocationPure(
                "BREACH_ZERO_WAIT", issue, new BigDecimal("3800"), new BigDecimal("500000"), new BigDecimal("1200"));
        assertThat(breach.noticeDays()).isEqualTo(0);
        assertThat(breach.cutoverDate()).isEqualTo(issue);
        assertThat(breach.fromWhDeductTotal()).isEqualByComparingTo("4500.00");
    }

    @Test
    void dev21PeakLockAndDev22InsurancePrivacyAndDev23HashAndDev24HqCourier() {
        // DEV-21：锁量 20000 -> 130%必保上限 26000；实推 28000 -> 超额 2000 单顺延免责；旺季+0.60元 -> 传导 16800.00 元
        var peak = MktScaleBarriersP2Service.evaluatePeakLockPure(20000, 28000, new BigDecimal("0.60"));
        assertThat(peak.guaranteed130Cap()).isEqualTo(26000);
        assertThat(peak.deferredExemptOrders()).isEqualTo(2000);
        assertThat(peak.passThroughSurchargeTotal()).isEqualByComparingTo("16800.00");

        // DEV-22：245板 * 10000 = 245万 > 200万保额 -> UNDER_INSURED 敞口 45万；姓名手机号自动掩码脱敏；明文导出硬阻断
        var priv = MktScaleBarriersP2Service.evaluateInsuranceAndMaskPure(
                new BigDecimal("245"), new BigDecimal("10000"), new BigDecimal("2000000"), "张晓雯", "13826495678");
        assertThat(priv.coverageStatus()).isEqualTo("UNDER_INSURED");
        assertThat(priv.coverageGapAmount()).isEqualByComparingTo("450000.00");
        assertThat(priv.maskedConsigneeName()).isEqualTo("张**");
        assertThat(priv.maskedConsigneePhone()).isEqualTo("138****5678");
        assertThatThrownBy(() -> MktScaleBarriersP2Service.assertExportPrivacyCompliant(true))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("STD-15");

        // DEV-23：合同与双快照 SHA-256 防篡改数字指纹（64位十六进制且篡改任意1字符立即改变哈希）
        String h1 = MktScaleBarriersP2Service.computeSha256EvidenceHash("C1-2026-001", 4L, "{\"price\":3.89}", "{\"yt\":2.10}");
        String h2 = MktScaleBarriersP2Service.computeSha256EvidenceHash("C1-2026-001", 4L, "{\"price\":3.89}", "{\"yt\":2.20}");
        assertThat(h1).hasSize(64).isNotEqualTo(h2);

        // DEV-24：快递总部集采底价 1.52 vs 云仓赋能价 1.65，日发 50000 单 -> 单票级差 0.13，月度利润池 195,000.00 元
        var hq = MktScaleBarriersP2Service.evaluateHqCourierSpreadPure(
                new BigDecimal("1.52"), new BigDecimal("1.65"), 50000);
        assertThat(hq.unitSpreadDelta()).isEqualByComparingTo("0.1300");
        assertThat(hq.monthlyProfitPoolEst()).isEqualByComparingTo("195000.00");
        assertThatThrownBy(() -> MktScaleBarriersP2Service.evaluateHqCourierSpreadPure(
                new BigDecimal("1.70"), new BigDecimal("1.65"), 50000))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("STD-16");
    }
}
