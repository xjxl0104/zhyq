package com.zhyq.park.iot.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.iot.entity.Device;
import com.zhyq.park.iot.hikvision.HikvisionArtemisClient;
import com.zhyq.park.iot.mapper.DeviceMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.*;

/**
 * 智能安防（海康 iSecure Center 方案 A 按需取流接口）。
 *
 * <p>路径挂在 /iot/camera 下，天然复用 BusinessRouteAccess 中 MENU:/iot/camera 的鉴权边界，
 * 无需修改 SecurityConfig。所有视频流均为按需向海康申请短期有效地址，浏览器直连 hik.dipark.tech 播放，
 * 不消耗阿里云 ECS 视频转发带宽。</p>
 */
@Tag(name = "智慧物联-智能安防视频")
@RestController
@RequestMapping("/iot/camera")
@RequiredArgsConstructor
public class HikvisionCameraController {

    private static final long REGION_CACHE_TTL_MS = 60_000L;

    private final HikvisionArtemisClient artemisClient;
    private final DeviceMapper deviceMapper;

    private volatile List<Map<String, Object>> cachedRegionTree;
    private volatile long regionCacheExpireAt = 0L;

    @Operation(summary = "查询海康视频接入状态（不含密钥）")
    @GetMapping("/config-status")
    public Result<Map<String, Object>> configStatus() {
        HikvisionArtemisClient.ResolvedConfig cfg = artemisClient.resolveConfig();
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("configured", cfg.configured());
        res.put("source", cfg.source());
        res.put("apiUrl", cfg.baseUrl());
        res.put("defaultProtocol", cfg.defaultProtocol());
        res.put("h5PlayerBasePath", cfg.h5PlayerBasePath());
        return Result.ok(res);
    }

    @Operation(summary = "获取海康区域组织树")
    @GetMapping("/regions")
    public Result<List<Map<String, Object>>> regions(@RequestParam(defaultValue = "false") boolean refresh) {
        long now = Instant.now().toEpochMilli();
        if (!refresh && cachedRegionTree != null && now < regionCacheExpireAt) {
            return Result.ok(cachedRegionTree);
        }
        List<HikvisionArtemisClient.RegionItem> flat = artemisClient.listAllRegions();
        List<Map<String, Object>> tree = buildRegionTree(flat);
        cachedRegionTree = tree;
        regionCacheExpireAt = now + REGION_CACHE_TTL_MS;
        return Result.ok(tree);
    }

