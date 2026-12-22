package com.zhyq.park.iot.hikvision;

import com.fasterxml.jackson.databind.JsonNode;
import com.zhyq.park.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.*;

/**
 * 海康 iSecure Center 智慧停车场（PMS）按需对接服务。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HikvisionParkingService {

    private static final Set<Integer> ALLOWED_ROADWAY_COMMANDS = Set.of(0, 1, 3);

    private final HikvisionArtemisClient artemisClient;

    public record ParkItem(
            String parkIndexCode,
            String parkName,
            String parentParkIndexCode,
            Integer totalPlace,
            Integer leftPlace,
            Integer totalPermPlace,
            Integer leftPermPlace,
            Integer totalReservePlace,
            Integer leftReservePlace
    ) {}

    public record EntranceItem(
            String entranceIndexCode,
            String entranceName,
            String parkIndexCode,
            Integer roadNum
    ) {}

    public record ParkingOverview(
            boolean configured,
            int parkCount,
            int totalSpace,
            int leftSpace,
            long inParkCount,
            List<ParkItem> parks,
            List<EntranceItem> entrances,
            String hint
    ) {}

    public record CrossRecordItem(
            String crossRecordSyscode,
            String parkSyscode,
            String parkName,
            String entranceName,
            String roadwayName,
            String plateNo,
            String plateTypeName,
            String vehicleTypeName,
            Integer vehicleOut,
            String vehicleOutLabel,
            String crossTime,
            String releaseWayName,
            String vehiclePicUri,
            String plateNoPicUri
    ) {}

    public record CrossRecordPageResult(
            long total,
            int pageNo,
            int pageSize,
            List<CrossRecordItem> list
    ) {}

    public record InParkCarItem(
            String parkSyscode,
            String parkName,
            String plateNo,
            String inTime,
            String inRecordSyscode,
            String parkTime,
            String cardNo
    ) {}

    public record InParkCarPageResult(
            long total,
            int pageNo,
            int pageSize,
            List<InParkCarItem> list
    ) {}

    public record VehicleItem(
            String vehicleId,
            String plateNo,
            String personId,
            String personName,
            Integer plateType,
            String plateTypeName,
            Integer vehicleType,
            String vehicleTypeName,
            String description
    ) {}

    public record VehiclePageResult(
            long total,
            int pageNo,
            int pageSize,
            List<VehicleItem> list
    ) {}

    public ParkingOverview overview() {
        HikvisionArtemisClient.ResolvedConfig cfg = artemisClient.resolveConfig();
        if (!cfg.configured()) {
            return new ParkingOverview(false, 0, 0, 0, 0, List.of(), List.of(),
                    "尚未配置海康 OpenAPI 凭据，请先在「智能安防」完成海康平台接入配置");
        }

        JsonNode parkListNode = artemisClient.postArtemisData("/api/resource/v1/park/parkList", Map.of());
        Map<String, JsonNode> spaceMap = new HashMap<>();
        try {
            JsonNode remainNode = artemisClient.postArtemisData("/api/pms/v1/park/remainSpaceNum", Map.of());
            if (remainNode != null && remainNode.isArray()) {
                for (JsonNode s : remainNode) {
                    String code = text(s, "parkSyscode");
                    if (StringUtils.hasText(code)) {
                        spaceMap.put(code, s);
                    }
                }
            }
        } catch (Exception e) {
            log.debug("查询海康剩余车位数失败（已降级忽略）: {}", e.getMessage());
        }

        List<ParkItem> parks = new ArrayList<>();
        int totalSpace = 0;
        int leftSpace = 0;
        if (parkListNode != null && parkListNode.isArray()) {
            for (JsonNode p : parkListNode) {
                String code = text(p, "parkIndexCode");
                JsonNode sp = spaceMap.get(code);
                int tPlace = sp == null ? 0 : sp.path("totalPlace").asInt(0);
                int lPlace = sp == null ? 0 : sp.path("leftPlace").asInt(0);
                totalSpace += tPlace;
                leftSpace += lPlace;
                parks.add(new ParkItem(
                        code,
                        firstNonBlank(text(p, "parkName"), code),
                        text(p, "parentParkIndexCode"),
                        tPlace,
                        lPlace,
                        sp == null ? 0 : sp.path("totalPermPlace").asInt(0),
                        sp == null ? 0 : sp.path("leftPermPlace").asInt(0),
                        sp == null ? 0 : sp.path("totalReservePlace").asInt(0),
                        sp == null ? 0 : sp.path("leftReservePlace").asInt(0)
                ));
            }
        }

        List<EntranceItem> entrances = new ArrayList<>();
        if (!parks.isEmpty()) {
            try {
                String joinedCodes = String.join(",", parks.stream().map(ParkItem::parkIndexCode).toList());
                JsonNode entNode = artemisClient.postArtemisData(
                        "/api/resource/v1/entrance/entranceList",
                        Map.of("parkIndexCodes", joinedCodes)
                );
                if (entNode != null && entNode.isArray()) {
                    for (JsonNode e : entNode) {
                        entrances.add(new EntranceItem(
                                text(e, "entranceIndexCode"),
                                text(e, "entranceName"),
                                text(e, "parkIndexCode"),
                                e.path("roadNum").asInt(0)
                        ));
                    }
                }
            } catch (Exception e) {
                log.debug("查询海康出入口列表失败（已降级忽略）: {}", e.getMessage());
            }
        }

        long inParkCount = 0L;
        try {
            JsonNode tempNode = artemisClient.postArtemisData(
                    "/api/pms/v1/tempCarInRecords/page",
                    Map.of("pageNo", 1, "pageSize", 1)
            );
            inParkCount = tempNode == null ? 0L : tempNode.path("total").asLong(0L);
        } catch (Exception e) {
            log.debug("查询海康在场车辆总数失败（已降级忽略）: {}", e.getMessage());
        }

        String hint = parks.isEmpty()
                ? "海康 PMS 停车场 OpenAPI 已连通并授权，但当前海康平台尚未录入车场/道闸资源；完成录入后本页将自动呈现车位、过车与在场车辆数据。"
                : "";

        return new ParkingOverview(true, parks.size(), totalSpace, leftSpace, inParkCount, parks, entrances, hint);
    }

    public CrossRecordPageResult searchCrossRecords(String plateNo,
                                                    String parkSyscode,
                                                    String startTime,
                                                    String endTime,
                                                    int pageNo,
                                                    int pageSize) {
        int safePageNo = Math.max(1, pageNo);
        int safePageSize = Math.min(Math.max(1, pageSize), 100);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("pageNo", safePageNo);
        body.put("pageSize", safePageSize);
        if (StringUtils.hasText(plateNo)) body.put("plateNo", plateNo.trim().toUpperCase(Locale.ROOT));
        if (StringUtils.hasText(parkSyscode)) body.put("parkSyscode", parkSyscode.trim());
        if (StringUtils.hasText(startTime)) body.put("startTime", HikvisionAccessService.normalizeHikTime(startTime));
        if (StringUtils.hasText(endTime)) body.put("endTime", HikvisionAccessService.normalizeHikTime(endTime));

        JsonNode data = artemisClient.postArtemisData("/api/pms/v1/crossRecords/page", body);
        long total = data == null ? 0L : data.path("total").asLong(0L);
        JsonNode listNode = data == null ? null : data.get("list");

        List<CrossRecordItem> items = new ArrayList<>();
        if (listNode != null && listNode.isArray()) {
            for (JsonNode n : listNode) {
                Integer out = n.hasNonNull("vehicleOut") ? n.get("vehicleOut").asInt() : null;
                items.add(new CrossRecordItem(
                        text(n, "crossRecordSyscode"),
                        text(n, "parkSyscode"),
                        text(n, "parkName"),
                        text(n, "entranceName"),
                        text(n, "roadwayName"),
                        text(n, "plateNo"),
                        text(n, "plateTypeName"),
                        text(n, "vehicleTypeName"),
                        out,
                        out == null ? "-" : (out == 1 ? "出场" : "进场"),
                        text(n, "crossTime"),
                        text(n, "releaseWayName"),
                        text(n, "vehiclePicUri"),
                        text(n, "plateNoPicUri")
                ));
            }
        }
        return new CrossRecordPageResult(total, safePageNo, safePageSize, items);
    }

    public InParkCarPageResult searchInParkCars(String plateNo, String parkSyscode, int pageNo, int pageSize) {
        int safePageNo = Math.max(1, pageNo);
        int safePageSize = Math.min(Math.max(1, pageSize), 100);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("pageNo", safePageNo);
        body.put("pageSize", safePageSize);
        if (StringUtils.hasText(plateNo)) body.put("plateNo", plateNo.trim().toUpperCase(Locale.ROOT));
        if (StringUtils.hasText(parkSyscode)) body.put("parkSyscode", parkSyscode.trim());

        JsonNode data = artemisClient.postArtemisData("/api/pms/v1/tempCarInRecords/page", body);
        long total = data == null ? 0L : data.path("total").asLong(0L);
        JsonNode listNode = data == null ? null : data.get("list");

        List<InParkCarItem> items = new ArrayList<>();
        if (listNode != null && listNode.isArray()) {
            for (JsonNode n : listNode) {
                items.add(new InParkCarItem(
                        text(n, "parkSyscode"),
                        text(n, "parkName"),
                        text(n, "plateNo"),
                        text(n, "inTime"),
                        text(n, "inRecordSyscode"),
                        text(n, "parkTime"),
                        text(n, "cardNo")
                ));
            }
        }
        return new InParkCarPageResult(total, safePageNo, safePageSize, items);
    }

    public VehiclePageResult searchVehicles(String plateNo, String personName, int pageNo, int pageSize) {
        int safePageNo = Math.max(1, pageNo);
        int safePageSize = Math.min(Math.max(1, pageSize), 100);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("pageNo", safePageNo);
        body.put("pageSize", safePageSize);
        if (StringUtils.hasText(plateNo)) body.put("plateNo", plateNo.trim().toUpperCase(Locale.ROOT));
        if (StringUtils.hasText(personName)) body.put("personName", personName.trim());

        JsonNode data = artemisClient.postArtemisData("/api/resource/v2/vehicle/advance/vehicleList", body);
        long total = data == null ? 0L : data.path("total").asLong(0L);
        JsonNode listNode = data == null ? null : data.get("list");

        List<VehicleItem> items = new ArrayList<>();
        if (listNode != null && listNode.isArray()) {
            for (JsonNode n : listNode) {
                Integer plateType = n.hasNonNull("plateType") ? n.get("plateType").asInt() : null;
                Integer vehicleType = n.hasNonNull("vehicleType") ? n.get("vehicleType").asInt() : null;
                items.add(new VehicleItem(
                        text(n, "vehicleId"),
                        text(n, "plateNo"),
                        text(n, "personId"),
                        text(n, "personName"),
                        plateType,
                        firstNonBlank(text(n, "plateTypeName"), plateTypeLabel(plateType)),
                        vehicleType,
                        firstNonBlank(text(n, "vehicleTypeName"), vehicleTypeLabel(vehicleType)),
                        text(n, "description")
                ));
            }
        }
        return new VehiclePageResult(total, safePageNo, safePageSize, items);
    }

    public Map<String, Object> addVehicle(String plateNo,
                                          String personId,
                                          Integer plateType,
                                          Integer plateColor,
                                          Integer vehicleType,
                                          String description) {
        if (!StringUtils.hasText(plateNo)) {
            throw new BizException("车牌号不能为空");
        }
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("clientId", (int) (System.currentTimeMillis() % 1_000_000));
        item.put("plateNo", plateNo.trim().toUpperCase(Locale.ROOT));
        if (StringUtils.hasText(personId)) {
            item.put("personId", personId.trim());
        }
        item.put("plateType", plateType == null ? 0 : plateType);
        item.put("plateColor", plateColor == null ? 0 : plateColor);
        item.put("vehicleType", vehicleType == null ? 1 : vehicleType);
        if (StringUtils.hasText(description)) {
            item.put("description", description.trim());
        }

        JsonNode data = artemisClient.postArtemisData("/api/resource/v1/vehicle/batch/add", List.of(item));
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("plateNo", plateNo.trim().toUpperCase(Locale.ROOT));
        if (data != null && data.has("successes") && data.get("successes").isArray() && !data.get("successes").isEmpty()) {
            res.put("vehicleId", text(data.get("successes").get(0), "vehicleId"));
        }
        if (data != null && data.has("failures") && data.get("failures").isArray() && !data.get("failures").isEmpty()) {
            JsonNode fail = data.get("failures").get(0);
            throw new BizException("车辆登记失败：" + firstNonBlank(text(fail, "msg"), text(fail, "code")));
        }
        return res;
    }

    public void deleteVehicle(String vehicleId) {
        if (!StringUtils.hasText(vehicleId)) {
            throw new BizException("vehicleId 不能为空");
        }
        artemisClient.postArtemisData(
                "/api/resource/v1/vehicle/batch/delete",
                Map.of("vehicleIds", List.of(vehicleId.trim()))
        );
    }

    /**
     * 远程道闸控制：0=落杆，1=开闸，3=常开。
     */
    public Map<String, Object> controlRoadway(String roadwaySyscode, int command) {
        if (!StringUtils.hasText(roadwaySyscode)) {
            throw new BizException("车道编码 roadwaySyscode 不能为空");
        }
        if (!ALLOWED_ROADWAY_COMMANDS.contains(command)) {
            throw new BizException("不支持的道闸控制指令：" + command + "（可选：0落杆、1开闸、3常开）");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("roadwaySyscode", roadwaySyscode.trim());
        body.put("command", command);
        artemisClient.postArtemisData("/api/pms/v1/deviceControl", body);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("roadwaySyscode", roadwaySyscode.trim());
        res.put("command", command);
        res.put("commandLabel", command == 1 ? "远程开闸" : (command == 3 ? "道闸常开" : "远程落杆"));
        return res;
    }

    private static String plateTypeLabel(Integer type) {
        if (type == null) return "标准民用车";
        return switch (type) {
            case 0 -> "标准民用车";
            case 1 -> "02式民用车";
            case 2 -> "武警车";
            case 3 -> "警车";
            case 13 -> "新能源车";
            default -> "其他";
        };
    }

    private static String vehicleTypeLabel(Integer type) {
        if (type == null) return "小型车";
        return switch (type) {
            case 0 -> "其他车";
            case 1 -> "小型车";
            case 2 -> "大型车";
            case 3 -> "摩托车";
            default -> "小型车";
        };
    }

    private static String text(JsonNode node, String field) {
        return (node != null && node.hasNonNull(field)) ? node.get(field).asText("") : "";
    }

    private static String firstNonBlank(String a, String b) {
        return StringUtils.hasText(a) ? a : (b == null ? "" : b);
    }
}
