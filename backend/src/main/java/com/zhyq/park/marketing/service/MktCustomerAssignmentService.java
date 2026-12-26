package com.zhyq.park.marketing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.crm.entity.Customer;
import com.zhyq.park.crm.mapper.CustomerMapper;
import com.zhyq.park.marketing.entity.MktPublicSeaMeta;
import com.zhyq.park.marketing.entity.MktServiceContract;
import com.zhyq.park.marketing.entity.MktWarehouse;
import com.zhyq.park.marketing.mapper.MktPublicSeaMetaMapper;
import com.zhyq.park.marketing.mapper.MktServiceContractMapper;
import com.zhyq.park.marketing.mapper.MktWarehouseMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** 客户分派与合同共享一份业务归属；意向字段、ERP货主映射均不授予商家客户权限。 */
@Service
@RequiredArgsConstructor
public class MktCustomerAssignmentService {
    public static final int UNASSIGNED = 0;
    public static final int PENDING = 1;
    public static final int ACCEPTED = 2;
    public static final int REJECTED = 3;
    public static final String REBATE_BULK_5000 = "BULK_5000";
    public static final String REBATE_STANDARD = "STANDARD";
    public static final String REBATE_STRATEGIC = "STRATEGIC";
    public static final BigDecimal REBATE_PRICE_BULK_5000 = new BigDecimal("0.100");
    public static final BigDecimal REBATE_PRICE_STANDARD = new BigDecimal("0.150");
    private static final BigDecimal MAX_REBATE_AMOUNT = new BigDecimal("99999999999.999");
    private final CustomerMapper customers;
    private final MktWarehouseMapper warehouses;
    private final MktServiceContractMapper contracts;
    private final MktAuditService audit;
    private final MktCustomerProgressService progress;

    /** 非构造注入保持存量单测兼容；合同签约生效时同步完结公海状态释放专员在跟名额。 */
    @Autowired(required = false)
    private MktPublicSeaMetaMapper seaMetas;
    @Autowired
    private com.zhyq.park.marketing.open.ErpConnectionService erpConnections;

    void setSeaMetas(MktPublicSeaMetaMapper seaMetas) {
        this.seaMetas = seaMetas;
    }

    /** 派单准入开关：默认关闭。开启后承接仓须同时满足准入四关、实缴保证金、未冻结新客、S 或 A 级。 */
    @org.springframework.beans.factory.annotation.Value("${zhyq.marketing.v31.dispatch-gate-enabled:false}")
    private boolean dispatchGateEnabled;

    @Autowired(required = false)
    private com.zhyq.park.marketing.v3.persistence.V3Mappers.WarehouseDispatchExtMapper dispatchExtMapper;

    public MktWarehouse requireAvailableWarehouse(Long warehouseId, Long projectId) {
        if (warehouseId == null || warehouseId <= 0) throw new BizException(400, "请选择承接云仓");
        MktWarehouse warehouse = warehouses.selectForUpdate(warehouseId);
        if (warehouse == null || !Integer.valueOf(MktWarehouseOnboardingService.JS_ONLINE).equals(warehouse.getJoinStatus())) {
            throw new BizException(409, "云仓不存在或尚未上线，不能接收客户");
        }
        if (!MktWarehouseOnboardingService.isYunshanMode(warehouse.getOrderMode()) && !Integer.valueOf(MktWarehouseOnboardingService.ERP_LIVE).equals(warehouse.getErpStatus())) {
            throw new BizException(409, "云仓尚未配置可用订单模式，请先选择人工导入或完成 ERP 接入");
        }
        if (erpConnections != null && !erpConnections.canDispatch(warehouse, LocalDateTime.now())) {
            throw new BizException(409, "正式 ERP 心跳已失效，暂停派发新客户");
        }
        if (dispatchGateEnabled) {
            // 与询价入口同一道准入：评级为 B 或 C、被冻结新客、未实缴保证金或未过准入四关的仓不能承接新客户
            if (dispatchExtMapper == null) throw new BizException(503, "云仓准入数据不可用，暂不能分派客户");
            var ext = dispatchExtMapper.selectById(warehouseId);
            if (ext == null) throw new BizException(409, "云仓尚未完成准入登记，不能接收客户");
            boolean yunshan = MktWarehouseOnboardingService.isYunshanMode(warehouse.getOrderMode());
            boolean gates = yunshan || Integer.valueOf(1).equals(ext.getErpPassed4gates());
            boolean deposit = ext.getDepositBalance() != null && ext.getDepositBalance().signum() > 0;
            boolean notFrozen = ext.getFreezeNewLeads() == null || ext.getFreezeNewLeads() == 0;
            String tier = ext.getTierGrade() == null ? "" : ext.getTierGrade().trim().toUpperCase(java.util.Locale.ROOT);
            if (!gates || !deposit || !notFrozen || !("S".equals(tier) || "A".equals(tier))) {
                throw new BizException(409, "派单准入拦截：云仓 #" + warehouseId
                        + " 须同时满足准入四关、实缴保证金、未冻结新客、S 或 A 级（当前评级 " + (tier.isEmpty() ? "未评定" : tier)
                        + "），暂不能分派新客户");
            }
        }
        if (projectId != null && warehouse.getProjectId() != null && !projectId.equals(warehouse.getProjectId())) {
            throw new BizException(403, "不能跨园区分派客户");
        }
        return warehouse;
    }

