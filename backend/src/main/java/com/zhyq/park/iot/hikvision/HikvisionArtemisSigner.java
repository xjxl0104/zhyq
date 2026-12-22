package com.zhyq.park.iot.hikvision;

import com.zhyq.park.common.exception.BizException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * 海康 iSecure Center Artemis OpenAPI HMAC-SHA256 签名工具。
 *
 * <p>严格遵循海康 Artemis 网关规范（无第三方私有 JAR 依赖）：
 * StringToSign = HTTPMethod + "\n" + Accept + "\n" + ContentType + "\n"
 *              + "x-ca-key:...\nx-ca-nonce:...\nx-ca-timestamp:...\n" + UrlPathWithSortedQuery</p>
 */
public final class HikvisionArtemisSigner {

    public static final String ACCEPT = "*/*";
    public static final String CONTENT_TYPE_JSON = "application/json";
    public static final String SIGNATURE_HEADERS = "x-ca-key,x-ca-nonce,x-ca-timestamp";

    private HikvisionArtemisSigner() {
    }

    public static Map<String, String> buildSignedHeaders(String method,
                                                         String apiPath,
                                                         Map<String, String> queryParams,
                                                         String appKey,
                                                         String appSecret) {
        return buildSignedHeaders(
                method,
                apiPath,
                queryParams,
                appKey,
                appSecret,
                String.valueOf(System.currentTimeMillis()),
                UUID.randomUUID().toString()
        );
    }

    public static Map<String, String> buildSignedHeaders(String method,
                                                         String apiPath,
                                                         Map<String, String> queryParams,
                                                         String appKey,
                                                         String appSecret,
                                                         String timestampMs,
                                                         String nonce) {
        if (appKey == null || appKey.isBlank() || appSecret == null || appSecret.isBlank()) {
            throw new BizException("海康 OpenAPI AppKey 或 AppSecret 未配置");
        }
        String upperMethod = (method == null ? "POST" : method.trim().toUpperCase());
        String normalizedPath = normalizePath(apiPath, queryParams);
        String contentType = "GET".equals(upperMethod) ? "" : CONTENT_TYPE_JSON;

        String stringToSign = buildStringToSign(upperMethod, ACCEPT, contentType, appKey.trim(), nonce, timestampMs, normalizedPath);
        String signature = hmacSha256Base64(appSecret.trim(), stringToSign);

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", ACCEPT);
        if (!contentType.isEmpty()) {
            headers.put("Content-Type", contentType);
        }
        headers.put("x-ca-key", appKey.trim());
        headers.put("x-ca-nonce", nonce);
        headers.put("x-ca-timestamp", timestampMs);
        headers.put("x-ca-signature-headers", SIGNATURE_HEADERS);
        headers.put("x-ca-signature", signature);
        return headers;
    }

    static String buildStringToSign(String upperMethod,
                                    String accept,
                                    String contentType,
                                    String appKey,
                                    String nonce,
                                    String timestampMs,
                                    String pathWithQuery) {
        StringBuilder sb = new StringBuilder();
        sb.append(upperMethod).append('\n');
        sb.append(accept).append('\n');
        if (contentType != null && !contentType.isEmpty()) {
            sb.append(contentType).append('\n');
        }
        sb.append("x-ca-key:").append(appKey).append('\n');
        sb.append("x-ca-nonce:").append(nonce).append('\n');
        sb.append("x-ca-timestamp:").append(timestampMs).append('\n');
        sb.append(pathWithQuery);
        return sb.toString();
    }

    static String normalizePath(String apiPath, Map<String, String> queryParams) {
        if (apiPath == null || apiPath.isBlank()) {
            throw new BizException("海康 OpenAPI 接口路径不能为空");
        }
        String path = apiPath.trim();
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        if (queryParams == null || queryParams.isEmpty()) {
            return path;
        }
        TreeMap<String, String> sorted = new TreeMap<>();
        for (Map.Entry<String, String> entry : queryParams.entrySet()) {
            if (entry.getKey() != null && !entry.getKey().isBlank()) {
                sorted.put(entry.getKey(), entry.getValue() == null ? "" : entry.getValue());
            }
        }
        if (sorted.isEmpty()) {
            return path;
        }
        StringBuilder sb = new StringBuilder(path).append('?');
        boolean first = true;
        for (Map.Entry<String, String> entry : sorted.entrySet()) {
            if (!first) {
                sb.append('&');
            }
            sb.append(entry.getKey());
            if (!entry.getValue().isEmpty()) {
                sb.append('=').append(entry.getValue());
            }
            first = false;
        }
        return sb.toString();
    }

    static String hmacSha256Base64(String secret, String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(digest);
        } catch (GeneralSecurityException e) {
            throw new BizException("海康 OpenAPI 签名计算失败");
        }
    }
}
