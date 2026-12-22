package com.zhyq.park.iot.controller;

import com.zhyq.park.common.result.Result;
import com.zhyq.park.iot.hikvision.HikvisionParkingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 智慧物联 - 智慧停车场（海康 iSecure Center PMS 实时对接）。
 */
@Slf4j
@Tag(name = "智慧物联-智慧停车场")
@RestController
@RequestMapping("/iot/parking")
@RequiredArgsConstructor
public class HikvisionParkingController {

    private final HikvisionParkingService parkingService;

    @Operation(summary = "停车场总览（车场列表、余位与在场车统计）")
    @GetMapping("/overview")
    public Result<HikvisionParkingService.ParkingOverview> overview() {
        return Result.ok(parkingService.overview());
    }

    @Operation(summary = "分页查询过车记录")
    @GetMapping("/cross-records")
    public Result<HikvisionParkingService.CrossRecordPageResult> crossRecords(
            @RequestParam(required = false) String plateNo,
            @RequestParam(required = false) String parkSyscode,
            @RequestParam(required = false) String startTime,
            @RequestParam(required = false) String endTime,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return Result.ok(parkingService.searchCrossRecords(plateNo, parkSyscode, startTime, endTime, pageNo, pageSize));
    }

    @Operation(summary = "分页查询在场车辆")
    @GetMapping("/in-park")
    public Result<HikvisionParkingService.InParkCarPageResult> inParkCars(
            @RequestParam(required = false) String plateNo,
            @RequestParam(required = false) String parkSyscode,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return Result.ok(parkingService.searchInParkCars(plateNo, parkSyscode, pageNo, pageSize));
    }

    @Operation(summary = "分页查询海康登记车辆（固定车/白名单）")
    @GetMapping("/vehicles")
    public Result<HikvisionParkingService.VehiclePageResult> vehicles(
            @RequestParam(required = false) String plateNo,
            @RequestParam(required = false) String personName,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return Result.ok(parkingService.searchVehicles(plateNo, personName, pageNo, pageSize));
    }

    @Operation(summary = "向海康车辆库新增固定车/白名单")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:parking:edit')")
    @PostMapping("/vehicles")
    public Result<Map<String, Object>> addVehicle(@RequestBody AddVehicleRequest req) {
        return Result.ok(parkingService.addVehicle(
                req.getPlateNo(),
                req.getPersonId(),
                req.getPlateType(),
                req.getPlateColor(),
                req.getVehicleType(),
                req.getDescription()
        ));
    }

    @Operation(summary = "删除海康车辆库中的车辆")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:parking:edit')")
    @DeleteMapping("/vehicles/{vehicleId}")
    public Result<Void> deleteVehicle(@PathVariable String vehicleId) {
        parkingService.deleteVehicle(vehicleId);
        return Result.ok();
    }

    @Operation(summary = "道闸远程控制（0落杆、1开闸、3常开）")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:device:edit') or hasAuthority('iot:parking:control')")
    @PostMapping("/roadway/control")
    public Result<Map<String, Object>> controlRoadway(@RequestBody RoadwayControlRequest req, Authentication auth) {
        String operator = auth == null ? "unknown" : auth.getName();
        log.info("道闸远程控制审计 operator={} roadwaySyscode={} command={}",
                operator, req.getRoadwaySyscode(), req.getCommand());
        return Result.ok(parkingService.controlRoadway(
                req.getRoadwaySyscode(),
                req.getCommand() == null ? 1 : req.getCommand()
        ));
    }

    @Data
    public static class AddVehicleRequest {
        private String plateNo;
        private String personId;
        private Integer plateType;
        private Integer plateColor;
        private Integer vehicleType;
        private String description;
    }

    @Data
    public static class RoadwayControlRequest {
        private String roadwaySyscode;
        private Integer command;
    }
}