    @Operation(summary = "分页查询海康监控点列表（含在线状态）")
    @GetMapping("/list")
    public Result<HikvisionArtemisClient.CameraPageResult> list(
            @RequestParam(required = false) String regionIndexCode,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "100") int pageSize) {
        return Result.ok(artemisClient.searchCameras(regionIndexCode, keyword, pageNo, pageSize));
    }

    @Operation(summary = "按需获取实时预览流地址（方案 A：默认 wss，可选 hls）")
    @PostMapping("/preview-url")
    public Result<HikvisionArtemisClient.StreamUrlResult> previewUrl(@RequestBody PreviewUrlRequest req) {
        return Result.ok(artemisClient.getPreviewUrl(
                req.getCameraIndexCode(),
                req.getStreamType(),
                req.getProtocol(),
                req.getTransmode(),
                req.getExpand()
        ));
    }

    @Operation(summary = "按需获取录像回放流地址与录像片段")
    @PostMapping("/playback-url")
    public Result<HikvisionArtemisClient.StreamUrlResult> playbackUrl(@RequestBody PlaybackUrlRequest req) {
        return Result.ok(artemisClient.getPlaybackUrl(
                req.getCameraIndexCode(),
                req.getBeginTime(),
                req.getEndTime(),
                req.getProtocol(),
                req.getRecordLocation(),
                req.getTransmode()
        ));
    }

    @Operation(summary = "摄像头云台控制（PTZ）")
    @PostMapping("/ptz")
    public Result<Void> ptz(@RequestBody PtzRequest req) {
        artemisClient.ptzControl(
                req.getCameraIndexCode(),
                req.getCommand(),
                req.getAction() == null ? 0 : req.getAction(),
                req.getSpeed(),
                req.getPresetIndex()
        );
        return Result.ok();
    }

    @Operation(summary = "将海康监控点同步到本地 iot_device 台账")
    @PostMapping("/sync")
    public Result<Map<String, Object>> syncCameras(@RequestBody(required = false) SyncRequest req) {
        Long projectId = req == null ? null : req.getProjectId();
        int created = 0;
        int updated = 0;
        int pageNo = 1;
        int pageSize = 200;

        for (int guard = 0; guard < 20; guard++) {
            HikvisionArtemisClient.CameraPageResult page = artemisClient.searchCameras(null, null, pageNo, pageSize);
            if (page.list() == null || page.list().isEmpty()) {
                break;
            }
            for (HikvisionArtemisClient.CameraItem cam : page.list()) {
                Device existing = deviceMapper.selectOne(
                        new LambdaQueryWrapper<Device>()
                                .eq(Device::getCode, cam.cameraIndexCode())
                                .last("LIMIT 1")
                );
                int status = Integer.valueOf(1).equals(cam.status()) ? 1 : 2;
                String location = StringUtils.hasText(cam.regionPathName())
                        ? cam.regionPathName().replace("@", " / ").replaceAll("^\\s*/\\s*|\\s*/\\s*$", "")
                        : "园区监控";
                if (existing == null) {
                    Device device = new Device();
                    device.setCode(cam.cameraIndexCode());
                    device.setName(StringUtils.hasText(cam.cameraName()) ? cam.cameraName() : cam.cameraIndexCode());
                    device.setCategory("摄像头");
                    device.setVendor("海康威视");
                    device.setProjectId(projectId);
                    device.setLocation(location);
                    device.setStatus(status);
                    deviceMapper.insert(device);
                    created++;
                } else {
                    existing.setName(StringUtils.hasText(cam.cameraName()) ? cam.cameraName() : existing.getName());
                    existing.setCategory("摄像头");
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
            if ((long) pageNo * pageSize >= page.total() || page.list().size() < pageSize) {
                break;
            }
            pageNo++;
        }

        // 顺带刷新区域缓存
        cachedRegionTree = null;
        regionCacheExpireAt = 0L;

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("created", created);
        summary.put("updated", updated);
        summary.put("total", created + updated);
        return Result.ok(summary);
    }

    public static List<Map<String, Object>> buildRegionTree(List<HikvisionArtemisClient.RegionItem> flat) {
        if (flat == null || flat.isEmpty()) {
            return List.of();
        }
        Map<String, Map<String, Object>> byCode = new LinkedHashMap<>();
        for (HikvisionArtemisClient.RegionItem item : flat) {
            if (!StringUtils.hasText(item.indexCode())) {
                continue;
            }
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("indexCode", item.indexCode());
            node.put("name", StringUtils.hasText(item.name()) ? item.name() : item.indexCode());
            node.put("parentIndexCode", item.parentIndexCode());
            node.put("regionPathName", item.regionPathName());
            node.put("children", new ArrayList<Map<String, Object>>());
            byCode.put(item.indexCode(), node);
        }
        List<Map<String, Object>> roots = new ArrayList<>();
        for (Map<String, Object> node : byCode.values()) {
            String parentCode = (String) node.get("parentIndexCode");
            Map<String, Object> parent = StringUtils.hasText(parentCode) ? byCode.get(parentCode) : null;
            if (parent != null && parent != node) {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> children = (List<Map<String, Object>>) parent.get("children");
                children.add(node);
            } else {
                roots.add(node);
            }
        }
        return roots;
    }

    @Data
    public static class PreviewUrlRequest {
        private String cameraIndexCode;
        /** 0=主码流（高清），1=子码流（流畅，多宫格默认推荐） */
        private Integer streamType;
        /** wss / hls / ws / rtsp */
        private String protocol;
        /** 0=UDP，1=TCP */
        private Integer transmode;
        private String expand;
    }

    @Data
    public static class PlaybackUrlRequest {
        private String cameraIndexCode;
        /** ISO-8601 格式，如 2026-12-22T08:00:00.000+08:00 */
        private String beginTime;
        private String endTime;
        private String protocol;
        /** 0=中心存储，1=设备存储（NVR） */
        private Integer recordLocation;
        private Integer transmode;
    }

    @Data
    public static class PtzRequest {
        private String cameraIndexCode;
        private String command;
        /** 0=开始，1=停止 */
        private Integer action;
        /** 1~100 */
        private Integer speed;
        private Integer presetIndex;
    }

    @Data
    public static class SyncRequest {
        private Long projectId;
    }
}
