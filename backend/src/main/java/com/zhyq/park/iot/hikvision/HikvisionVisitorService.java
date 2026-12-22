package com.zhyq.park.iot.hikvision;

import com.fasterxml.jackson.databind.JsonNode;
import com.zhyq.park.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 海康 iSecure Center 访客预约（Visitor）双向对接服务。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HikvisionVisitorService {

    private static final ZoneId CN_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter HIK_ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss+08:00");

    private final HikvisionArtemisClient artemisClient;
    private final HikvisionAccessService accessService;

    public record PrivilegeGroupItem(
            String privilegeGroupId,
            String privilegeGroupName,
            Integer isDefault,
            String parkId,
            String remark
    ) {}

    public record HikAppointmentItem(
            String orderId,
            String appointRecordId,
            String visitorName,
            String phoneNo,
            String plateNo,
            String receptionistId,
            String receptionistName,
            String visitPurpose,
            Integer visitorStatus,
            String visitorStatusLabel,
            String reserveType,
            String visitStartTime,
            String visitEndTime,
            String qrCode,
            String verificationCode,
            String privilegeGroupNames,
            String updateTime
    ) {}

    public record HikAppointmentPageResult(
            long total,
            int pageNo,
            int pageSize,
            List<HikAppointmentItem> list
    ) {}

    public record HikVisitingItem(
            String orderId,
            String visitorName,
            String phoneNo,
            String plateNo,
            String receptionistName,
            String visitPurpose,
            Integer visitorStatus,
            String visitorStatusLabel,
            String visitStartTime,
            String visitEndTime,
            String plannedStartTime,
            String plannedEndTime,
            String verificationCode,
            String qrCode,
            Integer personNum
    ) {}

    public record HikVisitingPageResult(
            long total,
            int pageNo,
            int pageSize,
            List<HikVisitingItem> list
    ) {}

    public record AppointmentCreateCmd(
            String visitorName,
            String phoneNo,
            Integer gender,
            String plateNo,
            String receptionistId,
            String receptionistName,
            String visitStartTime,
            String visitEndTime,
            String visitPurpose,
            List<String> privilegeGroupIds
    ) {}

    public record AppointmentCreateResult(
            String orderId,
            String appointRecordId,
            String qrCode,
            String verificationCode,
            String receptionistId,
            String receptionistName,
            String visitStartTime,
            String visitEndTime
    ) {}

    public List<PrivilegeGroupItem> listPrivilegeGroups() {
        JsonNode data = artemisClient.postArtemisData(
                "/api/visitor/v1/privilege/group",
                Map.of("pageNo", 1, "pageSize", 50)
        );
        JsonNode list = data == null ? null : data.get("list");
        List<PrivilegeGroupItem> res = new ArrayList<>();
        if (list != null && list.isArray()) {
            for (JsonNode n : list) {
                res.add(new PrivilegeGroupItem(
                        text(n, "privilegeGroupId"),
                        text(n, "privilegeGroupName"),
                        n.hasNonNull("isDefault") ? n.get("isDefault").asInt() : 0,
                        text(n, "parkId"),
                        text(n, "remark")
                ));
            }
        }
        return res;
    }

    public HikAppointmentPageResult listAppointments(String visitorName,
                                                     String phoneNo,
                                                     String visitStartTimeBegin,
                                                     String visitStartTimeEnd,
                                                     int pageNo,
                                                     int pageSize) {
        int safePageNo = Math.max(1, pageNo);
        int safePageSize = Math.min(Math.max(1, pageSize), 100);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("pageNo", safePageNo);
        body.put("pageSize", safePageSize);
        if (StringUtils.hasText(visitorName)) {
            body.put("visitorName", visitorName.trim());
        }
        if (StringUtils.hasText(phoneNo)) {
            body.put("phoneNo", phoneNo.trim());
        }
        if (StringUtils.hasText(visitStartTimeBegin)) {
            body.put("visitStartTimeBegin", HikvisionAccessService.normalizeHikTime(visitStartTimeBegin));
        }
        if (StringUtils.hasText(visitStartTimeEnd)) {
            body.put("visitStartTimeEnd", HikvisionAccessService.normalizeHikTime(visitStartTimeEnd));
        }

        JsonNode data = artemisClient.postArtemisData("/api/visitor/v2/appointment/records", body);
        long total = data == null ? 0L : data.path("total").asLong(0L);
        JsonNode listNode = data == null ? null : data.get("list");

        List<HikAppointmentItem> items = new ArrayList<>();
        if (listNode != null && listNode.isArray()) {
            for (JsonNode n : listNode) {
                Integer status = n.hasNonNull("visitorStatus") ? n.get("visitorStatus").asInt() : null;
                items.add(new HikAppointmentItem(
                        text(n, "orderId"),
                        text(n, "appointRecordId"),
                        text(n, "visitorName"),
                        text(n, "phoneNo"),
                        text(n, "plateNo"),
                        text(n, "receptionistId"),
                        text(n, "receptionistName"),
                        text(n, "visitPurpose"),
                        status,
                        visitorStatusLabel(status),
                        text(n, "reserveType"),
                        text(n, "visitStartTime"),
                        text(n, "visitEndTime"),
                        firstNonBlank(text(n, "QRCode"), text(n, "qrCode")),
                        text(n, "verificationCode"),
                        text(n, "privilegeGroupNames"),
                        text(n, "updateTime")
                ));
            }
        }
        return new HikAppointmentPageResult(total, safePageNo, safePageSize, items);
    }

    public HikVisitingPageResult listVisitingRecords(String visitorName, String phoneNo, int pageNo, int pageSize) {
        int safePageNo = Math.max(1, pageNo);
        int safePageSize = Math.min(Math.max(1, pageSize), 100);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("pageNo", safePageNo);
        body.put("pageSize", safePageSize);
        if (StringUtils.hasText(visitorName)) {
            body.put("visitorName", visitorName.trim());
        }
        if (StringUtils.hasText(phoneNo)) {
            body.put("phoneNo", phoneNo.trim());
        }

        JsonNode data = artemisClient.postArtemisData("/api/visitor/v2/visiting/records", body);
        long total = data == null ? 0L : data.path("total").asLong(0L);
        JsonNode listNode = data == null ? null : data.get("list");

        List<HikVisitingItem> items = new ArrayList<>();
        if (listNode != null && listNode.isArray()) {
            for (JsonNode n : listNode) {
                Integer status = n.hasNonNull("visitorStatus") ? n.get("visitorStatus").asInt() : null;
                items.add(new HikVisitingItem(
                        text(n, "orderId"),
                        text(n, "visitorName"),
                        text(n, "phoneNo"),
                        text(n, "plateNo"),
                        text(n, "receptionistName"),
                        text(n, "visitPurpose"),
                        status,
                        visitorStatusLabel(status),
                        text(n, "visitStartTime"),
                        text(n, "visitEndTime"),
                        text(n, "plannedStartTime"),
                        text(n, "plannedEndTime"),
                        text(n, "verificationCode"),
                        firstNonBlank(text(n, "QRCode"), text(n, "qrCode")),
                        n.hasNonNull("personNum") ? n.get("personNum").asInt() : 1
                ));
            }
        }
        return new HikVisitingPageResult(total, safePageNo, safePageSize, items);
    }

    /**
     * 向海康平台下发访客预约（自动匹配受访人 ID 与默认访客权限组）。
     */
    public AppointmentCreateResult createAppointment(AppointmentCreateCmd cmd) {
        if (cmd == null || !StringUtils.hasText(cmd.visitorName())) {
            throw new BizException("访客姓名不能为空");
        }
        if (!StringUtils.hasText(cmd.phoneNo())) {
            throw new BizException("向海康下发预约时访客手机号不能为空");
        }

        String receptionistId = cmd.receptionistId() == null ? "" : cmd.receptionistId().trim();
        String receptionistName = cmd.receptionistName() == null ? "" : cmd.receptionistName().trim();
        if (!StringUtils.hasText(receptionistId)) {
            if (!StringUtils.hasText(receptionistName)) {
                throw new BizException("请选择或填写受访人（需与海康人员库中的园区员工匹配）");
            }
            HikvisionAccessService.PersonPageResult matched = accessService.searchPersons(receptionistName, null, 1, 10);
            HikvisionAccessService.PersonItem chosen = null;
            for (HikvisionAccessService.PersonItem p : matched.list()) {
                if (receptionistName.equals(p.personName())) {
                    chosen = p;
                    break;
                }
            }
            if (chosen == null && !matched.list().isEmpty()) {
                chosen = matched.list().get(0);
            }
            if (chosen == null) {
                throw new BizException("海康人员库未找到受访人「" + receptionistName + "」，请从海康受访人下拉列表选择已录入员工");
            }
            receptionistId = chosen.personId();
            receptionistName = chosen.personName();
        }

        LocalDateTime startDt = parseLocalDateTimeOrDefault(cmd.visitStartTime(), LocalDateTime.now(CN_ZONE).plusMinutes(5));
        LocalDateTime endDt = parseLocalDateTimeOrDefault(cmd.visitEndTime(), startDt.withHour(23).withMinute(59).withSecond(0));
        if (!endDt.isAfter(startDt)) {
            endDt = startDt.plusHours(4);
        }
        String startIso = startDt.format(HIK_ISO);
        String endIso = endDt.format(HIK_ISO);

        List<String> privIds = cmd.privilegeGroupIds();
        if (privIds == null || privIds.isEmpty()) {
            try {
                List<PrivilegeGroupItem> groups = listPrivilegeGroups();
                List<String> defaults = groups.stream()
                        .filter(g -> Integer.valueOf(1).equals(g.isDefault()) && StringUtils.hasText(g.privilegeGroupId()))
                        .map(PrivilegeGroupItem::privilegeGroupId)
                        .toList();
                if (!defaults.isEmpty()) {
                    privIds = List.of(defaults.get(0));
                } else if (!groups.isEmpty()) {
                    privIds = List.of(groups.get(0).privilegeGroupId());
                }
            } catch (Exception e) {
                log.debug("自动读取海康默认访客权限组失败，将由海康按默认策略处理: {}", e.getMessage());
            }
        }

        Map<String, Object> visitorInfo = new LinkedHashMap<>();
        visitorInfo.put("visitorName", cmd.visitorName().trim());
        visitorInfo.put("gender", cmd.gender() != null && (cmd.gender() == 1 || cmd.gender() == 2) ? cmd.gender() : 1);
        visitorInfo.put("phoneNo", cmd.phoneNo().trim());
        if (StringUtils.hasText(cmd.plateNo())) {
            visitorInfo.put("plateNo", cmd.plateNo().trim().toUpperCase(Locale.ROOT));
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("receptionistId", receptionistId);
        body.put("visitStartTime", startIso);
        body.put("visitEndTime", endIso);
        body.put("visitPurpose", StringUtils.hasText(cmd.visitPurpose()) ? cmd.visitPurpose().trim() : "园区来访");
        body.put("visitorInfoList", List.of(visitorInfo));
        if (privIds != null && !privIds.isEmpty()) {
            body.put("privilegeGroupIds", privIds);
        }

        JsonNode data = artemisClient.postArtemisData("/api/visitor/v2/appointment", body);
        String orderId = "";
        String appointRecordId = "";
        String qrCode = "";
        String verificationCode = "";
        if (data != null) {
            orderId = text(data, "orderId");
            appointRecordId = text(data, "appointRecordId");
            qrCode = firstNonBlank(text(data, "QRCode"), text(data, "qrCode"));
            verificationCode = text(data, "verificationCode");
            // 部分版本把单条预约明细包在 appointmentInfoList / list 中
            JsonNode sub = data.has("appointmentInfoList") ? data.get("appointmentInfoList") : data.get("list");
            if (sub != null && sub.isArray() && !sub.isEmpty()) {
                JsonNode first = sub.get(0);
                orderId = firstNonBlank(orderId, text(first, "orderId"));
                appointRecordId = firstNonBlank(appointRecordId, text(first, "appointRecordId"));
                qrCode = firstNonBlank(qrCode, firstNonBlank(text(first, "QRCode"), text(first, "qrCode")));
                verificationCode = firstNonBlank(verificationCode, text(first, "verificationCode"));
            }
        }

        // 若接口未直接回传 QRCode，尝试通过刚创建的手机号回查最新预约记录补齐
        if (!StringUtils.hasText(qrCode) && StringUtils.hasText(cmd.phoneNo())) {
            try {
                HikAppointmentPageResult latest = listAppointments(cmd.visitorName(), cmd.phoneNo(), null, null, 1, 5);
                if (!latest.list().isEmpty()) {
                    HikAppointmentItem matched = latest.list().get(0);
                    orderId = firstNonBlank(orderId, matched.orderId());
                    appointRecordId = firstNonBlank(appointRecordId, matched.appointRecordId());
                    qrCode = firstNonBlank(qrCode, matched.qrCode());
                    verificationCode = firstNonBlank(verificationCode, matched.verificationCode());
                }
            } catch (Exception ignored) {
            }
        }

        return new AppointmentCreateResult(
                orderId, appointRecordId, qrCode, verificationCode,
                receptionistId, receptionistName, startIso, endIso
        );
    }

    public void cancelAppointment(String orderId) {
        if (!StringUtils.hasText(orderId)) {
            throw new BizException("海康预约单号 orderId 不能为空");
        }
        artemisClient.postArtemisData("/api/visitor/v1/appointment/cancel", List.of(orderId.trim()));
    }

    public static String visitorStatusLabel(Integer status) {
        if (status == null) return "未知";
        return switch (status) {
            case 1 -> "正常/待到访";
            case 2 -> "在访中";
            case 3 -> "已失效/过期";
            case 4 -> "审核中";
            case 5 -> "已取消";
            case 6 -> "已签离";
            case 7 -> "已拒绝";
            case 8 -> "超期未签离";
            default -> "状态 " + status;
        };
    }

    private static LocalDateTime parseLocalDateTimeOrDefault(String raw, LocalDateTime fallback) {
        if (!StringUtils.hasText(raw)) return fallback;
        String s = raw.trim();
        try {
            if (s.contains("T")) {
                String cut = s.replaceAll("(\\.\\d+)?([+-]\\d{2}:\\d{2}|Z)$", "");
                return LocalDateTime.parse(cut);
            }
            if (s.length() == 19) {
                return LocalDateTime.parse(s, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            }
            if (s.length() == 16) {
                return LocalDateTime.parse(s + ":00", DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            }
        } catch (Exception ignored) {
        }
        return fallback;
    }

    private static String text(JsonNode node, String field) {
        return (node != null && node.hasNonNull(field)) ? node.get(field).asText("") : "";
    }

    private static String firstNonBlank(String a, String b) {
        return StringUtils.hasText(a) ? a : (b == null ? "" : b);
    }
}
