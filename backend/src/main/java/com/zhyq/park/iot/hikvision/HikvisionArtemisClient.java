package com.zhyq.park.iot.hikvision;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.iot.entity.Vendor;
import com.zhyq.park.iot.mapper.VendorMapper;
import com.zhyq.park.receivable.service.FieldEncryptionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import javax.net.ssl.*;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.*;

/**
 * 海康 iSecure Center Artemis OpenAPI 客户端（按需调用，不常驻推流）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HikvisionArtemisClient {

    private static final String ARTEMIS_PREFIX = "/artemis";
    private static final Set<String> ALLOWED_PROTOCOLS = Set.of("bridge", "relay", "wss", "ws", "hlss", "hls", "rtsp", "rtmp", "hik");
    private static final Set<String> ALLOWED_PTZ_COMMANDS = Set.of(
            "LEFT", "RIGHT", "UP", "DOWN",
            "ZOOM_IN", "ZOOM_OUT",
            "LEFT_UP", "LEFT_DOWN", "RIGHT_UP", "RIGHT_DOWN",
            "FOCUS_NEAR", "FOCUS_FAR", "IRIS_ENLARGE", "IRIS_REDUCE",
            "GOTO_PRESET"
    );

    private final HikvisionProperties properties;
    private final VendorMapper vendorMapper;
    private final FieldEncryptionService fieldEncryptionService;
    private final ObjectMapper objectMapper;

    private volatile HttpClient cachedHttpClient;

    public record ResolvedConfig(
            boolean configured,
            String source,
            String baseUrl,
            String appKey,
            String appSecret,
            String defaultProtocol,
            String h5PlayerBasePath
    ) {}

    public record RegionItem(
            String indexCode,
            String name,
            String parentIndexCode,
            String regionPath,
            String regionPathName
    ) {}

    public record CameraItem(
            String cameraIndexCode,
            String cameraName,
            String regionIndexCode,
            String regionPathName,
            Integer cameraType,
            String cameraTypeName,
            Integer status,
            String statusName,
            String encodeDevIndexCode,
            Integer channelNo,
            String capabilitySet
    ) {}

    public record CameraPageResult(
            long total,
            int pageNo,
            int pageSize,
            List<CameraItem> list
    ) {}

    public record StreamUrlResult(
            String cameraIndexCode,
            String protocol,
            int streamType,
            String url,
            List<Map<String, Object>> segments
    ) {}

    public record PictureResult(
            byte[] bytes,
            String contentType
    ) {}

    /**
     * 供同包下门禁、访客、停车场等子模块复用的通用 Artemis POST 调用（自动走凭据解密与 BIC IP-Host 严格 TLS 回退）。
     */
    public JsonNode postArtemisData(String subPath, Object bodyObj) {
        ResolvedConfig cfg = requireConfigured();
        return postArtemisRawObject(cfg, subPath, bodyObj);
    }

    /**
     * 调用返回 302 图片地址的海康接口（如 /api/acs/v1/event/pictures）并安全抓取图片字节流。
     */
    public PictureResult fetchRedirectedPicture(String subPath, Map<String, Object> bodyObj) {
        ResolvedConfig cfg = requireConfigured();
        String apiPath = subPath.startsWith(ARTEMIS_PREFIX) ? subPath : ARTEMIS_PREFIX + subPath;
        String targetUrl = cfg.baseUrl() + apiPath;
        try {
            String jsonBody = objectMapper.writeValueAsString(bodyObj == null ? Map.of() : bodyObj);
            Map<String, String> headers = HikvisionArtemisSigner.buildSignedHeaders(
                    "POST", apiPath, null, cfg.appKey(), cfg.appSecret()
            );
            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(targetUrl))
                    .timeout(Duration.ofSeconds(6))
                    .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
            headers.forEach(reqBuilder::header);

            HttpResponse<byte[]> response = getHttpClient().send(reqBuilder.build(), HttpResponse.BodyHandlers.ofByteArray());
            int status = response.statusCode();
            if (status >= 200 && status < 300) {
                String ct = response.headers().firstValue("content-type").orElse("image/jpeg");
                if (ct.toLowerCase(Locale.ROOT).startsWith("image/")) {
                    return new PictureResult(response.body(), ct);
                }
                // 部分情况网关返回 200 JSON 报错（如 0x02402000）
                String bodyStr = new String(response.body(), StandardCharsets.UTF_8);
                JsonNode root = objectMapper.readTree(bodyStr);
                String code = text(root, "code");
                if ("0x02402000".equals(code)) {
                    String redirectUrl = retryPictureLocationWithIpHost(cfg, apiPath, jsonBody);
                    if (StringUtils.hasText(redirectUrl)) {
                        return downloadPictureUrl(cfg, redirectUrl);
                    }
                }
                throw new BizException(translateHikError(code, firstNonBlank(text(root, "msg"), "抓拍图片暂不可用")));
            }
            if (status == 301 || status == 302 || status == 303 || status == 307) {
                String loc = response.headers().firstValue("location").orElse("");
                if (!StringUtils.hasText(loc)) {
                    throw new BizException("海康图片服务未返回跳转地址");
                }
                return downloadPictureUrl(cfg, loc);
            }
            throw new BizException("获取抓拍图片失败（HTTP " + status + "）");
        } catch (BizException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException("拉取抓拍图片被中断");
        } catch (Exception e) {
            throw new BizException("抓拍图片暂不可访问（园区图片服务端口可能未映射至公网）：" + e.getMessage());
        }
    }

    private PictureResult downloadPictureUrl(ResolvedConfig cfg, String rawLocation) throws IOException, InterruptedException {
        URI baseUri = URI.create(cfg.baseUrl());
        URI resolved = rawLocation.startsWith("http://") || rawLocation.startsWith("https://")
                ? URI.create(rawLocation)
                : baseUri.resolve(rawLocation);
        // 防止 SSRF：仅允许访问与海康配置同主机或私网海康回源重写到海康公网主机
        String host = resolved.getHost();
        if (!StringUtils.hasText(host)) {
            throw new BizException("无效的图片地址");
        }
        String cfgHost = baseUri.getHost();
        if (!host.equalsIgnoreCase(cfgHost) && isPrivateIpv4(host)) {
            try {
                resolved = new URI(
                        resolved.getScheme(),
                        null,
                        cfgHost,
                        resolved.getPort(),
                        resolved.getPath(),
                        resolved.getQuery(),
                        null
                );
            } catch (Exception ignored) {
            }
        } else if (!host.equalsIgnoreCase(cfgHost)) {
            // 仅允许解析到与海康域名相同的 IP
            String resolvedCfgIp = InetAddress.getByName(cfgHost).getHostAddress();
            if (!host.equals(resolvedCfgIp)) {
                throw new BizException("已拒绝跳转到非海康主机获取图片");
            }
        }
        HttpRequest imgReq = HttpRequest.newBuilder()
                .uri(resolved)
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();
        HttpResponse<byte[]> imgResp = getHttpClient().send(imgReq, HttpResponse.BodyHandlers.ofByteArray());
        if (imgResp.statusCode() < 200 || imgResp.statusCode() >= 300) {
            throw new BizException("抓拍图片服务返回 HTTP " + imgResp.statusCode());
        }
        String ct = imgResp.headers().firstValue("content-type").orElse("image/jpeg");
        return new PictureResult(imgResp.body(), ct);
    }

    private String retryPictureLocationWithIpHost(ResolvedConfig cfg, String apiPath, String jsonBody) {
        try {
            URI uri = URI.create(cfg.baseUrl());
            if (!"https".equalsIgnoreCase(uri.getScheme())) return null;
            String domain = uri.getHost();
            if (!StringUtils.hasText(domain) || isIpv4Literal(domain)) return null;
            String resolvedIp = InetAddress.getByName(domain).getHostAddress();
            int port = uri.getPort() > 0 ? uri.getPort() : 443;
            Map<String, String> headers = HikvisionArtemisSigner.buildSignedHeaders(
                    "POST", apiPath, null, cfg.appKey(), cfg.appSecret()
            );
            byte[] bodyBytes = jsonBody.getBytes(StandardCharsets.UTF_8);
            SSLSocketFactory factory = properties.isInsecureSsl()
                    ? buildTrustAllSslContext().getSocketFactory()
                    : (SSLSocketFactory) SSLSocketFactory.getDefault();
            try (SSLSocket sslSocket = (SSLSocket) factory.createSocket()) {
                SSLParameters sslParams = sslSocket.getSSLParameters();
                if (!properties.isInsecureSsl()) {
                    sslParams.setEndpointIdentificationAlgorithm("HTTPS");
                }
                sslParams.setServerNames(List.of(new SNIHostName(domain)));
                sslSocket.setSSLParameters(sslParams);
                sslSocket.connect(new InetSocketAddress(domain, port), 3000);
                sslSocket.setSoTimeout(5000);
                sslSocket.startHandshake();

                StringBuilder req = new StringBuilder();
                req.append("POST ").append(apiPath).append(" HTTP/1.1\r\n");
                req.append("Host: ").append(resolvedIp).append(port == 443 ? "" : ":" + port).append("\r\n");
                req.append("Connection: close\r\n");
                req.append("Content-Length: ").append(bodyBytes.length).append("\r\n");
                headers.forEach((k, v) -> req.append(k).append(": ").append(v).append("\r\n"));
                req.append("\r\n");
                OutputStream out = sslSocket.getOutputStream();
                out.write(req.toString().getBytes(StandardCharsets.US_ASCII));
                out.write(bodyBytes);
                out.flush();

                String rawResp = readAllToString(sslSocket.getInputStream());
                int split = rawResp.indexOf("\r\n\r\n");
                if (split < 0) return null;
                for (String line : rawResp.substring(0, split).split("\r\n")) {
                    if (line.toLowerCase(Locale.ROOT).startsWith("location:")) {
                        return line.substring(9).trim();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static boolean isPrivateIpv4(String host) {
        return host != null && (host.startsWith("192.168.") || host.startsWith("10.")
                || host.matches("^172\\.(1[6-9]|2\\d|3[0-1])\\..*"));
    }

    public static boolean isHikvisionVendor(Vendor vendor) {
        if (vendor == null) {
            return false;
        }
        String platform = vendor.getPlatform() == null ? "" : vendor.getPlatform().trim().toLowerCase(Locale.ROOT);
        String name = vendor.getName() == null ? "" : vendor.getName().trim().toLowerCase(Locale.ROOT);
        return platform.contains("hik") || platform.contains("isecure")
                || name.contains("海康") || name.contains("hik");
    }

    /**
     * 解析当前生效的海康平台配置：优先取 iot_vendor 中启用且填有有效凭据的记录，其次回落环境变量配置。
     */
    public ResolvedConfig resolveConfig() {
        Vendor vendor = findEnabledHikvisionVendor();
        if (vendor != null) {
            String baseUrl = normalizeBaseUrl(vendor.getApiUrl());
            String appKey = trimToEmpty(vendor.getAppKey());
            String appSecret = decryptSecretIfNeeded(trimToEmpty(vendor.getAppSecret()));
            if (isUsableCredential(baseUrl, appKey, appSecret)) {
                return new ResolvedConfig(
                        true,
                        "vendor:" + vendor.getId(),
                        baseUrl,
                        appKey,
                        appSecret,
                        normalizeProtocol(properties.getDefaultProtocol()),
                        properties.getH5PlayerBasePath()
                );
            }
        }
        String envUrl = normalizeBaseUrl(properties.getApiUrl());
        String envKey = trimToEmpty(properties.getAppKey());
        String envSecret = trimToEmpty(properties.getAppSecret());
        boolean ok = isUsableCredential(envUrl, envKey, envSecret);
        return new ResolvedConfig(
                ok,
                ok ? "env" : "none",
                envUrl,
                envKey,
                envSecret,
                normalizeProtocol(properties.getDefaultProtocol()),
                properties.getH5PlayerBasePath()
        );
    }

    /**
     * 使用指定厂商配置进行实时连通性测试（调用 Artemis 根区域接口验证网络与签名）。
     */
    public String testVendorConnection(Vendor vendor) {
        if (vendor == null) {
            throw new BizException("厂商配置不存在");
        }
        String baseUrl = normalizeBaseUrl(vendor.getApiUrl());
        String appKey = trimToEmpty(vendor.getAppKey());
        String appSecret = decryptSecretIfNeeded(trimToEmpty(vendor.getAppSecret()));
        if (!isUsableCredential(baseUrl, appKey, appSecret)) {
            throw new BizException("请先在配置中填写有效的海康 API 地址、AppKey 和 AppSecret");
        }
        ResolvedConfig cfg = new ResolvedConfig(
                true, "vendor:" + vendor.getId(), baseUrl, appKey, appSecret,
                normalizeProtocol(properties.getDefaultProtocol()), properties.getH5PlayerBasePath()
        );
        JsonNode data = postArtemis(cfg, "/api/resource/v1/regions/root", Map.of());
        String rootName = data != null && data.hasNonNull("name") ? data.get("name").asText() : "根区域";
        return "海康 iSecure Center 连接成功（根区域：" + rootName + "）";
    }

    /**
     * 拉取海康全量区域列表（自动分页）。
     */
    public List<RegionItem> listAllRegions() {
        ResolvedConfig cfg = requireConfigured();
        List<RegionItem> regions = new ArrayList<>();
        int pageNo = 1;
        int pageSize = 500;
        for (int guard = 0; guard < 20; guard++) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("pageNo", pageNo);
            body.put("pageSize", pageSize);
            body.put("treeCode", "0");
            JsonNode data = postArtemis(cfg, "/api/resource/v1/regions", body);
            JsonNode listNode = data == null ? null : data.get("list");
            if (listNode == null || !listNode.isArray() || listNode.isEmpty()) {
                break;
            }
            for (JsonNode item : listNode) {
                regions.add(new RegionItem(
                        text(item, "indexCode"),
                        text(item, "name"),
                        text(item, "parentIndexCode"),
                        text(item, "regionPath"),
                        text(item, "regionPathName")
                ));
            }
            long total = data.path("total").asLong(regions.size());
            if (regions.size() >= total || listNode.size() < pageSize) {
                break;
            }
            pageNo++;
        }
        return regions;
    }

    /**
     * 分页查询海康监控点列表，并补充在线状态。
     */
    public CameraPageResult searchCameras(String regionIndexCode, String keyword, int pageNo, int pageSize) {
        ResolvedConfig cfg = requireConfigured();
        int safePageNo = Math.max(1, pageNo);
        int safePageSize = Math.min(Math.max(1, pageSize), 500);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("pageNo", safePageNo);
        body.put("pageSize", safePageSize);
        if (StringUtils.hasText(regionIndexCode)) {
            body.put("regionIndexCodes", List.of(regionIndexCode.trim()));
            body.put("isSubRegion", true);
        }
        if (StringUtils.hasText(keyword)) {
            body.put("name", keyword.trim());
        }

        JsonNode data;
        try {
            data = postArtemis(cfg, "/api/resource/v2/camera/search", body);
        } catch (BizException ex) {
            if (!StringUtils.hasText(regionIndexCode) && !StringUtils.hasText(keyword)) {
                log.warn("海康 v2/camera/search 失败，尝试回落 v1/cameras: {}", ex.getMessage());
                data = postArtemis(cfg, "/api/resource/v1/cameras", Map.of("pageNo", safePageNo, "pageSize", safePageSize));
            } else {
                throw ex;
            }
        }

        long total = data == null ? 0L : data.path("total").asLong(0L);
        JsonNode listNode = data == null ? null : data.get("list");
        List<CameraItem> rawList = new ArrayList<>();
        List<String> indexCodes = new ArrayList<>();
        if (listNode != null && listNode.isArray()) {
            for (JsonNode n : listNode) {
                String code = firstNonBlank(text(n, "indexCode"), text(n, "cameraIndexCode"));
                if (!StringUtils.hasText(code)) {
                    continue;
                }
                indexCodes.add(code);
                Integer status = n.hasNonNull("status") ? n.get("status").asInt() : null;
                Integer cameraType = n.hasNonNull("cameraType") ? n.get("cameraType").asInt() : null;
                Integer channelNo = n.hasNonNull("chanNum")
                        ? n.get("chanNum").asInt()
                        : (n.hasNonNull("channelNo") ? n.get("channelNo").asInt() : null);
                rawList.add(new CameraItem(
                        code,
                        firstNonBlank(text(n, "name"), text(n, "cameraName")),
                        text(n, "regionIndexCode"),
                        text(n, "regionPathName"),
                        cameraType,
                        firstNonBlank(text(n, "cameraTypeName"), cameraTypeLabel(cameraType)),
                        status,
                        statusLabel(status),
                        firstNonBlank(text(n, "encodeDevIndexCode"), text(n, "parentIndexCode")),
                        channelNo,
                        firstNonBlank(text(n, "capabilitySet"), text(n, "capability"))
                ));
            }
        }

        Map<String, Integer> onlineMap = fetchCameraOnlineStatus(cfg, indexCodes);
        List<CameraItem> enriched = new ArrayList<>(rawList.size());
        for (CameraItem c : rawList) {
            Integer resolvedStatus = onlineMap.getOrDefault(c.cameraIndexCode(), c.status());
            enriched.add(new CameraItem(
                    c.cameraIndexCode(),
                    c.cameraName(),
                    c.regionIndexCode(),
                    c.regionPathName(),
                    c.cameraType(),
                    c.cameraTypeName(),
                    resolvedStatus,
                    statusLabel(resolvedStatus),
                    c.encodeDevIndexCode(),
                    c.channelNo(),
                    c.capabilitySet()
            ));
        }

        return new CameraPageResult(total, safePageNo, safePageSize, enriched);
    }

    /**
     * 按需获取监控点实时预览取流 URL。
     */
    public StreamUrlResult getPreviewUrl(String cameraIndexCode,
                                         Integer streamType,
                                         String protocol,
                                         Integer transmode,
                                         String expand) {
        if (!StringUtils.hasText(cameraIndexCode)) {
            throw new BizException("cameraIndexCode 不能为空");
        }
        ResolvedConfig cfg = requireConfigured();
        String safeProtocol = normalizeProtocol(StringUtils.hasText(protocol) ? protocol : cfg.defaultProtocol());
        int safeStreamType = (streamType != null && (streamType == 0 || streamType == 1 || streamType == 2)) ? streamType : 1;
        int safeTransmode = (transmode != null && (transmode == 0 || transmode == 1)) ? transmode : properties.getDefaultTransmode();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("cameraIndexCode", cameraIndexCode.trim());
        body.put("streamType", safeStreamType);
        body.put("protocol", safeProtocol);
        body.put("transmode", safeTransmode);
        if (StringUtils.hasText(expand)) {
            body.put("expand", expand.trim());
        } else if ("wss".equals(safeProtocol) || "ws".equals(safeProtocol)) {
            body.put("expand", "transcode=0");
        }

        JsonNode data = postArtemis(cfg, "/api/video/v2/cameras/previewURLs", body);
        String url = data == null ? "" : text(data, "url");
        if (!StringUtils.hasText(url)) {
            throw new BizException("海康平台未返回有效预览流地址");
        }
        String finalUrl = rewriteStreamUrlIfNeeded(url, cfg.baseUrl(), safeProtocol);
        return new StreamUrlResult(cameraIndexCode.trim(), safeProtocol, safeStreamType, finalUrl, List.of());
    }

    /**
     * 按需获取 NVR/中心录像回放取流 URL 及录像片段列表。
     */
    public StreamUrlResult getPlaybackUrl(String cameraIndexCode,
                                          String beginTime,
                                          String endTime,
                                          String protocol,
                                          Integer recordLocation,
                                          Integer transmode) {
        return getPlaybackUrl(cameraIndexCode, beginTime, endTime, protocol, recordLocation, transmode, null);
    }

    public StreamUrlResult getPlaybackUrl(String cameraIndexCode,
                                          String beginTime,
                                          String endTime,
                                          String protocol,
                                          Integer recordLocation,
                                          Integer transmode,
                                          String expand) {
        if (!StringUtils.hasText(cameraIndexCode)) {
            throw new BizException("cameraIndexCode 不能为空");
        }
        if (!StringUtils.hasText(beginTime) || !StringUtils.hasText(endTime)) {
            throw new BizException("回放开始时间和结束时间不能为空");
        }
        ResolvedConfig cfg = requireConfigured();
        String safeProtocol = normalizeProtocol(StringUtils.hasText(protocol) ? protocol : cfg.defaultProtocol());
        int safeLocation = (recordLocation != null && (recordLocation == 0 || recordLocation == 1)) ? recordLocation : 1;
        int safeTransmode = (transmode != null && (transmode == 0 || transmode == 1)) ? transmode : properties.getDefaultTransmode();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("cameraIndexCode", cameraIndexCode.trim());
        body.put("recordLocation", safeLocation);
        body.put("protocol", safeProtocol);
        body.put("transmode", safeTransmode);
        body.put("beginTime", beginTime.trim());
        body.put("endTime", endTime.trim());
        if (StringUtils.hasText(expand)) {
            body.put("expand", expand.trim());
        }

        JsonNode data = postArtemis(cfg, "/api/video/v2/cameras/playbackURLs", body);
        String url = data == null ? "" : text(data, "url");
        List<Map<String, Object>> segments = new ArrayList<>();
        JsonNode listNode = data == null ? null : data.get("list");
        if (listNode != null && listNode.isArray()) {
            for (JsonNode seg : listNode) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("beginTime", text(seg, "beginTime"));
                item.put("endTime", text(seg, "endTime"));
                item.put("size", seg.path("size").asLong(0L));
                segments.add(item);
            }
        }
        if (!StringUtils.hasText(url)) {
            throw new BizException("所选时间段暂无可回放录像");
        }
        return new StreamUrlResult(cameraIndexCode.trim(), safeProtocol, 0, rewriteStreamUrlIfNeeded(url, cfg.baseUrl(), safeProtocol), segments);
    }

    /**
     * 云台控制（白名单命令校验，防止非法指令注入）。
     */
    public void ptzControl(String cameraIndexCode, String command, int action, Integer speed, Integer presetIndex) {
        if (!StringUtils.hasText(cameraIndexCode)) {
            throw new BizException("cameraIndexCode 不能为空");
        }
        String normalizedCmd = command == null ? "" : command.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_PTZ_COMMANDS.contains(normalizedCmd)) {
            throw new BizException("不支持的云台指令：" + command);
        }
        if (action != 0 && action != 1) {
            throw new BizException("云台 action 仅支持 0（开始）或 1（停止）");
        }
        ResolvedConfig cfg = requireConfigured();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("cameraIndexCode", cameraIndexCode.trim());
        body.put("action", action);
        body.put("command", normalizedCmd);
        body.put("speed", speed == null ? 50 : Math.min(Math.max(speed, 1), 100));
        if (presetIndex != null && presetIndex > 0) {
            body.put("presetIndex", presetIndex);
        }
        postArtemis(cfg, "/api/video/v1/ptzs/controlling", body);
    }

    private Map<String, Integer> fetchCameraOnlineStatus(ResolvedConfig cfg, List<String> indexCodes) {
        if (indexCodes == null || indexCodes.isEmpty()) {
            return Map.of();
        }
        Map<String, Integer> result = new HashMap<>();
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("indexCodes", indexCodes);
            body.put("pageNo", 1);
            body.put("pageSize", indexCodes.size());
            JsonNode data = postArtemis(cfg, "/api/nms/v1/online/camera/get", body);
            JsonNode list = data == null ? null : data.get("list");
            if (list != null && list.isArray()) {
                for (JsonNode item : list) {
                    String code = text(item, "indexCode");
                    if (StringUtils.hasText(code) && item.hasNonNull("online")) {
                        int online = item.get("online").asInt();
                        result.put(code, online == 1 ? 1 : 2);
                    }
                }
            }
        } catch (Exception e) {
            log.debug("拉取海康监控点在线状态失败（已忽略，不影响目录展示）: {}", e.getMessage());
        }
        return result;
    }

    private JsonNode postArtemis(ResolvedConfig cfg, String subPath, Map<String, Object> bodyObj) {
        return postArtemisRawObject(cfg, subPath, bodyObj == null ? Map.of() : bodyObj);
    }

    private JsonNode postArtemisRawObject(ResolvedConfig cfg, String subPath, Object bodyObj) {
        String apiPath = subPath.startsWith(ARTEMIS_PREFIX) ? subPath : ARTEMIS_PREFIX + subPath;
        String targetUrl = cfg.baseUrl() + apiPath;
        try {
            String jsonBody = objectMapper.writeValueAsString(bodyObj == null ? Map.of() : bodyObj);
            Map<String, String> headers = HikvisionArtemisSigner.buildSignedHeaders(
                    "POST", apiPath, null, cfg.appKey(), cfg.appSecret()
            );

            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                    .uri(URI.create(targetUrl))
                    .timeout(Duration.ofMillis(Math.max(2000, properties.getReadTimeoutMs())))
                    .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
            headers.forEach(reqBuilder::header);

            HttpResponse<String> response = getHttpClient().send(
                    reqBuilder.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
            );
            int statusCode = response.statusCode();
            String respBody = response.body();
            if (statusCode == 401 || statusCode == 403) {
                throw new BizException("海康 OpenAPI 鉴权失败（HTTP " + statusCode + "），请检查 AppKey/AppSecret、接口权限及服务器时间同步");
            }
            if (statusCode < 200 || statusCode >= 300) {
                throw new BizException("海康 OpenAPI 调用失败（HTTP " + statusCode + "）");
            }
            JsonNode root = objectMapper.readTree(respBody);
            String code = text(root, "code");
            if ("0x02402000".equals(code)) {
                // 海康 BIC 未登记域名但登记了公网 IP 时，保持严格 TLS 域名证书校验，仅改以解析后的 IP 作为 Host 头重试一次
                JsonNode retried = retryWithResolvedIpHost(cfg, apiPath, jsonBody);
                if (retried != null) {
                    return retried;
                }
            }
            if (!"0".equals(code)) {
                String msg = firstNonBlank(text(root, "msg"), "未知错误");
                throw new BizException(translateHikError(code, msg));
            }
            return root.get("data");
        } catch (BizException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException("请求海康平台被中断");
        } catch (IOException e) {
            log.warn("海康 OpenAPI 网络异常 url={}: {}", targetUrl, e.getMessage());
            throw new BizException("无法连接到海康平台（" + cfg.baseUrl() + "）：" + e.getMessage());
        }
    }

    /**
     * 针对海康 BIC 报 0x02402000（未绑定域名仅绑定 IP）的无损自动回退：
     * 使用 SSLSocket 建立到域名的严格 HTTPS 连接（SNI + 完整证书链与域名校验），HTTP Host 头发送解析后的公网 IP。
     */
    private JsonNode retryWithResolvedIpHost(ResolvedConfig cfg, String apiPath, String jsonBody) {
        try {
            URI uri = URI.create(cfg.baseUrl());
            if (!"https".equalsIgnoreCase(uri.getScheme())) {
                return null;
            }
            String domain = uri.getHost();
            if (!StringUtils.hasText(domain) || isIpv4Literal(domain)) {
                return null;
            }
            String resolvedIp = InetAddress.getByName(domain).getHostAddress();
            int port = uri.getPort() > 0 ? uri.getPort() : 443;

            Map<String, String> headers = HikvisionArtemisSigner.buildSignedHeaders(
                    "POST", apiPath, null, cfg.appKey(), cfg.appSecret()
            );
            byte[] bodyBytes = jsonBody.getBytes(StandardCharsets.UTF_8);

            SSLSocketFactory factory = properties.isInsecureSsl()
                    ? buildTrustAllSslContext().getSocketFactory()
                    : (SSLSocketFactory) SSLSocketFactory.getDefault();

            try (SSLSocket sslSocket = (SSLSocket) factory.createSocket()) {
                SSLParameters sslParams = sslSocket.getSSLParameters();
                if (!properties.isInsecureSsl()) {
                    sslParams.setEndpointIdentificationAlgorithm("HTTPS");
                }
                sslParams.setServerNames(List.of(new SNIHostName(domain)));
                sslSocket.setSSLParameters(sslParams);
                sslSocket.connect(new InetSocketAddress(domain, port), Math.max(2000, properties.getConnectTimeoutMs()));
                sslSocket.setSoTimeout(Math.max(3000, properties.getReadTimeoutMs()));
                sslSocket.startHandshake();

                StringBuilder req = new StringBuilder();
                req.append("POST ").append(apiPath).append(" HTTP/1.1\r\n");
                req.append("Host: ").append(resolvedIp).append(port == 443 ? "" : ":" + port).append("\r\n");
                req.append("Connection: close\r\n");
                req.append("Content-Length: ").append(bodyBytes.length).append("\r\n");
                headers.forEach((k, v) -> req.append(k).append(": ").append(v).append("\r\n"));
                req.append("\r\n");

                OutputStream sockOut = sslSocket.getOutputStream();
                sockOut.write(req.toString().getBytes(StandardCharsets.US_ASCII));
                sockOut.write(bodyBytes);
                sockOut.flush();

                byte[] rawBytes = readAllBytes(sslSocket.getInputStream());
                int split = indexOfCrlfCrlf(rawBytes);
                if (split < 0) return null;
                String respHeaders = new String(rawBytes, 0, split, StandardCharsets.ISO_8859_1);
                byte[] respBodyBytes = Arrays.copyOfRange(rawBytes, split + 4, rawBytes.length);
                if (respHeaders.toLowerCase(Locale.ROOT).contains("transfer-encoding: chunked")) {
                    respBodyBytes = decodeChunkedBytes(respBodyBytes);
                }
                String respBody = new String(respBodyBytes, StandardCharsets.UTF_8);
                JsonNode root = objectMapper.readTree(respBody);
                if ("0".equals(text(root, "code"))) {
                    return root.get("data");
                }
                log.warn("海康 BIC IP-Host 自动回退返回 path={} code={} msg={}", apiPath, text(root, "code"), text(root, "msg"));
                return null;
            }
        } catch (Exception e) {
            log.warn("海康 BIC IP-Host 自动回退失败 path={}: {}", apiPath, e.getMessage());
            return null;
        }
    }

    private static byte[] readAllBytes(InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(8192);
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
            baos.write(buf, 0, n);
        }
        return baos.toByteArray();
    }

    private static String readAllToString(InputStream in) throws IOException {
        return new String(readAllBytes(in), StandardCharsets.UTF_8);
    }

    private static int indexOfCrlfCrlf(byte[] data) {
        for (int i = 0; i <= data.length - 4; i++) {
            if (data[i] == '\r' && data[i + 1] == '\n' && data[i + 2] == '\r' && data[i + 3] == '\n') {
                return i;
            }
        }
        return -1;
    }

    private static int indexOfCrlf(byte[] data, int from) {
        for (int i = from; i <= data.length - 2; i++) {
            if (data[i] == '\r' && data[i + 1] == '\n') {
                return i;
            }
        }
        return -1;
    }

    static byte[] decodeChunkedBytes(byte[] chunked) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(chunked.length);
        int idx = 0;
        while (idx < chunked.length) {
            int crlf = indexOfCrlf(chunked, idx);
            if (crlf < 0) break;
            String hex = new String(chunked, idx, crlf - idx, StandardCharsets.US_ASCII).trim();
            int semi = hex.indexOf(';');
            if (semi >= 0) hex = hex.substring(0, semi).trim();
            if (hex.isEmpty()) {
                idx = crlf + 2;
                continue;
            }
            int size;
            try {
                size = Integer.parseInt(hex, 16);
            } catch (NumberFormatException e) {
                break;
            }
            if (size <= 0) break;
            int dataStart = crlf + 2;
            int available = Math.min(size, Math.max(0, chunked.length - dataStart));
            out.write(chunked, dataStart, available);
            idx = dataStart + available;
            if (idx + 1 < chunked.length && chunked[idx] == '\r' && chunked[idx + 1] == '\n') {
                idx += 2;
            }
        }
        return out.toByteArray();
    }

    static String decodeChunkedBody(String chunked) {
        return new String(decodeChunkedBytes(chunked.getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8);
    }

    private static boolean isIpv4Literal(String host) {
        return host != null && host.matches("^\\d{1,3}(\\.\\d{1,3}){3}$");
    }

    private ResolvedConfig requireConfigured() {
        ResolvedConfig cfg = resolveConfig();
        if (!cfg.configured()) {
            throw new BizException("尚未配置海康 iSecure Center OpenAPI 凭据，请先点击右上角「接入配置」填写 API 地址、AppKey 和 AppSecret");
        }
        return cfg;
    }

    private Vendor findEnabledHikvisionVendor() {
        List<Vendor> vendors = vendorMapper.selectList(
                new LambdaQueryWrapper<Vendor>().eq(Vendor::getStatus, 1).orderByDesc(Vendor::getId)
        );
        for (Vendor v : vendors) {
            if (isHikvisionVendor(v)) {
                return v;
            }
        }
        return null;
    }

    private String decryptSecretIfNeeded(String stored) {
        if (!StringUtils.hasText(stored)) {
            return "";
        }
        if (stored.startsWith("v1:")) {
            return fieldEncryptionService.decrypt(stored);
        }
        return stored;
    }

    static boolean isUsableCredential(String baseUrl, String appKey, String appSecret) {
        if (!StringUtils.hasText(baseUrl) || !StringUtils.hasText(appKey) || !StringUtils.hasText(appSecret)) {
            return false;
        }
        if (baseUrl.contains("example.com") || "demo_ak".equalsIgnoreCase(appKey) || appSecret.matches("^\\*+$")) {
            return false;
        }
        return true;
    }

    static String normalizeBaseUrl(String rawUrl) {
        if (!StringUtils.hasText(rawUrl)) {
            return "";
        }
        String trimmed = rawUrl.trim().replaceAll("/+$", "");
        if (trimmed.endsWith(ARTEMIS_PREFIX)) {
            trimmed = trimmed.substring(0, trimmed.length() - ARTEMIS_PREFIX.length());
        }
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException e) {
            throw new BizException("海康 API 地址格式不合法：" + rawUrl);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme) && !"http".equals(scheme)) {
            throw new BizException("海康 API 地址仅支持 https 或 http 协议");
        }
        if (!StringUtils.hasText(uri.getHost()) || uri.getUserInfo() != null) {
            throw new BizException("海康 API 地址缺少合法主机名或包含非法凭据片段");
        }
        int port = uri.getPort();
        return scheme + "://" + uri.getHost() + (port > 0 ? ":" + port : "");
    }

    static String normalizeProtocol(String protocol) {
        String p = protocol == null ? "bridge" : protocol.trim().toLowerCase(Locale.ROOT);
        if (!ALLOWED_PROTOCOLS.contains(p)) {
            throw new BizException("不支持的取流协议：" + protocol + "（可选：bridge、relay、wss、hlss、hls、ws、rtsp）");
        }
        return p;
    }

    String rewriteStreamUrlIfNeeded(String rawStreamUrl) {
        return rewriteStreamUrlIfNeeded(rawStreamUrl, "", "");
    }

    String rewriteStreamUrlIfNeeded(String rawStreamUrl, String configuredBaseUrl, String protocol) {
        String targetHost = trimToEmpty(properties.getPublicStreamHost());
        // 若通过 IP-Host 回退拿到了 wss://183.6.89.83:6014/... 而配置的是正式域名 https://hik.dipark.tech，自动替回域名以通过浏览器证书校验
        if (!StringUtils.hasText(targetHost) && ("wss".equals(protocol) || "hlss".equals(protocol)) && StringUtils.hasText(configuredBaseUrl)) {
            try {
                String cfgHost = URI.create(configuredBaseUrl).getHost();
                String rawHost = URI.create(rawStreamUrl).getHost();
                if (StringUtils.hasText(cfgHost) && !isIpv4Literal(cfgHost) && isIpv4Literal(rawHost)) {
                    targetHost = cfgHost;
                }
            } catch (Exception ignored) {
            }
        }
        if (!StringUtils.hasText(targetHost)) {
            return rawStreamUrl;
        }
        try {
            URI uri = URI.create(rawStreamUrl);
            int targetPort = properties.getPublicStreamPort() > 0 ? properties.getPublicStreamPort() : uri.getPort();
            URI rewritten = new URI(
                    uri.getScheme(),
                    uri.getUserInfo(),
                    targetHost,
                    targetPort,
                    uri.getPath(),
                    uri.getQuery(),
                    uri.getFragment()
            );
            return rewritten.toString();
        } catch (Exception e) {
            log.warn("流地址域名替换失败，保持原地址返回: {}", e.getMessage());
            return rawStreamUrl;
        }
    }

    private HttpClient getHttpClient() {
        HttpClient client = cachedHttpClient;
        if (client != null) {
            return client;
        }
        synchronized (this) {
            if (cachedHttpClient == null) {
                HttpClient.Builder builder = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofMillis(Math.max(1000, properties.getConnectTimeoutMs())))
                        .followRedirects(HttpClient.Redirect.NEVER);
                if (properties.isInsecureSsl()) {
                    builder.sslContext(buildTrustAllSslContext());
                }
                cachedHttpClient = builder.build();
            }
            return cachedHttpClient;
        }
    }

    private SSLContext buildTrustAllSslContext() {
        try {
            TrustManager[] trustAll = new TrustManager[]{
                    new X509TrustManager() {
                        @Override
                        public void checkClientTrusted(X509Certificate[] chain, String authType) {}
                        @Override
                        public void checkServerTrusted(X509Certificate[] chain, String authType) {}
                        @Override
                        public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                    }
            };
            SSLContext sc = SSLContext.getInstance("TLS");
            sc.init(null, trustAll, new SecureRandom());
            return sc;
        } catch (GeneralSecurityException e) {
            throw new BizException("初始化 SSL 上下文失败");
        }
    }

    private static String translateHikError(String code, String msg) {
        return switch (code) {
            case "0x02401000" -> "海康 OpenAPI 缺少 AppKey（" + code + "）";
            case "0x02401003" -> "海康 OpenAPI 签名校验失败，请检查 AppSecret 是否正确（" + code + "）";
            case "0x02401004" -> "海康 OpenAPI 请求时间偏差过大，请检查服务器时钟同步（" + code + "）";
            case "0x02401009" -> "海康 OpenAPI 合作方无当前接口权限，请在海康平台勾选视频预览/回放/资源权限（" + code + "）";
            case "0x02402000" -> "海康 BIC 网域管理未绑定当前访问域名/IP，请在海康运行管理中心配置外网网域（" + code + "）";
            case "0x01b0110b", "0x0d200d4b" -> "海康外网网域未配置 6014(mgc) WSS/HLSS 多路由映射（" + code + "）";
            default -> "海康平台返回错误 [" + code + "]：" + msg;
        };
    }

    private static String cameraTypeLabel(Integer type) {
        if (type == null) return "";
        return switch (type) {
            case 0 -> "枪机";
            case 1 -> "半球";
            case 2 -> "快球";
            case 3 -> "带云台枪机";
            default -> "摄像头";
        };
    }

    private static String statusLabel(Integer status) {
        if (status == null) return "未知";
        return switch (status) {
            case 1 -> "在线";
            case 0, 2 -> "离线";
            default -> "未知";
        };
    }

    private static String text(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            return "";
        }
        return node.get(field).asText("");
    }

    private static String firstNonBlank(String a, String b) {
        return StringUtils.hasText(a) ? a : (b == null ? "" : b);
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }
}
