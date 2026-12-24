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
            Long targetOrgRefId,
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

    public record SubtreeOrgScope(Set<Long> orgIds, Set<String> hikOrgCodes) {}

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

        // 同时按 org_ref_id 与海康 org_index_code 精确归属直属成员（按 personId 去重，确保海康存量人员不错乱）
        List<IotAccessGrant> allGrants = grantMapper.selectList(new LambdaQueryWrapper<>());
        Map<Long, Map<String, IotAccessGrant>> directGrantsByOrg = new HashMap<>();
        for (IotAccessGrant g : allGrants) {
            if (g.getOrgRefId() != null) {
                directGrantsByOrg.computeIfAbsent(g.getOrgRefId(), k -> new LinkedHashMap<>()).put(g.getPersonId(), g);
            }
            if (StringUtils.hasText(g.getOrgIndexCode())) {
                IotAccessOrg matched = orgByHikCode.get(g.getOrgIndexCode().trim());
                if (matched != null) {
                    directGrantsByOrg.computeIfAbsent(matched.getId(), k -> new LinkedHashMap<>()).put(g.getPersonId(), g);
                }
            }
        }

        // 严格按海康 parentHikOrgCode 构建真实父子组织树
        Map<Long, IotAccessOrg> orgById = new LinkedHashMap<>();
        Map<Long, List<IotAccessOrg>> childrenByParentId = new HashMap<>();
        List<IotAccessOrg> roots = new ArrayList<>();
        for (IotAccessOrg o : orgs) {
            orgById.put(o.getId(), o);
        }
        for (IotAccessOrg o : orgs) {
            String pCode = safe(o.getParentHikOrgCode()).trim();
            IotAccessOrg parent = pCode.isEmpty() ? null : orgByHikCode.get(pCode);
            if (parent != null && !Objects.equals(parent.getId(), o.getId())) {
                childrenByParentId.computeIfAbsent(parent.getId(), k -> new ArrayList<>()).add(o);
            } else {
                roots.add(o);
            }
        }

        Comparator<IotAccessOrg> naturalOrgCmp = (a, b) -> {
            List<Integer> fa = HikvisionAccessPermissionService.inferFloorsFromOrgPath(safe(a.getOrgName()), List.of());
            List<Integer> fb = HikvisionAccessPermissionService.inferFloorsFromOrgPath(safe(b.getOrgName()), List.of());
            int minA = fa.stream().filter(n -> n > 1).findFirst().orElse(fa.isEmpty() ? 999 : fa.get(0));
            int minB = fb.stream().filter(n -> n > 1).findFirst().orElse(fb.isEmpty() ? 999 : fb.get(0));
            if (minA != minB) return Integer.compare(minA, minB);
            return safe(a.getOrgName()).compareTo(safe(b.getOrgName()));
        };
        roots.sort(naturalOrgCmp);
        for (List<IotAccessOrg> ch : childrenByParentId.values()) {
            ch.sort(naturalOrgCmp);
        }

        // 递归汇总每棵子树下的全部成员（去重）
        Map<Long, Map<String, IotAccessGrant>> subtreeGrantsByOrg = new HashMap<>();
        for (IotAccessOrg root : roots) {
            collectSubtreeGrants(root.getId(), childrenByParentId, directGrantsByOrg, subtreeGrantsByOrg, new HashSet<>());
        }

        // 按海康真实树形前序遍历展开
        List<IotAccessOrg> ordered = new ArrayList<>(orgs.size());
        Map<Long, Integer> depthMap = new HashMap<>();
        Map<Long, Long> parentIdMap = new HashMap<>();
        Set<Long> visitedOrder = new HashSet<>();
        for (IotAccessOrg root : roots) {
            walkOrgTreePreOrder(root, null, 0, childrenByParentId, ordered, depthMap, parentIdMap, visitedOrder);
        }
        for (IotAccessOrg o : orgs) {
            if (visitedOrder.add(o.getId())) {
                ordered.add(o);
                depthMap.put(o.getId(), 0);
            }
        }

        // 关键词过滤时自动保留命中节点的全部上级祖先，保证树结构不散架
        String kw = StringUtils.hasText(keyword) ? keyword.trim().toLowerCase(Locale.ROOT) : "";
        Set<Long> keepIds = null;
        if (!kw.isEmpty()) {
            keepIds = new HashSet<>();
            for (IotAccessOrg o : ordered) {
                String hikCode = safe(o.getHikOrgIndexCode()).trim();
                String orgPathName = hikPathByCode.getOrDefault(hikCode, buildLocalOrgPath(o, orgByHikCode));
                String hay = (safe(o.getOrgName()) + " " + orgPathName + " " + safe(o.getTenantName()) + " "
                        + safe(o.getDoorNames()) + " " + safe(o.getFloorNames())).toLowerCase(Locale.ROOT);
                if (hay.contains(kw)) {
                    Long cur = o.getId();
                    while (cur != null && keepIds.add(cur)) {
                        cur = parentIdMap.get(cur);
                    }
                }
            }
        }

        List<Map<String, Object>> out = new ArrayList<>();
        for (IotAccessOrg o : ordered) {
            if (keepIds != null && !keepIds.contains(o.getId())) continue;
            String hikCode = safe(o.getHikOrgIndexCode()).trim();
            String orgPathName = hikPathByCode.getOrDefault(hikCode, buildLocalOrgPath(o, orgByHikCode));
            Collection<IotAccessGrant> directMembers = directGrantsByOrg.getOrDefault(o.getId(), Map.of()).values();
            Collection<IotAccessGrant> subtreeMembers = subtreeGrantsByOrg.getOrDefault(o.getId(), directGrantsByOrg.getOrDefault(o.getId(), Map.of())).values();
            long directActiveCount = directMembers.stream().filter(g -> IotAccessGrant.ST_ACTIVE.equals(g.getStatus())).count();
            long activeCount = subtreeMembers.stream().filter(g -> IotAccessGrant.ST_ACTIVE.equals(g.getStatus())).count();
            long autoExpiredCount = subtreeMembers.stream().filter(g -> IotAccessGrant.ST_AUTO_EXPIRED.equals(g.getStatus())).count();
            long frozenCount = subtreeMembers.stream().filter(g -> IotAccessGrant.ST_FROZEN.equals(g.getStatus())).count();
            List<ResourceRef> doors = permissionService.readResources(o.getDoorCodesJson());
            List<ResourceRef> floors = permissionService.readResources(o.getFloorCodesJson());
            int childCount = childrenByParentId.getOrDefault(o.getId(), List.of()).size();

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", o.getId());
            m.put("parentOrgId", parentIdMap.get(o.getId()));
            m.put("depth", depthMap.getOrDefault(o.getId(), 0));
            m.put("childCount", childCount);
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
            m.put("directMemberTotal", directMembers.size());
            m.put("directActiveCount", directActiveCount);
            m.put("memberTotal", subtreeMembers.size());
            m.put("activeCount", activeCount);
            m.put("autoExpiredCount", autoExpiredCount);
            m.put("frozenCount", frozenCount);
            out.add(m);
        }
        return out;
    }

    private Map<String, IotAccessGrant> collectSubtreeGrants(
            Long orgId,
            Map<Long, List<IotAccessOrg>> childrenByParentId,
            Map<Long, Map<String, IotAccessGrant>> directGrantsByOrg,
            Map<Long, Map<String, IotAccessGrant>> cache,
            Set<Long> visiting) {
        if (cache.containsKey(orgId)) return cache.get(orgId);
        Map<String, IotAccessGrant> merged = new LinkedHashMap<>(directGrantsByOrg.getOrDefault(orgId, Map.of()));
        if (visiting.add(orgId)) {
            for (IotAccessOrg child : childrenByParentId.getOrDefault(orgId, List.of())) {
                merged.putAll(collectSubtreeGrants(child.getId(), childrenByParentId, directGrantsByOrg, cache, visiting));
            }
            visiting.remove(orgId);
        }
        cache.put(orgId, merged);
        return merged;
    }

    private void walkOrgTreePreOrder(
            IotAccessOrg node,
            Long parentId,
            int depth,
            Map<Long, List<IotAccessOrg>> childrenByParentId,
            List<IotAccessOrg> ordered,
            Map<Long, Integer> depthMap,
            Map<Long, Long> parentIdMap,
            Set<Long> visited) {
        if (node == null || !visited.add(node.getId())) return;
        ordered.add(node);
        depthMap.put(node.getId(), depth);
        if (parentId != null) parentIdMap.put(node.getId(), parentId);
        for (IotAccessOrg child : childrenByParentId.getOrDefault(node.getId(), List.of())) {
            walkOrgTreePreOrder(child, node.getId(), depth + 1, childrenByParentId, ordered, depthMap, parentIdMap, visited);
        }
    }

    /** 获取指定组织（可选包含全部下级海康子组织）的本地ID与海康编码集合 */
    public SubtreeOrgScope findSubtreeOrgScope(Long orgId, boolean includeChildren) {
        if (orgId == null) return new SubtreeOrgScope(Set.of(), Set.of());
        IotAccessOrg target = orgMapper.selectById(orgId);
        if (target == null) return new SubtreeOrgScope(Set.of(orgId), Set.of());
        Set<Long> ids = new LinkedHashSet<>();
        Set<String> codes = new LinkedHashSet<>();
        ids.add(target.getId());
        if (StringUtils.hasText(target.getHikOrgIndexCode())) {
            codes.add(target.getHikOrgIndexCode().trim());
        }
        if (!includeChildren || !StringUtils.hasText(target.getHikOrgIndexCode())) {
            return new SubtreeOrgScope(ids, codes);
        }
        List<IotAccessOrg> all = orgMapper.selectList(new LambdaQueryWrapper<>());
        Map<String, List<IotAccessOrg>> byParentCode = new HashMap<>();
        for (IotAccessOrg o : all) {
            if (StringUtils.hasText(o.getParentHikOrgCode())) {
                byParentCode.computeIfAbsent(o.getParentHikOrgCode().trim(), k -> new ArrayList<>()).add(o);
            }
        }
        Deque<String> queue = new ArrayDeque<>();
        queue.add(target.getHikOrgIndexCode().trim());
        while (!queue.isEmpty()) {
            String curCode = queue.poll();
            for (IotAccessOrg child : byParentCode.getOrDefault(curCode, List.of())) {
                if (ids.add(child.getId()) && StringUtils.hasText(child.getHikOrgIndexCode())) {
                    String cc = child.getHikOrgIndexCode().trim();
                    if (codes.add(cc)) queue.add(cc);
                }
            }
        }
        return new SubtreeOrgScope(ids, codes);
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
        return importHikOrgs(false);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> importHikOrgs(boolean recalcFloorTemplates) {
        List<OrgItem> hikOrgs = permissionService.listOrgs();

        // 拉取园区门禁点、梯控楼层与入驻企业预设，用于严格按海康组织路径匹配门禁/梯控权限
        List<ResourceRef> gateDoors = new ArrayList<>();
        List<ResourceRef> officeDoors = new ArrayList<>();
        try {
            HikvisionAccessService.DoorPageResult doorPage = accessService.listDoors(null, 1, 200);
            for (HikvisionAccessService.DoorItem d : doorPage.list()) {
                if (HikvisionAccessPermissionService.extractElevatorNumber(d.name()) != null) continue;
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
        Set<String> splitFloorParents = HikvisionAccessPermissionService.findParentOrgsWithFloorChildren(hikOrgs, allFloorNos);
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

        Map<String, String> hikPathByCode = new HashMap<>();
        int created = 0;
        int updated = 0;
        int calibratedFloors = 0;
        for (OrgItem item : hikOrgs) {
            String code = item.orgIndexCode().trim();
            String orgPath = firstNonBlank(item.orgPathName(), item.orgName());
            hikPathByCode.put(code, orgPath);
            IotAccessOrg o = existingByHikCode.get(code);
            boolean isNew = (o == null);
            if (isNew) {
                o = new IotAccessOrg();
                o.setHikOrgIndexCode(code);
                o.setDefaultValidDays(365);
                o.setFollowContractEnd(1);
                o.setDefaultWorkerType(HikvisionAccessPermissionService.inferWorkerTypeFromOrgPath(orgPath));
                o.setStatus(1);
            } else if (IotAccessGrant.WORKER_TEMP.equals(HikvisionAccessPermissionService.inferWorkerTypeFromOrgPath(orgPath))) {
                o.setDefaultWorkerType(IotAccessGrant.WORKER_TEMP);
            }
            o.setOrgName(item.orgName());
            o.setParentHikOrgCode(trimOrNull(item.parentOrgIndexCode()));

            // 若组织尚未关联入驻企业，按海康路径智能匹配
            Map<String, Object> matchedTenant = HikvisionAccessPermissionService.matchTenantPreset(orgPath, tenantPresets);
            if (o.getTenantRefId() == null && matchedTenant != null && matchedTenant.get("tenantId") != null) {
                o.setTenantRefId(((Number) matchedTenant.get("tenantId")).longValue());
                o.setTenantName(String.valueOf(matchedTenant.get("tenantName")));
            }

            // 严格按海康组织路径匹配默认门禁/梯控楼层：
            // 1. 优先解析该组织自身路径中的明确楼层（如 云山快仓/1楼、云山快仓/6楼员工/临时工），绝不把整家企业的全楼层污染给单楼层子组织；
            // 2. 仅当路径未含楼层且上级未按楼层拆分子组织时，才参考存量成员或企业房源预设。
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

            List<Integer> pathFloors = HikvisionAccessPermissionService.inferFloorsFromOrgPath(orgPath, allFloorNos);
            boolean underSplitFloorParent = StringUtils.hasText(item.parentOrgIndexCode())
                    && splitFloorParents.contains(item.parentOrgIndexCode().trim());
            if (noFloors || (recalcFloorTemplates && !pathFloors.isEmpty())) {
                List<Integer> floorNos = pathFloors;
                if (floorNos.isEmpty() && noFloors) {
                    if (sample != null && StringUtils.hasText(sample.getFloorCodesJson()) && !"[]".equals(sample.getFloorCodesJson().trim())) {
                        o.setFloorCodesJson(sample.getFloorCodesJson());
                        o.setFloorNames(sample.getFloorNames());
                    } else if (!underSplitFloorParent && matchedTenant != null
                            && matchedTenant.get("recommendedFloors") instanceof List<?> rec && !rec.isEmpty()) {
                        floorNos = rec.stream().map(v -> ((Number) v).intValue()).distinct().sorted().toList();
                    }
                }
                if (!floorNos.isEmpty()) {
                    List<ResourceRef> inferredFloors = new ArrayList<>();
                    for (Integer fno : floorNos) {
                        List<ResourceRef> refs = floorRefsByNo.get(fno);
                        if (refs != null) inferredFloors.addAll(refs);
                    }
                    o.setFloorCodesJson(permissionService.writeJson(inferredFloors));
                    o.setFloorNames(HikvisionAccessPermissionService.summarizeResources(inferredFloors, true));
                    if (!noFloors && recalcFloorTemplates) calibratedFloors++;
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

        // 将全部存量人员按海康 org_index_code 自动归队到对应叶组织（回填 org_ref_id 与完整海康路径）
        int linkedMembers = 0;
        for (IotAccessGrant g : allGrants) {
            if (!StringUtils.hasText(g.getOrgIndexCode())) continue;
            String code = g.getOrgIndexCode().trim();
            IotAccessOrg org = existingByHikCode.get(code);
            if (org == null) continue;
            boolean changed = false;
            if (!Objects.equals(g.getOrgRefId(), org.getId())) {
                g.setOrgRefId(org.getId());
                changed = true;
                linkedMembers++;
            }
            String fullPath = hikPathByCode.get(code);
            if (StringUtils.hasText(fullPath) && !fullPath.equals(g.getOrgName())) {
                g.setOrgName(truncate(fullPath, 190));
                changed = true;
            }
            if (changed) {
                grantMapper.updateById(g);
            }
        }

        String msg = "已严格按海康组织树 1:1 同步：共 " + hikOrgs.size() + " 个海康组织（新增 " + created + "，更新 " + updated + "）"
                + (calibratedFloors > 0 ? ("，已按子组织路径校准 " + calibratedFloors + " 个楼层模板") : "")
                + "，归队 " + linkedMembers + " 名人员";
        return Map.of(
                "created", created,
                "updated", updated,
                "calibratedFloors", calibratedFloors,
                "linkedMembers", linkedMembers,
                "total", hikOrgs.size(),
                "message", msg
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

    /** 将组织最新配置的门禁与梯控权限批量同步下发至该组织全部生效中的人员（可选包含下级子组织） */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> syncOrgPermissionsToMembers(Long orgId) {
        return syncOrgPermissionsToMembers(orgId, false);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> syncOrgPermissionsToMembers(Long orgId, boolean includeChildren) {
        if (orgId == null) throw new BizException("缺少组织ID");
        IotAccessOrg org = orgMapper.selectById(orgId);
        if (org == null) throw new BizException("组织不存在");
        List<ResourceRef> doors = permissionService.readResources(org.getDoorCodesJson());
        List<ResourceRef> floors = permissionService.readResources(org.getFloorCodesJson());
        if (doors.isEmpty() && floors.isEmpty()) {
            throw new BizException("组织尚未配置门禁点或梯控楼层，无法同步");
        }
        SubtreeOrgScope scope = findSubtreeOrgScope(orgId, includeChildren);
        List<IotAccessGrant> members = grantMapper.selectList(new LambdaQueryWrapper<IotAccessGrant>()
                .eq(IotAccessGrant::getStatus, IotAccessGrant.ST_ACTIVE)
                .and(w -> {
                    w.in(IotAccessGrant::getOrgRefId, scope.orgIds());
                    if (!scope.hikOrgCodes().isEmpty()) {
                        w.or().in(IotAccessGrant::getOrgIndexCode, scope.hikOrgCodes());
                    }
                }));
        if (members.isEmpty()) {
            return Map.of("count", 0, "message", includeChildren ? "该组织及下级子组织当前没有生效中的成员" : "该组织当前没有直属生效成员");
        }

        // 保留每位成员各自所属的子组织归属，仅统一刷新其门禁/梯控通道权限
        int totalSynced = 0;
        String lastSyncStatus = IotAccessGrant.SYNC_SYNCED;
        String lastMsg = "";
        LocalDateTime startDt = LocalDate.now().atStartOfDay();
        LocalDateTime endDt = resolveOrgEndTime(org, null);
        Map<Long, List<IotAccessGrant>> byMemberOrg = new LinkedHashMap<>();
        for (IotAccessGrant m : members) {
            byMemberOrg.computeIfAbsent(m.getOrgRefId() != null ? m.getOrgRefId() : org.getId(), k -> new ArrayList<>()).add(m);
        }
        for (Map.Entry<Long, List<IotAccessGrant>> entry : byMemberOrg.entrySet()) {
            List<IotAccessGrant> group = entry.getValue();
            List<PersonBrief> briefs = group.stream()
                    .map(m -> new PersonBrief(m.getPersonId(), m.getPersonName(), m.getPhoneNo(),
                            firstNonBlank(m.getOrgIndexCode(), org.getHikOrgIndexCode()),
                            firstNonBlank(m.getOrgName(), org.getOrgName())))
                    .toList();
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
            ), entry.getKey(), null, null);
            totalSynced += group.size();
            lastSyncStatus = String.valueOf(res.getOrDefault("syncStatus", lastSyncStatus));
            lastMsg = String.valueOf(res.getOrDefault("message", ""));
        }
        return Map.of(
                "count", totalSynced,
                "syncStatus", lastSyncStatus,
                "message", "已将组织权限同步至 " + totalSynced + " 名成员。" + lastMsg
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
        IotAccessOrg rootOrg = orgMapper.selectById(acct.getOrgRefId());
        IotAccessInactivityRule rule = getInactivityRule();
        SubtreeOrgScope scope = findSubtreeOrgScope(acct.getOrgRefId(), true);

        List<IotAccessOrg> allOrgs = orgMapper.selectList(new LambdaQueryWrapper<>());
        Map<String, IotAccessOrg> orgByHikCode = new HashMap<>();
        for (IotAccessOrg o : allOrgs) {
            if (StringUtils.hasText(o.getHikOrgIndexCode())) orgByHikCode.put(o.getHikOrgIndexCode().trim(), o);
        }
        List<Map<String, Object>> subOrgs = new ArrayList<>();
        for (IotAccessOrg o : allOrgs) {
            if (!scope.orgIds().contains(o.getId())) continue;
            Map<String, Object> sm = new LinkedHashMap<>();
            sm.put("id", o.getId());
            sm.put("orgName", o.getOrgName());
            sm.put("orgPathName", buildLocalOrgPath(o, orgByHikCode));
            sm.put("doorNames", safe(o.getDoorNames()));
            sm.put("floorNames", safe(o.getFloorNames()));
            sm.put("defaultWorkerType", firstNonBlank(o.getDefaultWorkerType(), IotAccessGrant.WORKER_REGULAR));
            subOrgs.add(sm);
        }
        subOrgs.sort(Comparator.comparing(m -> safe(String.valueOf(m.get("orgPathName")))));

        List<IotAccessGrant> members = scope.orgIds().isEmpty() ? List.of() : grantMapper.selectList(new LambdaQueryWrapper<IotAccessGrant>()
                .and(w -> {
                    w.in(IotAccessGrant::getOrgRefId, scope.orgIds());
                    if (!scope.hikOrgCodes().isEmpty()) {
                        w.or().in(IotAccessGrant::getOrgIndexCode, scope.hikOrgCodes());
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
        out.put("orgName", rootOrg != null ? rootOrg.getOrgName() : acct.getTenantName());
        out.put("orgPathName", rootOrg != null ? buildLocalOrgPath(rootOrg, orgByHikCode) : acct.getTenantName());
        out.put("doorNames", rootOrg != null ? safe(rootOrg.getDoorNames()) : "");
        out.put("floorNames", rootOrg != null ? safe(rootOrg.getFloorNames()) : "");
        out.put("defaultWorkerType", rootOrg != null ? safe(rootOrg.getDefaultWorkerType()) : IotAccessGrant.WORKER_REGULAR);
        out.put("subOrgs", subOrgs);
        out.put("activeMemberCount", members.stream().filter(g -> IotAccessGrant.ST_ACTIVE.equals(g.getStatus())).count());
        out.put("autoExpiredCount", members.stream().filter(g -> IotAccessGrant.ST_AUTO_EXPIRED.equals(g.getStatus())).count());
        out.put("pendingRequestCount", pendingCount);
        out.put("inactivityRuleEnabled", Integer.valueOf(1).equals(rule.getEnabled()));
        out.put("inactiveDays", rule.getInactiveDays());
        return out;
    }

    public List<Map<String, Object>> listTenantPortalMembers(Long accountId) {
        IotAccessTenantAccount acct = requireTenantAccount(accountId);
        SubtreeOrgScope scope = findSubtreeOrgScope(acct.getOrgRefId(), true);
        return permissionService.listGrantsInOrgScope(null, "ALL", null, scope.orgIds(), scope.hikOrgCodes());
    }

    public List<Map<String, Object>> listTenantPortalRequests(Long accountId) {
        IotAccessTenantAccount acct = requireTenantAccount(accountId);
        SubtreeOrgScope scope = findSubtreeOrgScope(acct.getOrgRefId(), true);
        return enrollRequestMapper.selectList(new LambdaQueryWrapper<IotAccessEnrollRequest>()
                        .eq(IotAccessEnrollRequest::getTenantRefId, acct.getTenantRefId())
                        .in(!scope.orgIds().isEmpty(), IotAccessEnrollRequest::getOrgRefId, scope.orgIds())
                        .orderByDesc(IotAccessEnrollRequest::getId)
                        .last("LIMIT 100"))
                .stream().map(this::toEnrollRequestView).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> submitTenantEnrollRequest(Long accountId, TenantEnrollSubmitReq req) {
        IotAccessTenantAccount acct = requireTenantAccount(accountId);
        SubtreeOrgScope scope = findSubtreeOrgScope(acct.getOrgRefId(), true);
        Long chosenOrgId = (req != null && req.targetOrgRefId() != null) ? req.targetOrgRefId() : acct.getOrgRefId();
        if (!scope.orgIds().contains(chosenOrgId)) {
            throw new BizException("仅可向本企业所属的海康子组织提交申报");
        }
        IotAccessOrg org = orgMapper.selectById(chosenOrgId);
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
                        w.in(IotAccessGrant::getOrgRefId, scope.orgIds());
                        if (!scope.hikOrgCodes().isEmpty()) {
                            w.or().in(IotAccessGrant::getOrgIndexCode, scope.hikOrgCodes());
                        }
                    })
                    .last("LIMIT 1"));
            if (member == null) throw new BizException("仅可操作本企业组织树内的员工");
            entity.setOrgRefId(member.getOrgRefId() != null ? member.getOrgRefId() : org.getId());
            entity.setOrgName(firstNonBlank(member.getOrgName(), org.getOrgName()));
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
                    ? IotAccessGrant.WORKER_TEMP : firstNonBlank(org.getDefaultWorkerType(), IotAccessGrant.WORKER_REGULAR));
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
