package com.zhyq.park.tenant.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.building.entity.Room;
import com.zhyq.park.building.mapper.RoomMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.PageResult;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.contract.entity.Contract;
import com.zhyq.park.contract.mapper.ContractMapper;
import com.zhyq.park.file.entity.SysFile;
import com.zhyq.park.file.mapper.SysFileMapper;
import com.zhyq.park.tenant.entity.BizTenant;
import com.zhyq.park.tenant.mapper.BizTenantMapper;
import com.zhyq.park.tenant.service.TenantContractSyncService;
import com.zhyq.park.tenant.service.TenantLicenseOcrService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.*;
import java.util.stream.Collectors;

@Tag(name = "租客-租客信息")
@RestController
@RequestMapping("/tenant/info")
@RequiredArgsConstructor
public class BizTenantController {

    private final BizTenantMapper tenantMapper;
    private final ObjectMapper objectMapper;

    @Autowired(required = false)
    private RoomMapper roomMapper;
    @Autowired(required = false)
    private ContractMapper contractMapper;
    @Autowired(required = false)
    private SysFileMapper sysFileMapper;
    @Autowired(required = false)
    private TenantLicenseOcrService licenseOcrService;
    @Autowired(required = false)
    private TenantContractSyncService contractSyncService;

    @Operation(summary = "分页查询租客（支持按项目/关键词/类型/状态检索）")
    @GetMapping("/page")
    public Result<PageResult<BizTenant>> page(@RequestParam(defaultValue = "1") int pageNo,
                                              @RequestParam(defaultValue = "10") int pageSize,
                                              @RequestParam(required = false) Long projectId,
                                              @RequestParam(required = false) String name,
                                              @RequestParam(required = false) String keyword,
                                              @RequestParam(required = false) String code,
                                              @RequestParam(required = false) Integer tenantType,
                                              @RequestParam(required = false) Integer status,
                                              @RequestParam(required = false) String industry) {
        LambdaQueryWrapper<BizTenant> qw = new LambdaQueryWrapper<>();
        qw.eq(projectId != null, BizTenant::getProjectId, projectId)
          .like(StringUtils.hasText(name), BizTenant::getName, name)
          .like(StringUtils.hasText(code), BizTenant::getCode, code)
          .eq(tenantType != null, BizTenant::getTenantType, tenantType)
          .eq(status != null, BizTenant::getStatus, status)
          .like(StringUtils.hasText(industry), BizTenant::getIndustry, industry);
        if (StringUtils.hasText(keyword)) {
            String kw = keyword.trim();
            qw.and(w -> w.like(BizTenant::getName, kw)
                    .or().like(BizTenant::getCreditCode, kw)
                    .or().like(BizTenant::getContact, kw)
                    .or().like(BizTenant::getPhone, kw)
                    .or().like(BizTenant::getContactsJson, kw)
                    .or().like(BizTenant::getRoomNames, kw)
                    .or().like(BizTenant::getRegAddress, kw));
        }
        qw.orderByDesc(BizTenant::getId);
        IPage<BizTenant> p = tenantMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        attachContracts(p.getRecords());
        return Result.ok(PageResult.of(p.getTotal(), p.getRecords()));
    }

    @Operation(summary = "租客统计")
    @GetMapping("/stats")
    public Result<Map<String, Object>> stats(@RequestParam(required = false) Long projectId) {
        Map<String, Object> map = new HashMap<>();
        long total = tenantMapper.selectCount(new LambdaQueryWrapper<BizTenant>()
                .eq(projectId != null, BizTenant::getProjectId, projectId));
        long enterprise = tenantMapper.selectCount(new LambdaQueryWrapper<BizTenant>()
                .eq(projectId != null, BizTenant::getProjectId, projectId)
                .eq(BizTenant::getTenantType, 1));
        long personal = tenantMapper.selectCount(new LambdaQueryWrapper<BizTenant>()
                .eq(projectId != null, BizTenant::getProjectId, projectId)
                .eq(BizTenant::getTenantType, 2));
        map.put("total", total);
        map.put("enterprise", enterprise);
        map.put("personal", personal);
        map.put("contractCount", 0);
        return Result.ok(map);
    }

