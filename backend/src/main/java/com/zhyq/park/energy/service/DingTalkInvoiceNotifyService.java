package com.zhyq.park.energy.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.energy.entity.EngDingtalkInvoiceConfig;
import com.zhyq.park.energy.entity.LeaseContract;
import com.zhyq.park.energy.mapper.EngDingtalkInvoiceConfigMapper;
import com.zhyq.park.energy.mapper.LeaseContractMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 缴费汇总 -> 钉钉自动开票通知服务：
 * 1. 配置钉钉群机器人 Webhook、可选加签 Secret、@ 开票同事手机号；
 * 2. 除租金(RENT)外，水电及垃圾费、物业管理费等缴费通知单导入回执后自动发送开票通知；
 * 3. 自动关联查询合同基础台账(eng_lease_contract)中该租户的开票信息并附带在钉钉通知中。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DingTalkInvoiceNotifyService {

    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final String DEFAULT_TITLE_PREFIX = "【园区缴费回执·开票通知】";

    private final EngDingtalkInvoiceConfigMapper configMapper;
    private final LeaseContractMapper leaseContractMapper;
    private final ObjectMapper objectMapper;

    @Autowired(required = false)
    private PublicInvoiceUploadTokenService uploadTokenService;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    public EngDingtalkInvoiceConfig getConfig() {
        List<EngDingtalkInvoiceConfig> rows = configMapper.selectList(
                new LambdaQueryWrapper<EngDingtalkInvoiceConfig>().orderByAsc(EngDingtalkInvoiceConfig::getId));
        if (!rows.isEmpty()) {
            EngDingtalkInvoiceConfig cfg = rows.get(0);
            if (!StringUtils.hasText(cfg.getTitlePrefix())) {
                cfg.setTitlePrefix(DEFAULT_TITLE_PREFIX);
            }
            return cfg;
        }
        EngDingtalkInvoiceConfig def = new EngDingtalkInvoiceConfig();
        def.setEnabled(0);
        def.setWebhookUrl("");
        def.setSecret("");
        def.setAtMobiles("");
        def.setAtAll(0);
        def.setTitlePrefix(DEFAULT_TITLE_PREFIX);
        def.setRemark("");
        def.setStreamEnabled(0);
        def.setAppKey("");
        def.setAppSecret("");
        def.setRobotCode("");
        def.setAllowedConversationIds("");
        return def;
    }

    @Transactional(rollbackFor = Exception.class)
    public EngDingtalkInvoiceConfig saveConfig(EngDingtalkInvoiceConfig req) {
        if (req == null) {
            throw new BizException("配置数据不能为空");
        }
        int enabled = Integer.valueOf(1).equals(req.getEnabled()) ? 1 : 0;
        String webhook = req.getWebhookUrl() == null ? "" : req.getWebhookUrl().trim();
        if (enabled == 1) {
            if (!StringUtils.hasText(webhook)
                    || (!webhook.startsWith("https://") && !webhook.startsWith("http://"))) {
                throw new BizException("启用钉钉开票通知时，请填写正确的钉钉机器人 Webhook 地址（以 https:// 开头）");
            }
        }
        List<EngDingtalkInvoiceConfig> existing = configMapper.selectList(
                new LambdaQueryWrapper<EngDingtalkInvoiceConfig>().orderByAsc(EngDingtalkInvoiceConfig::getId));
        EngDingtalkInvoiceConfig target = existing.isEmpty() ? new EngDingtalkInvoiceConfig() : existing.get(0);
        target.setEnabled(enabled);
        target.setWebhookUrl(webhook);
        target.setSecret(req.getSecret() == null ? "" : req.getSecret().trim());
        target.setAtMobiles(normalizeMobilesText(req.getAtMobiles()));
        target.setAtAll(Integer.valueOf(1).equals(req.getAtAll()) ? 1 : 0);
        target.setTitlePrefix(StringUtils.hasText(req.getTitlePrefix()) ? req.getTitlePrefix().trim() : DEFAULT_TITLE_PREFIX);
        target.setRemark(req.getRemark() == null ? "" : req.getRemark().trim());

        // 方案A：Stream 自动收票机器人字段（仅在请求显式传入或新增时更新，避免旧调用误清空）
        if (req.getStreamEnabled() != null || target.getId() == null) {
            int se = Integer.valueOf(1).equals(req.getStreamEnabled()) ? 1 : 0;
            String ak = req.getAppKey() != null ? req.getAppKey().trim() : safe(target.getAppKey());
            String as = req.getAppSecret() != null ? req.getAppSecret().trim() : safe(target.getAppSecret());
            if (se == 1 && (!StringUtils.hasText(ak) || !StringUtils.hasText(as))) {
                throw new BizException("启用钉钉自动收票机器人（Stream 模式）时，请填写企业内部应用的 AppKey (ClientId) 和 AppSecret (ClientSecret)");
            }
            target.setStreamEnabled(se);
            target.setAppKey(ak);
            target.setAppSecret(as);
            if (req.getRobotCode() != null || target.getId() == null) {
                target.setRobotCode(req.getRobotCode() == null ? "" : req.getRobotCode().trim());
            }
            if (req.getAllowedConversationIds() != null || target.getId() == null) {
                target.setAllowedConversationIds(normalizeMobilesText(req.getAllowedConversationIds()));
            }
        }

        if (target.getId() == null) {
            configMapper.insert(target);
        } else {
            configMapper.updateById(target);
        }
        return getConfig();
    }

    /** 发送测试通知（校验 Webhook 与加签是否正确，失败直接返回明确原因） */
    public Map<String, Object> sendTest(EngDingtalkInvoiceConfig overrideReq) {
        EngDingtalkInvoiceConfig cfg = overrideReq != null && StringUtils.hasText(overrideReq.getWebhookUrl())
                ? mergeTempConfig(getConfig(), overrideReq)
                : getConfig();
        if (!StringUtils.hasText(cfg.getWebhookUrl())) {
            throw new BizException("请先填写钉钉群机器人 Webhook 地址后再测试");
        }
        List<String> mobiles = parseMobiles(cfg.getAtMobiles());
        boolean atAll = Integer.valueOf(1).equals(cfg.getAtAll());
        String prefix = StringUtils.hasText(cfg.getTitlePrefix()) ? cfg.getTitlePrefix().trim() : DEFAULT_TITLE_PREFIX;
        String title = prefix + " 连通性测试";
        StringBuilder md = new StringBuilder();
        md.append("### ").append(title).append("\n\n");
        md.append("- **测试时间**：").append(LocalDateTime.now().format(TS_FMT)).append("\n");
        md.append("- **触发规则**：除**租金**外，水电及垃圾费、物业管理费通知单导入回执后自动推送开票通知\n");
        md.append("- **通知内容**：自动附带费用明细与合同基础台账中已维护的租户开票信息\n");
        md.append("- **一键传发票**：每条真实通知卡片底部自动附带「📤 点此传发票」按钮，财务免登录点一下即可直接选 PDF/OFD/图片回传归档\n");
        if (StringUtils.hasText(cfg.getRemark())) {
            md.append("- **配置备注**：").append(cfg.getRemark().trim()).append("\n");
        }
        appendAtMentions(md, mobiles, atAll);

        String resp = dispatchWebhook(cfg.getWebhookUrl(), cfg.getSecret(), title, md.toString(), mobiles, atAll);
        verifyDingTalkResponse(resp);
        return Map.of("ok", true, "message", "测试通知已发送至钉钉群，请在钉钉中查收");
    }

    public boolean notifyAfterReceipt(
            String feeCategory,
            String noticeNo,
            String period,
            String tenantName,
            String unitName,
            BigDecimal totalDue,
            BigDecimal receivedAmount) {
        return notifyAfterReceipt(feeCategory, noticeNo, period, tenantName, unitName, totalDue, receivedAmount, null, null);
    }

    /**
     * 缴费通知单导入回执后自动发送开票通知（严格跳过租金 RENT）。
     * 当传入 noticeMode + noticeId 时，自动使用钉钉 ActionCard 并在卡片底部附带「📤 点此传发票」免登录直达按钮。
     * 永不抛出异常影响主回执上传流程；成功发送返回 true，未配置/跳过/异常返回 false。
     */
    public boolean notifyAfterReceipt(
            String feeCategory,
            String noticeNo,
            String period,
            String tenantName,
            String unitName,
            BigDecimal totalDue,
            BigDecimal receivedAmount,
            String noticeMode,
            Long noticeId) {
        if (isRentCategory(feeCategory)) {
            return false;
        }
        try {
            EngDingtalkInvoiceConfig cfg = getConfig();
            if (!Integer.valueOf(1).equals(cfg.getEnabled()) || !StringUtils.hasText(cfg.getWebhookUrl())) {
                return false;
            }
            String categoryLabel = normalizeCategoryLabel(feeCategory);
            LeaseContract contract = findContractWithInvoiceInfo(tenantName);
            List<String> mobiles = parseMobiles(cfg.getAtMobiles());
            boolean atAll = Integer.valueOf(1).equals(cfg.getAtAll());
            String prefix = StringUtils.hasText(cfg.getTitlePrefix()) ? cfg.getTitlePrefix().trim() : DEFAULT_TITLE_PREFIX;
            String title = prefix + " " + safe(tenantName) + "（" + categoryLabel + "）";

            String uploadUrl = resolveUploadUrl(noticeMode, noticeId);
            String markdown = buildInvoiceMarkdown(
                    title, categoryLabel, noticeNo, period, tenantName, unitName,
                    totalDue, receivedAmount, contract, cfg.getRemark(), mobiles, atAll);

            if (StringUtils.hasText(uploadUrl)) {
                try {
                    String resp = dispatchActionCardWebhook(cfg.getWebhookUrl(), cfg.getSecret(), title, markdown,
                            "📤 点此传发票", uploadUrl, mobiles, atAll);
                    verifyDingTalkResponse(resp);
                } catch (Exception cardEx) {
                    log.warn("DingTalk actionCard failed for tenant={} noticeNo={}, falling back to markdown: {}",
                            tenantName, noticeNo, cardEx.getMessage());
                    String fallbackMd = markdown + "\n\n[📤 点此一键上传发票（免登录）](" + uploadUrl + ")\n";
                    String fbResp = dispatchWebhook(cfg.getWebhookUrl(), cfg.getSecret(), title, fallbackMd, mobiles, atAll);
                    verifyDingTalkResponse(fbResp);
                }
            } else {
                String resp = dispatchWebhook(cfg.getWebhookUrl(), cfg.getSecret(), title, markdown, mobiles, atAll);
                verifyDingTalkResponse(resp);
            }
            log.info("DingTalk invoice notification sent: tenant={}, category={}, noticeNo={}, hasUploadBtn={}",
                    tenantName, categoryLabel, noticeNo, StringUtils.hasText(uploadUrl));
            return true;
        } catch (Exception e) {
            log.warn("DingTalk invoice notification skipped/failed for tenant={} noticeNo={}: {}",
                    tenantName, noticeNo, e.getMessage());
            return false;
        }
    }

    /** 财务通过卡片按钮上传发票成功后，向钉钉群回推一条简洁的归档确认消息（永不抛出异常）。 */
    public void notifyInvoiceUploaded(
            String categoryLabel,
            String noticeNo,
            String period,
            String tenantName,
            String fileName,
            BigDecimal amount,
            String uploaderName) {
        try {
            EngDingtalkInvoiceConfig cfg = getConfig();
            if (!Integer.valueOf(1).equals(cfg.getEnabled()) || !StringUtils.hasText(cfg.getWebhookUrl())) {
                return;
            }
            String title = "✅ 发票已归档：" + safe(tenantName);
            StringBuilder md = new StringBuilder();
            md.append("### ✅ 发票已上传并自动归档\n\n");
            md.append("- **租户名称**：").append(safe(tenantName)).append("\n");
            if (StringUtils.hasText(period)) {
                md.append("- **所属账期**：").append(period.trim()).append("\n");
            }
            md.append("- **费用类型**：").append(normalizeCategoryLabel(categoryLabel)).append("\n");
            if (StringUtils.hasText(noticeNo)) {
                md.append("- **通知单号**：").append(noticeNo.trim()).append("\n");
            }
            if (amount != null) {
                md.append("- **金额**：¥").append(fmtMoney(amount)).append("\n");
            }
            if (StringUtils.hasText(fileName)) {
                md.append("- **归档文件**：").append(fileName.trim()).append("\n");
            }
            if (StringUtils.hasText(uploaderName)) {
                md.append("- **操作方式**：").append(uploaderName.trim()).append("\n");
            }
            md.append("- **系统状态**：已自动挂载至缴费汇总并标记为 **已开票**\n");
            String resp = dispatchWebhook(cfg.getWebhookUrl(), cfg.getSecret(), title, md.toString(), List.of(), false);
            verifyDingTalkResponse(resp);
        } catch (Exception e) {
            log.debug("DingTalk invoice-uploaded ack skipped: {}", e.getMessage());
        }
    }

    private String resolveUploadUrl(String noticeMode, Long noticeId) {
        if (uploadTokenService == null || noticeId == null || noticeId <= 0 || !StringUtils.hasText(noticeMode)) {
            return null;
        }
        try {
            return uploadTokenService.buildPublicUploadUrl(noticeMode, noticeId);
        } catch (Exception e) {
            log.warn("Build public invoice upload url failed for mode={} noticeId={}: {}", noticeMode, noticeId, e.getMessage());
            return null;
        }
    }

    public static boolean isRentCategory(String feeCategory) {
        if (!StringUtils.hasText(feeCategory)) return false;
        String trimmed = feeCategory.trim();
        return "RENT".equalsIgnoreCase(trimmed)
                || "租金".equals(trimmed)
                || "租金保证金".equals(trimmed);
    }

    public static String normalizeCategoryLabel(String feeCategory) {
        if (!StringUtils.hasText(feeCategory)) return "水电及垃圾费";
        String trimmed = feeCategory.trim();
        if ("PROPERTY".equalsIgnoreCase(trimmed)) return "物业管理费";
        if ("UTILITY".equalsIgnoreCase(trimmed)) return "水电及垃圾费";
        return trimmed;
    }

    String buildSignedUrl(String webhookUrl, String secret, long timestampMs) {
        if (!StringUtils.hasText(secret)) {
            return webhookUrl.trim();
        }
        try {
            String stringToSign = timestampMs + "\n" + secret.trim();
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.trim().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] signData = mac.doFinal(stringToSign.getBytes(StandardCharsets.UTF_8));
            String sign = URLEncoder.encode(Base64.getEncoder().encodeToString(signData), StandardCharsets.UTF_8);
            String sep = webhookUrl.contains("?") ? "&" : "?";
            return webhookUrl.trim() + sep + "timestamp=" + timestampMs + "&sign=" + sign;
        } catch (Exception e) {
            throw new BizException("生成钉钉机器人加签失败: " + e.getMessage());
        }
    }

    protected String sendHttpPost(String targetUrl, String jsonBody) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(targetUrl))
                .timeout(Duration.ofSeconds(8))
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new BizException("钉钉接口 HTTP " + resp.statusCode() + ": " + resp.body());
        }
        return resp.body();
    }

    private String dispatchWebhook(String webhookUrl, String secret, String title, String markdownText,
                                   List<String> atMobiles, boolean atAll) {
        try {
            String signedUrl = buildSignedUrl(webhookUrl, secret, System.currentTimeMillis());
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("msgtype", "markdown");
            body.put("markdown", Map.of("title", title, "text", markdownText));
            Map<String, Object> at = new LinkedHashMap<>();
            at.put("atMobiles", atMobiles);
            at.put("isAtAll", atAll);
            body.put("at", at);
            String json = objectMapper.writeValueAsString(body);
            return sendHttpPost(signedUrl, json);
        } catch (BizException be) {
            throw be;
        } catch (Exception e) {
            throw new BizException("推送钉钉消息失败: " + e.getMessage());
        }
    }

    private String dispatchActionCardWebhook(String webhookUrl, String secret, String title, String markdownText,
                                             String singleTitle, String singleUrl,
                                             List<String> atMobiles, boolean atAll) {
        try {
            String signedUrl = buildSignedUrl(webhookUrl, secret, System.currentTimeMillis());
            Map<String, Object> card = new LinkedHashMap<>();
            card.put("title", title);
            card.put("text", markdownText);
            card.put("btnOrientation", "0");
            card.put("singleTitle", singleTitle);
            card.put("singleURL", singleUrl);

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("msgtype", "actionCard");
            body.put("actionCard", card);
            Map<String, Object> at = new LinkedHashMap<>();
            at.put("atMobiles", atMobiles);
            at.put("isAtAll", atAll);
            body.put("at", at);
            String json = objectMapper.writeValueAsString(body);
            return sendHttpPost(signedUrl, json);
        } catch (BizException be) {
            throw be;
        } catch (Exception e) {
            throw new BizException("推送钉钉卡片消息失败: " + e.getMessage());
        }
    }

    private void verifyDingTalkResponse(String respBody) {
        if (!StringUtils.hasText(respBody)) return;
        try {
            JsonNode root = objectMapper.readTree(respBody);
            int code = root.path("errcode").asInt(0);
            if (code != 0) {
                String msg = root.path("errmsg").asText("未知错误");
                throw new BizException("钉钉返回错误(" + code + "): " + msg);
            }
        } catch (BizException be) {
            throw be;
        } catch (Exception ignored) {
        }
    }

    private LeaseContract findContractWithInvoiceInfo(String tenantName) {
        if (!StringUtils.hasText(tenantName)) return null;
        List<LeaseContract> list = leaseContractMapper.selectList(
                new LambdaQueryWrapper<LeaseContract>()
                        .eq(LeaseContract::getTenantName, tenantName.trim())
                        .orderByDesc(LeaseContract::getStatus)
                        .orderByDesc(LeaseContract::getId));
        if (list.isEmpty()) return null;
        return list.stream()
                .filter(c -> StringUtils.hasText(c.getInvoiceTitle()) || StringUtils.hasText(c.getInvoiceTaxNo()))
                .findFirst()
                .orElse(list.get(0));
    }

    private String buildInvoiceMarkdown(
            String title,
            String categoryLabel,
            String noticeNo,
            String period,
            String tenantName,
            String unitName,
            BigDecimal totalDue,
            BigDecimal receivedAmount,
            LeaseContract contract,
            String configRemark,
            List<String> atMobiles,
            boolean atAll) {
        StringBuilder md = new StringBuilder();
        md.append("### ").append(title).append("\n\n");
        md.append("租户已导入缴费回执，请安排开具发票：\n\n");
        md.append("- **费用类型**：").append(categoryLabel).append("\n");
        md.append("- **租户名称**：").append(safe(tenantName)).append("\n");
        if (StringUtils.hasText(unitName)) {
            md.append("- **单元/厂房**：").append(unitName.trim()).append("\n");
        }
        if (StringUtils.hasText(period)) {
            md.append("- **所属账期**：").append(period.trim()).append("\n");
        }
        if (StringUtils.hasText(noticeNo)) {
            md.append("- **通知单号**：").append(noticeNo.trim()).append("\n");
        }
        if (totalDue != null) {
            md.append("- **应收金额**：¥").append(fmtMoney(totalDue)).append("\n");
        }
        if (receivedAmount != null) {
            md.append("- **回执实收**：**¥").append(fmtMoney(receivedAmount)).append("**\n");
        }
        md.append("- **回执导入时间**：").append(LocalDateTime.now().format(TS_FMT)).append("\n\n");

        md.append("#### 合同开票信息\n");
        if (contract != null && hasAnyInvoiceInfo(contract)) {
            appendIfText(md, "开票抬头", contract.getInvoiceTitle());
            appendIfText(md, "纳税人识别号", contract.getInvoiceTaxNo());
            appendIfText(md, "纳税人类型", contract.getInvoiceTaxpayerType());
            appendIfText(md, "发票类型", contract.getInvoiceType());
            appendIfText(md, "开户银行", contract.getInvoiceBankName());
            appendIfText(md, "银行账号", contract.getInvoiceBankAccount());
            appendIfText(md, "注册地址", contract.getInvoiceAddress());
            appendIfText(md, "注册电话", contract.getInvoicePhone());
            appendIfText(md, "收票邮箱/手机", contract.getInvoiceEmail());
        } else {
            md.append("> 合同基础台账暂未维护该租户的开票信息，请在「合同基础台账 → 编辑」中补充。\n");
        }

        if (StringUtils.hasText(configRemark)) {
            md.append("\n- **备注**：").append(configRemark.trim()).append("\n");
        }
        appendAtMentions(md, atMobiles, atAll);
        return md.toString();
    }

    private boolean hasAnyInvoiceInfo(LeaseContract c) {
        return StringUtils.hasText(c.getInvoiceTitle())
                || StringUtils.hasText(c.getInvoiceTaxNo())
                || StringUtils.hasText(c.getInvoiceType())
                || StringUtils.hasText(c.getInvoiceTaxpayerType())
                || StringUtils.hasText(c.getInvoiceBankName())
                || StringUtils.hasText(c.getInvoiceBankAccount())
                || StringUtils.hasText(c.getInvoiceAddress())
                || StringUtils.hasText(c.getInvoicePhone())
                || StringUtils.hasText(c.getInvoiceEmail());
    }

    private void appendIfText(StringBuilder md, String label, String val) {
        if (StringUtils.hasText(val)) {
            md.append("- **").append(label).append("**：").append(val.trim()).append("\n");
        }
    }

    private void appendAtMentions(StringBuilder md, List<String> mobiles, boolean atAll) {
        if (!mobiles.isEmpty()) {
            md.append("\n");
            for (String m : mobiles) {
                md.append("@").append(m).append(" ");
            }
            md.append("\n");
        } else if (atAll) {
            md.append("\n@所有人\n");
        }
    }

    private EngDingtalkInvoiceConfig mergeTempConfig(EngDingtalkInvoiceConfig base, EngDingtalkInvoiceConfig overrideReq) {
        EngDingtalkInvoiceConfig c = new EngDingtalkInvoiceConfig();
        c.setEnabled(overrideReq.getEnabled() != null ? overrideReq.getEnabled() : base.getEnabled());
        c.setWebhookUrl(StringUtils.hasText(overrideReq.getWebhookUrl()) ? overrideReq.getWebhookUrl().trim() : base.getWebhookUrl());
        c.setSecret(overrideReq.getSecret() != null ? overrideReq.getSecret().trim() : base.getSecret());
        c.setAtMobiles(overrideReq.getAtMobiles() != null ? normalizeMobilesText(overrideReq.getAtMobiles()) : base.getAtMobiles());
        c.setAtAll(overrideReq.getAtAll() != null ? overrideReq.getAtAll() : base.getAtAll());
        c.setTitlePrefix(StringUtils.hasText(overrideReq.getTitlePrefix()) ? overrideReq.getTitlePrefix().trim() : base.getTitlePrefix());
        c.setRemark(overrideReq.getRemark() != null ? overrideReq.getRemark().trim() : base.getRemark());
        return c;
    }

    private String normalizeMobilesText(String raw) {
        return String.join(",", parseMobiles(raw));
    }

    private List<String> parseMobiles(String raw) {
        if (!StringUtils.hasText(raw)) return List.of();
        return Arrays.stream(raw.split("[,，;；\\s]+"))
                .map(String::trim)
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
    }

    private String fmtMoney(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private String safe(String s) {
        return s == null ? "" : s.trim();
    }
}