    /**
     * V3.1 派单候选云仓过滤与排序：
     * 开启 dispatchGateEnabled 时，仅保留 crm_warehouse_dispatch_ext.freeze_new_leads=0、保证金>0、
     * 过准入四关且 tier_grade IN ('S','A') 的云仓，并按 S 级优先（dispatch_weight 降序、service_score 降序）排序。
     */
    public java.util.List<MktWarehouse> filterAndSortDispatchWarehouses(java.util.List<MktWarehouse> candidates) {
        if (candidates == null || candidates.isEmpty()) return java.util.List.of();
        java.util.List<MktWarehouse> online = new java.util.ArrayList<>();
        for (MktWarehouse w : candidates) {
            if (w == null || !Integer.valueOf(MktWarehouseOnboardingService.JS_ONLINE).equals(w.getJoinStatus())) continue;
            if (!MktWarehouseOnboardingService.isYunshanMode(w.getOrderMode())
                    && !Integer.valueOf(MktWarehouseOnboardingService.ERP_LIVE).equals(w.getErpStatus())) continue;
            if (erpConnections != null && !erpConnections.canDispatch(w, LocalDateTime.now())) continue;
            online.add(w);
        }
        if (!dispatchGateEnabled || dispatchExtMapper == null) {
            return online;
        }
        java.util.List<Long> ids = online.stream().map(MktWarehouse::getId).filter(Objects::nonNull).toList();
        if (ids.isEmpty()) return java.util.List.of();
        Map<Long, com.zhyq.park.marketing.v3.persistence.V3Entities.WarehouseDispatchExt> extMap = new HashMap<>();
        java.util.List<com.zhyq.park.marketing.v3.persistence.V3Entities.WarehouseDispatchExt> exts = dispatchExtMapper.selectBatchIds(ids);
        if (exts != null) {
            for (var ext : exts) {
                if (ext != null && ext.getWarehouseId() != null) extMap.put(ext.getWarehouseId(), ext);
            }
        }
        java.util.List<MktWarehouse> eligible = new java.util.ArrayList<>();
        for (MktWarehouse w : online) {
            var ext = extMap.get(w.getId());
            if (ext == null) continue;
            boolean yunshan = MktWarehouseOnboardingService.isYunshanMode(w.getOrderMode());
            boolean gates = yunshan || Integer.valueOf(1).equals(ext.getErpPassed4gates());
            boolean deposit = ext.getDepositBalance() != null && ext.getDepositBalance().signum() > 0;
            boolean notFrozen = ext.getFreezeNewLeads() == null || ext.getFreezeNewLeads() == 0;
            String tier = ext.getTierGrade() == null ? "" : ext.getTierGrade().trim().toUpperCase(java.util.Locale.ROOT);
            if (gates && deposit && notFrozen && ("S".equals(tier) || "A".equals(tier))) {
                eligible.add(w);
            }
        }
        eligible.sort((a, b) -> {
            var ea = extMap.get(a.getId());
            var eb = extMap.get(b.getId());
            int tierA = "S".equalsIgnoreCase(ea.getTierGrade()) ? 2 : 1;
            int tierB = "S".equalsIgnoreCase(eb.getTierGrade()) ? 2 : 1;
            if (tierA != tierB) return Integer.compare(tierB, tierA);
            BigDecimal wa = ea.getDispatchWeight() == null ? BigDecimal.ZERO : ea.getDispatchWeight();
            BigDecimal wb = eb.getDispatchWeight() == null ? BigDecimal.ZERO : eb.getDispatchWeight();
            int cmpW = wb.compareTo(wa);
            if (cmpW != 0) return cmpW;
            BigDecimal sa = ea.getServiceScore() == null ? BigDecimal.ZERO : ea.getServiceScore();
            BigDecimal sb = eb.getServiceScore() == null ? BigDecimal.ZERO : eb.getServiceScore();
            int cmpS = sb.compareTo(sa);
            if (cmpS != 0) return cmpS;
            return Long.compare(a.getId(), b.getId());
        });
        return eligible;
    }

