package com.zhyq.park.energy.service;

import com.zhyq.park.common.exception.BizException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;

/**
 * 零配置「钉钉卡片一键传发票」无状态 HMAC-SHA256 签名令牌服务。
 * - 将 (mode, noticeId, expiresAt) 签名为紧凑的 URL-safe token，绑定到单张缴费通知单；
 * - 无需改动数据库表结构，无需配置钉钉开放平台应用，重启不失效；
 * - 默认有效期 60 天，支持防篡改校验与过期拦截。
 */
@Service
public class PublicInvoiceUploadTokenService {

    public static final String MODE_LEASE = "lease";
    public static final String MODE_UTILITY = "utility";

    private static final String PURPOSE = ":zhyq-public-invoice-upload-v1";
    private static final long DEFAULT_TTL_SECONDS = 60L * 24L * 3600L;

    private final byte[] signingKey;
    private final String publicWebUrl;

    public record ParsedToken(String mode, Long noticeId, long expiresAtEpochSec) {}

    public PublicInvoiceUploadTokenService(
            @Value("${zhyq.jwt.secret:}") String jwtSecret,
            @Value("${zhyq.public-web-url:https://zhyq.aoleplat.com}") String publicWebUrl) {
        String keyMaterial = (StringUtils.hasText(jwtSecret) ? jwtSecret.trim() : "dev-fallback-secret") + PURPOSE;
        this.signingKey = keyMaterial.getBytes(StandardCharsets.UTF_8);
        this.publicWebUrl = normalizeBaseUrl(publicWebUrl);
    }

    public String createToken(String mode, Long noticeId) {
        return createToken(mode, noticeId, Instant.now().getEpochSecond() + DEFAULT_TTL_SECONDS);
    }

    public String createToken(String mode, Long noticeId, long expiresAtEpochSec) {
        String normMode = normalizeMode(mode);
        if (noticeId == null || noticeId <= 0) {
            throw new BizException("缺少有效的缴费通知单ID");
        }
        String payload = normMode + ":" + noticeId + ":" + expiresAtEpochSec;
        String b64Payload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        String b64Sig = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(hmacSha256(b64Payload));
        return b64Payload + "." + b64Sig;
    }

    public String buildPublicUploadUrl(String mode, Long noticeId) {
        if (noticeId == null || noticeId <= 0 || !StringUtils.hasText(publicWebUrl)) {
            return null;
        }
        return publicWebUrl + "/open/invoice-upload/" + createToken(mode, noticeId);
    }

    public ParsedToken parseAndVerify(String token) {
        if (!StringUtils.hasText(token)) {
            throw new BizException(400, "上传链接无效，请从钉钉通知卡片重新打开");
        }
        String trimmed = token.trim();
        int dot = trimmed.indexOf('.');
        if (dot <= 0 || dot >= trimmed.length() - 1 || trimmed.indexOf('.', dot + 1) >= 0) {
            throw new BizException(400, "上传链接格式无效，请从钉钉通知卡片重新打开");
        }
        String b64Payload = trimmed.substring(0, dot);
        String b64Sig = trimmed.substring(dot + 1);
        byte[] actualSig;
        try {
            actualSig = Base64.getUrlDecoder().decode(b64Sig);
        } catch (IllegalArgumentException e) {
            throw new BizException(400, "上传链接校验失败，请从钉钉通知卡片重新打开");
        }
        byte[] expectedSig = hmacSha256(b64Payload);
        if (!MessageDigest.isEqual(expectedSig, actualSig)) {
            throw new BizException(403, "上传链接签名校验未通过，请确认链接完整未被修改");
        }
        String payload;
        try {
            payload = new String(Base64.getUrlDecoder().decode(b64Payload), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new BizException(400, "上传链接解析失败");
        }
        String[] parts = payload.split(":");
        if (parts.length != 3) {
            throw new BizException(400, "上传链接内容无效");
        }
        String mode = normalizeMode(parts[0]);
        long noticeId;
        long exp;
        try {
            noticeId = Long.parseLong(parts[1]);
            exp = Long.parseLong(parts[2]);
        } catch (NumberFormatException e) {
            throw new BizException(400, "上传链接参数无效");
        }
        if (noticeId <= 0) {
            throw new BizException(400, "上传链接账单参数无效");
        }
        if (Instant.now().getEpochSecond() > exp) {
            throw new BizException(410, "该发票上传链接已超过 60 天有效期，请联系运营在缴费汇总中重新发送或手动上传");
        }
        return new ParsedToken(mode, noticeId, exp);
    }

    public static String normalizeMode(String mode) {
        if (!StringUtils.hasText(mode)) {
            throw new BizException("缺少账单类型");
        }
        String m = mode.trim().toLowerCase(Locale.ROOT);
        if (MODE_LEASE.equals(m) || "property".equals(m) || "rent".equals(m)) {
            return MODE_LEASE;
        }
        if (MODE_UTILITY.equals(m) || "fee".equals(m)) {
            return MODE_UTILITY;
        }
        throw new BizException("不支持的账单类型: " + mode);
    }

    private byte[] hmacSha256(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signingKey, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 failed", e);
        }
    }

    private static String normalizeBaseUrl(String raw) {
        if (!StringUtils.hasText(raw)) return "https://zhyq.aoleplat.com";
        String s = raw.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }
}
