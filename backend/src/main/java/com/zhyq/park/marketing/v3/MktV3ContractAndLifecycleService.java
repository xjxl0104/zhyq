package com.zhyq.park.marketing.v3;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.entity.MktPromoter;
import com.zhyq.park.marketing.mapper.MktPromoterMapper;
import com.zhyq.park.marketing.v3.persistence.MktV3PersistenceService;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * V3.0 100%平台主签双通道、B级15天整改复测、15天平滑换仓/0等待违约强切、
 * 100%背靠背理赔穿透、五步退仓90天保护锁及人员异动承接真实数据库服务（第七、九、十、十一、十二章）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MktV3ContractAndLifecycleService {

    public static final String CHANNEL_SETTLE_PARK = "SETTLE_PARK";
    public static final String CHANNEL_SETTLE_TRUST_WH = "SETTLE_TRUST_WH";

    @org.springframework.beans.factory.annotation.Autowired
    private com.zhyq.park.marketing.mapper.MktServiceContractMapper serviceContracts;

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    private final V3Mappers.ContractV3ExtMapper contractExtMapper;
    private final V3Mappers.ContractSubWarehouseMapper subWhMapper;
    private final V3Mappers.WarehouseDispatchExtMapper whExtMapper;
    private final V3Mappers.WarehouseClaimMapper claimMapper;
    private final V3Mappers.WhInquiryShowingMapper showingMapper;
    private final V3Mappers.CommissionV3LedgerMapper ledgerMapper;
    private final V3Mappers.PromoterTrackExtMapper trackExtMapper;
    private final MktPromoterMapper promoterMapper;
    private final MktV3PersistenceService persistenceService;

    /**
     * 第七章 7.1 节：全面废除两方直签，强制 100% 平台主签并绑定双结算通道之一（SETTLE_PARK / SETTLE_TRUST_WH）。
     */
    @Transactional
    public V3Entities.ContractV3Ext bindMasterContractV3(
            Long contractId,
            String settleChannel,
            BigDecimal customerDeposit,
            BigDecimal stdOrderFactor,
            String leadSourceType,
            String chainTopology,
            Long internalOwnerId,
            Long mentorP4Id
    ) {
        if (!CHANNEL_SETTLE_PARK.equalsIgnoreCase(settleChannel)
                && !CHANNEL_SETTLE_TRUST_WH.equalsIgnoreCase(settleChannel)) {
            throw new BizException("主签红线拦截：V3.0已全面废除两方直签，必须100%由平台主签并选用 SETTLE_PARK 或 SETTLE_TRUST_WH 通道");
        }
        if (internalOwnerId == null || internalOwnerId <= 0) {
            throw new BizException("主合同必须绑定一名园区内部归口管家(internal_owner_id)");
        }
        BigDecimal factor = stdOrderFactor == null ? BigDecimal.ONE : stdOrderFactor;
        if (factor.compareTo(BigDecimal.ONE) < 0 || factor.compareTo(new BigDecimal("5.00")) > 0) {
            throw new BizException("大件重货标单折算系数须介于 1.00 ~ 5.00 之间");
        }

        long tenantId = 1L;
        if (serviceContracts != null) {
            var contract = serviceContracts.selectForUpdate(contractId);
            if (contract == null || !Integer.valueOf(1).equals(contract.getSignMode()))
                throw new BizException("找不到园区主签合同");
            tenantId = com.zhyq.park.marketing.quote.QuoteProjectAccess.requireTenant(jdbc, contract.getProjectId());
            if (!Objects.equals(tenantId, contract.getTenantId())) throw new BizException(403, "无权调整该合同计提配置");
        }
        V3Entities.ContractV3Ext existing = contractExtMapper.selectById(contractId);
        V3Entities.ContractV3Ext ext = existing == null ? new V3Entities.ContractV3Ext() : existing;
        ext.setContractId(contractId);
        ext.setTenantId(tenantId);
        ext.setSettleChannel(settleChannel.toUpperCase());
        ext.setCustomerDeposit(customerDeposit == null ? BigDecimal.ZERO : customerDeposit);
        ext.setStdOrderFactor(factor);
        ext.setLeadSourceType(StringUtils.hasText(leadSourceType) ? leadSourceType.toUpperCase() : "SELF");
        ext.setChainTopology(StringUtils.hasText(chainTopology) ? chainTopology.toUpperCase() : "P4_P1");
        ext.setInternalOwnerId(internalOwnerId);
        ext.setMentorP4Id(mentorP4Id);
        if (ext.getPlanChangeCountYear() == null) ext.setPlanChangeCountYear(0);
        ext.setUpdatedAt(LocalDateTime.now());

        if (existing == null) contractExtMapper.insert(ext);
        else contractExtMapper.updateById(ext);
        return ext;
    }

    /**
     * 第七章 7.1 节通道二切换：免重签主合同「一键收回切回园区统收(SETTLE_PARK)」，
     * 若旧仓超过 72 小时拒不退还客户未消耗预存余款，自动硬划旧仓履约保证金代偿转新仓。
     */
    @Transactional
    public Map<String, Object> reclaimTrustChannelToPark(
            Long contractId,
            Long oldWarehouseId,
            BigDecimal unreturnedPrepayAmount,
            int hoursElapsedSinceNotice
    ) {
        V3Entities.ContractV3Ext ext = contractExtMapper.selectById(contractId);
        if (ext == null) {
            throw new BizException("主合同 V3 扩展档案不存在: " + contractId);
        }
        contractExtMapper.update(null, new LambdaUpdateWrapper<V3Entities.ContractV3Ext>()
                .eq(V3Entities.ContractV3Ext::getContractId, contractId)
                .set(V3Entities.ContractV3Ext::getSettleChannel, CHANNEL_SETTLE_PARK)
                .set(V3Entities.ContractV3Ext::getUpdatedAt, LocalDateTime.now()));

        boolean depositDeducted = false;
        BigDecimal deductedAmt = BigDecimal.ZERO;
        if (unreturnedPrepayAmount != null && unreturnedPrepayAmount.signum() > 0 && hoursElapsedSinceNotice >= 72) {
            deductedAmt = deductWarehouseDepositForClaim(
                    contractId, oldWarehouseId, "UNRETURNED_PREPAY_72H", unreturnedPrepayAmount);
            depositDeducted = true;
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("contractId", contractId);
        res.put("newSettleChannel", CHANNEL_SETTLE_PARK);
        res.put("masterContractResignRequired", false);
        res.put("forceDeductedOldWhDeposit", depositDeducted);
        res.put("deductedAmount", deductedAmt);
        return res;
    }

    /**
     * 第十章 10.1 节：B 级预警限流仓提交《15天限期整改回执》后触发复测评分，达 80 分即解除新客冻结恢复 A 级派单。
     */
    @Transactional
    public V3WarehouseDispatchEngine.ServiceScoreResult submitBTierRectificationAndRetest(
            V3WarehouseDispatchEngine.ServiceScoreInput retestInput
    ) {
        return persistenceService.evaluateAndSaveWarehouseScore(retestInput);
    }

    /**
     * 第九章 9.1 节：平台主导「常规提前 15 天通知平滑换仓」（免重签主合同，原 P1~P4 归属 100% 不变）。
     */
    @Transactional
    public V3Entities.ContractSubWarehouse switchWarehouseSmooth15d(
            Long contractId, Long oldWarehouseId, Long newWarehouseId, Long newP0PromoterId,
            BigDecimal stdPrice, BigDecimal dealPrice, BigDecimal whCostFloor
    ) {
        subWhMapper.update(null, new LambdaUpdateWrapper<V3Entities.ContractSubWarehouse>()
                .eq(V3Entities.ContractSubWarehouse::getContractId, contractId)
                .eq(V3Entities.ContractSubWarehouse::getWarehouseId, oldWarehouseId)
                .set(V3Entities.ContractSubWarehouse::getSubStatus, "SWITCHED_OUT_15D"));

        V3Entities.ContractSubWarehouse next = persistenceService.addSubWarehouseInDb(
                contractId, newWarehouseId, newP0PromoterId, stdPrice, dealPrice, whCostFloor, true);
        next.setSwitchMode("SMOOTH_15D");
        next.setSwitchedFromWh(oldWarehouseId);
        subWhMapper.updateById(next);
        return next;
    }

    /**
     * 第七/九章：极端违约「0 等待立即强切」并从违约仓履约保证金硬划代偿移库/待发绩效。
     */
    @Transactional
    public Map<String, Object> forceSwitchWarehouseZeroWait(
            Long contractId, Long breachWarehouseId, Long newWarehouseId, Long newP0PromoterId,
            BigDecimal stdPrice, BigDecimal dealPrice, BigDecimal whCostFloor,
            BigDecimal compensationAmount, String breachReason
    ) {
        subWhMapper.update(null, new LambdaUpdateWrapper<V3Entities.ContractSubWarehouse>()
                .eq(V3Entities.ContractSubWarehouse::getContractId, contractId)
                .eq(V3Entities.ContractSubWarehouse::getWarehouseId, breachWarehouseId)
                .set(V3Entities.ContractSubWarehouse::getSubStatus, "BREACH_TERMINATED_0D"));

        whExtMapper.update(null, new LambdaUpdateWrapper<V3Entities.WarehouseDispatchExt>()
                .eq(V3Entities.WarehouseDispatchExt::getWarehouseId, breachWarehouseId)
                .set(V3Entities.WarehouseDispatchExt::getTierGrade, "C")
                .set(V3Entities.WarehouseDispatchExt::getDispatchWeight, BigDecimal.ZERO)
                .set(V3Entities.WarehouseDispatchExt::getFreezeNewLeads, 1));

        BigDecimal deducted = BigDecimal.ZERO;
        if (compensationAmount != null && compensationAmount.signum() > 0) {
            deducted = deductWarehouseDepositForClaim(contractId, breachWarehouseId,
                    "ZERO_WAIT_BREACH:" + breachReason, compensationAmount);
        }

        V3Entities.ContractSubWarehouse next = persistenceService.addSubWarehouseInDb(
                contractId, newWarehouseId, newP0PromoterId, stdPrice, dealPrice, whCostFloor, true);
        next.setSwitchMode("FORCE_0D_BREACH");
        next.setSwitchedFromWh(breachWarehouseId);
        subWhMapper.updateById(next);

        return Map.of(
                "contractId", contractId,
                "breachWarehouseId", breachWarehouseId,
                "newWarehouseId", newWarehouseId,
                "switchMode", "FORCE_0D_BREACH",
                "depositCompensated", deducted,
                "originalTeamPreserved", true
        );
    }

    /**
     * 第十一章 11.2 节：货损/错漏发/大促超时罚单「100% 背靠背理赔穿透」闭环（100% 扣责任云仓，零扣减平台与业务员）。
     */
    @Transactional
    public V3Entities.WarehouseClaim executeBackToBackClaim(
            Long contractId, Long warehouseId, String claimType, BigDecimal claimAmount, boolean deductFromDepositDirectly
    ) {
        if (claimAmount == null || claimAmount.signum() <= 0) {
            throw new BizException("背靠背理赔金额必须大于 0");
        }
        String deductSource = deductFromDepositDirectly ? "DEPOSIT_DIRECT" : "MONTHLY_SETTLEMENT_DIFF";
        if (deductFromDepositDirectly) {
            deductWarehouseDepositForClaim(contractId, warehouseId, claimType, claimAmount);
            List<V3Entities.WarehouseClaim> latest = claimMapper.selectList(
                    new LambdaQueryWrapper<V3Entities.WarehouseClaim>()
                            .eq(V3Entities.WarehouseClaim::getContractId, contractId)
                            .eq(V3Entities.WarehouseClaim::getWarehouseId, warehouseId)
                            .orderByDesc(V3Entities.WarehouseClaim::getId));
            if (!latest.isEmpty()) return latest.get(0);
        }
        V3Entities.WarehouseClaim claim = new V3Entities.WarehouseClaim();
        claim.setTenantId(resolveTenantId(contractId, warehouseId, null));
        claim.setClaimNo("CLM-" + System.currentTimeMillis());
        claim.setContractId(contractId);
        claim.setWarehouseId(warehouseId);
        claim.setClaimType(StringUtils.hasText(claimType) ? claimType : "CARGO_DAMAGE_SLA");
        claim.setClaimAmount(claimAmount);
        claim.setDeductSource(deductSource);
        claim.setClaimStatus("PENETRATED_DEDUCTED");
        claim.setCreatedAt(LocalDateTime.now());
        claimMapper.insert(claim);
        return claim;
    }

    /**
     * 第十一章 11.2 节：客户五步标准退仓清退状态机 + 退仓终止后「90天原团队归属延续保护锁」（防解约重签洗单）。
     */
    @Transactional
    public Map<String, Object> completeFiveStepWarehouseExit(
            Long contractId, boolean dualSignedClearanceConfirmed, LocalDateTime now
    ) {
        if (!dualSignedClearanceConfirmed) {
            throw new BizException("五步退仓清退拦截：须先完成停发盘点清库、结清末月费与理赔并双签《退仓货款两清确认单》后方可退押金归档");
        }
        LocalDateTime lockUntil = (now == null ? LocalDateTime.now() : now).plusDays(90);
        subWhMapper.update(null, new LambdaUpdateWrapper<V3Entities.ContractSubWarehouse>()
                .eq(V3Entities.ContractSubWarehouse::getContractId, contractId)
                .set(V3Entities.ContractSubWarehouse::getSubStatus, "TERMINATED"));
        contractExtMapper.update(null, new LambdaUpdateWrapper<V3Entities.ContractV3Ext>()
                .eq(V3Entities.ContractV3Ext::getContractId, contractId)
                .set(V3Entities.ContractV3Ext::getCustomerDeposit, BigDecimal.ZERO)
                .set(V3Entities.ContractV3Ext::getCooldownUntil, lockUntil)
                .set(V3Entities.ContractV3Ext::getUpdatedAt, LocalDateTime.now()));
        return Map.of(
                "contractId", contractId,
                "exitStatus", "TERMINATED",
                "depositRefundedInterestFree", true,
                "originalTeamRetentionUntil", lockUntil.toString()
        );
    }

    public boolean mustRetainOriginalTeamOnResign(Long previousContractId, LocalDateTime resignTime) {
        V3Entities.ContractV3Ext ext = contractExtMapper.selectById(previousContractId);
        if (ext == null || ext.getCooldownUntil() == null) return false;
        return ext.getCooldownUntil().isAfter(resignTime == null ? LocalDateTime.now() : resignTime);
    }

    /**
     * 第十章 10.2 节：ERP 新入仓货主统一信用代码与 180 天带看保护库自动比对防切单巡检器。
     */
    public List<V3Entities.WhInquiryShowing> detectSuspectedPoachingOrders(
            Long warehouseId, String creditCode, boolean hasSignedPlatformMasterContract, LocalDateTime now
    ) {
        if (hasSignedPlatformMasterContract || !StringUtils.hasText(creditCode)) {
            return List.of();
        }
        return showingMapper.selectList(new LambdaQueryWrapper<V3Entities.WhInquiryShowing>()
                .eq(V3Entities.WhInquiryShowing::getWarehouseId, warehouseId)
                .eq(V3Entities.WhInquiryShowing::getCreditCode, creditCode)
                .gt(V3Entities.WhInquiryShowing::getProtectUntil, now == null ? LocalDateTime.now() : now));
    }

    /**
     * 第十二章场景④：外部 P4 归口管家 2% + 2%Δ 切分（M 直管独享 100%；指派 D3+ 跟单按 D 75% [1.5%] + M 25% [0.5%]）及 20% 考评单量折算。
     */
    public Map<String, Object> calcButlerSplitAndOrderCredit(
            BigDecimal butlerPool1, BigDecimal butlerPool2,
            Long managerMId, Long assistantDId, String assistantGradeCode, int p4DailyStdOrders
    ) {
        BigDecimal totalButler = V3DualPoolEngine.round2(butlerPool1.add(butlerPool2));
        BigDecimal dShare = BigDecimal.ZERO;
        BigDecimal mShare = totalButler;
        if (assistantDId != null && assistantDId > 0) {
            V3DirectKpiAndHrEngine.assertQualifiedButlerAssistantD3Plus(assistantGradeCode);
            dShare = V3DualPoolEngine.round2(totalButler.multiply(new BigDecimal("0.75")));
            mShare = V3DualPoolEngine.round2(totalButler.subtract(dShare));
        }
        int kpiCreditedOrders = Math.round(p4DailyStdOrders * 0.20f);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("managerMId", managerMId);
        out.put("assistantDId", assistantDId);
        out.put("totalButlerAllowance", totalButler);
        out.put("assistantDShare_1_5Pct", dShare);
        out.put("managerMShare_0_5Pct", mShare);
        out.put("creditedQuarterlyDailyOrders_20Pct", kpiCreditedOrders);
        return out;
    }

    /**
     * 第九章表 9.2① & ②：外部正常退网(INACTIVE)组织上移 vs 违纪飞单刷单清退(BANNED)当日 00:00 斩断一切权益并冲销违规未发。
     */
    @Transactional
    public Map<String, Object> handlePersonnelExitTransition(
            Long promoterId, String exitType, Long parentPromoterId, String reason
    ) {
        if ("BANNED".equalsIgnoreCase(exitType)) {
            trackExtMapper.update(null, new LambdaUpdateWrapper<V3Entities.PromoterTrackExt>()
                    .eq(V3Entities.PromoterTrackExt::getPromoterId, promoterId)
                    .set(V3Entities.PromoterTrackExt::getEmploymentStatus, "BANNED"));
            promoterMapper.update(null, new LambdaUpdateWrapper<MktPromoter>()
                    .eq(MktPromoter::getId, promoterId)
                    .set(MktPromoter::getStatus, 0));
            int voidedRows = ledgerMapper.update(null, new LambdaUpdateWrapper<V3Entities.CommissionV3Ledger>()
                    .eq(V3Entities.CommissionV3Ledger::getPayeeId, promoterId)
                    .eq(V3Entities.CommissionV3Ledger::getHoldStatus, "HOLD_UNPAID")
                    .set(V3Entities.CommissionV3Ledger::getHoldStatus, "VOID_VIOLATION"));
            return Map.of("promoterId", promoterId, "exitType", "BANNED", "voidedUnpaidLedgerRows", voidedRows, "reason", String.valueOf(reason));
        }
        // INACTIVE 正常退网：下属自动上移挂载至原上级 parentPromoterId，已实收历史待发月底照常结清
        trackExtMapper.update(null, new LambdaUpdateWrapper<V3Entities.PromoterTrackExt>()
                .eq(V3Entities.PromoterTrackExt::getPromoterId, promoterId)
                .set(V3Entities.PromoterTrackExt::getEmploymentStatus, "INACTIVE"));
        int reparented = 0;
        if (parentPromoterId != null) {
            reparented = promoterMapper.update(null, new LambdaUpdateWrapper<MktPromoter>()
                    .eq(MktPromoter::getParentId, promoterId)
                    .set(MktPromoter::getParentId, parentPromoterId));
        }
        return Map.of("promoterId", promoterId, "exitType", "INACTIVE", "reparentedSubordinates", reparented);
    }

    private BigDecimal deductWarehouseDepositForClaim(
            Long contractId, Long warehouseId, String claimType, BigDecimal requestedAmount
    ) {
        V3Entities.WarehouseDispatchExt ext = whExtMapper.selectById(warehouseId);
        BigDecimal currentDep = (ext != null && ext.getDepositBalance() != null) ? ext.getDepositBalance() : BigDecimal.ZERO;
        BigDecimal deducted = currentDep.min(requestedAmount);
        BigDecimal remain = currentDep.subtract(deducted);
        if (ext != null) {
            whExtMapper.update(null, new LambdaUpdateWrapper<V3Entities.WarehouseDispatchExt>()
                    .eq(V3Entities.WarehouseDispatchExt::getWarehouseId, warehouseId)
                    .set(V3Entities.WarehouseDispatchExt::getDepositBalance, remain)
                    .set(remain.signum() <= 0, V3Entities.WarehouseDispatchExt::getFreezeNewLeads, 1));
        }
        V3Entities.WarehouseClaim claim = new V3Entities.WarehouseClaim();
        claim.setTenantId(resolveTenantId(contractId, warehouseId, ext));
        claim.setClaimNo("DEP-" + System.currentTimeMillis());
        claim.setContractId(contractId);
        claim.setWarehouseId(warehouseId);
        claim.setClaimType(claimType);
        claim.setClaimAmount(deducted);
        claim.setDeductSource("DEPOSIT_FORCE_DEDUCT");
        claim.setClaimStatus("DEDUCTED");
        claim.setCreatedAt(LocalDateTime.now());
        claimMapper.insert(claim);
        return deducted;
    }

    private long resolveTenantId(Long contractId, Long warehouseId, V3Entities.WarehouseDispatchExt existingExt) {
        if (existingExt != null && existingExt.getTenantId() != null) return existingExt.getTenantId();
        if (warehouseId != null && existingExt == null) {
            V3Entities.WarehouseDispatchExt whExt = whExtMapper.selectById(warehouseId);
            if (whExt != null && whExt.getTenantId() != null) return whExt.getTenantId();
        }
        if (contractId != null) {
            V3Entities.ContractV3Ext cExt = contractExtMapper.selectById(contractId);
            if (cExt != null && cExt.getTenantId() != null) return cExt.getTenantId();
            if (serviceContracts != null) {
                var c = serviceContracts.selectById(contractId);
                if (c != null && c.getTenantId() != null) return c.getTenantId();
            }
        }
        if (jdbc != null) {
            try {
                var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
                if (auth != null && auth.isAuthenticated() && auth.getName() != null && !"anonymousUser".equals(auth.getName())) {
                    List<Long> ids = jdbc.queryForList(
                            "SELECT tenant_id FROM sys_user WHERE username=? AND deleted=0 LIMIT 1",
                            Long.class, auth.getName());
                    if (!ids.isEmpty() && ids.get(0) != null) return ids.get(0);
                }
            } catch (Exception ignored) {}
        }
        return com.zhyq.park.common.config.MyMetaObjectHandler.DEFAULT_TENANT_ID;
    }
}
