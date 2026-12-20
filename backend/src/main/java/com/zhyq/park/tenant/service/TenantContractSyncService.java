package com.zhyq.park.tenant.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.building.entity.Project;
import com.zhyq.park.building.entity.Room;
import com.zhyq.park.building.mapper.ProjectMapper;
import com.zhyq.park.building.mapper.RoomMapper;
import com.zhyq.park.contract.entity.Contract;
import com.zhyq.park.contract.entity.ContractRoom;
import com.zhyq.park.contract.mapper.ContractMapper;
import com.zhyq.park.contract.mapper.ContractRoomMapper;
import com.zhyq.park.tenant.entity.BizTenant;
import com.zhyq.park.tenant.mapper.BizTenantMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 入驻企业档案与正式合同/房源智能建档及关联同步服务：
 * 1. 内置《DI PARK数智云仓产业园 园区入驻企业情况表》7 家企业标准档案，自动匹配已有租客补全或新建（零重复、不覆盖人工补充字段）；
 * 2. 扫描系统全部正式合同（biz_contract）及其租赁区域（lease_scope / biz_contract_room / 应收登记表 / 租金台账 / 合同正文）；
 * 3. 智能解析园区房号与分区映射规则：
 *    - X01 ↔ X层A区 / X楼A区 / X层防火分区一 / X楼1区
 *    - X02 ↔ X层B区 / X楼B区 / X层防火分区二 / X楼2区
 *    - X03 ↔ X层C区 / X楼C区 / X层防火分区三 / X楼3区
 *    - 支持连续区间（如 4层A~C区、5层B-C区、2~3层A~C区、整层/全层）及多段组合；
 * 4. 自动做好 租客 ↔ 正式合同 ↔ 房源（biz_contract_room & biz_tenant.room_ids_json）三方关联，
 *    并在应用启动时幂等执行一次，同时支持页面一键再次同步。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TenantContractSyncService {

    public record SeedCompany(
            String fullName,
            String moveInDate,
            String regAddress,
            String creditCode,
            String industry,
            List<String> keywords
    ) {}

    /** 来自《DI PARK数智云仓产业园 园区入驻企业情况表（样本）.xls》的标准入驻企业清单 */
    public static final List<SeedCompany> PARK_ENTERPRISES = List.of(
            new SeedCompany(
                    "广东云山供应链科技有限公司", "2026.5",
                    "广州市花都区新华街南北商贸城自编 02 房", "91440101MA59CKWN6A",
                    "供应链物流", List.of("云山供应链", "云山")),
            new SeedCompany(
                    "中印国际供应链(广州)有限公司", "2026.6",
                    "广州市白云区嘉禾街百花岭9号一楼A01", "91440101304495815F",
                    "供应链物流", List.of("中印国际", "中印")),
            new SeedCompany(
                    "广州鑫晨供应链有限公司", "2026.8",
                    "广州市花都区花东镇花侨迎宾路5号之12", "91440114MAE5A53X41",
                    "供应链物流", List.of("鑫晨供应链", "鑫晨")),
            new SeedCompany(
                    "广州微新供应链管理有限公司", "2026.6",
                    "广州市花都区狮岭镇新扬综合市场二楼A区", "91440101MA9Y390PXL",
                    "供应链物流", List.of("微新供应链", "微新")),
            new SeedCompany(
                    "广东分享智联供应链管理有限公司", "2026.5",
                    "广州市花都区炭步镇茶塘路5号六楼自编号601房", "91440114MAKK64TW16",
                    "供应链物流", List.of("分享智联", "分享")),
            new SeedCompany(
                    "广州云帕供应链管理有限公司", "2026.8",
                    "广州市花都区炭步镇茶塘路5号1楼自编101房", "91440114MAKFL2576C",
                    "供应链物流", List.of("云帕供应链", "云帕")),
            new SeedCompany(
                    "广州昌泰供应链科技有限公司", "2026.5",
                    "广州市白云区嘉禾望岗大道自编88号103房", "91440101MA5B6WX061",
                    "供应链物流", List.of("昌泰供应链", "昌泰"))
    );

    public record SeedPropertyContract(
            String code,
            String tenantFullName,
            String leaseScope,
            BigDecimal rentArea,
            LocalDate startDate,
            LocalDate endDate,
            BigDecimal propertyPrice,
            BigDecimal deposit,
            BigDecimal increaseRate,
            List<String> roomNos,
            String remark
    ) {}

    public static final String PROPERTY_LESSOR = "广州数智云仓产业园运营有限公司";
    public static final String PROPERTY_SEED_SOURCE = "物业合同台账初始化";

    /** 来自《物流产业园租金及管理费支付台账(正式版）.xlsx》的 11 份正式物业管理服务合同清单（原件待后续上传） */
    public static final List<SeedPropertyContract> PARK_PROPERTY_CONTRACTS = List.of(
            new SeedPropertyContract(
                    "WYFW-(DI PARK)-20260501-001", "广东分享智联供应链管理有限公司",
                    "DIPARK第六层的储存区一", new BigDecimal("4700.00"),
                    LocalDate.of(2026, 5, 1), LocalDate.of(2032, 4, 30),
                    new BigDecimal("2.00"), BigDecimal.ZERO, new BigDecimal("10.00"),
                    List.of("601"), "按合同台账新建物业合同（每3年递增10%，原件待上传）"),
            new SeedPropertyContract(
                    "WYFW-(DI PARK)-20260601-001", "广州昌泰供应链科技有限公司",
                    "DIPARK第五层", new BigDecimal("4700.00"),
                    LocalDate.of(2026, 6, 1), LocalDate.of(2032, 5, 31),
                    new BigDecimal("2.00"), BigDecimal.ZERO, new BigDecimal("10.00"),
                    List.of("501"), "按合同台账新建物业合同（每3年递增10%，原件待上传）"),
            new SeedPropertyContract(
                    "WYFW-(DI PARK)-20260701-001", "广州微新供应链管理有限公司",
                    "DIPARK第四层", new BigDecimal("13500.00"),
                    LocalDate.of(2026, 7, 1), LocalDate.of(2032, 6, 30),
                    new BigDecimal("2.00"), new BigDecimal("54000.00"), new BigDecimal("10.00"),
                    List.of("401", "402", "403"), "按合同台账新建物业合同（每3年递增10%，原件待上传）"),
            new SeedPropertyContract(
                    "WYFW-(DI PARK)-20260601-002", "中印国际供应链(广州)有限公司",
                    "DIPARK第一层防火分区三", new BigDecimal("3500.00"),
                    LocalDate.of(2026, 6, 1), LocalDate.of(2032, 5, 31),
                    new BigDecimal("2.00"), new BigDecimal("14000.00"), new BigDecimal("10.00"),
                    List.of("103"), "按合同台账新建物业合同（每3年递增10%，原件待上传）"),
            new SeedPropertyContract(
                    "WYFW-(DI PARK)-20260519-001-补01", "广东云山供应链科技有限公司",
                    "DI PARK数智云仓产业园第二层", new BigDecimal("13500.00"),
                    LocalDate.of(2026, 6, 1), LocalDate.of(2041, 5, 31),
                    new BigDecimal("2.00"), new BigDecimal("54000.00"), new BigDecimal("8.00"),
                    List.of("201", "202", "203"), "按合同台账新建物业合同（每3年递增8%，原件待上传）"),
            new SeedPropertyContract(
                    "WYFW-(DI PARK)-20260519-002-补01", "广东云山供应链科技有限公司",
                    "DI PARK数智云仓产业园第三层", new BigDecimal("13500.00"),
                    LocalDate.of(2026, 6, 1), LocalDate.of(2041, 5, 31),
                    new BigDecimal("2.00"), new BigDecimal("54000.00"), new BigDecimal("8.00"),
                    List.of("301", "302", "303"), "按合同台账新建物业合同（每3年递增8%，原件待上传）"),
            new SeedPropertyContract(
                    "WYFW-(DI PARK)-20260519-003-补01", "广东云山供应链科技有限公司",
                    "DI PARK数智云仓产业园第六层储存区二及储存区三", new BigDecimal("8800.00"),
                    LocalDate.of(2026, 7, 1), LocalDate.of(2041, 6, 30),
                    new BigDecimal("2.00"), new BigDecimal("35200.00"), new BigDecimal("8.00"),
                    List.of("602", "603"), "按合同台账新建物业合同（每3年递增8%，原件待上传）"),
            new SeedPropertyContract(
                    "WYFW-(DI PARK)-20260519-004-补01", "广东云山供应链科技有限公司",
                    "DI PARK数智云仓产业园第七层", new BigDecimal("13500.00"),
                    LocalDate.of(2026, 7, 1), LocalDate.of(2041, 6, 30),
                    new BigDecimal("2.00"), new BigDecimal("54000.00"), new BigDecimal("8.00"),
                    List.of("701", "702", "703"), "按合同台账新建物业合同（每3年递增8%，原件待上传）"),
            new SeedPropertyContract(
                    "WYFW-(DI PARK)-20260701-004", "广东云山供应链科技有限公司",
                    "DI PARK数智云仓产业园首层B区", new BigDecimal("3600.00"),
                    LocalDate.of(2026, 8, 8), LocalDate.of(2041, 8, 7),
                    new BigDecimal("2.00"), new BigDecimal("14400.00"), new BigDecimal("8.00"),
                    List.of("102"), "按合同台账新建物业合同（每3年递增8%，原件待上传）"),
            new SeedPropertyContract(
                    "WYFW-(DI PARK)-20260713-002", "广州鑫晨供应链有限公司",
                    "DIPARK第五层储存区二及储存区三", new BigDecimal("9000.00"),
                    LocalDate.of(2026, 8, 1), LocalDate.of(2041, 6, 30),
                    new BigDecimal("2.00"), new BigDecimal("36000.00"), new BigDecimal("10.00"),
                    List.of("502", "503"), "按合同台账新建物业合同（每3年递增10%，原件待上传）"),
            new SeedPropertyContract(
                    "WYFW-(DI PARK)-20260701-003", "广州云帕供应链管理有限公司",
                    "DI PARK数智云仓产业园首层A区", new BigDecimal("3300.00"),
                    LocalDate.of(2026, 7, 1), LocalDate.of(2032, 6, 30),
                    new BigDecimal("2.00"), new BigDecimal("13200.00"), new BigDecimal("10.00"),
                    List.of("101"), "按合同台账新建物业合同（每3年递增10%，原件待上传）")
    );

    private static final Pattern ROOM_3DIGIT = Pattern.compile("(?<!\\d)([1-9]\\d{0,1}0[1-3])(?!\\d)");
    private static final Pattern PHONE_PATTERN = Pattern.compile("(?<!\\d)(1[3-9]\\d{9})(?!\\d)");
    private static final Pattern CONTACT_LABEL = Pattern.compile("(?:联系人|乙方联系人|授权代表|法定代表人)[：:\\s]*([\\u4e00-\\u9fa5]{2,5})");

    private final BizTenantMapper tenantMapper;
    private final ContractMapper contractMapper;
    private final ContractRoomMapper contractRoomMapper;
    private final RoomMapper roomMapper;
    private final ObjectMapper objectMapper;

    @Autowired(required = false)
    private ProjectMapper projectMapper;
    @Autowired(required = false)
    private JdbcTemplate jdbcTemplate;

    /** 服务启动完成后异步执行一次幂等同步，自动建好入驻企业租客信息并关联正式合同与房源 */
    @EventListener(ApplicationReadyEvent.class)
    public void scheduleStartupSync() {
        Thread worker = new Thread(() -> {
            try {
                Thread.sleep(5000L);
                Map<String, Object> summary = syncTenantsWithContracts(null);
                log.info("启动自动同步入驻企业与正式合同关联完成: {}", summary);
            } catch (Throwable t) {
                log.warn("启动同步入驻企业与合同关联异常（不影响业务启动）: {}", t.getMessage());
            }
        }, "tenant-contract-room-sync");
        worker.setDaemon(true);
        worker.start();
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> syncTenantsWithContracts(Long projectId) {
        Long targetProjectId = resolveTargetProjectId(projectId);

        // 1. 加载当前项目（或全库）的房源、租客、正式合同
        List<Room> rooms = roomMapper.selectList(new LambdaQueryWrapper<Room>()
                .eq(targetProjectId != null, Room::getProjectId, targetProjectId)
                .orderByAsc(Room::getRoomNo));
        if (rooms.isEmpty() && targetProjectId != null) {
            rooms = roomMapper.selectList(new LambdaQueryWrapper<Room>().orderByAsc(Room::getRoomNo));
        }
        Map<String, Room> roomByNo = new LinkedHashMap<>();
        Map<Long, Room> roomById = new LinkedHashMap<>();
        for (Room r : rooms) {
            if (r == null) continue;
            roomById.put(r.getId(), r);
            if (StringUtils.hasText(r.getRoomNo())) {
                roomByNo.put(r.getRoomNo().trim().toUpperCase(Locale.ROOT), r);
            }
        }

        List<BizTenant> tenants = new ArrayList<>(tenantMapper.selectList(new LambdaQueryWrapper<BizTenant>()
                .orderByAsc(BizTenant::getId)));
        List<Contract> contracts = contractMapper.selectList(new LambdaQueryWrapper<Contract>()
                .eq(targetProjectId != null, Contract::getProjectId, targetProjectId)
                .notIn(Contract::getStatus, List.of(9, 10))
                .orderByAsc(Contract::getId));
        if (contracts.isEmpty() && targetProjectId != null) {
            contracts = contractMapper.selectList(new LambdaQueryWrapper<Contract>()
                    .notIn(Contract::getStatus, List.of(9, 10))
                    .orderByAsc(Contract::getId));
        }

        int createdTenants = 0;
        int updatedTenants = 0;
        int fixedLeaseCategory = 0;
        int createdPropertyContracts = 0;
        int linkedContracts = 0;
        int linkedContractRooms = 0;

        // 1.5 纠偏历史正式合同分类：原有合同均为租赁合同（非独立 WYFW- 物业合同不得标成 PROPERTY），并清理被拼接进租赁编号的「 / WYFW-...」后缀
        Set<String> existingCodes = contracts.stream()
                .map(Contract::getCode).filter(StringUtils::hasText)
                .map(s -> s.trim().toUpperCase(Locale.ROOT))
                .collect(Collectors.toCollection(LinkedHashSet::new));
        for (Contract c : contracts) {
            String rawCode = c.getCode() == null ? "" : c.getCode().trim();
            boolean isStandaloneProperty = rawCode.toUpperCase(Locale.ROOT).startsWith("WYFW")
                    || PROPERTY_SEED_SOURCE.equals(c.getSource());
            boolean dirty = false;
            if (!isStandaloneProperty && "PROPERTY".equalsIgnoreCase(c.getContractCategory())) {
                c.setContractCategory("LEASE");
                dirty = true;
            }
            if (!isStandaloneProperty && rawCode.contains("/")) {
                String leasePart = rawCode.split("/")[0].trim();
                if (StringUtils.hasText(leasePart) && !leasePart.equals(rawCode)
                        && !existingCodes.contains(leasePart.toUpperCase(Locale.ROOT))) {
                    existingCodes.remove(rawCode.toUpperCase(Locale.ROOT));
                    c.setCode(leasePart);
                    existingCodes.add(leasePart.toUpperCase(Locale.ROOT));
                    dirty = true;
                }
            }
            if (dirty) {
                contractMapper.updateById(c);
                fixedLeaseCategory++;
            }
        }

        // 2. 按《园区入驻企业情况表》补全已有租客或新建缺失租客
        for (SeedCompany seed : PARK_ENTERPRISES) {
            BizTenant matched = findMatchingTenant(tenants, seed);
            if (matched == null) {
                BizTenant t = new BizTenant();
                t.setCode(nextTenantCode(tenants));
                t.setName(seed.fullName());
                t.setMoveInDate(seed.moveInDate());
                t.setTenantType(1);
                t.setProjectId(targetProjectId);
                t.setIndustry(seed.industry());
                t.setCreditCode(seed.creditCode());
                t.setRegAddress(seed.regAddress());
                t.setStatus(1);
                t.setContactsJson("[]");
                t.setRoomIdsJson("[]");
                tenantMapper.insert(t);
                tenants.add(t);
                createdTenants++;
            } else {
                boolean changed = false;
                if (!seed.fullName().equals(matched.getName())) {
                    matched.setName(seed.fullName());
                    changed = true;
                }
                if (!StringUtils.hasText(matched.getMoveInDate())) {
                    matched.setMoveInDate(seed.moveInDate());
                    changed = true;
                }
                if (!StringUtils.hasText(matched.getRegAddress())) {
                    matched.setRegAddress(seed.regAddress());
                    changed = true;
                }
                if (!StringUtils.hasText(matched.getCreditCode())) {
                    matched.setCreditCode(seed.creditCode());
                    changed = true;
                }
                if (!StringUtils.hasText(matched.getIndustry())) {
                    matched.setIndustry(seed.industry());
                    changed = true;
                }
                if (matched.getProjectId() == null && targetProjectId != null) {
                    matched.setProjectId(targetProjectId);
                    changed = true;
                }
                if (matched.getTenantType() == null) {
                    matched.setTenantType(1);
                    changed = true;
                }
                if (changed) {
                    tenantMapper.updateById(matched);
                    updatedTenants++;
                }
            }
        }

        Map<Long, BizTenant> tenantById = tenants.stream()
                .filter(t -> t.getId() != null)
                .collect(Collectors.toMap(BizTenant::getId, t -> t, (a, b) -> a, LinkedHashMap::new));

        // 2.5 按台账为 7 家租户补建缺失的 11 份正式物业管理服务合同（幂等按编号去重，绝不改动缴费模块数据）
        List<Contract> mutableContracts = new ArrayList<>(contracts);
        for (SeedPropertyContract spec : PARK_PROPERTY_CONTRACTS) {
            String codeKey = spec.code().trim().toUpperCase(Locale.ROOT);
            if (existingCodes.contains(codeKey)) continue;
            // 再做一次全库精确查重，避免不同项目或历史状态下重号
            Long dup = contractMapper.selectCount(new LambdaQueryWrapper<Contract>().eq(Contract::getCode, spec.code()));
            if (dup != null && dup > 0) {
                existingCodes.add(codeKey);
                continue;
            }
            BizTenant tenant = tenants.stream()
                    .filter(t -> namesOverlap(t.getName(), spec.tenantFullName()))
                    .findFirst().orElse(null);
            if (tenant == null) continue;

            Contract pc = new Contract();
            pc.setCode(spec.code());
            pc.setTenantRefId(tenant.getId());
            pc.setProjectId(tenant.getProjectId() != null ? tenant.getProjectId() : (targetProjectId != null ? targetProjectId : 1L));
            pc.setLessorName(PROPERTY_LESSOR);
            pc.setLeaseScope(spec.leaseScope());
            pc.setUsagePurpose("物业管理服务");
            pc.setContractType(1);
            pc.setContractCategory("PROPERTY");
            pc.setStatus(5);
            pc.setStartDate(spec.startDate());
            pc.setEndDate(spec.endDate());
            pc.setSignDate(spec.startDate());
            pc.setRentPrice(BigDecimal.ZERO);
            pc.setPropertyPrice(spec.propertyPrice());
            pc.setRentArea(spec.rentArea());
            pc.setDeposit(spec.deposit());
            pc.setChargeMode(1);
            pc.setPayCycle(1);
            pc.setFreeMonths(0);
            pc.setIncreaseRate(spec.increaseRate());
            pc.setSource(PROPERTY_SEED_SOURCE);
            pc.setRemark(spec.remark());
            contractMapper.insert(pc);
            existingCodes.add(codeKey);
            mutableContracts.add(pc);
            createdPropertyContracts++;

            // 直接关联明确房号到 biz_contract_room
            for (String rno : spec.roomNos()) {
                Room rm = roomByNo.get(rno.toUpperCase(Locale.ROOT));
                if (rm != null) {
                    ContractRoom cr = new ContractRoom();
                    cr.setContractId(pc.getId());
                    cr.setRoomId(rm.getId());
                    cr.setRentArea(rm.getRentArea() != null ? rm.getRentArea() : BigDecimal.ZERO);
                    cr.setRentPrice(spec.propertyPrice());
                    contractRoomMapper.insert(cr);
                    linkedContractRooms++;
                }
            }
        }
        contracts = mutableContracts;

        // 加载辅助台账中的区域文本（fin_receivable_register / eng_lease_contract）
        Map<Long, List<String>> recvUnitsByContractId = loadReceivableUnitsByContract();
        List<Map<String, Object>> leaseLedgerRows = loadLeaseLedgerRows();

        // 汇总每个租客应关联的全部房源ID
        Map<Long, LinkedHashSet<Long>> tenantRoomAccumulator = new LinkedHashMap<>();
        for (BizTenant t : tenants) {
            tenantRoomAccumulator.put(t.getId(), new LinkedHashSet<>(parseRoomIds(t.getRoomIdsJson())));
        }

        // 3. 遍历正式合同，完成 合同↔租客 及 合同↔房源 及 租客↔房源 精准关联
        for (Contract c : contracts) {
            BizTenant tenant = c.getTenantRefId() != null ? tenantById.get(c.getTenantRefId()) : null;
            if (tenant == null) {
                tenant = inferTenantForContract(c, tenants, leaseLedgerRows);
                if (tenant != null) {
                    c.setTenantRefId(tenant.getId());
                    contractMapper.updateById(c);
                    linkedContracts++;
                }
            }
            if (tenant == null) continue;

            // 收集本合同已有的 biz_contract_room 房源
            List<ContractRoom> existingCrs = contractRoomMapper.selectList(
                    new LambdaQueryWrapper<ContractRoom>().eq(ContractRoom::getContractId, c.getId()));
            Set<Long> existingCrRoomIds = existingCrs.stream()
                    .map(ContractRoom::getRoomId).filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));

            // 收集本合同的租赁区域描述文本
            List<String> scopeCandidates = new ArrayList<>();
            if (StringUtils.hasText(c.getLeaseScope())) scopeCandidates.add(c.getLeaseScope());
            if (recvUnitsByContractId.containsKey(c.getId())) {
                scopeCandidates.addAll(recvUnitsByContractId.get(c.getId()));
            }
            for (String u : matchLeaseLedgerUnits(tenant, c, leaseLedgerRows)) {
                scopeCandidates.add(u);
            }
            if (scopeCandidates.isEmpty() && StringUtils.hasText(c.getRenderedContent())) {
                scopeCandidates.add(c.getRenderedContent());
            }

            // 解析区域文本 -> 精确房号（1/2/3 ↔ A/B/C ↔ 防火分区一/二/三）
            Set<String> parsedRoomNos = new LinkedHashSet<>();
            for (String text : scopeCandidates) {
                parsedRoomNos.addAll(parseRoomNosFromScope(text));
            }
            // 若企业注册地址本身就在本园区（如茶塘路5号六楼自编号601房），在合同未写明区域时作为兜底
            if (parsedRoomNos.isEmpty() && existingCrRoomIds.isEmpty() && StringUtils.hasText(tenant.getRegAddress())
                    && tenant.getRegAddress().contains("茶塘路5号")) {
                parsedRoomNos.addAll(parseRoomNosFromScope(tenant.getRegAddress()));
            }

            LinkedHashSet<Long> resolvedRoomIds = new LinkedHashSet<>(existingCrRoomIds);
            for (String rno : parsedRoomNos) {
                Room rm = roomByNo.get(rno.toUpperCase(Locale.ROOT));
                if (rm != null) {
                    resolvedRoomIds.add(rm.getId());
                }
            }

            // 补建缺失的 biz_contract_room 记录
            for (Long rid : resolvedRoomIds) {
                if (!existingCrRoomIds.contains(rid)) {
                    Room rm = roomById.get(rid);
                    ContractRoom cr = new ContractRoom();
                    cr.setContractId(c.getId());
                    cr.setRoomId(rid);
                    cr.setRentArea(rm != null && rm.getRentArea() != null ? rm.getRentArea() : BigDecimal.ZERO);
                    cr.setRentPrice(c.getRentPrice() != null ? c.getRentPrice() : BigDecimal.ZERO);
                    contractRoomMapper.insert(cr);
                    existingCrRoomIds.add(rid);
                    linkedContractRooms++;
                }
            }

            // 回填合同 leaseScope（若为空）
            if (!StringUtils.hasText(c.getLeaseScope()) && !resolvedRoomIds.isEmpty()) {
                String scopeNames = resolvedRoomIds.stream()
                        .map(roomById::get).filter(Objects::nonNull)
                        .map(Room::getRoomNo).filter(StringUtils::hasText)
                        .collect(Collectors.joining("、"));
                if (StringUtils.hasText(scopeNames)) {
                    c.setLeaseScope(scopeNames);
                    contractMapper.updateById(c);
                }
            }

            // 合并房源到租客档案
            tenantRoomAccumulator.computeIfAbsent(tenant.getId(), k -> new LinkedHashSet<>()).addAll(resolvedRoomIds);

            // 若租客缺入驻时间，从合同起租日回填 YYYY.M
            boolean tenantDirty = false;
            if (!StringUtils.hasText(tenant.getMoveInDate()) && c.getStartDate() != null) {
                LocalDate sd = c.getStartDate();
                tenant.setMoveInDate(sd.getYear() + "." + sd.getMonthValue());
                tenantDirty = true;
            }
            if (tenant.getProjectId() == null && c.getProjectId() != null) {
                tenant.setProjectId(c.getProjectId());
                tenantDirty = true;
            }
            // 若租客缺联系方式，尝试从合同正文补充
            if (!StringUtils.hasText(tenant.getPhone()) && StringUtils.hasText(c.getRenderedContent())) {
                if (fillContactFromContractText(tenant, c.getRenderedContent())) {
                    tenantDirty = true;
                }
            }
            if (tenantDirty) {
                tenantMapper.updateById(tenant);
                updatedTenants++;
            }
        }

        // 4. 若某些种子企业合同还没关联到房源，但租金台账 eng_lease_contract 里有区域，直接从台账关联房源
        for (BizTenant tenant : tenants) {
            LinkedHashSet<Long> acc = tenantRoomAccumulator.computeIfAbsent(tenant.getId(), k -> new LinkedHashSet<>());
            if (acc.isEmpty()) {
                for (String u : matchLeaseLedgerUnits(tenant, null, leaseLedgerRows)) {
                    for (String rno : parseRoomNosFromScope(u)) {
                        Room rm = roomByNo.get(rno.toUpperCase(Locale.ROOT));
                        if (rm != null) acc.add(rm.getId());
                    }
                }
            }
            if (!acc.isEmpty()) {
                List<Long> sortedIds = acc.stream()
                        .sorted(Comparator.comparing(id -> {
                            Room rm = roomById.get(id);
                            return rm != null && rm.getRoomNo() != null ? rm.getRoomNo() : String.valueOf(id);
                        }))
                        .toList();
                String newJson = toJson(sortedIds);
                String newNames = sortedIds.stream()
                        .map(roomById::get).filter(Objects::nonNull)
                        .map(Room::getRoomNo).filter(StringUtils::hasText)
                        .collect(Collectors.joining("、"));
                if (!Objects.equals(newJson, tenant.getRoomIdsJson()) || !Objects.equals(newNames, tenant.getRoomNames())) {
                    tenant.setRoomIdsJson(newJson);
                    tenant.setRoomNames(newNames);
                    tenantMapper.updateById(tenant);
                    updatedTenants++;
                }
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("createdTenants", createdTenants);
        result.put("updatedTenants", updatedTenants);
        result.put("fixedLeaseCategory", fixedLeaseCategory);
        result.put("createdPropertyContracts", createdPropertyContracts);
        result.put("linkedContracts", linkedContracts);
        result.put("linkedContractRooms", linkedContractRooms);
        result.put("totalTenants", tenants.size());
        return result;
    }

    /**
     * 核心解析器：将园区各类租赁区域描述精准转换为标准 3 位房号（如 101、202、603）。
     * 严格遵循园区映射规范：
     * - A区 / 1区 / 防火分区一 / 一区 -> 尾号 01 (如 1层A区 -> 101)
     * - B区 / 2区 / 防火分区二 / 二区 -> 尾号 02 (如 1层B区 -> 102)
     * - C区 / 3区 / 防火分区三 / 三区 -> 尾号 03 (如 4层C区 -> 403)
     * - 支持区间：A~C / A-C / B~C / 防火分区一至三 / 整层 / 全层 / 2-3层A~C区 / 2、3层B区
     */
    public static Set<String> parseRoomNosFromScope(String rawScope) {
        Set<String> result = new LinkedHashSet<>();
        if (!StringUtils.hasText(rawScope)) return result;

        // 1. 先提取明确写的 3 位房号（如 101、601、自编号601房）
        Matcher m3 = ROOM_3DIGIT.matcher(rawScope);
        while (m3.find()) {
            result.add(m3.group(1));
        }

        // 2. 标准化中文数字与分隔符，分段解析「楼层 + 分区」
        String text = rawScope
                .replace("～", "~").replace("—", "-").replace("–", "-").replace("至", "~").replace("到", "~")
                .replace("（", "(").replace("）", ")")
                .replace("首层", "1层").replace("首楼", "1楼")
                .replace("及", "、")
                .replaceAll("防火分区", "分区")
                .replaceAll("储存区", "分区");

        // 按顿号、逗号、分号、换行、加号拆分为子片段
        String[] segments = text.split("[、,，;；+\\n\\r]+");
        List<Integer> carriedFloors = new ArrayList<>();
        for (String seg : segments) {
            String s = seg.trim();
            if (s.isEmpty()) continue;

            // 检查是否含楼层号（如 "1层"、"2~3层"、"六楼"、"1楼"）
            List<Integer> floors = extractFloors(s);
            if (!floors.isEmpty()) {
                carriedFloors = floors;
            }
            if (carriedFloors.isEmpty()) continue;

            List<Integer> zones = extractZones(s);
            if (!zones.isEmpty()) {
                for (int fl : carriedFloors) {
                    for (int zn : zones) {
                        result.add(fl + "0" + zn);
                    }
                }
            }
        }
        return result;
    }

    private static List<Integer> extractFloors(String seg) {
        List<Integer> floors = new ArrayList<>();
        // 把前缀楼层里的中文数字转阿拉伯数字（仅在「层/楼/F」之前）
        String norm = replaceChineseNumeralsBeforeUnit(seg);
        // 匹配范围，如 2~3层 / 2-4楼 / 2~3F
        Matcher rangeM = Pattern.compile("(?<!\\d)([1-9])\\s*[~-]\\s*([1-9])\\s*(?:层|楼|F)").matcher(norm);
        while (rangeM.find()) {
            int a = Integer.parseInt(rangeM.group(1));
            int b = Integer.parseInt(rangeM.group(2));
            for (int f = Math.min(a, b); f <= Math.max(a, b); f++) {
                if (!floors.contains(f)) floors.add(f);
            }
        }
        if (!floors.isEmpty()) return floors;

        // 匹配单楼层，如 1层 / 6楼 / 4F
        Matcher singleM = Pattern.compile("(?<!\\d)([1-9])\\s*(?:层|楼|F)").matcher(norm);
        while (singleM.find()) {
            int f = Integer.parseInt(singleM.group(1));
            if (!floors.contains(f)) floors.add(f);
        }
        return floors;
    }

    private static List<Integer> extractZones(String seg) {
        Set<Integer> zones = new LinkedHashSet<>();
        String upper = seg.toUpperCase(Locale.ROOT);

        // 整层 / 全层 -> 1, 2, 3
        if (upper.contains("整层") || upper.contains("全层") || upper.contains("整楼")) {
            return List.of(1, 2, 3);
        }

        // 字母区间：A~C / A-C / B~C / A~B
        Matcher alphaRange = Pattern.compile("([A-C])\\s*[~-]\\s*([A-C])\\s*区?").matcher(upper);
        while (alphaRange.find()) {
            int a = alphaRange.group(1).charAt(0) - 'A' + 1;
            int b = alphaRange.group(2).charAt(0) - 'A' + 1;
            for (int z = Math.min(a, b); z <= Math.max(a, b); z++) zones.add(z);
        }

        // 独立字母分区：A区 / B区 / C区 / A/B区（避免匹配 "A01" 这种门牌号里的 A）
        Matcher alphaSingle = Pattern.compile("(?<![A-Z0-9])([A-C])(?![0-9])\\s*区").matcher(upper);
        while (alphaSingle.find()) {
            zones.add(alphaSingle.group(1).charAt(0) - 'A' + 1);
        }
        // 也兼容 "5层A/B" 省略"区"的情况，但限定在层/楼之后紧跟 [A-C]
        Matcher alphaAfterFloor = Pattern.compile("(?:层|楼|F)\\s*([A-C])(?![A-Z0-9])").matcher(upper);
        while (alphaAfterFloor.find()) {
            zones.add(alphaAfterFloor.group(1).charAt(0) - 'A' + 1);
        }

        // 防火分区（已归一化为「分区」）：分区一~三 / 分区1-3 / 分区一 / 分区二 / 分区三
        Matcher fpRange = Pattern.compile("分区\\s*([一二三1-3])\\s*[~-]\\s*([一二三1-3])").matcher(seg);
        while (fpRange.find()) {
            int a = cnOrDigitZone(fpRange.group(1));
            int b = cnOrDigitZone(fpRange.group(2));
            if (a > 0 && b > 0) {
                for (int z = Math.min(a, b); z <= Math.max(a, b); z++) zones.add(z);
            }
        }
        Matcher fpSingle = Pattern.compile("分区\\s*([一二三1-3])").matcher(seg);
        while (fpSingle.find()) {
            int z = cnOrDigitZone(fpSingle.group(1));
            if (z > 0) zones.add(z);
        }

        // 数字区：1~3区 / 1区 / 2区 / 3区 / 一区 / 二区 / 三区（位于层/楼之后）
        Matcher numRange = Pattern.compile("(?:层|楼|F)[^0-9一二三]*([一二三1-3])\\s*[~-]\\s*([一二三1-3])\\s*区").matcher(seg);
        while (numRange.find()) {
            int a = cnOrDigitZone(numRange.group(1));
            int b = cnOrDigitZone(numRange.group(2));
            if (a > 0 && b > 0) {
                for (int z = Math.min(a, b); z <= Math.max(a, b); z++) zones.add(z);
            }
        }
        Matcher numSingle = Pattern.compile("(?:层|楼|F)[^A-Za-z0-9]*([一二三1-3])\\s*区").matcher(seg);
        while (numSingle.find()) {
            int z = cnOrDigitZone(numSingle.group(1));
            if (z > 0) zones.add(z);
        }

        return new ArrayList<>(zones);
    }

    private static String replaceChineseNumeralsBeforeUnit(String s) {
        return s.replace("一层", "1层").replace("一楼", "1楼")
                .replace("二层", "2层").replace("二楼", "2楼")
                .replace("三层", "3层").replace("三楼", "3楼")
                .replace("四层", "4层").replace("四楼", "4楼")
                .replace("五层", "5层").replace("五楼", "5楼")
                .replace("六层", "6层").replace("六楼", "6楼")
                .replace("七层", "7层").replace("七楼", "7楼")
                .replace("八层", "8层").replace("八楼", "8楼")
                .replace("九层", "9层").replace("九楼", "9楼");
    }

    private static int cnOrDigitZone(String s) {
        if ("1".equals(s) || "一".equals(s)) return 1;
        if ("2".equals(s) || "二".equals(s)) return 2;
        if ("3".equals(s) || "三".equals(s)) return 3;
        return 0;
    }

    private Long resolveTargetProjectId(Long projectId) {
        if (projectId != null) return projectId;
        if (projectMapper == null) return null;
        try {
            List<Project> projects = projectMapper.selectList(new LambdaQueryWrapper<Project>().orderByAsc(Project::getId));
            for (Project p : projects) {
                if (p.getName() != null && (p.getName().contains("DI PARK") || p.getName().contains("数智云仓"))) {
                    return p.getId();
                }
            }
            return projects.isEmpty() ? null : projects.get(0).getId();
        } catch (Exception e) {
            return null;
        }
    }

    private static BizTenant findMatchingTenant(List<BizTenant> tenants, SeedCompany seed) {
        for (BizTenant t : tenants) {
            if (StringUtils.hasText(t.getCreditCode()) && seed.creditCode().equalsIgnoreCase(t.getCreditCode().trim())) {
                return t;
            }
        }
        String normFull = normName(seed.fullName());
        for (BizTenant t : tenants) {
            if (normFull.equals(normName(t.getName()))) return t;
        }
        for (BizTenant t : tenants) {
            String tn = normName(t.getName());
            if (tn.isEmpty()) continue;
            for (String kw : seed.keywords()) {
                if (tn.contains(kw)) return t;
            }
        }
        return null;
    }

    private static BizTenant inferTenantForContract(Contract c, List<BizTenant> tenants, List<Map<String, Object>> leaseRows) {
        String hay = (c.getRemark() == null ? "" : c.getRemark()) + " "
                + (c.getRenderedContent() == null ? "" : c.getRenderedContent());
        if (StringUtils.hasText(hay)) {
            for (BizTenant t : tenants) {
                if (StringUtils.hasText(t.getName()) && hay.contains(t.getName().trim())) {
                    return t;
                }
                if (StringUtils.hasText(t.getCreditCode()) && hay.contains(t.getCreditCode().trim())) {
                    return t;
                }
            }
        }
        // 按面积/起租日匹配租金台账
        for (Map<String, Object> lr : leaseRows) {
            String tn = lr.get("tenant_name") == null ? "" : lr.get("tenant_name").toString().trim();
            if (!StringUtils.hasText(tn)) continue;
            BigDecimal area = lr.get("lease_area") instanceof BigDecimal bd ? bd : null;
            Object sd = lr.get("start_date");
            boolean areaHit = area != null && c.getRentArea() != null
                    && area.subtract(c.getRentArea()).abs().compareTo(new BigDecimal("1")) <= 0;
            boolean dateHit = sd != null && c.getStartDate() != null
                    && sd.toString().startsWith(c.getStartDate().toString());
            if (areaHit && dateHit) {
                for (BizTenant t : tenants) {
                    if (namesOverlap(t.getName(), tn)) return t;
                }
            }
        }
        return null;
    }

    private List<String> matchLeaseLedgerUnits(BizTenant tenant, Contract c, List<Map<String, Object>> leaseRows) {
        List<String> units = new ArrayList<>();
        if (tenant == null || !StringUtils.hasText(tenant.getName())) return units;
        for (Map<String, Object> lr : leaseRows) {
            String tn = lr.get("tenant_name") == null ? "" : lr.get("tenant_name").toString().trim();
            String unit = lr.get("unit_name") == null ? "" : lr.get("unit_name").toString().trim();
            if (!StringUtils.hasText(unit) || !namesOverlap(tenant.getName(), tn)) continue;
            if (c == null) {
                units.add(unit);
            } else {
                BigDecimal area = lr.get("lease_area") instanceof BigDecimal bd ? bd : null;
                Object sd = lr.get("start_date");
                boolean exact = (area != null && c.getRentArea() != null
                        && area.subtract(c.getRentArea()).abs().compareTo(new BigDecimal("2")) <= 0)
                        || (sd != null && c.getStartDate() != null && sd.toString().startsWith(c.getStartDate().toString()));
                if (exact) units.add(unit);
            }
        }
        if (units.isEmpty() && c != null) {
            // 若未按面积精确命中，退化为按租客名收集全部台账区域
            for (Map<String, Object> lr : leaseRows) {
                String tn = lr.get("tenant_name") == null ? "" : lr.get("tenant_name").toString().trim();
                String unit = lr.get("unit_name") == null ? "" : lr.get("unit_name").toString().trim();
                if (StringUtils.hasText(unit) && namesOverlap(tenant.getName(), tn)) {
                    units.add(unit);
                }
            }
        }
        return units;
    }

    private Map<Long, List<String>> loadReceivableUnitsByContract() {
        Map<Long, List<String>> map = new LinkedHashMap<>();
        if (jdbcTemplate == null) return map;
        try {
            for (Map<String, Object> row : jdbcTemplate.queryForList(
                    "SELECT contract_id, space_name_raw FROM fin_receivable_register WHERE deleted = 0 AND contract_id IS NOT NULL")) {
                if (row.get("contract_id") == null || row.get("space_name_raw") == null) continue;
                Long cid = ((Number) row.get("contract_id")).longValue();
                String unit = row.get("space_name_raw").toString().trim();
                if (!unit.isEmpty()) {
                    map.computeIfAbsent(cid, k -> new ArrayList<>()).add(unit);
                }
            }
        } catch (Exception ignored) {
        }
        return map;
    }

    private List<Map<String, Object>> loadLeaseLedgerRows() {
        if (jdbcTemplate == null) return List.of();
        try {
            return jdbcTemplate.queryForList(
                    "SELECT tenant_name, unit_name, lease_area, rent_unit_price, start_date FROM eng_lease_contract WHERE deleted = 0");
        } catch (Exception ignored) {
            return List.of();
        }
    }

    private boolean fillContactFromContractText(BizTenant tenant, String text) {
        Matcher pm = PHONE_PATTERN.matcher(text);
        String phone = pm.find() ? pm.group(1) : "";
        Matcher cm = CONTACT_LABEL.matcher(text);
        String name = cm.find() ? cm.group(1).trim() : "";
        if (!StringUtils.hasText(phone) && !StringUtils.hasText(name)) return false;
        tenant.setContact(name);
        tenant.setPhone(phone);
        Map<String, String> c = new LinkedHashMap<>();
        c.put("name", name);
        c.put("phone", phone);
        c.put("role", "合同联系人");
        tenant.setContactsJson(toJson(List.of(c)));
        return true;
    }

    private static boolean namesOverlap(String a, String b) {
        String na = normName(a);
        String nb = normName(b);
        if (na.isEmpty() || nb.isEmpty()) return false;
        if (na.equals(nb) || na.contains(nb) || nb.contains(na)) return true;
        // 去掉省市前缀和公司后缀后比对核心字号（至少 2 个字）
        String ca = coreCompanyToken(na);
        String cb = coreCompanyToken(nb);
        return ca.length() >= 2 && cb.length() >= 2 && (ca.contains(cb) || cb.contains(ca));
    }

    private static String normName(String s) {
        if (s == null) return "";
        return s.replace("（", "(").replace("）", ")").replaceAll("\\s+", "").trim();
    }

    private static String coreCompanyToken(String s) {
        return s.replaceAll("^(?:广东|广州|深圳|佛山|东莞|中国)", "")
                .replaceAll("(?:供应链管理|供应链科技|供应链|管理|科技|发展|服务|机电设备|数字服|有限|责任|公司|（广州）|\\(广州\\))+$", "")
                .replaceAll("(?:有限公司|有限责任公司|科技|管理|供应链)$", "")
                .trim();
    }

    private List<Long> parseRoomIds(String json) {
        if (!StringUtils.hasText(json)) return List.of();
        try {
            List<Long> arr = objectMapper.readValue(json, new TypeReference<>() {});
            return arr == null ? List.of() : arr.stream().filter(Objects::nonNull).toList();
        } catch (Exception e) {
            return List.of();
        }
    }

    private String nextTenantCode(List<BizTenant> existing) {
        int max = existing.size();
        for (BizTenant t : existing) {
            if (t.getCode() != null && t.getCode().startsWith("ZK-")) {
                try {
                    max = Math.max(max, Integer.parseInt(t.getCode().substring(3)));
                } catch (Exception ignored) {
                }
            }
        }
        return String.format("ZK-%03d", max + 1);
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return "[]";
        }
    }
}
