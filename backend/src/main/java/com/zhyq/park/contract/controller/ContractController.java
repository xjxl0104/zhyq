package com.zhyq.park.contract.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.PageResult;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.common.setting.BizSettings;
import com.zhyq.park.contract.entity.Contract;
import com.zhyq.park.contract.entity.ContractRoom;
import com.zhyq.park.contract.mapper.ContractMapper;
import com.zhyq.park.contract.mapper.ContractRoomMapper;
import com.zhyq.park.contract.service.ContractService;
import com.zhyq.park.contract.service.ContractImportService;
import com.zhyq.park.contract.service.ContractArchiveExportService;
import com.zhyq.park.contract.service.ContractExpiryAlertService;
import com.zhyq.park.finance.entity.Bill;
import com.zhyq.park.finance.mapper.BillMapper;
import com.zhyq.park.receivable.entity.ReceivableRegister;
import com.zhyq.park.receivable.mapper.ReceivableRegisterMapper;
import com.zhyq.park.tenant.entity.BizTenant;
import com.zhyq.park.tenant.mapper.BizTenantMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Tag(name = "合同管理-合同")
@RestController
@RequestMapping("/contract")
@RequiredArgsConstructor
public class ContractController {

    private final ContractMapper contractMapper;
    private final ContractRoomMapper contractRoomMapper;
    private final ContractService contractService;
    private final com.zhyq.park.workflow.service.WorkflowAccessService workflowAccess;
    private final ContractImportService contractImportService;
    private final ContractArchiveExportService contractArchiveExportService;
    private final ContractExpiryAlertService contractExpiryAlertService;
    private final BillMapper billMapper;
    private final ReceivableRegisterMapper receivableRegisterMapper;
    private final BizTenantMapper bizTenantMapper;
    private final BizSettings settings;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.zhyq.park.energy.service.LeaseFeeService leaseFeeService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.zhyq.park.contract.mapper.ParkContractTemplateMapper contractTemplateMapper;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.zhyq.park.contract.service.ContractTemplateRenderService templateRenderService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.zhyq.park.contract.service.ContractDocxExportService docxExportService;

    @Operation(summary = "分页查询合同")
    @PreAuthorize("hasAuthority('contract:query')")
    @GetMapping("/page")
    public Result<PageResult<Contract>> page(@RequestParam(defaultValue = "1") int pageNo,
                                             @RequestParam(defaultValue = "10") int pageSize,
                                             @RequestParam(required = false) String code,
                                             @RequestParam(required = false) Long tenantRefId,
                                             @RequestParam(required = false) Long projectId,
                                             @RequestParam(required = false) Integer status,
                                             @RequestParam(required = false) Integer contractType,
                                             @RequestParam(required = false) String contractCategory) {
        LambdaQueryWrapper<Contract> qw = new LambdaQueryWrapper<>();
        qw.like(StringUtils.hasText(code), Contract::getCode, code)
          .eq(tenantRefId != null, Contract::getTenantRefId, tenantRefId)
          .eq(projectId != null, Contract::getProjectId, projectId)
          .eq(status != null, Contract::getStatus, status)
          .eq(contractType != null, Contract::getContractType, contractType)
          .eq(StringUtils.hasText(contractCategory), Contract::getContractCategory, contractCategory)
          .orderByDesc(Contract::getId);
        IPage<Contract> p = contractMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        fillTenantNames(p.getRecords());
        fillLeaseScopes(p.getRecords());
        fillAttachmentCounts(p.getRecords());
        return Result.ok(PageResult.of(p.getTotal(), p.getRecords()));
    }