    public java.util.List<MktWarehouse> listEligibleWarehouses(Long projectId) {
        java.util.List<MktWarehouse> all = warehouses.selectList(new LambdaQueryWrapper<MktWarehouse>()
                .eq(projectId != null, MktWarehouse::getProjectId, projectId)
                .eq(MktWarehouse::getJoinStatus, MktWarehouseOnboardingService.JS_ONLINE));
        return filterAndSortDispatchWarehouses(all);
    }

    @Transactional
    public void assign(Long customerId, Long warehouseId, String reason) {
        assign(customerId, warehouseId, reason, false, warehouseId == null ? null : REBATE_STANDARD, null);
    }

    @Transactional
    public void assign(Long customerId, Long warehouseId, String reason, boolean manualQuoteOverride) {
        assign(customerId, warehouseId, reason, manualQuoteOverride, warehouseId == null ? null : REBATE_STANDARD, null);
    }

    @Transactional
    public void assign(Long customerId, Long warehouseId, String reason, boolean manualQuoteOverride,
                       String rebatePolicyType, BigDecimal rebateUnitPrice) {
        reason = text(reason, "请填写分派或调整原因");
        Customer customer = requireLocked(customerId);
        if (Integer.valueOf(4).equals(customer.getServiceType())) throw new BizException("园区入驻客户不分派云仓");
        if (Integer.valueOf(3).equals(customer.getStatus())) throw new BizException("已流失客户须先恢复跟进后再分派");
        String resolvedPolicy = null;
        BigDecimal resolvedPrice = null;
        if (warehouseId != null) {
            ResolvedRebate rebate = resolveRebate(rebatePolicyType, rebateUnitPrice);
            resolvedPolicy = rebate.policyType();
            resolvedPrice = rebate.unitPrice();
        }
        boolean sameRebate = Objects.equals(resolvedPolicy, customer.getRebatePolicyType())
                && sameDecimal(resolvedPrice, customer.getRebateUnitPrice());
        if (Objects.equals(warehouseId, customer.getAssignedWarehouseId()) && sameRebate
                && (warehouseId == null || Integer.valueOf(PENDING).equals(customer.getWarehouseAssignmentStatus())
                || Integer.valueOf(ACCEPTED).equals(customer.getWarehouseAssignmentStatus()))) return;
        assertNoActiveContracts(customerId);
        MktWarehouse warehouse = warehouseId == null ? null : requireAvailableWarehouse(warehouseId, customer.getProjectId());
        if(warehouse!=null && !Objects.equals(warehouse.getTenantId(),customer.getTenantId()))
            throw new BizException(403,"不能跨运营主体分派客户");
        if(warehouse!=null && customer.getReferrerId()!=null && customer.getAssignedWarehouseId()==null) {
            String state=customers.initialQuoteState(customerId);
            if(state==null || "no_demand".equals(state))
                throw new BizException(409,"推荐客户请先完成详细报价需求并确认归属园区，再分配云仓");
            if("waiting".equals(state) || "failed".equals(state) || "partial".equals(state)) {
                if(!manualQuoteOverride) throw new BizException(409,"报价依据不足或 AI 评估失败，请确认人工分配并填写原因");
                String issue=switch(state){case "waiting"->"缺少可比报价"; case "partial"->"报价或产能待核实"; default->"AI 评估未完成";};
                reason="人工分配（"+issue+"）："+reason;
                if(reason.length()>500) throw new BizException(400,"请缩短人工分配原因");
            } else if(!"ready".equals(state)) {
                throw new BizException(409,"客户报价评估正在进行，请查看报告后再分配云仓");
            }
        }
        LambdaUpdateWrapper<Customer> update = versionGuard(customer)
                .set(Customer::getAssignedWarehouseId, warehouseId)
                .set(Customer::getWarehouseSalespersonId, null).set(Customer::getWarehouseSalesStage,0)
                .set(Customer::getWarehouseAssignmentStatus, warehouseId == null ? UNASSIGNED : PENDING)
                .set(Customer::getRebatePolicyType, resolvedPolicy)
                .set(Customer::getRebateUnitPrice, resolvedPrice)
                .set(Customer::getRebateConfirmedAt, null);
        if (customer.getProjectId() == null && warehouse != null && warehouse.getProjectId() != null) {
            update.set(Customer::getProjectId, warehouse.getProjectId());
        }
        requireUpdated(customers.update(null, update));
        String assignProgress = warehouseId == null ? "已取消云仓分派，等待重新对接"
                : "已分派云仓，等待商家确认承接（返点：" + resolvedPrice.toPlainString() + " 元/单）";
        progress.transition(customerId, warehouseId == null ? 0 : 30, assignProgress, "assigned");
        String auditReason = warehouseId == null ? reason
                : reason + "；平台服务费（返点）：" + rebatePolicyLabel(resolvedPolicy) + " " + resolvedPrice.toPlainString() + " 元/单";
        audit.log("customer.warehouse.assign", "customer", customerId, auditReason, customer.getAssignedWarehouseId(), warehouseId);
    }

