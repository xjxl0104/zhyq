package com.zhyq.park.property.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.building.entity.Building;
import com.zhyq.park.building.entity.Floor;
import com.zhyq.park.building.mapper.BuildingMapper;
import com.zhyq.park.building.mapper.FloorMapper;
import com.zhyq.park.building.service.FloorPlanService;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.file.entity.SysFile;
import com.zhyq.park.file.mapper.SysFileMapper;
import com.zhyq.park.property.entity.PmGreeningManual;
import com.zhyq.park.property.entity.PmGreeningPlant;
import com.zhyq.park.property.entity.PmRoutineTask;
import com.zhyq.park.property.entity.PmRoutineTaskItem;
import com.zhyq.park.property.mapper.PmGreeningManualMapper;
import com.zhyq.park.property.mapper.PmGreeningPlantMapper;
import com.zhyq.park.property.mapper.PmRoutineTaskItemMapper;
import com.zhyq.park.property.mapper.PmRoutineTaskMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 园区绿化养护 — 苗木档案库、成长养护时间轴及一键智能生成养护模板服务。
 */
@Service
@RequiredArgsConstructor
public class GreeningPlantService {

    private static final Pattern CODE_NUM = Pattern.compile("(\\d+)$");

    private final PmGreeningPlantMapper plantMapper;
    private final PmRoutineTaskItemMapper taskItemMapper;
    private final PmRoutineTaskMapper taskMapper;
    private final SysFileMapper sysFileMapper;
    private final RoutineInspectionService routineInspectionService;
    private final ObjectMapper objectMapper;

    @Autowired(required = false)
    private PmGreeningManualMapper manualMapper;
    @Autowired(required = false)
    private FloorMapper floorMapper;
    @Autowired(required = false)
    private BuildingMapper buildingMapper;

    public record PlantLocationReq(
            String zoneName,
            Long mapFloorId,
            Long mapPlanFileId,
            BigDecimal mapX,
            BigDecimal mapY,
            String mapPointsJson
    ) {}

    public record ManualSaveReq(String contentJson) {}

    public record GenerateTemplateReq(
            String name,
            String careType,
            List<Long> plantIds,
            String freqType,
            Integer intervalHours,
            String startTime,
            String endTime,
            String timeSlots,
            String weekdays,
            Integer monthDay,
            String remark
    ) {}

    public Map<String, Object> listPlants(String category, String zoneName, String healthStatus, String keyword) {
        List<PmGreeningPlant> all = plantMapper.selectList(new LambdaQueryWrapper<PmGreeningPlant>()
                .orderByAsc(PmGreeningPlant::getSortOrder)
                .orderByAsc(PmGreeningPlant::getId));

        // 统计各苗木累计现场养护打卡次数
        Map<Long, Integer> careCounts = new LinkedHashMap<>();
        if (!all.isEmpty()) {
            List<Long> ids = all.stream().map(PmGreeningPlant::getId).filter(Objects::nonNull).toList();
            if (!ids.isEmpty()) {
                List<PmRoutineTaskItem> checkedItems = taskItemMapper.selectList(
                        new LambdaQueryWrapper<PmRoutineTaskItem>()
                                .in(PmRoutineTaskItem::getPlantId, ids)
                                .eq(PmRoutineTaskItem::getChecked, 1)
                                .select(PmRoutineTaskItem::getPlantId));
                for (PmRoutineTaskItem it : checkedItems) {
                    if (it.getPlantId() != null) {
                        careCounts.merge(it.getPlantId(), 1, Integer::sum);
                    }
                }
            }
        }

        Set<String> zones = new LinkedHashSet<>();
        int healthy = 0;
        int alert = 0;
        int withPhoto = 0;
        int located = 0;
        for (PmGreeningPlant p : all) {
            p.setCareCount(careCounts.getOrDefault(p.getId(), 0));
            if (StringUtils.hasText(p.getZoneName())) zones.add(p.getZoneName().trim());
            if (PmGreeningPlant.HEALTH_HEALTHY.equalsIgnoreCase(p.getHealthStatus())) healthy++;
            else alert++;
            if (p.getCoverPhotoFileId() != null || hasPhotoJson(p.getPhotoUrlsJson())) withPhoto++;
            if (hasMapLocation(p)) located++;
        }

        String kw = StringUtils.hasText(keyword) ? keyword.trim().toLowerCase() : "";
        List<PmGreeningPlant> filtered = all.stream().filter(p -> {
            if (StringUtils.hasText(category) && !category.trim().equals(p.getCategory())) return false;
            if (StringUtils.hasText(zoneName) && (p.getZoneName() == null || !p.getZoneName().contains(zoneName.trim()))) return false;
            if (StringUtils.hasText(healthStatus)) {
                if ("ALERT".equalsIgnoreCase(healthStatus)) {
                    if (PmGreeningPlant.HEALTH_HEALTHY.equalsIgnoreCase(p.getHealthStatus())) return false;
                } else if (!healthStatus.equalsIgnoreCase(p.getHealthStatus())) {
                    return false;
                }
            }
            if (!kw.isEmpty()) {
                String hay = (nvl(p.getCode()) + " " + nvl(p.getName()) + " " + nvl(p.getAliasName())
                        + " " + nvl(p.getScientificName()) + " " + nvl(p.getZoneName())
                        + " " + nvl(p.getSpecDesc()) + " " + nvl(p.getIdentifyFeature())).toLowerCase();
                return hay.contains(kw);
            }
            return true;
        }).toList();

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("total", all.size());
        summary.put("healthyCount", healthy);
        summary.put("alertCount", alert);
        summary.put("withPhotoCount", withPhoto);
        summary.put("locatedCount", located);
        summary.put("zoneCount", zones.size());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("records", filtered);
        out.put("summary", summary);
        out.put("zones", new ArrayList<>(zones));
        return out;
    }

