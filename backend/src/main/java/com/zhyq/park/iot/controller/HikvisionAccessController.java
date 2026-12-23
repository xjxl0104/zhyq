package com.zhyq.park.iot.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.iot.entity.Device;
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
