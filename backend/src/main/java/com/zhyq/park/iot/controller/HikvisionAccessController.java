package com.zhyq.park.iot.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.iot.entity.Device;
import com.zhyq.park.iot.entity.IotAccessGrantLog;
import com.zhyq.park.iot.entity.IotAccessInactivityRule;
import com.zhyq.park.iot.hikvision.HikvisionAccessOrgAndPortalService;
import com.zhyq.park.iot.hikvision.HikvisionAccessOrgAndPortalService.*;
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
    private final HikvisionAccessOrgAndPortalService orgAndPortalService;
    private final DeviceMapper deviceMapper;

    private static final String ACCESS_OFFLINE_MSG = "门禁梯控功能已临时下线维护，请直接在海康平台操作";

    private static void rejectAccessOffline() {
        throw new BizException(ACCESS_OFFLINE_MSG);
    }

    @Operation(summary = "门禁梯控概览与平台状态")
    @GetMapping("/overview")
    public Result<Map<String, Object>> overview() {
        rejectAccessOffline();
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
        rejectAccessOffline();
        return Result.ok(accessService.listDoors(keyword, pageNo, pageSize));
    }

    @Operation(summary = "查询海康梯控主机及受控楼层通道列表")
    @GetMapping("/elevators")
    public Result<HikvisionAccessService.ElevatorOverviewResult> elevators(
            @RequestParam(required = false) String keyword) {
        rejectAccessOffline();
        return Result.ok(accessService.listElevators(keyword));
    }

    @Operation(summary = "远程控制门禁（0常开、1关门、2瞬时开门、3常闭）")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/doors/control")
    public Result<Map<String, Object>> controlDoor(@RequestBody DoorControlRequest req, Authentication auth) {
        rejectAccessOffline();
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
        rejectAccessOffline();
        return Result.ok(accessService.searchDoorEvents(doorIndexCode, personName, startTime, endTime, pageNo, pageSize));
    }

    @Operation(summary = "代理获取门禁事件抓拍图片")
    @GetMapping("/event-picture")
    public ResponseEntity<byte[]> eventPicture(@RequestParam String svrIndexCode, @RequestParam String picUri) {
        rejectAccessOffline();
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
        rejectAccessOffline();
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
        rejectAccessOffline();
        return Result.ok(permissionService.probeCapabilities());
    }

    @Operation(summary = "查询海康组织机构目录")
    @GetMapping("/orgs")
    public Result<List<OrgItem>> orgs() {
        rejectAccessOffline();
        return Result.ok(permissionService.listOrgs());
    }

    @Operation(summary = "在海康人员库新建人员（可选同步上传人脸与绑卡）")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/persons")
    public Result<Map<String, Object>> createPerson(@RequestBody CreatePersonReq req) {
        rejectAccessOffline();
        return Result.ok(permissionService.createPerson(req));
    }

    @Operation(summary = "为海康人员上传或更新人脸照片")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/persons/face")
    public Result<Map<String, Object>> uploadFace(@RequestBody FaceUploadReq req) {
        rejectAccessOffline();
        return Result.ok(permissionService.uploadFace(req));
    }

    @Operation(summary = "查询指定人员已绑定的门禁卡列表")
    @GetMapping("/persons/{personId}/cards")
    public Result<List<Map<String, Object>>> personCards(@PathVariable String personId) {
        rejectAccessOffline();
        return Result.ok(permissionService.listPersonCards(personId));
    }

    @Operation(summary = "为人员绑定门禁卡")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/cards/bind")
    public Result<Map<String, Object>> bindCard(@RequestBody CardBindReq req) {
        rejectAccessOffline();
        return Result.ok(permissionService.bindCard(req));
    }

    @Operation(summary = "退卡/解绑门禁卡")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/cards/unbind")
    public Result<Map<String, Object>> unbindCard(@RequestBody CardUnbindReq req) {
        rejectAccessOffline();
        return Result.ok(permissionService.unbindCard(req));
    }

    @Operation(summary = "查询门禁梯控授权台账")
    @GetMapping("/grants")
    public Result<List<Map<String, Object>>> grants(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long tenantRefId,
            @RequestParam(required = false) Long orgRefId,
            @RequestParam(defaultValue = "true") boolean includeChildren) {
        rejectAccessOffline();
        if (orgRefId != null) {
            var scope = orgAndPortalService.findSubtreeOrgScope(orgRefId, includeChildren);
            return Result.ok(permissionService.listGrantsInOrgScope(keyword, status, tenantRefId, scope.orgIds(), scope.hikOrgCodes()));
        }
        return Result.ok(permissionService.listGrants(keyword, status, tenantRefId, null, null));
    }

    @Operation(summary = "调整人员类型（正式/临时工）与未打卡免检开关")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/grants/policy")
    public Result<Map<String, Object>> updateGrantPolicy(@RequestBody GrantPolicyRequest req) {
        rejectAccessOffline();
        return Result.ok(permissionService.updateGrantPolicy(req.getPersonId(), req.getWorkerType(), req.getInactivityExempt()));
    }

    @Operation(summary = "一键从海康存量人员与卡库迁入全部门禁梯控台账（并自动按海康组织归队）")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/grants/import-hik")
    public Result<Map<String, Object>> importFromHik(@RequestBody(required = false) Map<String, Object> req) {
        rejectAccessOffline();
        boolean overwrite = req != null && Boolean.TRUE.equals(req.get("overwriteExisting"));
        Map<String, Object> res = new LinkedHashMap<>(permissionService.importExistingFromHikvision(overwrite));
        try {
            res.put("orgSync", orgAndPortalService.importHikOrgs());
        } catch (Exception e) {
            log.debug("迁入存量后自动对齐海康组织降级跳过: {}", e.getMessage());
        }
        return Result.ok(res);
    }

    @Operation(summary = "查询入驻企业推荐梯控楼层与合同到期日预设")
    @GetMapping("/tenant-presets")
    public Result<List<Map<String, Object>>> tenantPresets() {
        rejectAccessOffline();
        return Result.ok(permissionService.listTenantPresets());
    }

    @Operation(summary = "查询指定人员在海康平台上的实时权限项")
    @GetMapping("/persons/{personId}/auth-items")
    public Result<List<Map<String, Object>>> personAuthItems(@PathVariable String personId) {
        rejectAccessOffline();
        return Result.ok(permissionService.queryPersonHikAuthItems(personId));
    }

    @Operation(summary = "配置并下发人员门禁点与电梯楼层权限（支持批量）")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/grants")
    public Result<Map<String, Object>> grant(@RequestBody GrantReq req) {
        rejectAccessOffline();
        return Result.ok(permissionService.grantPermissions(req));
    }

    @Operation(summary = "一键冻结停权或彻底回收人员门禁/梯控权限")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/grants/freeze")
    public Result<Map<String, Object>> freezeOrRevoke(@RequestBody FreezeRevokeReq req) {
        rejectAccessOffline();
        return Result.ok(permissionService.freezeOrRevoke(req));
    }

    @Operation(summary = "一键恢复已冻结或自动失效人员的门禁/梯控权限")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/grants/restore")
    public Result<Map<String, Object>> restore(@RequestBody Map<String, String> req) {
        rejectAccessOffline();
        return Result.ok(permissionService.restoreFrozen(req == null ? null : req.get("personId")));
    }

    @Operation(summary = "紧急一键批量恢复全部处于「未打卡自动失效」状态的人员权限并重新下发设备")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/grants/restore-auto-expired")
    public Result<Map<String, Object>> restoreAllAutoExpired() {
        rejectAccessOffline();
        return Result.ok(permissionService.restoreAllAutoExpired());
    }

    @Operation(summary = "单台电梯一键重发全员楼层与轿厢人脸终端权限")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/elevators/{elevatorIndexCode}/resync-all")
    public Result<Map<String, Object>> resyncSingleElevator(@PathVariable String elevatorIndexCode) {
        rejectAccessOffline();
        return Result.ok(permissionService.resyncSingleElevator(elevatorIndexCode));
    }

    @Operation(summary = "一键诊断指定人员或电梯为什么无法刷脸/按梯")
    @GetMapping("/diagnose")
    public Result<Map<String, Object>> diagnose(
            @RequestParam(required = false) String personName,
            @RequestParam(required = false) String elevatorIndexCode) {
        rejectAccessOffline();
        return Result.ok(permissionService.diagnose(personName, elevatorIndexCode));
    }

    @Operation(summary = "按入驻企业一键冻结全部人员门禁/梯控权限（欠费/退租联动）")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/grants/tenant/freeze")
    public Result<Map<String, Object>> freezeByTenant(@RequestBody TenantActionReq req) {
        rejectAccessOffline();
        return Result.ok(permissionService.batchTenantAction(req, true));
    }

    @Operation(summary = "按入驻企业一键恢复已冻结人员的门禁/梯控权限")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/grants/tenant/restore")
    public Result<Map<String, Object>> restoreByTenant(@RequestBody TenantActionReq req) {
        rejectAccessOffline();
        return Result.ok(permissionService.batchTenantAction(req, false));
    }

    @Operation(summary = "查询海康权限设备下发任务实时进度")
    @GetMapping("/download-progress")
    public Result<Map<String, Object>> downloadProgress(@RequestParam String taskId) {
        rejectAccessOffline();
        return Result.ok(permissionService.queryDownloadProgress(taskId));
    }

    @Operation(summary = "查询门禁与梯控权限操作审计日志")
    @GetMapping("/grant-logs")
    public Result<List<IotAccessGrantLog>> grantLogs(
            @RequestParam(required = false) String personId,
            @RequestParam(defaultValue = "60") int limit) {
        rejectAccessOffline();
        return Result.ok(permissionService.listLogs(personId, limit));
    }

    // =========================================================================
    // 门禁组织管理（按组织配置权限 + 录人自动继承权限）、未打卡自动失效、租户账号与待审确认
    // =========================================================================

    @Operation(summary = "查询门禁梯控组织列表（含默认门禁/梯控权限与成员统计）")
    @GetMapping("/managed-orgs")
    public Result<List<Map<String, Object>>> managedOrgs(@RequestParam(required = false) String keyword) {
        rejectAccessOffline();
        return Result.ok(orgAndPortalService.listManagedOrgs(keyword));
    }

    @Operation(summary = "新建或编辑门禁梯控组织及默认权限模板")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/managed-orgs")
    public Result<Map<String, Object>> saveManagedOrg(@RequestBody OrgSaveReq req) {
        rejectAccessOffline();
        return Result.ok(orgAndPortalService.saveManagedOrg(req));
    }

    @Operation(summary = "从海康平台一键导入并按树形结构对齐已有组织目录（可选按路径校准子组织楼层模板）")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/managed-orgs/import-hik")
    public Result<Map<String, Object>> importHikOrgs(@RequestBody(required = false) Map<String, Object> body) {
        rejectAccessOffline();
        boolean recalc = body != null && Boolean.TRUE.equals(body.get("recalcFloorTemplates"));
        return Result.ok(orgAndPortalService.importHikOrgs(recalc));
    }

    @Operation(summary = "删除门禁组织")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @DeleteMapping("/managed-orgs/{id}")
    public Result<Void> deleteManagedOrg(@PathVariable Long id) {
        rejectAccessOffline();
        orgAndPortalService.deleteManagedOrg(id);
        return Result.ok();
    }

    @Operation(summary = "按组织录入门禁人员（自动继承组织权限并下发设备）")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/managed-orgs/enroll")
    public Result<Map<String, Object>> enrollToOrg(@RequestBody OrgEnrollReq req) {
        rejectAccessOffline();
        return Result.ok(orgAndPortalService.enrollPersonToOrg(req));
    }

    @Operation(summary = "将组织最新权限模板一键同步给组织内全部在权人员（可选含下级子组织）")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/managed-orgs/{id}/sync-members")
    public Result<Map<String, Object>> syncOrgMembers(@PathVariable Long id,
                                                      @RequestBody(required = false) Map<String, Object> body) {
        rejectAccessOffline();
        boolean includeChildren = body != null && Boolean.TRUE.equals(body.get("includeChildren"));
        return Result.ok(orgAndPortalService.syncOrgPermissionsToMembers(id, includeChildren));
    }

    @Operation(summary = "获取连续未打卡自动失效规则")
    @GetMapping("/inactivity-rule")
    public Result<IotAccessInactivityRule> getInactivityRule() {
        rejectAccessOffline();
        return Result.ok(orgAndPortalService.getInactivityRule());
    }

    @Operation(summary = "保存连续未打卡自动失效规则（可自定义天数/范围/开关）")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/inactivity-rule")
    public Result<IotAccessInactivityRule> saveInactivityRule(@RequestBody RuleSaveReq req) {
        rejectAccessOffline();
        return Result.ok(orgAndPortalService.saveInactivityRule(req));
    }

    @Operation(summary = "立即巡检连续未打卡人员并自动失效权限")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/inactivity-scan")
    public Result<Map<String, Object>> scanInactivity() {
        rejectAccessOffline();
        return Result.ok(orgAndPortalService.scanAndExpireInactiveGrants(true));
    }

    @Operation(summary = "查询租户门禁自助账号列表")
    @GetMapping("/tenant-accounts")
    public Result<List<Map<String, Object>>> tenantAccounts() {
        rejectAccessOffline();
        return Result.ok(orgAndPortalService.listTenantAccounts());
    }

    @Operation(summary = "开通或编辑租户门禁自助账号")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/tenant-accounts")
    public Result<Map<String, Object>> saveTenantAccount(@RequestBody TenantAccountSaveReq req) {
        rejectAccessOffline();
        return Result.ok(orgAndPortalService.saveTenantAccount(req));
    }

    @Operation(summary = "启用或停用租户门禁自助账号")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/tenant-accounts/{id}/status")
    public Result<Void> toggleTenantAccount(@PathVariable Long id, @RequestBody Map<String, Integer> body) {
        rejectAccessOffline();
        int st = body != null && body.get("status") != null ? body.get("status") : 1;
        orgAndPortalService.toggleTenantAccountStatus(id, st);
        return Result.ok();
    }

    @Operation(summary = "查询租户提交的员工门禁申报待审核队列")
    @GetMapping("/enroll-requests")
    public Result<List<Map<String, Object>>> enrollRequests(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long tenantRefId) {
        rejectAccessOffline();
        return Result.ok(orgAndPortalService.listEnrollRequests(status, tenantRefId));
    }

    @Operation(summary = "园区确认通过租户员工门禁申报并自动赋权下发")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/enroll-requests/{id}/approve")
    public Result<Map<String, Object>> approveEnrollRequest(@PathVariable Long id,
                                                            @RequestBody(required = false) Map<String, String> body) {
        rejectAccessOffline();
        return Result.ok(orgAndPortalService.approveEnrollRequest(id, body == null ? null : body.get("reviewRemark")));
    }

    @Operation(summary = "批量确认通过租户员工门禁申报")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/enroll-requests/batch-approve")
    public Result<Map<String, Object>> batchApproveEnrollRequests(@RequestBody BatchReviewRequest req) {
        rejectAccessOffline();
        return Result.ok(orgAndPortalService.batchApproveEnrollRequests(req.getIds(), req.getReviewRemark()));
    }

    @Operation(summary = "驳回租户员工门禁申报")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:access:control')")
    @PostMapping("/enroll-requests/{id}/reject")
    public Result<Map<String, Object>> rejectEnrollRequest(@PathVariable Long id,
                                                           @RequestBody(required = false) Map<String, String> body) {
        rejectAccessOffline();
        return Result.ok(orgAndPortalService.rejectEnrollRequest(id, body == null ? null : body.get("reviewRemark")));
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

    @Data
    public static class GrantPolicyRequest {
        private String personId;
        private String workerType;
        private Integer inactivityExempt;
    }

    @Data
    public static class BatchReviewRequest {
        private List<Long> ids;
        private String reviewRemark;
    }
}
