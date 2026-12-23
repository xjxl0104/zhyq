package com.zhyq.park.iot.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.iot.entity.Device;
import com.zhyq.park.iot.entity.IotAccessGrantLog;
import com.zhyq.park.iot.hikvision.HikvisionAccessPermissionService;
import com.zhyq.park.iot.hikvision.HikvisionAccessPermissionService.*;
import com.zhyq.park.iot.hikvision.HikvisionAccessService;
import com.zhyq.park.iot.hikvision.HikvisionArtemisClient;
import com.zhyq.park.iot.mapper.DeviceMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 智慧物联 - 门禁梯控中心（海康 iSecure Center ACS 实时对接）。
 */
@Slf4j
@Tag(name = "智慧物联-门禁梯控")
@RestController
@RequestMapping("/iot/access")
@RequiredArgsConstructor
public class HikvisionAccessController {

    private final HikvisionArtemisClient artemisClient;
    private final HikvisionAccessService accessService;
    private final HikvisionAccessPermissionService permissionService;
    private final DeviceMapper deviceMapper;

    @Operation(summary = "门禁梯控概览与平台状态")
    @GetMapping("/overview")
    public Result<Map<String, Object>> overview() {
        HikvisionArtemisClient.ResolvedConfig cfg = artemisClient.resolveConfig();
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("configured", cfg.configured());
        res.put("apiUrl", cfg.baseUrl());
        if (!cfg.configured()) {
            res.put("doorTotal", 0);
            res.put("onlineCount", 0);
            res.put("offlineCount", 0);
            res.put("personTotal", 0);
            return Result.ok(res);
        }
        HikvisionAccessService.DoorPageResult doors = accessService.listDoors(null, 1, 200);
        long personTotal = 0L;
        try {
            personTotal = accessService.searchPersons(null, null, 1, 1).total();
        } catch (Exception e) {
            log.debug("获取海康人员总数失败: {}", e.getMessage());
        }
        int elevatorTotal = 0;
        int floorTotal = 0;
        try {
            HikvisionAccessService.ElevatorOverviewResult elevators = accessService.listElevators(null);
            elevatorTotal = elevators.controllerTotal();
            floorTotal = elevators.floorTotal();
        } catch (Exception e) {
            log.debug("获取海康梯控主机总数失败: {}", e.getMessage());
        }
        res.put("doorTotal", doors.total());
        res.put("onlineCount", doors.onlineCount());
        res.put("offlineCount", doors.offlineCount());
        res.put("personTotal", personTotal);
        res.put("elevatorTotal", elevatorTotal);
        res.put("floorTotal", floorTotal);
        return Result.ok(res);
    }

