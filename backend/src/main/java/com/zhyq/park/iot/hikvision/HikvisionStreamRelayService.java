package com.zhyq.park.iot.hikvision;

import com.zhyq.park.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 可选：阿里云侧独立 go2rtc 按需转发服务客户端。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HikvisionStreamRelayService {

    private static final long STREAM_TTL_MS = 15 * 60 * 1000L;

    private final HikvisionProperties properties;
    private final SecureRandom secureRandom = new SecureRandom();
    private final ConcurrentHashMap<String, Long> activeStreams = new ConcurrentHashMap<>();

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public boolean isEnabled() {
        return StringUtils.hasText(properties.getRelayApiUrl());
    }

    public String registerRtspStream(String rtspUrl) {
        if (!isEnabled()) {
            throw new BizException("尚未配置 go2rtc 服务（ZHYQ_HIKVISION_RELAY_API_URL），请使用默认的「内置直通」模式");
        }
        if (!StringUtils.hasText(rtspUrl) || !rtspUrl.startsWith("rtsp://")) {
            throw new BizException("无效的上游 RTSP 流地址");
        }
        evictExpiredStreams();
        String streamKey = generateStreamKey();
        String sourceSpec = buildGo2rtcSourceSpec(rtspUrl);
        String relayBase = properties.getRelayApiUrl().trim().replaceAll("/+$", "");
        String endpoint = relayBase + "/api/streams?name=" + urlEncode(streamKey) + "&src=" + urlEncode(sourceSpec);
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(6))
                    .PUT(HttpRequest.BodyPublishers.noBody())
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new BizException("go2rtc 注册按需流失败（HTTP " + response.statusCode() + "）");
            }
            activeStreams.put(streamKey, System.currentTimeMillis() + STREAM_TTL_MS);
            String publicPrefix = StringUtils.hasText(properties.getRelayPublicPath())
                    ? properties.getRelayPublicPath().trim().replaceAll("/+$", "")
                    : "/hik-stream";
            return publicPrefix + "/api/stream.mp4?src=" + streamKey;
        } catch (BizException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException("注册按需流被中断");
        } catch (IOException e) {
            throw new BizException("无法连接 go2rtc 服务：" + e.getMessage());
        }
    }

    String buildGo2rtcSourceSpec(String rtspUrl) {
        if (properties.isRelayTranscodeH264()) {
            return "ffmpeg:" + rtspUrl + "#video=h264#hardware=auto";
        }
        return rtspUrl;
    }

    private void evictExpiredStreams() {
        long now = System.currentTimeMillis();
        String relayBase = properties.getRelayApiUrl().trim().replaceAll("/+$", "");
        Iterator<Map.Entry<String, Long>> it = activeStreams.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Long> entry = it.next();
            if (entry.getValue() < now) {
                it.remove();
                try {
                    HttpRequest del = HttpRequest.newBuilder()
                            .uri(URI.create(relayBase + "/api/streams?src=" + urlEncode(entry.getKey())))
                            .timeout(Duration.ofSeconds(3))
                            .DELETE()
                            .build();
                    httpClient.send(del, HttpResponse.BodyHandlers.discarding());
                } catch (Exception ignored) {
                }
            }
        }
    }

    private String generateStreamKey() {
        byte[] bytes = new byte[12];
        secureRandom.nextBytes(bytes);
        return "cam_" + HexFormat.of().formatHex(bytes);
    }

    private static String urlEncode(String val) {
        return URLEncoder.encode(val, StandardCharsets.UTF_8);
    }
}
