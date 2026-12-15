package com.zhyq.park.marketing.v3;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.marketing.v3.persistence.V3Entities;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Set;

@Component
public class ZhirenPayrollClient {
    private static final Set<String> PATHS = Set.of(
            "/api/zhiren/v1/payroll/action-bill", "/api/zhiren/v1/payroll/commission-bill",
            "/api/zhiren/v1/mkt/grade-change", "/api/zhiren/v1/mkt/process-kpi");
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final ObjectMapper json;
    private final String baseUrl;
    private final String signingSecret;

    public ZhirenPayrollClient(ObjectMapper json, @Value("${zhyq.marketing.v3.zhiren.base-url:}") String baseUrl,
                               @Value("${zhyq.marketing.v3.zhiren.signing-secret:}") String signingSecret) {
        this.json = json;
        this.baseUrl = baseUrl;
        this.signingSecret = signingSecret;
    }

    boolean configured() {
        return !baseUrl.isBlank() && !signingSecret.isBlank();
    }

    void deliver(V3Entities.ZhirenOutbox message) throws IOException, InterruptedException {
        URI base = URI.create(baseUrl);
        if (!"https".equals(base.getScheme()) || base.getHost() == null || base.getUserInfo() != null
                || base.getQuery() != null || base.getFragment() != null || !PATHS.contains(message.getEndpoint())) {
            throw new IllegalArgumentException("知人网关地址或账单类型无效");
        }
        String payload = message.getPayloadJson();
        var request = HttpRequest.newBuilder(base.resolve(message.getEndpoint()))
                .timeout(Duration.ofSeconds(8))
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", message.getMessageId())
                .header("X-Signature", MktV3OpsSlaAndZhirenGatewayService.hmacSha256Hex(signingSecret, payload))
                .POST(HttpRequest.BodyPublishers.ofString(payload)).build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("知人 HTTP " + response.statusCode());
        }
        var ack = json.readTree(response.body());
        if (ack == null || !ack.path("accepted").asBoolean(false)
                || !message.getMessageId().equals(ack.path("messageId").asText())) {
            throw new IOException("知人未回执当前账单号");
        }
    }
}