    @Operation(summary = "查询海康门禁与梯控点列表（含在线与门状态）")
    @GetMapping("/doors")
    public Result<HikvisionAccessService.DoorPageResult> doors(
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "100") int pageSize) {
        return Result.ok(accessService.listDoors(keyword, pageNo, pageSize));
    }

    @Operation(summary = "查询海康梯控主机及受控楼层通道列表")
    @GetMapping("/elevators")
    public Result<HikvisionAccessService.ElevatorOverviewResult> elevators(
            @RequestParam(required = false) String keyword) {
        return Result.ok(accessService.listElevators(keyword));
    }

    @Operation(summary = "远程控制门禁（0常开、1关门、2瞬时开门、3常闭）")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/doors/control")
    public Result<Map<String, Object>> controlDoor(@RequestBody DoorControlRequest req, Authentication auth) {
        String operator = auth == null ? "unknown" : auth.getName();
        log.info("门禁远程反控审计 operator={} doorIndexCode={} controlType={}",
                operator, req.getDoorIndexCode(), req.getControlType());
        return Result.ok(accessService.controlDoor(
                req.getDoorIndexCode(),
                req.getControlType() == null ? 2 : req.getControlType()
        ));
    }

    @Operation(summary = "查询实时门禁刷脸/刷卡通行记录")
    @GetMapping("/events")
    public Result<HikvisionAccessService.DoorEventPageResult> events(
            @RequestParam(required = false) String doorIndexCode,
            @RequestParam(required = false) String personName,
            @RequestParam(required = false) String startTime,
            @RequestParam(required = false) String endTime,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return Result.ok(accessService.searchDoorEvents(doorIndexCode, personName, startTime, endTime, pageNo, pageSize));
    }

    @Operation(summary = "代理获取门禁事件抓拍图片")
    @GetMapping("/event-picture")
    public ResponseEntity<byte[]> eventPicture(@RequestParam String svrIndexCode, @RequestParam String picUri) {
        HikvisionArtemisClient.PictureResult pic = accessService.fetchEventPicture(svrIndexCode, picUri);
        MediaType mediaType;
        try {
            mediaType = MediaType.parseMediaType(pic.contentType());
        } catch (Exception e) {
            mediaType = MediaType.IMAGE_JPEG;
        }
        return ResponseEntity.ok()
                .contentType(mediaType)
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)))
                .body(pic.bytes());
    }

    @Operation(summary = "查询海康园区人员库")
    @GetMapping("/persons")
    public Result<HikvisionAccessService.PersonPageResult> persons(
            @RequestParam(required = false) String personName,
            @RequestParam(required = false) String phoneNo,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return Result.ok(accessService.searchPersons(personName, phoneNo, pageNo, pageSize));
    }

    @Operation(summary = "将海康门禁/梯控点同步到本地 iot_device 台账")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/sync")
    public Result<Map<String, Object>> syncDoors(@RequestBody(required = false) SyncRequest req) {
        Long projectId = req == null ? null : req.getProjectId();
        HikvisionAccessService.DoorPageResult page = accessService.listDoors(null, 1, 200);
        int created = 0;
        int updated = 0;
        for (HikvisionAccessService.DoorItem door : page.list()) {
            Device existing = deviceMapper.selectOne(
                    new LambdaQueryWrapper<Device>()
                            .eq(Device::getCode, door.indexCode())
                            .last("LIMIT 1")
            );
            int status = Integer.valueOf(1).equals(door.online()) ? 1 : 2;
            String location = StringUtils.hasText(door.regionPathName()) ? door.regionPathName() : "园区门禁";
            if (existing == null) {
                Device d = new Device();
                d.setCode(door.indexCode());
                d.setName(door.name());
                d.setCategory("门禁");
                d.setVendor("海康威视");
                d.setProjectId(projectId);
                d.setLocation(location);
                d.setStatus(status);
                deviceMapper.insert(d);
                created++;
            } else {
                existing.setName(door.name());
                existing.setCategory("门禁");
                existing.setVendor("海康威视");
                existing.setLocation(location);
                existing.setStatus(status);
                if (existing.getProjectId() == null && projectId != null) {
                    existing.setProjectId(projectId);
                }
                deviceMapper.updateById(existing);
                updated++;
            }
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("created", created);
        summary.put("updated", updated);
        summary.put("total", created + updated);
        return Result.ok(summary);
    }

    // =========================================================================
    // 门禁与梯控权限控制（组织/人员/人脸/门禁卡/门禁点+梯控楼层授权与一键冻结回收）
    // =========================================================================

    @Operation(summary = "探测海康 OpenAPI 门禁梯控读写接口开通状态")
    @GetMapping("/capabilities")
    public Result<Map<String, Object>> capabilities() {
        return Result.ok(permissionService.probeCapabilities());
    }

    @Operation(summary = "查询海康组织机构目录")
    @GetMapping("/orgs")
    public Result<List<OrgItem>> orgs() {
        return Result.ok(permissionService.listOrgs());
    }

    @Operation(summary = "在海康人员库新建人员（可选同步上传人脸与绑卡）")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/persons")
    public Result<Map<String, Object>> createPerson(@RequestBody CreatePersonReq req) {
        return Result.ok(permissionService.createPerson(req));
    }

    @Operation(summary = "为海康人员上传或更新人脸照片")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/persons/face")
    public Result<Map<String, Object>> uploadFace(@RequestBody FaceUploadReq req) {
        return Result.ok(permissionService.uploadFace(req));
    }

    @Operation(summary = "查询指定人员已绑定的门禁卡列表")
    @GetMapping("/persons/{personId}/cards")
    public Result<List<Map<String, Object>>> personCards(@PathVariable String personId) {
        return Result.ok(permissionService.listPersonCards(personId));
    }

    @Operation(summary = "为人员绑定门禁卡")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/cards/bind")
    public Result<Map<String, Object>> bindCard(@RequestBody CardBindReq req) {
        return Result.ok(permissionService.bindCard(req));
    }

    @Operation(summary = "退卡/解绑门禁卡")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/cards/unbind")
    public Result<Map<String, Object>> unbindCard(@RequestBody CardUnbindReq req) {
        return Result.ok(permissionService.unbindCard(req));
    }

    @Operation(summary = "查询门禁梯控授权台账")
    @GetMapping("/grants")
    public Result<List<Map<String, Object>>> grants(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long tenantRefId) {
        return Result.ok(permissionService.listGrants(keyword, status, tenantRefId));
    }

    @Operation(summary = "一键从海康存量人员与卡库迁入全部门禁梯控台账（不改动现场硬件）")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/grants/import-hik")
    public Result<Map<String, Object>> importFromHik(@RequestBody(required = false) Map<String, Object> req) {
        boolean overwrite = req != null && Boolean.TRUE.equals(req.get("overwriteExisting"));
        return Result.ok(permissionService.importExistingFromHikvision(overwrite));
    }

    @Operation(summary = "查询入驻企业推荐梯控楼层与合同到期日预设")
    @GetMapping("/tenant-presets")
    public Result<List<Map<String, Object>>> tenantPresets() {
        return Result.ok(permissionService.listTenantPresets());
    }

    @Operation(summary = "查询指定人员在海康平台上的实时权限项")
    @GetMapping("/persons/{personId}/auth-items")
    public Result<List<Map<String, Object>>> personAuthItems(@PathVariable String personId) {
        return Result.ok(permissionService.queryPersonHikAuthItems(personId));
    }

    @Operation(summary = "配置并下发人员门禁点与电梯楼层权限（支持批量）")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/grants")
    public Result<Map<String, Object>> grant(@RequestBody GrantReq req) {
        return Result.ok(permissionService.grantPermissions(req));
    }

    @Operation(summary = "一键冻结停权或彻底回收人员门禁/梯控权限")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/grants/freeze")
    public Result<Map<String, Object>> freezeOrRevoke(@RequestBody FreezeRevokeReq req) {
        return Result.ok(permissionService.freezeOrRevoke(req));
    }

    @Operation(summary = "一键恢复已冻结人员的门禁/梯控权限")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/grants/restore")
    public Result<Map<String, Object>> restore(@RequestBody Map<String, String> req) {
        return Result.ok(permissionService.restoreFrozen(req == null ? null : req.get("personId")));
    }

    @Operation(summary = "按入驻企业一键冻结全部人员门禁/梯控权限（欠费/退租联动）")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/grants/tenant/freeze")
    public Result<Map<String, Object>> freezeByTenant(@RequestBody TenantActionReq req) {
        return Result.ok(permissionService.batchTenantAction(req, true));
    }

    @Operation(summary = "按入驻企业一键恢复已冻结人员的门禁/梯控权限")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/grants/tenant/restore")
    public Result<Map<String, Object>> restoreByTenant(@RequestBody TenantActionReq req) {
        return Result.ok(permissionService.batchTenantAction(req, false));
    }

    @Operation(summary = "查询海康权限设备下发任务实时进度")
    @GetMapping("/download-progress")
    public Result<Map<String, Object>> downloadProgress(@RequestParam String taskId) {
        return Result.ok(permissionService.queryDownloadProgress(taskId));
    }

    @Operation(summary = "查询门禁与梯控权限操作审计日志")
    @GetMapping("/grant-logs")
    public Result<List<IotAccessGrantLog>> grantLogs(
            @RequestParam(required = false) String personId,
            @RequestParam(defaultValue = "60") int limit) {
        return Result.ok(permissionService.listLogs(personId, limit));
    }

    @Data
    public static class DoorControlRequest {
        private String doorIndexCode;
        private Integer controlType;
    }

    @Data
    public static class SyncRequest {
        private Long projectId;
    }
}