    @Transactional
    public void accept(Long customerId, Long warehouseId) {
        Customer customer = requireAssigned(customerId, warehouseId);
        if (Integer.valueOf(3).equals(customer.getStatus())) throw new BizException("已流失客户不能承接");
        requireAvailableWarehouse(warehouseId, customer.getProjectId());
        if (Integer.valueOf(ACCEPTED).equals(customer.getWarehouseAssignmentStatus())) return;
        if (!Integer.valueOf(PENDING).equals(customer.getWarehouseAssignmentStatus())) throw new BizException("当前客户不在待承接状态");
        LocalDateTime confirmedAt = customer.getRebateUnitPrice() == null ? null : LocalDateTime.now();
        requireUpdated(customers.update(null, versionGuard(customer)
                .eq(Customer::getAssignedWarehouseId, warehouseId).eq(Customer::getWarehouseAssignmentStatus, PENDING)
                .set(Customer::getWarehouseAssignmentStatus, ACCEPTED)
                .set(Customer::getRebateConfirmedAt, confirmedAt)));
        progress.transition(customerId, 60, "云仓已确认承接，正在对接服务需求", "accepted");
        String auditNote = customer.getRebateUnitPrice() == null ? "云仓确认承接"
                : "云仓确认承接，已确认返点 " + customer.getRebateUnitPrice().toPlainString() + " 元/单（" + rebatePolicyLabel(customer.getRebatePolicyType()) + "）";
        audit.log("customer.warehouse.accept", "customer", customerId, auditNote);
    }

    @Transactional
    public void reject(Long customerId, Long warehouseId, String reason) {
        reason = text(reason, "请填写拒绝原因");
        Customer customer = requireAssigned(customerId, warehouseId);
        if (Integer.valueOf(REJECTED).equals(customer.getWarehouseAssignmentStatus())) return;
        if (!Integer.valueOf(PENDING).equals(customer.getWarehouseAssignmentStatus())) throw new BizException("只能拒绝待承接客户");
        assertNoActiveContracts(customerId);
        requireUpdated(customers.update(null, versionGuard(customer)
                .eq(Customer::getAssignedWarehouseId, warehouseId).eq(Customer::getWarehouseAssignmentStatus, PENDING)
                .set(Customer::getWarehouseAssignmentStatus, REJECTED)
                .set(Customer::getRebateConfirmedAt, null)));
        progress.transition(customerId, 0, "云仓未承接，等待重新分派", "rejected");
        audit.log("customer.warehouse.reject", "customer", customerId, reason);
    }

    @Transactional
    public void updateProgress(Long customerId, String summary) {
        updateProgress(customerId, summary, null);
    }
    @Transactional
    public void updateProgress(Long customerId, String summary, Integer percentage) {
        publishProgress(requireLocked(customerId), summary, percentage, "admin");
    }

