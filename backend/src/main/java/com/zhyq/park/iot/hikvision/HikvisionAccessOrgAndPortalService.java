package com.zhyq.park.iot.hikvision;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.iot.entity.*;
import com.zhyq.park.iot.hikvision.HikvisionAccessPermissionService.*;
import com.zhyq.park.iot.mapper.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 门禁梯控升级引擎：
 * 1. 组织管理（新建/同步组织、配置组织默认门禁+梯控楼层模板、按组织录人自动继承权限、一键同步组织全员）；
 * 2. 连续 N 天未打卡自动失效引擎（全局可配置天数 + 定时巡检 + 手动一键触发 + 失效后需在系统点击恢复）；
 * 3. 园区租户门禁自助账号管理 & 租户员工门禁录入/恢复/停权待审确认流。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HikvisionAccessOrgAndPortalService {

    private static final ZoneId CN_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter LOCAL_DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final HikvisionArtemisClient artemisClient;
    private final HikvisionAccessService accessService;
    private final HikvisionAccessPermissionService permissionService;
    private final IotAccessOrgMapper orgMapper;
    private final IotAccessGrantMapper grantMapper;
    private final IotAccessInactivityRuleMapper ruleMapper;
    private final IotAccessTenantAccountMapper tenantAccountMapper;
    private final IotAccessEnrollRequestMapper enrollRequestMapper;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbc;

    public record OrgSaveReq(
            Long id,
            String orgName,
            String hikOrgIndexCode,
            String parentHikOrgCode,
            Long tenantRefId,
            String tenantName,
            List<ResourceRef> doors,
            List<ResourceRef> floors,
            Integer defaultValidDays,
            Integer followContractEnd,
            String defaultWorkerType,
            Integer inactivityDaysOverride,
            String remark,
            boolean createInHikvision,
            boolean syncToMembers
    ) {}

    public record OrgEnrollReq(
            Long orgId,
            String existingPersonId,
            String personName,
            String phoneNo,
            String gender,
            String jobNo,
            String certificateNo,
            String cardNo,
            String faceDataBase64,
            String workerType,
            Integer inactivityExempt,
            String startTime,
            String endTime,
            String remark
    ) {}

    public record RuleSaveReq(
            Integer enabled,
            Integer inactiveDays,
            String applyScope
    ) {}

    public record TenantAccountSaveReq(
            Long id,
            Long tenantRefId,
            Long orgRefId,
            String username,
            String password,
            String contactName,
            String contactPhone,
            Integer status,
            String remark
    ) {}

    public record TenantEnrollSubmitReq(
            String requestType,
            String personId,
            String personName,
            String phoneNo,
            String gender,
            String jobNo,
            String certificateNo,
            String cardNo,
            String workerType,
            String faceDataBase64,
            String remark
    ) {}

    // =========================================================================
    // 1. 组织管理与按组织录人自动赋权
    // =========================================================================

    public List<Map<String, Object>> listManagedOrgs(String keyword) {
        List<IotAccessOrg> orgs = orgMapper.selectList(new LambdaQueryWrapper<IotAccessOrg>()
                .orderByAsc(IotAccessOrg::getId));
        // 首次打开页面若本地尚无组织且海康已配置，自动按海康已有组织树 1:1 对应过来并归队人员，避免另起一套组织
        if (orgs.isEmpty() && artemisClient.resolveConfig().configured()) {
            try {
                importHikOrgs();
                orgs = orgMapper.selectList(new LambdaQueryWrapper<IotAccessOrg>().orderByAsc(IotAccessOrg::getId));
            } catch (Exception e) {
                log.debug("首次自动对齐海康组织跳过: {}", e.getMessage());
            }
        }

        // 构建海康组织路径索引（优先用海康实时路径，缺失时按父子关系拼接）
        Map<String, String> hikPathByCode = new HashMap<>();
        Map<String, IotAccessOrg> orgByHikCode = new HashMap<>();
        for (IotAccessOrg o : orgs) {
            if (StringUtils.hasText(o.getHikOrgIndexCode())) {
                orgByHikCode.put(o.getHikOrgIndexCode().trim(), o);
            }
        }
        if (artemisClient.resolveConfig().configured()) {
            try {
                for (OrgItem item : permissionService.listOrgs()) {
                    if (StringUtils.hasText(item.orgIndexCode())) {
                        hikPathByCode.put(item.orgIndexCode().trim(), firstNonBlank(item.orgPathName(), item.orgName()));
                    }
                }
            } catch (Exception ignored) {
            }
        }

        // 同时按 org_ref_id 与海康 org_index_code 精确归属成员（按 personId 去重，确保海康存量人员不错乱）
        List<IotAccessGrant> allGrants = grantMapper.selectList(new LambdaQueryWrapper<>());
        Map<Long, Map<String, IotAccessGrant>> grantsByOrg = new HashMap<>();
        for (IotAccessGrant g : allGrants) {
            if (g.getOrgRefId() != null) {
                grantsByOrg.computeIfAbsent(g.getOrgRefId(), k -> new LinkedHashMap<>()).put(g.getPersonId(), g);
            }
            if (StringUtils.hasText(g.getOrgIndexCode())) {
                IotAccessOrg matched = orgByHikCode.get(g.getOrgIndexCode().trim());
                if (matched != null) {
                    grantsByOrg.computeIfAbsent(matched.getId(), k -> new LinkedHashMap<>()).put(g.getPersonId(), g);
                }
            }
        }

        String kw = StringUtils.hasText(keyword) ? keyword.trim().toLowerCase(Locale.ROOT) : "";
        List<Map<String, Object>> out = new ArrayList<>();
        for (IotAccessOrg o : orgs) {
            String hikCode = safe(o.getHikOrgIndexCode()).trim();
            String orgPathName = hikPathByCode.getOrDefault(hikCode, buildLocalOrgPath(o, orgByHikCode));
            if (!kw.isEmpty()) {
                String hay = (safe(o.getOrgName()) + " " + orgPathName + " " + safe(o.getTenantName()) + " "
                        + safe(o.getDoorNames()) + " " + safe(o.getFloorNames())).toLowerCase(Locale.ROOT);
                if (!hay.contains(kw)) continue;
            }
            Collection<IotAccessGrant> members = grantsByOrg.getOrDefault(o.getId(), Map.of()).values();
            long activeCount = members.stream().filter(g -> IotAccessGrant.ST_ACTIVE.equals(g.getStatus())).count();
            long autoExpiredCount = members.stream().filter(g -> IotAccessGrant.ST_AUTO_EXPIRED.equals(g.getStatus())).count();
            long frozenCount = members.stream().filter(g -> IotAccessGrant.ST_FROZEN.equals(g.getStatus())).count();
            List<ResourceRef> doors = permissionService.readResources(o.getDoorCodesJson());
            List<ResourceRef> floors = permissionService.readResources(o.getFloorCodesJson());

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", o.getId());
            m.put("orgName", o.getOrgName());
            m.put("orgPathName", orgPathName);
            m.put("hikOrgIndexCode", hikCode);
            m.put("parentHikOrgCode", safe(o.getParentHikOrgCode()));
            m.put("tenantRefId", o.getTenantRefId());
            m.put("tenantName", safe(o.getTenantName()));
            m.put("doors", doors);
            m.put("doorCount", doors.size());
            m.put("doorNames", safe(o.getDoorNames()));
            m.put("floors", floors);
            m.put("floorCount", floors.size());
            m.put("floorNames", safe(o.getFloorNames()));
            m.put("defaultValidDays", o.getDefaultValidDays() == null ? 365 : o.getDefaultValidDays());
            m.put("followContractEnd", Integer.valueOf(1).equals(o.getFollowContractEnd()) ? 1 : 0);
            m.put("defaultWorkerType", StringUtils.hasText(o.getDefaultWorkerType()) ? o.getDefaultWorkerType() : IotAccessGrant.WORKER_REGULAR);
            m.put("inactivityDaysOverride", o.getInactivityDaysOverride());
            m.put("status", o.getStatus() == null ? 1 : o.getStatus());
            m.put("remark", safe(o.getRemark()));
            m.put("memberTotal", members.size());
            m.put("activeCount", activeCount);
            m.put("autoExpiredCount", autoExpiredCount);
            m.put("frozenCount", frozenCount);
            out.add(m);
        }
        // 有人员的组织排前面，其次按海康组织路径排序，方便快速管理
        out.sort((a, b) -> {
            int ca = ((Number) a.get("memberTotal")).intValue();
            int cb = ((Number) b.get("memberTotal")).intValue();
            if (ca != cb) return Integer.compare(cb, ca);
            return safe(String.valueOf(a.get("orgPathName"))).compareTo(safe(String.valueOf(b.get("orgPathName"))));
        });
        return out;
    }

    private String buildLocalOrgPath(IotAccessOrg org, Map<String, IotAccessOrg> orgByHikCode) {
        LinkedList<String> parts = new LinkedList<>();
        Set<String> visited = new HashSet<>();
        IotAccessOrg cur = org;
        while (cur != null) {
            parts.addFirst(cur.getOrgName());
            String parent = safe(cur.getParentHikOrgCode()).trim();
            if (parent.isEmpty() || !visited.add(parent)) break;
            cur = orgByHikCode.get(parent);
        }
        return String.join(" / ", parts);
    }

    public String findHikOrgCodeByOrgId(Long orgId) {
        if (orgId == null) return null;
        IotAccessOrg o = orgMapper.selectById(orgId);
        return o == null ? null : trimOrNull(o.getHikOrgIndexCode());
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> saveManagedOrg(OrgSaveReq req) {
        if (req == null || !StringUtils.hasText(req.orgName())) {
            throw new BizException("请输入组织名称");
        }
        IotAccessOrg org = req.id() != null ? orgMapper.selectById(req.id()) : null;
        boolean isNew = (org == null);
        if (isNew) {
            org = new IotAccessOrg();
            org.setStatus(1);
        }
        String name = req.orgName().trim();
        org.setOrgName(name);

        String hikOrgCode = trimOrNull(req.hikOrgIndexCode());
        String parentCode = trimOrNull(req.parentHikOrgCode());
        String hikCreateNote = "";
        if (!StringUtils.hasText(hikOrgCode) && req.createInHikvision()) {
            try {
                String parent = parentCode;
                if (!StringUtils.hasText(parent)) {
                    List<OrgItem> hikOrgs = permissionService.listOrgs();
                    if (!hikOrgs.isEmpty()) parent = hikOrgs.get(0).orgIndexCode();
                }
                if (StringUtils.hasText(parent)) {
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("orgName", name);
                    body.put("parentIndexCode", parent);
                    JsonNode data = artemisClient.postArtemisData("/api/resource/v1/org/single/add", body);
                    String createdCode = data == null ? "" : (data.isTextual() ? data.asText() : text(data, "orgIndexCode"));
                    if (StringUtils.hasText(createdCode)) {
                        hikOrgCode = createdCode;
                        parentCode = parent;
                        hikCreateNote = "并已同步在海康平台创建组织";
                    }
                }
            } catch (Exception e) {
                log.warn("在海康平台新建组织失败（已降级仅本地建档）: {}", e.getMessage());
                hikCreateNote = "（本地已建档，海康新建组织提示：" + truncate(e.getMessage(), 120) + "）";
            }
        }
        org.setHikOrgIndexCode(hikOrgCode);
        org.setParentHikOrgCode(parentCode);
        org.setTenantRefId(req.tenantRefId());
        org.setTenantName(trimOrNull(req.tenantName()));

        List<ResourceRef> doors = req.doors() == null ? List.of() : req.doors().stream()
                .filter(d -> d != null && StringUtils.hasText(d.indexCode())).toList();
        List<ResourceRef> floors = req.floors() == null ? List.of() : req.floors().stream()
                .filter(f -> f != null && StringUtils.hasText(f.indexCode())).toList();
        org.setDoorCodesJson(permissionService.writeJson(doors));
        org.setDoorNames(HikvisionAccessPermissionService.summarizeResources(doors, false));
        org.setFloorCodesJson(permissionService.writeJson(floors));
        org.setFloorNames(HikvisionAccessPermissionService.summarizeResources(floors, true));
        org.setDefaultValidDays(req.defaultValidDays() != null && req.defaultValidDays() > 0 ? req.defaultValidDays() : 365);
        org.setFollowContractEnd(req.followContractEnd() != null ? (req.followContractEnd() == 1 ? 1 : 0) : 1);
        org.setDefaultWorkerType(IotAccessGrant.WORKER_TEMP.equalsIgnoreCase(safe(req.defaultWorkerType()))
                ? IotAccessGrant.WORKER_TEMP : IotAccessGrant.WORKER_REGULAR);
        org.setInactivityDaysOverride(req.inactivityDaysOverride() != null && req.inactivityDaysOverride() >= 0
                ? req.inactivityDaysOverride() : null);
        org.setRemark(trimOrNull(req.remark()));

        if (isNew) orgMapper.insert(org);
        else orgMapper.updateById(org);

        int syncedMembers = 0;
        if (req.syncToMembers() && (!doors.isEmpty() || !floors.isEmpty())) {
            Map<String, Object> syncRes = syncOrgPermissionsToMembers(org.getId());
            syncedMembers = ((Number) syncRes.getOrDefault("count", 0)).intValue();
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", org.getId());
        out.put("orgName", org.getOrgName());
        out.put("hikOrgIndexCode", safe(org.getHikOrgIndexCode()));
        out.put("syncedMembers", syncedMembers);
        out.put("message", (isNew ? "组织已创建" : "组织权限配置已保存")
                + hikCreateNote
                + (syncedMembers > 0 ? ("，已同步下发至 " + syncedMembers + " 名组织成员") : ""));
        return out;
    }

    /**
     * 按海康已有组织树 1:1 对齐本地门禁组织：
     * 1. 全量同步海康组织（新增/更新名称与父级编码）；
     * 2. 自动为尚未配权的组织从已有存量成员、海康组织路径（如二楼/六楼/物业）及入驻企业房源智能补齐默认门禁点、电梯楼层与关联企业；
     * 3. 自动将所有本地人员台账（iot_access_grant）按海康 org_index_code 精准归队到对应组织（回填 org_ref_id），确保人员与海康组织一一对应不乱套。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> importHikOrgs() {
        List<OrgItem> hikOrgs = permissionService.listOrgs();

        // 拉取园区门禁点、梯控楼层与入驻企业预设，用于智能识别每个海康组织的默认门禁/梯控权限
        List<ResourceRef> gateDoors = new ArrayList<>();
        List<ResourceRef> officeDoors = new ArrayList<>();
        try {
            HikvisionAccessService.DoorPageResult doorPage = accessService.listDoors(null, 1, 200);
            for (HikvisionAccessService.DoorItem d : doorPage.list()) {
                if (d.name() != null && d.name().matches(".*电梯\\s*\\d+.*")) continue;
                ResourceRef ref = new ResourceRef(d.indexCode(), d.name(), firstNonBlank(d.channelNo(), "1"), null, d.parentIndexCode(), null);
                if (d.name() != null && d.name().contains("物业")) officeDoors.add(ref);
                else gateDoors.add(ref);
            }
        } catch (Exception e) {
            log.debug("同步海康组织时读取门禁点降级跳过: {}", e.getMessage());
        }
        List<ResourceRef> allDoors = new ArrayList<>(gateDoors);
        allDoors.addAll(officeDoors);

        Map<Integer, List<ResourceRef>> floorRefsByNo = new TreeMap<>();
        try {
            HikvisionAccessService.ElevatorOverviewResult elev = accessService.listElevators(null);
            for (HikvisionAccessService.ElevatorControllerItem c : elev.list()) {
                for (HikvisionAccessService.FloorItem fl : c.floors()) {
                    Integer fno = fl.floorNo();
                    if (fno == null) continue;
                    floorRefsByNo.computeIfAbsent(fno, k -> new ArrayList<>()).add(new ResourceRef(
                            fl.indexCode(), fl.name(), firstNonBlank(fl.channelNo(), String.valueOf(fno)),
                            fno, c.indexCode(), c.name()));
                }
            }
        } catch (Exception e) {
            log.debug("同步海康组织时读取梯控楼层降级跳过: {}", e.getMessage());
        }
        List<Integer> allFloorNos = new ArrayList<>(floorRefsByNo.keySet());
        List<Map<String, Object>> tenantPresets = permissionService.listTenantPresets();

        // 读取已有本地组织与人员台账，用于精准复用与人员归队
        Map<String, IotAccessOrg> existingByHikCode = new HashMap<>();
        for (IotAccessOrg o : orgMapper.selectList(new LambdaQueryWrapper<>())) {
            if (StringUtils.hasText(o.getHikOrgIndexCode())) {
                existingByHikCode.put(o.getHikOrgIndexCode().trim(), o);
            }
        }
        List<IotAccessGrant> allGrants = grantMapper.selectList(new LambdaQueryWrapper<>());
        Map<String, IotAccessGrant> sampleGrantByHikOrg = new HashMap<>();
        for (IotAccessGrant g : allGrants) {
            if (StringUtils.hasText(g.getOrgIndexCode())) {
                sampleGrantByHikOrg.putIfAbsent(g.getOrgIndexCode().trim(), g);
            }
        }

        int created = 0;
        int updated = 0;
        for (OrgItem item : hikOrgs) {
            String code = item.orgIndexCode().trim();
            String orgPath = firstNonBlank(item.orgPathName(), item.orgName());
            IotAccessOrg o = existingByHikCode.get(code);
            boolean isNew = (o == null);
            if (isNew) {
                o = new IotAccessOrg();
                o.setHikOrgIndexCode(code);
                o.setDefaultValidDays(365);
                o.setFollowContractEnd(1);
                o.setDefaultWorkerType(IotAccessGrant.WORKER_REGULAR);
                o.setStatus(1);
            }
            o.setOrgName(item.orgName());
            o.setParentHikOrgCode(trimOrNull(item.parentOrgIndexCode()));

            // 若组织尚未关联入驻企业，按海康路径智能匹配
            Map<String, Object> matchedTenant = HikvisionAccessPermissionService.matchTenantPreset(orgPath, tenantPresets);
            if (o.getTenantRefId() == null && matchedTenant != null && matchedTenant.get("tenantId") != null) {
                o.setTenantRefId(((Number) matchedTenant.get("tenantId")).longValue());
                o.setTenantName(String.valueOf(matchedTenant.get("tenantName")));
            }

            // 若该组织尚未配置默认门禁/梯控权限，优先继承本组织已有存量成员的权限，其次按海康组织路径/企业房源自动推断
            boolean noDoors = !StringUtils.hasText(o.getDoorCodesJson()) || "[]".equals(o.getDoorCodesJson().trim());
            boolean noFloors = !StringUtils.hasText(o.getFloorCodesJson()) || "[]".equals(o.getFloorCodesJson().trim());
            IotAccessGrant sample = sampleGrantByHikOrg.get(code);
            if (noDoors) {
                if (sample != null && StringUtils.hasText(sample.getDoorCodesJson()) && !"[]".equals(sample.getDoorCodesJson().trim())) {
                    o.setDoorCodesJson(sample.getDoorCodesJson());
                    o.setDoorNames(sample.getDoorNames());
                } else {
                    boolean isProp = orgPath.contains("物业") || orgPath.contains("管理层");
                    List<ResourceRef> inferredDoors = isProp ? allDoors : gateDoors;
                    o.setDoorCodesJson(permissionService.writeJson(inferredDoors));
                    o.setDoorNames(HikvisionAccessPermissionService.summarizeResources(inferredDoors, false));
                }
            }
            if (noFloors) {
                if (sample != null && StringUtils.hasText(sample.getFloorCodesJson()) && !"[]".equals(sample.getFloorCodesJson().trim())) {
                    o.setFloorCodesJson(sample.getFloorCodesJson());
                    o.setFloorNames(sample.getFloorNames());
                } else {
                    List<Integer> floorNos = HikvisionAccessPermissionService.inferFloorsFromOrgPath(orgPath, allFloorNos);
                    if (floorNos.isEmpty() && matchedTenant != null && matchedTenant.get("recommendedFloors") instanceof List<?> rec && !rec.isEmpty()) {
                        floorNos = rec.stream().map(v -> ((Number) v).intValue()).distinct().sorted().toList();
                    }
                    List<ResourceRef> inferredFloors = new ArrayList<>();
                    for (Integer fno : floorNos) {
                        List<ResourceRef> refs = floorRefsByNo.get(fno);
                        if (refs != null) inferredFloors.addAll(refs);
                    }
                    o.setFloorCodesJson(permissionService.writeJson(inferredFloors));
                    o.setFloorNames(HikvisionAccessPermissionService.summarizeResources(inferredFloors, true));
                }
            }

            if (isNew) {
                orgMapper.insert(o);
                existingByHikCode.put(code, o);
                created++;
            } else {
                orgMapper.updateById(o);
                updated++;
            }
        }

        // 将全部存量人员按海康 org_index_code 自动归队到对应组织（回填 org_ref_id）
        int linkedMembers = 0;
        for (IotAccessGrant g : allGrants) {
            if (!StringUtils.hasText(g.getOrgIndexCode())) continue;
            IotAccessOrg org = existingByHikCode.get(g.getOrgIndexCode().trim());
            if (org != null && !Objects.equals(g.getOrgRefId(), org.getId())) {
                g.setOrgRefId(org.getId());
                grantMapper.updateById(g);
                linkedMembers++;
            }
        }

        return Map.of(
                "created", created,
                "updated", updated,
                "linkedMembers", linkedMembers,
                "total", hikOrgs.size(),
                "message", "已按海康组织 1:1 同步：共 " + hikOrgs.size() + " 个海康组织（新增 " + created + "，更新 " + updated + "），自动归队 " + linkedMembers + " 名人员"
        );
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteManagedOrg(Long id) {
        if (id == null) throw new BizException("缺少组织ID");
        Long activeAccounts = tenantAccountMapper.selectCount(new LambdaQueryWrapper<IotAccessTenantAccount>()
                .eq(IotAccessTenantAccount::getOrgRefId, id));
        if (activeAccounts != null && activeAccounts > 0) {
            throw new BizException("该组织已绑定租户自助账号，请先解除或停用对应租户账号后再删除");
        }
        orgMapper.deleteById(id);
    }

    /**
     * 按组织一键录入门禁：建档/关联海康人员 + 自动继承组织配置的全部门禁与梯控楼层权限 + 立即下发硬件设备。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> enrollPersonToOrg(OrgEnrollReq req) {
        if (req == null || req.orgId() == null) throw new BizException("请选择目标组织");
        IotAccessOrg org = orgMapper.selectById(req.orgId());
        if (org == null) throw new BizException("目标组织不存在");

        List<ResourceRef> doors = permissionService.readResources(org.getDoorCodesJson());
        List<ResourceRef> floors = permissionService.readResources(org.getFloorCodesJson());
        if (doors.isEmpty() && floors.isEmpty()) {
            throw new BizException("组织「" + org.getOrgName() + "」尚未配置门禁点或电梯楼层权限，请先点击「配置组织权限」");
        }

        String personId = trimOrNull(req.existingPersonId());
        String personName = trimOrNull(req.personName());
        String phoneNo = trimOrNull(req.phoneNo());
        String hikOrgCode = trimOrNull(org.getHikOrgIndexCode());

        String createNote = "";
        if (!StringUtils.hasText(personId)) {
            if (!StringUtils.hasText(personName)) {
                throw new BizException("请输入人员姓名");
            }
            Map<String, Object> created = permissionService.createPerson(new CreatePersonReq(
                    personName,
                    hikOrgCode,
                    StringUtils.hasText(req.gender()) ? req.gender() : "1",
                    phoneNo,
                    trimOrNull(req.jobNo()),
                    trimOrNull(req.certificateNo()),
                    req.faceDataBase64(),
                    trimOrNull(req.cardNo())
            ));
            personId = String.valueOf(created.get("personId"));
            hikOrgCode = String.valueOf(created.getOrDefault("orgIndexCode", safe(hikOrgCode)));
            createNote = String.valueOf(created.getOrDefault("faceNote", ""));
        } else {
            if (StringUtils.hasText(req.faceDataBase64())) {
                try {
                    permissionService.uploadFace(new FaceUploadReq(personId, personName, req.faceDataBase64()));
                } catch (Exception e) {
                    log.warn("为已有人员补充人脸失败: {}", e.getMessage());
                }
            }
            if (StringUtils.hasText(req.cardNo())) {
                try {
                    permissionService.bindCard(new CardBindReq(personId, personName, hikOrgCode, req.cardNo().trim(), null, null));
                } catch (Exception e) {
                    log.warn("为已有人员绑卡失败: {}", e.getMessage());
                }
            }
        }

        LocalDateTime startDt = parseOrDefault(req.startTime(), LocalDate.now().atStartOfDay());
        LocalDateTime endDt = resolveOrgEndTime(org, req.endTime());
        if (!endDt.isAfter(startDt)) {
            endDt = startDt.plusDays(org.getDefaultValidDays() != null && org.getDefaultValidDays() > 0 ? org.getDefaultValidDays() : 365);
        }

        String workerType = StringUtils.hasText(req.workerType()) ? req.workerType() : org.getDefaultWorkerType();
        GrantReq grantReq = new GrantReq(
                List.of(new PersonBrief(personId, firstNonBlank(personName, personId), safe(phoneNo), safe(hikOrgCode), org.getOrgName())),
                org.getTenantRefId(),
                org.getTenantName(),
                doors,
                floors,
                startDt.format(LOCAL_DT),
                endDt.format(LOCAL_DT),
                StringUtils.hasText(req.remark()) ? req.remark() : ("按组织「" + org.getOrgName() + "」录入自动赋权"),
                true
        );
        Map<String, Object> grantOut = permissionService.grantPermissionsWithMeta(
                grantReq, org.getId(), workerType, req.inactivityExempt());

        Map<String, Object> out = new LinkedHashMap<>(grantOut);
        out.put("personId", personId);
        out.put("orgId", org.getId());
        out.put("orgName", org.getOrgName());
        out.put("createNote", createNote);
        out.put("message", "已录入「" + firstNonBlank(personName, personId) + "」到组织「" + org.getOrgName()
                + "」并自动赋予 " + doors.size() + " 个门禁 + " + floors.size() + " 个梯控通道。"
                + grantOut.getOrDefault("message", ""));
        return out;
    }

    /** 将组织最新配置的门禁与梯控权限批量同步下发至该组织全部生效中的人员 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> syncOrgPermissionsToMembers(Long orgId) {
        if (orgId == null) throw new BizException("缺少组织ID");
        IotAccessOrg org = orgMapper.selectById(orgId);
        if (org == null) throw new BizException("组织不存在");
        List<ResourceRef> doors = permissionService.readResources(org.getDoorCodesJson());
        List<ResourceRef> floors = permissionService.readResources(org.getFloorCodesJson());
        if (doors.isEmpty() && floors.isEmpty()) {
            throw new BizException("组织尚未配置门禁点或梯控楼层，无法同步");
        }
        List<IotAccessGrant> members = grantMapper.selectList(new LambdaQueryWrapper<IotAccessGrant>()
                .eq(IotAccessGrant::getStatus, IotAccessGrant.ST_ACTIVE)
                .and(w -> {
                    w.eq(IotAccessGrant::getOrgRefId, orgId);
                    if (StringUtils.hasText(org.getHikOrgIndexCode())) {
                        w.or().eq(IotAccessGrant::getOrgIndexCode, org.getHikOrgIndexCode().trim());
                    }
                }));
        if (members.isEmpty()) {
            return Map.of("count", 0, "message", "该组织当前没有生效中的成员");
        }

        List<PersonBrief> briefs = members.stream()
                .map(m -> new PersonBrief(m.getPersonId(), m.getPersonName(), m.getPhoneNo(),
                        firstNonBlank(org.getHikOrgIndexCode(), m.getOrgIndexCode()), org.getOrgName()))
                .toList();
        LocalDateTime startDt = LocalDate.now().atStartOfDay();
        LocalDateTime endDt = resolveOrgEndTime(org, null);
        Map<String, Object> res = permissionService.grantPermissionsWithMeta(new GrantReq(
                briefs,
                org.getTenantRefId(),
                org.getTenantName(),
                doors,
                floors,
                startDt.format(LOCAL_DT),
                endDt.format(LOCAL_DT),
                "同步组织「" + org.getOrgName() + "」最新权限模板",
                true
        ), org.getId(), null, null);
        return Map.of(
                "count", members.size(),
                "syncStatus", res.getOrDefault("syncStatus", ""),
                "message", "已将组织权限同步至 " + members.size() + " 名成员。" + res.getOrDefault("message", "")
        );
    }

    // =========================================================================
    // 2. 连续 N 天未打卡自动失效引擎（定时巡检 + 手动触发）
    // =========================================================================

    public IotAccessInactivityRule getInactivityRule() {
        IotAccessInactivityRule rule = ruleMapper.selectById(1L);
        if (rule == null) {
            rule = new IotAccessInactivityRule();
            rule.setId(1L);
            rule.setEnabled(0);
            rule.setInactiveDays(7);
            rule.setApplyScope(IotAccessInactivityRule.SCOPE_TEMP_ONLY);
            try {
                ruleMapper.insert(rule);
            } catch (Exception ignored) {
            }
        }
        return rule;
    }

    @Transactional(rollbackFor = Exception.class)
    public IotAccessInactivityRule saveInactivityRule(RuleSaveReq req) {
        if (req == null) throw new BizException("参数不能为空");
        int days = req.inactiveDays() == null ? 7 : req.inactiveDays();
        if (days < 1 || days > 365) {
            throw new BizException("未打卡自动失效天数需在 1 ~ 365 天之间");
        }
        String scope = IotAccessInactivityRule.SCOPE_TEMP_ONLY.equalsIgnoreCase(safe(req.applyScope()))
                ? IotAccessInactivityRule.SCOPE_TEMP_ONLY : IotAccessInactivityRule.SCOPE_ALL;
        IotAccessInactivityRule rule = getInactivityRule();
        rule.setEnabled(Integer.valueOf(0).equals(req.enabled()) ? 0 : 1);
        rule.setInactiveDays(days);
        rule.setApplyScope(scope);
        ruleMapper.updateById(rule);
        return rule;
    }

    /** 每日凌晨 02:15 自动巡检连续未打卡人员并失效其门禁/梯控权限（默认关闭，需管理员确认规则后开启） */
    @Scheduled(cron = "0 15 2 * * ?")
    public void scheduledInactivityScan() {
        try {
            IotAccessInactivityRule rule = getInactivityRule();
            if (!Integer.valueOf(1).equals(rule.getEnabled())) return;
            Map<String, Object> result = scanAndExpireInactiveGrants(false);
            log.info("门禁梯控未打卡自动失效定时巡检完成: {}", result);
        } catch (Exception e) {
            log.warn("门禁梯控未打卡自动失效定时巡检异常: {}", e.getMessage());
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> scanAndExpireInactiveGrants(boolean manualTrigger) {
        IotAccessInactivityRule rule = getInactivityRule();
        if (!manualTrigger && !Integer.valueOf(1).equals(rule.getEnabled())) {
            return Map.of("scannedCount", 0, "expiredCount", 0, "message", "未打卡自动失效规则当前已关闭");
        }
        HikvisionArtemisClient.ResolvedConfig cfg = artemisClient.resolveConfig();
        if (!cfg.configured()) {
            return Map.of("scannedCount", 0, "expiredCount", 0, "message", "未接入海康平台，跳过未打卡自动失效巡检");
        }

        int globalDays = rule.getInactiveDays() != null && rule.getInactiveDays() > 0 ? rule.getInactiveDays() : 7;
        String scope = StringUtils.hasText(rule.getApplyScope()) ? rule.getApplyScope() : IotAccessInactivityRule.SCOPE_TEMP_ONLY;

        List<IotAccessGrant> activeGrants = grantMapper.selectList(new LambdaQueryWrapper<IotAccessGrant>()
                .eq(IotAccessGrant::getStatus, IotAccessGrant.ST_ACTIVE));
        Map<Long, IotAccessOrg> orgMap = new HashMap<>();
        for (IotAccessOrg o : orgMapper.selectList(new LambdaQueryWrapper<>())) {
            orgMap.put(o.getId(), o);
        }

        // 第 1 步：分页拉取海康近期全量打卡事件（最多 60 页 × 500 = 30,000 条），刷新每个人的 lastPassTime
        int maxLookbackDays = globalDays;
        for (IotAccessOrg o : orgMap.values()) {
            if (o.getInactivityDaysOverride() != null && o.getInactivityDaysOverride() > maxLookbackDays) {
                maxLookbackDays = Math.min(o.getInactivityDaysOverride(), 60);
            }
        }
        BulkEventScanResult bulkScan = fetchLatestPassTimeFromHikvision(maxLookbackDays);
        if (!bulkScan.succeeded()) {
            String errSummary = "海康通行记录拉取失败，本次巡检已安全中止，未停用任何人员权限：" + bulkScan.errorMessage();
            rule.setLastScanTime(LocalDateTime.now(CN_ZONE));
            rule.setLastScanSummary(truncate(errSummary, 480));
            ruleMapper.updateById(rule);
            return Map.of("scannedCount", activeGrants.size(), "refreshedPassCount", 0, "expiredCount", 0, "message", errSummary);
        }

        int refreshedPassCount = 0;
        LocalDateTime now = LocalDateTime.now(CN_ZONE);

        // 第 2 步：先筛选候选失效人员，并对每位候选人向海康做【逐人精准复核】——绝不因批量翻页截断而误停有打卡的员工！
        record ExpireCandidate(IotAccessGrant grant, int thresholdDays) {}
        List<ExpireCandidate> confirmedCandidates = new ArrayList<>();

        for (IotAccessGrant g : activeGrants) {
            LocalDateTime hikPass = bulkScan.latestByPersonId().get(g.getPersonId());
            if (hikPass == null && StringUtils.hasText(g.getPersonName())) {
                hikPass = bulkScan.latestByPersonName().get(g.getPersonName().trim());
            }
            if (hikPass != null && (g.getLastPassTime() == null || hikPass.isAfter(g.getLastPassTime()))) {
                g.setLastPassTime(hikPass);
                grantMapper.updateById(g);
                refreshedPassCount++;
            }

            if (Integer.valueOf(1).equals(g.getInactivityExempt())) {
                continue;
            }
            IotAccessOrg org = g.getOrgRefId() == null ? null : orgMap.get(g.getOrgRefId());
            Integer orgOverride = org == null ? null : org.getInactivityDaysOverride();
            if (Integer.valueOf(0).equals(orgOverride)) {
                continue;
            }
            int thresholdDays;
            if (orgOverride != null && orgOverride > 0) {
                thresholdDays = orgOverride;
            } else {
                if (IotAccessInactivityRule.SCOPE_TEMP_ONLY.equals(scope)
                        && !IotAccessGrant.WORKER_TEMP.equalsIgnoreCase(safe(g.getWorkerType()))) {
                    continue;
                }
                thresholdDays = globalDays;
            }

            // 重要：绝不使用历史卡起始日 startTime(可能是2024年)，只用真实 lastPassTime 或入库建档时间 createTime 作为基准
            LocalDateTime baseline = g.getLastPassTime();
            if (baseline == null) baseline = g.getCreateTime();
            if (baseline == null || !baseline.isBefore(now.minusDays(thresholdDays))) {
                continue;
            }

            // 逐人向海康精确复核近 thresholdDays 天内是否有任何打卡记录（失败或有记录一律不失效！）
            PersonEventCheck check = verifyPersonRecentPassInHikvision(g.getPersonId(), g.getPersonName(), thresholdDays, now);
            if (!check.verified()) {
                continue; // 接口异常时安全跳过，宁可不停也绝不误停
            }
            if (check.latestEventTime() != null) {
                if (g.getLastPassTime() == null || check.latestEventTime().isAfter(g.getLastPassTime())) {
                    g.setLastPassTime(check.latestEventTime());
                    grantMapper.updateById(g);
                    refreshedPassCount++;
                }
                continue;
            }
            confirmedCandidates.add(new ExpireCandidate(g, thresholdDays));
        }

        // 第 3 步：定时任务安全熔断保护（单次自动巡检若超过在权人数的 30% 且 >20 人，自动熔断拦截防止全园误停）
        int circuitBreakerLimit = Math.max(20, (int) Math.ceil(activeGrants.size() * 0.30));
        if (!manualTrigger && confirmedCandidates.size() > circuitBreakerLimit) {
            String warnMsg = "安全熔断：待自动失效人数(" + confirmedCandidates.size() + "人)超过单次阈值(" + circuitBreakerLimit
                    + "人)，本次定时巡检已拦截未执行停权，请在页面核对规则与打卡记录";
            rule.setLastScanTime(now);
            rule.setLastScanSummary(truncate(warnMsg, 480));
            ruleMapper.updateById(rule);
            return Map.of("scannedCount", activeGrants.size(), "refreshedPassCount", refreshedPassCount, "expiredCount", 0, "message", warnMsg);
        }

        List<String> expiredNames = new ArrayList<>();
        for (ExpireCandidate c : confirmedCandidates) {
            permissionService.autoExpireInactiveGrant(c.grant(), c.thresholdDays());
            expiredNames.add(c.grant().getPersonName());
        }

        String summary = "已巡检 " + activeGrants.size() + " 名在权人员，刷新 " + refreshedPassCount
                + " 人打卡记录，逐人复核确认自动失效 " + expiredNames.size() + " 人"
                + (expiredNames.isEmpty() ? "" : ("：" + String.join("、", expiredNames.stream().limit(10).toList())));
        rule.setLastScanTime(now);
        rule.setLastScanSummary(truncate(summary, 480));
        ruleMapper.updateById(rule);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("scannedCount", activeGrants.size());
        out.put("refreshedPassCount", refreshedPassCount);
        out.put("expiredCount", expiredNames.size());
        out.put("expiredNames", expiredNames);
        out.put("lastScanTime", now.format(LOCAL_DT));
        out.put("message", summary);
        return out;
    }

    private record BulkEventScanResult(
            boolean succeeded,
            String errorMessage,
            Map<String, LocalDateTime> latestByPersonId,
            Map<String, LocalDateTime> latestByPersonName
    ) {}

    private BulkEventScanResult fetchLatestPassTimeFromHikvision(int lookbackDays) {
        Map<String, LocalDateTime> byId = new HashMap<>();
        Map<String, LocalDateTime> byName = new HashMap<>();
        try {
            LocalDateTime end = LocalDateTime.now(CN_ZONE);
            LocalDateTime start = end.minusDays(Math.max(1, Math.min(lookbackDays + 1, 60)));
            String startStr = start.format(LOCAL_DT);
            String endStr = end.format(LOCAL_DT);
            for (int page = 1; page <= 60; page++) {
                HikvisionAccessService.DoorEventPageResult res = accessService.searchDoorEvents(null, null, null, startStr, endStr, page, 500);
                List<HikvisionAccessService.DoorEventItem> items = res == null ? List.of() : res.list();
                if (items == null || items.isEmpty()) break;
                for (HikvisionAccessService.DoorEventItem ev : items) {
                    LocalDateTime evtTime = parseHikEventTime(ev.eventTime());
                    if (evtTime == null) continue;
                    if (StringUtils.hasText(ev.personId())) {
                        byId.merge(ev.personId().trim(), evtTime, (a, b) -> b.isAfter(a) ? b : a);
                    }
                    if (StringUtils.hasText(ev.personName())) {
                        byName.merge(ev.personName().trim(), evtTime, (a, b) -> b.isAfter(a) ? b : a);
                    }
                }
                long total = res == null ? 0L : res.total();
                if ((long) page * 500 >= total || items.size() < 500) break;
            }
            return new BulkEventScanResult(true, "", byId, byName);
        } catch (Exception e) {
            log.warn("未打卡巡检批量拉取海康通行事件失败: {}", e.getMessage());
            return new BulkEventScanResult(false, truncate(e.getMessage(), 120), byId, byName);
        }
    }

    private record PersonEventCheck(boolean verified, LocalDateTime latestEventTime) {}

    private PersonEventCheck verifyPersonRecentPassInHikvision(String personId, String personName, int thresholdDays, LocalDateTime now) {
        try {
            String startStr = now.minusDays(thresholdDays).format(LOCAL_DT);
            String endStr = now.format(LOCAL_DT);
            LocalDateTime latest = null;
            if (StringUtils.hasText(personId)) {
                HikvisionAccessService.DoorEventPageResult byIdRes = accessService.searchDoorEvents(
                        null, null, List.of(personId.trim()), startStr, endStr, 1, 10);
                if (byIdRes != null && byIdRes.list() != null) {
                    for (HikvisionAccessService.DoorEventItem ev : byIdRes.list()) {
                        LocalDateTime t = parseHikEventTime(ev.eventTime());
                        if (t != null && (latest == null || t.isAfter(latest))) latest = t;
                    }
                }
                if (latest == null && byIdRes != null && byIdRes.total() > 0) {
                    latest = now;
                }
            }
            if (latest == null && StringUtils.hasText(personName)) {
                HikvisionAccessService.DoorEventPageResult byNameRes = accessService.searchDoorEvents(
                        null, personName.trim(), null, startStr, endStr, 1, 20);
                if (byNameRes != null && byNameRes.list() != null) {
                    for (HikvisionAccessService.DoorEventItem ev : byNameRes.list()) {
                        // 若事件带 personId 且与目标一致，或事件缺 personId 但姓名完全匹配，均视为有打卡
                        boolean idMatch = StringUtils.hasText(ev.personId()) && ev.personId().trim().equals(personId);
                        boolean nameExactMatch = !StringUtils.hasText(ev.personId())
                                && personName.trim().equals(safe(ev.personName()).trim());
                        if (idMatch || nameExactMatch) {
                            LocalDateTime t = parseHikEventTime(ev.eventTime());
                            if (t != null && (latest == null || t.isAfter(latest))) latest = t;
                        }
                    }
                }
            }
            return new PersonEventCheck(true, latest);
        } catch (Exception e) {
            log.warn("逐人复核海康打卡记录失败 personId={} personName={}: {}", personId, personName, e.getMessage());
            return new PersonEventCheck(false, null);
        }
    }

    // =========================================================================
    // 3. 租户门禁自助账号管理 & 待审核队列（后台管理侧）
    // =========================================================================

    public List<Map<String, Object>> listTenantAccounts() {
        List<IotAccessTenantAccount> list = tenantAccountMapper.selectList(
                new LambdaQueryWrapper<IotAccessTenantAccount>().orderByDesc(IotAccessTenantAccount::getId));
        Map<Long, IotAccessOrg> orgMap = new HashMap<>();
        for (IotAccessOrg o : orgMapper.selectList(new LambdaQueryWrapper<>())) {
            orgMap.put(o.getId(), o);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (IotAccessTenantAccount a : list) {
            IotAccessOrg org = orgMap.get(a.getOrgRefId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", a.getId());
            m.put("tenantRefId", a.getTenantRefId());
            m.put("tenantName", a.getTenantName());
            m.put("orgRefId", a.getOrgRefId());
            m.put("orgName", org != null ? org.getOrgName() : "未关联组织");
            m.put("orgDoorNames", org != null ? safe(org.getDoorNames()) : "");
            m.put("orgFloorNames", org != null ? safe(org.getFloorNames()) : "");
            m.put("username", a.getUsername());
            m.put("contactName", safe(a.getContactName()));
            m.put("contactPhone", safe(a.getContactPhone()));
            m.put("status", a.getStatus());
            m.put("lastLoginTime", a.getLastLoginTime() != null ? a.getLastLoginTime().format(LOCAL_DT) : "");
            m.put("remark", safe(a.getRemark()));
            out.add(m);
        }
        return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> saveTenantAccount(TenantAccountSaveReq req) {
        if (req == null || req.tenantRefId() == null) throw new BizException("请选择园区入驻企业");
        if (!StringUtils.hasText(req.username())) throw new BizException("请设置租户登录账号");
        String username = req.username().trim();
        if (username.length() < 3 || username.length() > 40) {
            throw new BizException("登录账号长度需在 3 ~ 40 个字符之间");
        }

        IotAccessTenantAccount existingByUser = tenantAccountMapper.selectOne(
                new LambdaQueryWrapper<IotAccessTenantAccount>().eq(IotAccessTenantAccount::getUsername, username).last("LIMIT 1"));
        if (existingByUser != null && !Objects.equals(existingByUser.getId(), req.id())) {
            throw new BizException("登录账号「" + username + "」已被占用，请更换");
        }

        String tenantName = resolveTenantName(req.tenantRefId());
        Long orgRefId = req.orgRefId();
        if (orgRefId == null) {
            // 若管理员未手动指定组织，自动查找或创建该企业的专属门禁组织
            IotAccessOrg org = orgMapper.selectOne(new LambdaQueryWrapper<IotAccessOrg>()
                    .eq(IotAccessOrg::getTenantRefId, req.tenantRefId()).last("LIMIT 1"));
            if (org == null) {
                org = new IotAccessOrg();
                org.setOrgName(tenantName);
                org.setTenantRefId(req.tenantRefId());
                org.setTenantName(tenantName);
                org.setDoorCodesJson("[]");
                org.setFloorCodesJson("[]");
                org.setDefaultValidDays(365);
                org.setFollowContractEnd(1);
                org.setDefaultWorkerType(IotAccessGrant.WORKER_REGULAR);
                org.setStatus(1);
                orgMapper.insert(org);
            }
            orgRefId = org.getId();
        } else {
            IotAccessOrg org = orgMapper.selectById(orgRefId);
            if (org == null) throw new BizException("所选门禁组织不存在");
        }

        IotAccessTenantAccount acct = req.id() != null ? tenantAccountMapper.selectById(req.id()) : null;
        boolean isNew = (acct == null);
        if (isNew) {
            if (!StringUtils.hasText(req.password()) || req.password().trim().length() < 6) {
                throw new BizException("请设置至少 6 位初始密码");
            }
            acct = new IotAccessTenantAccount();
            acct.setStatus(1);
        }
        acct.setTenantRefId(req.tenantRefId());
        acct.setTenantName(tenantName);
        acct.setOrgRefId(orgRefId);
        acct.setUsername(username);
        if (StringUtils.hasText(req.password())) {
            if (req.password().trim().length() < 6) throw new BizException("密码长度至少 6 位");
            acct.setPasswordHash(passwordEncoder.encode(req.password().trim()));
        }
        acct.setContactName(trimOrNull(req.contactName()));
        acct.setContactPhone(trimOrNull(req.contactPhone()));
        if (req.status() != null) {
            acct.setStatus(req.status() == 0 ? 0 : 1);
        }
        acct.setRemark(trimOrNull(req.remark()));

        if (isNew) tenantAccountMapper.insert(acct);
        else tenantAccountMapper.updateById(acct);

        return Map.of(
                "id", acct.getId(),
                "username", acct.getUsername(),
                "orgRefId", acct.getOrgRefId(),
                "message", isNew ? ("已为「" + tenantName + "」开通门禁自助账号：" + username) : "租户账号已更新"
        );
    }

    @Transactional(rollbackFor = Exception.class)
    public void toggleTenantAccountStatus(Long id, int status) {
        IotAccessTenantAccount acct = tenantAccountMapper.selectById(id);
        if (acct == null) throw new BizException("租户账号不存在");
        acct.setStatus(status == 0 ? 0 : 1);
        tenantAccountMapper.updateById(acct);
    }

    public List<Map<String, Object>> listEnrollRequests(String status, Long tenantRefId) {
        LambdaQueryWrapper<IotAccessEnrollRequest> qw = new LambdaQueryWrapper<IotAccessEnrollRequest>()
                .eq(StringUtils.hasText(status) && !"ALL".equalsIgnoreCase(status), IotAccessEnrollRequest::getStatus, status)
                .eq(tenantRefId != null, IotAccessEnrollRequest::getTenantRefId, tenantRefId)
                .orderByDesc(IotAccessEnrollRequest::getId);
        return enrollRequestMapper.selectList(qw).stream().map(this::toEnrollRequestView).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> approveEnrollRequest(Long requestId, String reviewRemark) {
        IotAccessEnrollRequest r = enrollRequestMapper.selectById(requestId);
        if (r == null) throw new BizException("申请单不存在");
        if (!IotAccessEnrollRequest.ST_PENDING.equals(r.getStatus())) {
            throw new BizException("该申请单已处理，无需重复审核");
        }

        Map<String, Object> execRes;
        String type = safe(r.getRequestType());
        if (IotAccessEnrollRequest.TYPE_RESTORE.equals(type)) {
            execRes = permissionService.restoreFrozen(r.getPersonId());
        } else if (IotAccessEnrollRequest.TYPE_FREEZE.equals(type)) {
            execRes = permissionService.freezeOrRevoke(new FreezeRevokeReq(
                    r.getPersonId(), false, firstNonBlank(reviewRemark, r.getRemark(), "租户申请停权")));
        } else {
            execRes = enrollPersonToOrg(new OrgEnrollReq(
                    r.getOrgRefId(),
                    r.getPersonId(),
                    r.getPersonName(),
                    r.getPhoneNo(),
                    r.getGender(),
                    r.getJobNo(),
                    r.getCertificateNo(),
                    r.getCardNo(),
                    r.getFaceDataBase64(),
                    r.getWorkerType(),
                    0,
                    null,
                    null,
                    firstNonBlank(r.getRemark(), "租户自助申报审核通过")
            ));
            if (execRes.get("personId") != null) {
                r.setPersonId(String.valueOf(execRes.get("personId")));
            }
        }

        r.setStatus(IotAccessEnrollRequest.ST_APPROVED);
        r.setReviewRemark(trimOrNull(reviewRemark));
        r.setReviewedBy(currentOperator());
        r.setReviewedAt(LocalDateTime.now(CN_ZONE));
        r.setSyncStatus(String.valueOf(execRes.getOrDefault("syncStatus", IotAccessGrant.SYNC_SYNCED)));
        r.setSyncMessage(truncate(String.valueOf(execRes.getOrDefault("message", "已确认并下发")), 480));
        enrollRequestMapper.updateById(r);

        return Map.of(
                "id", r.getId(),
                "status", r.getStatus(),
                "syncStatus", safe(r.getSyncStatus()),
                "message", "已确认通过「" + r.getPersonName() + "」：" + safe(r.getSyncMessage())
        );
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> batchApproveEnrollRequests(List<Long> ids, String reviewRemark) {
        if (ids == null || ids.isEmpty()) throw new BizException("请先勾选待审核申请");
        int ok = 0;
        List<String> failed = new ArrayList<>();
        for (Long id : ids) {
            try {
                approveEnrollRequest(id, reviewRemark);
                ok++;
            } catch (Exception e) {
                failed.add("#" + id + ":" + e.getMessage());
            }
        }
        return Map.of(
                "approved", ok,
                "failedCount", failed.size(),
                "failed", failed,
                "message", "批量确认完成：通过 " + ok + " 条" + (failed.isEmpty() ? "" : ("，失败 " + failed.size() + " 条"))
        );
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> rejectEnrollRequest(Long requestId, String reviewRemark) {
        IotAccessEnrollRequest r = enrollRequestMapper.selectById(requestId);
        if (r == null) throw new BizException("申请单不存在");
        if (!IotAccessEnrollRequest.ST_PENDING.equals(r.getStatus())) {
            throw new BizException("该申请单已处理");
        }
        r.setStatus(IotAccessEnrollRequest.ST_REJECTED);
        r.setReviewRemark(firstNonBlank(reviewRemark, "园区后台驳回"));
        r.setReviewedBy(currentOperator());
        r.setReviewedAt(LocalDateTime.now(CN_ZONE));
        enrollRequestMapper.updateById(r);
        return Map.of("id", r.getId(), "status", r.getStatus(), "message", "已驳回该申报");
    }

    // =========================================================================
    // 4. 租户自助端（/tenant-portal/** 严格隔离，仅读写本企业组织）
    // =========================================================================

    public IotAccessTenantAccount authenticateTenantPortal(String username, String password) {
        if (!StringUtils.hasText(username) || !StringUtils.hasText(password)) {
            throw new BizException(401, "请输入租户账号与密码");
        }
        IotAccessTenantAccount acct = tenantAccountMapper.selectOne(new LambdaQueryWrapper<IotAccessTenantAccount>()
                .eq(IotAccessTenantAccount::getUsername, username.trim()).last("LIMIT 1"));
        if (acct == null || !Integer.valueOf(1).equals(acct.getStatus())) {
            throw new BizException(401, "账号不存在或已停用，请联系园区物业");
        }
        if (!StringUtils.hasText(acct.getPasswordHash()) || !passwordEncoder.matches(password, acct.getPasswordHash())) {
            throw new BizException(401, "账号或密码错误");
        }
        acct.setLastLoginTime(LocalDateTime.now(CN_ZONE));
        tenantAccountMapper.updateById(acct);
        return acct;
    }

    public IotAccessTenantAccount requireTenantAccount(Long accountId) {
        if (accountId == null) throw new BizException(401, "登录态失效，请重新登录");
        IotAccessTenantAccount acct = tenantAccountMapper.selectById(accountId);
        if (acct == null || !Integer.valueOf(1).equals(acct.getStatus())) {
            throw new BizException(401, "账号已停用，请重新登录");
        }
        return acct;
    }

    public Map<String, Object> getTenantPortalProfile(Long accountId) {
        IotAccessTenantAccount acct = requireTenantAccount(accountId);
        IotAccessOrg org = orgMapper.selectById(acct.getOrgRefId());
        IotAccessInactivityRule rule = getInactivityRule();

        List<IotAccessGrant> members = grantMapper.selectList(new LambdaQueryWrapper<IotAccessGrant>()
                .and(w -> {
                    w.eq(IotAccessGrant::getOrgRefId, acct.getOrgRefId());
                    if (org != null && StringUtils.hasText(org.getHikOrgIndexCode())) {
                        w.or().eq(IotAccessGrant::getOrgIndexCode, org.getHikOrgIndexCode().trim());
                    }
                }));
        long pendingCount = enrollRequestMapper.selectCount(new LambdaQueryWrapper<IotAccessEnrollRequest>()
                .eq(IotAccessEnrollRequest::getTenantAccountId, acct.getId())
                .eq(IotAccessEnrollRequest::getStatus, IotAccessEnrollRequest.ST_PENDING));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("accountId", acct.getId());
        out.put("username", acct.getUsername());
        out.put("tenantRefId", acct.getTenantRefId());
        out.put("tenantName", acct.getTenantName());
        out.put("contactName", safe(acct.getContactName()));
        out.put("orgRefId", acct.getOrgRefId());
        out.put("orgName", org != null ? org.getOrgName() : acct.getTenantName());
        out.put("doorNames", org != null ? safe(org.getDoorNames()) : "");
        out.put("floorNames", org != null ? safe(org.getFloorNames()) : "");
        out.put("defaultWorkerType", org != null ? safe(org.getDefaultWorkerType()) : IotAccessGrant.WORKER_REGULAR);
        out.put("activeMemberCount", members.stream().filter(g -> IotAccessGrant.ST_ACTIVE.equals(g.getStatus())).count());
        out.put("autoExpiredCount", members.stream().filter(g -> IotAccessGrant.ST_AUTO_EXPIRED.equals(g.getStatus())).count());
        out.put("pendingRequestCount", pendingCount);
        out.put("inactivityRuleEnabled", Integer.valueOf(1).equals(rule.getEnabled()));
        out.put("inactiveDays", rule.getInactiveDays());
        return out;
    }

    public List<Map<String, Object>> listTenantPortalMembers(Long accountId) {
        IotAccessTenantAccount acct = requireTenantAccount(accountId);
        IotAccessOrg org = orgMapper.selectById(acct.getOrgRefId());
        String hikOrgCode = org == null ? null : trimOrNull(org.getHikOrgIndexCode());
        return permissionService.listGrants(null, "ALL", null, acct.getOrgRefId(), hikOrgCode);
    }

    public List<Map<String, Object>> listTenantPortalRequests(Long accountId) {
        IotAccessTenantAccount acct = requireTenantAccount(accountId);
        return enrollRequestMapper.selectList(new LambdaQueryWrapper<IotAccessEnrollRequest>()
                        .eq(IotAccessEnrollRequest::getTenantRefId, acct.getTenantRefId())
                        .eq(IotAccessEnrollRequest::getOrgRefId, acct.getOrgRefId())
                        .orderByDesc(IotAccessEnrollRequest::getId)
                        .last("LIMIT 100"))
                .stream().map(this::toEnrollRequestView).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> submitTenantEnrollRequest(Long accountId, TenantEnrollSubmitReq req) {
        IotAccessTenantAccount acct = requireTenantAccount(accountId);
        IotAccessOrg org = orgMapper.selectById(acct.getOrgRefId());
        if (org == null) throw new BizException("当前账号未绑定有效门禁组织，请联系园区物业");
        if (req == null) throw new BizException("请填写提交信息");

        String type = StringUtils.hasText(req.requestType()) ? req.requestType().trim().toUpperCase(Locale.ROOT)
                : IotAccessEnrollRequest.TYPE_ENROLL;
        if (!Set.of(IotAccessEnrollRequest.TYPE_ENROLL, IotAccessEnrollRequest.TYPE_RESTORE, IotAccessEnrollRequest.TYPE_FREEZE).contains(type)) {
            throw new BizException("不支持的申请类型：" + type);
        }

        IotAccessEnrollRequest entity = new IotAccessEnrollRequest();
        entity.setTenantAccountId(acct.getId());
        entity.setTenantRefId(acct.getTenantRefId());
        entity.setTenantName(acct.getTenantName());
        entity.setOrgRefId(org.getId());
        entity.setOrgName(org.getOrgName());
        entity.setRequestType(type);

        if (IotAccessEnrollRequest.TYPE_RESTORE.equals(type) || IotAccessEnrollRequest.TYPE_FREEZE.equals(type)) {
            if (!StringUtils.hasText(req.personId())) throw new BizException("请选择要操作的员工");
            IotAccessGrant member = grantMapper.selectOne(new LambdaQueryWrapper<IotAccessGrant>()
                    .eq(IotAccessGrant::getPersonId, req.personId().trim())
                    .and(w -> {
                        w.eq(IotAccessGrant::getOrgRefId, org.getId());
                        if (StringUtils.hasText(org.getHikOrgIndexCode())) {
                            w.or().eq(IotAccessGrant::getOrgIndexCode, org.getHikOrgIndexCode().trim());
                        }
                    })
                    .last("LIMIT 1"));
            if (member == null) throw new BizException("仅可操作本企业组织内的员工");
            entity.setPersonId(member.getPersonId());
            entity.setPersonName(member.getPersonName());
            entity.setPhoneNo(member.getPhoneNo());
            entity.setWorkerType(firstNonBlank(member.getWorkerType(), IotAccessGrant.WORKER_REGULAR));
        } else {
            if (!StringUtils.hasText(req.personName())) throw new BizException("请输入员工姓名");
            entity.setPersonName(req.personName().trim());
            entity.setPhoneNo(trimOrNull(req.phoneNo()));
            entity.setGender(StringUtils.hasText(req.gender()) ? req.gender().trim() : "1");
            entity.setJobNo(trimOrNull(req.jobNo()));
            entity.setCertificateNo(trimOrNull(req.certificateNo()));
            entity.setCardNo(trimOrNull(req.cardNo()));
            entity.setWorkerType(IotAccessGrant.WORKER_TEMP.equalsIgnoreCase(safe(req.workerType()))
                    ? IotAccessGrant.WORKER_TEMP : IotAccessGrant.WORKER_REGULAR);
            entity.setFaceDataBase64(trimOrNull(req.faceDataBase64()));
        }
        entity.setRemark(trimOrNull(req.remark()));
        entity.setStatus(IotAccessEnrollRequest.ST_PENDING);
        enrollRequestMapper.insert(entity);

        return Map.of(
                "id", entity.getId(),
                "status", entity.getStatus(),
                "message", "已提交至园区物业后台，待管理员确认后将自动开通并下发至门禁梯控设备"
        );
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private Map<String, Object> toEnrollRequestView(IotAccessEnrollRequest r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("tenantRefId", r.getTenantRefId());
        m.put("tenantName", r.getTenantName());
        m.put("orgRefId", r.getOrgRefId());
        m.put("orgName", r.getOrgName());
        m.put("requestType", r.getRequestType());
        m.put("personId", safe(r.getPersonId()));
        m.put("personName", r.getPersonName());
        m.put("phoneNo", safe(r.getPhoneNo()));
        m.put("gender", safe(r.getGender()));
        m.put("jobNo", safe(r.getJobNo()));
        m.put("certificateNo", safe(r.getCertificateNo()));
        m.put("cardNo", safe(r.getCardNo()));
        m.put("workerType", firstNonBlank(r.getWorkerType(), IotAccessGrant.WORKER_REGULAR));
        m.put("hasFace", StringUtils.hasText(r.getFaceDataBase64()));
        m.put("faceDataBase64", safe(r.getFaceDataBase64()));
        m.put("remark", safe(r.getRemark()));
        m.put("status", r.getStatus());
        m.put("reviewRemark", safe(r.getReviewRemark()));
        m.put("reviewedBy", safe(r.getReviewedBy()));
        m.put("reviewedAt", r.getReviewedAt() != null ? r.getReviewedAt().format(LOCAL_DT) : "");
        m.put("syncStatus", safe(r.getSyncStatus()));
        m.put("syncMessage", safe(r.getSyncMessage()));
        m.put("createTime", r.getCreateTime() != null ? r.getCreateTime().format(LOCAL_DT) : "");
        return m;
    }

    private LocalDateTime resolveOrgEndTime(IotAccessOrg org, String explicitEndTime) {
        if (StringUtils.hasText(explicitEndTime)) {
            return parseOrDefault(explicitEndTime, LocalDate.now().plusYears(1).atTime(23, 59, 59));
        }
        if (Integer.valueOf(1).equals(org.getFollowContractEnd()) && org.getTenantRefId() != null) {
            try {
                List<Map<String, Object>> rows = jdbc.queryForList(
                        "SELECT MAX(end_date) AS end_date FROM biz_contract WHERE tenant_ref_id = ? AND deleted = 0 AND status = 5",
                        org.getTenantRefId());
                if (!rows.isEmpty() && rows.get(0).get("end_date") != null) {
                    LocalDate endDate = LocalDate.parse(String.valueOf(rows.get(0).get("end_date")));
                    if (endDate.isAfter(LocalDate.now())) {
                        return endDate.atTime(23, 59, 59);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        int days = org.getDefaultValidDays() != null && org.getDefaultValidDays() > 0 ? org.getDefaultValidDays() : 365;
        return LocalDate.now().plusDays(days).atTime(23, 59, 59);
    }

    private String resolveTenantName(Long tenantRefId) {
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT name FROM biz_tenant WHERE id = ? AND deleted = 0 LIMIT 1", tenantRefId);
            if (!rows.isEmpty() && rows.get(0).get("name") != null) {
                return String.valueOf(rows.get(0).get("name"));
            }
        } catch (Exception ignored) {
        }
        throw new BizException("所选入驻企业不存在");
    }

    private static LocalDateTime parseOrDefault(String raw, LocalDateTime def) {
        if (!StringUtils.hasText(raw)) return def;
        String s = raw.trim();
        try {
            if (s.length() == 10) return LocalDate.parse(s).atStartOfDay();
            return LocalDateTime.parse(s.replace('T', ' ').substring(0, Math.min(19, s.length())), LOCAL_DT);
        } catch (Exception e) {
            return def;
        }
    }

    private static LocalDateTime parseHikEventTime(String raw) {
        if (!StringUtils.hasText(raw)) return null;
        try {
            return OffsetDateTime.parse(raw.trim()).atZoneSameInstant(CN_ZONE).toLocalDateTime();
        } catch (Exception e) {
            return parseOrDefault(raw, null);
        }
    }

    private static String currentOperator() {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && StringUtils.hasText(auth.getName())) return auth.getName();
        } catch (Exception ignored) {
        }
        return "admin";
    }

    private static String text(JsonNode n, String field) {
        return (n != null && n.hasNonNull(field)) ? n.get(field).asText("") : "";
    }

    private static String safe(String s) { return s == null ? "" : s; }
    private static String trimOrNull(String s) { return StringUtils.hasText(s) ? s.trim() : null; }
    private static String firstNonBlank(String... vals) {
        if (vals == null) return "";
        for (String v : vals) if (StringUtils.hasText(v)) return v.trim();
        return "";
    }
    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
