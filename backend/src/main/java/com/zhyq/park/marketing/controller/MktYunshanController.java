package com.zhyq.park.marketing.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.config.MyMetaObjectHandler;
import com.zhyq.park.common.result.PageResult;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.crm.entity.Customer;
import com.zhyq.park.crm.mapper.CustomerMapper;
import com.zhyq.park.marketing.entity.*;
import com.zhyq.park.marketing.mapper.*;
import com.zhyq.park.marketing.service.MktAuditService;
import com.zhyq.park.marketing.yunshan.YunshanApiException;
import com.zhyq.park.marketing.yunshan.YunshanClient;
import com.zhyq.park.marketing.yunshan.YunshanVolumeSyncService;
import com.zhyq.park.marketing.yunshan.YunshanCustomerScope;
import com.zhyq.park.marketing.yunshan.YunshanConnections;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.IntFunction;

/** 主动拉取云山日汇总，沿用 ERP 查询/配置权限；不创建佣金或订单。 */
@Tag(name = "全民营销-发货量同步（云山云仓接口）")
@RestController
@RequestMapping("/crm/marketing/yunshan")
@RequiredArgsConstructor
public class MktYunshanController {
    private final YunshanClient client;
    private final YunshanVolumeSyncService syncService;
    private final MktYunshanVolumeMapMapper maps;
    private final MktYunshanDailyVolumeMapper volumes;
    private final MktYunshanSyncLogMapper logs;
    private final MktWarehouseMapper warehouses;
    private final CustomerMapper customers;
    private final MktAuditService audit;
    private final YunshanCustomerScope customerScope;
    private final YunshanConnections connections;