    @Transactional
    public void updateWarehouseProgress(Long customerId, Long warehouseId, String summary) {
        updateWarehouseProgress(customerId, warehouseId, summary, null);
    }
    @Transactional
    public void updateWarehouseProgress(Long customerId, Long warehouseId, String summary, Integer percentage) {
        Customer customer = requireAssigned(customerId, warehouseId);
        if (!Integer.valueOf(ACCEPTED).equals(customer.getWarehouseAssignmentStatus())) throw new BizException(403, "仅已承接客户可以发布进度");
        publishProgress(customer, summary, percentage, "warehouse");
    }

    /** 调用者处于合同事务：锁定同一客户并核验当前承接，防止签署时分派已变化。 */
    @Transactional
    public Customer validateContractWarehouse(MktServiceContract contract) {
        Customer customer = requireLocked(contract.getCustomerId());
        if (Integer.valueOf(3).equals(customer.getStatus())) throw new BizException("客户已流失，不能签署服务合同");
        boolean isParkMaster = contract.getSignMode() == null
                || Integer.valueOf(MktServiceContractService.SIGN_MODE_PARK).equals(contract.getSignMode());
        if (contract.getWarehouseId() == null && Integer.valueOf(ACCEPTED).equals(customer.getWarehouseAssignmentStatus())) {
            contract.setWarehouseId(customer.getAssignedWarehouseId());
        }
        if (contract.getWarehouseId() == null) {
            if (!isParkMaster) {
                throw new BizException("合同云仓必须是后台分派且已确认承接的云仓");
            }
            if (contract.getProjectId() != null && customer.getProjectId() != null && !contract.getProjectId().equals(customer.getProjectId())) {
                throw new BizException(403, "合同与客户不属于同一园区");
            }
            return customer;
        }
        if (!Objects.equals(contract.getWarehouseId(), customer.getAssignedWarehouseId())
                || !Integer.valueOf(ACCEPTED).equals(customer.getWarehouseAssignmentStatus())) {
            throw new BizException("合同云仓必须是后台分派且已确认承接的云仓");
        }
        requireAvailableWarehouse(contract.getWarehouseId(), customer.getProjectId());
        if (contract.getProjectId() != null && customer.getProjectId() != null && !contract.getProjectId().equals(customer.getProjectId())) {
            throw new BizException(403, "合同与客户不属于同一园区");
        }
        return customer;
    }

    @Transactional
    public void contractEffective(MktServiceContract contract) {
        Customer customer = validateContractWarehouse(contract);
        if (!Objects.equals(contract.getPartnerId(), customer.getReferrerId())) throw new BizException("合同推荐伙伴与客户当前归属不一致，请重新核对合同");
        markPublicSeaSigned(customer.getId());
        if (Integer.valueOf(2).equals(customer.getStatus())) {
            progress.transition(customer.getId(), 100, "新增服务合同已生效，继续为客户提供服务", "signed");
            return;
        }
        requireUpdated(customers.update(null, versionGuard(customer).eq(Customer::getStatus, 1).set(Customer::getStatus, 2)));
        progress.transition(customer.getId(), 100, "服务合同已签约生效，服务对接完成", "signed");
        audit.log("customer.contract.effective", "customer", customer.getId(), "服务合同生效");
    }

    private void markPublicSeaSigned(Long customerId) {
        if (seaMetas == null || customerId == null) return;
        seaMetas.update(null, new LambdaUpdateWrapper<MktPublicSeaMeta>()
                .eq(MktPublicSeaMeta::getCustomerId, customerId)
                .ne(MktPublicSeaMeta::getClaimStatus, "SIGNED")
                .set(MktPublicSeaMeta::getClaimStatus, "SIGNED")
                .set(MktPublicSeaMeta::getSlaDeadlineAt, null)
                .set(MktPublicSeaMeta::getUpdatedAt, LocalDateTime.now()));
    }

