package com.zhyq.park.marketing.v3;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.v3.persistence.MktV3PersistenceService;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * V3.0 第四批收尾服务（二）：
 * 覆盖源头90天锁与30天公海冷却(T25)、云仓端全接口脱敏与渠道来源确认(T29)、
 * 加盟云仓四关准入硬门禁(T34)、四维服务分真实采集含大促豁免与瞒报扣20分(T35)、
 * ERP心跳超6h熔断停派(T38)、连欠2月停发与破产死账总监终审(T48)、
 * 防飞单四入口全锁含散客P1经理实名审(T53)、外接商机30min首响与24h收回(T62)、
 * 集团知人HR HMAC签名适配器与Outbox失败重试队列(T65)。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MktV3OpsSlaAndZhirenGatewayService {

    private final V3Mappers.WarehouseDispatchExtMapper whExtMapper;
    private final MktV3PersistenceService persistenceService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private V3Mappers.ZhirenOutboxMapper zhirenOutboxMapper;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private V3Mappers.WarehouseClaimMapper claimMapper;

    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v3.zhiren.gateway-enabled:false}")
    private boolean zhirenGatewayEnabled;
    @org.springframework.beans.factory.annotation.Value("${mkt.hr.provider:local}")
    private String hrProvider = "local";
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v3.zhiren.signing-secret:}")
    private String zhirenSigningSecret = "";
    @org.springframework.beans.factory.annotation.Autowired
    private ZhirenPayrollClient payrollClient;

    private final Queue<ZhirenOutboxMessage> zhirenOutboxQueue = new ConcurrentLinkedQueue<>();

    public record ZhirenOutboxMessage(
            String messageId,
            String endpoint,
            String payloadJson,
            String hmacSignature,
            int retryCount,
            String status
    ) {}

    /** T25：校验 90 天锁客期是否届满释放公海，并对原推荐人施加 30 天重报冷却锁。 */
    public Map<String, Object> evaluate90dLockAnd30dPublicSeaCooldown(
            String creditCode, String phone, Long originalReferrerId, Long attemptingPromoterId,
            LocalDateTime initialLockedAt, boolean masterContractSigned, LocalDateTime now
    ) {
        if (!StringUtils.hasText(creditCode) && !StringUtils.hasText(phone)) {
            throw new BizException("建档防撞校验：统一社会信用代码与联系手机号不能同时为空");
        }
        if (masterContractSigned) {
            return Map.of("lockState", "PERMANENT_SIGNED", "releasedToPublicSea", false);
        }
        long elapsedDays = Duration.between(initialLockedAt, now).toDays();
        if (elapsedDays < 90) {
            if (!Objects.equals(originalReferrerId, attemptingPromoterId)) {
                throw new BizException("90天排他锁客期内，其他招商人员不可重复抢报");
            }
            return Map.of("lockState", "ACTIVE_90D_LOCK", "remainingDays", 90 - elapsedDays, "releasedToPublicSea", false);
        }
        // 已满 90 天未签约自动释放回公海，原推荐人 90~120 天内处于 30 天冷却锁
        if (elapsedDays < 120 && Objects.equals(originalReferrerId, attemptingPromoterId)) {
            throw new BizException("超90天未签释放公海冷却拦截：原报备人在释放后 30 天冷却期内不可原地重报刷锁期");
        }
        return Map.of("lockState", "RELEASED_PUBLIC_SEA_RECLAIMABLE", "releasedToPublicSea", true);
    }

    /** T29：云仓端(/wh/v1/**)未完成100%主签前强制脱敏视图 + 仓主渠道来源确认（封死驻仓飞单）。 */
    public Map<String, Object> sanitizeForWarehouseEndpoint(
            Map<String, Object> rawCustomer, boolean masterContractEffective, Boolean whOwnerChannelConfirmed
    ) {
        if (!Boolean.TRUE.equals(whOwnerChannelConfirmed)) {
            throw new BizException("云仓接单防飞单守卫：请云仓负责人先确认本商机平台渠道归属来源后再查看作业详情");
        }
        Map<String, Object> out = new LinkedHashMap<>(rawCustomer);
        if (!masterContractEffective) {
            out.put("companyName", "【平台主签前加密保护货主】");
            out.put("creditCode", "******************");
            out.put("contactPhone", "***********");
            out.put("shopNames", "【100%主签并实收押金后自动解密开放ERP映射】");
            out.put("masked", true);
        } else {
            out.put("masked", false);
        }
        return out;
    }

    /** T34：加盟云仓准入四关硬门禁（资审价卡 → 验签+3测试单+24h心跳+签字确认 → 实缴保证金 → 赋A级85分开放派单）。 */
    @Transactional
    public V3Entities.WarehouseDispatchExt activateWarehouseAfterFourGates(
            Long warehouseId,
            boolean qualAndStdRateFiled,
            boolean erpSignatureVerified,
            int sandboxTestOrderCount,
            boolean heartbeat24hStable,
            boolean sandboxDualSigned,
            BigDecimal paidDepositAmount
    ) {
        if (!qualAndStdRateFiled) {
            throw new BizException("云仓准入拦截：尚未完成营业执照/消防资审与标准价卡备案");
        }
        if (!erpSignatureVerified || sandboxTestOrderCount < 3 || !heartbeat24hStable || !sandboxDualSigned) {
            throw new BizException("ERP沙箱四关未通过：须完成接口验签、至少3笔沙箱测试单闭环、连续24h心跳在线及联调签字确认");
        }
        if (paidDepositAmount == null || paidDepositAmount.signum() <= 0) {
            throw new BizException("保证金门禁拦截：未实缴履约保证金严禁进入全国20%选仓调度池");
        }
        return persistenceService.ensureWarehouseInitialized(warehouseId, paidDepositAmount);
    }

    /** T35：四维客观服务分采集核定（支持大促提前报备SLA豁免期 & 查实瞒报漏推ERP项扣满20分）。 */
    @Transactional
    public V3WarehouseDispatchEngine.ServiceScoreResult collectAndEvaluateMonthlyScore(
            Long warehouseId,
            String evalMonth,
            BigDecimal timely24hRate,
            BigDecimal claimPer10k,
            BigDecimal erpOnlineRate,
            int outageOver6hCount,
            boolean underReportCaught,
            BigDecimal p0Reply2hRate,
            int validComplaintCount,
            boolean inApprovedMajorPromoExemption
    ) {
        BigDecimal effectiveTimely = inApprovedMajorPromoExemption
                ? timely24hRate.max(new BigDecimal("0.9900"))
                : timely24hRate;
        var input = new V3WarehouseDispatchEngine.ServiceScoreInput(
                warehouseId, evalMonth, effectiveTimely, claimPer10k,
                erpOnlineRate, outageOver6hCount, underReportCaught,
                p0Reply2hRate, validComplaintCount
        );
        return persistenceService.evaluateAndSaveWarehouseScore(input);
    }

    /** T38：ERP签名心跳超 6 小时断连实时熔断守护 —— 自动暂停新商机派入并记入月度扣分项（每次扣8分）。 */
    @Transactional
    public Map<String, Object> checkErpHeartbeat6hOutageAndPause(
            Long warehouseId, LocalDateTime lastHeartbeatAt, LocalDateTime now
    ) {
        long offlineMinutes = lastHeartbeatAt == null ? 9999L : Duration.between(lastHeartbeatAt, now).toMinutes();
        boolean over6h = offlineMinutes > 360L;
        if (over6h) {
            whExtMapper.update(null, new LambdaUpdateWrapper<V3Entities.WarehouseDispatchExt>()
                    .eq(V3Entities.WarehouseDispatchExt::getWarehouseId, warehouseId)
                    .set(V3Entities.WarehouseDispatchExt::getFreezeNewLeads, 1));
        }
        return Map.of(
                "warehouseId", warehouseId,
                "offlineMinutes", offlineMinutes,
                "circuitBrokenPauseNewLeads", over6h,
                "monthlyPenaltyScoreTriggered", over6h ? -8 : 0
        );
    }

    /** T48：实收穿透异常账期管控 —— 连欠2月停发+三方核账，破产死账凭法定证明经总监终审冲平。 */
    public Map<String, Object> processOverdueOrBadDebtWriteOff(
            Long contractId, int consecutiveUnpaidMonths,
            boolean applyDeadDebtWriteOff, String legalBankruptcyProofUrl, Long directorApproverId
    ) {
        if (applyDeadDebtWriteOff) {
            if (!StringUtils.hasText(legalBankruptcyProofUrl) || directorApproverId == null || directorApproverId <= 0) {
                throw new BizException("死账核销拦截：须上传法院破产裁定等法定证明文件并经招商总监实名终审方可冲平");
            }
            return Map.of(
                    "contractId", contractId,
                    "status", "BAD_DEBT_WRITTEN_OFF",
                    "approvedByDirector", directorApproverId,
                    "proofUrl", legalBankruptcyProofUrl
            );
        }
        if (consecutiveUnpaidMonths >= 2) {
            return Map.of(
                    "contractId", contractId,
                    "status", "STOP_SHIP_AND_TRIPARTITE_AUDIT",
                    "consecutiveUnpaidMonths", consecutiveUnpaidMonths
            );
        }
        return Map.of("contractId", contractId, "status", "NORMAL_HOLD_UNPAID");
    }

    /** T53：防飞单三道红线四入口统一守卫（注册/建伙伴/客户报备/散客P1带教实名审核）。 */
    public void assertUnifiedAntiFlyOrderGuard(
            String entryScene,
            String staffTrack,
            String leadSourceType,
            String phone,
            String idCardHash,
            String deviceFingerprint,
            Boolean scatterP1RealNameApprovedByManagerM
    ) {
        boolean isExternal = !"DIRECT_D".equalsIgnoreCase(staffTrack) && !"DIRECT_M".equalsIgnoreCase(staffTrack);
        if (isExternal && "SYSTEM_LEAD".equalsIgnoreCase(leadSourceType)) {
            throw new BizException("防飞单红线①拦截：外接系统商机严禁外部号报备截胡 [" + entryScene + "]");
        }
        if (isExternal && StringUtils.hasText(phone)) {
            persistenceService.assertExternalRegistrationNotInternalMutex(phone, idCardHash, deviceFingerprint);
        }
        if ("BIND_COACH_SCATTER_P1".equalsIgnoreCase(entryScene) && !Boolean.TRUE.equals(scatterP1RealNameApprovedByManagerM)) {
            throw new BizException("防飞单红线③拦截：自聘业务招募带教外部散客P1须经直营经理M实名核验通过后方可激活6%带教奖");
        }
    }

    /** T62：外接系统商机 30min 首响倒计时扣分判定与超 24h 未跟进自动收回公海重派。 */
    public Map<String, Object> evaluateSystemLeadFirstResponseAndReclaim(
            Long customerId, LocalDateTime assignedAt, LocalDateTime firstContactAt, LocalDateTime now
    ) {
        if (firstContactAt == null) {
            long waitMinutes = Duration.between(assignedAt, now).toMinutes();
            boolean reclaim24h = waitMinutes >= 1440L;
            return Map.of(
                    "customerId", customerId,
                    "sla30mCompliant", waitMinutes <= 30L,
                    "reclaimedToPublicSeaForReassign", reclaim24h,
                    "waitMinutes", waitMinutes
            );
        }
        long respMinutes = Duration.between(assignedAt, firstContactAt).toMinutes();
        return Map.of(
                "customerId", customerId,
                "sla30mCompliant", respMinutes <= 30L,
                "reclaimedToPublicSeaForReassign", false,
                "responseMinutes", respMinutes
        );
    }

    /** T65：集团「知人(Zhiren)」HR HMAC-SHA256 签名计算与反向三单 Outbox 可靠重试投递网关。 */
    public ZhirenOutboxMessage dispatchOrEnqueueZhirenBill(
            String billType, // grade-change | process-kpi | commission-bill
            Map<String, Object> payload,
            String signingSecret,
            boolean simulateRemoteSuccess
    ) {
        String endpoint = "/api/zhiren/v1/mkt/" + billType;
        String json = MktV3PersistenceService.toJson(payload);
        String sig = hmacSha256Hex(signingSecret, json);
        String msgId = "ZR-MSG-" + UUID.randomUUID().toString().substring(0, 8);
        if (simulateRemoteSuccess) {
            return new ZhirenOutboxMessage(msgId, endpoint, json, sig, 0, "DELIVERED_ACK");
        }
        ZhirenOutboxMessage retryItem = new ZhirenOutboxMessage(msgId, endpoint, json, sig, 1, "QUEUED_OUTBOX_RETRY");
        zhirenOutboxQueue.offer(retryItem);
        return retryItem;
    }

    public int pendingZhirenOutboxSize() {
        return zhirenOutboxQueue.size();
    }

    /**
     * V3.1 阶段4：持久化 {@code crm_zhiren_outbox} 定时异步投递与死信重试批处理。
     * 支持通过 {@code zhyq.marketing.v3.zhiren.gateway-enabled=true} 或 {@code mkt.hr.provider=zhiren} 开启投递。
     * 正式回执必须对应消息号。远程未启用时队列留待配置验证。
     */
    public Map<String, Object> dispatchPendingZhirenOutboxBatch(int maxRetry) {
        if (zhirenOutboxMapper == null || !isZhirenDispatchEnabled() || payrollClient == null || !payrollClient.configured()) {
            return Map.of("scanned", 0, "delivered", 0, "retried", 0, "deadLetter", 0);
        }
        int limit = Math.max(1, maxRetry);
        LocalDateTime expiredLease = LocalDateTime.now().minusMinutes(5);
        List<V3Entities.ZhirenOutbox> pending = zhirenOutboxMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<V3Entities.ZhirenOutbox>()
                        .and(q -> q.eq(V3Entities.ZhirenOutbox::getSyncStatus, "QUEUED_RETRY")
                                .or(x -> x.eq(V3Entities.ZhirenOutbox::getSyncStatus, "SENDING")
                                        .lt(V3Entities.ZhirenOutbox::getUpdatedAt, expiredLease)))
                        .orderByAsc(V3Entities.ZhirenOutbox::getId).last("limit 20"));
        if (pending == null || pending.isEmpty()) {
            return Map.of("scanned", 0, "delivered", 0, "retried", 0, "deadLetter", 0);
        }
        int delivered = 0, retried = 0, dead = 0;
        for (V3Entities.ZhirenOutbox msg : pending) {
            var lease = LocalDateTime.now().withNano(0);
            int claimed = zhirenOutboxMapper.update(null,
                    new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<V3Entities.ZhirenOutbox>()
                            .eq(V3Entities.ZhirenOutbox::getId, msg.getId())
                            .eq(V3Entities.ZhirenOutbox::getSyncStatus, msg.getSyncStatus())
                            .eq(V3Entities.ZhirenOutbox::getUpdatedAt, msg.getUpdatedAt())
                            .set(V3Entities.ZhirenOutbox::getSyncStatus, "SENDING")
                            .set(V3Entities.ZhirenOutbox::getUpdatedAt, lease));
            if (claimed != 1) continue;
            String failure = null;
            try {
                payrollClient.deliver(msg);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            } catch (java.io.IOException | IllegalArgumentException ex) {
                failure = "知人回执校验或投递失败 " + ex.getClass().getSimpleName();
            }
            int retries = msg.getRetryCount() == null ? 0 : msg.getRetryCount();
            if (failure != null) retries++;
            String status = failure == null ? "DELIVERED_ACK" : retries >= limit ? "DEAD_LETTER" : "QUEUED_RETRY";
            int updated = zhirenOutboxMapper.update(null,
                    new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<V3Entities.ZhirenOutbox>()
                            .eq(V3Entities.ZhirenOutbox::getId, msg.getId())
                            .eq(V3Entities.ZhirenOutbox::getSyncStatus, "SENDING")
                            .eq(V3Entities.ZhirenOutbox::getUpdatedAt, lease)
                            .set(V3Entities.ZhirenOutbox::getSyncStatus, status)
                            .set(V3Entities.ZhirenOutbox::getRetryCount, retries)
                            .set(V3Entities.ZhirenOutbox::getLastError, failure)
                            .set(V3Entities.ZhirenOutbox::getUpdatedAt, LocalDateTime.now()));
            if (updated == 1) {
                if (failure == null) delivered++;
                else if (retries >= limit) dead++;
                else retried++;
            }
        }
        return Map.of("scanned", pending.size(), "delivered", delivered, "retried", retried, "deadLetter", dead);
    }

    /**
     * V3.1 阶段4：云仓理赔与 SLA 治理联动 —— 汇总该仓已确认背靠背理赔工单，计算应付结算直扣额与万单货损率，
     * 同步刷新云仓月度 S_wh 服务分与 S/A/B/C 流量开关。
     */
    @Transactional
    public Map<String, Object> applyClaimAndSlaGovernanceDeduction(
            Long warehouseId, String evalMonth, int totalMonthlyOrders, BigDecimal timely24hRate, BigDecimal erpOnlineRate
    ) {
        BigDecimal totalDeduct = BigDecimal.ZERO;
        int claimCount = 0;
        if (claimMapper != null) {
            List<V3Entities.WarehouseClaim> claims = claimMapper.selectList(
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<V3Entities.WarehouseClaim>()
                            .eq(V3Entities.WarehouseClaim::getWarehouseId, warehouseId));
            if (claims != null) {
                for (V3Entities.WarehouseClaim c : claims) {
                    if (c.getClaimAmount() != null && c.getClaimAmount().signum() > 0) {
                        totalDeduct = totalDeduct.add(c.getClaimAmount());
                        claimCount++;
                    }
                }
            }
        }
        BigDecimal claimPer10k = totalMonthlyOrders <= 0 ? BigDecimal.ZERO
                : BigDecimal.valueOf(claimCount).multiply(new BigDecimal("10000"))
                        .divide(BigDecimal.valueOf(totalMonthlyOrders), 3, java.math.RoundingMode.HALF_UP);
        V3WarehouseDispatchEngine.ServiceScoreResult score = persistenceService.evaluateAndSaveWarehouseScore(
                new V3WarehouseDispatchEngine.ServiceScoreInput(
                        warehouseId, evalMonth,
                        timely24hRate == null ? new BigDecimal("0.9920") : timely24hRate,
                        claimPer10k,
                        erpOnlineRate == null ? new BigDecimal("0.9980") : erpOnlineRate,
                        0, false, new BigDecimal("0.9600"), claimCount));
        return Map.of(
                "warehouseId", warehouseId,
                "evalMonth", evalMonth,
                "confirmedClaimCount", claimCount,
                "settlementDeductAmount", totalDeduct.setScale(2, java.math.RoundingMode.HALF_UP),
                "claimPer10k", claimPer10k,
                "updatedServiceScore", score.totalScore(),
                "updatedTierGrade", score.tierGrade(),
                "freezeNewLeads", score.freezeNewLeads()
        );
    }

    private boolean isZhirenDispatchEnabled() {
        return zhirenGatewayEnabled || "zhiren".equalsIgnoreCase(hrProvider == null ? "" : hrProvider.trim());
    }

    /**
     * 校验来自集团「知人(Zhiren)」HR 系统的入站回调 HMAC-SHA256 签名（恒定时间比对）。
     * 未配置 {@code zhyq.marketing.v3.zhiren.signing-secret} 或请求体/签名缺失时返回 {@code false}。
     */
    public boolean verifyInboundZhirenSignature(String rawPayload, String signatureHeader) {
        if (!StringUtils.hasText(zhirenSigningSecret)
                || rawPayload == null
                || !StringUtils.hasText(signatureHeader)) {
            return false;
        }
        String provided = signatureHeader.trim();
        if (provided.toLowerCase(Locale.ROOT).startsWith("sha256=")) {
            provided = provided.substring(7).trim();
        }
        String expected = hmacSha256Hex(zhirenSigningSecret.trim(), rawPayload);
        return java.security.MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                provided.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
    }

    public static String hmacSha256Hex(String secret, String message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            byte[] keyBytes = (StringUtils.hasText(secret) ? secret : "default-local-zhiren-secret")
                    .getBytes(StandardCharsets.UTF_8);
            mac.init(new SecretKeySpec(keyBytes, "HmacSHA256"));
            byte[] raw = mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(raw.length * 2);
            for (byte b : raw) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 签名计算失败", e);
        }
    }
}
