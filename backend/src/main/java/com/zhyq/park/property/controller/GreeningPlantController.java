package com.zhyq.park.property.controller;

import com.zhyq.park.common.audit.OperationLog;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.property.entity.PmGreeningPlant;
import com.zhyq.park.property.service.GreeningPlantService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 物业服务-绿化养护：苗木档案库、成长养护记录及一键生成养护模板接口。
 */
@Tag(name = "物业-绿化养护苗木档案")
@RestController
@RequestMapping("/property/greening/plants")
@RequiredArgsConstructor
public class GreeningPlantController {

    private final GreeningPlantService service;

    @Operation(summary = "查询苗木档案列表及生态健康汇总")
    @GetMapping
    public Result<Map<String, Object>> list(@RequestParam(required = false) String category,
                                            @RequestParam(required = false) String zoneName,
                                            @RequestParam(required = false) String healthStatus,
                                            @RequestParam(required = false) String keyword) {
        return Result.ok(service.listPlants(category, zoneName, healthStatus, keyword));
    }

    @Operation(summary = "查询单个苗木档案详情及现场养护时间轴")
    @GetMapping("/{id}")
    public Result<Map<String, Object>> detail(@PathVariable Long id) {
        return Result.ok(service.getPlantDetail(id));
    }

    @Operation(summary = "新增/修改苗木档案")
    @OperationLog(module = "绿化养护-苗木档案", action = "保存")
    @PostMapping
    public Result<PmGreeningPlant> save(@RequestBody PmGreeningPlant req) {
        return Result.ok(service.savePlant(req));
    }

    @Operation(summary = "删除苗木档案")
    @OperationLog(module = "绿化养护-苗木档案", action = "删除")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        service.deletePlant(id);
        return Result.ok();
    }

    @Operation(summary = "根据勾选苗木一键生成绿化养护模板")
    @OperationLog(module = "绿化养护-苗木档案", action = "一键生成养护模板")
    @PostMapping("/generate-template")
    public Result<Map<String, Object>> generateTemplate(@RequestBody GreeningPlantService.GenerateTemplateReq req) {
        return Result.ok(service.generateTemplateFromPlants(req));
    }
}