    /** 最后一份有效合同关闭时返回跟进中；有其他履约合同则保留已签约。返回是否已无有效合同。 */
    @Transactional
    public boolean contractClosed(Long customerId) {
        Customer customer = requireLocked(customerId);
        if (activeContractCount(customerId) > 0) {
            progress.transition(customerId, 100, "一份服务合同已结束，其他有效合同继续履约", "signed");
            return false;
        }
        boolean releaseAssignment = contracts.selectCount(new LambdaQueryWrapper<MktServiceContract>()
                .eq(MktServiceContract::getCustomerId, customerId).in(MktServiceContract::getStatus, 1, 2, 3)) == 0;
        boolean signed = Integer.valueOf(2).equals(customer.getStatus());
        if (signed || (releaseAssignment && customer.getAssignedWarehouseId() != null)) {
            LambdaUpdateWrapper<Customer> update = versionGuard(customer);
            if (signed) update.set(Customer::getStatus, 1);
            if (releaseAssignment) update.set(Customer::getAssignedWarehouseId, null)
                    .set(Customer::getWarehouseSalespersonId,null).set(Customer::getWarehouseSalesStage,0)
                    .set(Customer::getWarehouseAssignmentStatus, UNASSIGNED);
            requireUpdated(customers.update(null, update));
            int remainingStage = releaseAssignment ? 0 : Integer.valueOf(ACCEPTED).equals(customer.getWarehouseAssignmentStatus()) ? 60
                    : Integer.valueOf(PENDING).equals(customer.getWarehouseAssignmentStatus()) ? 30 : 0;
            progress.transition(customerId, remainingStage, "有效服务合同已结束，返回服务跟进；伙伴成交归属继续有效", "following");
            audit.log("customer.contract.closed", "customer", customerId, "有效服务合同已结束，返回跟进");
        }
        if (seaMetas != null && customer.getReferrerId() == null) {
            seaMetas.update(null, new LambdaUpdateWrapper<MktPublicSeaMeta>()
                    .eq(MktPublicSeaMeta::getCustomerId, customerId)
                    .eq(MktPublicSeaMeta::getClaimStatus, "SIGNED")
                    .set(MktPublicSeaMeta::getClaimStatus, "UNCLAIMED")
                    .set(MktPublicSeaMeta::getSeaSource, "EXPIRE_RETURN")
                    .set(MktPublicSeaMeta::getClaimHolderType, null)
                    .set(MktPublicSeaMeta::getClaimHolderId, null)
                    .set(MktPublicSeaMeta::getClaimHolderName, null)
                    .set(MktPublicSeaMeta::getSlaDeadlineAt, null)
                    .set(MktPublicSeaMeta::getVisitProtectedUntil, null)
                    .set(MktPublicSeaMeta::getFirstTouchedAt, null)
                    .set(MktPublicSeaMeta::getBlockNote, "历史服务合同已结束，回流内部公海待续签或换仓激活")
                    .set(MktPublicSeaMeta::getUpdatedAt, LocalDateTime.now()));
        }
        return true;
    }

    public void assertNoActiveContracts(Long customerId) {
        if (activeContractCount(customerId) > 0) throw new BizException("客户有生效或履约中的合同，不能直接调整云仓或归属；请先完成合同变更或终止");
    }

    public Map<String, Object> assignmentView(Customer customer) {
        Map<String, Object> out = new HashMap<>();
        out.put("intendedWarehouseId", customer.getIntendedWarehouseId());
        out.put("intendedWarehouseName", warehouseName(customer.getIntendedWarehouseId()));
        out.put("assignedWarehouseId", customer.getAssignedWarehouseId());
        out.put("assignedWarehouseName", warehouseName(customer.getAssignedWarehouseId()));
        out.put("warehouseAssignmentStatus", customer.getWarehouseAssignmentStatus() == null ? UNASSIGNED : customer.getWarehouseAssignmentStatus());
        out.put("rebatePolicyType", customer.getRebatePolicyType());
        out.put("rebatePolicyLabel", rebatePolicyLabel(customer.getRebatePolicyType()));
        out.put("rebateUnitPrice", customer.getRebateUnitPrice());
        out.put("rebateConfirmedAt", customer.getRebateConfirmedAt());
        out.put("publicProgress", customer.getPublicProgress());
        out.put("progressUpdatedAt", customer.getProgressUpdatedAt());
        out.putAll(progress.view(customer));
        return out;
    }

