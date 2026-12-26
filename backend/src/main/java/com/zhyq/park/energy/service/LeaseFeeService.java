package com.zhyq.park.energy.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.energy.entity.FeeNotice;
import com.zhyq.park.energy.entity.LeaseContract;
import com.zhyq.park.energy.entity.LeaseFeeEntry;
import com.zhyq.park.energy.entity.LeaseFeeNotice;
import com.zhyq.park.energy.entity.LeaseFeeNoticeItem;
import com.zhyq.park.energy.entity.LeaseFeePeriod;
import com.zhyq.park.energy.mapper.FeeNoticeMapper;
import com.zhyq.park.energy.mapper.LeaseContractMapper;
import com.zhyq.park.energy.mapper.LeaseFeeEntryMapper;
import com.zhyq.park.energy.mapper.LeaseFeeNoticeItemMapper;
import com.zhyq.park.energy.mapper.LeaseFeeNoticeMapper;
import com.zhyq.park.energy.mapper.LeaseFeePeriodMapper;
import com.zhyq.park.energy.service.LeaseFeeCalculator.ContractMonthRow;
import com.zhyq.park.finance.entity.Bill;
import com.zhyq.park.finance.mapper.BillMapper;
import com.zhyq.park.receivable.service.FieldEncryptionService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class LeaseFeeService {

    private static final String DEFAULT_PARK = "DIPARK数智云仓产业园";
    private static final int MAX_MANUAL_ITEMS = 20;
    private static final String CALIBRATE_ITEM_NAME = "核算差异校准";

    private final LeaseContractMapper contractMapper;
    private final LeaseFeePeriodMapper periodMapper;
    private final LeaseFeeEntryMapper entryMapper;
    private final LeaseFeeNoticeMapper noticeMapper;
    private final LeaseFeeNoticeItemMapper itemMapper;
    private final BillMapper billMapper;
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final LeaseFeePaymentService payments;
    private final FieldEncryptionService encryption;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private NoticeHeaderProfileService headerProfiles;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private PaymentSummaryAndCarryoverService paymentSummaryService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DingTalkInvoiceNotifyService dingTalkNotify;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private FeeNoticeMapper utilityNoticeMapper;

    public record Sheet(LeaseFeePeriod period, String feeType,
                        BigDecimal totalArea, BigDecimal standardRentTotal, BigDecimal standardPropertyTotal,
                        BigDecimal payableRentTotal, BigDecimal payablePropertyTotal, BigDecimal payableGrandTotal,
                        List<ContractMonthRow> rows) {}

    public record EntryInput(Long contractId, BigDecimal rentFactor, BigDecimal propertyFactor,
                             BigDecimal rentAmountOverride, BigDecimal propertyAmountOverride,
                             String remark, Boolean resetDefault) {}

    public record ManualItemInput(String feeItem, BigDecimal leaseArea, BigDecimal unitPrice,
                                  BigDecimal amount, String remark) {}

    public record NoticeEdit(Long id, String noticeNo, String tenantName, String unitName, String agreementNo,
                             BigDecimal leaseArea, String payeeName, String paymentAccount,
                             BigDecimal paidAmount, BigDecimal priorArrears, String remark, String headerOverrideJson,
                             Map<Long, String> itemRemarks, List<ManualItemInput> manualItems) {}

    public record GenerateResult(LeaseFeePeriod period, List<LeaseFeeNotice> notices) {}

    public record MonthOverview(String period, Long periodId, String status, Boolean noticeStale,
                                int contractCount, BigDecimal rentTotal, BigDecimal propertyTotal,
                                BigDecimal grandTotal, int noticeCount, int rentNoticeCount, int propertyNoticeCount,
                                int rentFiles, int propertyFiles) {}

    public record DepositUpdate(BigDecimal rentDeposit, BigDecimal propertyDeposit, String depositTerms,
                                Integer rentDepositStatus, BigDecimal rentDepositPaid, LocalDate rentDepositPaidDate,
                                Integer propertyDepositStatus, BigDecimal propertyDepositPaid, LocalDate propertyDepositPaidDate,
                                String depositRemark) {}

    public record DepositNoticeConfig(String parkName, String noticePrefix, LocalDate issueDate, LocalDate dueDate,
                                      String rentPayeeName, String rentPaymentAccount, String rentContactName, String rentContactPhone,
                                      String propertyPayeeName, String propertyPaymentAccount, String propertyContactName, String propertyContactPhone) {}

    // ------------------------------------------------------------------ 合同台账 CRUD

    public List<LeaseContract> listContracts(boolean includeDisabled) {
        return contractMapper.selectList(new LambdaQueryWrapper<LeaseContract>()
                .eq(!includeDisabled, LeaseContract::getStatus, 1)
                .orderByAsc(LeaseContract::getSeqNo).orderByAsc(LeaseContract::getId));
    }

    /**
     * 只读查询：供「缴费管理 → 合同基础台账」新增/编辑合同时下拉选择与输入联想使用。
     * 按正式合同模块的租户分组返回其名下全部「租赁合同 (LEASE)」与「物业合同 (PROPERTY)」以及企业基础开票信息，
     * 绝不改动缴费模块任何已有数据。
     */
    public List<Map<String, Object>> listFormalContractOptions() {
        List<Map<String, Object>> tenants = jdbc.queryForList("""
                SELECT id, name, credit_code, reg_address, contact, phone, status
                FROM biz_tenant
                WHERE deleted = 0 AND status = 1
                ORDER BY id ASC
                """);
        List<Map<String, Object>> contracts = jdbc.queryForList("""
                SELECT bc.id, bc.code, IFNULL(NULLIF(TRIM(bc.contract_category), ''), 'LEASE') AS contract_category,
                       bc.tenant_ref_id, bt.name AS tenant_name,
                       bc.project_id, bc.lessor_name, bc.lease_scope, bc.status,
                       bc.start_date, bc.end_date, bc.rent_price, bc.property_price,
                       bc.rent_area, bc.deposit, bc.charge_mode, bc.free_months, bc.increase_rate, bc.remark
                FROM biz_contract bc
                LEFT JOIN biz_tenant bt ON bt.id = bc.tenant_ref_id AND bt.deleted = 0
                WHERE bc.deleted = 0 AND bc.status NOT IN (9, 10)
                ORDER BY bc.id ASC
                """);

        Map<Long, Map<String, Object>> byTenant = new LinkedHashMap<>();
        for (Map<String, Object> t : tenants) {
            Long tid = t.get("id") == null ? null : ((Number) t.get("id")).longValue();
            if (tid == null) continue;
            Map<String, Object> group = new LinkedHashMap<>();
            group.put("tenantId", tid);
            group.put("tenantName", Objects.toString(t.get("name"), "").trim());
            group.put("creditCode", Objects.toString(t.get("credit_code"), "").trim());
            group.put("regAddress", Objects.toString(t.get("reg_address"), "").trim());
            group.put("contact", Objects.toString(t.get("contact"), "").trim());
            group.put("phone", Objects.toString(t.get("phone"), "").trim());
            group.put("leaseContracts", new ArrayList<Map<String, Object>>());
            group.put("propertyContracts", new ArrayList<Map<String, Object>>());
            byTenant.put(tid, group);
        }

        for (Map<String, Object> c : contracts) {
            Long tid = c.get("tenant_ref_id") == null ? null : ((Number) c.get("tenant_ref_id")).longValue();
            if (tid == null) continue;
            Map<String, Object> group = byTenant.computeIfAbsent(tid, k -> {
                Map<String, Object> g = new LinkedHashMap<>();
                g.put("tenantId", tid);
                g.put("tenantName", Objects.toString(c.get("tenant_name"), "").trim());
                g.put("creditCode", "");
                g.put("regAddress", "");
                g.put("contact", "");
                g.put("phone", "");
                g.put("leaseContracts", new ArrayList<Map<String, Object>>());
                g.put("propertyContracts", new ArrayList<Map<String, Object>>());
                return g;
            });
            Map<String, Object> item = new LinkedHashMap<>();
            String cat = Objects.toString(c.get("contract_category"), "LEASE").trim().toUpperCase();
            item.put("id", ((Number) c.get("id")).longValue());
            item.put("code", Objects.toString(c.get("code"), "").trim());
            item.put("contractCategory", "PROPERTY".equals(cat) ? "PROPERTY" : "LEASE");
            item.put("projectId", c.get("project_id") == null ? null : ((Number) c.get("project_id")).longValue());
            item.put("lessorName", Objects.toString(c.get("lessor_name"), "").trim());
            item.put("leaseScope", Objects.toString(c.get("lease_scope"), "").trim());
            item.put("status", c.get("status"));
            item.put("startDate", toLocalDate(c.get("start_date")));
            item.put("endDate", toLocalDate(c.get("end_date")));
            item.put("rentPrice", c.get("rent_price"));
            item.put("propertyPrice", c.get("property_price"));
            item.put("rentArea", c.get("rent_area"));
            item.put("deposit", c.get("deposit"));
            item.put("chargeMode", c.get("charge_mode"));
            item.put("freeMonths", c.get("free_months"));
            item.put("increaseRate", c.get("increase_rate"));
            item.put("remark", Objects.toString(c.get("remark"), "").trim());

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> bucket = (List<Map<String, Object>>) group.get(
                    "PROPERTY".equals(cat) ? "propertyContracts" : "leaseContracts");
            bucket.add(item);
        }

        // 有正式合同的租户优先排在前面，方便下拉直接选中
        List<Map<String, Object>> result = new ArrayList<>(byTenant.values());
        result.sort((a, b) -> {
            int ca = ((List<?>) a.get("leaseContracts")).size() + ((List<?>) a.get("propertyContracts")).size();
            int cb = ((List<?>) b.get("leaseContracts")).size() + ((List<?>) b.get("propertyContracts")).size();
            if ((ca > 0) != (cb > 0)) return cb > 0 ? 1 : -1;
            return Long.compare(((Number) a.get("tenantId")).longValue(), ((Number) b.get("tenantId")).longValue());
        });
        return result;
    }

    /**
     * 单向同步：以「合同基础台账」(eng_lease_contract)为准，完善招商租赁「正式合同」(biz_contract)，
     * 绝不向合同基础台账插入或改动任何数据：
     * 1) 已存在的正式合同按(租户名+起止日+面积+单价)自动关联，并按基础台账的协议编号/区域/面积/单价/保证金更新正式合同；
     * 2) 正式合同里缺失的在租合同，自动从合同基础台账抽取信息补建到正式合同。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> syncFromFormalContracts() {
        List<Map<String, Object>> formalRows = jdbc.queryForList("""
                SELECT bc.id, bc.code, bc.tenant_ref_id, bt.name AS tenant_name, bc.project_id,
                       bc.lease_scope, bc.status, bc.start_date, bc.end_date,
                       bc.rent_price, bc.property_price, bc.rent_area, bc.deposit,
                       bc.increase_rate, bc.remark
                FROM biz_contract bc
                JOIN biz_tenant bt ON bt.id = bc.tenant_ref_id AND bt.deleted = 0
                WHERE bc.deleted = 0 AND bc.contract_type = 1
                  AND IFNULL(NULLIF(TRIM(bc.contract_category), ''), 'LEASE') = 'LEASE'
                ORDER BY bc.id ASC
                """);
        List<LeaseContract> existing = listContracts(false);
        java.util.Set<Long> linkedBizIds = new java.util.HashSet<>();
        for (LeaseContract lc : existing) {
            if (lc.getBizContractId() != null) linkedBizIds.add(lc.getBizContractId());
        }

        int linked = 0;
        int updated = 0;
        int formalCreated = 0;
        Long defaultProjectId = resolveDefaultProjectId();

        // Pass 1: 精确匹配(同租户 + 起止日 + 面积 + 单价最接近)
        for (LeaseContract lc : existing) {
            if (lc.getBizContractId() != null) continue;
            Map<String, Object> best = null;
            BigDecimal bestPriceDiff = null;
            for (Map<String, Object> fr : formalRows) {
                Long bid = ((Number) fr.get("id")).longValue();
                if (linkedBizIds.contains(bid)) continue;
                String tName = Objects.toString(fr.get("tenant_name"), "");
                LocalDate sd = toLocalDate(fr.get("start_date"));
                LocalDate ed = toLocalDate(fr.get("end_date"));
                BigDecimal area = fr.get("rent_area") == null ? BigDecimal.ZERO : new BigDecimal(fr.get("rent_area").toString());
                if (Objects.equals(tName, lc.getTenantName())
                        && Objects.equals(sd, lc.getStartDate())
                        && Objects.equals(ed, lc.getEndDate())
                        && area.subtract(nz(lc.getLeaseArea())).abs().compareTo(new BigDecimal("0.05")) < 0) {
                    BigDecimal rp = fr.get("rent_price") == null ? BigDecimal.ZERO : new BigDecimal(fr.get("rent_price").toString());
                    BigDecimal diff = rp.subtract(nz(lc.getRentUnitPrice())).abs();
                    if (best == null || diff.compareTo(bestPriceDiff) < 0) {
                        best = fr;
                        bestPriceDiff = diff;
                    }
                }
            }
            if (best != null) {
                Long bid = ((Number) best.get("id")).longValue();
                lc.setBizContractId(bid);
                contractMapper.update(null, new LambdaUpdateWrapper<LeaseContract>()
                        .eq(LeaseContract::getId, lc.getId())
                        .set(LeaseContract::getBizContractId, bid));
                linkedBizIds.add(bid);
                linked++;
            }
        }

        // Pass 2: 宽松匹配(同租户下尚未关联的正式合同) -> 仍找不到才新建正式合同；最后以基础台账条款完善正式合同
        for (LeaseContract lc : existing) {
            if (lc.getBizContractId() == null) {
                Map<String, Object> best = null;
                BigDecimal bestAreaDiff = null;
                BigDecimal bestPriceDiff = null;
                for (Map<String, Object> fr : formalRows) {
                    Long bid = ((Number) fr.get("id")).longValue();
                    if (linkedBizIds.contains(bid)) continue;
                    String tName = Objects.toString(fr.get("tenant_name"), "");
                    if (!Objects.equals(tName, lc.getTenantName())) continue;
                    BigDecimal area = fr.get("rent_area") == null ? BigDecimal.ZERO : new BigDecimal(fr.get("rent_area").toString());
                    BigDecimal rp = fr.get("rent_price") == null ? BigDecimal.ZERO : new BigDecimal(fr.get("rent_price").toString());
                    BigDecimal aDiff = area.subtract(nz(lc.getLeaseArea())).abs();
                    BigDecimal pDiff = rp.subtract(nz(lc.getRentUnitPrice())).abs();
                    if (best == null || aDiff.compareTo(bestAreaDiff) < 0
                            || (aDiff.compareTo(bestAreaDiff) == 0 && pDiff.compareTo(bestPriceDiff) < 0)) {
                        best = fr;
                        bestAreaDiff = aDiff;
                        bestPriceDiff = pDiff;
                    }
                }
                if (best != null) {
                    Long bid = ((Number) best.get("id")).longValue();
                    lc.setBizContractId(bid);
                    contractMapper.update(null, new LambdaUpdateWrapper<LeaseContract>()
                            .eq(LeaseContract::getId, lc.getId())
                            .set(LeaseContract::getBizContractId, bid));
                    linkedBizIds.add(bid);
                    linked++;
                } else {
                    Long newFormalId = createFormalContractFromLedger(lc, defaultProjectId);
                    if (newFormalId != null) {
                        lc.setBizContractId(newFormalId);
                        contractMapper.update(null, new LambdaUpdateWrapper<LeaseContract>()
                                .eq(LeaseContract::getId, lc.getId())
                                .set(LeaseContract::getBizContractId, newFormalId));
                        linkedBizIds.add(newFormalId);
                        formalCreated++;
                    }
                }
            }
            if (lc.getBizContractId() != null && syncLedgerToFormalContract(lc)) {
                updated++;
            }
        }
        return Map.of("linked", linked, "updated", updated, "formalCreated", formalCreated);
    }

    private boolean syncLedgerToFormalContract(LeaseContract lc) {
        if (lc == null || lc.getBizContractId() == null) return false;
        boolean changed = syncCodeToFormalContract(lc.getBizContractId(), lc.getAgreementNo());
        try {
            BigDecimal rentPrice = nz(lc.getRentUnitPrice());
            if (rentPrice.signum() <= 0 && lc.getFixedMonthlyRent() != null && lc.getFixedMonthlyRent().signum() > 0
                    && lc.getLeaseArea() != null && lc.getLeaseArea().signum() > 0) {
                rentPrice = lc.getFixedMonthlyRent().divide(lc.getLeaseArea(), 2, java.math.RoundingMode.HALF_UP);
            } else {
                rentPrice = rentPrice.setScale(2, java.math.RoundingMode.HALF_UP);
            }
            BigDecimal propPrice = nz(lc.getPropertyUnitPrice()).setScale(2, java.math.RoundingMode.HALF_UP);
            BigDecimal deposit = nz(lc.getRentDeposit()).add(nz(lc.getPropertyDeposit())).setScale(2, java.math.RoundingMode.HALF_UP);
            BigDecimal increasePct = nz(lc.getEscalationRate()).multiply(BigDecimal.valueOf(100)).setScale(2, java.math.RoundingMode.HALF_UP);
            int rows = jdbc.update("""
                    UPDATE biz_contract
                    SET lease_scope = ?, start_date = ?, end_date = ?, rent_area = ?,
                        rent_price = ?, property_price = ?, deposit = ?, increase_rate = ?,
                        update_time = NOW()
                    WHERE id = ? AND deleted = 0
                      AND IFNULL(NULLIF(TRIM(contract_category), ''), 'LEASE') = 'LEASE'
                    """,
                    lc.getUnitName(), lc.getStartDate(), lc.getEndDate(), nz(lc.getLeaseArea()),
                    rentPrice, propPrice, deposit, increasePct, lc.getBizContractId());
            return changed || rows > 0;
        } catch (Exception ignored) {
            return changed;
        }
    }

    private Long resolveDefaultProjectId() {
        try {
            List<Long> ids = jdbc.queryForList("SELECT id FROM biz_project WHERE deleted = 0 ORDER BY id ASC LIMIT 1", Long.class);
            return ids.isEmpty() ? 1L : ids.get(0);
        } catch (Exception e) {
            return 1L;
        }
    }

    private Long ensureBizTenantId(String tenantName, Long projectId) {
        if (!StringUtils.hasText(tenantName)) return null;
        String name = tenantName.trim();
        try {
            List<Long> ids = jdbc.queryForList(
                    "SELECT id FROM biz_tenant WHERE deleted = 0 AND name = ? ORDER BY id ASC LIMIT 1", Long.class, name);
            if (!ids.isEmpty()) return ids.get(0);
            String code = "ZK-" + System.currentTimeMillis() + "-" + Math.abs(name.hashCode() % 1000);
            org.springframework.jdbc.support.KeyHolder kh = new org.springframework.jdbc.support.GeneratedKeyHolder();
            jdbc.update(con -> {
                var ps = con.prepareStatement(
                        "INSERT INTO biz_tenant (code, name, tenant_type, project_id, status, tenant_id, create_by, create_time, version, deleted)"
                                + " VALUES (?, ?, 1, ?, 1, 1, 'system', NOW(), 1, 0)",
                        java.sql.Statement.RETURN_GENERATED_KEYS);
                ps.setString(1, code);
                ps.setString(2, name);
                ps.setLong(3, projectId != null ? projectId : 1L);
                return ps;
            }, kh);
            return kh.getKey() != null ? kh.getKey().longValue() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private Long createFormalContractFromLedger(LeaseContract lc, Long defaultProjectId) {
        if (lc == null || !StringUtils.hasText(lc.getTenantName())) return null;
        Long projectId = lc.getProjectId() != null ? lc.getProjectId() : defaultProjectId;
        Long tenantId = lc.getTenantRefId() != null ? lc.getTenantRefId() : ensureBizTenantId(lc.getTenantName(), projectId);
        if (tenantId == null) return null;
        if (!Objects.equals(tenantId, lc.getTenantRefId())) {
            lc.setTenantRefId(tenantId);
            contractMapper.update(null, new LambdaUpdateWrapper<LeaseContract>()
                    .eq(LeaseContract::getId, lc.getId())
                    .set(LeaseContract::getTenantRefId, tenantId));
        }

        String candidate = StringUtils.hasText(lc.getAgreementNo()) ? lc.getAgreementNo().trim() : "";
        if (candidate.isEmpty() || "待补充".equals(candidate) || candidate.length() > 160) {
            int y = lc.getStartDate() != null ? lc.getStartDate().getYear() : LocalDate.now().getYear();
            candidate = String.format("HT%d-JC-%03d", y, lc.getSeqNo() != null ? lc.getSeqNo() : lc.getId());
        }
        try {
            Long dup = jdbc.queryForObject("SELECT COUNT(*) FROM biz_contract WHERE code = ? AND deleted = 0", Long.class, candidate);
            if (dup != null && dup > 0) {
                candidate = candidate + "-" + lc.getId();
                if (candidate.length() > 160) candidate = "HT-JC-" + lc.getId();
            }
            BigDecimal rentPrice = nz(lc.getRentUnitPrice());
            if (rentPrice.signum() <= 0 && lc.getFixedMonthlyRent() != null && lc.getFixedMonthlyRent().signum() > 0
                    && lc.getLeaseArea() != null && lc.getLeaseArea().signum() > 0) {
                rentPrice = lc.getFixedMonthlyRent().divide(lc.getLeaseArea(), 2, java.math.RoundingMode.HALF_UP);
            } else {
                rentPrice = rentPrice.setScale(2, java.math.RoundingMode.HALF_UP);
            }
            BigDecimal propPrice = nz(lc.getPropertyUnitPrice()).setScale(2, java.math.RoundingMode.HALF_UP);
            BigDecimal deposit = nz(lc.getRentDeposit()).add(nz(lc.getPropertyDeposit())).setScale(2, java.math.RoundingMode.HALF_UP);
            BigDecimal increasePct = nz(lc.getEscalationRate()).multiply(BigDecimal.valueOf(100)).setScale(2, java.math.RoundingMode.HALF_UP);
            int chargeMode = (lc.getFixedMonthlyRent() != null && lc.getFixedMonthlyRent().signum() > 0) ? 2 : 1;
            String finalCode = candidate;
            BigDecimal finalRentPrice = rentPrice;

            org.springframework.jdbc.support.KeyHolder kh = new org.springframework.jdbc.support.GeneratedKeyHolder();
            jdbc.update(con -> {
                var ps = con.prepareStatement("""
                        INSERT INTO biz_contract (
                            code, tenant_ref_id, project_id, lease_scope, contract_type, status,
                            start_date, end_date, rent_price, property_price, rent_area, deposit,
                            charge_mode, pay_cycle, free_months, increase_rate, source, remark,
                            tenant_id, create_by, create_time, version, deleted
                        ) VALUES (?, ?, ?, ?, 1, 5, ?, ?, ?, ?, ?, ?, ?, 1, 0, ?, '合同基础台账同步', ?, 1, 'system', NOW(), 1, 0)
                        """, java.sql.Statement.RETURN_GENERATED_KEYS);
                ps.setString(1, finalCode);
                ps.setLong(2, tenantId);
                ps.setLong(3, projectId != null ? projectId : 1L);
                ps.setString(4, lc.getUnitName());
                ps.setObject(5, lc.getStartDate());
                ps.setObject(6, lc.getEndDate());
                ps.setBigDecimal(7, finalRentPrice);
                ps.setBigDecimal(8, propPrice);
                ps.setBigDecimal(9, nz(lc.getLeaseArea()));
                ps.setBigDecimal(10, deposit);
                ps.setInt(11, chargeMode);
                ps.setBigDecimal(12, increasePct);
                ps.setString(13, lc.getRemark());
                return ps;
            }, kh);
            return kh.getKey() != null ? kh.getKey().longValue() : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private boolean syncCodeToFormalContract(Long bizContractId, String agreementNo) {
        if (bizContractId == null || !StringUtils.hasText(agreementNo)) return false;
        String clean = agreementNo.trim();
        // 协议编号常为 "租赁编号 / 物业编号"，回写租赁正式合同时仅取租赁编号段，绝不拼接 WYFW 污染租赁编号
        if (clean.contains("/")) {
            clean = clean.split("/")[0].trim();
        }
        if (clean.isEmpty() || "待补充".equals(clean) || clean.length() > 160) return false;
        try {
            List<String> cur = jdbc.queryForList(
                    "SELECT code FROM biz_contract WHERE id = ? AND deleted = 0 LIMIT 1", String.class, bizContractId);
            if (cur.isEmpty() || clean.equals(cur.get(0))) return false;
            Long dup = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM biz_contract WHERE code = ? AND deleted = 0 AND id <> ?", Long.class, clean, bizContractId);
            if (dup != null && dup > 0) return false;
            jdbc.update("UPDATE biz_contract SET code = ?, update_time = NOW() WHERE id = ? AND deleted = 0", clean, bizContractId);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private String resolveFormalRoomsScope(Long bizContractId) {
        try {
            List<String> rooms = jdbc.queryForList("""
                    SELECT r.name FROM biz_contract_room cr
                    JOIN biz_room r ON r.id = cr.room_id AND r.deleted = 0
                    WHERE cr.contract_id = ? AND cr.deleted = 0 ORDER BY r.id ASC
                    """, String.class, bizContractId);
            return rooms.isEmpty() ? "" : String.join("、", rooms);
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 启动时检查：若有尚未关联到「正式合同」的在租「合同基础台账」，自动单向补齐到正式合同（绝不修改基础台账数据）。
     */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void autoAlignMissingFormalContractsOnStartup() {
        try {
            jdbc.update("""
                    UPDATE eng_lease_contract lc
                    LEFT JOIN biz_contract bc ON bc.id = lc.biz_contract_id AND bc.deleted = 0
                    SET lc.biz_contract_id = NULL
                    WHERE lc.deleted = 0 AND lc.biz_contract_id IS NOT NULL AND bc.id IS NULL
                    """);
            Long unlinked = contractMapper.selectCount(new LambdaQueryWrapper<LeaseContract>()
                    .eq(LeaseContract::getStatus, 1)
                    .isNull(LeaseContract::getBizContractId));
            if (unlinked != null && unlinked > 0) {
                syncFromFormalContracts();
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * 未来新增联动：用户在「招商租赁 → 正式合同」录入新租户正式合同时，自动在「合同基础台账」新增对应客户记录。
     */
    @Transactional(rollbackFor = Exception.class)
    public void syncNewFormalContractToLedger(com.zhyq.park.contract.entity.Contract fc, String tenantName) {
        if (fc == null || fc.getId() == null) return;
        if (fc.getContractType() != null && fc.getContractType() != 1) return;
        Long existed = contractMapper.selectCount(new LambdaQueryWrapper<LeaseContract>()
                .eq(LeaseContract::getBizContractId, fc.getId()));
        if (existed != null && existed > 0) return;

        LeaseContract lc = new LeaseContract();
        lc.setBizContractId(fc.getId());
        lc.setProjectId(fc.getProjectId());
        lc.setTenantRefId(fc.getTenantRefId());
        lc.setTenantName(StringUtils.hasText(tenantName) ? tenantName.trim() : "未命名租户");
        lc.setAgreementNo(StringUtils.hasText(fc.getCode()) ? fc.getCode().trim() : "");
        String scope = StringUtils.hasText(fc.getLeaseScope()) ? fc.getLeaseScope().trim() : resolveFormalRoomsScope(fc.getId());
        lc.setUnitName(scope);
        BigDecimal area = nz(fc.getRentArea());
        BigDecimal rentPrice = nz(fc.getRentPrice());
        BigDecimal propPrice = fc.getPropertyPrice() != null ? fc.getPropertyPrice() : new BigDecimal("2.00");
        lc.setLeaseArea(area);
        lc.setStartDate(fc.getStartDate());
        lc.setEndDate(fc.getEndDate());
        lc.setTotalMonths(calcContractMonths(fc.getStartDate(), fc.getEndDate()));
        lc.setPricingMode(fc.getChargeMode() != null && fc.getChargeMode() == 2 ? "固定月租" : "按面积单价");
        lc.setRentUnitPrice(rentPrice);
        lc.setPropertyUnitPrice(propPrice);
        BigDecimal incPct = nz(fc.getIncreaseRate());
        lc.setEscalationRate(incPct.divide(BigDecimal.valueOf(100), 4, java.math.RoundingMode.HALF_UP));
        if (incPct.signum() > 0) {
            lc.setEscalationMonths(12);
        }
        applyDepositSplitFromFormal(lc, fc.getDeposit(), area, rentPrice, propPrice);
        lc.setDepositTerms("2个月租金及2个月物管费");
        lc.setRentDepositStatus(0);
        lc.setRentDepositPaid(BigDecimal.ZERO);
        lc.setPropertyDepositStatus(0);
        lc.setPropertyDepositPaid(BigDecimal.ZERO);
        lc.setSeqNo(nextLeaseContractSeqNo());
        lc.setStatus(1);
        lc.setRemark(fc.getRemark());
        contractMapper.insert(lc);
    }

    /**
     * 编辑草稿正式合同时，同步更新其刚自动生成的「合同基础台账」记录（仅限草稿状态调用，不影响既有台账）。
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateLedgerFromDraftFormalContract(com.zhyq.park.contract.entity.Contract fc, String tenantName) {
        if (fc == null || fc.getId() == null) return;
        if (fc.getContractType() != null && fc.getContractType() != 1) return;
        LeaseContract lc = contractMapper.selectOne(new LambdaQueryWrapper<LeaseContract>()
                .eq(LeaseContract::getBizContractId, fc.getId())
                .last("LIMIT 1"));
        if (lc == null) {
            syncNewFormalContractToLedger(fc, tenantName);
            return;
        }
        if (StringUtils.hasText(tenantName)) lc.setTenantName(tenantName.trim());
        lc.setTenantRefId(fc.getTenantRefId());
        lc.setProjectId(fc.getProjectId());
        if (StringUtils.hasText(fc.getCode())) lc.setAgreementNo(fc.getCode().trim());
        if (StringUtils.hasText(fc.getLeaseScope())) lc.setUnitName(fc.getLeaseScope().trim());
        BigDecimal area = nz(fc.getRentArea());
        BigDecimal rentPrice = nz(fc.getRentPrice());
        BigDecimal propPrice = fc.getPropertyPrice() != null ? fc.getPropertyPrice() : nz(lc.getPropertyUnitPrice());
        lc.setLeaseArea(area);
        lc.setStartDate(fc.getStartDate());
        lc.setEndDate(fc.getEndDate());
        lc.setTotalMonths(calcContractMonths(fc.getStartDate(), fc.getEndDate()));
        lc.setRentUnitPrice(rentPrice);
        lc.setPropertyUnitPrice(propPrice);
        if (fc.getIncreaseRate() != null) {
            lc.setEscalationRate(fc.getIncreaseRate().divide(BigDecimal.valueOf(100), 4, java.math.RoundingMode.HALF_UP));
        }
        if (nz(lc.getRentDepositPaid()).signum() == 0 && nz(lc.getPropertyDepositPaid()).signum() == 0) {
            applyDepositSplitFromFormal(lc, fc.getDeposit(), area, rentPrice, propPrice);
        }
        lc.setRemark(fc.getRemark());
        contractMapper.updateById(lc);
    }

    /** 删除草稿正式合同时，若关联基础台账尚未产生保证金实收则一并删除。 */
    @Transactional(rollbackFor = Exception.class)
    public void deleteLedgerForDraftFormalContract(Long bizContractId) {
        if (bizContractId == null) return;
        LeaseContract lc = contractMapper.selectOne(new LambdaQueryWrapper<LeaseContract>()
                .eq(LeaseContract::getBizContractId, bizContractId)
                .last("LIMIT 1"));
        if (lc != null && nz(lc.getRentDepositPaid()).signum() == 0 && nz(lc.getPropertyDepositPaid()).signum() == 0) {
            contractMapper.deleteById(lc.getId());
        }
    }

    private Integer calcContractMonths(LocalDate start, LocalDate end) {
        if (start == null || end == null || end.isBefore(start)) return null;
        java.time.Period p = java.time.Period.between(start, end.plusDays(1));
        int months = p.getYears() * 12 + p.getMonths() + (p.getDays() >= 15 ? 1 : 0);
        return Math.max(months, 1);
    }

    private void applyDepositSplitFromFormal(LeaseContract lc, BigDecimal totalDeposit,
                                             BigDecimal area, BigDecimal rentPrice, BigDecimal propPrice) {
        BigDecimal stdRentDep = area.multiply(rentPrice).multiply(BigDecimal.valueOf(2))
                .setScale(2, java.math.RoundingMode.HALF_UP);
        BigDecimal stdPropDep = area.multiply(propPrice).multiply(BigDecimal.valueOf(2))
                .setScale(2, java.math.RoundingMode.HALF_UP);
        if (totalDeposit != null && totalDeposit.signum() > 0) {
            BigDecimal dep = totalDeposit.setScale(2, java.math.RoundingMode.HALF_UP);
            if (stdPropDep.signum() > 0 && dep.compareTo(stdPropDep) > 0) {
                lc.setPropertyDeposit(stdPropDep);
                lc.setRentDeposit(dep.subtract(stdPropDep));
            } else {
                lc.setRentDeposit(dep);
                lc.setPropertyDeposit(BigDecimal.ZERO);
            }
        } else {
            lc.setRentDeposit(stdRentDep);
            lc.setPropertyDeposit(stdPropDep);
        }
    }

    private int nextLeaseContractSeqNo() {
        try {
            Integer max = jdbc.queryForObject(
                    "SELECT COALESCE(MAX(seq_no), 0) FROM eng_lease_contract WHERE deleted = 0", Integer.class);
            return (max == null ? 0 : max) + 1;
        } catch (Exception e) {
            return 1;
        }
    }

    public List<LeaseContract> listDeposits(boolean includeDisabled) {
        List<LeaseContract> list = listContracts(includeDisabled);
        if (list.isEmpty()) return list;
        String ids = list.stream().map(c -> String.valueOf(c.getId())).collect(Collectors.joining(","));
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Map<String, Object> r : jdbc.queryForList(
                "SELECT biz_type, biz_id, COUNT(*) AS c FROM sys_file WHERE deleted = 0"
                        + " AND biz_type IN ('lease_deposit_rent_receipt','lease_deposit_property_receipt')"
                        + " AND biz_id IN (" + ids + ") GROUP BY biz_type, biz_id")) {
            counts.put(r.get("biz_type") + ":" + r.get("biz_id"), ((Number) r.get("c")).intValue());
        }
        for (LeaseContract c : list) {
            if (c.getRentDepositStatus() == null) c.setRentDepositStatus(0);
            if (c.getRentDepositPaid() == null) c.setRentDepositPaid(BigDecimal.ZERO);
            if (c.getPropertyDepositStatus() == null) c.setPropertyDepositStatus(0);
            if (c.getPropertyDepositPaid() == null) c.setPropertyDepositPaid(BigDecimal.ZERO);
            c.setRentReceiptCount(counts.getOrDefault("lease_deposit_rent_receipt:" + c.getId(), 0));
            c.setPropertyReceiptCount(counts.getOrDefault("lease_deposit_property_receipt:" + c.getId(), 0));
        }
        return list;
    }

    @Transactional(rollbackFor = Exception.class)
    public LeaseContract updateDeposit(Long contractId, DepositUpdate req) {
        if (contractId == null || req == null) throw new BizException("保证金参数不能为空");
        LeaseContract existed = contractMapper.selectById(contractId);
        if (existed == null) throw new BizException(404, "合同不存在: " + contractId);
        if (req.rentDeposit() != null && req.rentDeposit().signum() < 0) throw new BizException("租金保证金不能为负");
        if (req.propertyDeposit() != null && req.propertyDeposit().signum() < 0) throw new BizException("物业保证金不能为负");
        if (req.rentDepositPaid() != null && req.rentDepositPaid().signum() < 0) throw new BizException("租金保证金已缴金额不能为负");
        if (req.propertyDepositPaid() != null && req.propertyDepositPaid().signum() < 0) throw new BizException("物业保证金已缴金额不能为负");
        int rentSt = normalizeDepositStatus(req.rentDepositStatus(), existed.getRentDepositStatus());
        int propSt = normalizeDepositStatus(req.propertyDepositStatus(), existed.getPropertyDepositStatus());
        LambdaUpdateWrapper<LeaseContract> uw = new LambdaUpdateWrapper<LeaseContract>()
                .eq(LeaseContract::getId, contractId)
                .set(LeaseContract::getRentDepositStatus, rentSt)
                .set(LeaseContract::getRentDepositPaid, req.rentDepositPaid() != null ? req.rentDepositPaid() : nz(existed.getRentDepositPaid()))
                .set(LeaseContract::getRentDepositPaidDate, req.rentDepositPaidDate())
                .set(LeaseContract::getPropertyDepositStatus, propSt)
                .set(LeaseContract::getPropertyDepositPaid, req.propertyDepositPaid() != null ? req.propertyDepositPaid() : nz(existed.getPropertyDepositPaid()))
                .set(LeaseContract::getPropertyDepositPaidDate, req.propertyDepositPaidDate())
                .set(LeaseContract::getDepositRemark, req.depositRemark());
        if (req.rentDeposit() != null) uw.set(LeaseContract::getRentDeposit, req.rentDeposit());
        if (req.propertyDeposit() != null) uw.set(LeaseContract::getPropertyDeposit, req.propertyDeposit());
        if (req.depositTerms() != null) uw.set(LeaseContract::getDepositTerms, req.depositTerms());
        contractMapper.update(null, uw);
        return listDeposits(true).stream().filter(c -> Objects.equals(c.getId(), contractId)).findFirst()
                .orElseGet(() -> contractMapper.selectById(contractId));
    }

    public DepositNoticeConfig getDepositConfig() {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM eng_deposit_config WHERE id = 1 LIMIT 1");
        if (!rows.isEmpty()) {
            Map<String, Object> r = rows.get(0);
            Map<String, String> map = hasMaskedMarker(
                    Objects.toString(r.get("rent_payment_account"), null),
                    Objects.toString(r.get("property_payment_account"), null))
                    ? loadMaskedToPlainMap() : Map.of();
            String rentAcc = unmaskText(Objects.toString(r.get("rent_payment_account"), ""), map);
            String propAcc = unmaskText(Objects.toString(r.get("property_payment_account"), ""), map);
            return new DepositNoticeConfig(
                    Objects.toString(r.get("park_name"), DEFAULT_PARK),
                    Objects.toString(r.get("notice_prefix"), "DIPARK"),
                    toLocalDate(r.get("issue_date")),
                    toLocalDate(r.get("due_date")),
                    Objects.toString(r.get("rent_payee_name"), ""),
                    rentAcc,
                    Objects.toString(r.get("rent_contact_name"), ""),
                    Objects.toString(r.get("rent_contact_phone"), ""),
                    Objects.toString(r.get("property_payee_name"), ""),
                    propAcc,
                    Objects.toString(r.get("property_contact_name"), ""),
                    Objects.toString(r.get("property_contact_phone"), "")
            );
        }
        // 首次未单独配置时，优先沿用最新租金/物业费账期(自动解密完整账号)或财务收款账户表
        LeaseFeePeriod latest = periodMapper.selectOne(new LambdaQueryWrapper<LeaseFeePeriod>()
                .orderByDesc(LeaseFeePeriod::getPeriod).last("LIMIT 1"));
        if (latest != null) {
            unmaskPeriodAccountsIfNeeded(latest);
            return new DepositNoticeConfig(
                    StringUtils.hasText(latest.getParkName()) ? latest.getParkName() : DEFAULT_PARK,
                    StringUtils.hasText(latest.getNoticePrefix()) ? latest.getNoticePrefix() : "DIPARK",
                    LocalDate.now(),
                    null,
                    Objects.toString(latest.getRentPayeeName(), ""),
                    Objects.toString(latest.getRentPaymentAccount(), ""),
                    Objects.toString(latest.getRentContactName(), ""),
                    Objects.toString(latest.getRentContactPhone(), ""),
                    Objects.toString(latest.getPropertyPayeeName(), ""),
                    Objects.toString(latest.getPropertyPaymentAccount(), ""),
                    Objects.toString(latest.getPropertyContactName(), ""),
                    Objects.toString(latest.getPropertyContactPhone(), "")
            );
        }
        LeaseFeePeriod tmp = new LeaseFeePeriod();
        populateDefaultPayeesFromCollectionAccounts(tmp);
        return new DepositNoticeConfig(
                DEFAULT_PARK, "DIPARK", LocalDate.now(), null,
                Objects.toString(tmp.getRentPayeeName(), ""),
                Objects.toString(tmp.getRentPaymentAccount(), ""),
                "", "",
                Objects.toString(tmp.getPropertyPayeeName(), ""),
                Objects.toString(tmp.getPropertyPaymentAccount(), ""),
                "", ""
        );
    }

    @Transactional(rollbackFor = Exception.class)
    public DepositNoticeConfig saveDepositConfig(DepositNoticeConfig req) {
        if (req == null) throw new BizException("配置参数不能为空");
        String park = StringUtils.hasText(req.parkName()) ? req.parkName().trim() : DEFAULT_PARK;
        String prefix = StringUtils.hasText(req.noticePrefix()) ? req.noticePrefix().trim() : "DIPARK";
        Long cnt = jdbc.queryForObject("SELECT COUNT(*) FROM eng_deposit_config WHERE id = 1", Long.class);
        if (cnt != null && cnt > 0) {
            jdbc.update("""
                    UPDATE eng_deposit_config
                    SET park_name=?, notice_prefix=?, issue_date=?, due_date=?,
                        rent_payee_name=?, rent_payment_account=?, rent_contact_name=?, rent_contact_phone=?,
                        property_payee_name=?, property_payment_account=?, property_contact_name=?, property_contact_phone=?,
                        update_time=NOW()
                    WHERE id = 1
                    """,
                    park, prefix, req.issueDate(), req.dueDate(),
                    req.rentPayeeName(), req.rentPaymentAccount(), req.rentContactName(), req.rentContactPhone(),
                    req.propertyPayeeName(), req.propertyPaymentAccount(), req.propertyContactName(), req.propertyContactPhone());
        } else {
            jdbc.update("""
                    INSERT INTO eng_deposit_config (
                        id, park_name, notice_prefix, issue_date, due_date,
                        rent_payee_name, rent_payment_account, rent_contact_name, rent_contact_phone,
                        property_payee_name, property_payment_account, property_contact_name, property_contact_phone,
                        update_time
                    ) VALUES (1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NOW())
                    """,
                    park, prefix, req.issueDate(), req.dueDate(),
                    req.rentPayeeName(), req.rentPaymentAccount(), req.rentContactName(), req.rentContactPhone(),
                    req.propertyPayeeName(), req.propertyPaymentAccount(), req.propertyContactName(), req.propertyContactPhone());
        }
        return getDepositConfig();
    }

    /** 按「2个月租金 + 2个月物管费」标准校准在租合同的应收保证金(不影响已缴金额与回执) */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> calibrateDepositsTwoMonths() {
        List<LeaseContract> contracts = listContracts(false);
        int updated = 0;
        for (LeaseContract c : contracts) {
            BigDecimal twoMonthsRent = twoMonthsRentOf(c);
            BigDecimal twoMonthsProp = twoMonthsPropertyOf(c);
            boolean diff = c.getRentDeposit() == null || c.getRentDeposit().compareTo(twoMonthsRent) != 0
                    || c.getPropertyDeposit() == null || c.getPropertyDeposit().compareTo(twoMonthsProp) != 0;
            if (diff) {
                contractMapper.update(null, new LambdaUpdateWrapper<LeaseContract>()
                        .eq(LeaseContract::getId, c.getId())
                        .set(LeaseContract::getRentDeposit, twoMonthsRent)
                        .set(LeaseContract::getPropertyDeposit, twoMonthsProp));
                updated++;
            }
        }
        return Map.of("total", contracts.size(), "updated", updated);
    }

    static BigDecimal twoMonthsRentOf(LeaseContract c) {
        if (c == null) return BigDecimal.ZERO;
        BigDecimal monthly = (c.getFixedMonthlyRent() != null && c.getFixedMonthlyRent().signum() > 0)
                ? c.getFixedMonthlyRent()
                : nz(c.getLeaseArea()).multiply(nz(c.getRentUnitPrice()));
        return LeaseFeeCalculator.money(monthly.multiply(BigDecimal.valueOf(2)));
    }

    static BigDecimal twoMonthsPropertyOf(LeaseContract c) {
        if (c == null) return BigDecimal.ZERO;
        BigDecimal monthly = nz(c.getLeaseArea()).multiply(nz(c.getPropertyUnitPrice()));
        return LeaseFeeCalculator.money(monthly.multiply(BigDecimal.valueOf(2)));
    }

    private static LocalDate toLocalDate(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDate ld) return ld;
        if (v instanceof java.sql.Date d) return d.toLocalDate();
        try { return LocalDate.parse(v.toString().substring(0, 10)); } catch (Exception e) { return null; }
    }

    private static int normalizeDepositStatus(Integer status, Integer fallback) {
        int val = status != null ? status : (fallback != null ? fallback : 0);
        if (val < 0 || val > 2) throw new BizException("保证金状态只能为 0(未缴纳)、1(部分缴纳) 或 2(已缴纳)");
        return val;
    }

    @Transactional(rollbackFor = Exception.class)
    public LeaseContract saveContract(LeaseContract input) {
        validateContract(input);
        normalizeFixedRent(input);
        if (input.getTenantRefId() == null) {
            input.setTenantRefId(lookupTenantRefId(input.getTenantName()));
        }
        LeaseContract beforeSnapshot = null;
        if (input.getId() == null) {
            if (input.getSeqNo() == null) {
                Integer maxSeq = contractMapper.selectList(new LambdaQueryWrapper<LeaseContract>())
                        .stream().map(LeaseContract::getSeqNo).filter(Objects::nonNull).max(Integer::compareTo).orElse(0);
                input.setSeqNo(maxSeq + 1);
            }
            if (input.getStatus() == null) input.setStatus(1);
            if (input.getEscalationMonths() == null || input.getEscalationMonths() <= 0) input.setEscalationMonths(36);
            if (input.getEscalationRate() == null) input.setEscalationRate(BigDecimal.ZERO);
            if (input.getPropertyUnitPrice() == null) input.setPropertyUnitPrice(new BigDecimal("2"));
            if (input.getRentDeposit() == null) input.setRentDeposit(twoMonthsRentOf(input));
            if (input.getPropertyDeposit() == null) input.setPropertyDeposit(twoMonthsPropertyOf(input));
            if (input.getRentDepositStatus() == null) input.setRentDepositStatus(0);
            if (input.getRentDepositPaid() == null) input.setRentDepositPaid(BigDecimal.ZERO);
            if (input.getPropertyDepositStatus() == null) input.setPropertyDepositStatus(0);
            if (input.getPropertyDepositPaid() == null) input.setPropertyDepositPaid(BigDecimal.ZERO);
            if (input.getInvoiceTitle() == null) input.setInvoiceTitle("");
            if (input.getInvoiceTaxNo() == null) input.setInvoiceTaxNo("");
            if (input.getInvoiceType() == null) input.setInvoiceType("");
            if (input.getInvoiceTaxpayerType() == null) input.setInvoiceTaxpayerType("");
            if (input.getInvoiceBankName() == null) input.setInvoiceBankName("");
            if (input.getInvoiceBankAccount() == null) input.setInvoiceBankAccount("");
            if (input.getInvoiceAddress() == null) input.setInvoiceAddress("");
            if (input.getInvoicePhone() == null) input.setInvoicePhone("");
            if (input.getInvoiceEmail() == null) input.setInvoiceEmail("");
            contractMapper.insert(input);
        } else {
            LeaseContract existed = contractMapper.selectById(input.getId());
            if (existed == null) throw new BizException("合同不存在: " + input.getId());
            beforeSnapshot = existed;
            if (input.getRentDepositStatus() == null) input.setRentDepositStatus(existed.getRentDepositStatus());
            if (input.getRentDepositPaid() == null) input.setRentDepositPaid(existed.getRentDepositPaid());
            if (input.getRentDepositPaidDate() == null) input.setRentDepositPaidDate(existed.getRentDepositPaidDate());
            if (input.getPropertyDepositStatus() == null) input.setPropertyDepositStatus(existed.getPropertyDepositStatus());
            if (input.getPropertyDepositPaid() == null) input.setPropertyDepositPaid(existed.getPropertyDepositPaid());
            if (input.getPropertyDepositPaidDate() == null) input.setPropertyDepositPaidDate(existed.getPropertyDepositPaidDate());
            if (input.getDepositRemark() == null) input.setDepositRemark(existed.getDepositRemark());
            if (input.getBizContractId() == null) input.setBizContractId(existed.getBizContractId());
            if (input.getPropertyBizContractId() == null) input.setPropertyBizContractId(existed.getPropertyBizContractId());
            if (input.getInvoiceTitle() == null) input.setInvoiceTitle(existed.getInvoiceTitle());
            if (input.getInvoiceTaxNo() == null) input.setInvoiceTaxNo(existed.getInvoiceTaxNo());
            if (input.getInvoiceType() == null) input.setInvoiceType(existed.getInvoiceType());
            if (input.getInvoiceTaxpayerType() == null) input.setInvoiceTaxpayerType(existed.getInvoiceTaxpayerType());
            if (input.getInvoiceBankName() == null) input.setInvoiceBankName(existed.getInvoiceBankName());
            if (input.getInvoiceBankAccount() == null) input.setInvoiceBankAccount(existed.getInvoiceBankAccount());
            if (input.getInvoiceAddress() == null) input.setInvoiceAddress(existed.getInvoiceAddress());
            if (input.getInvoicePhone() == null) input.setInvoicePhone(existed.getInvoicePhone());
            if (input.getInvoiceEmail() == null) input.setInvoiceEmail(existed.getInvoiceEmail());
            contractMapper.updateById(input);
            if (input.getBizContractId() != null) {
                syncLedgerToFormalContract(input);
            }
        }
        touchDrafts();
        LeaseContract saved = contractMapper.selectById(input.getId());
        if (saved != null && invoiceInfoUpdated(beforeSnapshot, saved)) {
            triggerDingTalkOnContractInvoiceUpdated(saved);
        }
        return saved;
    }

    private static boolean invoiceInfoUpdated(LeaseContract before, LeaseContract after) {
        boolean hasAny = StringUtils.hasText(after.getInvoiceTitle())
                || StringUtils.hasText(after.getInvoiceTaxNo())
                || StringUtils.hasText(after.getInvoiceBankAccount());
        if (!hasAny) return false;
        if (before == null) return true;
        return !Objects.equals(s(before.getInvoiceTitle()), s(after.getInvoiceTitle()))
                || !Objects.equals(s(before.getInvoiceTaxNo()), s(after.getInvoiceTaxNo()))
                || !Objects.equals(s(before.getInvoiceType()), s(after.getInvoiceType()))
                || !Objects.equals(s(before.getInvoiceTaxpayerType()), s(after.getInvoiceTaxpayerType()))
                || !Objects.equals(s(before.getInvoiceBankName()), s(after.getInvoiceBankName()))
                || !Objects.equals(s(before.getInvoiceBankAccount()), s(after.getInvoiceBankAccount()))
                || !Objects.equals(s(before.getInvoiceAddress()), s(after.getInvoiceAddress()))
                || !Objects.equals(s(before.getInvoicePhone()), s(after.getInvoicePhone()))
                || !Objects.equals(s(before.getInvoiceEmail()), s(after.getInvoiceEmail()));
    }

    private static String s(String v) {
        return v == null ? "" : v.trim();
    }

    /** 合同基础台账补齐或更新开票信息后，自动为该租户「已收款未开票」的非租金账单重推钉钉财务开票通知 */
    private void triggerDingTalkOnContractInvoiceUpdated(LeaseContract saved) {
        if (dingTalkNotify == null || !StringUtils.hasText(saved.getTenantName())) return;
        String tenantName = saved.getTenantName().trim();
        Runnable task = () -> {
            if (utilityNoticeMapper != null) {
                List<FeeNotice> pendingUtility = utilityNoticeMapper.selectList(new LambdaQueryWrapper<FeeNotice>()
                        .eq(FeeNotice::getTenantName, tenantName)
                        .in(FeeNotice::getPaymentStatus, FeeNoticePaymentService.STATUS_PAID, FeeNoticePaymentService.STATUS_PARTIAL)
                        .and(w -> w.isNull(FeeNotice::getInvoiceStatus).or().eq(FeeNotice::getInvoiceStatus, 0))
                        .orderByDesc(FeeNotice::getPeriod));
                for (FeeNotice n : pendingUtility) {
                    dingTalkNotify.notifyAfterReceipt(
                            "水电及垃圾费", n.getNoticeNo(), n.getPeriod(),
                            n.getTenantName(), n.getUnitName(),
                            n.getTotalDue(), n.getReceivedAmount(),
                            PublicInvoiceUploadTokenService.MODE_UTILITY, n.getId());
                }
            }
            List<LeaseFeeNotice> pendingLease = noticeMapper.selectList(new LambdaQueryWrapper<LeaseFeeNotice>()
                    .eq(LeaseFeeNotice::getTenantName, tenantName)
                    .ne(LeaseFeeNotice::getFeeCategory, "RENT")
                    .in(LeaseFeeNotice::getPaymentStatus, LeaseFeePaymentService.STATUS_PAID, LeaseFeePaymentService.STATUS_PARTIAL)
                    .and(w -> w.isNull(LeaseFeeNotice::getInvoiceStatus).or().eq(LeaseFeeNotice::getInvoiceStatus, 0))
                    .orderByDesc(LeaseFeeNotice::getPeriod));
            for (LeaseFeeNotice n : pendingLease) {
                dingTalkNotify.notifyAfterReceipt(
                        n.getFeeCategory(), n.getNoticeNo(), n.getPeriod(),
                        n.getTenantName(), n.getUnitName(),
                        n.getTotalDue(), n.getReceivedAmount(),
                        PublicInvoiceUploadTokenService.MODE_LEASE, n.getId());
            }
        };
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCommit() { task.run(); }
                    });
        } else {
            task.run();
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteContract(Long id) {
        LeaseContract existed = contractMapper.selectById(id);
        if (existed == null) return;
        contractMapper.deleteById(id);
        touchDrafts();
    }

    private static void normalizeFixedRent(LeaseContract c) {
        if (c.getFixedMonthlyRent() != null && c.getFixedMonthlyRent().signum() <= 0) {
            c.setFixedMonthlyRent(null);
        }
        if (c.getRentUnitPrice() == null) {
            if (c.getFixedMonthlyRent() != null && c.getLeaseArea() != null && c.getLeaseArea().signum() > 0) {
                c.setRentUnitPrice(c.getFixedMonthlyRent().divide(c.getLeaseArea(), 12, java.math.RoundingMode.HALF_UP));
            } else {
                c.setRentUnitPrice(BigDecimal.ZERO);
            }
        }
    }

    private static void validateContract(LeaseContract c) {
        if (c == null) throw new BizException("合同参数不能为空");
        if (!StringUtils.hasText(c.getTenantName())) throw new BizException("请填写租户名称");
        if (!StringUtils.hasText(c.getUnitName())) throw new BizException("请填写楼层/区域");
        if (c.getStartDate() == null || c.getEndDate() == null) throw new BizException("请填写合同起租日与到期日");
        if (c.getEndDate().isBefore(c.getStartDate())) throw new BizException("合同到期日不能早于起租日");
        if (c.getLeaseArea() == null || c.getLeaseArea().signum() < 0) throw new BizException("计租面积不能为负");
        if (c.getFixedMonthlyRent() != null && c.getFixedMonthlyRent().signum() < 0) throw new BizException("月固定总价不能为负");
        boolean hasFixed = c.getFixedMonthlyRent() != null && c.getFixedMonthlyRent().signum() > 0;
        if (!hasFixed && (c.getRentUnitPrice() == null || c.getRentUnitPrice().signum() < 0)) throw new BizException("请填写月租金单价或月固定总价");
        if (c.getRentUnitPrice() != null && c.getRentUnitPrice().signum() < 0) throw new BizException("月租金单价不能为负");
        if (c.getPropertyUnitPrice() != null && c.getPropertyUnitPrice().signum() < 0) throw new BizException("月物业费单价不能为负");
        if (c.getEscalationRate() != null && c.getEscalationRate().signum() < 0) throw new BizException("递增比例不能为负");
    }

    // ------------------------------------------------------------------ 年月表 & 账期

    public List<MonthOverview> overview(int year) {
        if (year < 2000 || year > 2100) throw new BizException("年份不合法");
        List<LeaseContract> contracts = listContracts(false);
        List<LeaseFeePeriod> periods = decorate(periodMapper.selectList(new LambdaQueryWrapper<LeaseFeePeriod>()
                .ge(LeaseFeePeriod::getPeriod, year + "-01").le(LeaseFeePeriod::getPeriod, year + "-12")
                .orderByAsc(LeaseFeePeriod::getPeriod)));
        Map<String, LeaseFeePeriod> periodMap = periods.stream()
                .collect(Collectors.toMap(LeaseFeePeriod::getPeriod, p -> p, (a, b) -> a, LinkedHashMap::new));

        Map<Long, List<LeaseFeeEntry>> entriesByPeriod = new LinkedHashMap<>();
        Map<Long, int[]> noticeCounts = new LinkedHashMap<>();
        Map<Long, BigDecimal[]> noticeTotals = new LinkedHashMap<>();
        Map<String, Integer> files = new LinkedHashMap<>();

        if (!periods.isEmpty()) {
            String ids = periods.stream().map(x -> String.valueOf(x.getId())).collect(Collectors.joining(","));
            for (LeaseFeeEntry e : entryMapper.selectList(new LambdaQueryWrapper<LeaseFeeEntry>()
                    .in(LeaseFeeEntry::getLeasePeriodId, periods.stream().map(LeaseFeePeriod::getId).toList()))) {
                entriesByPeriod.computeIfAbsent(e.getLeasePeriodId(), k -> new ArrayList<>()).add(e);
            }
            for (Map<String, Object> r : jdbc.queryForList(
                    "SELECT lease_period_id, fee_category, COUNT(*) AS c, COALESCE(SUM(total_due), 0) AS s"
                            + " FROM eng_lease_fee_notice WHERE deleted = 0 AND lease_period_id IN (" + ids + ")"
                            + " GROUP BY lease_period_id, fee_category")) {
                Long pid = ((Number) r.get("lease_period_id")).longValue();
                String cat = String.valueOf(r.get("fee_category"));
                int c = ((Number) r.get("c")).intValue();
                BigDecimal s = (BigDecimal) r.get("s");
                int[] cnt = noticeCounts.computeIfAbsent(pid, k -> new int[2]);
                BigDecimal[] tot = noticeTotals.computeIfAbsent(pid, k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
                if (LeaseFeeNotice.CAT_RENT.equals(cat)) { cnt[0] = c; tot[0] = s; }
                else { cnt[1] = c; tot[1] = s; }
            }
            for (Map<String, Object> r : jdbc.queryForList(
                    "SELECT biz_type, biz_id, COUNT(*) AS c FROM sys_file WHERE deleted = 0"
                            + " AND biz_type IN ('energy_fee_rent','energy_fee_property')"
                            + " AND biz_id IN (" + ids + ") GROUP BY biz_type, biz_id")) {
                files.put(r.get("biz_type") + ":" + r.get("biz_id"), ((Number) r.get("c")).intValue());
            }
        }

        List<MonthOverview> out = new ArrayList<>();
        for (int m = 1; m <= 12; m++) {
            YearMonth ym = YearMonth.of(year, m);
            String key = ym.toString();
            LeaseFeePeriod p = periodMap.get(key);
            if (p != null && LeaseFeePeriod.ST_CONFIRMED.equals(p.getStatus())) {
                Sheet frozen = readSnapshot(p);
                int[] cnt = noticeCounts.getOrDefault(p.getId(), new int[2]);
                BigDecimal[] tot = noticeTotals.getOrDefault(p.getId(), new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
                BigDecimal rentTot = cnt[0] > 0 ? tot[0] : (frozen != null ? nz(frozen.payableRentTotal()) : nz(p.getRentTotalAmount()));
                BigDecimal propTot = cnt[1] > 0 ? tot[1] : (frozen != null ? nz(frozen.payablePropertyTotal()) : nz(p.getPropertyTotalAmount()));
                out.add(new MonthOverview(key, p.getId(), p.getStatus(), false,
                        frozen == null ? 0 : frozen.rows().size(),
                        rentTot, propTot, rentTot.add(propTot),
                        cnt[0] + cnt[1], cnt[0], cnt[1],
                        files.getOrDefault("energy_fee_rent:" + p.getId(), 0),
                        files.getOrDefault("energy_fee_property:" + p.getId(), 0)));
                continue;
            }
            Map<Long, LeaseFeeEntry> entryMap = new LinkedHashMap<>();
            if (p != null) {
                for (LeaseFeeEntry e : entriesByPeriod.getOrDefault(p.getId(), List.of())) {
                    entryMap.put(e.getContractId(), e);
                }
            }
            List<ContractMonthRow> rows = LeaseFeeCalculator.calculateMonth(ym, contracts, entryMap);
            if (p == null && rows.isEmpty()) {
                continue;
            }
            BigDecimal rentTot = rows.stream().map(ContractMonthRow::getPayableRent).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal propTot = rows.stream().map(ContractMonthRow::getPayableProperty).reduce(BigDecimal.ZERO, BigDecimal::add);
            int[] cnt = p == null ? new int[2] : noticeCounts.getOrDefault(p.getId(), new int[2]);
            if (p != null && (cnt[0] > 0 || cnt[1] > 0)) {
                BigDecimal[] tot = noticeTotals.get(p.getId());
                if (tot != null) {
                    if (cnt[0] > 0) rentTot = tot[0];
                    if (cnt[1] > 0) propTot = tot[1];
                }
            }
            out.add(new MonthOverview(key, p == null ? null : p.getId(),
                    p == null ? LeaseFeePeriod.ST_DRAFT : p.getStatus(),
                    p != null && Boolean.TRUE.equals(p.getNoticeStale()),
                    rows.size(), LeaseFeeCalculator.money(rentTot), LeaseFeeCalculator.money(propTot),
                    LeaseFeeCalculator.money(rentTot.add(propTot)),
                    cnt[0] + cnt[1], cnt[0], cnt[1],
                    p == null ? 0 : files.getOrDefault("energy_fee_rent:" + p.getId(), 0),
                    p == null ? 0 : files.getOrDefault("energy_fee_property:" + p.getId(), 0)));
        }
        return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public LeaseFeePeriod open(String period, Long ignoredProjectId) {
        YearMonth ym = parse(period);
        LeaseFeePeriod existed = periodMapper.selectOne(new LambdaQueryWrapper<LeaseFeePeriod>()
                .eq(LeaseFeePeriod::getPeriod, ym.toString()).last("LIMIT 1"));
        if (existed != null) {
            unmaskPeriodAccountsIfNeeded(existed);
            LocalDate today = LocalDate.now();
            if (LeaseFeePeriod.ST_DRAFT.equals(existed.getStatus())
                    && existed.getGeneratedTime() == null
                    && !today.equals(existed.getIssueDate())) {
                existed.setIssueDate(today);
                periodMapper.update(null, new LambdaUpdateWrapper<LeaseFeePeriod>()
                        .eq(LeaseFeePeriod::getId, existed.getId())
                        .set(LeaseFeePeriod::getIssueDate, today));
            }
            return decorate(existed);
        }
        LeaseFeePeriod latest = periodMapper.selectOne(new LambdaQueryWrapper<LeaseFeePeriod>()
                .orderByDesc(LeaseFeePeriod::getPeriod).last("LIMIT 1"));
        LeaseFeePeriod p = new LeaseFeePeriod();
        p.setProjectId(null);
        p.setPeriod(ym.toString());
        p.setPeriodStart(ym.atDay(1));
        p.setPeriodEnd(ym.atEndOfMonth());
        p.setStatus(LeaseFeePeriod.ST_DRAFT);
        p.setIssueDate(LocalDate.now());
        p.setDueDate(ym.atEndOfMonth());
        if (latest != null) {
            Map<String, String> maskedToPlain = hasMaskedMarker(latest.getRentPaymentAccount(), latest.getPropertyPaymentAccount())
                    ? loadMaskedToPlainMap() : Map.of();
            p.setParkName(latest.getParkName());
            p.setNoticePrefix(latest.getNoticePrefix());
            p.setRentPayeeName(latest.getRentPayeeName());
            p.setRentPaymentAccount(unmaskText(latest.getRentPaymentAccount(), maskedToPlain));
            p.setRentContactName(latest.getRentContactName());
            p.setRentContactPhone(latest.getRentContactPhone());
            p.setPropertyPayeeName(latest.getPropertyPayeeName());
            p.setPropertyPaymentAccount(unmaskText(latest.getPropertyPaymentAccount(), maskedToPlain));
            p.setPropertyContactName(latest.getPropertyContactName());
            p.setPropertyContactPhone(latest.getPropertyContactPhone());
        } else {
            p.setParkName(DEFAULT_PARK);
            p.setNoticePrefix("DIPARK");
            populateDefaultPayeesFromCollectionAccounts(p);
        }
        try {
            periodMapper.insert(p);
        } catch (DuplicateKeyException e) {
            return decorate(periodMapper.selectOne(new LambdaQueryWrapper<LeaseFeePeriod>()
                    .eq(LeaseFeePeriod::getPeriod, ym.toString()).last("LIMIT 1")));
        }
        return decorate(p);
    }

    /** 首次建账期时从财务收款账户表解密读取租金/物业管理费完整对公收款账号(各自独立) */
    private void populateDefaultPayeesFromCollectionAccounts(LeaseFeePeriod p) {
        try {
            List<Map<String, Object>> accounts = jdbc.queryForList(
                    "SELECT account_type, account_name, bank_name, account_no_cipher, account_no_masked FROM fin_collection_account"
                            + " WHERE deleted = 0 AND status = 'ACTIVE' ORDER BY id ASC");
            for (Map<String, Object> a : accounts) {
                String type = String.valueOf(a.get("account_type") == null ? "" : a.get("account_type")).toUpperCase();
                String name = Objects.toString(a.get("account_name"), "");
                String bank = Objects.toString(a.get("bank_name"), "");
                String accountNo = decryptOrFallback(
                        Objects.toString(a.get("account_no_cipher"), ""),
                        Objects.toString(a.get("account_no_masked"), ""));
                String detail = (name + (bank.isBlank() ? "" : "\n开户行：" + bank) + (accountNo.isBlank() ? "" : "\n账号：" + accountNo)).trim();
                if (type.contains("RENT") && !StringUtils.hasText(p.getRentPayeeName())) {
                    p.setRentPayeeName(name);
                    p.setRentPaymentAccount(detail);
                } else if ((type.contains("PROPERTY") || type.contains("PM")) && !StringUtils.hasText(p.getPropertyPayeeName())) {
                    p.setPropertyPayeeName(name);
                    p.setPropertyPaymentAccount(detail);
                }
            }
        } catch (Exception ignored) {
            // 财务收款账户为空时允许留空,运营在「通知单抬头」中自行维护
        }
        if (!StringUtils.hasText(p.getRentPayeeName())) {
            p.setRentPayeeName("园区出租方（租金收取单位）");
        }
        if (!StringUtils.hasText(p.getPropertyPayeeName())) {
            p.setPropertyPayeeName("园区物业服务公司（物业管理费收取单位）");
        }
    }

    private String decryptOrFallback(String cipher, String masked) {
        if (StringUtils.hasText(cipher)) {
            try {
                String plain = encryption.decrypt(cipher);
                if (StringUtils.hasText(plain)) {
                    return plain.trim();
                }
            } catch (Exception ignored) {
                // 未配置加密密钥等异常环境时回退脱敏值，避免阻断打开账期
            }
        }
        return masked == null ? "" : masked.trim();
    }

    private Map<String, String> loadMaskedToPlainMap() {
        Map<String, String> map = new LinkedHashMap<>();
        try {
            List<Map<String, Object>> accounts = jdbc.queryForList(
                    "SELECT account_no_cipher, account_no_masked FROM fin_collection_account"
                            + " WHERE deleted = 0 AND status = 'ACTIVE' ORDER BY id ASC");
            for (Map<String, Object> a : accounts) {
                String masked = Objects.toString(a.get("account_no_masked"), "").trim();
                String cipher = Objects.toString(a.get("account_no_cipher"), "").trim();
                if (!masked.isEmpty() && !cipher.isEmpty()) {
                    String plain = decryptOrFallback(cipher, "");
                    if (!plain.isEmpty() && !plain.equals(masked)) {
                        map.put(masked, plain);
                    }
                }
            }
        } catch (Exception ignored) {
            // ignore
        }
        return map;
    }

    private void unmaskPeriodAccountsIfNeeded(LeaseFeePeriod p) {
        if (p == null || !hasMaskedMarker(p.getRentPaymentAccount(), p.getPropertyPaymentAccount())) {
            return;
        }
        Map<String, String> map = loadMaskedToPlainMap();
        if (map.isEmpty()) return;
        String newRent = unmaskText(p.getRentPaymentAccount(), map);
        String newProp = unmaskText(p.getPropertyPaymentAccount(), map);
        boolean changed = !Objects.equals(newRent, p.getRentPaymentAccount())
                || !Objects.equals(newProp, p.getPropertyPaymentAccount());
        if (changed) {
            p.setRentPaymentAccount(newRent);
            p.setPropertyPaymentAccount(newProp);
            periodMapper.update(null, new LambdaUpdateWrapper<LeaseFeePeriod>()
                    .eq(LeaseFeePeriod::getId, p.getId())
                    .set(LeaseFeePeriod::getRentPaymentAccount, newRent)
                    .set(LeaseFeePeriod::getPropertyPaymentAccount, newProp));
        }
    }

    static boolean hasMaskedMarker(String... texts) {
        for (String t : texts) {
            if (t != null && t.contains("****")) return true;
        }
        return false;
    }

    static String unmaskText(String text, Map<String, String> maskedToPlain) {
        if (text == null || !text.contains("****") || maskedToPlain == null || maskedToPlain.isEmpty()) {
            return text;
        }
        String out = text;
        for (Map.Entry<String, String> e : maskedToPlain.entrySet()) {
            if (out.contains(e.getKey())) {
                out = out.replace(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    public LeaseFeePeriod require(Long id) {
        LeaseFeePeriod p = periodMapper.selectById(id);
        if (p == null) throw new BizException("租金/物业费账期不存在: " + id);
        unmaskPeriodAccountsIfNeeded(p);
        return decorate(p);
    }

    private LeaseFeePeriod requireDraft(Long id) {
        LeaseFeePeriod p = require(id);
        if (LeaseFeePeriod.ST_CONFIRMED.equals(p.getStatus())) {
            throw new BizException("该账期已确认出账，请先撤销确认再改动");
        }
        return p;
    }

    @Transactional(rollbackFor = Exception.class)
    public LeaseFeePeriod updatePeriod(LeaseFeePeriod input) {
        LeaseFeePeriod existed = requireDraft(input.getId());
        if (input.getPeriodStart() != null && input.getPeriodEnd() != null
                && input.getPeriodEnd().isBefore(input.getPeriodStart())) {
            throw new BizException("计费期间止不能早于起");
        }
        LeaseFeePeriod p = new LeaseFeePeriod();
        p.setId(existed.getId());
        p.setPeriodStart(input.getPeriodStart());
        p.setPeriodEnd(input.getPeriodEnd());
        p.setParkName(input.getParkName());
        p.setNoticePrefix(input.getNoticePrefix());
        p.setRentPayeeName(input.getRentPayeeName());
        p.setRentPaymentAccount(input.getRentPaymentAccount());
        p.setRentContactName(input.getRentContactName());
        p.setRentContactPhone(input.getRentContactPhone());
        p.setPropertyPayeeName(input.getPropertyPayeeName());
        p.setPropertyPaymentAccount(input.getPropertyPaymentAccount());
        p.setPropertyContactName(input.getPropertyContactName());
        p.setPropertyContactPhone(input.getPropertyContactPhone());
        p.setIssueDate(input.getIssueDate());
        p.setDueDate(input.getDueDate());
        p.setRemark(input.getRemark());
        periodMapper.updateById(p);
        touch(existed.getId());
        return require(existed.getId());
    }

    // ------------------------------------------------------------------ 工作表 & 调整

    public Sheet sheet(Long periodId, String feeType) {
        LeaseFeePeriod p = require(periodId);
        if (LeaseFeePeriod.ST_CONFIRMED.equals(p.getStatus())) {
            Sheet frozen = readSnapshot(p);
            if (frozen != null) {
                return new Sheet(p, feeType, frozen.totalArea(), frozen.standardRentTotal(),
                        frozen.standardPropertyTotal(), frozen.payableRentTotal(), frozen.payablePropertyTotal(),
                        frozen.payableGrandTotal(), frozen.rows());
            }
        }
        return buildLiveSheet(p, feeType);
    }

    private Sheet buildLiveSheet(LeaseFeePeriod p, String feeType) {
        YearMonth ym = parse(p.getPeriod());
        List<LeaseContract> contracts = listContracts(false);
        Map<Long, LeaseFeeEntry> entryMap = entryMapper.selectList(new LambdaQueryWrapper<LeaseFeeEntry>()
                .eq(LeaseFeeEntry::getLeasePeriodId, p.getId()))
                .stream().collect(Collectors.toMap(LeaseFeeEntry::getContractId, e -> e, (a, b) -> b, LinkedHashMap::new));
        List<ContractMonthRow> rows = LeaseFeeCalculator.calculateMonth(ym, contracts, entryMap);
        BigDecimal totalArea = BigDecimal.ZERO;
        BigDecimal stdRent = BigDecimal.ZERO;
        BigDecimal stdProp = BigDecimal.ZERO;
        BigDecimal payRent = BigDecimal.ZERO;
        BigDecimal payProp = BigDecimal.ZERO;
        for (ContractMonthRow r : rows) {
            totalArea = totalArea.add(nz(r.getLeaseArea()));
            stdRent = stdRent.add(nz(r.getStandardRent()));
            stdProp = stdProp.add(nz(r.getStandardProperty()));
            payRent = payRent.add(nz(r.getPayableRent()));
            payProp = payProp.add(nz(r.getPayableProperty()));
        }
        return new Sheet(p, feeType, totalArea, LeaseFeeCalculator.money(stdRent), LeaseFeeCalculator.money(stdProp),
                LeaseFeeCalculator.money(payRent), LeaseFeeCalculator.money(payProp),
                LeaseFeeCalculator.money(payRent.add(payProp)), rows);
    }

    @Transactional(rollbackFor = Exception.class)
    public int saveEntries(Long periodId, List<EntryInput> inputs) {
        LeaseFeePeriod p = requireDraft(periodId);
        if (inputs == null || inputs.isEmpty()) return 0;
        int saved = 0;
        for (EntryInput in : inputs) {
            if (in == null || in.contractId() == null) continue;
            LeaseFeeEntry existed = entryMapper.selectOne(new LambdaQueryWrapper<LeaseFeeEntry>()
                    .eq(LeaseFeeEntry::getLeasePeriodId, periodId)
                    .eq(LeaseFeeEntry::getContractId, in.contractId()).last("LIMIT 1"));
            if (Boolean.TRUE.equals(in.resetDefault())) {
                if (existed != null) {
                    entryMapper.deleteById(existed.getId());
                    saved++;
                }
                continue;
            }
            if (in.rentFactor() != null && in.rentFactor().signum() < 0) throw new BizException("租金减免系数不能为负");
            if (in.propertyFactor() != null && in.propertyFactor().signum() < 0) throw new BizException("物业费减免系数不能为负");
            if (existed == null) {
                LeaseFeeEntry e = new LeaseFeeEntry();
                e.setLeasePeriodId(periodId);
                e.setPeriod(p.getPeriod());
                e.setContractId(in.contractId());
                e.setRentFactor(in.rentFactor());
                e.setPropertyFactor(in.propertyFactor());
                e.setRentAmountOverride(in.rentAmountOverride());
                e.setPropertyAmountOverride(in.propertyAmountOverride());
                e.setRemark(in.remark());
                entryMapper.insert(e);
            } else {
                LambdaUpdateWrapper<LeaseFeeEntry> uw = new LambdaUpdateWrapper<LeaseFeeEntry>()
                        .eq(LeaseFeeEntry::getId, existed.getId())
                        .set(LeaseFeeEntry::getRentFactor, in.rentFactor() != null ? in.rentFactor() : existed.getRentFactor())
                        .set(LeaseFeeEntry::getPropertyFactor, in.propertyFactor() != null ? in.propertyFactor() : existed.getPropertyFactor())
                        .set(LeaseFeeEntry::getRentAmountOverride, in.rentAmountOverride())
                        .set(LeaseFeeEntry::getPropertyAmountOverride, in.propertyAmountOverride())
                        .set(LeaseFeeEntry::getRemark, in.remark() != null ? in.remark() : existed.getRemark());
                entryMapper.update(null, uw);
            }
            saved++;
        }
        if (saved > 0) touch(periodId);
        return saved;
    }

    // ------------------------------------------------------------------ 通知单生成 / 查询 / 调整 / 删除

    @Transactional(rollbackFor = Exception.class)
    public GenerateResult generate(Long periodId) {
        payments.lockPeriod(periodId);
        LeaseFeePeriod p = requireDraft(periodId);
        Sheet live = buildLiveSheet(p, "ALL");
        List<LeaseFeeNotice> fresh = LeaseFeeCalculator.buildNotices(p, live.rows());

        List<LeaseFeeNotice> oldNotices = notices(periodId);
        Map<String, List<Long>> attachmentSources = payments.prepareRegeneration(oldNotices, fresh);
        Map<String, LeaseFeeNotice> oldByKey = new LinkedHashMap<>();
        for (LeaseFeeNotice old : oldNotices) {
            oldByKey.put(LeaseFeeCalculator.noticeKey(old), old);
        }

        // 保留既有缴费状态、已付/欠费/备注/手工增项
        List<Long> oldIds = oldNotices.stream().map(LeaseFeeNotice::getId).filter(Objects::nonNull).toList();
        if (!oldIds.isEmpty()) {
            itemMapper.delete(new LambdaQueryWrapper<LeaseFeeNoticeItem>().in(LeaseFeeNoticeItem::getNoticeId, oldIds));
            noticeMapper.deleteBatchIds(oldIds);
        }

        BigDecimal rentDueSum = BigDecimal.ZERO;
        BigDecimal propDueSum = BigDecimal.ZERO;
        LocalDate today = LocalDate.now();
        p.setIssueDate(today);
        YearMonth ym = parse(p.getPeriod());
        Map<String, List<LeaseContract>> contractsByTenant = listContracts(false).stream()
                .filter(c -> StringUtils.hasText(c.getTenantName()))
                .collect(Collectors.groupingBy(c -> c.getTenantName().trim(), LinkedHashMap::new, Collectors.toList()));
        Map<String, com.zhyq.park.energy.entity.NoticeHeaderProfile> customHeaders = headerProfiles != null
                ? headerProfiles.mapByScope(NoticeHeaderProfileService.SCOPE_LEASE)
                : Map.of();
        for (LeaseFeeNotice n : fresh) {
            if (n.getTenantRefId() == null) {
                n.setTenantRefId(lookupTenantRefId(n.getTenantName()));
            }
            if (headerProfiles != null && StringUtils.hasText(n.getTenantName())) {
                com.zhyq.park.energy.entity.NoticeHeaderProfile prof = customHeaders.get(n.getTenantName().trim());
                if (prof != null) {
                    headerProfiles.applyToLeaseNotice(p, n, prof);
                }
            }
            applyContractDueDateIfMissing(n, ym, contractsByTenant);
            LeaseFeeNotice old = oldByKey.get(LeaseFeeCalculator.noticeKey(n));
            List<LeaseFeeNoticeItem> mergedItems = new ArrayList<>(n.getItems());
            if (old != null) {
                n.setPaymentStatus(old.getPaymentStatus() == null ? 0 : old.getPaymentStatus());
                n.setInvoiceStatus(old.getInvoiceStatus() == null ? 0 : old.getInvoiceStatus());
                n.setReceivedAmount(old.getReceivedAmount());
                n.setPaidAmount(nz(old.getPaidAmount()));
                n.setPriorArrears(nz(old.getPriorArrears()));
                if (StringUtils.hasText(old.getRemark())) n.setRemark(old.getRemark());
                if (old.getItems() != null) {
                    int mIdx = 0;
                    for (LeaseFeeNoticeItem oi : old.getItems()) {
                        if (oi.isManualItem()) {
                            mIdx++;
                            LeaseFeeNoticeItem copy = new LeaseFeeNoticeItem();
                            copy.setLeasePeriodId(periodId);
                            copy.setItemType(LeaseFeeNoticeItem.T_CUSTOM);
                            copy.setManualFlag(1);
                            copy.setSeq(String.valueOf(mergedItems.size() + 1));
                            copy.setFeeItem(oi.getFeeItem());
                            copy.setUnitName(oi.getUnitName());
                            copy.setLeaseArea(oi.getLeaseArea());
                            copy.setUnitPrice(oi.getUnitPrice());
                            copy.setAmount(oi.getAmount());
                            copy.setRemark(oi.getRemark());
                            copy.setSort(900 + mIdx);
                            mergedItems.add(copy);
                        }
                    }
                }
            }
            LeaseFeeCalculator.recalcNoticeTotals(n, mergedItems);
            if (old != null) {
                n.setPaymentStatus(FeeNoticePaymentService.resolvePaymentStatus(
                        n.getTotalDue(), n.getReceivedAmount(), old.getPaymentStatus()));
            }
            noticeMapper.insert(n);
            for (LeaseFeeNoticeItem it : mergedItems) {
                it.setNoticeId(n.getId());
                it.setLeasePeriodId(periodId);
                itemMapper.insert(it);
            }
            payments.moveAttachments(attachmentSources, n);
            n.setItems(mergedItems);
            if (LeaseFeeNotice.CAT_RENT.equals(n.getFeeCategory())) {
                rentDueSum = rentDueSum.add(nz(n.getTotalDue()));
            } else {
                propDueSum = propDueSum.add(nz(n.getTotalDue()));
            }
        }

        LocalDateTime now = LocalDateTime.now();
        periodMapper.update(null, new LambdaUpdateWrapper<LeaseFeePeriod>()
                .eq(LeaseFeePeriod::getId, periodId)
                .set(LeaseFeePeriod::getIssueDate, today)
                .set(LeaseFeePeriod::getRentTotalAmount, LeaseFeeCalculator.money(rentDueSum))
                .set(LeaseFeePeriod::getPropertyTotalAmount, LeaseFeeCalculator.money(propDueSum))
                .set(LeaseFeePeriod::getNoticeCount, fresh.size())
                .set(LeaseFeePeriod::getGeneratedTime, now));
        LeaseFeePeriod latestPeriod = require(periodId);
        if (paymentSummaryService != null) {
            int applied = paymentSummaryService.autoApplyCreditsForPeriod(
                    PaymentSummaryAndCarryoverService.MODE_LEASE, latestPeriod.getPeriod());
            if (applied > 0) {
                return new GenerateResult(latestPeriod, notices(periodId));
            }
        }
        return new GenerateResult(latestPeriod, fresh);
    }

    public List<LeaseFeeNotice> notices(Long periodId) {
        List<LeaseFeeNotice> list = noticeMapper.selectList(new LambdaQueryWrapper<LeaseFeeNotice>()
                .eq(LeaseFeeNotice::getLeasePeriodId, periodId)
                .orderByAsc(LeaseFeeNotice::getSort).orderByAsc(LeaseFeeNotice::getId));
        if (list.isEmpty()) return list;
        boolean anyMasked = list.stream().anyMatch(n -> hasMaskedMarker(n.getPaymentAccount()));
        Map<String, String> maskedToPlain = anyMasked ? loadMaskedToPlainMap() : Map.of();
        List<Long> ids = list.stream().map(LeaseFeeNotice::getId).toList();
        Map<Long, List<LeaseFeeNoticeItem>> byNotice = itemMapper.selectList(new LambdaQueryWrapper<LeaseFeeNoticeItem>()
                .in(LeaseFeeNoticeItem::getNoticeId, ids)
                .orderByAsc(LeaseFeeNoticeItem::getSort).orderByAsc(LeaseFeeNoticeItem::getId))
                .stream().collect(Collectors.groupingBy(LeaseFeeNoticeItem::getNoticeId));
        for (LeaseFeeNotice n : list) {
            if (!maskedToPlain.isEmpty() && hasMaskedMarker(n.getPaymentAccount())) {
                String fixed = unmaskText(n.getPaymentAccount(), maskedToPlain);
                if (!Objects.equals(fixed, n.getPaymentAccount())) {
                    n.setPaymentAccount(fixed);
                    noticeMapper.update(null, new LambdaUpdateWrapper<LeaseFeeNotice>()
                            .eq(LeaseFeeNotice::getId, n.getId())
                            .set(LeaseFeeNotice::getPaymentAccount, fixed));
                }
            }
            n.setItems(byNotice.getOrDefault(n.getId(), List.of()));
            LeaseFeePaymentService.normalizeStatus(n);
        }
        return list;
    }

    @Transactional(rollbackFor = Exception.class)
    public LeaseFeeNotice editNotice(NoticeEdit in) {
        LeaseFeeNotice n = noticeMapper.selectById(in.id());
        if (n == null) throw new BizException("通知单不存在");
        requireDraft(n.getLeasePeriodId());
        if (StringUtils.hasText(in.noticeNo())) n.setNoticeNo(in.noticeNo().trim());
        if (StringUtils.hasText(in.tenantName())) n.setTenantName(in.tenantName().trim());
        if (StringUtils.hasText(in.unitName())) n.setUnitName(in.unitName().trim());
        if (in.agreementNo() != null) n.setAgreementNo(in.agreementNo().trim());
        if (in.leaseArea() != null) n.setLeaseArea(in.leaseArea());
        if (in.payeeName() != null) n.setPayeeName(in.payeeName().trim());
        if (in.paymentAccount() != null) n.setPaymentAccount(in.paymentAccount().trim());
        n.setPaidAmount(nz(in.paidAmount()));
        n.setPriorArrears(nz(in.priorArrears()));
        n.setRemark(in.remark());
        if (in.headerOverrideJson() != null) {
            n.setHeaderOverrideJson(StringUtils.hasText(in.headerOverrideJson()) ? in.headerOverrideJson() : null);
        }

        List<LeaseFeeNoticeItem> current = itemMapper.selectList(new LambdaQueryWrapper<LeaseFeeNoticeItem>()
                .eq(LeaseFeeNoticeItem::getNoticeId, n.getId()).orderByAsc(LeaseFeeNoticeItem::getSort));
        if (in.itemRemarks() != null) {
            for (LeaseFeeNoticeItem it : current) {
                if (!it.isManualItem() && in.itemRemarks().containsKey(it.getId())) {
                    it.setRemark(in.itemRemarks().get(it.getId()));
                    itemMapper.updateById(it);
                }
            }
        }
        if (in.manualItems() != null) {
            if (in.manualItems().size() > MAX_MANUAL_ITEMS) {
                throw new BizException("手工收费项最多 " + MAX_MANUAL_ITEMS + " 行");
            }
            for (LeaseFeeNoticeItem it : current) {
                if (it.isManualItem()) itemMapper.deleteById(it.getId());
            }
            long autoCount = current.stream().filter(i -> !i.isManualItem()).count();
            int idx = 0;
            for (ManualItemInput m : in.manualItems()) {
                idx++;
                if (!StringUtils.hasText(m.feeItem())) throw new BizException("第 " + idx + " 行手工项未填名称");
                BigDecimal amt = m.amount();
                if (amt == null && m.leaseArea() != null && m.unitPrice() != null) {
                    amt = m.leaseArea().multiply(m.unitPrice());
                }
                if (amt == null) throw new BizException("第 " + idx + " 行未填金额");
                LeaseFeeNoticeItem it = new LeaseFeeNoticeItem();
                it.setNoticeId(n.getId());
                it.setLeasePeriodId(n.getLeasePeriodId());
                it.setItemType(LeaseFeeNoticeItem.T_CUSTOM);
                it.setManualFlag(1);
                it.setSeq(String.valueOf(autoCount + idx));
                it.setFeeItem(m.feeItem().trim());
                it.setLeaseArea(m.leaseArea());
                it.setUnitPrice(m.unitPrice());
                it.setAmount(LeaseFeeCalculator.money(amt));
                it.setRemark(m.remark());
                it.setSort(900 + idx);
                itemMapper.insert(it);
            }
        }
        List<LeaseFeeNoticeItem> after = itemMapper.selectList(new LambdaQueryWrapper<LeaseFeeNoticeItem>()
                .eq(LeaseFeeNoticeItem::getNoticeId, n.getId()).orderByAsc(LeaseFeeNoticeItem::getSort));
        LeaseFeeCalculator.recalcNoticeTotals(n, after);
        noticeMapper.updateById(n);
        refreshPeriodTotals(n.getLeasePeriodId());
        n.setItems(after);
        return LeaseFeePaymentService.normalizeStatus(n);
    }

    public record CalibrateLeaseNoticeInput(Long noticeId, BigDecimal targetTotalDue, String remark) {}

    /**
     * 校准租金/物业费通知单应收金额（按实收或人工核对差额），通过「核算差异校准」手工项调平，
     * 保留原有明细、回执与发票；未在财务收款的关联账单同步更新金额。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> calibrateNotices(Long periodId, List<CalibrateLeaseNoticeInput> inputs) {
        payments.lockPeriod(periodId);
        LeaseFeePeriod p = require(periodId);
        if (inputs == null || inputs.isEmpty()) {
            return Map.of("updatedNotices", 0, "syncedBills", 0, "skippedPaidBills", 0);
        }
        int updatedNotices = 0;
        int syncedBills = 0;
        int skippedPaidBills = 0;

        for (CalibrateLeaseNoticeInput in : inputs) {
            if (in == null || in.noticeId() == null || in.targetTotalDue() == null) continue;
            if (in.targetTotalDue().signum() < 0) {
                throw new BizException("目标应收金额不能为负数");
            }
            LeaseFeeNotice n = noticeMapper.selectById(in.noticeId());
            if (n == null || !Objects.equals(n.getLeasePeriodId(), periodId)) continue;

            BigDecimal target = LeaseFeeCalculator.money(in.targetTotalDue());
            BigDecimal current = LeaseFeeCalculator.money(nz(n.getTotalDue()));
            BigDecimal diff = target.subtract(current).setScale(2, java.math.RoundingMode.HALF_UP);
            if (diff.abs().compareTo(new BigDecimal("0.01")) < 0) continue;

            List<LeaseFeeNoticeItem> curItems = itemMapper.selectList(
                    new LambdaQueryWrapper<LeaseFeeNoticeItem>()
                            .eq(LeaseFeeNoticeItem::getNoticeId, n.getId())
                            .orderByAsc(LeaseFeeNoticeItem::getSort));
            LeaseFeeNoticeItem calItem = curItems.stream()
                    .filter(it -> it.isManualItem() && CALIBRATE_ITEM_NAME.equals(it.getFeeItem()))
                    .findFirst()
                    .orElse(null);

            String note = StringUtils.hasText(in.remark()) ? in.remark().trim() : "核对实收/人工校准应收差异";
            if (calItem != null) {
                BigDecimal nextAmt = LeaseFeeCalculator.money(nz(calItem.getAmount()).add(diff));
                if (nextAmt.abs().compareTo(new BigDecimal("0.01")) < 0) {
                    itemMapper.deleteById(calItem.getId());
                } else {
                    calItem.setAmount(nextAmt);
                    calItem.setRemark(note);
                    itemMapper.updateById(calItem);
                }
            } else {
                long top = curItems.stream().filter(i -> !i.isManualItem()).count();
                long manCount = curItems.stream().filter(LeaseFeeNoticeItem::isManualItem).count();
                LeaseFeeNoticeItem item = new LeaseFeeNoticeItem();
                item.setNoticeId(n.getId());
                item.setLeasePeriodId(periodId);
                item.setItemType(LeaseFeeNoticeItem.T_CUSTOM);
                item.setManualFlag(1);
                item.setSeq(String.valueOf(top + manCount + 1));
                item.setFeeItem(CALIBRATE_ITEM_NAME);
                item.setAmount(diff);
                item.setRemark(note);
                item.setSort(990);
                itemMapper.insert(item);
            }

            List<LeaseFeeNoticeItem> after = itemMapper.selectList(
                    new LambdaQueryWrapper<LeaseFeeNoticeItem>()
                            .eq(LeaseFeeNoticeItem::getNoticeId, n.getId())
                            .orderByAsc(LeaseFeeNoticeItem::getSort));
            LeaseFeeCalculator.recalcNoticeTotals(n, after);
            n.setPaymentStatus(FeeNoticePaymentService.resolvePaymentStatus(
                    n.getTotalDue(), n.getReceivedAmount(), n.getPaymentStatus()));
            noticeMapper.updateById(n);
            updatedNotices++;

            if (n.getBillId() != null) {
                Bill bill = billMapper.lockActive(n.getBillId());
                if (bill != null) {
                    if (bill.getPaidAmount() == null || bill.getPaidAmount().signum() == 0) {
                        billMapper.update(null, new LambdaUpdateWrapper<Bill>()
                                .eq(Bill::getId, bill.getId())
                                .set(Bill::getAmount, LeaseFeeCalculator.money(nz(n.getSubtotal()))));
                        syncedBills++;
                    } else {
                        skippedPaidBills++;
                    }
                }
            }
        }
        refreshPeriodTotals(p.getId());
        return Map.of(
                "updatedNotices", updatedNotices,
                "syncedBills", syncedBills,
                "skippedPaidBills", skippedPaidBills
        );
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> deleteNotices(Long periodId, List<Long> ids, boolean all) {
        payments.lockPeriod(periodId);
        LeaseFeePeriod p = require(periodId);
        LambdaQueryWrapper<LeaseFeeNotice> qw = new LambdaQueryWrapper<LeaseFeeNotice>()
                .eq(LeaseFeeNotice::getLeasePeriodId, periodId);
        if (!all) {
            if (ids == null || ids.isEmpty()) throw new BizException("请选择要删除的通知单");
            qw.in(LeaseFeeNotice::getId, ids);
        }
        List<LeaseFeeNotice> targets = noticeMapper.selectList(qw);
        if (targets.isEmpty()) return Map.of("deleted", 0, "bills", 0);
        payments.assertCanDelete(targets);
        for (LeaseFeeNotice n : targets) {
            Bill b = n.getBillId() == null ? null : billMapper.lockActive(n.getBillId());
            if (b != null && b.getPaidAmount() != null && b.getPaidAmount().signum() > 0) {
                throw new BizException("通知单「" + n.getNoticeNo() + "」对应账单已收款，不能删除");
            }
        }
        int bills = 0;
        List<Long> noticeIds = new ArrayList<>();
        for (LeaseFeeNotice n : targets) {
            noticeIds.add(n.getId());
            if (n.getBillId() != null && billMapper.lockActive(n.getBillId()) != null) {
                billMapper.deleteById(n.getBillId());
                bills++;
            }
        }
        itemMapper.delete(new LambdaQueryWrapper<LeaseFeeNoticeItem>().in(LeaseFeeNoticeItem::getNoticeId, noticeIds));
        noticeMapper.deleteBatchIds(noticeIds);
        if (paymentSummaryService != null) {
            paymentSummaryService.onNoticesDeleted(PaymentSummaryAndCarryoverService.MODE_LEASE, noticeIds);
        }
        refreshPeriodTotals(periodId);
        if (noticeMapper.selectCount(new LambdaQueryWrapper<LeaseFeeNotice>().eq(LeaseFeeNotice::getLeasePeriodId, periodId)) == 0
                && LeaseFeePeriod.ST_CONFIRMED.equals(p.getStatus())) {
            periodMapper.update(null, new LambdaUpdateWrapper<LeaseFeePeriod>().eq(LeaseFeePeriod::getId, periodId)
                    .set(LeaseFeePeriod::getStatus, LeaseFeePeriod.ST_DRAFT)
                    .set(LeaseFeePeriod::getSnapshotJson, null));
        }
        return Map.of("deleted", noticeIds.size(), "bills", bills);
    }

    // ------------------------------------------------------------------ 确认出账 / 撤销确认

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> confirm(Long periodId) {
        LeaseFeePeriod p = requireDraft(periodId);
        List<LeaseFeeNotice> notices = notices(periodId);
        if (notices.isEmpty()) throw new BizException("还没有生成通知单，请先点「生成通知单」");
        if (Boolean.TRUE.equals(p.getNoticeStale())) {
            throw new BizException("生成通知单之后合同或减免系数又有改动，请先重新生成通知单再确认出账");
        }
        YearMonth ym = parse(p.getPeriod());
        int inserted = 0;
        int skipped = 0;
        for (LeaseFeeNotice n : notices) {
            Long tenantRefId = n.getTenantRefId() != null ? n.getTenantRefId() : lookupTenantRefId(n.getTenantName());
            if (tenantRefId == null || nz(n.getSubtotal()).signum() <= 0) {
                skipped++;
                continue;
            }
            boolean isRent = LeaseFeeNotice.CAT_RENT.equals(n.getFeeCategory());
            String key = "lease-fee-notice:" + n.getId();
            Bill existed = billMapper.selectOne(new LambdaQueryWrapper<Bill>().eq(Bill::getBillingKey, key).last("LIMIT 1"));
            if (existed != null) {
                n.setBillId(existed.getId());
                n.setTenantRefId(tenantRefId);
                noticeMapper.updateById(n);
                skipped++;
                continue;
            }
            Bill b = new Bill();
            b.setCode((isRent ? "ZJ" : "WY") + ym.toString().replace("-", "") + "-" + n.getId());
            b.setBillingKey(key);
            b.setTenantRefId(tenantRefId);
            b.setProjectId(p.getProjectId());
            b.setDirection(1);
            b.setFeeType(isRent ? "租金" : "物业费");
            b.setSource("合同计划");
            b.setStatus(3);
            b.setAmount(nz(n.getSubtotal()));
            b.setPaidAmount(BigDecimal.ZERO);
            b.setLateFee(BigDecimal.ZERO);
            b.setPeriodStart(p.getPeriodStart() != null ? p.getPeriodStart() : ym.atDay(1));
            b.setPeriodEnd(p.getPeriodEnd() != null ? p.getPeriodEnd() : ym.atEndOfMonth());
            b.setDueDate(p.getDueDate() != null ? p.getDueDate() : ym.atEndOfMonth());
            b.setInvoiceStatus(0);
            b.setRemark(String.format("%s %s %s通知单 %s（收取单位：%s）",
                    p.getPeriod(), n.getTenantName(), isRent ? "租金" : "物业管理费",
                    n.getNoticeNo(), Objects.toString(n.getPayeeName(), "-")));
            billMapper.insert(b);
            n.setTenantRefId(tenantRefId);
            n.setBillId(b.getId());
            noticeMapper.updateById(n);
            inserted++;
        }

        Sheet live = buildLiveSheet(p, "ALL");
        String snapshot;
        try {
            snapshot = objectMapper.writeValueAsString(new Sheet(null, "ALL", live.totalArea(),
                    live.standardRentTotal(), live.standardPropertyTotal(),
                    live.payableRentTotal(), live.payablePropertyTotal(), live.payableGrandTotal(), live.rows()));
        } catch (JsonProcessingException e) {
            throw new BizException("冻结账期快照失败");
        }
        int updated = periodMapper.update(null, new LambdaUpdateWrapper<LeaseFeePeriod>()
                .eq(LeaseFeePeriod::getId, periodId).eq(LeaseFeePeriod::getStatus, LeaseFeePeriod.ST_DRAFT)
                .set(LeaseFeePeriod::getStatus, LeaseFeePeriod.ST_CONFIRMED)
                .set(LeaseFeePeriod::getSnapshotJson, snapshot));
        if (updated == 0) throw new BizException("账期状态已变化，请刷新后重试");
        return Map.of("inserted", inserted, "skipped", skipped);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> revoke(Long periodId) {
        LeaseFeePeriod p = require(periodId);
        if (!LeaseFeePeriod.ST_CONFIRMED.equals(p.getStatus())) {
            throw new BizException("该账期不是已确认状态");
        }
        List<LeaseFeeNotice> notices = noticeMapper.selectList(new LambdaQueryWrapper<LeaseFeeNotice>()
                .eq(LeaseFeeNotice::getLeasePeriodId, periodId).isNotNull(LeaseFeeNotice::getBillId));
        for (LeaseFeeNotice n : notices) {
            Bill b = billMapper.lockActive(n.getBillId());
            if (b != null && b.getPaidAmount() != null && b.getPaidAmount().signum() > 0) {
                throw new BizException("有账单已收款，不能撤销；请先在收款记录里红冲后重试");
            }
        }
        int removed = 0;
        for (LeaseFeeNotice n : notices) {
            if (billMapper.lockActive(n.getBillId()) != null) {
                billMapper.deleteById(n.getBillId());
                removed++;
            }
            noticeMapper.update(null, new LambdaUpdateWrapper<LeaseFeeNotice>()
                    .eq(LeaseFeeNotice::getId, n.getId()).set(LeaseFeeNotice::getBillId, null));
        }
        periodMapper.update(null, new LambdaUpdateWrapper<LeaseFeePeriod>()
                .eq(LeaseFeePeriod::getId, periodId).eq(LeaseFeePeriod::getStatus, LeaseFeePeriod.ST_CONFIRMED)
                .set(LeaseFeePeriod::getStatus, LeaseFeePeriod.ST_DRAFT)
                .set(LeaseFeePeriod::getSnapshotJson, null));
        return Map.of("removed", removed);
    }

    // ------------------------------------------------------------------ Helpers

    @SuppressWarnings("unchecked")
    private void applyContractDueDateIfMissing(LeaseFeeNotice n, YearMonth ym,
                                               Map<String, List<LeaseContract>> contractsByTenant) {
        if (n == null || ym == null || !StringUtils.hasText(n.getTenantName()) || contractsByTenant == null) {
            return;
        }
        Map<String, Object> ov = new LinkedHashMap<>();
        if (StringUtils.hasText(n.getHeaderOverrideJson())) {
            try {
                Map<String, Object> parsed = objectMapper.readValue(n.getHeaderOverrideJson(), LinkedHashMap.class);
                if (parsed != null) ov.putAll(parsed);
            } catch (Exception ignored) {
            }
        }
        Object existingDue = ov.get("dueDate");
        if (existingDue != null && StringUtils.hasText(String.valueOf(existingDue))) {
            return;
        }
        String timing = LeaseFeeCalculator.pickTenantCollectionTiming(
                contractsByTenant.get(n.getTenantName().trim()), n.getUnitName());
        LocalDate contractDue = LeaseFeeCalculator.resolveContractDueDate(ym, timing);
        if (contractDue == null) {
            return;
        }
        ov.put("dueDate", contractDue.toString());
        try {
            n.setHeaderOverrideJson(objectMapper.writeValueAsString(ov));
        } catch (Exception ignored) {
        }
    }

    private void refreshPeriodTotals(Long periodId) {
        List<LeaseFeeNotice> left = noticeMapper.selectList(new LambdaQueryWrapper<LeaseFeeNotice>()
                .eq(LeaseFeeNotice::getLeasePeriodId, periodId));
        BigDecimal rentSum = BigDecimal.ZERO;
        BigDecimal propSum = BigDecimal.ZERO;
        for (LeaseFeeNotice n : left) {
            if (LeaseFeeNotice.CAT_RENT.equals(n.getFeeCategory())) rentSum = rentSum.add(nz(n.getTotalDue()));
            else propSum = propSum.add(nz(n.getTotalDue()));
        }
        periodMapper.update(null, new LambdaUpdateWrapper<LeaseFeePeriod>()
                .eq(LeaseFeePeriod::getId, periodId)
                .set(LeaseFeePeriod::getNoticeCount, left.size())
                .set(LeaseFeePeriod::getRentTotalAmount, LeaseFeeCalculator.money(rentSum))
                .set(LeaseFeePeriod::getPropertyTotalAmount, LeaseFeeCalculator.money(propSum)));
    }

    private LeaseFeePeriod decorate(LeaseFeePeriod p) {
        if (p != null) {
            p.setNoticeStale(p.getGeneratedTime() != null && LeaseFeePeriod.ST_DRAFT.equals(p.getStatus())
                    && p.getInputsChangedTime() != null && p.getInputsChangedTime().isAfter(p.getGeneratedTime()));
        }
        return p;
    }

    private List<LeaseFeePeriod> decorate(List<LeaseFeePeriod> list) {
        list.forEach(this::decorate);
        return list;
    }

    private void touch(Long periodId) {
        periodMapper.update(null, new LambdaUpdateWrapper<LeaseFeePeriod>()
                .eq(LeaseFeePeriod::getId, periodId).set(LeaseFeePeriod::getInputsChangedTime, LocalDateTime.now()));
    }

    private void touchDrafts() {
        periodMapper.update(null, new LambdaUpdateWrapper<LeaseFeePeriod>()
                .eq(LeaseFeePeriod::getStatus, LeaseFeePeriod.ST_DRAFT)
                .set(LeaseFeePeriod::getInputsChangedTime, LocalDateTime.now()));
    }

    private Sheet readSnapshot(LeaseFeePeriod p) {
        if (p == null || !StringUtils.hasText(p.getSnapshotJson())) return null;
        try {
            return objectMapper.copy().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                    .readValue(p.getSnapshotJson(), Sheet.class);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private Long lookupTenantRefId(String tenantName) {
        if (!StringUtils.hasText(tenantName)) return null;
        try {
            List<Long> ids = jdbc.queryForList(
                    "SELECT id FROM biz_tenant WHERE deleted = 0 AND name = ? ORDER BY id ASC LIMIT 1",
                    Long.class, tenantName.trim());
            return ids.isEmpty() ? null : ids.get(0);
        } catch (Exception e) {
            return null;
        }
    }

    private static YearMonth parse(String period) {
        try {
            return YearMonth.parse(period);
        } catch (Exception e) {
            throw new BizException("账期格式应为 yyyy-MM，如 " + YearMonth.now());
        }
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
