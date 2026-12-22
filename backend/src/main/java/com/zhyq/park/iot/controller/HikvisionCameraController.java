package com.zhyq.park.iot.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.iot.entity.Device;
import com.zhyq.park.iot.entity.Vendor;
import com.zhyq.park.iot.hikvision.HikvisionArtemisClient;
import com.zhyq.park.iot.hikvision.HikvisionRtspBridgeService;
import com.zhyq.park.iot.hikvision.HikvisionStreamRelayService;
import com.zhyq.park.iot.mapper.DeviceMapper;
import com.zhyq.park.iot.mapper.VendorMapper;
import com.zhyq.park.receivable.service.FieldEncryptionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.time.Instant;
import java.util.*;

/**
 * 智能安防（海康 iSecure Center 视频监控中心接口）。
 *
 * <p>路径挂在 /iot/camera 下，天然复用 BusinessRouteAccess 中 MENU:/iot/camera 的鉴权边界，无需修改 SecurityConfig。
 * 同时支持：
 * 1) bridge：内置纯 Java 按需 RTSP -> WebCodecs 实时流（复用园区已放通的 443 + 554，免插件、零额外容器）；
 * 2) wss / hlss：方案 A 浏览器直连海康 6014 端口；
 * 3) relay：独立 go2rtc 容器按需转发。</p>
 */
@Tag(name = "智慧物联-智能安防视频")
@RestController
@RequestMapping("/iot/camera")
@RequiredArgsConstructor
public class HikvisionCameraController {

    private static final long REGION_CACHE_TTL_MS = 60_000L;
    private static final String MASKED_SECRET = "********";