    // 接单只赋予跟进权限，客户实名资料必须以本仓的有效平台主签为准。
    private boolean hasSignedContract(Customer customer) {
        if (!Integer.valueOf(ACCEPTED).equals(customer.getWarehouseAssignmentStatus())
                || customer.getId() == null || customer.getAssignedWarehouseId() == null
                || customer.getTenantId() == null || customer.getProjectId() == null) return false;
        return contracts.selectCount(new LambdaQueryWrapper<MktServiceContract>()
                .eq(MktServiceContract::getTenantId, customer.getTenantId())
                .eq(MktServiceContract::getProjectId, customer.getProjectId())
                .eq(MktServiceContract::getCustomerId, customer.getId())
                .eq(MktServiceContract::getWarehouseId, customer.getAssignedWarehouseId())
                .in(MktServiceContract::getSignMode, MktServiceContractService.SIGN_MODE_PARK, MktServiceContractService.SIGN_MODE_DIRECT)
                .in(MktServiceContract::getStatus, MktServiceContractService.ST_EFFECTIVE,
                        MktServiceContractService.ST_PERFORMING, MktServiceContractService.ST_AMENDING)
                .le(MktServiceContract::getSignedAt, LocalDateTime.now())
                .le(MktServiceContract::getEffectiveAt, LocalDateTime.now())
                .le(MktServiceContract::getStartDate, java.time.LocalDate.now())
                .and(q -> q.isNull(MktServiceContract::getEndDate)
                        .or().ge(MktServiceContract::getEndDate, java.time.LocalDate.now()))) > 0;
    }

