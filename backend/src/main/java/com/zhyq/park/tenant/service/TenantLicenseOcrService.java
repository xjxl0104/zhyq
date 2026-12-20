package com.zhyq.park.tenant.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.energy.service.RapidOcrEngine;
import com.zhyq.park.file.entity.SysFile;
import com.zhyq.park.file.mapper.SysFileMapper;
import com.zhyq.park.file.service.FileStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 租客营业执照上传与智能 OCR 识别服务：
 * - 支持图片（JPG/PNG/WEBP/BMP）与 PDF 营业执照拖拽上传；
 * - 优先使用内置 RapidOCR（含 90°/270°/180° 自动旋转重试）与 PDF 文本/渲染提取；
 * - 若系统已配置 DeepSeek 文本模型则进行结构化增强，否则使用高精度中文营业执照正则引擎直接提取：
 *   企业全称、统一社会信用代码、法定代表人、注册地址、成立日期、推测行业。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TenantLicenseOcrService {

    private static final Pattern CREDIT_CODE_STRICT = Pattern.compile(
            "(?<![0-9A-Za-z])(9[1239][0-9A-HJ-NPQRTUWXY]{16}|[1-9A-GY][1239]\\d{6}[0-9A-HJ-NPQRTUWXY]{10})(?![0-9A-Za-z])"
    );
    private static final Pattern DATE_CN = Pattern.compile(
            "(20\\d{2}|19\\d{2})\\s*[年./-]\\s*(1[0-2]|0?[1-9])\\s*[月./-]\\s*(3[01]|[12]\\d|0?[1-9])\\s*日?"
    );

    private final FileStorageService storageService;
    private final SysFileMapper sysFileMapper;
    private final ObjectMapper objectMapper;

    @Autowired(required = false)
    private RapidOcrEngine rapidOcr;

    @Value("${zhyq.ai.text-api-url:${ZHYQ_QUOTE_AI_URL:}}")
    private String deepseekApiUrl;
    @Value("${zhyq.ai.text-api-key:${ZHYQ_QUOTE_AI_KEY:}}")
    private String deepseekApiKey;
    @Value("${zhyq.ai.text-model:${ZHYQ_QUOTE_AI_MODEL:deepseek-flash}}")
    private String deepseekModel;

    public record LicenseFields(
            String name,
            String creditCode,
            String legalPerson,
            String regAddress,
            String establishDate,
            String industry
    ) {}

    public Map<String, Object> uploadAndRecognize(MultipartFile file, Long tenantId) {
        if (file == null || file.isEmpty()) {
            throw new BizException("请上传营业执照图片或 PDF 文件");
        }
        String ext = FileStorageService.extOf(file.getOriginalFilename());
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (Exception e) {
            throw new BizException("读取营业执照文件失败: " + e.getMessage());
        }

        // 1. 先保存为租客附件
        FileStorageService.StoredResult stored = storageService.store(file);
        SysFile sf = new SysFile();
        sf.setBizType("tenant");
        sf.setBizId(tenantId);
        sf.setOriginalName(stored.originalName());
        sf.setStorePath(stored.storePath());
        sf.setUrl(stored.url());
        sf.setFileSize(stored.size());
        sf.setContentType(stored.contentType());
        sf.setExt(stored.ext());
        sysFileMapper.insert(sf);

        // 2. 提取文字（支持 PDF 与图片及旋转重试）
        String rawText = extractText(bytes, ext);
        LicenseFields parsed = parseLicenseText(rawText);

        // 3. 若配置了 DeepSeek 且部分关键字段未提取全，用大模型做结构化补全
        if (StringUtils.hasText(rawText) && needsLlmBoost(parsed)) {
            LicenseFields aiFields = tryDeepSeekExtract(rawText);
            if (aiFields != null) {
                parsed = mergeFields(parsed, aiFields);
            }
        }

        boolean recognized = StringUtils.hasText(parsed.name())
                || StringUtils.hasText(parsed.creditCode())
                || StringUtils.hasText(parsed.legalPerson())
                || StringUtils.hasText(parsed.regAddress());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("file", sf);
        out.put("recognized", recognized);
        out.put("fields", parsed);
        out.put("message", recognized ? "营业执照已上传并自动识别填入" : "营业执照已上传，未能自动识别全部字段，请手动核对补充");
        return out;
    }

    private String extractText(byte[] bytes, String ext) {
        if (bytes == null || bytes.length == 0) return "";
        if ("pdf".equalsIgnoreCase(ext)) {
            return extractPdfText(bytes);
        }
        if (rapidOcr == null) return "";
        RapidOcrEngine.OcrOutput out0 = rapidOcr.recognizeDetailed(bytes, ext);
        String best = out0.text() == null ? "" : out0.text();
        if (looksLikeLicense(best)) {
            return best;
        }
        // 旋转重试（兼容手机横拍/竖拍/倒拍）
        try {
            BufferedImage src = ImageIO.read(new ByteArrayInputStream(bytes));
            if (src != null) {
                for (int deg : new int[]{90, 270, 180}) {
                    byte[] rotated = rotateToPngBytes(src, deg);
                    RapidOcrEngine.OcrOutput outR = rapidOcr.recognizeDetailed(rotated, "png");
                    String txt = outR.text() == null ? "" : outR.text();
                    if (looksLikeLicense(txt)) {
                        return txt;
                    }
                    if (txt.length() > best.length()) {
                        best = txt;
                    }
                }
            }
        } catch (Exception e) {
            log.debug("营业执照旋转识别重试失败: {}", e.getMessage());
        }
        return best;
    }

    private String extractPdfText(byte[] pdfBytes) {
        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setEndPage(Math.min(2, doc.getNumberOfPages()));
            String text = stripper.getText(doc);
            if (looksLikeLicense(text)) {
                return text;
            }
            if (rapidOcr != null && doc.getNumberOfPages() > 0) {
                PDFRenderer renderer = new PDFRenderer(doc);
                BufferedImage img = renderer.renderImageWithDPI(0, 180);
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                ImageIO.write(img, "png", baos);
                RapidOcrEngine.OcrOutput out = rapidOcr.recognizeDetailed(baos.toByteArray(), "png");
                return StringUtils.hasText(out.text()) ? out.text() : text;
            }
            return text == null ? "" : text;
        } catch (Exception e) {
            log.warn("解析PDF营业执照失败: {}", e.getMessage());
            return "";
        }
    }

    private static boolean looksLikeLicense(String text) {
        if (!StringUtils.hasText(text)) return false;
        return CREDIT_CODE_STRICT.matcher(text.toUpperCase(Locale.ROOT)).find()
                || (text.contains("营业执照") && (text.contains("名称") || text.contains("信用代码")));
    }

    /** 纯规则解析中国营业执照 OCR 文本（可离线独立工作且支持单测验证） */
    public static LicenseFields parseLicenseText(String raw) {
        if (!StringUtils.hasText(raw)) {
            return new LicenseFields("", "", "", "", "", "");
        }
        String normalized = raw.replace("\r\n", "\n").replace("\r", "\n");
        String[] rawLines = normalized.split("\n");
        List<String> lines = new ArrayList<>();
        for (String l : rawLines) {
            String t = l.trim();
            if (!t.isEmpty()) lines.add(t);
        }

        // 1. 统一社会信用代码（18位）
        String creditCode = extractCreditCode(normalized);

        // 2. 企业全称
        String name = extractLabeledValue(lines,
                List.of("企业名称", "名\\s*称"),
                List.of("类\\s*型", "住\\s*所", "法定代表人", "统一社会信用代码", "注册资本", "成立日期", "经营范围", "经\\s*营\\s*者", "组成形式"));
        if (!StringUtils.hasText(name)) {
            // 兜底：找含「有限公司 / 有限责任公司 / 合伙企业 / 工作室 / 商行」的行
            for (String line : lines) {
                if (line.contains("有限公司") || line.contains("有限责任公司") || line.contains("合伙企业")
                        || line.contains("股份公司") || line.contains("经营部")) {
                    String cand = line.replaceAll("^(?:企业)?名\\s*称[：:\\s]*", "").trim();
                    if (cand.length() >= 4 && cand.length() <= 60 && !cand.contains("市场监督管理局")) {
                        name = cand;
                        break;
                    }
                }
            }
        }
        name = cleanCompanyName(name);

        // 3. 法定代表人 / 经营者 / 执行事务合伙人
        String legalPerson = extractLabeledValue(lines,
                List.of("法定代表人", "法\\s*定\\s*代\\s*表\\s*人", "负\\s*责\\s*人", "经\\s*营\\s*者", "执行事务合伙人"),
                List.of("注册资本", "成立日期", "营业期限", "经营范围", "住\\s*所", "类\\s*型", "统一社会信用代码"));
        legalPerson = cleanLegalPerson(legalPerson);

        // 4. 注册地址 / 住所 / 经营场所
        String regAddress = extractLabeledValue(lines,
                List.of("住\\s*所", "经营场所", "主要经营场所", "营业场所", "注册地址"),
                List.of("法定代表人", "经\\s*营\\s*者", "注册资本", "成立日期", "营业期限", "经营范围", "登记机关", "国家企业信用"));
        regAddress = cleanAddress(regAddress);

        // 5. 成立日期
        String establishDate = extractEstablishDate(lines, normalized);

        // 6. 行业推断
        String industry = inferIndustry(name, normalized);

        return new LicenseFields(name, creditCode, legalPerson, regAddress, establishDate, industry);
    }

    private static String extractCreditCode(String text) {
        String compact = text.toUpperCase(Locale.ROOT).replaceAll("[\\s\\-]+", "");
        Matcher m = CREDIT_CODE_STRICT.matcher(compact);
        if (m.find()) {
            return m.group(1);
        }
        // 在“信用代码”标签附近做形近字符容错（O->0, I->1）
        Pattern near = Pattern.compile("信用代码[^0-9A-Za-z]{0,8}([0-9A-Za-z]{18})");
        Matcher nm = near.matcher(text.toUpperCase(Locale.ROOT));
        if (nm.find()) {
            return nm.group(1).replace('O', '0').replace('I', '1');
        }
        return "";
    }

    private static String extractLabeledValue(List<String> lines, List<String> labelPatterns, List<String> stopPatterns) {
        String stopUnion = String.join("|", stopPatterns);
        Pattern stopRegex = Pattern.compile("(?:^|\\s+)(?:" + stopUnion + ")[：:\\s]*");

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            for (String lp : labelPatterns) {
                Pattern p = Pattern.compile("(?:^|\\s+)" + lp + "[：:\\s]*(.*)$");
                Matcher m = p.matcher(line);
                if (m.find()) {
                    String val = m.group(1).trim();
                    // 截断同行后面的其他标签
                    Matcher sm = stopRegex.matcher(val);
                    if (sm.find()) {
                        val = val.substring(0, sm.start()).trim();
                    }
                    // 若同行值为空，则取下一行（前提不是另一个字段标签）
                    if (val.isEmpty() && i + 1 < lines.size()) {
                        String next = lines.get(i + 1).trim();
                        if (!stopRegex.matcher(next).find()) {
                            val = next;
                        }
                    } else if (!val.isEmpty() && (lp.contains("住") || lp.contains("场所") || lp.contains("地址"))
                            && i + 1 < lines.size()) {
                        // 地址常折行显示：如果下一行不是新字段标签，拼接之
                        String next = lines.get(i + 1).trim();
                        if (!stopRegex.matcher(next).find() && !next.contains("信用代码") && !next.contains("营业执照")
                                && !next.matches(".*20\\d{2}年.*") && next.length() <= 45) {
                            val = val + next;
                        }
                    }
                    if (!val.isEmpty()) {
                        return val;
                    }
                }
            }
        }
        return "";
    }

    private static String extractEstablishDate(List<String> lines, String fullText) {
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.contains("成立日期") || line.contains("注册日期")) {
                String probe = line + (i + 1 < lines.size() ? (" " + lines.get(i + 1)) : "");
                String d = parseCnDate(probe);
                if (StringUtils.hasText(d)) return d;
            }
        }
        return "";
    }

    private static String parseCnDate(String s) {
        Matcher m = DATE_CN.matcher(s);
        if (m.find()) {
            int y = Integer.parseInt(m.group(1));
            int mo = Integer.parseInt(m.group(2));
            int d = Integer.parseInt(m.group(3));
            return String.format("%04d-%02d-%02d", y, mo, d);
        }
        return "";
    }

    private static String cleanCompanyName(String s) {
        if (!StringUtils.hasText(s)) return "";
        return s.replaceAll("^[：:\\s]+", "").replaceAll("\\s+", "").trim();
    }

    private static String cleanLegalPerson(String s) {
        if (!StringUtils.hasText(s)) return "";
        String cleaned = s.replaceAll("^[：:\\s]+", "").replaceAll("\\s+", "").trim();
        if (cleaned.length() > 16) cleaned = cleaned.substring(0, 16);
        return cleaned;
    }

    private static String cleanAddress(String s) {
        if (!StringUtils.hasText(s)) return "";
        return s.replaceAll("^[：:\\s]+", "").replaceAll("\\s{2,}", " ").trim();
    }

    private static String inferIndustry(String name, String text) {
        String hay = (name == null ? "" : name) + " " + (text == null ? "" : text);
        if (hay.contains("供应链") || hay.contains("物流") || hay.contains("仓储") || hay.contains("货运")) return "供应链物流";
        if (hay.contains("电商") || hay.contains("电子商务") || hay.contains("跨境")) return "电子商务";
        if (hay.contains("科技") || hay.contains("软件") || hay.contains("信息") || hay.contains("智能")) return "科技研发";
        if (hay.contains("贸易") || hay.contains("商贸") || hay.contains("实业")) return "商贸流通";
        if (hay.contains("制造") || hay.contains("机电") || hay.contains("设备") || hay.contains("工业")) return "装备制造";
        return "";
    }

    private static boolean needsLlmBoost(LicenseFields f) {
        return !StringUtils.hasText(f.name()) || !StringUtils.hasText(f.creditCode())
                || !StringUtils.hasText(f.legalPerson()) || !StringUtils.hasText(f.regAddress());
    }

    private static LicenseFields mergeFields(LicenseFields base, LicenseFields extra) {
        return new LicenseFields(
                StringUtils.hasText(base.name()) ? base.name() : nvl(extra.name()),
                StringUtils.hasText(base.creditCode()) ? base.creditCode() : nvl(extra.creditCode()),
                StringUtils.hasText(base.legalPerson()) ? base.legalPerson() : nvl(extra.legalPerson()),
                StringUtils.hasText(base.regAddress()) ? base.regAddress() : nvl(extra.regAddress()),
                StringUtils.hasText(base.establishDate()) ? base.establishDate() : nvl(extra.establishDate()),
                StringUtils.hasText(base.industry()) ? base.industry() : nvl(extra.industry())
        );
    }

    private LicenseFields tryDeepSeekExtract(String ocrText) {
        if (!StringUtils.hasText(deepseekApiUrl) || !StringUtils.hasText(deepseekApiKey)) return null;
        try {
            String endpoint = deepseekApiUrl.endsWith("/chat/completions")
                    ? deepseekApiUrl
                    : deepseekApiUrl.replaceAll("/+$", "") + "/chat/completions";
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", StringUtils.hasText(deepseekModel) ? deepseekModel : "deepseek-flash");
            body.put("temperature", 0);
            body.put("messages", List.of(
                    Map.of("role", "system", "content",
                            "你是中国营业执照信息提取助手。仅返回合法JSON对象，字段：name(企业全称), creditCode(18位统一社会信用代码), legalPerson(法定代表人), regAddress(注册地址/住所), establishDate(成立日期YYYY-MM-DD), industry(所属行业简词)。缺失字段返回空字符串，不要输出其他任何文字。"),
                    Map.of("role", "user", "content", ocrText.length() > 2500 ? ocrText.substring(0, 2500) : ocrText)
            ));
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(18))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + deepseekApiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) return null;
            JsonNode root = objectMapper.readTree(resp.body());
            String content = root.path("choices").path(0).path("message").path("content").asText("");
            int l = content.indexOf('{');
            int r = content.lastIndexOf('}');
            if (l < 0 || r <= l) return null;
            JsonNode obj = objectMapper.readTree(content.substring(l, r + 1));
            return new LicenseFields(
                    obj.path("name").asText(""),
                    obj.path("creditCode").asText(""),
                    obj.path("legalPerson").asText(""),
                    obj.path("regAddress").asText(""),
                    obj.path("establishDate").asText(""),
                    obj.path("industry").asText("")
            );
        } catch (Exception e) {
            log.debug("DeepSeek营业执照辅助提取跳过: {}", e.getMessage());
            return null;
        }
    }

    private static byte[] rotateToPngBytes(BufferedImage src, int degrees) throws Exception {
        int w = src.getWidth();
        int h = src.getHeight();
        boolean swap = (degrees == 90 || degrees == 270);
        BufferedImage dst = new BufferedImage(swap ? h : w, swap ? w : h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, dst.getWidth(), dst.getHeight());
        AffineTransform at = new AffineTransform();
        at.translate(dst.getWidth() / 2.0, dst.getHeight() / 2.0);
        at.rotate(Math.toRadians(degrees));
        at.translate(-w / 2.0, -h / 2.0);
        g.drawImage(src, at, null);
        g.dispose();
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(dst, "png", baos);
        return baos.toByteArray();
    }

    private static String nvl(String s) { return s == null ? "" : s.trim(); }
}