    private final HikvisionArtemisClient artemisClient;
    private final HikvisionRtspBridgeService rtspBridgeService;
    private final HikvisionStreamRelayService streamRelayService;
    private final DeviceMapper deviceMapper;
    private final VendorMapper vendorMapper;
    private final FieldEncryptionService fieldEncryptionService;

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
        res.put("appKey", cfg.appKey());
        res.put("hasSecret", StringUtils.hasText(cfg.appSecret()));
        res.put("defaultProtocol", cfg.defaultProtocol());
        res.put("bridgeEnabled", true);
        res.put("relayEnabled", streamRelayService.isEnabled());
        res.put("h5PlayerBasePath", cfg.h5PlayerBasePath());
        return Result.ok(res);
    }

    @Operation(summary = "在智能安防页直接保存并加密海康 OpenAPI 配置")
    @PreAuthorize("hasRole('admin') or hasAuthority('iot:vendor:edit')")
    @PostMapping("/config")
    public Result<String> saveConfig(@RequestBody SaveConfigRequest req) {
        if (!StringUtils.hasText(req.getApiUrl()) || !StringUtils.hasText(req.getAppKey())) {
            throw new BizException("API 地址和 AppKey 不能为空");
        }
        // 查找已有的海康厂商记录，存在则更新，不存在则新增
        List<Vendor> all = vendorMapper.selectList(new LambdaQueryWrapper<Vendor>().orderByDesc(Vendor::getId));
        Vendor target = null;
        for (Vendor v : all) {
            if (HikvisionArtemisClient.isHikvisionVendor(v)) {
                target = v;
                break;
            }
        }
        String rawSecret = req.getAppSecret() == null ? "" : req.getAppSecret().trim();
        String finalSecret;
        if (!StringUtils.hasText(rawSecret) || MASKED_SECRET.equals(rawSecret) || rawSecret.contains("****")) {
            if (target == null || !StringUtils.hasText(target.getAppSecret())) {
                throw new BizException("首次配置必须填写 AppSecret");
            }
            finalSecret = target.getAppSecret();
        } else {
            finalSecret = fieldEncryptionService.isConfigured()
                    ? fieldEncryptionService.encrypt(rawSecret)
                    : rawSecret;
        }

        if (target == null) {
            Vendor v = new Vendor();
            v.setName("海康威视");
            v.setPlatform("iSecure Center");
            v.setApiUrl(req.getApiUrl().trim());
            v.setAppKey(req.getAppKey().trim());
            v.setAppSecret(finalSecret);
            v.setStatus(1);
            v.setRemark("智能安防视频中心接入");
            vendorMapper.insert(v);
            target = v;
        } else {
            target.setApiUrl(req.getApiUrl().trim());
            target.setAppKey(req.getAppKey().trim());
            target.setAppSecret(finalSecret);
            target.setStatus(1);
            vendorMapper.updateById(target);
        }

        cachedRegionTree = null;
        regionCacheExpireAt = 0L;

        if (Boolean.TRUE.equals(req.getTestNow())) {
            return Result.ok(artemisClient.testVendorConnection(target));
        }
        return Result.ok("海康接入配置已保存");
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

    @Operation(summary = "按需获取实时预览流地址（支持 bridge 内置免插件 / wss / hlss / hls / relay）")
    @PostMapping("/preview-url")
    public Result<HikvisionArtemisClient.StreamUrlResult> previewUrl(@RequestBody PreviewUrlRequest req) {
        String protocol = StringUtils.hasText(req.getProtocol())
                ? req.getProtocol().trim().toLowerCase(Locale.ROOT)
                : artemisClient.resolveConfig().defaultProtocol();
        if ("bridge".equals(protocol)) {
            // 默认通过海康平台按需转 H.264（transcode=1&videotype=h264），保证全平台浏览器（Chrome/Edge/Firefox/Safari）均可稳定播放；
            // 若前端显式传 videoCodec=h265 则保持原画直出
            String expand = "h265".equalsIgnoreCase(req.getVideoCodec())
                    ? (StringUtils.hasText(req.getExpand()) ? req.getExpand().trim() : null)
                    : (StringUtils.hasText(req.getExpand()) ? req.getExpand().trim() : "transcode=1&videotype=h264");
            HikvisionArtemisClient.StreamUrlResult rtsp = artemisClient.getPreviewUrl(
                    req.getCameraIndexCode(),
                    req.getStreamType(),
                    "rtsp",
                    req.getTransmode() == null ? 1 : req.getTransmode(),
                    expand
            );
            String token = rtspBridgeService.createStreamToken(rtsp.url(), false);
            return Result.ok(new HikvisionArtemisClient.StreamUrlResult(
                    rtsp.cameraIndexCode(), "bridge", rtsp.streamType(), "/api/iot/camera/stream/" + token, List.of()
            ));
        }
        if ("relay".equals(protocol)) {
            HikvisionArtemisClient.StreamUrlResult rtsp = artemisClient.getPreviewUrl(
                    req.getCameraIndexCode(),
                    req.getStreamType(),
                    "rtsp",
                    req.getTransmode() == null ? 1 : req.getTransmode(),
                    null
            );
            String mp4Url = streamRelayService.registerRtspStream(rtsp.url());
            return Result.ok(new HikvisionArtemisClient.StreamUrlResult(
                    rtsp.cameraIndexCode(), "relay", rtsp.streamType(), mp4Url, List.of()
            ));
        }
        return Result.ok(artemisClient.getPreviewUrl(
                req.getCameraIndexCode(),
                req.getStreamType(),
                protocol,
                req.getTransmode(),
                req.getExpand()
        ));
    }

    @Operation(summary = "按需获取录像回放流地址与录像片段")
    @PostMapping("/playback-url")
    public Result<HikvisionArtemisClient.StreamUrlResult> playbackUrl(@RequestBody PlaybackUrlRequest req) {
        String protocol = StringUtils.hasText(req.getProtocol())
                ? req.getProtocol().trim().toLowerCase(Locale.ROOT)
                : artemisClient.resolveConfig().defaultProtocol();
        if ("bridge".equals(protocol)) {
            String expand = "h265".equalsIgnoreCase(req.getVideoCodec()) ? null : "transcode=1&videotype=h264";
            HikvisionArtemisClient.StreamUrlResult rtsp = artemisClient.getPlaybackUrl(
                    req.getCameraIndexCode(),
                    req.getBeginTime(),
                    req.getEndTime(),
                    "rtsp",
                    req.getRecordLocation(),
                    req.getTransmode() == null ? 1 : req.getTransmode(),
                    expand
            );
            String token = rtspBridgeService.createStreamToken(rtsp.url(), true);
            return Result.ok(new HikvisionArtemisClient.StreamUrlResult(
                    rtsp.cameraIndexCode(), "bridge", 0, "/api/iot/camera/stream/" + token, rtsp.segments()
            ));
        }
        if ("relay".equals(protocol)) {
            HikvisionArtemisClient.StreamUrlResult rtsp = artemisClient.getPlaybackUrl(
                    req.getCameraIndexCode(),
                    req.getBeginTime(),
                    req.getEndTime(),
                    "rtsp",
                    req.getRecordLocation(),
                    req.getTransmode() == null ? 1 : req.getTransmode()
            );
            String mp4Url = streamRelayService.registerRtspStream(rtsp.url());
            return Result.ok(new HikvisionArtemisClient.StreamUrlResult(
                    rtsp.cameraIndexCode(), "relay", 0, mp4Url, rtsp.segments()
            ));
        }
        return Result.ok(artemisClient.getPlaybackUrl(
                req.getCameraIndexCode(),
                req.getBeginTime(),
                req.getEndTime(),
                protocol,
                req.getRecordLocation(),
                req.getTransmode()
        ));
    }

    @Operation(summary = "按需拉取内置 RTSP 桥接实时帧流（WebCodecs 专用）")
    @GetMapping(value = "/stream/{token}", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public StreamingResponseBody streamVideo(@PathVariable String token, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store, no-cache");
        response.setHeader("X-Accel-Buffering", "no");
        return outputStream -> rtspBridgeService.streamTo(token, outputStream);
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
    public static class SaveConfigRequest {
        private String apiUrl;
        private String appKey;
        private String appSecret;
        private Boolean testNow;
    }

    @Data
    public static class PreviewUrlRequest {
        private String cameraIndexCode;
        private Integer streamType;
        private String protocol;
        private Integer transmode;
        private String expand;
        /** 可选：h264（默认，全浏览器兼容） / h265（原画直出） */
        private String videoCodec;
    }

    @Data
    public static class PlaybackUrlRequest {
        private String cameraIndexCode;
        private String beginTime;
        private String endTime;
        private String protocol;
        private Integer recordLocation;
        private Integer transmode;
        /** 可选：h264（默认） / h265 */
        private String videoCodec;
    }

    @Data
    public static class PtzRequest {
        private String cameraIndexCode;
        private String command;
        private Integer action;
        private Integer speed;
        private Integer presetIndex;
    }

    @Data
    public static class SyncRequest {
        private Long projectId;
    }
}
