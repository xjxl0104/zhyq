package com.zhyq.park.iot.hikvision;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.iot.entity.IotAccessGrant;
import com.zhyq.park.iot.entity.IotAccessGrantLog;
import com.zhyq.park.iot.mapper.IotAccessGrantLogMapper;
import com.zhyq.park.iot.mapper.IotAccessGrantMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 门禁与梯控权限控制引擎（海康 iSecure Center ACPS / 人员 / 人脸 / 卡片 OpenAPI 全流程对接）：
 * 1. 组织机构、人员建档、人脸下发、门禁卡绑定/解绑；
 * 2. 门禁点(door) + 电梯受控楼层通道(floor) 统一授权配置(/api/acps/v1/auth_config/add|delete)与硬件设备实时下发(/api/acps/v1/authDownload/task/*)；
 * 3. 与园区入驻企业/房源楼层/合同到期日联动：按企业一键推荐对应楼层梯控与租期截止日；
 * 4. 支持按人/按企业一键冻结停权、一键恢复权限、彻底回收，以及全链路审计日志与 OpenAPI 写权限探测。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HikvisionAccessPermissionService {

    private static final ZoneId CN_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter HIK_ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");
    private static final DateTimeFormatter LOCAL_DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Pattern ROOM_FLOOR_PATTERN = Pattern.compile("(?<!\\d)([1-9])0[1-9](?!\\d)");
    private static final Pattern FLOOR_RANGE_PATTERN = Pattern.compile("([1-9])\\s*[-~～至到]\\s*([1-9])\\s*[层楼Ff]");
    private static final Pattern FLOOR_LIST_PATTERN = Pattern.compile("([1-9](?:\\s*[、,/，&和]\\s*[1-9])+)\\s*[层楼Ff]");
    private static final Pattern CN_FLOOR_PATTERN = Pattern.compile("([1-9])\\s*[层楼Ff]");
    private static final Pattern CN_CHAR_FLOOR_RANGE_PATTERN = Pattern.compile("([一二三四五六七八九])\\s*[-~～至到]\\s*([一二三四五六七八九])\\s*[层楼]");
    private static final Pattern CN_CHAR_FLOOR_LIST_PATTERN = Pattern.compile("([一二三四五六七八九](?:\\s*[、,/，&和]?\\s*[一二三四五六七八九])*)\\s*[层楼]");
    private static final Pattern CN_CHAR_FLOOR_PATTERN = Pattern.compile("([一二三四五六七八九])\\s*[层楼]");
    private static final Pattern ELEVATOR_NUM_AFTER_PATTERN = Pattern.compile("电梯\\s*#?\\s*(\\d+)");
    private static final Pattern ELEVATOR_NUM_BEFORE_PATTERN = Pattern.compile("(\\d+)\\s*(?:号|#)\\s*电梯|(\\d+)\\s*号?梯");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final HikvisionArtemisClient artemisClient;
    private final IotAccessGrantMapper grantMapper;
    private final IotAccessGrantLogMapper logMapper;
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public record OrgItem(String orgIndexCode, String orgName, String parentOrgIndexCode, String orgPathName) {}

    public record ResourceRef(
            String indexCode,
            String name,
            String channelNo,
            Integer floorNo,
            String parentIndexCode,
            String elevatorName
    ) {}

    public record PersonBrief(
            String personId,
            String personName,
            String phoneNo,
            String orgIndexCode,
            String orgName
    ) {}

    public record CreatePersonReq(
            String personName,
            String orgIndexCode,
            String gender,
            String phoneNo,
            String jobNo,
            String certificateNo,
            String faceDataBase64,
            String cardNo
    ) {}

    public record FaceUploadReq(String personId, String personName, String faceDataBase64) {}

    public record CardBindReq(String personId, String personName, String orgIndexCode, String cardNo, String startDate, String endDate) {}

    public record CardUnbindReq(String personId, String personName, String cardNo) {}

    public record GrantReq(
            List<PersonBrief> persons,
            Long tenantRefId,
            String tenantName,
            List<ResourceRef> doors,
            List<ResourceRef> floors,
            String startTime,
            String endTime,
            String remark,
            boolean pushImmediately
    ) {}

    public record FreezeRevokeReq(String personId, boolean permanentRevoke, String reason) {}

    public record TenantActionReq(Long tenantRefId, String reason) {}

    // =========================================================================
    // 1. OpenAPI 能力探测 & 组织树查询
    // =========================================================================

    public Map<String, Object> probeCapabilities() {
        HikvisionArtemisClient.ResolvedConfig cfg = artemisClient.resolveConfig();
        List<Map<String, Object>> checks = new ArrayList<>();
        if (!cfg.configured()) {
            return Map.of("configured", false, "checks", checks, "allReadReady", false);
        }

        checks.add(probeOne("门禁点资源查询", "/api/resource/v2/door/search", Map.of("pageNo", 1, "pageSize", 1)));
        checks.add(probeOne("梯控主机与楼层查询", "/api/resource/v2/floor/search", Map.of("pageNo", 1, "pageSize", 1)));
        checks.add(probeOne("组织机构目录查询", "/api/resource/v1/org/orgList", Map.of("pageNo", 1, "pageSize", 1)));
        checks.add(probeOne("园区人员库查询", "/api/resource/v2/person/personList", Map.of("pageNo", 1, "pageSize", 1)));
        checks.add(probeOne("门禁卡资源查询", "/api/resource/v1/card/cardList", Map.of("pageNo", 1, "pageSize", 1)));
        checks.add(probeOne("权限下发服务(ACPS)", "/api/acps/v1/download_record/channel/list/search", Map.of("pageNo", 1, "pageSize", 1)));

        boolean allReadReady = checks.stream().allMatch(c -> Boolean.TRUE.equals(c.get("ok")));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("configured", true);
        out.put("apiUrl", cfg.baseUrl());
        out.put("allReadReady", allReadReady);
        out.put("checks", checks);
        return out;
    }

    private Map<String, Object> probeOne(String label, String api, Map<String, Object> body) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("label", label);
        item.put("api", api);
        try {
            artemisClient.postArtemisData(api, body);
            item.put("ok", true);
            item.put("message", "已开通");
        } catch (Exception e) {
            item.put("ok", false);
            item.put("message", friendlyHikError(e.getMessage()));
        }
        return item;
    }

    public List<OrgItem> listOrgs() {
        List<OrgItem> raw = new ArrayList<>();
        try {
            for (int pageNo = 1; pageNo <= 10; pageNo++) {
                JsonNode data = artemisClient.postArtemisData("/api/resource/v1/org/orgList", Map.of("pageNo", pageNo, "pageSize", 200));
                JsonNode list = data == null ? null : data.get("list");
                if (list == null || !list.isArray() || list.isEmpty()) break;
                for (JsonNode n : list) {
                    String code = text(n, "orgIndexCode");
                    if (!StringUtils.hasText(code)) continue;
                    String orgName = firstNonBlank(text(n, "orgName"), code);
                    String parentCode = text(n, "parentOrgIndexCode");
                    String rawPathName = formatPath(text(n, "orgPathName"));
                    if (!StringUtils.hasText(rawPathName)) {
                        String fallbackPath = formatPath(text(n, "orgPath"));
                        // 仅当 orgPath 不是编码串（如 root000000 / 32位hex）时才直接采信
                        if (StringUtils.hasText(fallbackPath) && !fallbackPath.contains("root000000")
                                && !fallbackPath.matches(".*[a-f0-9]{16,}.*")) {
                            rawPathName = fallbackPath;
                        }
                    }
                    raw.add(new OrgItem(code, orgName, parentCode, rawPathName));
                }
                long total = data.path("total").asLong(0L);
                if ((long) pageNo * 200 >= total || list.size() < 200) break;
            }
        } catch (Exception e) {
            log.warn("拉取海康组织列表失败，尝试根组织兜底: {}", e.getMessage());
            try {
                JsonNode root = artemisClient.postArtemisData("/api/resource/v1/org/rootOrg", Map.of());
                if (root != null && StringUtils.hasText(text(root, "orgIndexCode"))) {
                    raw.add(new OrgItem(
                            text(root, "orgIndexCode"),
                            firstNonBlank(text(root, "orgName"), "默认根组织"),
                            "",
                            firstNonBlank(text(root, "orgName"), "默认根组织")
                    ));
                }
            } catch (Exception ex) {
                throw new BizException("查询海康组织目录失败：" + friendlyHikError(ex.getMessage()));
            }
        }
        // 按 parentOrgIndexCode 精确补全每级组织的完整中文层级路径（严格与海康组织树 1:1 一致）
        Map<String, OrgItem> byCode = new LinkedHashMap<>();
        for (OrgItem item : raw) {
            byCode.put(item.orgIndexCode(), item);
        }
        List<OrgItem> out = new ArrayList<>(raw.size());
        for (OrgItem item : raw) {
            String fullPath = buildHikOrgFullPath(item, byCode);
            String resolvedPath = StringUtils.hasText(fullPath) ? fullPath : firstNonBlank(item.orgPathName(), item.orgName());
            out.add(new OrgItem(item.orgIndexCode(), item.orgName(), item.parentOrgIndexCode(), resolvedPath));
        }
        return out;
    }

    private static String buildHikOrgFullPath(OrgItem item, Map<String, OrgItem> byCode) {
        LinkedList<String> parts = new LinkedList<>();
        Set<String> visited = new HashSet<>();
        OrgItem cur = item;
        while (cur != null) {
            if (!visited.add(cur.orgIndexCode())) break;
            parts.addFirst(cur.orgName());
            String parent = safe(cur.parentOrgIndexCode()).trim();
            if (parent.isEmpty()) break;
            cur = byCode.get(parent);
        }
        return parts.size() >= 2 ? String.join(" / ", parts) : (parts.isEmpty() ? "" : parts.getFirst());
    }

    // =========================================================================
    // 2. 人员建档、人脸上传、门禁卡绑定/解绑
    // =========================================================================

    public Map<String, Object> createPerson(CreatePersonReq req) {
        if (req == null || !StringUtils.hasText(req.personName())) {
            throw new BizException("请输入人员姓名");
        }
        String orgCode = req.orgIndexCode();
        if (!StringUtils.hasText(orgCode)) {
            List<OrgItem> orgs = listOrgs();
            if (orgs.isEmpty()) throw new BizException("海康平台未查询到可用组织，请先选择所属组织");
            orgCode = orgs.get(0).orgIndexCode();
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("personName", req.personName().trim());
        body.put("orgIndexCode", orgCode.trim());
        body.put("gender", StringUtils.hasText(req.gender()) ? req.gender().trim() : "0");
        if (StringUtils.hasText(req.phoneNo())) body.put("phoneNo", req.phoneNo().trim());
        if (StringUtils.hasText(req.jobNo())) body.put("jobNo", req.jobNo().trim());
        if (StringUtils.hasText(req.certificateNo())) {
            body.put("certificateType", "111");
            body.put("certificateNo", req.certificateNo().trim());
        }
        String cleanFace = stripBase64Prefix(req.faceDataBase64());
        if (StringUtils.hasText(cleanFace)) {
            body.put("faces", List.of(Map.of("faceData", cleanFace)));
        }

        JsonNode data;
        try {
            data = artemisClient.postArtemisData("/api/resource/v2/person/single/add", body);
        } catch (Exception e) {
            writeLog(null, req.personName(), "PERSON_ADD", "新建海康人员失败", "FAILED", friendlyHikError(e.getMessage()), null, null);
            throw new BizException("新建海康人员失败：" + friendlyHikError(e.getMessage()));
        }

        String personId = data == null ? "" : (data.isTextual() ? data.asText() : text(data, "personId"));
        if (!StringUtils.hasText(personId)) {
            throw new BizException("海康平台未返回人员编号(personId)");
        }

        String faceNote = StringUtils.hasText(cleanFace) ? "已随人员建档写入人脸" : "未上传人脸";
        String cardNote = "";
        String boundCardNo = "";
        if (StringUtils.hasText(req.cardNo())) {
            try {
                bindCard(new CardBindReq(personId, req.personName().trim(), orgCode, req.cardNo().trim(), null, null));
                boundCardNo = req.cardNo().trim();
                cardNote = "已绑定卡号 " + boundCardNo;
            } catch (Exception ce) {
                cardNote = "人员已建档，但绑卡失败：" + ce.getMessage();
            }
        } else {
            // DS-K1T770M 人脸机联动 DS-K2210 梯控主机需要人员名下有一张虚拟梯控卡号（如 9995xxxxxx）
            boundCardNo = autoBindVirtualCardIfMissing(personId, req.personName().trim(), orgCode, null, null);
            if (StringUtils.hasText(boundCardNo)) {
                cardNote = "已自动分配虚拟梯控卡 " + boundCardNo;
            }
        }

        writeLog(personId, req.personName().trim(), "PERSON_ADD",
                "新建海康人员（" + faceNote + (StringUtils.hasText(cardNote) ? "，" + cardNote : "") + "）",
                "SUCCESS", "OK", null, null);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("personId", personId);
        out.put("personName", req.personName().trim());
        out.put("orgIndexCode", orgCode);
        out.put("cardNo", boundCardNo);
        out.put("faceNote", faceNote);
        out.put("cardNote", cardNote);
        return out;
    }

    public Map<String, Object> uploadFace(FaceUploadReq req) {
        if (req == null || !StringUtils.hasText(req.personId())) throw new BizException("缺少人员ID");
        String cleanFace = stripBase64Prefix(req.faceDataBase64());
        if (!StringUtils.hasText(cleanFace)) throw new BizException("请先上传人脸照片");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("personId", req.personId().trim());
        body.put("faceData", cleanFace);

        try {
            JsonNode res = artemisClient.postArtemisData("/api/resource/v1/face/single/add", body);
            writeLog(req.personId(), req.personName(), "FACE_UPLOAD", "上传/更新人员人脸照片", "SUCCESS", "已同步至海康人脸库", null, null);
            return Map.of("personId", req.personId(), "faceId", res != null ? text(res, "faceId") : "", "message", "人脸已上传至海康平台，请重新下发权限使设备生效");
        } catch (Exception e) {
            writeLog(req.personId(), req.personName(), "FACE_UPLOAD", "上传人脸失败", "FAILED", friendlyHikError(e.getMessage()), null, null);
            throw new BizException("上传人脸失败：" + friendlyHikError(e.getMessage()));
        }
    }

    public List<Map<String, Object>> listPersonCards(String personId) {
        if (!StringUtils.hasText(personId)) return List.of();
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            JsonNode data = artemisClient.postArtemisData("/api/irds/v1/card/advance/cardList",
                    Map.of("pageNo", 1, "pageSize", 50, "personIds", personId.trim()));
            JsonNode list = data == null ? null : data.get("list");
            if (list != null && list.isArray()) {
                for (JsonNode n : list) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("cardId", text(n, "cardId"));
                    m.put("cardNo", text(n, "cardNo"));
                    m.put("cardType", n.path("cardType").asInt(1));
                    m.put("useStatus", n.path("useStatus").asInt(1));
                    m.put("startDate", text(n, "startDate"));
                    m.put("endDate", text(n, "endDate"));
                    out.add(m);
                }
            }
        } catch (Exception e) {
            log.debug("查询人员门禁卡列表失败: {}", e.getMessage());
        }
        return out;
    }

    public Map<String, Object> bindCard(CardBindReq req) {
        if (req == null || !StringUtils.hasText(req.personId()) || !StringUtils.hasText(req.cardNo())) {
            throw new BizException("请填写人员与门禁卡号");
        }
        String start = StringUtils.hasText(req.startDate()) ? req.startDate().trim() : LocalDate.now().toString();
        String end = StringUtils.hasText(req.endDate()) ? req.endDate().trim() : LocalDate.now().plusYears(10).toString();
        Map<String, Object> cardObj = new LinkedHashMap<>();
        cardObj.put("cardNo", req.cardNo().trim());
        cardObj.put("personId", req.personId().trim());
        if (StringUtils.hasText(req.orgIndexCode())) cardObj.put("orgIndexCode", req.orgIndexCode().trim());
        cardObj.put("cardType", 1);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("startDate", start);
        body.put("endDate", end);
        body.put("cardList", List.of(cardObj));

        try {
            artemisClient.postArtemisData("/api/cis/v1/card/bindings", body);
            writeLog(req.personId(), req.personName(), "CARD_BIND", "绑定门禁卡 " + req.cardNo().trim(), "SUCCESS", "已绑定", null, null);
            return Map.of("cardNo", req.cardNo().trim(), "message", "门禁卡绑定成功");
        } catch (Exception e) {
            writeLog(req.personId(), req.personName(), "CARD_BIND", "绑定门禁卡 " + req.cardNo().trim() + " 失败", "FAILED", friendlyHikError(e.getMessage()), null, null);
            throw new BizException("绑定门禁卡失败：" + friendlyHikError(e.getMessage()));
        }
    }

    public Map<String, Object> unbindCard(CardUnbindReq req) {
        if (req == null || !StringUtils.hasText(req.personId()) || !StringUtils.hasText(req.cardNo())) {
            throw new BizException("缺少人员或卡号");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("cardNumber", req.cardNo().trim());
        body.put("personId", req.personId().trim());
        try {
            artemisClient.postArtemisData("/api/cis/v1/card/deletion", body);
            writeLog(req.personId(), req.personName(), "CARD_UNBIND", "退卡/解绑门禁卡 " + req.cardNo().trim(), "SUCCESS", "已解绑", null, null);
            return Map.of("cardNo", req.cardNo().trim(), "message", "门禁卡已退卡解绑");
        } catch (Exception e) {
            writeLog(req.personId(), req.personName(), "CARD_UNBIND", "解绑门禁卡失败", "FAILED", friendlyHikError(e.getMessage()), null, null);
            throw new BizException("解绑门禁卡失败：" + friendlyHikError(e.getMessage()));
        }
    }

    // =========================================================================
    // 3. 门禁点 + 电梯楼层权限授权、下发、冻结、恢复、回收
    // =========================================================================

    /** 构建海康 ACPS 统一的 resourceInfos 载荷（同时覆盖门禁点 door 与梯控楼层通道 floor） */
    public static List<Map<String, Object>> buildResourceInfos(List<ResourceRef> doors, List<ResourceRef> floors) {
        List<Map<String, Object>> list = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (doors != null) {
            for (ResourceRef d : doors) {
                if (d == null || !StringUtils.hasText(d.indexCode())) continue;
                String key = "door:" + d.indexCode().trim();
                if (!seen.add(key)) continue;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("resourceIndexCode", d.indexCode().trim());
                m.put("resourceType", "door");
                m.put("channelNos", List.of(parseChannelNo(d.channelNo())));
                list.add(m);
            }
        }
        if (floors != null) {
            for (ResourceRef f : floors) {
                if (f == null || !StringUtils.hasText(f.indexCode())) continue;
                String key = "floor:" + f.indexCode().trim();
                if (!seen.add(key)) continue;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("resourceIndexCode", f.indexCode().trim());
                m.put("resourceType", "floor");
                m.put("channelNos", List.of(parseChannelNo(f.channelNo())));
                list.add(m);
            }
        }
        return list;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> grantPermissions(GrantReq req) {
        return grantPermissionsWithMeta(req, null, null, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> grantPermissionsWithMeta(GrantReq req, Long orgRefId, String workerType, Integer inactivityExempt) {
        if (req == null || req.persons() == null || req.persons().isEmpty()) {
            throw new BizException("请至少选择一名授权人员");
        }
        List<ResourceRef> doors = req.doors() == null ? List.of() : req.doors().stream()
                .filter(d -> d != null && StringUtils.hasText(d.indexCode())).toList();
        List<ResourceRef> floors = req.floors() == null ? List.of() : req.floors().stream()
                .filter(f -> f != null && StringUtils.hasText(f.indexCode())).toList();
        if (doors.isEmpty() && floors.isEmpty()) {
            throw new BizException("请至少勾选一个门禁点或电梯受控楼层");
        }

        LocalDateTime startDt = parseLocalDateTime(req.startTime(), LocalDate.now().atStartOfDay());
        LocalDateTime endDt = parseLocalDateTime(req.endTime(), LocalDate.now().plusYears(1).atTime(23, 59, 59));
        if (!endDt.isAfter(startDt)) {
            throw new BizException("权限截止时间必须晚于生效时间");
        }

        List<String> personIds = req.persons().stream()
                .map(PersonBrief::personId).filter(StringUtils::hasText).map(String::trim).distinct().toList();
        if (personIds.isEmpty()) throw new BizException("所选人员缺少有效海康 personId");

        // 授权电梯楼层时，确保每位人员名下至少绑定一张虚拟梯控卡（DS-K1T770M 刷脸后需凭卡号联动 DS-K2210 梯控继电器）
        if (!floors.isEmpty()) {
            for (PersonBrief p : req.persons()) {
                if (p != null && StringUtils.hasText(p.personId())) {
                    autoBindVirtualCardIfMissing(p.personId().trim(), firstNonBlank(p.personName(), p.personId()),
                            p.orgIndexCode(), startDt.toLocalDate().toString(), endDt.toLocalDate().toString());
                }
            }
        }

        List<Map<String, Object>> resourceInfos = buildResourceInfos(doors, floors);
        HikPushResult pushRes = pushAuthConfigToHikvision(true, personIds, doors, floors, resourceInfos, startDt, endDt, req.pushImmediately());

        String doorsJson = writeJson(doors);
        String floorsJson = writeJson(floors);
        String doorNames = summarizeResources(doors, false);
        String floorNames = summarizeResources(floors, true);

        List<IotAccessGrant> saved = new ArrayList<>();
        for (PersonBrief p : req.persons()) {
            if (p == null || !StringUtils.hasText(p.personId())) continue;
            String pid = p.personId().trim();
            IotAccessGrant g = grantMapper.selectOne(new LambdaQueryWrapper<IotAccessGrant>()
                    .eq(IotAccessGrant::getPersonId, pid).last("LIMIT 1"));
            boolean isNew = (g == null);
            if (isNew) {
                g = new IotAccessGrant();
                g.setPersonId(pid);
                g.setLastPassTime(LocalDateTime.now());
            }
            g.setPersonName(firstNonBlank(p.personName(), g.getPersonName(), pid));
            g.setPhoneNo(firstNonBlank(p.phoneNo(), g.getPhoneNo()));
            g.setOrgIndexCode(firstNonBlank(p.orgIndexCode(), g.getOrgIndexCode()));
            g.setOrgName(firstNonBlank(p.orgName(), g.getOrgName()));
            if (orgRefId != null) {
                g.setOrgRefId(orgRefId);
            }
            if (StringUtils.hasText(workerType)) {
                g.setWorkerType(IotAccessGrant.WORKER_TEMP.equalsIgnoreCase(workerType.trim())
                        ? IotAccessGrant.WORKER_TEMP : IotAccessGrant.WORKER_REGULAR);
            } else if (!StringUtils.hasText(g.getWorkerType())) {
                g.setWorkerType(IotAccessGrant.WORKER_REGULAR);
            }
            if (inactivityExempt != null) {
                g.setInactivityExempt(inactivityExempt == 1 ? 1 : 0);
            } else if (g.getInactivityExempt() == null) {
                g.setInactivityExempt(0);
            }
            g.setTenantRefId(req.tenantRefId());
            g.setTenantName(trimOrNull(req.tenantName()));
            g.setDoorCodesJson(doorsJson);
            g.setDoorNames(doorNames);
            g.setFloorCodesJson(floorsJson);
            g.setFloorNames(floorNames);
            g.setStartTime(startDt);
            g.setEndTime(endDt);
            g.setStatus(IotAccessGrant.ST_ACTIVE);
            g.setAutoExpiredAt(null);
            g.setAutoExpireReason(null);
            if (g.getLastPassTime() == null) {
                g.setLastPassTime(LocalDateTime.now());
            }
            g.setLastSyncStatus(pushRes.syncStatus());
            g.setLastSyncMessage(pushRes.message());
            g.setLastConfigTaskId(pushRes.configTaskId());
            g.setLastDownloadTaskId(pushRes.downloadTaskId());
            g.setLastSyncTime(LocalDateTime.now());
            if (req.remark() != null) g.setRemark(req.remark().trim());

            if (isNew) grantMapper.insert(g);
            else grantMapper.updateById(g);
            saved.add(g);

            writeLog(pid, g.getPersonName(), isNew ? "GRANT" : "UPDATE",
                    "授权门禁(" + doors.size() + "个) + 梯控楼层(" + floors.size() + "通道)，有效期至 " + endDt.toLocalDate(),
                    pushRes.syncStatus(), pushRes.message(), pushRes.configTaskId(), pushRes.downloadTaskId());
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("count", saved.size());
        out.put("syncStatus", pushRes.syncStatus());
        out.put("message", pushRes.message());
        out.put("configTaskId", pushRes.configTaskId());
        out.put("downloadTaskId", pushRes.downloadTaskId());
        out.put("grants", saved);
        return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> freezeOrRevoke(FreezeRevokeReq req) {
        if (req == null || !StringUtils.hasText(req.personId())) {
            throw new BizException("缺少人员ID");
        }
        String pid = req.personId().trim();
        IotAccessGrant g = grantMapper.selectOne(new LambdaQueryWrapper<IotAccessGrant>()
                .eq(IotAccessGrant::getPersonId, pid).last("LIMIT 1"));
        if (g == null) {
            throw new BizException("未找到该人员的门禁梯控授权记录");
        }

        List<ResourceRef> doors = readResources(g.getDoorCodesJson());
        List<ResourceRef> floors = readResources(g.getFloorCodesJson());
        List<Map<String, Object>> resourceInfos = buildResourceInfos(doors, floors);

        HikPushResult pushRes = resourceInfos.isEmpty()
                ? new HikPushResult(IotAccessGrant.SYNC_SYNCED, "无已授权通道，已直接更新状态", null, null)
                : pushAuthConfigToHikvision(false, List.of(pid), doors, floors, resourceInfos, g.getStartTime(), g.getEndTime(), true);

        g.setStatus(req.permanentRevoke() ? IotAccessGrant.ST_REVOKED : IotAccessGrant.ST_FROZEN);
        if (req.permanentRevoke()) {
            g.setDoorCodesJson("[]");
            g.setDoorNames("");
            g.setFloorCodesJson("[]");
            g.setFloorNames("");
        }
        g.setLastSyncStatus(pushRes.syncStatus());
        g.setLastSyncMessage(pushRes.message());
        g.setLastConfigTaskId(pushRes.configTaskId());
        g.setLastDownloadTaskId(pushRes.downloadTaskId());
        g.setLastSyncTime(LocalDateTime.now());
        if (StringUtils.hasText(req.reason())) g.setRemark(req.reason().trim());
        grantMapper.updateById(g);

        String action = req.permanentRevoke() ? "REVOKE" : "FREEZE";
        String summary = (req.permanentRevoke() ? "回收全部门禁与梯控权限" : "冻结停用门禁与梯控权限（保留配置可一键恢复）")
                + (StringUtils.hasText(req.reason()) ? "；原因：" + req.reason().trim() : "");
        writeLog(pid, g.getPersonName(), action, summary, pushRes.syncStatus(), pushRes.message(),
                pushRes.configTaskId(), pushRes.downloadTaskId());

        return Map.of(
                "personId", pid,
                "status", g.getStatus(),
                "syncStatus", pushRes.syncStatus(),
                "message", pushRes.message(),
                "downloadTaskId", pushRes.downloadTaskId() == null ? "" : pushRes.downloadTaskId()
        );
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> restoreFrozen(String personId) {
        if (!StringUtils.hasText(personId)) throw new BizException("缺少人员ID");
        String pid = personId.trim();
        IotAccessGrant g = grantMapper.selectOne(new LambdaQueryWrapper<IotAccessGrant>()
                .eq(IotAccessGrant::getPersonId, pid).last("LIMIT 1"));
        if (g == null) throw new BizException("未找到授权记录");

        List<ResourceRef> doors = readResources(g.getDoorCodesJson());
        List<ResourceRef> floors = readResources(g.getFloorCodesJson());
        List<Map<String, Object>> resourceInfos = buildResourceInfos(doors, floors);
        if (resourceInfos.isEmpty()) {
            throw new BizException("该记录无可恢复的门禁/梯控通道，请重新配置权限");
        }

        LocalDateTime start = g.getStartTime() != null ? g.getStartTime() : LocalDate.now().atStartOfDay();
        LocalDateTime end = g.getEndTime() != null && g.getEndTime().isAfter(LocalDateTime.now())
                ? g.getEndTime() : LocalDate.now().plusYears(1).atTime(23, 59, 59);
        if (!floors.isEmpty()) {
            autoBindVirtualCardIfMissing(pid, firstNonBlank(g.getPersonName(), pid), g.getOrgIndexCode(),
                    start.toLocalDate().toString(), end.toLocalDate().toString());
        }
        HikPushResult pushRes = pushAuthConfigToHikvision(true, List.of(pid), doors, floors, resourceInfos, start, end, true);

        g.setStatus(IotAccessGrant.ST_ACTIVE);
        g.setStartTime(start);
        g.setEndTime(end);
        g.setLastPassTime(LocalDateTime.now());
        g.setAutoExpiredAt(null);
        g.setAutoExpireReason(null);
        g.setLastSyncStatus(pushRes.syncStatus());
        g.setLastSyncMessage(pushRes.message());
        g.setLastConfigTaskId(pushRes.configTaskId());
        g.setLastDownloadTaskId(pushRes.downloadTaskId());
        g.setLastSyncTime(LocalDateTime.now());
        grantMapper.updateById(g);

        writeLog(pid, g.getPersonName(), "RESTORE",
                "恢复门禁(" + doors.size() + "个) + 梯控(" + floors.size() + "通道)权限（重新计息未打卡天数）",
                pushRes.syncStatus(), pushRes.message(), pushRes.configTaskId(), pushRes.downloadTaskId());

        return Map.of(
                "personId", pid,
                "status", g.getStatus(),
                "syncStatus", pushRes.syncStatus(),
                "message", pushRes.message(),
                "downloadTaskId", pushRes.downloadTaskId() == null ? "" : pushRes.downloadTaskId()
        );
    }

    /**
     * 紧急一键批量恢复全部处于 AUTO_EXPIRED（未打卡自动失效）状态的人员权限：
     * 按相同门禁/梯控资源分组，每批最多 50 人打包调用海康 ACPS 硬件下发，秒级恢复误停人员。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> restoreAllAutoExpired() {
        List<IotAccessGrant> expired = grantMapper.selectList(new LambdaQueryWrapper<IotAccessGrant>()
                .eq(IotAccessGrant::getStatus, IotAccessGrant.ST_AUTO_EXPIRED)
                .orderByAsc(IotAccessGrant::getId));
        if (expired.isEmpty()) {
            return Map.of("restoredCount", 0, "batchCount", 0, "message", "当前没有处于「未打卡自动失效」状态的人员");
        }

        // 按完全相同的门禁+梯控通道配置聚合分组，极大减少海康下发任务次数
        Map<String, List<IotAccessGrant>> groups = new LinkedHashMap<>();
        for (IotAccessGrant g : expired) {
            String key = safe(g.getDoorCodesJson()) + "||" + safe(g.getFloorCodesJson());
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(g);
        }

        LocalDateTime now = LocalDateTime.now(CN_ZONE);
        int restoredCount = 0;
        int batchCount = 0;
        String lastMsg = "";
        final int batchSize = 100;

        for (List<IotAccessGrant> group : groups.values()) {
            IotAccessGrant sample = group.get(0);
            List<ResourceRef> doors = readResources(sample.getDoorCodesJson());
            List<ResourceRef> floors = readResources(sample.getFloorCodesJson());
            List<Map<String, Object>> resourceInfos = buildResourceInfos(doors, floors);

            for (int i = 0; i < group.size(); i += batchSize) {
                if (batchCount > 0) {
                    try {
                        Thread.sleep(250L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                }
                List<IotAccessGrant> chunk = group.subList(i, Math.min(i + batchSize, group.size()));
                List<String> pids = chunk.stream()
                        .map(IotAccessGrant::getPersonId)
                        .filter(StringUtils::hasText)
                        .distinct()
                        .toList();
                LocalDateTime start = LocalDate.now(CN_ZONE).atStartOfDay();
                LocalDateTime end = chunk.stream()
                        .map(IotAccessGrant::getEndTime)
                        .filter(t -> t != null && t.isAfter(now))
                        .max(LocalDateTime::compareTo)
                        .orElse(LocalDate.now(CN_ZONE).plusYears(1).atTime(23, 59, 59));

                HikPushResult pushRes = resourceInfos.isEmpty()
                        ? new HikPushResult(IotAccessGrant.SYNC_SYNCED, "无已配置通道，已恢复本地状态", null, null)
                        : pushAuthConfigToHikvision(true, pids, doors, floors, resourceInfos, start, end, true);
                batchCount++;
                lastMsg = pushRes.message();

                for (IotAccessGrant g : chunk) {
                    g.setStatus(IotAccessGrant.ST_ACTIVE);
                    g.setLastPassTime(now);
                    g.setAutoExpiredAt(null);
                    g.setAutoExpireReason(null);
                    g.setLastSyncStatus(pushRes.syncStatus());
                    g.setLastSyncMessage("紧急批量恢复：" + pushRes.message());
                    g.setLastConfigTaskId(pushRes.configTaskId());
                    g.setLastDownloadTaskId(pushRes.downloadTaskId());
                    g.setLastSyncTime(now);
                    grantMapper.updateById(g);
                    restoredCount++;
                }
            }
        }

        String summary = "已一键恢复 " + restoredCount + " 名自动失效人员权限（分 " + batchCount + " 批下发至门禁/梯控设备）。" + lastMsg;
        writeLog("BATCH_RESTORE", "全部自动失效人员", "RESTORE", summary, IotAccessGrant.SYNC_SYNCED, lastMsg, null, null);
        return Map.of(
                "restoredCount", restoredCount,
                "batchCount", batchCount,
                "message", summary
        );
    }

    /**
     * 单台电梯（如 12 号电梯）一键重发全员权限：
     * 找出所有授权包含该电梯楼层的在权人员，按楼层组合分组顺序节流下发至该梯 DS-K2210 主机及配对的 DS-K1T770M 轿厢人脸机。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> resyncSingleElevator(String elevatorIndexCode) {
        if (!StringUtils.hasText(elevatorIndexCode)) throw new BizException("缺少梯控主机编码");
        String targetCode = elevatorIndexCode.trim();

        // 查询该电梯主机名称与配对人脸终端
        String elevatorName = targetCode;
        try {
            JsonNode ecsData = artemisClient.postArtemisData("/api/resource/v2/ecsDevice/search", Map.of("pageNo", 1, "pageSize", 200));
            JsonNode list = ecsData == null ? null : ecsData.get("list");
            if (list != null && list.isArray()) {
                for (JsonNode n : list) {
                    if (targetCode.equals(text(n, "indexCode"))) {
                        elevatorName = firstNonBlank(text(n, "name"), targetCode);
                        break;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        Integer targetElevNo = extractElevatorNumber(elevatorName);

        // 筛选所有包含该梯楼层权限的在权人员，按楼层通道集合分组打包下发
        List<IotAccessGrant> activeGrants = grantMapper.selectList(new LambdaQueryWrapper<IotAccessGrant>()
                .eq(IotAccessGrant::getStatus, IotAccessGrant.ST_ACTIVE));
        Map<String, List<IotAccessGrant>> grouped = new LinkedHashMap<>();
        Map<String, List<ResourceRef>> floorsByKey = new LinkedHashMap<>();

        for (IotAccessGrant g : activeGrants) {
            List<ResourceRef> allFloors = readResources(g.getFloorCodesJson());
            List<ResourceRef> matchedFloors = allFloors.stream()
                    .filter(f -> f != null && (targetCode.equals(safe(f.parentIndexCode()).trim())
                            || (targetElevNo != null && targetElevNo.equals(extractElevatorNumber(f.elevatorName())))))
                    .toList();
            if (matchedFloors.isEmpty()) continue;
            String key = matchedFloors.stream()
                    .map(f -> String.valueOf(f.floorNo() != null ? f.floorNo() : parseChannelNo(f.channelNo())))
                    .distinct().sorted().collect(Collectors.joining(","));
            grouped.computeIfAbsent(key, k -> new ArrayList<>()).add(g);
            floorsByKey.putIfAbsent(key, matchedFloors);
        }

        if (grouped.isEmpty()) {
            return Map.of("elevatorName", elevatorName, "personCount", 0, "batchCount", 0,
                    "message", "台账中暂无配置「" + elevatorName + "」楼层权限的在权人员");
        }

        LocalDateTime now = LocalDateTime.now(CN_ZONE);
        int totalPersons = 0;
        int batchCount = 0;
        String lastMsg = "";
        final int batchSize = 100;

        for (Map.Entry<String, List<IotAccessGrant>> entry : grouped.entrySet()) {
            List<IotAccessGrant> group = entry.getValue();
            List<ResourceRef> targetFloors = floorsByKey.get(entry.getKey());
            List<Map<String, Object>> resourceInfos = buildResourceInfos(List.of(), targetFloors);

            for (int i = 0; i < group.size(); i += batchSize) {
                if (batchCount > 0) {
                    try {
                        Thread.sleep(300L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                }
                List<IotAccessGrant> chunk = group.subList(i, Math.min(i + batchSize, group.size()));
                List<String> pids = chunk.stream().map(IotAccessGrant::getPersonId).filter(StringUtils::hasText).distinct().toList();
                LocalDateTime start = LocalDate.now(CN_ZONE).atStartOfDay();
                LocalDateTime end = chunk.stream().map(IotAccessGrant::getEndTime)
                        .filter(t -> t != null && t.isAfter(now)).max(LocalDateTime::compareTo)
                        .orElse(LocalDate.now(CN_ZONE).plusYears(1).atTime(23, 59, 59));

                HikPushResult pushRes = pushAuthConfigToHikvision(true, pids, List.of(), targetFloors, resourceInfos, start, end, true);
                totalPersons += pids.size();
                batchCount++;
                lastMsg = pushRes.message();
            }
        }

        String msg = "已向「" + elevatorName + "」及配对人脸终端重发 " + totalPersons + " 人权限（分 " + batchCount + " 批）。" + lastMsg;
        writeLog(targetCode, elevatorName, "ELEVATOR_RESYNC", msg, IotAccessGrant.SYNC_SYNCED, lastMsg, null, null);
        return Map.of("elevatorName", elevatorName, "personCount", totalPersons, "batchCount", batchCount, "message", msg);
    }

    /**
     * 一键现场诊断（支持按人员姓名如「王木宗」或单台梯控主机如「12号电梯」排查按不了电梯的真实原因）。
     */
    public Map<String, Object> diagnose(String personName, String elevatorIndexCode) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<String> findings = new ArrayList<>();

        if (StringUtils.hasText(personName)) {
            String kw = personName.trim();
            List<Map<String, Object>> matchedPersons = new ArrayList<>();
            // 1. 查海康人员库
            try {
                JsonNode pData = artemisClient.postArtemisData("/api/resource/v2/person/advance/personList",
                        Map.of("pageNo", 1, "pageSize", 20, "personName", kw));
                JsonNode pList = pData == null ? null : pData.get("list");
                if (pList != null && pList.isArray()) {
                    for (JsonNode n : pList) {
                        String pid = text(n, "personId");
                        int faceNum = n.path("faceNum").asInt(0);
                        Map<String, Object> pm = new LinkedHashMap<>();
                        pm.put("personId", pid);
                        pm.put("personName", text(n, "personName"));
                        pm.put("phoneNo", text(n, "phoneNo"));
                        pm.put("orgName", firstNonBlank(formatPath(text(n, "orgPathName")), text(n, "orgName")));
                        pm.put("faceNum", faceNum);

                        List<Map<String, Object>> cards = listPersonCards(pid);
                        pm.put("cards", cards);
                        pm.put("cardCount", cards.size());

                        IotAccessGrant grant = grantMapper.selectOne(new LambdaQueryWrapper<IotAccessGrant>()
                                .eq(IotAccessGrant::getPersonId, pid).last("LIMIT 1"));
                        if (grant != null) {
                            List<ResourceRef> doors = readResources(grant.getDoorCodesJson());
                            List<ResourceRef> floors = readResources(grant.getFloorCodesJson());
                            pm.put("grantStatus", grant.getStatus());
                            pm.put("doorCount", doors.size());
                            pm.put("doorNames", safe(grant.getDoorNames()));
                            pm.put("floorCount", floors.size());
                            pm.put("floorNames", safe(grant.getFloorNames()));
                            pm.put("lastPassTime", grant.getLastPassTime() != null ? grant.getLastPassTime().format(LOCAL_DT) : "");
                            pm.put("lastSyncStatus", safe(grant.getLastSyncStatus()));
                            pm.put("lastSyncMessage", safe(grant.getLastSyncMessage()));
                            pm.put("endTime", grant.getEndTime() != null ? grant.getEndTime().format(LOCAL_DT) : "");

                            if (!IotAccessGrant.ST_ACTIVE.equals(grant.getStatus())) {
                                findings.add("【" + pm.get("personName") + "】台账权限状态为「" + grant.getStatus() + "」，需点击恢复权限");
                            }
                            if (floors.isEmpty()) {
                                findings.add("【" + pm.get("personName") + "】台账未配置任何电梯楼层（组织路径未含楼层号），请点「编辑」勾选其楼层并保存下发！");
                            }
                        } else {
                            pm.put("grantStatus", "NO_GRANT");
                            findings.add("【" + pm.get("personName") + "】在本地授权台账中无记录，请先配置门禁与电梯楼层权限并下发");
                        }

                        if (faceNum <= 0) {
                            findings.add("【" + pm.get("personName") + "】海康人员库未录入人脸照片（faceNum=0），无法在电梯刷脸");
                        }
                        if (cards.isEmpty()) {
                            findings.add("【" + pm.get("personName") + "】未绑定门禁/虚拟梯控卡，DS-K1T770M 刷脸后无法联动 DS-K2210 梯控按钮（点击编辑重新下发即可自动补卡）");
                        }

                        // 查海康 ACPS 最近下发通道状态
                        List<Map<String, Object>> hikRecords = queryHikDownloadRecordsForPerson(pid);
                        pm.put("hikDownloadRecords", hikRecords);
                        long failedRecs = hikRecords.stream().filter(r -> !Boolean.TRUE.equals(r.get("ok"))).count();
                        if (failedRecs > 0) {
                            findings.add("【" + pm.get("personName") + "】在海康有 " + failedRecs + " 条设备下发失败/异常记录，建议点「编辑 → 保存并下发」或对对应电梯点「重发本梯全员权限」");
                        }
                        matchedPersons.add(pm);
                    }
                }
            } catch (Exception e) {
                findings.add("查询海康人员档案异常：" + friendlyHikError(e.getMessage()));
            }
            if (matchedPersons.isEmpty()) {
                findings.add("海康人员库未查到姓名包含「" + kw + "」的人员");
            }
            out.put("persons", matchedPersons);
        }

        if (StringUtils.hasText(elevatorIndexCode)) {
            String targetCode = elevatorIndexCode.trim();
            Map<String, Object> elevDiag = new LinkedHashMap<>();
            elevDiag.put("elevatorIndexCode", targetCode);
            try {
                JsonNode ecsData = artemisClient.postArtemisData("/api/resource/v2/ecsDevice/search", Map.of("pageNo", 1, "pageSize", 200));
                String elevName = targetCode;
                if (ecsData != null && ecsData.has("list")) {
                    for (JsonNode n : ecsData.get("list")) {
                        if (targetCode.equals(text(n, "indexCode"))) {
                            elevName = firstNonBlank(text(n, "name"), targetCode);
                            break;
                        }
                    }
                }
                elevDiag.put("elevatorName", elevName);
                Integer elevNo = extractElevatorNumber(elevName);
                elevDiag.put("parsedElevatorNo", elevNo);

                // 检查是否成功配对到电梯轿厢人脸机 DS-K1T770M
                List<Map<String, Object>> pairedDoors = new ArrayList<>();
                JsonNode doorData = artemisClient.postArtemisData("/api/resource/v2/door/search", Map.of("pageNo", 1, "pageSize", 200));
                if (doorData != null && doorData.has("list") && elevNo != null) {
                    for (JsonNode n : doorData.get("list")) {
                        String dn = text(n, "name");
                        if (elevNo.equals(extractElevatorNumber(dn))) {
                            pairedDoors.add(Map.of(
                                    "doorName", dn,
                                    "doorIndexCode", text(n, "indexCode"),
                                    "acsDeviceIndexCode", text(n, "parentIndexCode")
                            ));
                        }
                    }
                }
                elevDiag.put("pairedFaceTerminals", pairedDoors);
                if (pairedDoors.isEmpty()) {
                    findings.add("【" + elevName + "】未匹配到对应轿厢人脸机（DS-K1T770M），请检查海康中该电梯人脸机命名是否包含电梯编号");
                }

                // 统计台账中有权人员数
                final Integer finalElevNo = elevNo;
                long grantedCount = grantMapper.selectList(new LambdaQueryWrapper<IotAccessGrant>()
                                .eq(IotAccessGrant::getStatus, IotAccessGrant.ST_ACTIVE))
                        .stream()
                        .filter(g -> readResources(g.getFloorCodesJson()).stream()
                                .anyMatch(f -> targetCode.equals(safe(f.parentIndexCode()).trim())
                                        || (finalElevNo != null && finalElevNo.equals(extractElevatorNumber(f.elevatorName())))))
                        .count();
                elevDiag.put("activeGrantedPersonCount", grantedCount);

                // 查海康该梯控主机最近的 ACPS 下发通道记录
                elevDiag.put("channelRecords", queryHikChannelDownloadRecords(targetCode));
            } catch (Exception e) {
                findings.add("诊断电梯异常：" + friendlyHikError(e.getMessage()));
            }
            out.put("elevator", elevDiag);
        }

        if (findings.isEmpty()) {
            findings.add("档案、人脸、虚拟梯控卡与台账楼层均正常；若现场仍偶发按不了，可点击「重发本梯全员权限」或对该人员点「编辑 → 保存并下发」强制覆盖硬件缓存。");
        }
        out.put("findings", findings);
        return out;
    }

    private List<Map<String, Object>> queryHikDownloadRecordsForPerson(String personId) {
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            JsonNode data = artemisClient.postArtemisData("/api/acps/v1/download_record/person/detail/search",
                    Map.of("pageNo", 1, "pageSize", 50, "personIds", List.of(personId)));
            JsonNode list = data == null ? null : data.get("list");
            if (list != null && list.isArray()) {
                for (JsonNode n : list) {
                    int st = n.path("downloadResult").asInt(n.path("personStatus").asInt(-1));
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("resourceName", firstNonBlank(text(n, "resourceName"), text(n, "resourceIndexCode")));
                    m.put("resourceType", text(n, "resourceType"));
                    m.put("status", st);
                    m.put("ok", st == 0 || st == 1);
                    m.put("errorCode", text(n, "errorCode"));
                    m.put("downloadTime", text(n, "downloadTime"));
                    out.add(m);
                }
            }
        } catch (Exception e) {
            log.debug("查询人员海康下发记录降级跳过: {}", e.getMessage());
        }
        return out;
    }

    private List<Map<String, Object>> queryHikChannelDownloadRecords(String resourceIndexCode) {
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            JsonNode data = artemisClient.postArtemisData("/api/acps/v1/download_record/channel/list/search",
                    Map.of("pageNo", 1, "pageSize", 20, "resourceIndexCodes", List.of(resourceIndexCode)));
            JsonNode list = data == null ? null : data.get("list");
            if (list != null && list.isArray()) {
                for (JsonNode n : list) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("resourceName", firstNonBlank(text(n, "resourceName"), resourceIndexCode));
                    m.put("channelNo", text(n, "channelNo"));
                    m.put("downloadResult", n.path("downloadResult").asInt(-1));
                    m.put("errorCode", text(n, "errorCode"));
                    m.put("downloadTime", text(n, "downloadTime"));
                    out.add(m);
                }
            }
        } catch (Exception e) {
            log.debug("查询梯控通道下发记录降级跳过: {}", e.getMessage());
        }
        return out;
    }

    /** 连续 N 天未打卡自动失效：从海康移除通行权限并置为 AUTO_EXPIRED（保留原配置可一键恢复） */
    @Transactional(rollbackFor = Exception.class)
    public void autoExpireInactiveGrant(IotAccessGrant g, int thresholdDays) {
        if (g == null || !StringUtils.hasText(g.getPersonId())) return;
        List<ResourceRef> doors = readResources(g.getDoorCodesJson());
        List<ResourceRef> floors = readResources(g.getFloorCodesJson());
        List<Map<String, Object>> resourceInfos = buildResourceInfos(doors, floors);

        HikPushResult pushRes = resourceInfos.isEmpty()
                ? new HikPushResult(IotAccessGrant.SYNC_SYNCED, "无已授权通道，已标记失效", null, null)
                : pushAuthConfigToHikvision(false, List.of(g.getPersonId()), doors, floors, resourceInfos, g.getStartTime(), g.getEndTime(), true);

        String reason = "连续 " + thresholdDays + " 天未打卡自动失效（需在系统点击恢复后继续通行）";
        g.setStatus(IotAccessGrant.ST_AUTO_EXPIRED);
        g.setAutoExpiredAt(LocalDateTime.now());
        g.setAutoExpireReason(reason);
        g.setLastSyncStatus(pushRes.syncStatus());
        g.setLastSyncMessage(pushRes.message());
        g.setLastConfigTaskId(pushRes.configTaskId());
        g.setLastDownloadTaskId(pushRes.downloadTaskId());
        g.setLastSyncTime(LocalDateTime.now());
        grantMapper.updateById(g);

        writeLog(g.getPersonId(), g.getPersonName(), "AUTO_EXPIRE", reason,
                pushRes.syncStatus(), pushRes.message(), pushRes.configTaskId(), pushRes.downloadTaskId());
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> updateGrantPolicy(String personId, String workerType, Integer inactivityExempt) {
        if (!StringUtils.hasText(personId)) throw new BizException("缺少人员ID");
        IotAccessGrant g = grantMapper.selectOne(new LambdaQueryWrapper<IotAccessGrant>()
                .eq(IotAccessGrant::getPersonId, personId.trim()).last("LIMIT 1"));
        if (g == null) throw new BizException("未找到该人员授权记录");
        if (StringUtils.hasText(workerType)) {
            g.setWorkerType(IotAccessGrant.WORKER_TEMP.equalsIgnoreCase(workerType.trim())
                    ? IotAccessGrant.WORKER_TEMP : IotAccessGrant.WORKER_REGULAR);
        }
        if (inactivityExempt != null) {
            g.setInactivityExempt(inactivityExempt == 1 ? 1 : 0);
        }
        grantMapper.updateById(g);
        return Map.of("personId", g.getPersonId(), "workerType", g.getWorkerType(), "inactivityExempt", g.getInactivityExempt());
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> batchTenantAction(TenantActionReq req, boolean freeze) {
        if (req == null || req.tenantRefId() == null) throw new BizException("请选择入驻企业");
        String targetStatus = freeze ? IotAccessGrant.ST_ACTIVE : IotAccessGrant.ST_FROZEN;
        List<IotAccessGrant> rows = grantMapper.selectList(new LambdaQueryWrapper<IotAccessGrant>()
                .eq(IotAccessGrant::getTenantRefId, req.tenantRefId())
                .eq(IotAccessGrant::getStatus, targetStatus));
        if (rows.isEmpty()) {
            throw new BizException(freeze ? "该企业当前没有生效中的门禁/梯控授权人员" : "该企业当前没有已冻结的授权人员");
        }
        int ok = 0;
        String lastMsg = "";
        for (IotAccessGrant g : rows) {
            Map<String, Object> r = freeze
                    ? freezeOrRevoke(new FreezeRevokeReq(g.getPersonId(), false, req.reason()))
                    : restoreFrozen(g.getPersonId());
            ok++;
            lastMsg = String.valueOf(r.getOrDefault("message", ""));
        }
        return Map.of("count", ok, "message", (freeze ? "已批量冻结 " : "已批量恢复 ") + ok + " 名企业人员权限。" + lastMsg);
    }

    public Map<String, Object> queryDownloadProgress(String taskId) {
        if (!StringUtils.hasText(taskId)) throw new BizException("缺少下发任务ID");
        try {
            JsonNode data = artemisClient.postArtemisData("/api/acps/v1/authDownload/task/progress",
                    Map.of("taskId", taskId.trim()));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("taskId", taskId.trim());
            out.put("isDownloadFinished", data != null && data.path("isDownloadFinished").asBoolean(false));
            out.put("totalPercent", data != null ? data.path("totalPercent").asInt(0) : 0);
            out.put("leftTime", data != null ? data.path("leftTime").asInt(0) : 0);
            out.put("raw", data);
            return out;
        } catch (Exception e) {
            throw new BizException("查询海康设备下发进度失败：" + friendlyHikError(e.getMessage()));
        }
    }

    public List<Map<String, Object>> queryPersonHikAuthItems(String personId) {
        if (!StringUtils.hasText(personId)) return List.of();
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            JsonNode data = artemisClient.postArtemisData("/api/acps/v1/auth_item/list/search",
                    Map.of("pageNo", 1, "pageSize", 200, "personIds", List.of(personId.trim())));
            JsonNode list = data == null ? null : data.get("list");
            if (list != null && list.isArray()) {
                for (JsonNode n : list) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("resourceIndexCode", text(n, "resourceIndexCode"));
                    item.put("resourceName", text(n, "resourceName"));
                    item.put("resourceType", text(n, "resourceType"));
                    item.put("channelNo", text(n, "channelNo"));
                    item.put("startTime", text(n, "startTime"));
                    item.put("endTime", text(n, "endTime"));
                    out.add(item);
                }
            }
        } catch (Exception e) {
            log.debug("查询海康人员实时权限项失败: {}", e.getMessage());
        }
        return out;
    }

    // =========================================================================
    // 4. 台账查询、入驻企业楼层快捷预设、审计日志
    // =========================================================================

    public List<Map<String, Object>> listGrants(String keyword, String status, Long tenantRefId) {
        return listGrants(keyword, status, tenantRefId, null, null);
    }

    public List<Map<String, Object>> listGrants(String keyword, String status, Long tenantRefId, Long orgRefId) {
        return listGrants(keyword, status, tenantRefId, orgRefId, null);
    }

    public List<Map<String, Object>> listGrants(String keyword, String status, Long tenantRefId, Long orgRefId, String hikOrgIndexCode) {
        Set<Long> orgIds = orgRefId == null ? Set.of() : Set.of(orgRefId);
        Set<String> hikCodes = StringUtils.hasText(hikOrgIndexCode) ? Set.of(hikOrgIndexCode.trim()) : Set.of();
        return listGrantsInOrgScope(keyword, status, tenantRefId, orgIds, hikCodes);
    }

    public List<Map<String, Object>> listGrantsInOrgScope(String keyword,
                                                          String status,
                                                          Long tenantRefId,
                                                          Collection<Long> orgRefIds,
                                                          Collection<String> hikOrgIndexCodes) {
        LambdaQueryWrapper<IotAccessGrant> qw = new LambdaQueryWrapper<IotAccessGrant>()
                .eq(StringUtils.hasText(status) && !"ALL".equalsIgnoreCase(status), IotAccessGrant::getStatus, status)
                .eq(tenantRefId != null, IotAccessGrant::getTenantRefId, tenantRefId)
                .orderByDesc(IotAccessGrant::getLastSyncTime)
                .orderByDesc(IotAccessGrant::getId);
        List<Long> cleanIds = orgRefIds == null ? List.of() : orgRefIds.stream().filter(Objects::nonNull).distinct().toList();
        List<String> cleanCodes = hikOrgIndexCodes == null ? List.of() : hikOrgIndexCodes.stream()
                .filter(StringUtils::hasText).map(String::trim).distinct().toList();
        if (!cleanIds.isEmpty() && !cleanCodes.isEmpty()) {
            qw.and(w -> w.in(IotAccessGrant::getOrgRefId, cleanIds).or().in(IotAccessGrant::getOrgIndexCode, cleanCodes));
        } else if (!cleanIds.isEmpty()) {
            qw.in(IotAccessGrant::getOrgRefId, cleanIds);
        } else if (!cleanCodes.isEmpty()) {
            qw.in(IotAccessGrant::getOrgIndexCode, cleanCodes);
        }
        List<IotAccessGrant> rows = grantMapper.selectList(qw);
        String kw = StringUtils.hasText(keyword) ? keyword.trim().toLowerCase(Locale.ROOT) : "";
        List<Map<String, Object>> out = new ArrayList<>();
        for (IotAccessGrant g : rows) {
            if (!kw.isEmpty()) {
                String hay = (safe(g.getPersonName()) + " " + safe(g.getPhoneNo()) + " " + safe(g.getTenantName())
                        + " " + safe(g.getOrgName()) + " " + safe(g.getDoorNames()) + " " + safe(g.getFloorNames())).toLowerCase(Locale.ROOT);
                if (!hay.contains(kw)) continue;
            }
            List<ResourceRef> doors = readResources(g.getDoorCodesJson());
            List<ResourceRef> floors = readResources(g.getFloorCodesJson());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", g.getId());
            m.put("personId", g.getPersonId());
            m.put("personName", g.getPersonName());
            m.put("phoneNo", safe(g.getPhoneNo()));
            m.put("orgIndexCode", safe(g.getOrgIndexCode()));
            m.put("orgName", safe(g.getOrgName()));
            m.put("orgRefId", g.getOrgRefId());
            m.put("tenantRefId", g.getTenantRefId());
            m.put("tenantName", safe(g.getTenantName()));
            m.put("workerType", StringUtils.hasText(g.getWorkerType()) ? g.getWorkerType() : IotAccessGrant.WORKER_REGULAR);
            m.put("inactivityExempt", Integer.valueOf(1).equals(g.getInactivityExempt()) ? 1 : 0);
            m.put("doors", doors);
            m.put("doorCount", doors.size());
            m.put("doorNames", safe(g.getDoorNames()));
            m.put("floors", floors);
            m.put("floorCount", floors.size());
            m.put("floorNames", safe(g.getFloorNames()));
            m.put("startTime", g.getStartTime() != null ? g.getStartTime().format(LOCAL_DT) : "");
            m.put("endTime", g.getEndTime() != null ? g.getEndTime().format(LOCAL_DT) : "");
            m.put("lastPassTime", g.getLastPassTime() != null ? g.getLastPassTime().format(LOCAL_DT) : "");
            m.put("autoExpiredAt", g.getAutoExpiredAt() != null ? g.getAutoExpiredAt().format(LOCAL_DT) : "");
            m.put("autoExpireReason", safe(g.getAutoExpireReason()));
            m.put("status", g.getStatus());
            m.put("lastSyncStatus", g.getLastSyncStatus());
            m.put("lastSyncMessage", safe(g.getLastSyncMessage()));
            m.put("lastConfigTaskId", safe(g.getLastConfigTaskId()));
            m.put("lastDownloadTaskId", safe(g.getLastDownloadTaskId()));
            m.put("lastSyncTime", g.getLastSyncTime() != null ? g.getLastSyncTime().format(LOCAL_DT) : "");
            m.put("remark", safe(g.getRemark()));
            out.add(m);
        }
        return out;
    }

    public List<IotAccessGrantLog> listLogs(String personId, int limit) {
        int safeLimit = Math.min(Math.max(10, limit), 200);
        return logMapper.selectList(new LambdaQueryWrapper<IotAccessGrantLog>()
                .eq(StringUtils.hasText(personId), IotAccessGrantLog::getPersonId, personId)
                .orderByDesc(IotAccessGrantLog::getId)
                .last("LIMIT " + safeLimit));
    }

    /** 园区入驻企业 -> 推荐受控楼层 + 合同到期日（用于门禁梯控按企业一键授权） */
    public List<Map<String, Object>> listTenantPresets() {
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            List<Map<String, Object>> tenants = jdbc.queryForList("""
                    SELECT t.id, t.name, t.room_names,
                           (SELECT MAX(c.end_date) FROM biz_contract c
                            WHERE c.tenant_ref_id = t.id AND c.deleted = 0 AND c.status = 5) AS contract_end_date
                    FROM biz_tenant t
                    WHERE t.deleted = 0
                    ORDER BY t.id ASC
                    """);
            for (Map<String, Object> t : tenants) {
                Long id = t.get("id") == null ? null : ((Number) t.get("id")).longValue();
                String name = t.get("name") == null ? "" : String.valueOf(t.get("name"));
                String roomNames = t.get("room_names") == null ? "" : String.valueOf(t.get("room_names"));
                List<Integer> floors = extractFloorsFromRoomNames(roomNames);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("tenantId", id);
                m.put("tenantName", name);
                m.put("roomNames", roomNames);
                m.put("recommendedFloors", floors);
                m.put("contractEndDate", t.get("contract_end_date") != null ? String.valueOf(t.get("contract_end_date")) : "");
                out.add(m);
            }
        } catch (Exception e) {
            log.debug("加载企业楼层预设失败: {}", e.getMessage());
        }
        return out;
    }

    public static List<Integer> extractFloorsFromRoomNames(String roomNames) {
        Set<Integer> floors = new TreeSet<>();
        floors.add(1); // 1楼大堂/出入口默认必通
        if (StringUtils.hasText(roomNames)) {
            Matcher m1 = ROOM_FLOOR_PATTERN.matcher(roomNames);
            while (m1.find()) {
                floors.add(Integer.parseInt(m1.group(1)));
            }
            Matcher m2 = CN_FLOOR_PATTERN.matcher(roomNames);
            while (m2.find()) {
                floors.add(Integer.parseInt(m2.group(1)));
            }
            Matcher m3 = CN_CHAR_FLOOR_PATTERN.matcher(roomNames);
            while (m3.find()) {
                int f = chineseDigitToFloor(m3.group(1));
                if (f > 0) floors.add(f);
            }
        }
        return new ArrayList<>(floors);
    }

    static List<Integer> inferFloorsFromOrgPath(String orgPath, List<Integer> allFloors) {
        if (!StringUtils.hasText(orgPath)) return List.of();
        if (orgPath.contains("物业") || orgPath.contains("管理层") || orgPath.contains("全楼层")) {
            return allFloors.isEmpty() ? List.of(1, 2, 3, 4, 5, 6, 7, 8) : allFloors;
        }
        Set<Integer> found = new TreeSet<>();
        // 1. 数字区间，如 1-2楼、2~3F、1至3层
        Matcher mRange = FLOOR_RANGE_PATTERN.matcher(orgPath);
        while (mRange.find()) {
            int a = Integer.parseInt(mRange.group(1));
            int b = Integer.parseInt(mRange.group(2));
            for (int f = Math.min(a, b); f <= Math.max(a, b); f++) found.add(f);
        }
        // 2. 中文区间，如 一至三楼、二-三层
        Matcher mCnRange = CN_CHAR_FLOOR_RANGE_PATTERN.matcher(orgPath);
        while (mCnRange.find()) {
            int a = chineseDigitToFloor(mCnRange.group(1));
            int b = chineseDigitToFloor(mCnRange.group(2));
            if (a > 0 && b > 0) {
                for (int f = Math.min(a, b); f <= Math.max(a, b); f++) found.add(f);
            }
        }
        // 3. 多楼层列表，如 1、2楼、2/3楼、1,2,3F
        Matcher mList = FLOOR_LIST_PATTERN.matcher(orgPath);
        while (mList.find()) {
            String seq = mList.group(1);
            for (int i = 0; i < seq.length(); i++) {
                char c = seq.charAt(i);
                if (c >= '1' && c <= '9') found.add(c - '0');
            }
        }
        // 4. 中文多楼层，如 二、三楼、一二楼
        Matcher mCnList = CN_CHAR_FLOOR_LIST_PATTERN.matcher(orgPath);
        while (mCnList.find()) {
            String seq = mCnList.group(1);
            for (int i = 0; i < seq.length(); i++) {
                int f = chineseDigitToFloor(String.valueOf(seq.charAt(i)));
                if (f > 0) found.add(f);
            }
        }
        // 5. 单楼层，如 6楼 / 6F / 六楼
        Matcher mDigit = CN_FLOOR_PATTERN.matcher(orgPath);
        while (mDigit.find()) {
            found.add(Integer.parseInt(mDigit.group(1)));
        }
        Matcher mCn = CN_CHAR_FLOOR_PATTERN.matcher(orgPath);
        while (mCn.find()) {
            int f = chineseDigitToFloor(mCn.group(1));
            if (f > 0) found.add(f);
        }
        // 6. 房间号，如 102 / 201 / 602
        Matcher mRoom = ROOM_FLOOR_PATTERN.matcher(orgPath);
        while (mRoom.find()) {
            found.add(Integer.parseInt(mRoom.group(1)));
        }
        if (found.isEmpty()) return List.of();
        found.add(1); // 1楼大堂必通
        return new ArrayList<>(found);
    }

    static String inferWorkerTypeFromOrgPath(String orgPath) {
        if (StringUtils.hasText(orgPath) && (orgPath.contains("临时") || orgPath.contains("外包") || orgPath.contains("兼职"))) {
            return IotAccessGrant.WORKER_TEMP;
        }
        return IotAccessGrant.WORKER_REGULAR;
    }

    /**
     * 找出海康组织树中「下级已按楼层拆分子组织」的上级组织编码集合（例如：云山快仓下分了 1楼/2楼/3楼/6楼/7楼）。
     * 用于严格按海康子组织分配楼层，防止把整家租户的全部楼层错发给某个单一楼层或无楼层子组织。
     */
    static Set<String> findParentOrgsWithFloorChildren(Collection<OrgItem> orgs, List<Integer> allFloorNos) {
        Set<String> parents = new HashSet<>();
        if (orgs == null) return parents;
        for (OrgItem o : orgs) {
            if (!StringUtils.hasText(o.parentOrgIndexCode())) continue;
            if (!inferFloorsFromOrgPath(o.orgName(), allFloorNos).isEmpty()) {
                parents.add(o.parentOrgIndexCode().trim());
            }
        }
        return parents;
    }

    private static int chineseDigitToFloor(String ch) {
        return switch (ch) {
            case "一" -> 1;
            case "二" -> 2;
            case "三" -> 3;
            case "四" -> 4;
            case "五" -> 5;
            case "六" -> 6;
            case "七" -> 7;
            case "八" -> 8;
            case "九" -> 9;
            default -> 0;
        };
    }

    /**
     * 一键从海康存量库迁入全部人员档案、虚拟卡有效期、人脸状态与智能识别的门禁/梯控楼层台账（仅落库建台账，不改动现场硬件）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> importExistingFromHikvision(boolean overwriteExisting) {
        // 1. 拉取组织、门禁点、梯控主机与楼层通道
        List<OrgItem> hikOrgList = listOrgs();
        Map<String, OrgItem> orgMap = new HashMap<>();
        for (OrgItem o : hikOrgList) {
            orgMap.put(o.orgIndexCode(), o);
        }

        List<ResourceRef> gateDoors = new ArrayList<>();
        List<ResourceRef> officeDoors = new ArrayList<>();
        try {
            JsonNode doorData = artemisClient.postArtemisData("/api/resource/v2/door/search", Map.of("pageNo", 1, "pageSize", 200));
            JsonNode doorList = doorData == null ? null : doorData.get("list");
            if (doorList != null && doorList.isArray()) {
                for (JsonNode n : doorList) {
                    String name = text(n, "name");
                    if (extractElevatorNumber(name) != null) continue;
                    ResourceRef ref = new ResourceRef(
                            text(n, "indexCode"),
                            name,
                            firstNonBlank(text(n, "channelNo"), "1"),
                            null,
                            text(n, "parentIndexCode"),
                            null
                    );
                    if (name.contains("物业")) officeDoors.add(ref);
                    else gateDoors.add(ref);
                }
            }
        } catch (Exception e) {
            log.warn("迁入存量时拉取门禁点失败: {}", e.getMessage());
        }
        List<ResourceRef> allGateAndOfficeDoors = new ArrayList<>(gateDoors);
        allGateAndOfficeDoors.addAll(officeDoors);

        Map<String, String> elevatorNameMap = new HashMap<>();
        try {
            JsonNode ecsData = artemisClient.postArtemisData("/api/resource/v2/ecsDevice/search", Map.of("pageNo", 1, "pageSize", 200));
            JsonNode ecsList = ecsData == null ? null : ecsData.get("list");
            if (ecsList != null && ecsList.isArray()) {
                for (JsonNode n : ecsList) {
                    elevatorNameMap.put(text(n, "indexCode"), text(n, "name"));
                }
            }
        } catch (Exception e) {
            log.warn("迁入存量时拉取梯控主机失败: {}", e.getMessage());
        }

        Map<Integer, List<ResourceRef>> floorRefsByNo = new TreeMap<>();
        try {
            for (int p = 1; p <= 5; p++) {
                JsonNode flData = artemisClient.postArtemisData("/api/resource/v2/floor/search", Map.of("pageNo", p, "pageSize", 200));
                JsonNode flList = flData == null ? null : flData.get("list");
                if (flList == null || !flList.isArray() || flList.isEmpty()) break;
                for (JsonNode n : flList) {
                    int fno = n.hasNonNull("floorNo") ? n.get("floorNo").asInt() : parseChannelNo(text(n, "channelNo"));
                    String parent = text(n, "parentIndexCode");
                    floorRefsByNo.computeIfAbsent(fno, k -> new ArrayList<>()).add(new ResourceRef(
                            text(n, "indexCode"),
                            firstNonBlank(text(n, "name"), fno + "F"),
                            firstNonBlank(text(n, "channelNo"), String.valueOf(fno)),
                            fno,
                            parent,
                            elevatorNameMap.getOrDefault(parent, "")
                    ));
                }
                long total = flData.path("total").asLong(0L);
                if ((long) p * 200 >= total || flList.size() < 200) break;
            }
        } catch (Exception e) {
            log.warn("迁入存量时拉取楼层通道失败: {}", e.getMessage());
        }
        List<Integer> allFloorNos = new ArrayList<>(floorRefsByNo.keySet());
        Set<String> splitFloorParents = findParentOrgsWithFloorChildren(hikOrgList, allFloorNos);

        // 2. 全量拉取海康卡表（获取每人虚拟梯控卡号与有效起止日期）
        Map<String, JsonNode> activeCardByPerson = new HashMap<>();
        try {
            for (int p = 1; p <= 20; p++) {
                JsonNode cData = artemisClient.postArtemisData("/api/resource/v1/card/cardList", Map.of("pageNo", p, "pageSize", 500));
                JsonNode cList = cData == null ? null : cData.get("list");
                if (cList == null || !cList.isArray() || cList.isEmpty()) break;
                for (JsonNode c : cList) {
                    String pid = text(c, "personId");
                    if (StringUtils.hasText(pid) && c.path("useStatus").asInt(1) == 1) {
                        activeCardByPerson.putIfAbsent(pid, c);
                    }
                }
                long total = cData.path("total").asLong(0L);
                if ((long) p * 500 >= total || cList.size() < 500) break;
            }
        } catch (Exception e) {
            log.warn("迁入存量时拉取卡表失败（已降级忽略）: {}", e.getMessage());
        }

        // 3. 园区租户楼层预设
        List<Map<String, Object>> tenantPresets = listTenantPresets();

        // 4. 一次性加载本地现有台账，避免 N+1 查询
        Map<String, IotAccessGrant> existingByPersonId = new HashMap<>();
        for (IotAccessGrant g : grantMapper.selectList(null)) {
            if (StringUtils.hasText(g.getPersonId())) {
                existingByPersonId.put(g.getPersonId(), g);
            }
        }

        // 5. 全量分页拉取海康人员库并入库
        int totalHikPersons = 0;
        int imported = 0;
        int updated = 0;
        int skipped = 0;
        int withFaceCount = 0;
        int withCardCount = 0;
        int withFloorCount = 0;

        LocalDateTime now = LocalDateTime.now();
        for (int p = 1; p <= 20; p++) {
            JsonNode pData = artemisClient.postArtemisData("/api/resource/v2/person/personList", Map.of("pageNo", p, "pageSize", 500));
            JsonNode pList = pData == null ? null : pData.get("list");
            if (pList == null || !pList.isArray() || pList.isEmpty()) break;

            for (JsonNode n : pList) {
                String pid = text(n, "personId");
                if (!StringUtils.hasText(pid)) continue;
                totalHikPersons++;

                int faceNum = n.path("faceNum").asInt(0);
                if (faceNum > 0) withFaceCount++;
                JsonNode card = activeCardByPerson.get(pid);
                String cardNo = card == null ? "" : text(card, "cardNo");
                if (StringUtils.hasText(cardNo)) withCardCount++;

                IotAccessGrant existing = existingByPersonId.get(pid);
                if (existing != null && !overwriteExisting) {
                    skipped++;
                    continue;
                }

                String personName = firstNonBlank(text(n, "personName"), text(n, "jobNo"), pid);
                String phoneNo = text(n, "phoneNo");
                String orgCode = text(n, "orgIndexCode");
                OrgItem org = orgMap.get(orgCode);
                String orgPath = org != null ? firstNonBlank(org.orgPathName(), org.orgName()) : text(n, "orgName");

                // 匹配入驻企业预设
                Map<String, Object> matchedTenant = matchTenantPreset(orgPath, tenantPresets);
                Long tenantRefId = matchedTenant == null || matchedTenant.get("tenantId") == null
                        ? null : ((Number) matchedTenant.get("tenantId")).longValue();
                String tenantName = matchedTenant == null ? null : String.valueOf(matchedTenant.get("tenantName"));

                // 推断大门与楼层权限（严格以海康组织路径为准：若上级组织已按楼层拆分子组织，绝不把整家企业的全楼层误赋给子组织）
                boolean isProperty = orgPath != null && (orgPath.contains("物业") || orgPath.contains("管理层"));
                List<ResourceRef> inferredDoors = isProperty ? allGateAndOfficeDoors : gateDoors;
                List<Integer> floorNos = inferFloorsFromOrgPath(orgPath, allFloorNos);
                boolean underSplitFloorParent = org != null && StringUtils.hasText(org.parentOrgIndexCode())
                        && splitFloorParents.contains(org.parentOrgIndexCode().trim());
                String floorNote;
                if (!floorNos.isEmpty()) {
                    floorNote = isProperty ? "海康存量迁入（物业/管理层全楼层）" : "海康存量迁入（严格按海康组织识别楼层）";
                } else if (!underSplitFloorParent && matchedTenant != null
                        && matchedTenant.get("recommendedFloors") instanceof List<?> rec && !rec.isEmpty()) {
                    floorNos = rec.stream().map(o -> ((Number) o).intValue()).distinct().sorted().toList();
                    floorNote = "海康存量迁入（按企业房源识别楼层）";
                } else {
                    floorNote = "海康存量迁入（默认园区大门，可按海康组织配置楼层）";
                }

                List<ResourceRef> inferredFloors = new ArrayList<>();
                for (Integer fno : floorNos) {
                    List<ResourceRef> refs = floorRefsByNo.get(fno);
                    if (refs != null) inferredFloors.addAll(refs);
                }
                if (!inferredFloors.isEmpty()) withFloorCount++;

                LocalDateTime startDt = parseLocalDateTime(card == null ? "" : text(card, "startDate"), now.withHour(0).withMinute(0).withSecond(0));
                LocalDateTime endDt = parseLocalDateTime(card == null ? "" : text(card, "endDate"), LocalDate.of(2037, 12, 31).atTime(23, 59, 59));

                IotAccessGrant g = existing != null ? existing : new IotAccessGrant();
                g.setPersonId(pid);
                g.setPersonName(personName);
                g.setPhoneNo(trimOrNull(phoneNo));
                g.setOrgIndexCode(trimOrNull(orgCode));
                g.setOrgName(truncate(orgPath, 190));
                g.setTenantRefId(tenantRefId);
                g.setTenantName(trimOrNull(tenantName));
                g.setWorkerType(inferWorkerTypeFromOrgPath(orgPath));
                g.setDoorCodesJson(writeJson(inferredDoors));
                g.setDoorNames(summarizeResources(inferredDoors, false));
                g.setFloorCodesJson(writeJson(inferredFloors));
                g.setFloorNames(summarizeResources(inferredFloors, true));
                g.setStartTime(startDt);
                g.setEndTime(endDt);
                if (g.getLastPassTime() == null) {
                    g.setLastPassTime(now);
                }
                g.setStatus(IotAccessGrant.ST_ACTIVE);
                g.setLastSyncStatus(IotAccessGrant.SYNC_SYNCED);
                g.setLastSyncMessage("海康存量已同步（" + (faceNum > 0 ? "已录人脸" + faceNum + "张" : "未录人脸")
                        + (StringUtils.hasText(cardNo) ? "，卡号 " + cardNo : "") + "）");
                g.setLastSyncTime(now);
                g.setRemark(floorNote);

                if (existing == null) {
                    grantMapper.insert(g);
                    existingByPersonId.put(pid, g);
                    imported++;
                } else {
                    grantMapper.updateById(g);
                    updated++;
                }
            }
            long total = pData.path("total").asLong(0L);
            if ((long) p * 500 >= total || pList.size() < 500) break;
        }

        String msg = "已从海康存量库迁入完成：新增 " + imported + " 人"
                + (updated > 0 ? "，更新 " + updated + " 人" : "")
                + (skipped > 0 ? "，跳过已存在 " + skipped + " 人" : "")
                + "（海康总计 " + totalHikPersons + " 人，含人脸 " + withFaceCount + " 人、梯控卡 " + withCardCount + " 张）";
        writeLog("BATCH_IMPORT", "海康存量库", "HIK_IMPORT", msg, IotAccessGrant.SYNC_SYNCED, "仅落库建台账，未改动现场硬件", null, null);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("totalHikPersons", totalHikPersons);
        out.put("imported", imported);
        out.put("updated", updated);
        out.put("skipped", skipped);
        out.put("withFaceCount", withFaceCount);
        out.put("withCardCount", withCardCount);
        out.put("withFloorCount", withFloorCount);
        out.put("message", msg);
        return out;
    }

    static Map<String, Object> matchTenantPreset(String orgPath, List<Map<String, Object>> presets) {
        if (!StringUtils.hasText(orgPath) || presets == null || presets.isEmpty()) return null;
        String normOrg = orgPath.replaceAll("\\s+", "");
        for (Map<String, Object> t : presets) {
            String tName = t.get("tenantName") == null ? "" : String.valueOf(t.get("tenantName")).trim();
            if (tName.length() < 2) continue;
            // 去掉常见公司后缀提取核心简称（如“广东云山供应链科技有限公司”->“云山”）
            String shortName = tName.replaceAll("(广东|广州|深圳|有限公司|有限责任公司|科技|供应链|物流|贸易|股份)", "");
            if (normOrg.contains(tName) || (shortName.length() >= 2 && normOrg.contains(shortName))) {
                return t;
            }
        }
        return null;
    }

    // =========================================================================
    // 5. 海康 ACPS 配置写入与硬件下发核心执行器
    // =========================================================================

    private record HikPushResult(String syncStatus, String message, String configTaskId, String downloadTaskId) {}

    private HikPushResult pushAuthConfigToHikvision(
            boolean isAdd,
            List<String> personIds,
            List<ResourceRef> doors,
            List<ResourceRef> floors,
            List<Map<String, Object>> resourceInfos,
            LocalDateTime startDt,
            LocalDateTime endDt,
            boolean pushImmediately
    ) {
        String configApi = isAdd ? "/api/acps/v1/auth_config/add" : "/api/acps/v1/auth_config/delete";
        Map<String, Object> cfgBody = new LinkedHashMap<>();
        cfgBody.put("personDatas", List.of(Map.of(
                "indexCodes", personIds,
                "personDataType", "person"
        )));
        cfgBody.put("resourceInfos", resourceInfos);
        if (isAdd) {
            if (startDt != null) cfgBody.put("startTime", formatHikIso(startDt));
            if (endDt != null) cfgBody.put("endTime", formatHikIso(endDt));
        }

        String configTaskId = null;
        boolean configFallbackToDirectDownload = false;
        try {
            JsonNode cfgData = artemisClient.postArtemisData(configApi, cfgBody);
            if (cfgData != null) {
                configTaskId = cfgData.isTextual() ? cfgData.asText() : text(cfgData, "taskId");
            }
        } catch (Exception e) {
            String rawMsg = e.getMessage() == null ? "" : e.getMessage();
            if (isPermissionError(rawMsg)) {
                return new HikPushResult(IotAccessGrant.SYNC_PENDING_HIK_PERM, friendlyHikError(rawMsg), null, null);
            }
            // 部分海康版本（如园区当前 iSC 3.6.9）auth_config/add 报 0x15400001 参数转换限制，自动直走已实测通过的 ACPS authDownload 硬件下发链路
            if (rawMsg.contains("0x15400001") || rawMsg.toLowerCase(Locale.ROOT).contains("param convert error")) {
                log.info("海康 {} 返回参数限制({})，自动切换 ACPS authDownload 直发硬件链路", configApi, rawMsg);
                configFallbackToDirectDownload = true;
            } else {
                return new HikPushResult(IotAccessGrant.SYNC_FAILED, friendlyHikError(rawMsg), null, null);
            }
        }

        if (!pushImmediately && !configFallbackToDirectDownload) {
            return new HikPushResult(IotAccessGrant.SYNC_CONFIGURED, "已写入海康平台权限配置（待下发至设备）", configTaskId, null);
        }

        // 触发海康设备实时下发任务：
        // - 门禁与电梯人脸终端(acsDevice)：taskType=5（卡+人脸），自动把已选电梯楼层对应的 DS-K1T770M 人脸终端一并纳入
        // - 梯控主机(ecsDevice, DS-K2210)：taskType=1（卡/楼层继电器），按梯控主机聚合所选楼层 channelNos
        LocalDateTime safeStart = startDt != null ? startDt : LocalDateTime.now(CN_ZONE);
        LocalDateTime safeEnd = endDt != null && endDt.isAfter(safeStart) ? endDt : safeStart.plusYears(1);
        String startIso = formatHikIso(safeStart);
        String endIso = formatHikIso(safeEnd);
        int operatorType = isAdd ? 0 : 2; // 0=新增/覆盖，2=删除回收

        List<Map<String, Object>> personInfos = new ArrayList<>();
        for (String pid : personIds) {
            Map<String, Object> pi = new LinkedHashMap<>();
            pi.put("personId", pid);
            pi.put("operatorType", operatorType);
            pi.put("startTime", startIso);
            pi.put("endTime", endIso);
            personInfos.add(pi);
        }

        HardwareDownloadSplit split = buildHardwareDownloadResources(doors, floors, resourceInfos);
        String acsTaskId = null;
        String ecsTaskId = null;
        try {
            if (!split.acsResources().isEmpty()) {
                acsTaskId = submitAcpsDownloadTask(5, split.acsResources(), personInfos);
            }
            if (!split.ecsResources().isEmpty()) {
                ecsTaskId = submitAcpsDownloadTask(1, split.ecsResources(), personInfos);
            }
            String primaryTaskId = firstNonBlank(ecsTaskId, acsTaskId);
            if (!StringUtils.hasText(primaryTaskId)) {
                return new HikPushResult(IotAccessGrant.SYNC_CONFIGURED,
                        "海康平台未返回设备下发任务ID，请在海康平台核对下发状态", configTaskId, null);
            }
            String detailMsg;
            if (isAdd) {
                detailMsg = "已触发硬件设备下发（人脸/门禁终端 " + split.acsResources().size()
                        + " 台，梯控楼层主机 " + split.ecsResources().size() + " 台）";
            } else {
                detailMsg = "已触发权限回收同步（人脸/门禁终端 " + split.acsResources().size()
                        + " 台，梯控楼层主机 " + split.ecsResources().size() + " 台）";
            }
            return new HikPushResult(IotAccessGrant.SYNC_SYNCED, detailMsg, configTaskId, primaryTaskId);
        } catch (Exception e) {
            log.warn("海康自动下发硬件设备失败: {}", e.getMessage());
            String st = configFallbackToDirectDownload ? IotAccessGrant.SYNC_FAILED : IotAccessGrant.SYNC_CONFIGURED;
            return new HikPushResult(st,
                    "设备下发失败：" + friendlyHikError(e.getMessage()),
                    configTaskId, firstNonBlank(ecsTaskId, acsTaskId));
        }
    }

    private record HardwareDownloadSplit(
            List<Map<String, Object>> acsResources,
            List<Map<String, Object>> ecsResources
    ) {}

    HardwareDownloadSplit buildHardwareDownloadResources(List<ResourceRef> doors,
                                                         List<ResourceRef> floors,
                                                         List<Map<String, Object>> fallbackResourceInfos) {
        Set<String> acsDeviceCodes = new LinkedHashSet<>();
        Map<String, Set<Integer>> ecsChannelsByDev = new LinkedHashMap<>();
        Set<Integer> selectedElevatorNos = new LinkedHashSet<>();

        if (doors != null) {
            for (ResourceRef d : doors) {
                if (d == null) continue;
                if (StringUtils.hasText(d.parentIndexCode())) {
                    acsDeviceCodes.add(d.parentIndexCode().trim());
                }
            }
        }
        if (floors != null) {
            for (ResourceRef f : floors) {
                if (f == null) continue;
                int ch = f.floorNo() != null && f.floorNo() > 0 ? f.floorNo() : parseChannelNo(f.channelNo());
                if (StringUtils.hasText(f.parentIndexCode())) {
                    ecsChannelsByDev.computeIfAbsent(f.parentIndexCode().trim(), k -> new TreeSet<>()).add(ch);
                }
                Integer elevNo = extractElevatorNumber(f.elevatorName());
                if (elevNo != null) {
                    selectedElevatorNos.add(elevNo);
                }
            }
        }

        // 若勾选了电梯楼层，自动补齐对应电梯轿厢的 DS-K1T770M 人脸终端(acsDevice)，确保刷脸后能联动梯控按钮
        if (!selectedElevatorNos.isEmpty()) {
            try {
                JsonNode doorSearch = artemisClient.postArtemisData(
                        "/api/resource/v2/door/search",
                        Map.of("pageNo", 1, "pageSize", 200)
                );
                JsonNode list = doorSearch == null ? null : doorSearch.get("list");
                if (list != null && list.isArray()) {
                    for (JsonNode n : list) {
                        Integer elevNo = extractElevatorNumber(text(n, "name"));
                        String parent = text(n, "parentIndexCode");
                        if (elevNo != null && selectedElevatorNos.contains(elevNo) && StringUtils.hasText(parent)) {
                            acsDeviceCodes.add(parent);
                        }
                    }
                }
            } catch (Exception e) {
                log.debug("自动配对电梯人脸终端失败（已降级忽略）: {}", e.getMessage());
            }
        }

        List<Map<String, Object>> acsResources = new ArrayList<>();
        for (String code : acsDeviceCodes) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("resourceIndexCode", code);
            m.put("resourceType", "acsDevice");
            m.put("channelNos", List.of(1));
            acsResources.add(m);
        }

        List<Map<String, Object>> ecsResources = new ArrayList<>();
        for (Map.Entry<String, Set<Integer>> entry : ecsChannelsByDev.entrySet()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("resourceIndexCode", entry.getKey());
            m.put("resourceType", "ecsDevice");
            m.put("channelNos", new ArrayList<>(entry.getValue()));
            ecsResources.add(m);
        }

        // 兼容旧调用或未携带 parentIndexCode 的场景，兜底使用原始 resourceInfos
        if (acsResources.isEmpty() && ecsResources.isEmpty() && fallbackResourceInfos != null && !fallbackResourceInfos.isEmpty()) {
            return new HardwareDownloadSplit(fallbackResourceInfos, List.of());
        }
        return new HardwareDownloadSplit(acsResources, ecsResources);
    }

    private String submitAcpsDownloadTask(int taskType,
                                          List<Map<String, Object>> resourceInfos,
                                          List<Map<String, Object>> personInfos) {
        JsonNode taskNode = artemisClient.postArtemisData("/api/acps/v1/authDownload/task/addition", Map.of("taskType", taskType));
        String downloadTaskId = taskNode == null ? "" : (taskNode.isTextual() ? taskNode.asText() : text(taskNode, "taskId"));
        if (!StringUtils.hasText(downloadTaskId)) {
            return "";
        }
        try {
            Map<String, Object> dataReq = new LinkedHashMap<>();
            dataReq.put("taskId", downloadTaskId);
            dataReq.put("resourceInfos", resourceInfos);
            dataReq.put("personInfos", personInfos);
            artemisClient.postArtemisData("/api/acps/v1/authDownload/data/addition", dataReq);
            artemisClient.postArtemisData("/api/acps/v1/authDownload/task/start", Map.of("taskId", downloadTaskId));
            return downloadTaskId;
        } catch (Exception e) {
            try {
                artemisClient.postArtemisData("/api/acps/v1/authDownload/task/deletion", Map.of("taskId", downloadTaskId));
            } catch (Exception ignored) {
            }
            throw e;
        }
    }

    private String autoBindVirtualCardIfMissing(String personId,
                                                String personName,
                                                String orgIndexCode,
                                                String startDate,
                                                String endDate) {
        try {
            List<Map<String, Object>> cards = listPersonCards(personId);
            for (Map<String, Object> c : cards) {
                Object st = c.get("useStatus");
                String no = c.get("cardNo") == null ? "" : String.valueOf(c.get("cardNo"));
                if ((st == null || Integer.valueOf(1).equals(st)) && StringUtils.hasText(no)) {
                    return no;
                }
            }
            for (int attempt = 0; attempt < 2; attempt++) {
                String virtualCardNo = generateVirtualCardNo();
                try {
                    String start = StringUtils.hasText(startDate) ? startDate.trim() : LocalDate.now().toString();
                    String end = StringUtils.hasText(endDate) ? endDate.trim() : LocalDate.now().plusYears(10).toString();
                    Map<String, Object> cardObj = new LinkedHashMap<>();
                    cardObj.put("cardNo", virtualCardNo);
                    cardObj.put("personId", personId);
                    if (StringUtils.hasText(orgIndexCode)) cardObj.put("orgIndexCode", orgIndexCode.trim());
                    cardObj.put("cardType", 1);
                    artemisClient.postArtemisData("/api/cis/v1/card/bindings", Map.of(
                            "startDate", start,
                            "endDate", end,
                            "cardList", List.of(cardObj)
                    ));
                    return virtualCardNo;
                } catch (Exception e) {
                    log.debug("自动分配虚拟梯控卡 attempt={} 失败: {}", attempt + 1, e.getMessage());
                }
            }
        } catch (Exception e) {
            log.debug("自动校验/绑定虚拟梯控卡失败（已降级忽略）: {}", e.getMessage());
        }
        return "";
    }

    static Integer extractElevatorNumber(String name) {
        if (!StringUtils.hasText(name)) return null;
        Matcher mAfter = ELEVATOR_NUM_AFTER_PATTERN.matcher(name);
        if (mAfter.find()) {
            try {
                return Integer.parseInt(mAfter.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        Matcher mBefore = ELEVATOR_NUM_BEFORE_PATTERN.matcher(name);
        if (mBefore.find()) {
            String g = StringUtils.hasText(mBefore.group(1)) ? mBefore.group(1) : mBefore.group(2);
            if (StringUtils.hasText(g)) {
                try {
                    return Integer.parseInt(g);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return null;
    }

    static String generateVirtualCardNo() {
        return "9995" + (100_000 + RANDOM.nextInt(900_000));
    }

    private void writeLog(String personId, String personName, String action, String summary,
                          String hikStatus, String hikMessage, String configTaskId, String downloadTaskId) {
        try {
            IotAccessGrantLog l = new IotAccessGrantLog();
            l.setPersonId(personId);
            l.setPersonName(personName);
            l.setAction(action);
            l.setOperatorName(currentOperator());
            l.setSummary(truncate(summary, 480));
            l.setHikStatus(hikStatus);
            l.setHikMessage(truncate(hikMessage, 480));
            l.setConfigTaskId(configTaskId);
            l.setDownloadTaskId(downloadTaskId);
            logMapper.insert(l);
        } catch (Exception e) {
            log.debug("写入门禁授权日志失败: {}", e.getMessage());
        }
    }

    public List<ResourceRef> readResources(String json) {
        if (!StringUtils.hasText(json)) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    public String writeJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return "[]";
        }
    }

    public static String summarizeResources(List<ResourceRef> list, boolean isFloor) {
        if (list == null || list.isEmpty()) return "";
        if (isFloor) {
            Set<String> labels = new LinkedHashSet<>();
            for (ResourceRef r : list) {
                String lbl = r.floorNo() != null ? (r.floorNo() + "F") : firstNonBlank(r.name(), r.indexCode());
                labels.add(lbl);
            }
            return truncate(String.join("、", labels) + "（共" + list.size() + "通道）", 950);
        }
        return truncate(list.stream().map(r -> firstNonBlank(r.name(), r.indexCode())).distinct().collect(Collectors.joining("、")), 950);
    }

    private static int parseChannelNo(String ch) {
        if (!StringUtils.hasText(ch)) return 1;
        try {
            return Math.max(1, Integer.parseInt(ch.trim()));
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    private static LocalDateTime parseLocalDateTime(String s, LocalDateTime def) {
        if (!StringUtils.hasText(s)) return def;
        String t = s.trim();
        try {
            if (t.length() == 10) return LocalDate.parse(t).atStartOfDay();
            return LocalDateTime.parse(t.replace('T', ' ').substring(0, Math.min(19, t.length())), LOCAL_DT);
        } catch (Exception e) {
            return def;
        }
    }

    private static String formatHikIso(LocalDateTime dt) {
        return dt.atZone(CN_ZONE).format(HIK_ISO);
    }

    private static String stripBase64Prefix(String raw) {
        if (!StringUtils.hasText(raw)) return "";
        String s = raw.trim();
        int idx = s.indexOf("base64,");
        return idx >= 0 ? s.substring(idx + 7).trim() : s;
    }

    private static boolean isPermissionError(String msg) {
        if (!StringUtils.hasText(msg)) return false;
        String lower = msg.toLowerCase(Locale.ROOT);
        return lower.contains("403") || lower.contains("permission") || lower.contains("无权")
                || lower.contains("未授权") || lower.contains("0x024") || lower.contains("unauthorized")
                || lower.contains("not subscribe") || lower.contains("未订阅");
    }

    private static String friendlyHikError(String raw) {
        if (!StringUtils.hasText(raw)) return "海康平台调用失败";
        if (isPermissionError(raw)) {
            return "海康 OpenAPI 合作方暂未开通此接口权限，请在海康平台「开放能力 → 合作方管理」为当前 AppKey 勾选【人员/人脸/卡片管理】与【出入控制权限配置与下发(ACPS)】后重试（原信息：" + truncate(raw, 120) + "）";
        }
        return truncate(raw, 240);
    }

    private static String currentOperator() {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && StringUtils.hasText(auth.getName())) return auth.getName();
        } catch (Exception ignored) {
        }
        return "admin";
    }

    private static String formatPath(String raw) {
        if (!StringUtils.hasText(raw)) return "";
        return raw.replace("@", " / ").replaceAll("^\\s*/\\s*|\\s*/\\s*$", "");
    }

    private static String text(JsonNode node, String field) {
        return (node != null && node.hasNonNull(field)) ? node.get(field).asText("") : "";
    }

    private static String firstNonBlank(String... vals) {
        if (vals == null) return "";
        for (String v : vals) {
            if (StringUtils.hasText(v)) return v.trim();
        }
        return "";
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static String trimOrNull(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
