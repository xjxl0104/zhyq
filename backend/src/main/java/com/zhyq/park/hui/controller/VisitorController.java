package com.zhyq.park.hui.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.PageResult;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.hui.entity.Visitor;
import com.zhyq.park.hui.mapper.VisitorMapper;
import com.zhyq.park.iot.hikvision.HikvisionAccessService;
import com.zhyq.park.iot.hikvision.HikvisionArtemisClient;
import com.zhyq.park.iot.hikvision.HikvisionVisitorService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Tag(name = "惠企服务-访客预约（含海康双向联动）")
@RestController
@RequestMapping("/service/visitor")
@RequiredArgsConstructor
public class VisitorController {

    private static final DateTimeFormatter LOCAL_DT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final VisitorMapper visitorMapper;
    private final HikvisionArtemisClient artemisClient;
    private final HikvisionAccessService accessService;
    private final HikvisionVisitorService hikVisitorService;

    @Operation(summary = "分页查询本地访客预约")
    @GetMapping("/page")
    public Result<PageResult<Visitor>> page(@RequestParam(defaultValue = "1") int pageNo,
                                            @RequestParam(defaultValue = "10") int pageSize,
                                            @RequestParam(required = false) Integer status) {
        LambdaQueryWrapper<Visitor> qw = new LambdaQueryWrapper<>();
        qw.eq(status != null, Visitor::getStatus, status)
          .orderByDesc(Visitor::getId);
        IPage<Visitor> p = visitorMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        return Result.ok(PageResult.of(p.getTotal(), p.getRecords()));
    }

    @Operation(summary = "访客详情")
    @GetMapping("/{id}")
    public Result<Visitor> get(@PathVariable Long id) {
        return Result.ok(visitorMapper.selectById(id));
    }

    @Operation(summary = "新增本地访客预约")
    @PostMapping
    public Result<Long> add(@RequestBody Visitor visitor) {
        if (visitor.getStatus() == null) {
            visitor.setStatus(1);
        }
        visitorMapper.insert(visitor);
        return Result.ok(visitor.getId());
    }

    @Operation(summary = "修改本地访客预约")
    @PutMapping
    public Result<Void> update(@RequestBody Visitor visitor) {
        visitorMapper.updateById(visitor);
        return Result.ok();
    }