    public Map<String, Object> getPlantDetail(Long id) {
        PmGreeningPlant plant = plantMapper.selectById(id);
        if (plant == null) throw new BizException(404, "苗木档案不存在");

        List<PmRoutineTaskItem> logs = taskItemMapper.selectList(new LambdaQueryWrapper<PmRoutineTaskItem>()
                .eq(PmRoutineTaskItem::getPlantId, id)
                .eq(PmRoutineTaskItem::getChecked, 1)
                .orderByDesc(PmRoutineTaskItem::getCapturedTime)
                .orderByDesc(PmRoutineTaskItem::getId)
                .last("limit 50"));

        Map<Long, PmRoutineTask> taskMap = new LinkedHashMap<>();
        if (!logs.isEmpty()) {
            List<Long> taskIds = logs.stream().map(PmRoutineTaskItem::getTaskId).filter(Objects::nonNull).distinct().toList();
            if (!taskIds.isEmpty()) {
                for (PmRoutineTask t : taskMapper.selectBatchIds(taskIds)) {
                    if (t != null) taskMap.put(t.getId(), t);
                }
            }
        }

        List<Map<String, Object>> timeline = new ArrayList<>();
        for (PmRoutineTaskItem it : logs) {
            PmRoutineTask t = taskMap.get(it.getTaskId());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("itemId", it.getId());
            row.put("taskId", it.getTaskId());
            row.put("taskDate", t != null && t.getTaskDate() != null ? t.getTaskDate().toString() : "");
            row.put("slotLabel", t != null ? nvl(t.getSlotLabel()) : "");
            row.put("templateName", t != null ? nvl(t.getTemplateName()) : "");
            row.put("careType", nvl(it.getCareType(), "日常养护"));
            row.put("itemName", nvl(it.getItemName()));
            row.put("result", nvl(it.getResult(), "NORMAL"));
            row.put("issueCategory", nvl(it.getIssueCategory()));
            row.put("issueDesc", nvl(it.getIssueDesc()));
            row.put("capturedBy", nvl(it.getCapturedBy()));
            row.put("capturedTime", it.getCapturedTime());
            row.put("photoUrlsJson", nvl(it.getPhotoUrlsJson(), "[]"));
            row.put("workOrderId", it.getWorkOrderId());
            row.put("workOrderCode", nvl(it.getWorkOrderCode()));
            timeline.add(row);
        }

        plant.setCareCount(timeline.size());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("plant", plant);
        out.put("timeline", timeline);
        return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public PmGreeningPlant savePlant(PmGreeningPlant req) {
        if (req == null || !StringUtils.hasText(req.getName())) {
            throw new BizException("请填写苗木名称");
        }
        PmGreeningPlant entity = req.getId() != null ? plantMapper.selectById(req.getId()) : new PmGreeningPlant();
        if (entity == null) throw new BizException(404, "苗木档案不存在");

        if (!StringUtils.hasText(req.getCode())) {
            if (!StringUtils.hasText(entity.getCode())) {
                entity.setCode(nextPlantCode());
            }
        } else {
            entity.setCode(req.getCode().trim().toUpperCase());
        }
        entity.setName(req.getName().trim());
        entity.setAliasName(nvl(req.getAliasName()));
        entity.setScientificName(nvl(req.getScientificName()));
        entity.setCategory(nvl(req.getCategory(), "灌木类"));
        entity.setZoneName(nvl(req.getZoneName()));
        applyMapLocation(entity, req.getMapFloorId(), req.getMapPlanFileId(), req.getMapX(), req.getMapY(), req.getMapPointsJson());
        entity.setSpecDesc(nvl(req.getSpecDesc()));
        entity.setQuantityDesc(nvl(req.getQuantityDesc()));
        entity.setUnit(nvl(req.getUnit(), "棵"));
        entity.setLightHabit(nvl(req.getLightHabit(), "喜阳"));
        entity.setWaterHabit(nvl(req.getWaterHabit(), "适中"));
        entity.setIdentifyFeature(nvl(req.getIdentifyFeature()));
        entity.setGrowthHabit(nvl(req.getGrowthHabit()));
        entity.setWateringStd(nvl(req.getWateringStd()));
        entity.setFertilizingStd(nvl(req.getFertilizingStd()));
        entity.setPruningStd(nvl(req.getPruningStd()));
        entity.setPestControlStd(nvl(req.getPestControlStd()));
        entity.setCareTips(nvl(req.getCareTips()));
        entity.setHealthStatus(nvl(req.getHealthStatus(), PmGreeningPlant.HEALTH_HEALTHY));
        entity.setPhotoUrlsJson(StringUtils.hasText(req.getPhotoUrlsJson()) ? req.getPhotoUrlsJson() : "[]");
        entity.setCoverPhotoFileId(resolveCoverFileId(req.getCoverPhotoFileId(), entity.getPhotoUrlsJson()));
        entity.setSortOrder(req.getSortOrder() == null ? (entity.getSortOrder() == null ? 50 : entity.getSortOrder()) : req.getSortOrder());
        entity.setStatus(req.getStatus() == null ? 1 : req.getStatus());

        if (entity.getId() == null) {
            plantMapper.insert(entity);
        } else {
            plantMapper.updateById(entity);
        }

        // 绑定上传的苗木实景照片归属
        bindPlantPhotoFiles(entity.getId(), entity.getCoverPhotoFileId(), entity.getPhotoUrlsJson());
        return entity;
    }

    @Transactional(rollbackFor = Exception.class)
    public void deletePlant(Long id) {
        if (id != null) {
            plantMapper.deleteById(id);
        }
    }

    /** 快捷更新单个苗木在室外图纸上的定位点位（供苗木地图直接点选标点） */
    @Transactional(rollbackFor = Exception.class)
    public PmGreeningPlant updatePlantLocation(Long id, PlantLocationReq req) {
        PmGreeningPlant entity = plantMapper.selectById(id);
        if (entity == null) throw new BizException(404, "苗木档案不存在");
        if (req != null) {
            if (req.zoneName() != null) {
                entity.setZoneName(req.zoneName().trim());
            }
            applyMapLocation(entity, req.mapFloorId(), req.mapPlanFileId(), req.mapX(), req.mapY(), req.mapPointsJson());
            plantMapper.updateById(entity);
        }
        return entity;
    }

    /** 查询系统内已上传的平面图列表，并优先识别「室外」图纸作为绿化地图默认底图 */
    public Map<String, Object> listOutdoorPlans() {
        List<Map<String, Object>> plans = new ArrayList<>();
        if (floorMapper != null && sysFileMapper != null) {
            List<SysFile> planFiles = sysFileMapper.selectList(new LambdaQueryWrapper<SysFile>()
                    .eq(SysFile::getBizType, FloorPlanService.BIZ_TYPE)
                    .isNotNull(SysFile::getBizId)
                    .orderByDesc(SysFile::getId));
            // 每个 floorId 仅取最新版本平面图
            Map<Long, SysFile> latestByFloor = new LinkedHashMap<>();
            for (SysFile sf : planFiles) {
                if (sf.getBizId() != null) {
                    latestByFloor.putIfAbsent(sf.getBizId(), sf);
                }
            }
            if (!latestByFloor.isEmpty()) {
                List<Floor> floors = floorMapper.selectBatchIds(latestByFloor.keySet());
                Map<Long, Building> buildingMap = new LinkedHashMap<>();
                if (buildingMapper != null && floors != null) {
                    List<Long> bIds = floors.stream().map(Floor::getBuildingId).filter(Objects::nonNull).distinct().toList();
                    if (!bIds.isEmpty()) {
                        for (Building b : buildingMapper.selectBatchIds(bIds)) {
                            if (b != null) buildingMap.put(b.getId(), b);
                        }
                    }
                }
                if (floors != null) {
                    for (Floor f : floors) {
                        if (f == null) continue;
                        SysFile sf = latestByFloor.get(f.getId());
                        if (sf == null) continue;
                        Building b = buildingMap.get(f.getBuildingId());
                        String bName = b != null ? nvl(b.getName()) : "";
                        String fName = nvl(f.getName());
                        String label = StringUtils.hasText(bName) ? (bName + " - " + fName) : fName;
                        boolean isOutdoor = isOutdoorPlanName(fName) || isOutdoorPlanName(bName) || isOutdoorPlanName(sf.getOriginalName());
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("floorId", f.getId());
                        item.put("buildingId", f.getBuildingId());
                        item.put("buildingName", bName);
                        item.put("floorName", fName);
                        item.put("label", label);
                        item.put("fileId", sf.getId());
                        item.put("fileName", nvl(sf.getOriginalName()));
                        item.put("isOutdoor", isOutdoor);
                        plans.add(item);
                    }
                }
            }
            plans.sort(Comparator
                    .comparing((Map<String, Object> m) -> !Boolean.TRUE.equals(m.get("isOutdoor")))
                    .thenComparing(m -> nvl((String) m.get("label"))));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("plans", plans);
        out.put("defaultPlan", plans.isEmpty() ? null : plans.get(0));
        return out;
    }

    public Map<String, Object> getManual() {
        PmGreeningManual m = manualMapper == null ? null : manualMapper.selectOne(
                new LambdaQueryWrapper<PmGreeningManual>()
                        .eq(PmGreeningManual::getManualKey, PmGreeningManual.KEY_DEFAULT)
                        .last("limit 1"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("contentJson", m != null ? m.getContentJson() : null);
        out.put("updateTime", m != null ? m.getUpdateTime() : null);
        out.put("updateBy", m != null ? m.getUpdateBy() : null);
        return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> saveManual(ManualSaveReq req) {
        if (manualMapper == null) throw new BizException("手册存储未初始化");
        String json = req == null ? null : req.contentJson();
        if (!StringUtils.hasText(json)) {
            throw new BizException("手册内容不能为空");
        }
        try {
            objectMapper.readTree(json);
        } catch (Exception e) {
            throw new BizException("手册数据格式无效");
        }
        PmGreeningManual existing = manualMapper.selectOne(
                new LambdaQueryWrapper<PmGreeningManual>()
                        .eq(PmGreeningManual::getManualKey, PmGreeningManual.KEY_DEFAULT)
                        .last("limit 1"));
        if (existing == null) {
            PmGreeningManual m = new PmGreeningManual();
            m.setManualKey(PmGreeningManual.KEY_DEFAULT);
            m.setContentJson(json);
            manualMapper.insert(m);
            existing = m;
        } else {
            existing.setContentJson(json);
            manualMapper.updateById(existing);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("contentJson", existing.getContentJson());
        out.put("updateTime", existing.getUpdateTime());
        out.put("updateBy", existing.getUpdateBy());
        return out;
    }

    private void applyMapLocation(PmGreeningPlant entity, Long floorId, Long planFileId,
                                  BigDecimal mapX, BigDecimal mapY, String pointsJson) {
        List<Map<String, Object>> normalizedPoints = new ArrayList<>();
        if (StringUtils.hasText(pointsJson)) {
            try {
                List<Map<String, Object>> raw = objectMapper.readValue(pointsJson, new TypeReference<>() {});
                if (raw != null) {
                    for (Map<String, Object> pt : raw) {
                        if (pt == null || pt.get("x") == null || pt.get("y") == null) continue;
                        double x = clamp01(Double.parseDouble(String.valueOf(pt.get("x"))));
                        double y = clamp01(Double.parseDouble(String.valueOf(pt.get("y"))));
                        Map<String, Object> clean = new LinkedHashMap<>();
                        clean.put("x", BigDecimal.valueOf(x).setScale(6, RoundingMode.HALF_UP));
                        clean.put("y", BigDecimal.valueOf(y).setScale(6, RoundingMode.HALF_UP));
                        if (pt.get("label") != null && StringUtils.hasText(String.valueOf(pt.get("label")))) {
                            clean.put("label", String.valueOf(pt.get("label")).trim());
                        }
                        normalizedPoints.add(clean);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        if (normalizedPoints.isEmpty() && mapX != null && mapY != null) {
            Map<String, Object> single = new LinkedHashMap<>();
            single.put("x", BigDecimal.valueOf(clamp01(mapX.doubleValue())).setScale(6, RoundingMode.HALF_UP));
            single.put("y", BigDecimal.valueOf(clamp01(mapY.doubleValue())).setScale(6, RoundingMode.HALF_UP));
            normalizedPoints.add(single);
        }
        if (normalizedPoints.isEmpty()) {
            entity.setMapFloorId(floorId);
            entity.setMapPlanFileId(planFileId);
            entity.setMapX(null);
            entity.setMapY(null);
            entity.setMapPointsJson("[]");
        } else {
            entity.setMapFloorId(floorId);
            entity.setMapPlanFileId(planFileId);
            entity.setMapX((BigDecimal) normalizedPoints.get(0).get("x"));
            entity.setMapY((BigDecimal) normalizedPoints.get(0).get("y"));
            try {
                entity.setMapPointsJson(objectMapper.writeValueAsString(normalizedPoints));
            } catch (Exception e) {
                entity.setMapPointsJson("[]");
            }
        }
    }

    private boolean hasMapLocation(PmGreeningPlant p) {
        if (p == null) return false;
        if (p.getMapX() != null && p.getMapY() != null) return true;
        return StringUtils.hasText(p.getMapPointsJson()) && p.getMapPointsJson().contains("\"x\"");
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }

    private static boolean isOutdoorPlanName(String name) {
        if (!StringUtils.hasText(name)) return false;
        return name.contains("室外") || name.contains("总平") || name.contains("外围")
                || name.contains("园区") || name.contains("绿化") || name.contains("户外");
    }

    /** 根据勾选的苗木档案与养护类型，一键智能生成带专业养护标准的绿化养护模板 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> generateTemplateFromPlants(GenerateTemplateReq req) {
        if (req == null || req.plantIds() == null || req.plantIds().isEmpty()) {
            throw new BizException("请至少勾选一种苗木档案");
        }
        List<PmGreeningPlant> picked = plantMapper.selectBatchIds(req.plantIds());
        if (picked == null || picked.isEmpty()) {
            throw new BizException("所选苗木档案不存在");
        }
        Map<Long, PmGreeningPlant> byId = picked.stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toMap(PmGreeningPlant::getId, p -> p, (a, b) -> a));
        List<PmGreeningPlant> ordered = req.plantIds().stream().map(byId::get).filter(Objects::nonNull).toList();
        if (ordered.isEmpty()) throw new BizException("所选苗木档案不存在");

        String careType = nvl(req.careType(), "综合养护");
        String tplName = StringUtils.hasText(req.name())
                ? req.name().trim()
                : ("园区绿化" + careType + "计划（" + ordered.size() + "种苗木）");

        Set<String> zoneSet = new LinkedHashSet<>();
        List<RoutineInspectionService.TemplateItemReq> items = new ArrayList<>();
        int seq = 1;
        for (PmGreeningPlant p : ordered) {
            if (StringUtils.hasText(p.getZoneName())) zoneSet.add(p.getZoneName().trim());
            String std = pickStandardForCareType(p, careType);
            items.add(new RoutineInspectionService.TemplateItemReq(
                    null,
                    seq++,
                    p.getName() + " · " + careType,
                    nvl(p.getZoneName(), "园区绿化带"),
                    std,
                    1,
                    1,
                    p.getId(),
                    p.getName(),
                    careType
            ));
        }

        String areaSummary = zoneSet.isEmpty() ? "全园区绿化区" : String.join(" / ", zoneSet);
        if (areaSummary.length() > 100) {
            areaSummary = areaSummary.substring(0, 97) + "...";
        }

        RoutineInspectionService.TemplateSaveReq saveReq = new RoutineInspectionService.TemplateSaveReq(
                null,
                "GREENING",
                tplName,
                areaSummary,
                null, null, null, null,
                StringUtils.hasText(req.freqType()) ? req.freqType() : "DAILY_SLOTS",
                req.intervalHours(),
                req.startTime(),
                req.endTime(),
                StringUtils.hasText(req.timeSlots()) ? req.timeSlots() : "08:30",
                StringUtils.hasText(req.weekdays()) ? req.weekdays() : "1,2,3,4,5,6,7",
                req.monthDay(),
                1,
                10,
                nvl(req.remark(), "由苗木档案库一键生成"),
                items
        );
        return routineInspectionService.saveTemplate(saveReq);
    }

    public static String pickStandardForCareType(PmGreeningPlant p, String careType) {
        if (p == null) return "";
        String ct = careType == null ? "" : careType.trim();
        if (ct.contains("浇水")) {
            return joinNonBlank(p.getWateringStd(), p.getCareTips());
        }
        if (ct.contains("施肥")) {
            return joinNonBlank(p.getFertilizingStd(), p.getCareTips());
        }
        if (ct.contains("修剪")) {
            return joinNonBlank(p.getPruningStd(), p.getCareTips());
        }
        if (ct.contains("病虫") || ct.contains("防虫")) {
            return joinNonBlank(p.getPestControlStd(), p.getCareTips());
        }
        List<String> parts = new ArrayList<>();
        if (StringUtils.hasText(p.getWateringStd())) parts.add("【浇水】" + p.getWateringStd().trim());
        if (StringUtils.hasText(p.getPruningStd())) parts.add("【修剪】" + p.getPruningStd().trim());
        if (StringUtils.hasText(p.getPestControlStd())) parts.add("【防虫】" + p.getPestControlStd().trim());
        if (parts.isEmpty() && StringUtils.hasText(p.getCareTips())) parts.add(p.getCareTips().trim());
        return String.join(" ", parts);
    }

    private String nextPlantCode() {
        List<PmGreeningPlant> all = plantMapper.selectList(new LambdaQueryWrapper<PmGreeningPlant>()
                .select(PmGreeningPlant::getCode));
        int max = 0;
        for (PmGreeningPlant p : all) {
            if (!StringUtils.hasText(p.getCode())) continue;
            Matcher m = CODE_NUM.matcher(p.getCode().trim());
            if (m.find()) {
                try { max = Math.max(max, Integer.parseInt(m.group(1))); } catch (NumberFormatException ignored) {}
            }
        }
        return String.format("MM-%03d", max + 1);
    }

    private Long resolveCoverFileId(Long explicitCover, String photoUrlsJson) {
        if (explicitCover != null && explicitCover > 0) return explicitCover;
        List<Long> ids = extractFileIds(photoUrlsJson);
        return ids.isEmpty() ? null : ids.get(0);
    }

    private void bindPlantPhotoFiles(Long plantId, Long coverId, String photoUrlsJson) {
        if (sysFileMapper == null || plantId == null) return;
        Set<Long> ids = new LinkedHashSet<>(extractFileIds(photoUrlsJson));
        if (coverId != null && coverId > 0) ids.add(coverId);
        if (ids.isEmpty()) return;
        sysFileMapper.update(null, new UpdateWrapper<SysFile>()
                .in("id", ids)
                .eq("biz_type", "pm_greening_plant")
                .isNull("biz_id")
                .set("biz_id", plantId));
    }

    private List<Long> extractFileIds(String json) {
        if (!StringUtils.hasText(json)) return List.of();
        try {
            List<Map<String, Object>> arr = objectMapper.readValue(json, new TypeReference<>() {});
            List<Long> ids = new ArrayList<>();
            for (Map<String, Object> m : arr) {
                Object fid = m.get("fileId") != null ? m.get("fileId") : m.get("id");
                if (fid != null) {
                    try {
                        long v = Long.parseLong(String.valueOf(fid));
                        if (v > 0) ids.add(v);
                    } catch (NumberFormatException ignored) {}
                }
            }
            return ids;
        } catch (Exception e) {
            return List.of();
        }
    }

    private boolean hasPhotoJson(String json) {
        return StringUtils.hasText(json) && !extractFileIds(json).isEmpty();
    }

    private static String joinNonBlank(String a, String b) {
        if (StringUtils.hasText(a) && StringUtils.hasText(b)) return a.trim() + "（提示：" + b.trim() + "）";
        if (StringUtils.hasText(a)) return a.trim();
        return b == null ? "" : b.trim();
    }

    private static String nvl(String s) {
        return s == null ? "" : s.trim();
    }

    private static String nvl(String s, String def) {
        return StringUtils.hasText(s) ? s.trim() : def;
    }
}
