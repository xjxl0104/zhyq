package com.zhyq.park.parkapp;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zhyq.park.common.config.MyMetaObjectHandler;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.file.entity.SysFile;
import com.zhyq.park.file.mapper.SysFileMapper;
import com.zhyq.park.file.service.FileStorageService;
import com.zhyq.park.property.entity.PmInspector;
import com.zhyq.park.property.entity.PmRoutineTask;
import com.zhyq.park.property.entity.PmRoutineTaskItem;
import com.zhyq.park.property.mapper.PmInspectorMapper;
import com.zhyq.park.property.service.RoutineInspectionService;
import com.zhyq.park.property.service.WorkOrderPhotoService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 园区服务小程序 · 物业一线现场作业（/api/pk/v1）：
 * 日常巡检（设备巡检 / 安防巡更 / 保洁检查 / 绿化检查）逐项拍照打卡、异常转工单，以及现场照片上传。
 * 规则与后台「统一巡检」一致，权限沿用员工后台账号的巡检菜单授权。
 */
@Tag(name = "园区服务小程序-现场作业")
@RestController
@RequestMapping("/pk/v1")
@RequiredArgsConstructor
public class ParkFieldController {
    static final String ROUTINE_PHOTO = "pm_routine_photo";
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final List<String> MODULES = List.of("EQUIPMENT", "PATROL", "CLEANING", "GREENING");
    private static final Map<String, String> MODULE_LABEL = Map.of(
            "EQUIPMENT", "设备巡检", "PATROL", "安防巡更", "CLEANING", "保洁检查", "GREENING", "绿化检查");

    private final ParkAppContext context;
    private final RoutineInspectionService routine;
    private final PmInspectorMapper inspectors;
    private final SysFileMapper files;
    private final FileStorageService storage;

    @Operation(summary = "今日巡检任务（四类合并，标出派给我的班次）")
    @GetMapping("/inspections")
    public Result<Map<String, Object>> inspections() {
        var me = context.current();
        if (!me.caps().inspection()) throw ParkAppController.forbidden();
        Long inspectorId = inspectorOf(me);
        List<Map<String, Object>> list = new ArrayList<>();
        for (String mod : MODULES) {
            for (Map<String, Object> row : routine.listTasks(mod, LocalDate.now(), null, null)) {
                list.add(taskView((PmRoutineTask) row.get("task"), inspectorId));
            }
        }
        // 派给我的、未完成的排前面；其余按计划开始时间。
        list.sort(Comparator.<Map<String, Object>, Boolean>comparing(m -> !(Boolean) m.get("mine"))
                .thenComparing(m -> "COMPLETED".equals(m.get("status")))
                .thenComparing(m -> Objects.toString(m.get("start"), "")));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("date", LocalDate.now().toString());
        out.put("registered", inspectorId != null);
        out.put("tasks", list);
        return Result.ok(out);
    }

    @Operation(summary = "巡检任务详情（含检查项）")
    @GetMapping("/inspections/{taskId}")
    public Result<Map<String, Object>> inspection(@PathVariable Long taskId) {
        var me = context.current();
        if (!me.caps().inspection()) throw ParkAppController.forbidden();
        return Result.ok(detailView(routine.getTaskDetail(taskId), inspectorOf(me), me));
    }

    public record CaptureRequest(List<Long> photoIds, String result, String issueCategory, String issueDesc) {}

    @Operation(summary = "检查项现场拍照打卡（照片须是本人刚上传的巡检照片）")
    @PostMapping("/inspections/{taskId}/items/{itemId}")
    public Result<Map<String, Object>> capture(@PathVariable Long taskId, @PathVariable Long itemId,
                                               @RequestBody CaptureRequest body) {
        var me = context.current();
        if (!me.caps().inspectionCapture()) throw ParkAppController.forbidden();
        String operator = MyMetaObjectHandler.currentOperator();
        String now = LocalDateTime.now().format(TS);
        List<RoutineInspectionService.PhotoProof> photos = new ArrayList<>();
        for (Long id : body == null || body.photoIds() == null ? List.<Long>of() : body.photoIds().stream().filter(Objects::nonNull).distinct().toList()) {
            SysFile f = files.selectById(id);
            // 只能用本人刚上传、尚未关联任何检查项的巡检照片，防止拿别人的或旧照片充数。
            if (f == null || !ROUTINE_PHOTO.equals(f.getBizType()) || f.getBizId() != null || !operator.equals(f.getCreateBy()))
                throw new BizException("照片不可用，请重新拍照");
            photos.add(new RoutineInspectionService.PhotoProof(f.getId(), f.getUrl(), now, me.name() + " · " + now));
        }
        if (photos.size() > 9) throw new BizException("每个检查项最多 9 张照片");
        var req = new RoutineInspectionService.CaptureItemReq(photos,
                body == null ? null : body.result(),
                body == null ? null : ParkAppService.text(Map.of("v", Objects.toString(body.issueCategory(), "")), "v", 32),
                body == null ? null : ParkAppService.text(Map.of("v", Objects.toString(body.issueDesc(), "")), "v", 500),
                me.name());
        Map<String, Object> result = routine.submitItemCapture(taskId, itemId, req);
        Map<String, Object> view = detailView(result, inspectorOf(me), me);
        view.put("autoCompleted", result.get("autoCompleted"));
        return Result.ok(view);
    }