    @Operation(summary = "删除本地访客预约")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        visitorMapper.deleteById(id);
        return Result.ok();
    }

    @Operation(summary = "审批通过（状态→2已通过，若海康已连通则自动下发海康门禁/梯控通行权限）")
    @PostMapping("/{id}/approve")
    public Result<Map<String, Object>> approve(@PathVariable Long id,
                                               @RequestBody(required = false) ApproveVisitorRequest req) {
        Visitor visitor = visitorMapper.selectById(id);
        if (visitor == null) {
            throw new BizException("访客预约记录不存在");
        }
        visitor.setStatus(2);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("hikSynced", false);

        boolean shouldSync = req == null || !Boolean.FALSE.equals(req.getSyncToHikvision());
        if (shouldSync && artemisClient.resolveConfig().configured() && StringUtils.hasText(visitor.getPhone())) {
            try {
                HikvisionVisitorService.AppointmentCreateResult hikRes = pushLocalVisitorToHik(visitor, req);
                applyHikResultToVisitor(visitor, hikRes);
                result.put("hikSynced", true);
                result.put("orderId", hikRes.orderId());
                result.put("qrCode", hikRes.qrCode());
                result.put("verificationCode", hikRes.verificationCode());
                result.put("message", "已审批通过并自动下发至海康门禁/梯控");
            } catch (Exception e) {
                log.warn("审批访客 id={} 下发海康失败（本地已通过，可稍后重试同步）: {}", id, e.getMessage());
                result.put("hikError", e.getMessage());
                result.put("message", "本地已审批通过，但下发海康失败：" + e.getMessage());
            }
        } else {
            result.put("message", "已审批通过");
        }
        visitorMapper.updateById(visitor);
        return Result.ok(result);
    }

    @Operation(summary = "手动将已存在本地访客补推下发到海康")
    @PostMapping("/{id}/sync-hik")
    public Result<Map<String, Object>> syncLocalToHik(@PathVariable Long id,
                                                      @RequestBody(required = false) ApproveVisitorRequest req) {
        Visitor visitor = visitorMapper.selectById(id);
        if (visitor == null) {
            throw new BizException("访客预约记录不存在");
        }
        HikvisionVisitorService.AppointmentCreateResult hikRes = pushLocalVisitorToHik(visitor, req);
        applyHikResultToVisitor(visitor, hikRes);
        if (visitor.getStatus() == null || visitor.getStatus() == 1) {
            visitor.setStatus(2);
        }
        visitorMapper.updateById(visitor);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("orderId", hikRes.orderId());
        res.put("qrCode", hikRes.qrCode());
        res.put("verificationCode", hikRes.verificationCode());
        res.put("receptionistName", hikRes.receptionistName());
        return Result.ok(res);
    }

    @Operation(summary = "查询海康访客对接状态及访客权限组")
    @GetMapping("/hik/status")
    public Result<Map<String, Object>> hikStatus() {
        HikvisionArtemisClient.ResolvedConfig cfg = artemisClient.resolveConfig();
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("configured", cfg.configured());
        res.put("apiUrl", cfg.baseUrl());
        if (cfg.configured()) {
            try {
                res.put("privilegeGroups", hikVisitorService.listPrivilegeGroups());
            } catch (Exception e) {
                res.put("privilegeGroups", List.of());
                res.put("warning", e.getMessage());
            }
        } else {
            res.put("privilegeGroups", List.of());
        }
        return Result.ok(res);
    }

    @Operation(summary = "搜索海康内部员工（用于受访人下拉选择）")
    @GetMapping("/hik/receptionists")
    public Result<HikvisionAccessService.PersonPageResult> searchReceptionists(
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return Result.ok(accessService.searchPersons(keyword, null, pageNo, pageSize));
    }

    @Operation(summary = "分页查询海康平台实时预约记录")
    @GetMapping("/hik/appointments")
    public Result<HikvisionVisitorService.HikAppointmentPageResult> hikAppointments(
            @RequestParam(required = false) String visitorName,
            @RequestParam(required = false) String phoneNo,
            @RequestParam(required = false) String startTimeBegin,
            @RequestParam(required = false) String startTimeEnd,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return Result.ok(hikVisitorService.listAppointments(visitorName, phoneNo, startTimeBegin, startTimeEnd, pageNo, pageSize));
    }

    @Operation(summary = "分页查询海康平台在访/来访记录")
    @GetMapping("/hik/visiting")
    public Result<HikvisionVisitorService.HikVisitingPageResult> hikVisiting(
            @RequestParam(required = false) String visitorName,
            @RequestParam(required = false) String phoneNo,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return Result.ok(hikVisitorService.listVisitingRecords(visitorName, phoneNo, pageNo, pageSize));
    }

    @Operation(summary = "直接向海康平台创建访客预约（并同步留痕到本地预约台账）")
    @PostMapping("/hik/appointment")
    public Result<HikvisionVisitorService.AppointmentCreateResult> createHikAppointment(
            @RequestBody CreateHikAppointmentRequest req) {
        HikvisionVisitorService.AppointmentCreateResult hikRes = hikVisitorService.createAppointment(
                new HikvisionVisitorService.AppointmentCreateCmd(
                        req.getVisitorName(),
                        req.getPhoneNo(),
                        req.getGender(),
                        req.getPlateNo(),
                        req.getReceptionistId(),
                        req.getReceptionistName(),
                        req.getVisitStartTime(),
                        req.getVisitEndTime(),
                        req.getVisitPurpose(),
                        req.getPrivilegeGroupIds()
                )
        );
        if (!Boolean.FALSE.equals(req.getSaveLocal())) {
            Visitor local = new Visitor();
            local.setVisitorName(req.getVisitorName());
            local.setPhone(req.getPhoneNo());
            local.setHost(StringUtils.hasText(hikRes.receptionistName()) ? hikRes.receptionistName() : req.getReceptionistName());
            local.setReason(req.getVisitPurpose());
            local.setPlateNo(req.getPlateNo());
            local.setStatus(2);
            try {
                if (StringUtils.hasText(req.getVisitStartTime()) && req.getVisitStartTime().length() >= 19) {
                    local.setVisitTime(LocalDateTime.parse(req.getVisitStartTime().substring(0, 19).replace('T', ' '), LOCAL_DT_FMT));
                } else {
                    local.setVisitTime(LocalDateTime.now());
                }
            } catch (Exception ignored) {
                local.setVisitTime(LocalDateTime.now());
            }
            applyHikResultToVisitor(local, hikRes);
            visitorMapper.insert(local);
        }
        return Result.ok(hikRes);
    }

    @Operation(summary = "取消海康平台访客预约")
    @PostMapping("/hik/appointment/cancel")
    public Result<Void> cancelHikAppointment(@RequestBody CancelHikAppointmentRequest req) {
        hikVisitorService.cancelAppointment(req.getOrderId());
        return Result.ok();
    }

    private HikvisionVisitorService.AppointmentCreateResult pushLocalVisitorToHik(Visitor visitor, ApproveVisitorRequest req) {
        String startStr = visitor.getVisitTime() == null ? null : visitor.getVisitTime().format(LOCAL_DT_FMT);
        String endStr = req == null ? null : req.getVisitEndTime();
        return hikVisitorService.createAppointment(new HikvisionVisitorService.AppointmentCreateCmd(
                visitor.getVisitorName(),
                visitor.getPhone(),
                req == null ? 1 : req.getGender(),
                visitor.getPlateNo(),
                req == null ? null : req.getReceptionistId(),
                visitor.getHost(),
                startStr,
                endStr,
                visitor.getReason(),
                req == null ? null : req.getPrivilegeGroupIds()
        ));
    }

    private static void applyHikResultToVisitor(Visitor visitor, HikvisionVisitorService.AppointmentCreateResult hikRes) {
        if (StringUtils.hasText(hikRes.qrCode())) {
            visitor.setQrCode(hikRes.qrCode());
        } else if (StringUtils.hasText(hikRes.orderId())) {
            visitor.setQrCode("HIK:" + hikRes.orderId());
        }
    }

    @Data
    public static class ApproveVisitorRequest {
        private Boolean syncToHikvision;
        private String receptionistId;
        private String visitEndTime;
        private Integer gender;
        private List<String> privilegeGroupIds;
    }

    @Data
    public static class CreateHikAppointmentRequest {
        private String visitorName;
        private String phoneNo;
        private Integer gender;
        private String plateNo;
        private String receptionistId;
        private String receptionistName;
        private String visitStartTime;
        private String visitEndTime;
        private String visitPurpose;
        private List<String> privilegeGroupIds;
        private Boolean saveLocal;
    }

    @Data
    public static class CancelHikAppointmentRequest {
        private String orderId;
    }
}