    @Operation(summary = "导出合同档案")
    @PreAuthorize("hasAuthority('contract:query')")
    @GetMapping("/export")
    public ResponseEntity<byte[]> export(@RequestParam(required = false) String code,
                                         @RequestParam(required = false) Long tenantRefId,
                                         @RequestParam(required = false) Long projectId,
                                         @RequestParam(required = false) Integer status,
                                         @RequestParam(required = false) Integer contractType,
                                         @RequestParam(required = false) String contractCategory) {
        List<Contract> contracts = contractMapper.selectList(new LambdaQueryWrapper<Contract>()
                .like(StringUtils.hasText(code), Contract::getCode, code)
                .eq(tenantRefId != null, Contract::getTenantRefId, tenantRefId)
                .eq(projectId != null, Contract::getProjectId, projectId)
                .eq(status != null, Contract::getStatus, status)
                .eq(contractType != null, Contract::getContractType, contractType)
                .eq(StringUtils.hasText(contractCategory), Contract::getContractCategory, contractCategory)
                .orderByDesc(Contract::getId));
        fillTenantNames(contracts);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename("合同档案.xlsx", StandardCharsets.UTF_8).build());
        return ResponseEntity.ok().headers(headers).body(contractArchiveExportService.export(contracts));
    }

    @Operation(summary = "导出正式合同正文 Word(.docx)")
    @PreAuthorize("hasAuthority('contract:query')")
    @GetMapping("/{id}/export-docx")
    public ResponseEntity<byte[]> exportDocx(@PathVariable Long id) throws java.io.IOException {
        Contract contract = contractMapper.selectById(id);
        if (contract == null) throw new BizException(404, "合同不存在");
        fillTenantNames(List.of(contract));
        fillLeaseScopes(List.of(contract));
        com.zhyq.park.contract.entity.ParkContractTemplate tpl = null;
        if (contractTemplateMapper != null && contract.getTemplateId() != null) {
            tpl = contractTemplateMapper.selectById(contract.getTemplateId());
        }
        Map<String, String> vars = templateRenderService.buildVariables(contract, contract.getTenantName(), tpl);
        String tplSource = (tpl != null && StringUtils.hasText(tpl.getContent()))
                ? tpl.getContent()
                : com.zhyq.park.contract.service.ContractTemplateRenderService.STANDARD_LEASE_TEMPLATE;
        String source;
        if (StringUtils.hasText(contract.getRenderedContent())) {
            String expectedPlain = templateRenderService.render(tplSource, vars);
            source = expectedPlain.trim().equals(contract.getRenderedContent().trim()) ? tplSource : contract.getRenderedContent();
        } else {
            source = tplSource;
        }
        byte[] bytes = docxExportService.exportDocx(source, vars);
        String namePart = StringUtils.hasText(contract.getCode()) ? ("_" + contract.getCode().trim()) : "";
        String tenantPart = StringUtils.hasText(contract.getTenantName()) ? ("_" + contract.getTenantName().trim()) : "";
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document"));
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename("租赁合同" + namePart + tenantPart + ".docx", StandardCharsets.UTF_8).build());
        return ResponseEntity.ok().headers(headers).body(bytes);
    }

    @Operation(summary = "合同到期预警")
    @PreAuthorize("hasAuthority('contract:query')")
    @GetMapping("/expiry-alerts")
    public Result<List<ContractExpiryAlertService.ExpiryAlert>> expiryAlerts(
            @RequestParam(required = false) Long projectId) {
        LocalDate today = LocalDate.now();
        List<Contract> contracts = contractMapper.selectList(new LambdaQueryWrapper<Contract>()
                .eq(Contract::getStatus, 5)
                .eq(projectId != null, Contract::getProjectId, projectId)
                .isNotNull(Contract::getEndDate)
                .ge(Contract::getEndDate, today)
                .le(Contract::getEndDate, today.plusMonths(2))
                .orderByAsc(Contract::getEndDate));
        fillTenantNames(contracts);
        return Result.ok(contractExpiryAlertService.findAlerts(contracts, today));
    }

    @Operation(summary = "合同详情(含房源列表)")
    @PreAuthorize("hasAuthority('contract:query')")
    @GetMapping("/{id}")
    public Result<Map<String, Object>> get(@PathVariable Long id) {
        Contract contract = contractMapper.selectById(id);
        List<ContractRoom> rooms = contractRoomMapper.selectList(
                new LambdaQueryWrapper<ContractRoom>().eq(ContractRoom::getContractId, id));
        Map<String, Object> data = new HashMap<>();
        data.put("contract", contract);
        data.put("rooms", rooms);
        return Result.ok(data);
    }

    /**
     * 新增合同前端要用的默认值,全部来自「合同设置」。
     *
     * <p>设置页此前是个摆设:配了 code_prefix / expire_remind_days 也没有任何代码读,
     * 改了不生效。这个端点把它们真正接到新增合同这条路径上 —— 改设置立刻能在
     * 新增弹窗里看到效果。</p>
     *
     * @param startDate 起租日,给了就按默认租期推到期日
     */
    @Operation(summary = "新增合同的默认值(编号/租期/保证金月数,来自合同设置)")
    @PreAuthorize("hasAuthority('contract:query')")
    @GetMapping("/defaults")
    public Result<Map<String, Object>> defaults(
            @RequestParam(required = false)
            @org.springframework.format.annotation.DateTimeFormat(iso =
                    org.springframework.format.annotation.DateTimeFormat.ISO.DATE) LocalDate startDate) {
        int termYears = settings.getInt("contract", "default_term_years", 6);
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("code", nextContractCode());
        m.put("termYears", termYears);
        m.put("depositMonths", settings.getInt("contract", "deposit_months", 2));
        m.put("expireRemindDays", settings.getInt("contract", "expire_remind_days", 90));
        if (startDate != null) {
            // 到期日 = 起租日 + N 年 - 1 天(6 年租期 2026-07-01 起 → 2032-06-30 止)
            m.put("endDate", startDate.plusYears(termYears).minusDays(1));
        }
        return Result.ok(m);
    }

    /**
     * 下一个合同编号 = 前缀 + 年份 + 4 位流水,例如 HT2026-0009。
     *
     * <p>流水按「同前缀同年份」里已有编号的最大尾号 +1;取不出尾号就从已有条数续,
     * 保证不会给出一个已经存在的号。手工编号(如 HT2026-YP-001)不参与流水计算,
     * 但会被唯一性检查挡住重号。</p>
     */
    private String nextContractCode() {
        String prefix = settings.getString("contract", "code_prefix", "HT");
        String head = prefix + LocalDate.now().getYear() + "-";
        List<Contract> sameYear = contractMapper.selectList(new LambdaQueryWrapper<Contract>()
                .likeRight(Contract::getCode, head).select(Contract::getCode));
        int max = 0;
        for (Contract c : sameYear) {
            String tail = c.getCode().substring(head.length());
            if (tail.matches("\\d+")) {
                max = Math.max(max, Integer.parseInt(tail));
            }
        }
        return head + String.format("%04d", max + 1);
    }

    @Operation(summary = "新增合同")
    @PreAuthorize("hasAuthority('contract:add')")
    @PostMapping
    public Result<Long> add(@RequestBody Contract contract) {
        if (contract.getStatus() != null && contract.getStatus() != 1)
            throw new BizException("新增合同必须先保存草稿，再提交审批");
        contract.setId(null);
        contract.setStatus(1);
        contract.setTerminateDate(null);
        if (!StringUtils.hasText(contract.getContractCategory())) {
            contract.setContractCategory("LEASE");
        } else {
            String cat = contract.getContractCategory().trim().toUpperCase();
            contract.setContractCategory("PROPERTY".equals(cat) ? "PROPERTY" : "LEASE");
        }
        // 编号留空时按合同设置的前缀自动生成,不让用户对着空框猜格式
        if (!org.springframework.util.StringUtils.hasText(contract.getCode())) {
            contract.setCode(nextContractCode());
        }
        Long dup = contractMapper.selectCount(new LambdaQueryWrapper<Contract>()
                .eq(Contract::getCode, contract.getCode()));
        if (dup != null && dup > 0) {
            throw new BizException("合同编号已存在: " + contract.getCode());
        }
        contractMapper.insert(contract);
        if (leaseFeeService != null) {
            leaseFeeService.syncNewFormalContractToLedger(contract, resolveTenantName(contract));
        }
        return Result.ok(contract.getId());
    }

    @Operation(summary = "导入合同表格")
    @PreAuthorize("hasAuthority('contract:add')")
    @PostMapping(value = "/import", consumes = "multipart/form-data")
    public Result<ContractImportService.ImportResult> importFile(@RequestParam("file") MultipartFile file) {
        return Result.ok(contractImportService.importFile(file));
    }

    @Operation(summary = "修改合同")
    @PreAuthorize("hasAuthority('contract:edit')")
    @PutMapping
    public Result<Void> update(@RequestBody Contract contract) {
        contractService.updateDraft(contract);
        if (leaseFeeService != null && contract.getId() != null) {
            Contract saved = contractMapper.selectById(contract.getId());
            if (saved != null) {
                leaseFeeService.updateLedgerFromDraftFormalContract(saved, resolveTenantName(saved));
            }
        }
        return Result.ok();
    }

    @Operation(summary = "删除合同")
    @PreAuthorize("hasAuthority('contract:delete')")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        int changed = contractMapper.delete(new LambdaQueryWrapper<Contract>()
                .eq(Contract::getId, id).eq(Contract::getStatus, 1));
        if (changed != 1) throw new BizException("仅草稿合同可删除，其他合同请按终止或归档流程处理");
        if (leaseFeeService != null) {
            leaseFeeService.deleteLedgerForDraftFormalContract(id);
        }
        return Result.ok();
    }

    private String resolveTenantName(Contract contract) {
        if (contract == null) return "";
        if (StringUtils.hasText(contract.getTenantName())) return contract.getTenantName().trim();
        if (contract.getTenantRefId() != null) {
            BizTenant t = bizTenantMapper.selectById(contract.getTenantRefId());
            if (t != null && StringUtils.hasText(t.getName())) return t.getName().trim();
        }
        return "";
    }

    /**
     * 重置合同:一键作废「未产生任何实收」的全部合同,清掉演示/试录数据后可重新按真实资料录入。
     *
     * <p>与账单页「重置」同一思路,守卫也同口径 —— <b>只要该合同名下有任何一张账单收过款,
     * 整份合同保留</b>,免得把有资金往来的合同抹掉。作废时一并做两件收尾:
     * ① 关联房源放回可租(否则房源永远锁在已作废的合同上);
     * ② 解除应收登记表对该合同的关联(register.contract_id 置空),
     * 这样重新录入合同后还能再挂上去 —— 审批要求合同必须关联已确认登记表。</p>
     *
     * <p>不动账单:账单的权威来源是应收明细登记表,合同只是容器;要清账单走账单页的重置。</p>
     */
    @Operation(summary = "重置合同(未产生实收的全部作废,可重新录入)")
    @PreAuthorize("hasAuthority('contract:delete')")
    @Transactional(rollbackFor = Exception.class)
    @PostMapping("/reset")
    public Result<Map<String, Object>> reset() {
        // 有过实收的合同整份保留:按 contract_id 聚合账单实收,paid>0 即受保护
        Set<Long> protectedIds = new HashSet<>();
        billMapper.selectList(new LambdaQueryWrapper<Bill>()
                        .select(Bill::getContractId, Bill::getPaidAmount)
                        .isNotNull(Bill::getContractId))
                .stream()
                .filter(bill -> bill.getPaidAmount() != null
                        && bill.getPaidAmount().compareTo(BigDecimal.ZERO) > 0)
                .forEach(bill -> protectedIds.add(bill.getContractId()));

        LambdaQueryWrapper<Contract> deletable = new LambdaQueryWrapper<>();
        if (!protectedIds.isEmpty()) {
            deletable.notIn(Contract::getId, protectedIds);
        }
        List<Long> ids = contractMapper.selectList(deletable).stream()
                .map(Contract::getId).filter(Objects::nonNull).toList();
        if (ids.isEmpty()) {
            return Result.ok(summary(0, protectedIds.size()));
        }
        // ① 房源放回可租(复用退租的同一动作,避免房源被作废合同长期占用)
        ids.forEach(contractService::releaseRooms);
        // ② 解除登记表关联,让重新录入的合同能再挂上
        receivableRegisterMapper.update(null, new LambdaUpdateWrapper<ReceivableRegister>()
                .in(ReceivableRegister::getContractId, ids)
                .set(ReceivableRegister::getContractId, null));
        int deleted = contractMapper.deleteBatchIds(ids);
        return Result.ok(summary(deleted, protectedIds.size()));
    }

    /**
     * 批量填租客名:合同列表与合同归档都要显示租客而不是裸 tenant_ref_id,
     * 一次查库按 id 映射,避免逐行查。
     */
    private void fillTenantNames(List<Contract> contracts) {
        if (contracts == null || contracts.isEmpty()) {
            return;
        }
        List<Long> ids = contracts.stream().map(Contract::getTenantRefId)
                .filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return;
        }
        Map<Long, String> names = new HashMap<>();
        bizTenantMapper.selectBatchIds(ids)
                .forEach(t -> names.put(t.getId(), t.getName()));
        contracts.forEach(c -> c.setTenantName(names.get(c.getTenantRefId())));
    }

    /**
     * 填充合同租赁区域/范围:
     * 1. 若合同本身已填 leaseScope 则直接保留;
     * 2. 否则按合同关联房源(biz_contract_room + biz_room + biz_floor)汇总;
     * 3. 仍为空时依次回落至应收登记表(fin_receivable_register.space_name_raw)与租金合同台账(eng_lease_contract.unit_name)。
     */
    private void fillLeaseScopes(List<Contract> contracts) {
        if (jdbcTemplate == null || contracts == null || contracts.isEmpty()) return;
        List<Contract> missing = contracts.stream()
                .filter(c -> c.getId() != null && !StringUtils.hasText(c.getLeaseScope())).toList();
        if (missing.isEmpty()) return;

        String ids = missing.stream().map(c -> String.valueOf(c.getId()))
                .collect(java.util.stream.Collectors.joining(","));

        // 1) 关联房源
        Map<Long, java.util.LinkedHashSet<String>> byRoom = new HashMap<>();
        for (Map<String, Object> row : jdbcTemplate.queryForList(
                "SELECT cr.contract_id, f.name AS floor_name, r.room_no, r.code AS room_code"
                        + " FROM biz_contract_room cr"
                        + " JOIN biz_room r ON r.id = cr.room_id AND r.deleted = 0"
                        + " LEFT JOIN biz_floor f ON f.id = r.floor_id AND f.deleted = 0"
                        + " WHERE cr.deleted = 0 AND cr.contract_id IN (" + ids + ")"
                        + " ORDER BY f.sort, f.floor_no, r.room_no, r.id")) {
            Long cid = ((Number) row.get("contract_id")).longValue();
            String floorName = row.get("floor_name") == null ? "" : row.get("floor_name").toString().trim();
            String roomNo = row.get("room_no") == null ? "" : row.get("room_no").toString().trim();
            String roomCode = row.get("room_code") == null ? "" : row.get("room_code").toString().trim();
            String label = StringUtils.hasText(roomNo) ? roomNo : roomCode;
            if (StringUtils.hasText(floorName) && StringUtils.hasText(label) && !label.contains(floorName)) {
                label = floorName + " " + label;
            } else if (!StringUtils.hasText(label)) {
                label = floorName;
            }
            if (StringUtils.hasText(label)) {
                byRoom.computeIfAbsent(cid, k -> new java.util.LinkedHashSet<>()).add(label);
            }
        }
        for (Contract c : missing) {
            java.util.LinkedHashSet<String> set = byRoom.get(c.getId());
            if (set != null && !set.isEmpty()) c.setLeaseScope(String.join("、", set));
        }

        // 2) 应收登记表 space_name_raw
        List<Contract> stillMissing = missing.stream().filter(c -> !StringUtils.hasText(c.getLeaseScope())).toList();
        if (!stillMissing.isEmpty()) {
            String remIds = stillMissing.stream().map(c -> String.valueOf(c.getId()))
                    .collect(java.util.stream.Collectors.joining(","));
            Map<Long, java.util.LinkedHashSet<String>> byRecv = new HashMap<>();
            for (Map<String, Object> row : jdbcTemplate.queryForList(
                    "SELECT contract_id, space_name_raw FROM fin_receivable_register"
                            + " WHERE deleted = 0 AND contract_id IN (" + remIds + ")"
                            + " AND space_name_raw IS NOT NULL AND space_name_raw <> ''")) {
                Long cid = ((Number) row.get("contract_id")).longValue();
                byRecv.computeIfAbsent(cid, k -> new java.util.LinkedHashSet<>())
                        .add(row.get("space_name_raw").toString().trim());
            }
            for (Contract c : stillMissing) {
                java.util.LinkedHashSet<String> set = byRecv.get(c.getId());
                if (set != null && !set.isEmpty()) c.setLeaseScope(String.join("、", set));
            }
        }

        // 3) 租金合同台账 eng_lease_contract.unit_name
        stillMissing = missing.stream().filter(c -> !StringUtils.hasText(c.getLeaseScope())).toList();
        if (!stillMissing.isEmpty()) {
            List<Map<String, Object>> leaseRows;
            try {
                leaseRows = jdbcTemplate.queryForList(
                        "SELECT tenant_name, unit_name, lease_area, rent_unit_price, start_date"
                                + " FROM eng_lease_contract WHERE deleted = 0");
            } catch (Exception ignored) {
                leaseRows = List.of();
            }
            for (Contract c : stillMissing) {
                if (!StringUtils.hasText(c.getTenantName())) continue;
                String best = null;
                int bestScore = 0;
                for (Map<String, Object> lr : leaseRows) {
                    String tn = lr.get("tenant_name") == null ? "" : lr.get("tenant_name").toString().trim();
                    String unit = lr.get("unit_name") == null ? "" : lr.get("unit_name").toString().trim();
                    if (!StringUtils.hasText(unit) || !tn.equals(c.getTenantName().trim())) continue;
                    int score = 1;
                    BigDecimal area = lr.get("lease_area") instanceof BigDecimal bd ? bd : null;
                    BigDecimal price = lr.get("rent_unit_price") instanceof BigDecimal bd ? bd : null;
                    Object sd = lr.get("start_date");
                    if (area != null && c.getRentArea() != null && area.subtract(c.getRentArea()).abs().compareTo(new BigDecimal("1")) <= 0) {
                        score += 4;
                    }
                    if (price != null && c.getRentPrice() != null && price.subtract(c.getRentPrice()).abs().compareTo(new BigDecimal("0.1")) <= 0) {
                        score += 4;
                    }
                    if (sd != null && c.getStartDate() != null && sd.toString().startsWith(c.getStartDate().toString())) {
                        score += 2;
                    }
                    if (score > bestScore) {
                        bestScore = score;
                        best = unit;
                    }
                }
                if (best != null) c.setLeaseScope(best);
            }
        }
    }

    private void fillAttachmentCounts(List<Contract> contracts) {
        if (jdbcTemplate == null || contracts == null || contracts.isEmpty()) return;
        String ids = contracts.stream().map(Contract::getId).filter(Objects::nonNull)
                .map(String::valueOf).collect(java.util.stream.Collectors.joining(","));
        if (ids.isEmpty()) return;
        Map<Long, Integer> counts = new HashMap<>();
        for (Map<String, Object> row : jdbcTemplate.queryForList(
                "SELECT biz_id, COUNT(*) AS c FROM sys_file WHERE deleted = 0 AND biz_type = 'contract'"
                        + " AND biz_id IN (" + ids + ") GROUP BY biz_id")) {
            counts.put(((Number) row.get("biz_id")).longValue(), ((Number) row.get("c")).intValue());
        }
        contracts.forEach(c -> c.setAttachmentCount(counts.getOrDefault(c.getId(), 0)));
    }

    private static Map<String, Object> summary(int deleted, int kept) {
        Map<String, Object> result = new HashMap<>();
        result.put("deleted", deleted);
        result.put("kept", kept);
        return result;
    }

    @Operation(summary = "提交审批(草稿→待审核)")
    @PreAuthorize("hasAuthority('contract:submit')")
    @PostMapping("/{id}/submit")
    public Result<Void> submit(@PathVariable Long id) {
        contractService.submit(id);
        return Result.ok();
    }

    @Operation(summary = "审批通过(待审核→执行中,生成账单计划)")
    @PreAuthorize("hasAuthority('contract:approve')")
    @PostMapping("/{id}/approve")
    @Transactional(rollbackFor = Exception.class)
    public Result<Void> approve(@PathVariable Long id) {
        workflowAccess.requireDirectApproval("contract", id);
        contractService.approve(id);
        return Result.ok();
    }

    @Operation(summary = "退租(→已终止,释放房源)")
    @PreAuthorize("hasAuthority('contract:terminate')")
    @PostMapping("/{id}/terminate")
    public Result<Void> terminate(@PathVariable Long id) {
        contractService.terminate(id);
        return Result.ok();
    }

    @Operation(summary = "归档(已到期/已终止→已归档)")
    @PreAuthorize("hasAuthority('contract:archive')")
    @PostMapping("/{id}/archive")
    public Result<Void> archive(@PathVariable Long id) {
        Contract c = contractMapper.selectById(id);
        if (c != null && Integer.valueOf(8).equals(c.getStatus()) && contractRoomMapper.selectCount(
                new LambdaQueryWrapper<ContractRoom>().eq(ContractRoom::getContractId, id)) > 0)
            throw new BizException("合同仍有关联房源，请先办理退租释放房源后归档");
        int updated = contractMapper.update(null, new LambdaUpdateWrapper<Contract>()
                .eq(Contract::getId, id)
                .in(Contract::getStatus, 8, 9)
                .set(Contract::getStatus, 10));
        if (updated == 0) {
            throw new BizException("仅已到期或已终止的合同可归档");
        }
        return Result.ok();
    }
}
