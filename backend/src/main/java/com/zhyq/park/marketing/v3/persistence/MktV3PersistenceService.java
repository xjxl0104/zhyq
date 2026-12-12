package com.zhyq.park.marketing.v3.persistence;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.v3.V3DualPoolEngine;
import com.zhyq.park.marketing.v3.V3WarehouseDispatchEngine;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;

/**
 * 全国云仓 V3.0 真数据库持久化核心服务（对接 V138 ~ V141 全部扩展表）：
 * 覆盖云仓 S/A/B/C 落库、脱敏带看码 180d 锁、50:50 切单扣保证金、多仓扩仓、P4 工分年改 2 次锁、
 * 同客同日去重 LBS 拜访打卡、48h KPI 异常申诉与知人离职一键改派归口事务。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MktV3PersistenceService {

    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();

    private final V3Mappers.WarehouseDispatchExtMapper whExtMapper;
    private final V3Mappers.WarehouseMonthlyScoreMapper whScoreMapper;
    private final V3Mappers.WhInquiryShowingMapper showingMapper;
    private final V3Mappers.ContractV3ExtMapper contractExtMapper;
    private final V3Mappers.ContractSubWarehouseMapper subWhMapper;
    private final V3Mappers.CommissionV3LedgerMapper ledgerMapper;
    private final V3Mappers.PromoterTrackExtMapper trackExtMapper;
    private final V3Mappers.VisitCheckinMapper visitMapper;
    private final V3Mappers.ContractCommissionPlanMapper planMapper;
    private final V3Mappers.DirectKpiAppealReviewMapper appealMapper;
    private final V3Mappers.InternalDeviceMutexGuardMapper mutexMapper;
    private final JdbcTemplate jdbc;

    /** 新入驻过四关云仓初始化：默认赋 A 级 85.00 分（第十章 10.1 初始保护规则）。 */
    @Transactional
    public V3Entities.WarehouseDispatchExt ensureWarehouseInitialized(Long warehouseId, BigDecimal depositBalance) {
        V3Entities.WarehouseDispatchExt ext = whExtMapper.selectById(warehouseId);
        if (ext != null) return ext;
        ext = new V3Entities.WarehouseDispatchExt();
        ext.setWarehouseId(warehouseId);
        ext.setTenantId(1L);
        ext.setProjectId(1L);
        ext.setRegionCode("SOUTH_CN");
        ext.setCategoryTags("STD_PARCEL");
        ext.setDepositBalance(depositBalance == null ? BigDecimal.ZERO : depositBalance);
        ext.setServiceScore(new BigDecimal("85.00"));
        ext.setTierGrade("A");
        ext.setDispatchWeight(new BigDecimal("1.00"));
        ext.setFreezeNewLeads(depositBalance != null && depositBalance.signum() > 0 ? 0 : 1);
        ext.setErpPassed4gates(1);
        whExtMapper.insert(ext);
        return ext;
    }

    /** 核定云仓月度服务分并真实落库快照 + 同步更新派单权重与冻结阀门。 */
    @Transactional
    public V3WarehouseDispatchEngine.ServiceScoreResult evaluateAndSaveWarehouseScore(
            V3WarehouseDispatchEngine.ServiceScoreInput input) {
        V3WarehouseDispatchEngine.ServiceScoreResult res = V3WarehouseDispatchEngine.evaluateMonthlyScore(input);

        V3Entities.WarehouseMonthlyScore existing = whScoreMapper.selectOne(
                new LambdaQueryWrapper<V3Entities.WarehouseMonthlyScore>()
                        .eq(V3Entities.WarehouseMonthlyScore::getWarehouseId, input.warehouseId())
                        .eq(V3Entities.WarehouseMonthlyScore::getEvalMonth, input.evalMonth())
                        .last("LIMIT 1"));

        V3Entities.WarehouseMonthlyScore row = existing == null ? new V3Entities.WarehouseMonthlyScore() : existing;
        row.setWarehouseId(input.warehouseId());
        row.setTenantId(1L);
        row.setEvalMonth(input.evalMonth());
        row.setTimely24hRate(input.timely24hRate());
        row.setTimelyScore(res.timelyScore());
        row.setClaimPer10k(input.claimPer10k());
        row.setClaimScore(res.claimScore());
        row.setErpOnlineRate(input.erpOnlineRate());
        row.setOutageOver6hCnt(input.outageOver6hCount());
        row.setErpScore(res.erpScore());
        row.setP0Reply2hRate(input.p0Reply2hRate());
        row.setValidComplaintCnt(input.validComplaintCount());
        row.setP0Score(res.p0Score());
        row.setTotalScore(res.totalScore());
        row.setTierGrade(res.tierGrade());
        row.setRawEvidenceJson(toJson(res.drilldownEvidence()));
        row.setEvaluatedAt(LocalDateTime.now());

        if (existing == null) whScoreMapper.insert(row);
        else whScoreMapper.updateById(row);

        ensureWarehouseInitialized(input.warehouseId(), new BigDecimal("50000.00"));
        whExtMapper.update(null, new LambdaUpdateWrapper<V3Entities.WarehouseDispatchExt>()
                .eq(V3Entities.WarehouseDispatchExt::getWarehouseId, input.warehouseId())
                .set(V3Entities.WarehouseDispatchExt::getServiceScore, res.totalScore())
                .set(V3Entities.WarehouseDispatchExt::getTierGrade, res.tierGrade())
                .set(V3Entities.WarehouseDispatchExt::getDispatchWeight, res.dispatchWeight())
                .set(V3Entities.WarehouseDispatchExt::getFreezeNewLeads, res.freezeNewLeads() ? 1 : 0));
        return res;
    }

    /** 防飞单铁闸二：校验手机号、身份证摘要或设备指纹是否命中内部自聘员工互斥表（含离职 180 天冷却）。 */
    public void assertExternalRegistrationNotInternalMutex(String phone, String idCardHash, String deviceFingerprint) {
        LocalDateTime now = LocalDateTime.now();
        List<V3Entities.InternalDeviceMutexGuard> guards = mutexMapper.selectList(
                new LambdaQueryWrapper<V3Entities.InternalDeviceMutexGuard>()
                        .eq(V3Entities.InternalDeviceMutexGuard::getActiveGuard, 1)
                        .and(q -> {
                            q.eq(V3Entities.InternalDeviceMutexGuard::getPhoneHash, String.valueOf(phone));
                            if (StringUtils.hasText(idCardHash)) {
                                q.or().eq(V3Entities.InternalDeviceMutexGuard::getIdCardHash, idCardHash);
                            }
                            if (StringUtils.hasText(deviceFingerprint)) {
                                q.or().eq(V3Entities.InternalDeviceMutexGuard::getDeviceFingerprint, deviceFingerprint);
                            }
                        }));
        for (V3Entities.InternalDeviceMutexGuard g : guards) {
            if (g.getResignedCooldownUntil() == null || g.getResignedCooldownUntil().isAfter(now)) {
                throw new BizException("内部实名与设备互斥硬拦截：在职或离职未满180天自聘员工严禁注册/代报外部合作序列");
            }
        }
    }

    /** 创建脱敏询价单并真实落库 crm_wh_inquiry_showing。 */
    @Transactional
    public Map<String, Object> createMaskedInquiryInDb(Map<String, Object> body) {
        Long warehouseId = toLong(body.get("warehouseId"), 0L);
        Long customerId = toLong(body.get("customerId"), 0L);
        Long promoterId = toLong(body.get("promoterId"), 0L);
        if (warehouseId <= 0 || customerId <= 0 || promoterId <= 0) {
            throw new BizException(400, "询价须指定真实仓库、客户和业务员");
        }
        // V3.1 阶段1：S/A 仓硬门槛过滤（仅允许已过ERP四关、保证金>0、未限流且评级为S/A的云仓接新询价）
        V3Entities.WarehouseDispatchExt whExt = whExtMapper.selectById(warehouseId);
        if (whExt == null) throw new BizException(400, "该仓尚未完成准入登记");
        boolean erpOk = Integer.valueOf(1).equals(whExt.getErpPassed4gates());
        boolean depOk = whExt.getDepositBalance() != null && whExt.getDepositBalance().signum() > 0;
        boolean notFrozen = !Integer.valueOf(1).equals(whExt.getFreezeNewLeads());
        boolean tierOk = "S".equalsIgnoreCase(whExt.getTierGrade()) || "A".equalsIgnoreCase(whExt.getTierGrade());
        if (!erpOk || !depOk || !notFrozen || !tierOk) {
            throw new BizException(400, "派单过滤拦截：云仓 #" + warehouseId
                    + " 未同时满足 ERP四关/保证金>0/未限流/S或A级（当前评级 " + whExt.getTierGrade() + "），暂停分配新客户询价");
        }
        boolean signed = false; // 新询价始终脱敏，不能使用客户端声明的签约状态。
        Map<String, Object> view = V3WarehouseDispatchEngine.buildInquiryViewForWarehouse(body, signed);
        String inquiryNo = "INQ-" + System.currentTimeMillis() + "-" + (100 + new Random().nextInt(900));
        String showingCode = "SC-" + YearMonth.now().toString().replace("-", "") + "-" + (1000 + new Random().nextInt(9000));

        V3Entities.WhInquiryShowing entity = new V3Entities.WhInquiryShowing();
        entity.setTenantId(whExt.getTenantId());
        entity.setInquiryNo(inquiryNo);
        entity.setCustomerId(customerId);
        entity.setCreditCode(String.valueOf(body.getOrDefault("creditCode", "UNSET-" + inquiryNo)));
        entity.setWarehouseId(warehouseId);
        entity.setPromoterId(promoterId);
        entity.setInternalOwnerId(body.get("internalOwnerId") == null ? null : toLong(body.get("internalOwnerId"), null));
        entity.setMaskedPayload(toJson(view));
        entity.setShowingCode(showingCode);
        entity.setUnmaskedAfterSign(signed ? 1 : 0);
        entity.setPoachStatus("NORMAL");
        entity.setForfeitedDeposit(BigDecimal.ZERO);
        entity.setPromoterCompAmount(BigDecimal.ZERO);
        entity.setPlatformRiskAmount(BigDecimal.ZERO);
        entity.setCreatedAt(LocalDateTime.now());
        showingMapper.insert(entity);

        view.put("id", entity.getId());
        view.put("inquiryNo", inquiryNo);
        view.put("showingCode", showingCode);
        return view;
    }

    /** P0 现场扫码核销电子带看码，真实更新 crm_wh_inquiry_showing 锁死 180 天禁私接保护期并置位 p0_real_confirmed=1。 */
    @Transactional
    public V3WarehouseDispatchEngine.ShowingLockResult scanShowingCodeInDb(String showingCode, Long p0UserId) {
        V3WarehouseDispatchEngine.ShowingLockResult lock = V3WarehouseDispatchEngine.confirmShowingScan(showingCode, LocalDateTime.now());
        showingMapper.update(null, new LambdaUpdateWrapper<V3Entities.WhInquiryShowing>()
                .eq(V3Entities.WhInquiryShowing::getShowingCode, showingCode)
                .set(V3Entities.WhInquiryShowing::getP0ScanUserId, p0UserId)
                .set(V3Entities.WhInquiryShowing::getP0ScannedAt, lock.scannedAt())
                .set(V3Entities.WhInquiryShowing::getP0RealConfirmed, 1)
                .set(V3Entities.WhInquiryShowing::getProtectUntil, lock.protectUntil()));
        return lock;
    }

    /** 私接切单违约重罚真实事务：100% 扣空云仓保证金并冻结拉黑，50% 写入原业务员直赔台账，50% 入平台风控池。 */
    @Transactional
    public V3WarehouseDispatchEngine.PoachPenaltyResult executePoachPenaltyInDb(
            Long warehouseId, Long inquiryId, BigDecimal fallbackDeposit) {
        V3Entities.WarehouseDispatchExt ext = whExtMapper.selectById(warehouseId);
        BigDecimal dep = (ext != null && ext.getDepositBalance() != null && ext.getDepositBalance().signum() > 0)
                ? ext.getDepositBalance()
                : fallbackDeposit;
        V3WarehouseDispatchEngine.PoachPenaltyResult pen = V3WarehouseDispatchEngine.executePoachPenalty(dep);

        if (ext != null) {
            whExtMapper.update(null, new LambdaUpdateWrapper<V3Entities.WarehouseDispatchExt>()
                    .eq(V3Entities.WarehouseDispatchExt::getWarehouseId, warehouseId)
                    .set(V3Entities.WarehouseDispatchExt::getDepositBalance, BigDecimal.ZERO)
                    .set(V3Entities.WarehouseDispatchExt::getTierGrade, "C")
                    .set(V3Entities.WarehouseDispatchExt::getDispatchWeight, BigDecimal.ZERO)
                    .set(V3Entities.WarehouseDispatchExt::getFreezeNewLeads, 1));
        }

        Long promoterId = 1L;
        if (inquiryId != null) {
            V3Entities.WhInquiryShowing inq = showingMapper.selectById(inquiryId);
            if (inq != null) {
                promoterId = inq.getPromoterId();
                showingMapper.update(null, new LambdaUpdateWrapper<V3Entities.WhInquiryShowing>()
                        .eq(V3Entities.WhInquiryShowing::getId, inquiryId)
                        .set(V3Entities.WhInquiryShowing::getPoachStatus, "PENALIZED_BLACKLISTED")
                        .set(V3Entities.WhInquiryShowing::getForfeitedDeposit, pen.forfeitedDeposit())
                        .set(V3Entities.WhInquiryShowing::getPromoterCompAmount, pen.promoterCompensation50Pct())
                        .set(V3Entities.WhInquiryShowing::getPlatformRiskAmount, pen.platformRiskPool50Pct()));
            }
        }

        // 生成 50% 原报备业务员防切单直赔流水（已由保证金实扣到账，直接标记 CUSTOMER_PAID 可发放）
        V3Entities.CommissionV3Ledger compRow = new V3Entities.CommissionV3Ledger();
        compRow.setTenantId(1L);
        compRow.setBizDate(LocalDate.now());
        compRow.setSettleMonth(YearMonth.now().toString());
        compRow.setContractId(0L);
        compRow.setWarehouseId(warehouseId == null ? 0L : warehouseId);
        compRow.setPayeeRole("ANTI_POACH_COMP");
        compRow.setPayeeId(promoterId);
        compRow.setPoolType("DEPOSIT_FORFEIT_50PCT");
        compRow.setAmount(pen.promoterCompensation50Pct());
        compRow.setHoldStatus("CUSTOMER_PAID");
        compRow.setCalcTraceJson(toJson(Map.of("forfeitedDeposit", pen.forfeitedDeposit(), "split", "50:50")));
        compRow.setCreatedAt(LocalDateTime.now());
        ledgerMapper.insert(compRow);

        return pen;
    }

    /** 存量主合同免重签追加启用全国分仓真实落库（含 P_deal < P_std 时标记 75% 仓主待批状态）。 */
    @Transactional
    public V3Entities.ContractSubWarehouse addSubWarehouseInDb(
            Long contractId, Long warehouseId, Long p0PromoterId,
            BigDecimal stdPrice, BigDecimal dealPrice, BigDecimal whCostFloor, Boolean whLowPriceApproved) {
        V3WarehouseDispatchEngine.assertPositiveDispatchMargin(dealPrice, stdPrice, whCostFloor);
        boolean isDiscount = dealPrice.compareTo(stdPrice) < 0;
        int approvedFlag = (!isDiscount || Boolean.TRUE.equals(whLowPriceApproved)) ? 1 : 0;

        V3Entities.ContractSubWarehouse existing = subWhMapper.selectOne(
                new LambdaQueryWrapper<V3Entities.ContractSubWarehouse>()
                        .eq(V3Entities.ContractSubWarehouse::getContractId, contractId)
                        .eq(V3Entities.ContractSubWarehouse::getWarehouseId, warehouseId)
                        .last("LIMIT 1"));

        V3Entities.ContractSubWarehouse sub = existing == null ? new V3Entities.ContractSubWarehouse() : existing;
        sub.setTenantId(1L);
        sub.setContractId(contractId);
        sub.setWarehouseId(warehouseId);
        sub.setP0PromoterId(p0PromoterId == null ? warehouseId : p0PromoterId); // 无子员工时默认仓主兼任兜底
        sub.setStdPriceSnapshot(stdPrice);
        sub.setDealPrice(dealPrice);
        sub.setFixedDelta(dealPrice.subtract(stdPrice).max(BigDecimal.ZERO));
        sub.setWhCostFloor(whCostFloor);
        sub.setLowPriceApproved(approvedFlag);
        sub.setSubStatus(approvedFlag == 1 ? "ACTIVE" : "PENDING_WH_OWNER_75PCT");
        sub.setEffectiveAt(LocalDateTime.now());

        if (existing == null) subWhMapper.insert(sub);
        else subWhMapper.updateById(sub);
        return sub;
    }

    /**
     * 第五章 5.4/5.5 负责 P4 工分配置四道锁持久化：
     * 1. 首次建档配价即时 ACTIVE，不消耗年度 2 次修改额度；
     * 2. 已有 ACTIVE 方案后提交修改存为 PENDING_NEXT_MONTH（次月 1 号生效），同月反复改草稿仅计 1 次；
     * 3. 若下调任一成员比例，必须填写 downwardReason；
     * 4. 单份合同单个自然年内最多自主提交修改 2 次，超限硬拦截。
     */
    @Transactional
    public V3Entities.ContractCommissionPlan saveOrScheduleCommissionPlan(
            Long contractId, Long ownerP4Id, String topology,
            Map<String, BigDecimal> weightsPct, String downwardReason, YearMonth nowMonth) {
        BigDecimal nonP4Sum = BigDecimal.ZERO;
        for (Map.Entry<String, BigDecimal> e : weightsPct.entrySet()) {
            if (!"P4".equalsIgnoreCase(e.getKey())) nonP4Sum = nonP4Sum.add(e.getValue());
        }
        if (nonP4Sum.compareTo(new BigDecimal("100")) > 0) {
            throw new BizException("项目组专员分成之和不能超过 100%");
        }

        V3Entities.ContractCommissionPlan active = planMapper.selectOne(
                new LambdaQueryWrapper<V3Entities.ContractCommissionPlan>()
                        .eq(V3Entities.ContractCommissionPlan::getContractId, contractId)
                        .eq(V3Entities.ContractCommissionPlan::getPlanStatus, "ACTIVE")
                        .last("LIMIT 1"));

        if (active == null) {
            V3Entities.ContractCommissionPlan first = new V3Entities.ContractCommissionPlan();
            first.setTenantId(1L);
            first.setContractId(contractId);
            first.setOwnerP4Id(ownerP4Id);
            first.setChainTopology(topology);
            first.setMemberWeightsJson(toJson(weightsPct));
            first.setPlanStatus("ACTIVE");
            first.setEffectiveMonth(nowMonth.toString());
            first.setIsInitialPlan(1);
            first.setChangeYear(nowMonth.getYear());
            first.setCreatedAt(LocalDateTime.now());
            planMapper.insert(first);
            return first;
        }

        // 检查是否存在成员分成比例被下调
        Map<String, BigDecimal> oldWeights = parseWeights(active.getMemberWeightsJson());
        boolean anyDownward = false;
        for (Map.Entry<String, BigDecimal> oldEntry : oldWeights.entrySet()) {
            if ("P4".equalsIgnoreCase(oldEntry.getKey())) continue;
            BigDecimal newVal = weightsPct.getOrDefault(oldEntry.getKey(), BigDecimal.ZERO);
            if (newVal.compareTo(oldEntry.getValue()) < 0) {
                anyDownward = true;
                break;
            }
        }
        if (anyDownward && !StringUtils.hasText(downwardReason)) {
            throw new BizException("下调项目成员分成比例时，必须填写调整原因以便系统发送变更通知");
        }

        String nextMonthStr = nowMonth.plusMonths(1).toString();
        V3Entities.ContractCommissionPlan pending = planMapper.selectOne(
                new LambdaQueryWrapper<V3Entities.ContractCommissionPlan>()
                        .eq(V3Entities.ContractCommissionPlan::getContractId, contractId)
                        .eq(V3Entities.ContractCommissionPlan::getPlanStatus, "PENDING_NEXT_MONTH")
                        .eq(V3Entities.ContractCommissionPlan::getEffectiveMonth, nextMonthStr)
                        .last("LIMIT 1"));

        if (pending != null) {
            // 次月 1 号前反复更新同一待生效草稿计为同 1 次，不额外扣减额度
            pending.setChainTopology(topology);
            pending.setMemberWeightsJson(toJson(weightsPct));
            pending.setDownwardReason(downwardReason);
            pending.setUpdatedAt(LocalDateTime.now());
            planMapper.updateById(pending);
            return pending;
        }

        long usedChangesThisYear = planMapper.selectCount(
                new LambdaQueryWrapper<V3Entities.ContractCommissionPlan>()
                        .eq(V3Entities.ContractCommissionPlan::getContractId, contractId)
                        .eq(V3Entities.ContractCommissionPlan::getIsInitialPlan, 0)
                        .eq(V3Entities.ContractCommissionPlan::getChangeYear, nowMonth.getYear()));
        if (usedChangesThisYear >= 2) {
            throw new BizException("本合同当年自主修改已达2次上限，请联系园区超级管理员审批调整");
        }

        V3Entities.ContractCommissionPlan nextPlan = new V3Entities.ContractCommissionPlan();
        nextPlan.setTenantId(1L);
        nextPlan.setContractId(contractId);
        nextPlan.setOwnerP4Id(ownerP4Id);
        nextPlan.setChainTopology(topology);
        nextPlan.setMemberWeightsJson(toJson(weightsPct));
        nextPlan.setPlanStatus("PENDING_NEXT_MONTH");
        nextPlan.setEffectiveMonth(nextMonthStr);
        nextPlan.setIsInitialPlan(0);
        nextPlan.setChangeYear(nowMonth.getYear());
        nextPlan.setDownwardReason(downwardReason);
        nextPlan.setCreatedAt(LocalDateTime.now());
        planMapper.insert(nextPlan);
        return nextPlan;
    }

    /** 每月 1 日 00:01 扫描当月预约工分方案原子切换为 ACTIVE，旧方案归档为 ARCHIVED。 */
    @Transactional
    public int switchPendingPlansOnMonthFirst(String targetMonth) {
        List<V3Entities.ContractCommissionPlan> pendings = planMapper.selectList(
                new LambdaQueryWrapper<V3Entities.ContractCommissionPlan>()
                        .eq(V3Entities.ContractCommissionPlan::getPlanStatus, "PENDING_NEXT_MONTH")
                        .eq(V3Entities.ContractCommissionPlan::getEffectiveMonth, targetMonth));
        int switched = 0;
        for (V3Entities.ContractCommissionPlan p : pendings) {
            planMapper.update(null, new LambdaUpdateWrapper<V3Entities.ContractCommissionPlan>()
                    .eq(V3Entities.ContractCommissionPlan::getContractId, p.getContractId())
                    .eq(V3Entities.ContractCommissionPlan::getPlanStatus, "ACTIVE")
                    .set(V3Entities.ContractCommissionPlan::getPlanStatus, "ARCHIVED"));
            planMapper.update(null, new LambdaUpdateWrapper<V3Entities.ContractCommissionPlan>()
                    .eq(V3Entities.ContractCommissionPlan::getId, p.getId())
                    .set(V3Entities.ContractCommissionPlan::getPlanStatus, "ACTIVE"));
            switched++;
        }
        return switched;
    }

    /** LBS 外勤签到真实落库，并返回当月「同客同日仅计 1 次且距离 <=500m」的有效拜访家次。 */
    @Transactional
    public Map<String, Object> recordVisitCheckinInDb(
            Long promoterId, String customerName, String lbsAddress,
            int distanceM, String photoUrl, String summary, Long coManagerId) {
        if (!StringUtils.hasText(photoUrl)) {
            throw new BizException("必须上传实时拍摄的客户门头水印照");
        }
        V3Entities.VisitCheckin v = new V3Entities.VisitCheckin();
        v.setTenantId(1L);
        v.setPromoterId(promoterId);
        v.setCustomerName(StringUtils.hasText(customerName) ? customerName.trim() : "未命名拜访企业");
        v.setLbsAddress(StringUtils.hasText(lbsAddress) ? lbsAddress : "定位地址已存证");
        v.setLbsDistanceM(distanceM);
        v.setPhotoWatermarkUrl(photoUrl);
        v.setVisitSummary(StringUtils.hasText(summary) ? summary : "常规外勤跟进");
        v.setCoManagerId(coManagerId);
        v.setCoConfirmed(coManagerId != null ? 1 : 0);
        v.setCheckinAt(LocalDateTime.now());
        visitMapper.insert(v);

        int distinctValidCount = countDistinctValidVisitsInMonth(promoterId, YearMonth.now());
        boolean validFence = distanceM <= 500;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("checkinId", v.getId());
        out.put("lbsDistanceM", distanceM);
        out.put("validForProcessKpi", validFence);
        out.put("fenceVerdict", validFence ? "NORMAL_WITHIN_500M" : "ABNORMAL_OVER_500M_EXCLUDED");
        out.put("coManagerInvited", coManagerId != null);
        out.put("monthDistinctValidVisits", distinctValidCount);
        out.put("checkinTime", v.getCheckinAt().toString());
        return out;
    }

    /** 表 13.1：统计某自聘业务员指定月份内 LBS<=500m 且按(客户名, 自然日)去重后的有效拜访家次。 */
    public int countDistinctValidVisitsInMonth(Long promoterId, YearMonth ym) {
        LocalDateTime start = ym.atDay(1).atStartOfDay();
        LocalDateTime end = ym.plusMonths(1).atDay(1).atStartOfDay();
        List<V3Entities.VisitCheckin> list = visitMapper.selectList(
                new LambdaQueryWrapper<V3Entities.VisitCheckin>()
                        .eq(V3Entities.VisitCheckin::getPromoterId, promoterId)
                        .le(V3Entities.VisitCheckin::getLbsDistanceM, 500)
                        .ge(V3Entities.VisitCheckin::getCheckinAt, start)
                        .lt(V3Entities.VisitCheckin::getCheckinAt, end));
        Set<String> uniqueClientDay = new HashSet<>();
        for (V3Entities.VisitCheckin item : list) {
            LocalDate day = item.getCheckinAt() == null ? LocalDate.now() : item.getCheckinAt().toLocalDate();
            uniqueClientDay.add(item.getCustomerName() + "|" + day);
        }
        return uniqueClientDay.size();
    }

    /** 知人 HR 离职事件真实数据库交接事务：置 RESIGNED 并批量把名下散客 P1 及外部 P4 的 internal_owner_id 移交接替人。 */
    @Transactional
    public int reassignInternalOwnerOnResignInDb(String zhirenEmpNo, Long departedPromoterId, Long replacementOwnerId) {
        if (departedPromoterId != null) {
            trackExtMapper.update(null, new LambdaUpdateWrapper<V3Entities.PromoterTrackExt>()
                    .eq(V3Entities.PromoterTrackExt::getPromoterId, departedPromoterId)
                    .set(V3Entities.PromoterTrackExt::getEmploymentStatus, "RESIGNED"));
        } else if (StringUtils.hasText(zhirenEmpNo)) {
            trackExtMapper.update(null, new LambdaUpdateWrapper<V3Entities.PromoterTrackExt>()
                    .eq(V3Entities.PromoterTrackExt::getZhirenEmpNo, zhirenEmpNo)
                    .set(V3Entities.PromoterTrackExt::getEmploymentStatus, "RESIGNED"));
        }
        if (departedPromoterId != null && replacementOwnerId != null) {
            int movedPromoters = trackExtMapper.update(null, new LambdaUpdateWrapper<V3Entities.PromoterTrackExt>()
                    .eq(V3Entities.PromoterTrackExt::getInternalOwnerId, departedPromoterId)
                    .set(V3Entities.PromoterTrackExt::getInternalOwnerId, replacementOwnerId));
            contractExtMapper.update(null, new LambdaUpdateWrapper<V3Entities.ContractV3Ext>()
                    .eq(V3Entities.ContractV3Ext::getInternalOwnerId, departedPromoterId)
                    .set(V3Entities.ContractV3Ext::getInternalOwnerId, replacementOwnerId));
            return movedPromoters;
        }
        return 0;
    }

    public Map<String, BigDecimal> resolveWeightsForContractAndMonth(Long contractId, String bizMonth, String defaultTopology) {
        List<V3Entities.ContractCommissionPlan> plans = planMapper.selectList(
                new LambdaQueryWrapper<V3Entities.ContractCommissionPlan>()
                        .eq(V3Entities.ContractCommissionPlan::getContractId, contractId)
                        .le(V3Entities.ContractCommissionPlan::getEffectiveMonth, bizMonth)
                        .in(V3Entities.ContractCommissionPlan::getPlanStatus, "ACTIVE", "ARCHIVED")
                        .orderByDesc(V3Entities.ContractCommissionPlan::getEffectiveMonth)
                        .orderByDesc(V3Entities.ContractCommissionPlan::getId));
        if (!plans.isEmpty()) {
            Map<String, BigDecimal> parsed = parseWeights(plans.get(0).getMemberWeightsJson());
            if (!parsed.isEmpty()) return parsed;
        }
        return V3DualPoolEngine.defaultTeamWeights(defaultTopology);
    }

    public List<V3Entities.ContractSubWarehouse> listActiveSubWarehouses(Long contractId) {
        return subWhMapper.selectList(new LambdaQueryWrapper<V3Entities.ContractSubWarehouse>()
                .eq(V3Entities.ContractSubWarehouse::getContractId, contractId));
    }

    @SuppressWarnings("unchecked")
    public static Map<String, BigDecimal> parseWeights(String json) {
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        if (!StringUtils.hasText(json)) return out;
        try {
            Map<String, Object> raw = JSON.readValue(json, Map.class);
            for (Map.Entry<String, Object> e : raw.entrySet()) {
                out.put(e.getKey().toUpperCase(), new BigDecimal(String.valueOf(e.getValue())));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static String toJson(Object obj) {
        try {
            return JSON.writeValueAsString(obj);
        } catch (Exception e) {
            return "{}";
        }
    }

    private static Long toLong(Object val, Long fallback) {
        if (val == null) return fallback;
        try {
            return Long.valueOf(String.valueOf(val));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