    @Operation(summary = "租客详情")
    @GetMapping("/{id}")
    public Result<BizTenant> get(@PathVariable Long id) {
        BizTenant t = tenantMapper.selectById(id);
        if (t != null) attachContracts(List.of(t));
        return Result.ok(t);
    }

    @Operation(summary = "新增租客")
    @PostMapping
    public Result<Long> add(@RequestBody BizTenant tenant) {
        if (tenant == null || !StringUtils.hasText(tenant.getName())) {
            throw new BizException("请输入企业全称或租客名称");
        }
        normalizeTenant(tenant, true);
        tenantMapper.insert(tenant);
        bindLicenseFile(tenant);
        syncLinkedContracts(tenant);
        return Result.ok(tenant.getId());
    }

    @Operation(summary = "修改租客")
    @PutMapping
    public Result<Void> update(@RequestBody BizTenant tenant) {
        if (tenant == null || tenant.getId() == null) {
            throw new BizException("租客ID不能为空");
        }
        normalizeTenant(tenant, false);
        tenantMapper.updateById(tenant);
        bindLicenseFile(tenant);
        syncLinkedContracts(tenant);
        return Result.ok();
    }

    @Operation(summary = "删除租客")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        tenantMapper.deleteById(id);
        return Result.ok();
    }

    @Operation(summary = "归档租客")
    @PostMapping("/{id}/archive")
    public Result<Void> archive(@PathVariable Long id) {
        BizTenant tenant = new BizTenant();
        tenant.setId(id);
        tenant.setStatus(2);
        tenantMapper.updateById(tenant);
        return Result.ok();
    }

    @Operation(summary = "全部租客(下拉/房源关联映射,仅正常)")
    @GetMapping("/list")
    public Result<List<BizTenant>> list(@RequestParam(required = false) Long projectId) {
        return Result.ok(tenantMapper.selectList(
                new LambdaQueryWrapper<BizTenant>()
                        .eq(projectId != null, BizTenant::getProjectId, projectId)
                        .eq(BizTenant::getStatus, 1)
                        .orderByDesc(BizTenant::getId)));
    }

    @Operation(summary = "上传营业执照并自动 OCR 识别企业信息")
    @PostMapping("/ocr-license")
    public Result<Map<String, Object>> ocrLicense(@RequestParam("file") MultipartFile file,
                                                  @RequestParam(required = false) Long tenantId) {
        if (licenseOcrService == null) {
            throw new BizException("营业执照识别服务暂未启用");
        }
        return Result.ok(licenseOcrService.uploadAndRecognize(file, tenantId));
    }

    @Operation(summary = "查询可供租客关联的正式合同清单（租赁+物业）")
    @GetMapping("/formal-contracts")
    public Result<List<Map<String, Object>>> formalContracts(@RequestParam(required = false) Long projectId) {
        if (contractMapper == null) return Result.ok(List.of());
        List<Contract> list = contractMapper.selectList(new LambdaQueryWrapper<Contract>()
                .eq(projectId != null, Contract::getProjectId, projectId)
                .notIn(Contract::getStatus, List.of(9, 10))
                .orderByDesc(Contract::getId));
        if (list.isEmpty() && projectId != null) {
            list = contractMapper.selectList(new LambdaQueryWrapper<Contract>()
                    .notIn(Contract::getStatus, List.of(9, 10))
                    .orderByDesc(Contract::getId));
        }
        Map<Long, String> tenantNames = new HashMap<>();
        List<Long> tids = list.stream().map(Contract::getTenantRefId).filter(Objects::nonNull).distinct().toList();
        if (!tids.isEmpty()) {
            tenantMapper.selectBatchIds(tids).forEach(t -> tenantNames.put(t.getId(), t.getName()));
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Contract c : list) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.getId());
            m.put("code", c.getCode());
            m.put("contractCategory", StringUtils.hasText(c.getContractCategory()) ? c.getContractCategory() : "LEASE");
            m.put("tenantRefId", c.getTenantRefId());
            m.put("tenantName", tenantNames.getOrDefault(c.getTenantRefId(), ""));
            m.put("leaseScope", c.getLeaseScope());
            m.put("rentArea", c.getRentArea());
            m.put("rentPrice", c.getRentPrice());
            m.put("propertyPrice", c.getPropertyPrice());
            m.put("startDate", c.getStartDate());
            m.put("endDate", c.getEndDate());
            m.put("status", c.getStatus());
            out.add(m);
        }
        return Result.ok(out);
    }

    private void syncLinkedContracts(BizTenant tenant) {
        if (contractMapper == null || tenant == null || tenant.getId() == null || tenant.getLinkedContractIds() == null) {
            return;
        }
        Set<Long> targetIds = tenant.getLinkedContractIds().stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        // 先找出当前已挂在该租客名下的合同，解除已被取消勾选的关联
        List<Contract> current = contractMapper.selectList(new LambdaQueryWrapper<Contract>()
                .eq(Contract::getTenantRefId, tenant.getId()));
        List<Long> toUnbind = current.stream()
                .map(Contract::getId)
                .filter(id -> id != null && !targetIds.contains(id))
                .toList();
        if (!toUnbind.isEmpty()) {
            contractMapper.update(null, new LambdaUpdateWrapper<Contract>()
                    .in(Contract::getId, toUnbind)
                    .eq(Contract::getTenantRefId, tenant.getId())
                    .set(Contract::getTenantRefId, null));
        }
        if (!targetIds.isEmpty()) {
            contractMapper.update(null, new LambdaUpdateWrapper<Contract>()
                    .in(Contract::getId, targetIds)
                    .set(Contract::getTenantRefId, tenant.getId()));
        }
    }

    @Operation(summary = "一键结合入驻企业表与正式合同同步租客档案及房源关联")
    @PostMapping("/sync-contracts")
    public Result<Map<String, Object>> syncContracts(@RequestParam(required = false) Long projectId) {
        if (contractSyncService == null) {
            throw new BizException("合同同步服务暂未启用");
        }
        return Result.ok(contractSyncService.syncTenantsWithContracts(projectId));
    }

    private void attachContracts(List<BizTenant> tenants) {
        if (contractMapper == null || tenants == null || tenants.isEmpty()) return;
        List<Long> ids = tenants.stream().map(BizTenant::getId).filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return;
        List<Contract> contracts = contractMapper.selectList(new LambdaQueryWrapper<Contract>()
                .in(Contract::getTenantRefId, ids)
                .orderByDesc(Contract::getId));
        Map<Long, List<Map<String, Object>>> byTenant = new LinkedHashMap<>();
        for (Contract c : contracts) {
            if (c == null || c.getTenantRefId() == null) continue;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", c.getId());
            item.put("code", c.getCode());
            item.put("contractCategory", StringUtils.hasText(c.getContractCategory()) ? c.getContractCategory() : "LEASE");
            item.put("status", c.getStatus());
            item.put("leaseScope", c.getLeaseScope());
            item.put("startDate", c.getStartDate());
            item.put("endDate", c.getEndDate());
            item.put("rentArea", c.getRentArea());
            byTenant.computeIfAbsent(c.getTenantRefId(), k -> new ArrayList<>()).add(item);
        }
        for (BizTenant t : tenants) {
            t.setContracts(byTenant.getOrDefault(t.getId(), List.of()));
        }
    }

    private void normalizeTenant(BizTenant tenant, boolean isNew) {
        if (tenant.getTenantType() == null) tenant.setTenantType(1);
        if (tenant.getStatus() == null) tenant.setStatus(1);
        if (isNew && !StringUtils.hasText(tenant.getCode())) {
            tenant.setCode("ZK-" + System.currentTimeMillis() % 1_000_000L);
        }
        // 多联系人与主联系人双向同步，保证历史合同/账单等引用 contact/phone 完整兼容
        syncContacts(tenant);
        // 根据关联房源ID自动汇总房号展示文案
        syncRoomNames(tenant);
    }

    private void syncContacts(BizTenant tenant) {
        List<Map<String, String>> list = new ArrayList<>();
        if (StringUtils.hasText(tenant.getContactsJson())) {
            try {
                List<Map<String, Object>> parsed = objectMapper.readValue(tenant.getContactsJson(), new TypeReference<>() {});
                if (parsed != null) {
                    for (Map<String, Object> row : parsed) {
                        if (row == null) continue;
                        String n = row.get("name") == null ? "" : String.valueOf(row.get("name")).trim();
                        String p = row.get("phone") == null ? "" : String.valueOf(row.get("phone")).trim();
                        String r = row.get("role") == null ? "" : String.valueOf(row.get("role")).trim();
                        if (!n.isEmpty() || !p.isEmpty()) {
                            Map<String, String> clean = new LinkedHashMap<>();
                            clean.put("name", n);
                            clean.put("phone", p);
                            clean.put("role", r);
                            list.add(clean);
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        if (list.isEmpty() && (StringUtils.hasText(tenant.getContact()) || StringUtils.hasText(tenant.getPhone()))) {
            Map<String, String> first = new LinkedHashMap<>();
            first.put("name", tenant.getContact() == null ? "" : tenant.getContact().trim());
            first.put("phone", tenant.getPhone() == null ? "" : tenant.getPhone().trim());
            first.put("role", "主联系人");
            list.add(first);
        }
        if (!list.isEmpty()) {
            tenant.setContact(list.get(0).get("name"));
            tenant.setPhone(list.get(0).get("phone"));
            try {
                tenant.setContactsJson(objectMapper.writeValueAsString(list));
            } catch (Exception ignored) {
            }
        } else {
            tenant.setContactsJson("[]");
        }
    }

    private void syncRoomNames(BizTenant tenant) {
        if (!StringUtils.hasText(tenant.getRoomIdsJson()) || roomMapper == null) return;
        try {
            List<Long> ids = objectMapper.readValue(tenant.getRoomIdsJson(), new TypeReference<>() {});
            if (ids == null || ids.isEmpty()) {
                tenant.setRoomIdsJson("[]");
                tenant.setRoomNames("");
                return;
            }
            List<Long> cleanIds = ids.stream().filter(Objects::nonNull).distinct().toList();
            tenant.setRoomIdsJson(objectMapper.writeValueAsString(cleanIds));
            List<Room> rooms = roomMapper.selectBatchIds(cleanIds);
            if (rooms != null && !rooms.isEmpty()) {
                String joined = rooms.stream()
                        .filter(Objects::nonNull)
                        .map(r -> StringUtils.hasText(r.getRoomNo()) ? r.getRoomNo().trim() : String.valueOf(r.getId()))
                        .distinct()
                        .collect(Collectors.joining("、"));
                tenant.setRoomNames(joined);
            }
        } catch (Exception ignored) {
        }
    }

    private void bindLicenseFile(BizTenant tenant) {
        if (tenant.getId() == null || tenant.getLicenseFileId() == null || sysFileMapper == null) return;
        sysFileMapper.update(null, new LambdaUpdateWrapper<SysFile>()
                .eq(SysFile::getId, tenant.getLicenseFileId())
                .isNull(SysFile::getBizId)
                .set(SysFile::getBizType, "tenant")
                .set(SysFile::getBizId, tenant.getId()));
    }
}
