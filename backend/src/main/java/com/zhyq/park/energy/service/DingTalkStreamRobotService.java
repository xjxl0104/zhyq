package com.zhyq.park.energy.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.energy.entity.EngDingtalkInvoiceConfig;
import com.zhyq.park.energy.service.DingTalkInvoiceInboxService.IncomingInvoiceRequest;
import com.zhyq.park.energy.service.DingTalkInvoiceInboxService.ProcessOutcome;
import com.zhyq.park.energy.service.DingTalkInvoiceInboxService.ReplyOutcome;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 方案A：钉钉企业内部应用机器人 Stream 长连接客户端（纯 JDK 17 HttpClient + WebSocket 实现，零第三方 SDK 依赖）。
 * 协议流程：
 * 1. POST https://api.dingtalk.com/v1.0/gateway/connections/open 注册连接并获取 endpoint + ticket；
 * 2. 连接 wss://{endpoint}?ticket={ticket}，维持长连接、自动响应 SYSTEM/ping 心跳与断线指数退避重连；
 * 3. 收到 CALLBACK (/v1.0/im/bot/messages/get) 后立刻回传 200 ACK，异步解析 file / picture / richText / text；
 * 4. 通过 /v1.0/oauth2/accessToken + /v1.0/robot/messageFiles/download 下载发票原件，交由
 *    DingTalkInvoiceInboxService 进行全账期未开票池 AI 匹配并归档，再通过 sessionWebhook 实时回复处理结果。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DingTalkStreamRobotService {

    private static final String GATEWAY_OPEN_URL = "https://api.dingtalk.com/v1.0/gateway/connections/open";
    private static final String ACCESS_TOKEN_URL = "https://api.dingtalk.com/v1.0/oauth2/accessToken";
    private static final String FILE_DOWNLOAD_URL = "https://api.dingtalk.com/v1.0/robot/messageFiles/download";
    private static final String BOT_TOPIC = "/v1.0/im/bot/messages/get";
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final DingTalkInvoiceNotifyService configService;
    private final DingTalkInvoiceInboxService inboxService;
    private final ObjectMapper objectMapper;

    @Value("${zhyq.dingtalk.stream.auto-start:true}")
    private boolean autoStart = true;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "dingtalk-stream-scheduler");
        t.setDaemon(true);
        return t;
    });
    private final ExecutorService workerPool = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "dingtalk-stream-worker");
        t.setDaemon(true);
        return t;
    });

    private final AtomicReference<WebSocket> activeSocket = new AtomicReference<>();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicLong generation = new AtomicLong(0);
    private volatile ScheduledFuture<?> pendingReconnect;

    // 实时运行状态（供前端界面展示）
    private volatile String state = "STOPPED"; // STOPPED | CONNECTING | CONNECTED | RECONNECTING | ERROR
    private volatile String lastConnectedAt = "";
    private volatile String lastMessageAt = "";
    private volatile String lastError = "";
    private volatile int retryAttempt = 0;

    // AccessToken 缓存
    private volatile String cachedTokenAppKey = "";
    private volatile String cachedAccessToken = "";
    private volatile long cachedTokenExpireAtMs = 0L;

    public record AttachmentRef(String downloadCode, String fileName, String kind) {}

    public record ParsedBotMessage(
            String msgId,
            String msgType,
            String conversationId,
            String conversationType,
            String conversationTitle,
            String senderNick,
            String senderStaffId,
            String robotCode,
            String sessionWebhook,
            String textHint,
            List<AttachmentRef> attachments
    ) {}

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        if (!autoStart) {
            return;
        }
        try {
            EngDingtalkInvoiceConfig cfg = configService.getConfig();
            if (isStreamReady(cfg)) {
                log.info("Starting DingTalk Stream invoice robot on startup...");
                reloadAndReconnect();
            }
        } catch (Exception e) {
            log.warn("DingTalk Stream startup check skipped: {}", e.getMessage());
        }
    }

    @PreDestroy
    public void shutdown() {
        stopInternal("STOPPED");
        scheduler.shutdownNow();
        workerPool.shutdownNow();
    }

    /** 配置更新后调用：按最新配置重启或断开长连接 */
    public synchronized Map<String, Object> reloadAndReconnect() {
        EngDingtalkInvoiceConfig cfg = configService.getConfig();
        stopInternal("STOPPED");
        cachedAccessToken = "";
        cachedTokenExpireAtMs = 0L;
        if (!isStreamReady(cfg)) {
            state = "STOPPED";
            lastError = "";
            return getStatus();
        }
        long gen = generation.incrementAndGet();
        running.set(true);
        retryAttempt = 0;
        lastError = "";
        state = "CONNECTING";
        scheduler.execute(() -> connectWithGeneration(gen));
        return getStatus();
    }

    public Map<String, Object> getStatus() {
        EngDingtalkInvoiceConfig cfg = configService.getConfig();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("streamEnabled", Integer.valueOf(1).equals(cfg.getStreamEnabled()));
        m.put("configured", StringUtils.hasText(cfg.getAppKey()) && StringUtils.hasText(cfg.getAppSecret()));
        m.put("state", state);
        m.put("connected", "CONNECTED".equals(state));
        m.put("lastConnectedAt", lastConnectedAt);
        m.put("lastMessageAt", lastMessageAt);
        m.put("lastError", lastError);
        m.put("pendingCount", inboxService.countPending());
        return m;
    }

    /** 校验 AppKey + AppSecret 是否可正常换取 AccessToken 并申请到 Stream 长连接凭证 */
    public Map<String, Object> testCredentials(EngDingtalkInvoiceConfig overrideReq) {
        EngDingtalkInvoiceConfig base = configService.getConfig();
        String ak = overrideReq != null && StringUtils.hasText(overrideReq.getAppKey())
                ? overrideReq.getAppKey().trim() : safe(base.getAppKey());
        String as = overrideReq != null && StringUtils.hasText(overrideReq.getAppSecret())
                ? overrideReq.getAppSecret().trim() : safe(base.getAppSecret());
        if (!StringUtils.hasText(ak) || !StringUtils.hasText(as)) {
            throw new BizException("请先填写企业内部应用的 AppKey (ClientId) 和 AppSecret (ClientSecret)");
        }
        String token = requestAccessToken(ak, as);
        if (!StringUtils.hasText(token)) {
            throw new BizException("获取钉钉 AccessToken 失败，请检查 AppKey/AppSecret 是否正确");
        }
        Map<String, String> conn = openStreamGateway(ak, as);
        return Map.of(
                "ok", true,
                "message", "凭证校验成功！已获取钉钉 AccessToken 与 Stream 通道地址（" + conn.get("endpoint") + "），保存并启用后即可实时接收群内发票",
                "endpoint", conn.get("endpoint")
        );
    }

    // ------------------------------------------------------------------ Stream 协议连接与帧处理

    private void connectWithGeneration(long gen) {
        if (!running.get() || generation.get() != gen) return;
        try {
            EngDingtalkInvoiceConfig cfg = configService.getConfig();
            if (!isStreamReady(cfg)) {
                stopInternal("STOPPED");
                return;
            }
            state = retryAttempt == 0 ? "CONNECTING" : "RECONNECTING";
            Map<String, String> conn = openStreamGateway(cfg.getAppKey().trim(), cfg.getAppSecret().trim());
            String wsUrl = conn.get("endpoint") + "?ticket=" + URLEncoder.encode(conn.get("ticket"), StandardCharsets.UTF_8);

            WebSocket ws = httpClient.newWebSocketBuilder()
                    .connectTimeout(Duration.ofSeconds(12))
                    .buildAsync(URI.create(wsUrl), new StreamSocketListener(gen))
                    .get(15, TimeUnit.SECONDS);

            if (!running.get() || generation.get() != gen) {
                try { ws.sendClose(WebSocket.NORMAL_CLOSURE, "superseded"); } catch (Exception ignored) {}
                return;
            }
            WebSocket prev = activeSocket.getAndSet(ws);
            if (prev != null && prev != ws) {
                try { prev.sendClose(WebSocket.NORMAL_CLOSURE, "replaced"); } catch (Exception ignored) {}
            }
            state = "CONNECTED";
            retryAttempt = 0;
            lastError = "";
            lastConnectedAt = LocalDateTime.now().format(TS_FMT);
            log.info("DingTalk Stream invoice robot connected: {}", conn.get("endpoint"));
        } catch (Exception e) {
            if (!running.get() || generation.get() != gen) return;
            lastError = truncate(e.getMessage(), 300);
            state = "ERROR";
            log.warn("DingTalk Stream connect failed (attempt {}): {}", retryAttempt + 1, e.getMessage());
            scheduleReconnect(gen);
        }
    }

    private void scheduleReconnect(long gen) {
        if (!running.get() || generation.get() != gen) return;
        retryAttempt++;
        long delaySec = Math.min(30L, 3L * (1L << Math.min(retryAttempt - 1, 3)));
        state = "RECONNECTING";
        ScheduledFuture<?> prev = pendingReconnect;
        if (prev != null) prev.cancel(false);
        pendingReconnect = scheduler.schedule(() -> connectWithGeneration(gen), delaySec, TimeUnit.SECONDS);
    }

    private void stopInternal(String targetState) {
        running.set(false);
        generation.incrementAndGet();
        ScheduledFuture<?> prev = pendingReconnect;
        if (prev != null) prev.cancel(false);
        WebSocket ws = activeSocket.getAndSet(null);
        if (ws != null) {
            try { ws.sendClose(WebSocket.NORMAL_CLOSURE, "stopping"); } catch (Exception ignored) {}
        }
        state = targetState;
    }

    private final class StreamSocketListener implements WebSocket.Listener {
        private final long gen;
        private final StringBuilder textBuf = new StringBuilder();

        private StreamSocketListener(long gen) {
            this.gen = gen;
        }

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            textBuf.append(data);
            if (last) {
                String full = textBuf.toString();
                textBuf.setLength(0);
                handleStreamFrame(webSocket, full, gen);
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            log.info("DingTalk Stream socket closed: code={} reason={}", statusCode, reason);
            if (running.get() && generation.get() == gen) {
                activeSocket.compareAndSet(webSocket, null);
                scheduleReconnect(gen);
            }
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            log.warn("DingTalk Stream socket error: {}", error.getMessage());
            lastError = truncate(error.getMessage(), 300);
            if (running.get() && generation.get() == gen) {
                activeSocket.compareAndSet(webSocket, null);
                scheduleReconnect(gen);
            }
        }
    }

    void handleStreamFrame(WebSocket ws, String rawFrame, long gen) {
        try {
            JsonNode frame = objectMapper.readTree(rawFrame);
            String type = frame.path("type").asText("");
            JsonNode headers = frame.path("headers");
            String topic = headers.path("topic").asText("");
            String messageId = headers.path("messageId").asText("");
            String dataStr = frame.path("data").asText("");

            if ("SYSTEM".equalsIgnoreCase(type)) {
                if ("ping".equalsIgnoreCase(topic)) {
                    // 立即回传 ping ACK，原样带回 data（包含 opaque）
                    String ack = buildAckFrame(messageId, StringUtils.hasText(dataStr) ? dataStr : "{}");
                    ws.sendText(ack, true);
                } else if ("disconnect".equalsIgnoreCase(topic)) {
                    log.info("DingTalk Stream received SYSTEM disconnect, reconnecting...");
                    try { ws.sendClose(WebSocket.NORMAL_CLOSURE, "server-disconnect"); } catch (Exception ignored) {}
                    scheduleReconnect(gen);
                }
                return;
            }

            if ("CALLBACK".equalsIgnoreCase(type) && BOT_TOPIC.equals(topic)) {
                // 先立即回传 ACK 避免钉钉超时重发，业务异步处理
                String ack = buildAckFrame(messageId, "{\"status\":\"SUCCESS\",\"message\":\"success\"}");
                ws.sendText(ack, true);
                lastMessageAt = LocalDateTime.now().format(TS_FMT);
                workerPool.execute(() -> processBotCallbackAsync(dataStr));
                return;
            }

            // 其余未知帧也礼貌回传 200 ACK
            if (StringUtils.hasText(messageId)) {
                ws.sendText(buildAckFrame(messageId, "{\"status\":\"SUCCESS\",\"message\":\"ignored\"}"), true);
            }
        } catch (Exception e) {
            log.warn("Failed to parse DingTalk Stream frame: {}", e.getMessage());
        }
    }

    String buildAckFrame(String messageId, String dataJsonString) {
        try {
            Map<String, Object> ack = new LinkedHashMap<>();
            ack.put("code", 200);
            Map<String, Object> hdr = new LinkedHashMap<>();
            hdr.put("contentType", "application/json");
            hdr.put("messageId", safe(messageId));
            ack.put("headers", hdr);
            ack.put("message", "OK");
            ack.put("data", dataJsonString == null ? "{}" : dataJsonString);
            return objectMapper.writeValueAsString(ack);
        } catch (Exception e) {
            return "{\"code\":200,\"headers\":{\"contentType\":\"application/json\",\"messageId\":\"" + safe(messageId) + "\"},\"message\":\"OK\",\"data\":\"{}\"}";
        }
    }

    // ------------------------------------------------------------------ 机器人消息解析与处理

    private void processBotCallbackAsync(String dataJson) {
        try {
            EngDingtalkInvoiceConfig cfg = configService.getConfig();
            if (!isStreamReady(cfg)) return;

            ParsedBotMessage msg = parseBotMessage(dataJson, objectMapper);
            if (msg == null) return;

            if (!isConversationAllowed(cfg.getAllowedConversationIds(), msg.conversationId())) {
                log.info("Ignoring DingTalk message from non-whitelisted conversationId={}", msg.conversationId());
                return;
            }

            // 情况 1：包含发票文件或图片（file / picture / richText）
            if (!msg.attachments().isEmpty()) {
                String robotCode = firstNonBlank(msg.robotCode(), cfg.getRobotCode(), cfg.getAppKey());
                for (int i = 0; i < msg.attachments().size(); i++) {
                    AttachmentRef att = msg.attachments().get(i);
                    String itemMsgId = msg.msgId() + "#" + i;
                    try {
                        byte[] bytes = downloadMessageFile(cfg.getAppKey().trim(), cfg.getAppSecret().trim(), att.downloadCode(), robotCode);
                        ProcessOutcome outcome = inboxService.processIncomingInvoice(new IncomingInvoiceRequest(
                                itemMsgId,
                                msg.conversationId(),
                                firstNonBlank(msg.conversationTitle(), "1".equals(msg.conversationType()) ? "机器人单聊" : "钉钉群聊"),
                                msg.senderNick(),
                                msg.senderStaffId(),
                                msg.sessionWebhook(),
                                "DINGTALK_STREAM",
                                att.fileName(),
                                null,
                                bytes,
                                msg.textHint()
                        ));
                        if (!outcome.duplicateSkipped()) {
                            replyViaSessionWebhook(msg.sessionWebhook(), outcome.replyTitle(), outcome.replyMarkdown(),
                                    "2".equals(msg.conversationType()) ? msg.senderStaffId() : null);
                        }
                    } catch (Exception ex) {
                        log.warn("Failed to process DingTalk invoice attachment {}: {}", att.fileName(), ex.getMessage());
                        replyViaSessionWebhook(msg.sessionWebhook(), "发票处理失败",
                                "### ❌ 发票下载或识别失败\n\n- **文件**：" + safe(att.fileName())
                                        + "\n- **原因**：" + safe(ex.getMessage())
                                        + "\n\n> 请确认应用已开通「企业内机器人发送消息/下载文件」权限，或将 PDF/OFD 发票私聊发给机器人重试。",
                                "2".equals(msg.conversationType()) ? msg.senderStaffId() : null);
                    }
                }
                return;
            }

            // 情况 2：纯文本消息 -> 检查是否为多账期重单的数字选择（1/2/3）或帮助指令
            if (StringUtils.hasText(msg.textHint())) {
                ReplyOutcome reply = inboxService.handleDisambiguationReply(
                        msg.conversationId(), msg.senderStaffId(), msg.senderNick(), msg.textHint());
                if (reply.handled()) {
                    replyViaSessionWebhook(msg.sessionWebhook(), reply.replyTitle(), reply.replyMarkdown(),
                            "2".equals(msg.conversationType()) ? msg.senderStaffId() : null);
                    return;
                }
                String cleanText = msg.textHint().replaceAll("@\\S+", " ").trim();
                if ("帮助".equals(cleanText) || "help".equalsIgnoreCase(cleanText) || "使用说明".equals(cleanText)) {
                    String helpMd = "### 📄 园区自动收票机器人使用说明\n\n"
                            + "1. **直接发发票即可自动归档**：在群里 `@机器人` 发送发票图片/富文本，或**直接私聊机器人发送 PDF / OFD / 图片发票**；\n"
                            + "2. **无需手写账期**：系统自动从全账期「未开票单据池」核对购买方、销售方与价税合计，唯一命中直接归档并标为「已开票」；\n"
                            + "3. **多月同金额消歧**：若同一租户多个月金额相同均未开票，可在发送时顺带写上月份（如 `2026-12`），或在机器人列出候选后直接回复序号 `1` / `2`。\n";
                    replyViaSessionWebhook(msg.sessionWebhook(), "收票机器人使用说明", helpMd,
                            "2".equals(msg.conversationType()) ? msg.senderStaffId() : null);
                }
            }
        } catch (Exception e) {
            log.warn("Error handling DingTalk bot callback: {}", e.getMessage());
        }
    }

    /** 解析钉钉机器人回调 JSON（兼容 file / picture / richText / text 及新旧字段位置） */
    public static ParsedBotMessage parseBotMessage(String dataJson, ObjectMapper mapper) {
        if (!StringUtils.hasText(dataJson)) return null;
        try {
            JsonNode root = mapper.readTree(dataJson);
            String msgId = root.path("msgId").asText("");
            String msgType = root.path("msgtype").asText("");
            String convId = root.path("conversationId").asText("");
            String convType = root.path("conversationType").asText("2");
            String convTitle = root.path("conversationTitle").asText("");
            String senderNick = root.path("senderNick").asText("");
            String senderStaffId = root.path("senderStaffId").asText("");
            String robotCode = root.path("robotCode").asText("");
            String sessionWebhook = root.path("sessionWebhook").asText("");

            StringBuilder hint = new StringBuilder();
            List<AttachmentRef> attachments = new ArrayList<>();

            if ("text".equalsIgnoreCase(msgType)) {
                String t = root.path("text").path("content").asText("").trim();
                if (StringUtils.hasText(t)) hint.append(t);
            } else if ("file".equalsIgnoreCase(msgType)) {
                JsonNode node = root.has("content") && root.path("content").isObject() ? root.path("content") : root.path("file");
                String dc = firstNonBlank(node.path("downloadCode").asText(""), root.path("file").path("downloadCode").asText(""));
                String fn = firstNonBlank(node.path("fileName").asText(""), root.path("file").path("fileName").asText(""), "dingtalk_invoice.pdf");
                if (StringUtils.hasText(dc)) {
                    attachments.add(new AttachmentRef(dc, fn, "file"));
                }
            } else if ("picture".equalsIgnoreCase(msgType)) {
                JsonNode node = root.has("content") && root.path("content").isObject() ? root.path("content") : root;
                String dc = firstNonBlank(
                        node.path("downloadCode").asText(""),
                        node.path("pictureDownloadCode").asText(""),
                        root.path("downloadCode").asText(""));
                if (StringUtils.hasText(dc)) {
                    attachments.add(new AttachmentRef(dc, "dingtalk_invoice.jpg", "picture"));
                }
            } else if ("richText".equalsIgnoreCase(msgType)) {
                JsonNode arr = root.path("content").path("richText");
                if (arr.isArray()) {
                    int idx = 1;
                    for (JsonNode item : arr) {
                        String t = item.path("text").asText("").trim();
                        if (StringUtils.hasText(t)) {
                            if (hint.length() > 0) hint.append(' ');
                            hint.append(t);
                        }
                        String dc = firstNonBlank(
                                item.path("downloadCode").asText(""),
                                item.path("pictureDownloadCode").asText(""));
                        if (StringUtils.hasText(dc)) {
                            String kind = item.path("type").asText("picture");
                            String fn = firstNonBlank(item.path("fileName").asText(""),
                                    "file".equalsIgnoreCase(kind) ? ("dingtalk_invoice_" + idx + ".pdf") : ("dingtalk_invoice_" + idx + ".jpg"));
                            attachments.add(new AttachmentRef(dc, fn, kind));
                            idx++;
                        }
                    }
                }
            }
            return new ParsedBotMessage(msgId, msgType, convId, convType, convTitle,
                    senderNick, senderStaffId, robotCode, sessionWebhook, hint.toString().trim(), attachments);
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ 钉钉 OpenAPI 调用

    private Map<String, String> openStreamGateway(String appKey, String appSecret) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("clientId", appKey);
            payload.put("clientSecret", appSecret);
            payload.put("subscriptions", List.of(Map.of("type", "CALLBACK", "topic", BOT_TOPIC)));
            payload.put("ua", "zhyq-park-dingtalk-stream/1.0");
            payload.put("localIp", "127.0.0.1");

            String body = objectMapper.writeValueAsString(payload);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(GATEWAY_OPEN_URL))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new BizException("申请钉钉 Stream 连接失败(HTTP " + resp.statusCode() + "): " + truncate(resp.body(), 200));
            }
            JsonNode j = objectMapper.readTree(resp.body());
            String endpoint = j.path("endpoint").asText("");
            String ticket = j.path("ticket").asText("");
            if (!StringUtils.hasText(endpoint) || !StringUtils.hasText(ticket)) {
                throw new BizException("钉钉 Stream 返回缺少 endpoint/ticket: " + truncate(resp.body(), 200));
            }
            return Map.of("endpoint", endpoint, "ticket", ticket);
        } catch (BizException be) {
            throw be;
        } catch (Exception e) {
            throw new BizException("连接钉钉 Stream 网关失败: " + e.getMessage());
        }
    }

    private synchronized String getAccessToken(String appKey, String appSecret) {
        long now = System.currentTimeMillis();
        if (appKey.equals(cachedTokenAppKey) && StringUtils.hasText(cachedAccessToken) && now < cachedTokenExpireAtMs - 120_000L) {
            return cachedAccessToken;
        }
        String token = requestAccessToken(appKey, appSecret);
        cachedTokenAppKey = appKey;
        cachedAccessToken = token;
        cachedTokenExpireAtMs = now + 7000_000L;
        return token;
    }

    private String requestAccessToken(String appKey, String appSecret) {
        try {
            String body = objectMapper.writeValueAsString(Map.of("appKey", appKey, "appSecret", appSecret));
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(ACCESS_TOKEN_URL))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new BizException("获取钉钉 AccessToken 失败(HTTP " + resp.statusCode() + "): " + truncate(resp.body(), 200));
            }
            JsonNode j = objectMapper.readTree(resp.body());
            String token = j.path("accessToken").asText("");
            if (!StringUtils.hasText(token)) {
                throw new BizException("钉钉未返回 accessToken: " + truncate(resp.body(), 200));
            }
            return token;
        } catch (BizException be) {
            throw be;
        } catch (Exception e) {
            throw new BizException("调用钉钉 OAuth2 接口失败: " + e.getMessage());
        }
    }

    private byte[] downloadMessageFile(String appKey, String appSecret, String downloadCode, String robotCode) {
        try {
            String token = getAccessToken(appKey, appSecret);
            String body = objectMapper.writeValueAsString(Map.of(
                    "downloadCode", downloadCode,
                    "robotCode", robotCode
            ));
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(FILE_DOWNLOAD_URL))
                    .timeout(Duration.ofSeconds(12))
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .header("x-acs-dingtalk-access-token", token)
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new BizException("换取钉钉文件下载地址失败(HTTP " + resp.statusCode() + "): " + truncate(resp.body(), 200));
            }
            String downloadUrl = objectMapper.readTree(resp.body()).path("downloadUrl").asText("");
            if (!StringUtils.hasText(downloadUrl)) {
                throw new BizException("钉钉未返回文件 downloadUrl");
            }
            HttpRequest getFile = HttpRequest.newBuilder()
                    .uri(URI.create(downloadUrl))
                    .timeout(Duration.ofSeconds(25))
                    .GET()
                    .build();
            HttpResponse<byte[]> fileResp = httpClient.send(getFile, HttpResponse.BodyHandlers.ofByteArray());
            if (fileResp.statusCode() < 200 || fileResp.statusCode() >= 300 || fileResp.body() == null || fileResp.body().length == 0) {
                throw new BizException("下载钉钉发票文件失败(HTTP " + fileResp.statusCode() + ")");
            }
            return fileResp.body();
        } catch (BizException be) {
            throw be;
        } catch (Exception e) {
            throw new BizException("下载钉钉文件异常: " + e.getMessage());
        }
    }

    private void replyViaSessionWebhook(String sessionWebhook, String title, String markdown, String atUserId) {
        if (!StringUtils.hasText(sessionWebhook)) return;
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("msgtype", "markdown");
            body.put("markdown", Map.of("title", safe(title), "text", safe(markdown)));
            if (StringUtils.hasText(atUserId)) {
                body.put("at", Map.of("atUserIds", List.of(atUserId), "isAtAll", false));
            }
            String json = objectMapper.writeValueAsString(body);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(sessionWebhook.trim()))
                    .timeout(Duration.ofSeconds(8))
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                    .build();
            httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (Exception e) {
            log.warn("Failed to reply via DingTalk sessionWebhook: {}", e.getMessage());
        }
    }

    // ------------------------------------------------------------------ Helpers

    private static boolean isStreamReady(EngDingtalkInvoiceConfig cfg) {
        return cfg != null
                && Integer.valueOf(1).equals(cfg.getStreamEnabled())
                && StringUtils.hasText(cfg.getAppKey())
                && StringUtils.hasText(cfg.getAppSecret());
    }

    static boolean isConversationAllowed(String allowedCsv, String conversationId) {
        if (!StringUtils.hasText(allowedCsv)) return true;
        if (!StringUtils.hasText(conversationId)) return false;
        for (String part : allowedCsv.split("[,，;；\\s]+")) {
            if (conversationId.trim().equals(part.trim())) {
                return true;
            }
        }
        return false;
    }

    private static String firstNonBlank(String... arr) {
        for (String s : arr) {
            if (StringUtils.hasText(s)) return s.trim();
        }
        return "";
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