    public Map<String, Object> warehouseView(Customer customer) {
        Map<String, Object> out = new HashMap<>();
        boolean disclosed = hasSignedContract(customer);
        out.put("identityDisclosed", disclosed);
        out.put("id", customer.getId());
        out.put("name", disclosed ? customer.getName() : "待主签客户 #" + customer.getId());
        out.put("industry", customer.getIndustry());
        out.put("serviceType", customer.getServiceType()); out.put("status", customer.getStatus()); out.put("grade", customer.getGrade());
        out.put("warehouseAssignmentStatus", customer.getWarehouseAssignmentStatus());
        out.put("rebatePolicyType", customer.getRebatePolicyType());
        out.put("rebatePolicyLabel", rebatePolicyLabel(customer.getRebatePolicyType()));
        out.put("rebateUnitPrice", customer.getRebateUnitPrice());
        out.put("rebateConfirmedAt", customer.getRebateConfirmedAt());
        out.put("progressUpdatedAt", customer.getProgressUpdatedAt());
        if (disclosed) {
            out.put("publicProgress", customer.getPublicProgress());
            out.putAll(progress.view(customer));
            out.put("contact", customer.getContact());
            out.put("brandName", customer.getBrandName()); out.put("demand", customer.getDemandArea());
            if (customer.getIntakeRemark() != null) out.put("remark", customer.getIntakeRemark());
            out.put("requirements", MktReferralRequirements.parse(customer.getFulfillmentRequirements()));
            String phone = customer.getPhone();
            out.put("phone", phone == null || phone.length() < 7 ? null : phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4));
        } else {
            Map<String, Object> maskedReq = maskedRequirements(customer.getFulfillmentRequirements());
            if (maskedReq != null && !maskedReq.isEmpty()) {
                out.put("requirements", maskedReq);
            }
        }
        return out;
    }

    /** 主签前脱敏需求视图：仅保留标准化仓配参数（品类/平台/单量/SKU/快递/痛点等），剥离所有自由手填文本以防夹带客户身份。 */
    public static Map<String, Object> maskedRequirements(String rawJson) {
        Map<String, Object> parsed = MktReferralRequirements.parse(rawJson);
        if (parsed == null || parsed.isEmpty()) return null;
        java.util.Set<String> safeKeys = java.util.Set.of(
                "salesPlatforms", "productCategories", "productCount", "skuCount", "dailyOrders",
                "itemsPerParcel", "itemsPerParcelRange", "productWeights", "packaging", "couriers",
                "warehouseMode", "currentCouriers", "painPoints", "storageArea", "invoiceRequired"
        );
        Map<String, Object> safe = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : parsed.entrySet()) {
            if (safeKeys.contains(entry.getKey()) && entry.getValue() != null) {
                safe.put(entry.getKey(), entry.getValue());
            }
        }
        return safe.isEmpty() ? null : safe;
    }

    public record ResolvedRebate(String policyType, BigDecimal unitPrice) {}

    public static ResolvedRebate resolveRebate(String policyType, BigDecimal customPrice) {
        if (!StringUtils.hasText(policyType)) throw new BizException(400, "请选择平台服务费（返点）政策");
        String normalized = policyType.trim().toUpperCase(java.util.Locale.ROOT);
        return switch (normalized) {
            case REBATE_BULK_5000 -> new ResolvedRebate(REBATE_BULK_5000, REBATE_PRICE_BULK_5000);
            case REBATE_STANDARD -> new ResolvedRebate(REBATE_STANDARD, REBATE_PRICE_STANDARD);
            case REBATE_STRATEGIC -> {
                if (customPrice == null || customPrice.signum() <= 0 || customPrice.compareTo(MAX_REBATE_AMOUNT) > 0
                        || customPrice.stripTrailingZeros().scale() > 3) {
                    throw new BizException(400, "战略客户请填写大于 0 且最多 3 位小数的返点单价（元/单）");
                }
                BigDecimal afterPlatform = customPrice.subtract(MktCustomerPricingService.serviceFee(customPrice));
                if (afterPlatform.compareTo(MktCustomerPricingService.SALESPERSON_FIXED_FEE) < 0) {
                    throw new BizException(400, "战略客户返点单价须足以覆盖 10% 平台服务费和 0.020 元/单业务员佣金（最低 0.023 元/单）");
                }
                yield new ResolvedRebate(REBATE_STRATEGIC, customPrice.setScale(3, java.math.RoundingMode.UNNECESSARY));
            }
            default -> throw new BizException(400, "不支持的平台服务费（返点）政策：" + policyType);
        };
    }

    public static String rebatePolicyLabel(String policyType) {
        if (policyType == null) return null;
        return switch (policyType) {
            case REBATE_BULK_5000 -> "日均 5000 单及以上（大批量订单）";
            case REBATE_STANDARD -> "日均 5000 单以下（非批量订单）";
            case REBATE_STRATEGIC -> "战略客户（一客一议）";
            default -> policyType;
        };
    }

    private static boolean sameDecimal(BigDecimal left, BigDecimal right) {
        return left == null ? right == null : right != null && left.compareTo(right) == 0;
    }

    private Customer requireAssigned(Long customerId, Long warehouseId) {
        Customer customer = requireLocked(customerId);
        if (warehouseId == null || !warehouseId.equals(customer.getAssignedWarehouseId())) throw new BizException(403, "无权访问该客户");
        return customer;
    }

    private Customer requireLocked(Long id) {
        Customer customer = id == null ? null : customers.selectForUpdate(id);
        if (customer == null) throw new BizException("客户不存在");
        return customer;
    }

    private long activeContractCount(Long customerId) {
        return contracts.selectCount(new LambdaQueryWrapper<MktServiceContract>().eq(MktServiceContract::getCustomerId, customerId)
                .in(MktServiceContract::getStatus, MktServiceContractService.ST_EFFECTIVE, MktServiceContractService.ST_PERFORMING, MktServiceContractService.ST_AMENDING));
    }

    private void publishProgress(Customer customer, String summary, Integer percentage, String source) {
        summary = text(summary, "请填写可向伙伴公开的跟进进度");
        progress.publish(customer.getId(), summary, percentage, source);
        audit.log("customer.progress.publish", "customer", customer.getId(), "发布伙伴可见进度", customer.getPublicProgress(), summary);
    }

    private String warehouseName(Long id) {
        MktWarehouse warehouse = id == null ? null : warehouses.selectById(id);
        return warehouse == null ? null : warehouse.getName();
    }

    private static LambdaUpdateWrapper<Customer> versionGuard(Customer customer) {
        return new LambdaUpdateWrapper<Customer>().eq(Customer::getId, customer.getId())
                .eq(customer.getVersion() != null, Customer::getVersion, customer.getVersion()).setSql("version = version + 1");
    }

    private static String text(String value, String error) {
        if (!StringUtils.hasText(value) || value.trim().length() > 500) throw new BizException(error + "（1–500 字）");
        return value.trim();
    }

    private static void requireUpdated(int updated) {
        if (updated != 1) throw new BizException(409, "客户状态已变化，请刷新后重试");
    }
}