    public record MapInput(@NotNull @Positive Long customerId,
                           @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,32}") String parentOwnerNo,
                           @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,32}") String parentWarehouseNo,
                           @NotNull @AssertTrue(message = "请核对并确认接口货主确为该客户") Boolean identityConfirmed,
                           @NotNull @Positive Long operationWarehouseId,
                           @NotNull @Valid YunshanConnections.Input connection,
                           Boolean manualBindConfirmed,
                           @Size(max = 255) String manualBindReason) {
        public MapInput(Long customerId, String parentOwnerNo, String parentWarehouseNo,
                        Boolean identityConfirmed, Long operationWarehouseId, YunshanConnections.Input connection) {
            this(customerId, parentOwnerNo, parentWarehouseNo, identityConfirmed, operationWarehouseId, connection, null, null);
        }
    }
    public record DirectoryInput(@NotNull @Positive Long customerId, @NotNull @Valid YunshanConnections.Input connection,
                                 String parentOwnerNo, @Min(1) int current) {}
    public record SiteOption(@JsonSerialize(using = ToStringSerializer.class) Long id, String name, String address) {}

    @GetMapping("/warehouse/{warehouseId}/customers/{customerId}/sites")
    @PreAuthorize("hasAuthority('crm:marketing:erp:config')")
    public Result<List<SiteOption>> customerSites(@PathVariable Long warehouseId, @PathVariable Long customerId) {
        return Result.ok(customerScope.sites(warehouseId, customerId).stream()
            .map(s -> new SiteOption(s.getId(), s.getName(), s.getAddress())).toList());
    }

    @PostMapping("/warehouse/{warehouseId}/directory")
    @PreAuthorize("hasAuthority('crm:marketing:erp:config')")
    public Result<YunshanClient.EntityPage> directory(@PathVariable Long warehouseId, @Valid @RequestBody DirectoryInput input) {
        customerScope.requireSigned(warehouseId, input.customerId());
        validateDirectory(null, input.parentOwnerNo(), input.current());
        YunshanClient source = connections.resolve(warehouseId, input.connection());
        return Result.ok(input.parentOwnerNo() == null ? source.owners(null, null, input.current())
            : source.warehouses(null, input.parentOwnerNo(), input.current()));
    }
    public record StatusInput(@NotNull @Min(0) @Max(1) Integer status) {}
    public record SyncInput(@NotNull LocalDate startDate, @NotNull LocalDate endDate) {}
    public record CustomerOption(@JsonSerialize(using = ToStringSerializer.class) Long id, String name) {}
    public record WarehouseOption(@JsonSerialize(using = ToStringSerializer.class) Long id, String code, String name, Integer joinStatus, String orderMode, Integer erpStatus) {}
    public record VolumeResult(List<MktYunshanDailyVolume> records, long total, String totalConsignNum,
                               int daysWithData, int daysMissing, String dataState) {}

    @Operation(summary = "该云仓的发货量接口配置状态（不返回凭证）")
    @GetMapping("/config") @PreAuthorize("hasAuthority('crm:marketing:erp:query')")
    public Result<Map<String, Object>> config(@RequestParam(required = false) Long warehouseId) {
        YunshanClient own = connections.forWarehouse(warehouseId);
        if (own == null) return Result.ok(Map.of("configured", false, "baseUrl", "", "appId", "", "source", "NONE"));
        return Result.ok(Map.of("configured", true, "baseUrl", own.baseUrl(), "appId", own.maskedAppId(), "source", "WAREHOUSE"));
    }

    @Operation(summary = "配置云仓发货量接口（一个云仓配置一次，其下客户共用）")
    @PutMapping("/warehouse/{warehouseId}/connection") @PreAuthorize("hasAuthority('crm:marketing:erp:config')")
    @Transactional
    public Result<Map<String, Object>> saveConnection(@PathVariable Long warehouseId, @Valid @RequestBody YunshanConnections.Input input) {
        MktWarehouse warehouse = warehouses.selectForUpdate(warehouseId);
        if (warehouse == null) throw new BizException("云仓不存在或已删除");
        YunshanClient source = connections.saveWarehouse(warehouse, input);
        long owners;
        try { owners = source.owners(null, null, 1).total(); }
        catch (YunshanApiException e) { throw new BizException("接口验证失败，请核对地址、App ID 和公钥：" + e.getMessage()); }
        audit.log("yunshan.connection.save", "warehouse", warehouseId, "配置云仓发货量接口", null,
                Map.of("warehouseId", warehouseId, "baseUrl", source.baseUrl(), "ownerCount", owners));
        return Result.ok(Map.of("configured", true, "baseUrl", source.baseUrl(), "appId", source.maskedAppId(),
                "source", "WAREHOUSE", "ownerCount", owners));
    }

    @Operation(summary = "ERP页面云仓候选（仅接入所需字段）")
    @GetMapping("/warehouses") @PreAuthorize("hasAuthority('crm:marketing:erp:query')")
    public Result<PageResult<WarehouseOption>> warehouseOptions(@RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int pageNo, @RequestParam(defaultValue = "20") int pageSize) {
        validatePage(pageNo, pageSize);
        if (keyword != null && keyword.length() > 128) throw new BizException("关键词不能超过128字");
        Page<MktWarehouse> page = warehouses.selectPage(new Page<>(pageNo, pageSize), new LambdaQueryWrapper<MktWarehouse>()
                .select(MktWarehouse::getId, MktWarehouse::getCode, MktWarehouse::getName, MktWarehouse::getJoinStatus,
                        MktWarehouse::getOrderMode, MktWarehouse::getErpStatus)
                .like(StringUtils.hasText(keyword), MktWarehouse::getName, keyword).orderByDesc(MktWarehouse::getId));
        return Result.ok(PageResult.of(page.getTotal(), page.getRecords().stream().map(MktYunshanController::warehouseView).toList()));
    }

    @Operation(summary = "ERP页面云仓接入状态")
    @GetMapping("/warehouses/{id}") @PreAuthorize("hasAuthority('crm:marketing:erp:query')")
    public Result<WarehouseOption> warehouseOption(@PathVariable Long id) {
        MktWarehouse warehouse = warehouses.selectById(id);
        if (warehouse == null) throw new BizException("云仓不存在或已删除");
        return Result.ok(warehouseView(warehouse));
    }

    @Operation(summary = "授权货主目录")
    @GetMapping("/entity/owners") @PreAuthorize("hasAuthority('crm:marketing:erp:config')")
    public Result<YunshanClient.EntityPage> owners(@RequestParam(required = false) String keyword,
            @RequestParam(required = false) String parentWarehouseNo, @RequestParam(defaultValue = "1") int current) {
        validateDirectory(keyword, parentWarehouseNo, current);
        return Result.ok(client.owners(keyword, parentWarehouseNo, current));
    }

    @Operation(summary = "授权仓库目录（按所选货主过滤）")
    @GetMapping("/entity/warehouses") @PreAuthorize("hasAuthority('crm:marketing:erp:config')")
    public Result<YunshanClient.EntityPage> entityWarehouses(@RequestParam(required = false) String keyword,
            @RequestParam(required = false) String parentOwnerNo, @RequestParam(defaultValue = "1") int current) {
        validateDirectory(keyword, parentOwnerNo, current);
        return Result.ok(client.warehouses(keyword, parentOwnerNo, current));
    }

    @Operation(summary = "映射客户候选（仅编号和名称）")
    @GetMapping("/customers") @PreAuthorize("hasAuthority('crm:marketing:erp:config')")
    public Result<PageResult<CustomerOption>> customerOptions(@RequestParam Long warehouseId, @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int pageNo, @RequestParam(defaultValue = "20") int pageSize) {
        validatePage(pageNo, pageSize);
        if (keyword != null && keyword.length() > 128) throw new BizException("关键词不能超过128字");
        Page<Customer> page = customers.selectPage(new Page<>(pageNo, pageSize), customerScope.signedCustomers(warehouseId)
                .select(Customer::getId, Customer::getName).like(StringUtils.hasText(keyword), Customer::getName, keyword)
                .orderByDesc(Customer::getId));
        return Result.ok(PageResult.of(page.getTotal(), page.getRecords().stream()
                .map(c -> new CustomerOption(c.getId(), c.getName())).toList()));
    }

    @Operation(summary = "云仓的发货量客户关联")
    @GetMapping("/warehouse/{warehouseId}/maps") @PreAuthorize("hasAuthority('crm:marketing:erp:query')")
    public Result<List<Map<String, Object>>> mappings(@PathVariable Long warehouseId) {
        List<MktYunshanVolumeMap> rows = maps.selectList(new LambdaQueryWrapper<MktYunshanVolumeMap>()
                .eq(MktYunshanVolumeMap::getWarehouseId, warehouseId).orderByDesc(MktYunshanVolumeMap::getId));
        Map<Long, String> names = new HashMap<>();
        if (!rows.isEmpty()) customers.selectBatchIds(rows.stream().map(MktYunshanVolumeMap::getCustomerId).distinct().toList())
                .forEach(c -> names.put(c.getId(), c.getName()));
        return Result.ok(rows.stream().map(m -> mappingView(m, names.get(m.getCustomerId()))).toList());
    }

    @Operation(summary = "新增发货量客户关联")
    @PostMapping("/warehouse/{warehouseId}/maps") @PreAuthorize("hasAuthority('crm:marketing:erp:config')")
    @Transactional
    public Result<String> createMapping(@PathVariable Long warehouseId, @Valid @RequestBody MapInput input) {
        if (!Boolean.TRUE.equals(input.identityConfirmed())) throw new BizException("请核对并确认接口货主确为该客户");
        MktOperationWarehouse site = customerScope.requireSite(warehouseId, input.customerId(), input.operationWarehouseId());
        YunshanClient source = connections.resolve(warehouseId, input.connection());
        YunshanClient.Entity owner = findEntity(input.parentOwnerNo(), page -> source.owners(null, input.parentWarehouseNo(), page));
        YunshanClient.Entity remoteWarehouse = findEntity(input.parentWarehouseNo(),
                page -> source.warehouses(null, input.parentOwnerNo(), page));
        if (owner == null || remoteWarehouse == null) throw new BizException("该货主与仓库组合未获云山授权，请重新选择");
        // 与客户/云仓删除流程共用行锁，避免刚创建的映射指向已删除主体。
        Customer customer = customers.selectForUpdate(input.customerId());
        if (customer == null) throw new BizException("客户不存在或已删除");
        boolean exactNameMatch = YunshanVolumeSyncService.namesMatch(customer.getName(), owner.name());
        boolean manualBind = !exactNameMatch && Boolean.TRUE.equals(input.manualBindConfirmed());
        if (!exactNameMatch && !manualBind) {
            YunshanVolumeSyncService.requireMatchingIdentity(customer.getName(), owner.name());
        }
        String bindReason = manualBind && StringUtils.hasText(input.manualBindReason())
                ? input.manualBindReason().trim() : null;
        MktWarehouse warehouse = warehouses.selectForUpdate(warehouseId);
        requireUsableWarehouse(warehouse);
        MktYunshanVolumeMap mapping = new MktYunshanVolumeMap();
        mapping.setCustomerId(customer.getId()); mapping.setWarehouseId(warehouseId);
        customerScope.requireSite(warehouseId, input.customerId(), input.operationWarehouseId());
        mapping.setOperationWarehouseId(site.getId()); mapping.setOperationWarehouseName(site.getName());
        mapping.setParentOwnerNo(owner.no()); mapping.setParentOwnerName(owner.name());
        mapping.setParentWarehouseNo(remoteWarehouse.no()); mapping.setParentWarehouseName(remoteWarehouse.name());
        mapping.setManualBindConfirmed(manualBind ? 1 : 0);
        mapping.setManualBindReason(bindReason);
        mapping.setStatus(1); mapping.setProjectId(warehouse.getProjectId()); mapping.setTenantId(warehouse.getTenantId());
        try {
            if (maps.insert(mapping) != 1) throw new BizException("保存映射失败，请重试");
        } catch (DuplicateKeyException e) {
            throw new BizException("该接口货主与作业仓库组合已绑定，请查看原映射（停用的映射可重新启用）");
        }
        Map<String, Object> auditDetail = new LinkedHashMap<>();
        auditDetail.put("customerId", customer.getId());
        auditDetail.put("customerName", customer.getName());
        auditDetail.put("warehouseId", warehouseId);
        auditDetail.put("parentOwnerNo", owner.no());
        auditDetail.put("parentOwnerName", owner.name());
        auditDetail.put("parentWarehouseNo", remoteWarehouse.no());
        auditDetail.put("identityConfirmed", true);
        auditDetail.put("manualBindConfirmed", manualBind);
        if (bindReason != null) auditDetail.put("manualBindReason", bindReason);
        audit.log("yunshan.mapping.create", "yunshan_map", mapping.getId(),
                manualBind ? "新增发货量映射（跨名称手动绑定）" : "新增发货量映射", null, auditDetail);
        return Result.ok(String.valueOf(mapping.getId()));
    }

    @Operation(summary = "启停发货量客户关联（保留历史）")
    @PutMapping("/maps/{id}/status") @PreAuthorize("hasAuthority('crm:marketing:erp:config')")
    @Transactional
    public Result<Void> status(@PathVariable Long id, @Valid @RequestBody StatusInput input) {
        MktYunshanVolumeMap mapping = requireMap(id);
        if (input.status() == 1) {
            Customer customer = customers.selectForUpdate(mapping.getCustomerId());
            if (customer == null) throw new BizException("客户不存在或已删除");
            YunshanVolumeSyncService.requireAllowedIdentity(customer.getName(), mapping.getParentOwnerName(), mapping.getManualBindConfirmed());
            requireUsableWarehouse(warehouses.selectForUpdate(mapping.getWarehouseId()));
            customerScope.requireSigned(mapping.getWarehouseId(), mapping.getCustomerId());
            if (mapping.getOperationWarehouseId() != null)
                customerScope.requireSite(mapping.getWarehouseId(), mapping.getCustomerId(), mapping.getOperationWarehouseId());
        }
        if (Objects.equals(mapping.getStatus(), input.status())) return Result.ok();
        int changed = maps.update(null, new LambdaUpdateWrapper<MktYunshanVolumeMap>()
                .eq(MktYunshanVolumeMap::getId, id).eq(MktYunshanVolumeMap::getStatus, 1 - input.status())
                .set(MktYunshanVolumeMap::getStatus, input.status())
                .set(MktYunshanVolumeMap::getUpdateTime, LocalDateTime.now(YunshanVolumeSyncService.SHANGHAI))
                .set(MktYunshanVolumeMap::getUpdateBy, MyMetaObjectHandler.currentOperator()).setSql("version=version+1"));
        if (changed != 1) throw new BizException("映射状态已变化，请刷新后重试");
        audit.log("yunshan.mapping.status", "yunshan_map", id, input.status() == 1 ? "启用发货量映射" : "停用发货量映射",
                Map.of("status", mapping.getStatus()), Map.of("status", input.status()));
        return Result.ok();
    }

    @Operation(summary = "补拉指定日期区间")
    @PostMapping("/maps/{id}/sync") @PreAuthorize("hasAuthority('crm:marketing:erp:config')")
    public Result<MktYunshanSyncLog> sync(@PathVariable Long id, @Valid @RequestBody SyncInput input) {
        MktYunshanSyncLog result = syncService.sync(id, input.startDate(), input.endDate(), 2);
        audit.log("yunshan.sync", "yunshan_map", id, "手动补拉 " + input.startDate() + " 至 " + input.endDate());
        return Result.ok(result);
    }

    @Operation(summary = "本地逐日票数及完整区间合计")
    @GetMapping("/volume") @PreAuthorize("hasAuthority('crm:marketing:erp:query')")
    public Result<VolumeResult> volume(@RequestParam Long mapId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
            @RequestParam(defaultValue = "1") int pageNo, @RequestParam(defaultValue = "20") int pageSize) {
        validatePage(pageNo, pageSize); YunshanVolumeSyncService.validateRange(startDate, endDate); requireMap(mapId);
        // 最多92行；合计涵盖整个区间，不受当前显示页影响。
        List<MktYunshanDailyVolume> rows = volumes.selectList(new LambdaQueryWrapper<MktYunshanDailyVolume>()
                .eq(MktYunshanDailyVolume::getMapId, mapId).between(MktYunshanDailyVolume::getStatDate, startDate, endDate)
                .orderByAsc(MktYunshanDailyVolume::getStatDate));
        BigInteger sum = rows.stream().map(r -> BigInteger.valueOf(r.getConsignNum())).reduce(BigInteger.ZERO, BigInteger::add);
        int from = (int) Math.min((long) (pageNo - 1) * pageSize, rows.size()), to = Math.min(from + pageSize, rows.size());
        int missing = (int) ChronoUnit.DAYS.between(startDate, endDate) + 1 - rows.size();
        return Result.ok(new VolumeResult(rows.subList(from, to), rows.size(), sum.toString(), rows.size(), missing,
                rows.isEmpty() ? "NO_STAT_DATA" : "HAS_STAT_DATA"));
    }

    public record SyncStatus(@JsonSerialize(using = ToStringSerializer.class) Long warehouseId, int mappings, int activeMappings,
                             LocalDateTime lastSyncAt, Integer lastSyncOk) {}

    @Operation(summary = "云仓发货量同步状态（供云仓列表展示）")
    @GetMapping("/sync-status") @PreAuthorize("hasAuthority('crm:marketing:erp:query')")
    public Result<List<SyncStatus>> syncStatus(@RequestParam List<Long> warehouseIds) {
        if (warehouseIds.isEmpty() || warehouseIds.size() > 100) throw new BizException("云仓数量必须为1至100");
        List<MktYunshanVolumeMap> rows = maps.selectList(new LambdaQueryWrapper<MktYunshanVolumeMap>()
                .in(MktYunshanVolumeMap::getWarehouseId, warehouseIds));
        List<SyncStatus> out = new ArrayList<>();
        for (Long id : new LinkedHashSet<>(warehouseIds)) {
            List<MktYunshanVolumeMap> mine = rows.stream().filter(m -> id.equals(m.getWarehouseId())).toList();
            MktYunshanVolumeMap latest = mine.stream().filter(m -> m.getLastSyncAt() != null)
                    .max(Comparator.comparing(MktYunshanVolumeMap::getLastSyncAt)).orElse(null);
            out.add(new SyncStatus(id, mine.size(), (int) mine.stream().filter(m -> Integer.valueOf(1).equals(m.getStatus())).count(),
                    latest == null ? null : latest.getLastSyncAt(), latest == null ? null : latest.getLastSyncOk()));
        }
        return Result.ok(out);
    }

    public record MonthRow(String month, long tickets, int daysWithData) {}
    public record MonthlyResult(int year, List<MonthRow> months, long yearTotal, int daysWithData) {}

    @Operation(summary = "按月汇总发货票数（可按客户筛选，不传客户则汇总该云仓全部客户）")
    @GetMapping("/monthly") @PreAuthorize("hasAuthority('crm:marketing:erp:query')")
    public Result<MonthlyResult> monthly(@RequestParam Long warehouseId, @RequestParam(required = false) Long customerId,
            @RequestParam int year) {
        if (year < 2000 || year > 2100) throw new BizException("年份不正确");
        List<MktYunshanDailyVolume> rows = volumes.selectList(new LambdaQueryWrapper<MktYunshanDailyVolume>()
                .eq(MktYunshanDailyVolume::getWarehouseId, warehouseId)
                .eq(customerId != null, MktYunshanDailyVolume::getCustomerId, customerId)
                .between(MktYunshanDailyVolume::getStatDate, LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31)));
        long[] tickets = new long[12];
        List<Set<LocalDate>> days = new ArrayList<>();
        for (int i = 0; i < 12; i++) days.add(new HashSet<>());
        for (MktYunshanDailyVolume row : rows) {
            int index = row.getStatDate().getMonthValue() - 1;
            tickets[index] += row.getConsignNum() == null ? 0 : row.getConsignNum();
            days.get(index).add(row.getStatDate());
        }
        List<MonthRow> months = new ArrayList<>();
        long total = 0; int totalDays = 0;
        for (int i = 0; i < 12; i++) {
            months.add(new MonthRow(String.format("%d-%02d", year, i + 1), tickets[i], days.get(i).size()));
            total += tickets[i]; totalDays += days.get(i).size();
        }
        return Result.ok(new MonthlyResult(year, months, total, totalDays));
    }

    @Operation(summary = "只读对账：本地、云山合计及每日差异")
    @GetMapping("/reconcile") @PreAuthorize("hasAuthority('crm:marketing:erp:query')")
    public Result<YunshanVolumeSyncService.ReconcileResult> reconcile(@RequestParam Long mapId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        return Result.ok(syncService.reconcile(mapId, startDate, endDate));
    }

    @Operation(summary = "云山拉取日志")
    @GetMapping("/logs") @PreAuthorize("hasAuthority('crm:marketing:erp:query')")
    public Result<PageResult<MktYunshanSyncLog>> logs(@RequestParam Long mapId,
            @RequestParam(defaultValue = "1") int pageNo, @RequestParam(defaultValue = "20") int pageSize) {
        validatePage(pageNo, pageSize); requireMap(mapId);
        Page<MktYunshanSyncLog> page = logs.selectPage(new Page<>(pageNo, pageSize), new LambdaQueryWrapper<MktYunshanSyncLog>()
                .eq(MktYunshanSyncLog::getMapId, mapId).orderByDesc(MktYunshanSyncLog::getId));
        return Result.ok(PageResult.of(page.getTotal(), page.getRecords()));
    }

    private MktYunshanVolumeMap requireMap(Long id) {
        MktYunshanVolumeMap map = maps.selectById(id);
        if (map == null) throw new BizException("发货量客户关联不存在");
        return map;
    }
    private static void requireUsableWarehouse(MktWarehouse warehouse) {
        if (warehouse == null) throw new BizException("云仓不存在或已删除");
        if (Integer.valueOf(8).equals(warehouse.getJoinStatus()) || Integer.valueOf(7).equals(warehouse.getJoinStatus()))
            throw new BizException("云仓已退出或冻结待删除，不能启用映射");
    }
    private static void validatePage(int pageNo, int pageSize) {
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) throw new BizException("页码必须为正整数，每页数量为1至100");
    }
    private static void validateDirectory(String keyword, String entityNo, int current) {
        validatePage(current, 20);
        if (keyword != null && keyword.length() > 128) throw new BizException("关键词不能超过128字");
        if (StringUtils.hasText(entityNo) && !entityNo.matches("[A-Za-z0-9_-]{1,32}")) throw new BizException("云山实体编号格式不正确");
    }
    private static YunshanClient.Entity findEntity(String no, IntFunction<YunshanClient.EntityPage> fetch) {
        for (int current = 1; current <= 1000; current++) {
            YunshanClient.EntityPage page = fetch.apply(current);
            for (YunshanClient.Entity entity : page.records()) if (no.equals(entity.no())) return entity;
            if (current >= page.pages()) return null;
            if (page.records().isEmpty()) throw new YunshanApiException("BAD_RESPONSE", "实体目录分页不完整，请重试");
        }
        throw new BizException("授权实体目录过大，请联系管理员核对授权范围");
    }
    private static Map<String, Object> mappingView(MktYunshanVolumeMap m, String name) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", m.getId()); out.put("customerId", m.getCustomerId()); out.put("warehouseId", m.getWarehouseId());
        out.put("customerName", name == null ? "客户已删除" : name);
        out.put("parentOwnerNo", m.getParentOwnerNo()); out.put("parentOwnerName", m.getParentOwnerName());
        out.put("parentWarehouseNo", m.getParentWarehouseNo()); out.put("parentWarehouseName", m.getParentWarehouseName());
        out.put("operationWarehouseId", m.getOperationWarehouseId()); out.put("operationWarehouseName", m.getOperationWarehouseName());
        out.put("connectionMode", m.getConnectionBaseUrl() == null ? "SHARED" : "CUSTOM");
        out.put("connectionBaseUrl", m.getConnectionBaseUrl());
        out.put("identityMismatch", !YunshanVolumeSyncService.isIdentityAllowed(name, m.getParentOwnerName(), m.getManualBindConfirmed()));
        out.put("manualBindConfirmed", Integer.valueOf(1).equals(m.getManualBindConfirmed()));
        out.put("manualBindReason", m.getManualBindReason());
        out.put("status", m.getStatus()); out.put("lastSyncAt", m.getLastSyncAt()); out.put("lastSyncOk", m.getLastSyncOk());
        return out;
    }
    private static WarehouseOption warehouseView(MktWarehouse w) {
        return new WarehouseOption(w.getId(), w.getCode(), w.getName(), w.getJoinStatus(), w.getOrderMode(), w.getErpStatus());
    }
}
