package com.zhyq.park.iot.hikvision;

import com.fasterxml.jackson.databind.JsonNode;
import com.zhyq.park.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 海康 iSecure Center 门禁与梯控（ACS）及人员库按需对接服务。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HikvisionAccessService {

    private static final ZoneId CN_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter HIK_ISO_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");
    private static final Set<Integer> ALLOWED_CONTROL_TYPES = Set.of(0, 1, 2, 3);

    private final HikvisionArtemisClient artemisClient;

    public record DoorItem(
            String indexCode,
            String name,
            String parentIndexCode,
            String deviceType,
            String deviceIp,
            String regionIndexCode,
            String regionName,
            String regionPathName,
            String channelNo,
            String treatyType,
            Integer online,
            String onlineLabel,
            Integer doorState,
            String doorStateLabel
    ) {}

    public record DoorPageResult(
            long total,
            int onlineCount,
            int offlineCount,
            int pageNo,
            int pageSize,
            List<DoorItem> list
    ) {}

    public record DoorEventItem(
            String eventId,
            String eventName,
            String eventLabel,
            Integer eventType,
            String eventTime,
            String personId,
            String personName,
            String cardNo,
            String orgName,
            String doorIndexCode,
            String doorName,
            String devName,
            Integer inAndOutType,
            String inAndOutLabel,
            String picUri,
            String svrIndexCode
    ) {}

    public record DoorEventPageResult(
            long total,
            int pageNo,
            int pageSize,
            List<DoorEventItem> list
    ) {}

    public record PersonItem(
            String personId,
            String personName,
            Integer gender,
            String phoneNo,
            String jobNo,
            String orgIndexCode,
            String orgName,
            String orgPathName,
            Integer faceNum,
            String createTime
    ) {}

    public record PersonPageResult(
            long total,
            int pageNo,
            int pageSize,
            List<PersonItem> list
    ) {}

    public record FloorItem(
            String indexCode,
            String name,
            Integer floorNo,
            String channelNo,
            String parentIndexCode
    ) {}

    public record ElevatorControllerItem(
            String indexCode,
            String name,
            String deviceModel,
            String ip,
            String regionPathName,
            Integer online,
            String onlineLabel,
            int floorCount,
            List<FloorItem> floors
    ) {}

    public record ElevatorOverviewResult(
            int controllerTotal,
            int onlineCount,
            int offlineCount,
            int floorTotal,
            List<ElevatorControllerItem> list
    ) {}

    /** 30 秒短期读缓存（仅无关键字全量查询命中，避免首页 overview/doors/elevators/orgs 并发重复打海康） */
    private volatile long doorCacheAtMs = 0L;
    private volatile DoorPageResult doorCache = null;
    private volatile long elevatorCacheAtMs = 0L;
    private volatile ElevatorOverviewResult elevatorCache = null;

    public DoorPageResult listDoors(String keyword, int pageNo, int pageSize) {
        int safePageNo = Math.max(1, pageNo);
        int safePageSize = Math.min(Math.max(1, pageSize), 200);
        boolean cacheable = !StringUtils.hasText(keyword) && safePageNo == 1 && safePageSize >= 100;
        long nowMs = System.currentTimeMillis();
        if (cacheable && doorCache != null && (nowMs - doorCacheAtMs) < 30_000L) {
            return doorCache;
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("pageNo", safePageNo);
        body.put("pageSize", safePageSize);
        if (StringUtils.hasText(keyword)) {
            body.put("name", keyword.trim());
        }
        JsonNode data = artemisClient.postArtemisData("/api/resource/v2/door/search", body);
        long total = data == null ? 0L : data.path("total").asLong(0L);
        JsonNode listNode = data == null ? null : data.get("list");

        List<DoorItem> rawDoors = new ArrayList<>();
        List<String> doorCodes = new ArrayList<>();
        if (listNode != null && listNode.isArray()) {
            for (JsonNode n : listNode) {
                String code = text(n, "indexCode");
                if (!StringUtils.hasText(code)) continue;
                doorCodes.add(code);
                rawDoors.add(new DoorItem(
                        code,
                        firstNonBlank(text(n, "name"), code),
                        firstNonBlank(text(n, "parentIndexCode"), text(n, "acsDevIndexCode")),
                        "",
                        "",
                        text(n, "regionIndexCode"),
                        text(n, "regionName"),
                        formatRegionPath(text(n, "regionPathName")),
                        text(n, "channelNo"),
                        text(n, "treatyType"),
                        null,
                        "未上报",
                        null,
                        "未知"
                ));
            }
        }

        List<String> parentCodes = rawDoors.stream()
                .map(DoorItem::parentIndexCode)
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
        Map<String, AcsDeviceOnlineInfo> deviceOnlineMap = fetchAllDeviceOnlineMap(parentCodes);
        Map<String, AcsDeviceOnlineInfo> doorOnlineMap = fetchDoorOnlineMap(doorCodes);
        Map<String, Integer> doorStateMap = fetchDoorStates(doorCodes);
        Set<String> activeDoorCodes = fetchRecentlyActiveDoorCodes();

        List<DoorItem> enriched = new ArrayList<>(rawDoors.size());
        int onlineCount = 0;
        int offlineCount = 0;
        for (DoorItem d : rawDoors) {
            AcsDeviceOnlineInfo doorInfo = doorOnlineMap.get(d.indexCode());
            AcsDeviceOnlineInfo parentInfo = StringUtils.hasText(d.parentIndexCode())
                    ? deviceOnlineMap.get(d.parentIndexCode()) : null;
            // 优先取明确的在线信息：绝不让 door/get 的 0 覆盖 acs_device/get 的 1
            AcsDeviceOnlineInfo devInfo;
            if (parentInfo != null && Integer.valueOf(1).equals(parentInfo.online())) {
                devInfo = parentInfo;
            } else if (doorInfo != null && Integer.valueOf(1).equals(doorInfo.online())) {
                devInfo = doorInfo;
            } else {
                devInfo = parentInfo != null ? parentInfo : doorInfo;
            }

            Integer state = doorStateMap.get(d.indexCode());
            Integer online = devInfo == null ? null : devInfo.online();
            // 多源在线校验：
            // 1) /api/acs/v1/door/states 返回实时门锁态（1开门/2关门/3常闭）说明控制器在线响应正常；
            // 2) /api/acs/v2/door/events 近 24 小时内有真实刷脸/刷卡通行事件，说明终端在线通信正常；
            // 3) 若 NMS 未返回在线字段且 door/states 有状态（含 0），亦视为在线。
            boolean liveStateActive = state != null && (state == 1 || state == 2 || state == 3);
            boolean recentEventActive = activeDoorCodes.contains(d.indexCode());
            if (!Integer.valueOf(1).equals(online)) {
                if (liveStateActive || recentEventActive || (online == null && state != null)) {
                    online = 1;
                }
            }
            if (Integer.valueOf(1).equals(online)) {
                onlineCount++;
            } else if (Integer.valueOf(0).equals(online)) {
                offlineCount++;
            }
            String deviceType = firstNonBlank(
                    parentInfo == null ? "" : parentInfo.deviceType(),
                    doorInfo == null ? "" : doorInfo.deviceType()
            );
            String deviceIp = firstNonBlank(
                    parentInfo == null ? "" : parentInfo.ip(),
                    doorInfo == null ? "" : doorInfo.ip()
            );
            enriched.add(new DoorItem(
                    d.indexCode(),
                    d.name(),
                    d.parentIndexCode(),
                    deviceType,
                    deviceIp,
                    d.regionIndexCode(),
                    d.regionName(),
                    d.regionPathName(),
                    d.channelNo(),
                    d.treatyType(),
                    online,
                    onlineLabel(online),
                    state,
                    doorStateLabel(state)
            ));
        }

        if (offlineCount > 0) {
            log.info("海康门禁点在线状态汇总: total={} online={} offline={} doorOnlineHits={} deviceOnlineHits={} doorStateHits={} recentActiveHits={}",
                    rawDoors.size(), onlineCount, offlineCount, doorOnlineMap.size(), deviceOnlineMap.size(),
                    doorStateMap.size(), activeDoorCodes.size());
        }

        DoorPageResult result = new DoorPageResult(total, onlineCount, offlineCount, safePageNo, safePageSize, enriched);
        if (cacheable) {
            doorCache = result;
            doorCacheAtMs = System.currentTimeMillis();
        }
        return result;
    }

    /**
     * 远程反控门禁点。
     *
     * @param controlType 0=常开，1=门闭(关门)，2=门开(瞬时开门)，3=常闭
     */
    public Map<String, Object> controlDoor(String doorIndexCode, int controlType) {
        if (!StringUtils.hasText(doorIndexCode)) {
            throw new BizException("doorIndexCode 不能为空");
        }
        if (!ALLOWED_CONTROL_TYPES.contains(controlType)) {
            throw new BizException("不支持的门禁控制指令：" + controlType + "（可选：0常开、1关门、2开门、3常闭）");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("doorIndexCodes", List.of(doorIndexCode.trim()));
        body.put("controlType", controlType);

        JsonNode data = artemisClient.postArtemisData("/api/acs/v1/door/doControl", body);
        if (data != null && data.isArray() && !data.isEmpty()) {
            JsonNode first = data.get(0);
            int controlResultCode = first.path("controlResultCode").asInt(0);
            String desc = text(first, "controlResultDesc");
            if (controlResultCode != 0) {
                throw new BizException("门禁远程控制未执行成功：" + firstNonBlank(desc, "错误码 " + controlResultCode));
            }
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("doorIndexCode", doorIndexCode.trim());
        res.put("controlType", controlType);
        res.put("controlLabel", controlTypeLabel(controlType));
        res.put("message", "指令已下发：" + controlTypeLabel(controlType));
        return res;
    }

    public DoorEventPageResult searchDoorEvents(String doorIndexCode,
                                                String personName,
                                                String startTime,
                                                String endTime,
                                                int pageNo,
                                                int pageSize) {
        return searchDoorEvents(doorIndexCode, personName, null, startTime, endTime, pageNo, pageSize);
    }

    public DoorEventPageResult searchDoorEvents(String doorIndexCode,
                                                String personName,
                                                List<String> personIds,
                                                String startTime,
                                                String endTime,
                                                int pageNo,
                                                int pageSize) {
        int safePageNo = Math.max(1, pageNo);
        int safePageSize = Math.min(Math.max(1, pageSize), 500);

        ZonedDateTime now = ZonedDateTime.now(CN_ZONE);
        String safeEnd = StringUtils.hasText(endTime) ? normalizeHikTime(endTime) : now.format(HIK_ISO_FORMATTER);
        String safeStart = StringUtils.hasText(startTime) ? normalizeHikTime(startTime) : now.minusDays(7).format(HIK_ISO_FORMATTER);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("pageNo", safePageNo);
        body.put("pageSize", safePageSize);
        body.put("startTime", safeStart);
        body.put("endTime", safeEnd);
        if (StringUtils.hasText(doorIndexCode)) {
            body.put("doorIndexCodes", List.of(doorIndexCode.trim()));
        }
        if (StringUtils.hasText(personName)) {
            body.put("personName", personName.trim());
        }
        if (personIds != null && !personIds.isEmpty()) {
            body.put("personIds", personIds);
        }

        JsonNode data = artemisClient.postArtemisData("/api/acs/v2/door/events", body);
        long total = data == null ? 0L : data.path("total").asLong(0L);
        JsonNode listNode = data == null ? null : data.get("list");

        List<DoorEventItem> items = new ArrayList<>();
        if (listNode != null && listNode.isArray()) {
            for (JsonNode n : listNode) {
                String eventName = text(n, "eventName");
                Integer eventType = n.hasNonNull("eventType") ? n.get("eventType").asInt() : null;
                Integer inOut = n.hasNonNull("inAndOutType") ? n.get("inAndOutType").asInt() : null;
                items.add(new DoorEventItem(
                        text(n, "eventId"),
                        eventName,
                        translateEventLabel(eventName, eventType),
                        eventType,
                        text(n, "eventTime"),
                        text(n, "personId"),
                        firstNonBlank(text(n, "personName"), text(n, "jobNo")),
                        text(n, "cardNo"),
                        text(n, "orgName"),
                        text(n, "doorIndexCode"),
                        text(n, "doorName"),
                        text(n, "devName"),
                        inOut,
                        inAndOutLabel(inOut),
                        text(n, "picUri"),
                        text(n, "svrIndexCode")
                ));
            }
        }
        if (total == 0 && !items.isEmpty()) {
            total = items.size();
        }
        return new DoorEventPageResult(total, safePageNo, safePageSize, items);
    }

    public PersonPageResult searchPersons(String personName, String phoneNo, int pageNo, int pageSize) {
        int safePageNo = Math.max(1, pageNo);
        int safePageSize = Math.min(Math.max(1, pageSize), 200);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("pageNo", safePageNo);
        body.put("pageSize", safePageSize);
        boolean filtered = false;
        if (StringUtils.hasText(personName)) {
            body.put("personName", personName.trim());
            filtered = true;
        }
        if (StringUtils.hasText(phoneNo)) {
            body.put("phoneNo", phoneNo.trim());
            filtered = true;
        }

        String api = filtered ? "/api/resource/v2/person/advance/personList" : "/api/resource/v2/person/personList";
        JsonNode data = artemisClient.postArtemisData(api, body);
        long total = data == null ? 0L : data.path("total").asLong(0L);
        JsonNode listNode = data == null ? null : data.get("list");

        List<PersonItem> list = new ArrayList<>();
        if (listNode != null && listNode.isArray()) {
            for (JsonNode n : listNode) {
                list.add(new PersonItem(
                        text(n, "personId"),
                        text(n, "personName"),
                        n.hasNonNull("gender") ? n.get("gender").asInt() : null,
                        text(n, "phoneNo"),
                        text(n, "jobNo"),
                        text(n, "orgIndexCode"),
                        text(n, "orgName"),
                        formatRegionPath(text(n, "orgPathName")),
                        n.hasNonNull("faceNum") ? n.get("faceNum").asInt() : 0,
                        text(n, "createTime")
                ));
            }
        }
        return new PersonPageResult(total, safePageNo, safePageSize, list);
    }

    public HikvisionArtemisClient.PictureResult fetchEventPicture(String svrIndexCode, String picUri) {
        if (!StringUtils.hasText(svrIndexCode) || !StringUtils.hasText(picUri)) {
            throw new BizException("缺少抓拍图片标识参数");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("svrIndexCode", svrIndexCode.trim());
        body.put("picUri", picUri.trim());
        return artemisClient.fetchRedirectedPicture("/api/acs/v1/event/pictures", body);
    }

    /**
     * 查询海康梯控主机（DS-K2210 等）及其下属楼层通道与在线状态。
     */
    public ElevatorOverviewResult listElevators(String keyword) {
        boolean cacheable = !StringUtils.hasText(keyword);
        long nowMs = System.currentTimeMillis();
        if (cacheable && elevatorCache != null && (nowMs - elevatorCacheAtMs) < 30_000L) {
            return elevatorCache;
        }
        Map<String, Object> devBody = new LinkedHashMap<>();
        devBody.put("pageNo", 1);
        devBody.put("pageSize", 200);
        if (StringUtils.hasText(keyword)) {
            devBody.put("name", keyword.trim());
        }
        JsonNode devData = artemisClient.postArtemisData("/api/resource/v2/ecsDevice/search", devBody);
        JsonNode devList = devData == null ? null : devData.get("list");

        List<String> controllerCodes = new ArrayList<>();
        if (devList != null && devList.isArray()) {
            for (JsonNode n : devList) {
                String code = text(n, "indexCode");
                if (StringUtils.hasText(code)) controllerCodes.add(code);
            }
        }

        Map<String, AcsDeviceOnlineInfo> ladderOnlineMap = fetchAllDeviceOnlineMap(controllerCodes);
        Map<String, List<FloorItem>> floorsByParent = fetchFloorsGroupedByController();

        List<ElevatorControllerItem> controllers = new ArrayList<>();
        int onlineCount = 0;
        int offlineCount = 0;
        int totalFloors = 0;
        if (devList != null && devList.isArray()) {
            for (JsonNode n : devList) {
                String code = text(n, "indexCode");
                if (!StringUtils.hasText(code)) continue;
                AcsDeviceOnlineInfo onlineInfo = ladderOnlineMap.get(code);
                Integer online = onlineInfo == null ? null : onlineInfo.online();
                if (online == null && n.hasNonNull("status")) {
                    int st = n.get("status").asInt(-1);
                    if (st == 1 || st == 0) online = st;
                }
                if (Integer.valueOf(1).equals(online)) {
                    onlineCount++;
                } else if (Integer.valueOf(0).equals(online)) {
                    offlineCount++;
                }
                List<FloorItem> floors = floorsByParent.getOrDefault(code, List.of());
                totalFloors += floors.size();
                controllers.add(new ElevatorControllerItem(
                        code,
                        firstNonBlank(text(n, "name"), code),
                        firstNonBlank(text(n, "deviceModel"), onlineInfo == null ? "" : onlineInfo.deviceType()),
                        firstNonBlank(onlineInfo == null ? "" : onlineInfo.ip(), text(n, "ip"), text(n, "devIp")),
                        formatRegionPath(text(n, "regionPathName")),
                        online,
                        onlineLabel(online),
                        floors.size(),
                        floors
                ));
            }
        }
        // 按电梯编号自然排序（电梯1、电梯2 ... 电梯13）
        controllers.sort(Comparator.comparingInt(c -> extractNumberOrder(c.name())));
        ElevatorOverviewResult result = new ElevatorOverviewResult(controllers.size(), onlineCount, offlineCount, totalFloors, controllers);
        if (cacheable) {
            elevatorCache = result;
            elevatorCacheAtMs = System.currentTimeMillis();
        }
        return result;
    }

    /** 近 24h 通行活跃门禁点缓存（60 秒刷新，避免高频拉取事件接口） */
    private volatile long recentActiveCacheAtMs = 0L;
    private volatile Set<String> recentActiveCache = Set.of();

    private Set<String> fetchRecentlyActiveDoorCodes() {
        long nowMs = System.currentTimeMillis();
        if (nowMs - recentActiveCacheAtMs < 60_000L) {
            return recentActiveCache;
        }
        Set<String> active = new HashSet<>();
        try {
            ZonedDateTime now = ZonedDateTime.now(CN_ZONE);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("pageNo", 1);
            body.put("pageSize", 200);
            body.put("startTime", now.minusHours(24).format(HIK_ISO_FORMATTER));
            body.put("endTime", now.format(HIK_ISO_FORMATTER));
            JsonNode data = artemisClient.postArtemisData("/api/acs/v2/door/events", body);
            JsonNode list = data == null ? null : data.get("list");
            if (list != null && list.isArray()) {
                for (JsonNode n : list) {
                    String doorCode = text(n, "doorIndexCode");
                    if (StringUtils.hasText(doorCode)) {
                        active.add(doorCode.trim());
                    }
                }
            }
        } catch (Exception e) {
            log.debug("拉取近24h通行活跃门禁点降级跳过: {}", e.getMessage());
        }
        recentActiveCache = Set.copyOf(active);
        recentActiveCacheAtMs = nowMs;
        return recentActiveCache;
    }

    /**
     * 合并拉取海康 NMS 中门禁控制器、梯控主机（ladder_controller / ecs_device）在线状态，
     * 同时支持按明确 indexCodes 精确查询与全量分页拉取，避免海康 iSC 未传 indexCodes 漏返或误判离线。
     */
    private Map<String, AcsDeviceOnlineInfo> fetchAllDeviceOnlineMap(List<String> targetIndexCodes) {
        Map<String, AcsDeviceOnlineInfo> merged = new HashMap<>();
        putOnlineRecords(merged, "/api/nms/v1/online/acs_device/get", targetIndexCodes);
        putOnlineRecords(merged, "/api/nms/v1/online/ladder_controller/get", targetIndexCodes);
        putOnlineRecords(merged, "/api/nms/v1/online/ecs_device/get", targetIndexCodes);
        return merged;
    }

    private Map<String, AcsDeviceOnlineInfo> fetchDoorOnlineMap(List<String> doorCodes) {
        Map<String, AcsDeviceOnlineInfo> map = new HashMap<>();
        putOnlineRecords(map, "/api/nms/v1/online/door/get", doorCodes);
        return map;
    }

    private void putOnlineRecords(Map<String, AcsDeviceOnlineInfo> target, String apiPath, List<String> indexCodes) {
        // 先按明确 indexCodes 查询（与 camera/get 契约一致），若无结果或调用方未传再全量拉取兜底
        boolean gotAny = false;
        if (indexCodes != null && !indexCodes.isEmpty()) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("indexCodes", indexCodes);
            body.put("pageNo", 1);
            body.put("pageSize", Math.min(500, Math.max(20, indexCodes.size())));
            gotAny = queryAndMergeOnline(target, apiPath, body);
        }
        if (!gotAny) {
            queryAndMergeOnline(target, apiPath, Map.of("pageNo", 1, "pageSize", 500));
        }
    }

    private boolean queryAndMergeOnline(Map<String, AcsDeviceOnlineInfo> target, String apiPath, Map<String, Object> body) {
        try {
            JsonNode data = artemisClient.postArtemisData(apiPath, body);
            JsonNode list = data == null ? null : data.get("list");
            if (list == null || !list.isArray() || list.isEmpty()) return false;
            for (JsonNode n : list) {
                String code = firstNonBlank(text(n, "indexCode"), text(n, "deviceIndexCode"));
                if (!StringUtils.hasText(code)) continue;
                Integer online = null;
                if (n.hasNonNull("online")) {
                    int val = n.get("online").asInt(-1);
                    if (val == 1 || val == 0) online = val;
                } else if (n.hasNonNull("status")) {
                    int val = n.get("status").asInt(-1);
                    if (val == 1 || val == 0) online = val;
                }
                String deviceType = firstNonBlank(text(n, "deviceType"), text(n, "treatyType"));
                String ip = firstNonBlank(text(n, "ip"), text(n, "devIp"));
                AcsDeviceOnlineInfo existing = target.get(code);
                Integer mergedOnline;
                if (existing != null && Integer.valueOf(1).equals(existing.online())) {
                    mergedOnline = 1;
                } else if (online != null) {
                    mergedOnline = online;
                } else {
                    mergedOnline = existing == null ? null : existing.online();
                }
                target.put(code, new AcsDeviceOnlineInfo(
                        mergedOnline,
                        firstNonBlank(deviceType, existing == null ? "" : existing.deviceType()),
                        firstNonBlank(ip, existing == null ? "" : existing.ip())
                ));
            }
            return true;
        } catch (Exception e) {
            log.debug("拉取海康设备在线状态失败 path={}（已降级忽略）: {}", apiPath, e.getMessage());
            return false;
        }
    }

    private Map<String, List<FloorItem>> fetchFloorsGroupedByController() {
        Map<String, List<FloorItem>> grouped = new HashMap<>();
        try {
            int pageNo = 1;
            int pageSize = 200;
            for (int guard = 0; guard < 10; guard++) {
                JsonNode data = artemisClient.postArtemisData(
                        "/api/resource/v2/floor/search",
                        Map.of("pageNo", pageNo, "pageSize", pageSize)
                );
                JsonNode list = data == null ? null : data.get("list");
                if (list == null || !list.isArray() || list.isEmpty()) break;
                for (JsonNode n : list) {
                    String parent = text(n, "parentIndexCode");
                    if (!StringUtils.hasText(parent)) continue;
                    Integer floorNo = n.hasNonNull("floorNo") ? n.get("floorNo").asInt() : null;
                    grouped.computeIfAbsent(parent, k -> new ArrayList<>()).add(new FloorItem(
                            text(n, "indexCode"),
                            firstNonBlank(text(n, "name"), floorNo == null ? "楼层" : floorNo + "F"),
                            floorNo,
                            text(n, "channelNo"),
                            parent
                    ));
                }
                long total = data.path("total").asLong(0L);
                if ((long) pageNo * pageSize >= total || list.size() < pageSize) break;
                pageNo++;
            }
            for (List<FloorItem> floors : grouped.values()) {
                floors.sort(Comparator.comparingInt(f -> f.floorNo() == null ? 999 : f.floorNo()));
            }
        } catch (Exception e) {
            log.debug("拉取海康梯控楼层通道失败（已降级忽略）: {}", e.getMessage());
        }
        return grouped;
    }

    private static int extractNumberOrder(String name) {
        if (name == null) return 9999;
        String digits = name.replaceAll("\\D+", "");
        if (digits.isEmpty()) return 9999;
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return 9999;
        }
    }

    private record AcsDeviceOnlineInfo(Integer online, String deviceType, String ip) {}

    private Map<String, Integer> fetchDoorStates(List<String> doorIndexCodes) {
        if (doorIndexCodes == null || doorIndexCodes.isEmpty()) {
            return Map.of();
        }
        Map<String, Integer> map = new HashMap<>();
        try {
            JsonNode data = artemisClient.postArtemisData(
                    "/api/acs/v1/door/states",
                    Map.of("doorIndexCodes", doorIndexCodes)
            );
            JsonNode authList = data == null ? null : data.get("authDoorList");
            if (authList != null && authList.isArray()) {
                for (JsonNode n : authList) {
                    String code = text(n, "doorIndexCode");
                    if (StringUtils.hasText(code) && n.hasNonNull("doorState")) {
                        map.put(code, n.get("doorState").asInt());
                    }
                }
            }
        } catch (Exception e) {
            log.debug("拉取海康门禁开关状态失败（已降级忽略）: {}", e.getMessage());
        }
        return map;
    }

    public static String translateEventLabel(String eventName, Integer eventType) {
        String key = eventName == null ? "" : eventName.trim().toLowerCase(Locale.ROOT);
        if (key.contains("successface")) return "人脸认证通过";
        if (key.contains("failface")) return "人脸认证失败";
        if (key.contains("successcard")) return "刷卡认证通过";
        if (key.contains("failcard") || key.contains("invalidcard")) return "刷卡认证失败";
        if (key.contains("qrcode")) return "二维码认证通过";
        if (key.contains("finger")) return "指纹认证通过";
        if (key.contains("password")) return "密码认证通过";
        if (key.contains("remoteopen") || key.contains("remotectrl")) return "远程开门";
        if (key.contains("button")) return "出门按钮开门";
        if (key.contains("dooropen")) return "门打开";
        if (key.contains("doorclose")) return "门关闭";
        if (eventType != null) {
            return switch (eventType) {
                case 196893 -> "人脸认证通过";
                case 196894 -> "人脸认证失败";
                case 198914 -> "合法卡认证通过";
                case 198916 -> "二维码认证通过";
                case 197127 -> "远程开门";
                case 197151 -> "指纹认证通过";
                default -> StringUtils.hasText(eventName) ? eventName : ("事件 " + eventType);
            };
        }
        return StringUtils.hasText(eventName) ? eventName : "通行事件";
    }

    public static String doorStateLabel(Integer state) {
        if (state == null) return "未知";
        return switch (state) {
            case 0 -> "常开/初始";
            case 1 -> "开门";
            case 2 -> "关门";
            case 3 -> "常闭";
            default -> "状态 " + state;
        };
    }

    public static String controlTypeLabel(int controlType) {
        return switch (controlType) {
            case 0 -> "设为常开";
            case 1 -> "远程关门";
            case 2 -> "远程开门";
            case 3 -> "设为常闭";
            default -> "控制(" + controlType + ")";
        };
    }

    private static String onlineLabel(Integer online) {
        if (online == null) return "未上报";
        return online == 1 ? "在线" : "离线";
    }

    private static String inAndOutLabel(Integer inOut) {
        if (inOut == null) return "-";
        return switch (inOut) {
            case 1 -> "进";
            case 0 -> "出";
            default -> "-";
        };
    }

    static String normalizeHikTime(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) return s;
        if (s.contains("T") && (s.contains("+") || s.endsWith("Z"))) {
            return s;
        }
        // 将 yyyy-MM-dd HH:mm:ss 转为 yyyy-MM-ddTHH:mm:ss+08:00
        if (s.matches("^\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}$")) {
            return s.replace(' ', 'T') + "+08:00";
        }
        if (s.matches("^\\d{4}-\\d{2}-\\d{2}$")) {
            return s + "T00:00:00+08:00";
        }
        return s;
    }

    private static String formatRegionPath(String raw) {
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
}