    @Operation(summary = "巡检异常项一键转物业报修工单")
    @PostMapping("/inspections/items/{itemId}/to-workorder")
    public Result<Map<String, Object>> toWorkOrder(@PathVariable Long itemId) {
        var me = context.current();
        if (!me.caps().inspectionToOrder()) throw ParkAppController.forbidden();
        return Result.ok(routine.createWorkOrderFromItem(itemId));
    }

    @Operation(summary = "上传现场照片：purpose=inspection 巡检打卡，purpose=finish 工单完工")
    @PostMapping("/photos")
    public Result<Map<String, Object>> upload(@RequestParam("file") MultipartFile file, @RequestParam String purpose) {
        var me = context.current();
        String bizType = switch (purpose) {
            case "inspection" -> { if (!me.caps().inspectionCapture()) throw ParkAppController.forbidden(); yield ROUTINE_PHOTO; }
            case "finish" -> { if (!me.caps().workorderHandle()) throw ParkAppController.forbidden(); yield WorkOrderPhotoService.BIZ_TYPE; }
            default -> throw new BizException("不支持的照片用途");
        };
        String mime = WorkOrderPhotoService.validateUpload(file); // 只收 JPG/PNG，且能正常解码
        FileStorageService.StoredResult r = storage.store(file);
        SysFile sf = new SysFile();
        sf.setBizType(bizType);
        sf.setOriginalName(r.originalName());
        sf.setStorePath(r.storePath());
        sf.setUrl(r.url());
        sf.setFileSize(r.size());
        sf.setContentType(mime);
        sf.setExt(r.ext());
        files.insert(sf);
        return Result.ok(Map.of("id", sf.getId()));
    }

    /** 员工手机号对上后台「巡检人」档案即视为该巡检人，用来标出派给自己的班次。 */
    private Long inspectorOf(ParkAppContext.Me me) {
        if (!StringUtils.hasText(me.phone())) return null;
        PmInspector p = inspectors.selectOne(new LambdaQueryWrapper<PmInspector>()
                .eq(PmInspector::getPhone, me.phone()).eq(PmInspector::getStatus, 1)
                .orderByAsc(PmInspector::getId).last("limit 1"));
        return p == null ? null : p.getId();
    }

    private static boolean assigned(PmRoutineTask t, Long inspectorId) {
        if (inspectorId == null) return false;
        if (inspectorId.equals(t.getInspectorId())) return true;
        return StringUtils.hasText(t.getInspectorIds())
                && Arrays.stream(t.getInspectorIds().split(",")).map(String::trim).anyMatch(String.valueOf(inspectorId)::equals);
    }

    private static Map<String, Object> taskView(PmRoutineTask t, Long inspectorId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.getId());
        m.put("module", t.getModuleType());
        m.put("moduleLabel", MODULE_LABEL.getOrDefault(t.getModuleType(), "巡检"));
        m.put("name", t.getTemplateName());
        m.put("area", t.getArea());
        m.put("slot", t.getSlotLabel());
        m.put("start", t.getScheduledStart());
        m.put("deadline", t.getDeadlineTime());
        m.put("inspector", t.getInspectorName());
        m.put("total", Objects.requireNonNullElse(t.getTotalItems(), 0));
        m.put("done", Objects.requireNonNullElse(t.getCompletedItems(), 0));
        m.put("issues", Objects.requireNonNullElse(t.getIssueCount(), 0));
        m.put("status", t.getStatus());
        m.put("mine", assigned(t, inspectorId));
        return m;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> detailView(Map<String, Object> detail, Long inspectorId, ParkAppContext.Me me) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("task", taskView((PmRoutineTask) detail.get("task"), inspectorId));
        m.put("canCapture", me.caps().inspectionCapture());
        m.put("canToOrder", me.caps().inspectionToOrder());
        m.put("items", ((List<PmRoutineTaskItem>) detail.get("items")).stream().map(i -> {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("id", i.getId());
            v.put("name", i.getItemName());
            v.put("point", i.getAreaPoint());
            v.put("standard", i.getStandard());
            v.put("minPhotos", i.getMinPhotos() == null || i.getMinPhotos() < 1 ? 1 : i.getMinPhotos());
            v.put("checked", Integer.valueOf(1).equals(i.getChecked()));
            v.put("result", i.getResult());
            v.put("issueCategory", i.getIssueCategory());
            v.put("issueDesc", i.getIssueDesc());
            v.put("capturedBy", i.getCapturedBy());
            v.put("capturedTime", i.getCapturedTime());
            v.put("photoCount", StringUtils.hasText(i.getPhotoFileIds()) ? i.getPhotoFileIds().split(",").length : 0);
            v.put("workOrderCode", i.getWorkOrderCode());
            return v;
        }).toList());
        return m;
    }
}
