package com.zhyq.park.oa.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.energy.service.RapidOcrEngine;
import com.zhyq.park.file.entity.SysFile;
import com.zhyq.park.file.mapper.SysFileMapper;
import com.zhyq.park.file.service.FileStorageService;
import com.zhyq.park.oa.entity.OaParkStaff;
import com.zhyq.park.oa.mapper.OaParkStaffMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 员工身份证照片 OCR 识别服务：
 * - 基于内置 RapidOCR 引擎自动提取 18 位公民身份号码（含 GB 11643-1999 校验码校验与 90°/180°/270° 自动旋转重试）
 * - 支持上传单张照片即时识别，以及对已有员工已上传但未填身份证号的记录一键/启动自动批量识别回填
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OaStaffIdCardOcrService {

    private static final Pattern ID_STRICT = Pattern.compile(
            "(?<![0-9A-Za-z])([1-9]\\d{5}(?:19|20)\\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01])\\d{3}[0-9Xx])(?![0-9A-Za-z])"
    );
    private static final Pattern ID_LOOSE = Pattern.compile(
            "(?<![0-9A-Za-z])([0-9OoIl|ZzSsBb]{17}[0-9OoIl|ZzSsBbXx])(?![0-9A-Za-z])"
    );
    private static final int[] ID_WEIGHTS = {7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2};
    private static final char[] ID_CHECK_CODES = {'1', '0', 'X', '9', '8', '7', '6', '5', '4', '3', '2'};

    private final RapidOcrEngine ocrEngine;
    private final SysFileMapper sysFileMapper;
    private final FileStorageService fileStorageService;
    private final OaParkStaffMapper staffMapper;

    private final AtomicBoolean batchRunning = new AtomicBoolean(false);

    public record IdCardOcrResult(
            boolean recognized,
            String idCardNo,
            String gender,
            String birthDate,
            String message
    ) {}

    /**
     * 应用启动完成后异步扫描一次：将已上传身份证照片但尚未填入身份证号的员工自动识别回填（仅补空值，幂等安全）。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void scheduleStartupBackfill() {
        Thread worker = new Thread(() -> {
            try {
                Thread.sleep(6000L);
                long pending = staffMapper.selectCount(new LambdaQueryWrapper<OaParkStaff>()
                        .and(w -> w.isNull(OaParkStaff::getIdCardNo).or().eq(OaParkStaff::getIdCardNo, ""))
                        .and(w -> w.isNotNull(OaParkStaff::getIdCardFrontFileId).or().isNotNull(OaParkStaff::getIdCardBackFileId)));
                if (pending > 0) {
                    log.info("检测到 {} 名已上传身份证照片但未填身份证号的员工，开始后台自动 OCR 识别回填...", pending);
                    Map<String, Object> res = batchRecognizeMissingIdCards();
                    log.info("启动自动身份证号回填完成: total={}, recognized={}, failed={}",
                            res.get("total"), res.get("recognized"), res.get("failed"));
                }
            } catch (Throwable t) {
                log.warn("启动自动身份证号回填异常（不影响正常业务）: {}", t.getMessage());
            }
        }, "oa-staff-idcard-backfill");
        worker.setDaemon(true);
        worker.start();
    }

    public IdCardOcrResult recognizeByFileId(Long fileId) {
        if (fileId == null || fileId <= 0) {
            return new IdCardOcrResult(false, "", "", "", "文件ID无效");
        }
        SysFile sf = sysFileMapper.selectById(fileId);
        if (sf == null || !StringUtils.hasText(sf.getStorePath())) {
            return new IdCardOcrResult(false, "", "", "", "未找到对应的证件图片文件");
        }
        try {
            Path path = fileStorageService.resolveExisting(sf.getStorePath());
            byte[] bytes = Files.readAllBytes(path);
            return recognizeBytes(bytes, sf.getExt());
        } catch (Exception e) {
            log.warn("读取员工证件照失败 fileId={}: {}", fileId, e.getMessage());
            return new IdCardOcrResult(false, "", "", "", "读取图片失败: " + e.getMessage());
        }
    }

    public IdCardOcrResult recognizeMultipart(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BizException("请上传身份证照片");
        }
        try {
            String ext = FileStorageService.extOf(file.getOriginalFilename());
            return recognizeBytes(file.getBytes(), ext);
        } catch (Exception e) {
            throw new BizException("识别身份证图片失败: " + e.getMessage());
        }
    }

    public IdCardOcrResult recognizeBytes(byte[] imageBytes, String ext) {
        if (imageBytes == null || imageBytes.length == 0) {
            return new IdCardOcrResult(false, "", "", "", "图片为空");
        }
        // 1. 原始方向识别
        RapidOcrEngine.OcrOutput out0 = ocrEngine.recognizeDetailed(imageBytes, ext);
        String id0 = extractChineseIdCard(out0.text());
        if (StringUtils.hasText(id0)) {
            return buildSuccess(id0);
        }

        // 2. 若未识别出，尝试 90° / 270° / 180° 旋转（兼容手机竖拍/倒拍身份证）
        try {
            BufferedImage src = ImageIO.read(new ByteArrayInputStream(imageBytes));
            if (src != null) {
                for (int deg : new int[]{90, 270, 180}) {
                    byte[] rotated = rotateToPngBytes(src, deg);
                    RapidOcrEngine.OcrOutput outR = ocrEngine.recognizeDetailed(rotated, "png");
                    String idR = extractChineseIdCard(outR.text());
                    if (StringUtils.hasText(idR)) {
                        return buildSuccess(idR);
                    }
                }
            }
        } catch (Exception e) {
            log.debug("身份证旋转重试失败: {}", e.getMessage());
        }

        String msg = StringUtils.hasText(out0.error())
                ? ("未识别到有效身份证号（" + out0.error() + "）")
                : "未识别到有效的18位身份证号，请确保上传的是清晰人像面或手动输入";
        return new IdCardOcrResult(false, "", "", "", msg);
    }

    /**
     * 批量扫描所有已上传身份证照片但尚未填写身份证号的员工，识别并回填身份证号（绝不覆盖已有身份证号）。
     */
    public Map<String, Object> batchRecognizeMissingIdCards() {
        if (!batchRunning.compareAndSet(false, true)) {
            throw new BizException("身份证批量识别正在进行中，请稍后再试");
        }
        try {
            List<OaParkStaff> targets = staffMapper.selectList(new LambdaQueryWrapper<OaParkStaff>()
                    .and(w -> w.isNull(OaParkStaff::getIdCardNo).or().eq(OaParkStaff::getIdCardNo, ""))
                    .and(w -> w.isNotNull(OaParkStaff::getIdCardFrontFileId).or().isNotNull(OaParkStaff::getIdCardBackFileId))
                    .orderByAsc(OaParkStaff::getId));

            int recognized = 0;
            int failed = 0;
            List<Map<String, Object>> details = new ArrayList<>();

            for (OaParkStaff staff : targets) {
                IdCardOcrResult res = null;
                if (staff.getIdCardFrontFileId() != null && staff.getIdCardFrontFileId() > 0) {
                    res = recognizeByFileId(staff.getIdCardFrontFileId());
                }
                // 兼容个别员工正反面传反的情况
                if ((res == null || !res.recognized()) && staff.getIdCardBackFileId() != null && staff.getIdCardBackFileId() > 0) {
                    res = recognizeByFileId(staff.getIdCardBackFileId());
                }

                Map<String, Object> item = new LinkedHashMap<>();
                item.put("staffId", staff.getId());
                item.put("name", staff.getName());

                if (res != null && res.recognized() && StringUtils.hasText(res.idCardNo())) {
                    staff.setIdCardNo(res.idCardNo());
                    if (!StringUtils.hasText(staff.getGender()) && StringUtils.hasText(res.gender())) {
                        staff.setGender(res.gender());
                    }
                    staffMapper.updateById(staff);
                    recognized++;
                    item.put("recognized", true);
                    item.put("idCardNo", res.idCardNo());
                } else {
                    failed++;
                    item.put("recognized", false);
                    item.put("message", res == null ? "无可用身份证图片" : res.message());
                }
                details.add(item);
            }

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("total", targets.size());
            out.put("recognized", recognized);
            out.put("failed", failed);
            out.put("details", details);
            return out;
        } finally {
            batchRunning.set(false);
        }
    }

    /**
     * 从 OCR 文本中提取合法的 18 位中国居民身份证号（优先返回通过校验位验证的号码）。
     */
    public static String extractChineseIdCard(String rawText) {
        if (!StringUtils.hasText(rawText)) return "";
        String normalized = normalizeFullWidth(rawText);

        // 1. 直接匹配（完整行 & 去空格行）
        List<String> candidates = new ArrayList<>();
        candidates.add(normalized);
        for (String line : normalized.split("\\R+")) {
            String compact = line.replaceAll("[\\s\\-—_.:：]+", "");
            if (compact.length() >= 18) {
                candidates.add(compact);
            }
        }
        String allCompact = normalized.replaceAll("[\\s\\-—_]+", "");
        candidates.add(allCompact);

        String fallbackUnchecked = "";
        for (String text : candidates) {
            Matcher m = ID_STRICT.matcher(text);
            while (m.find()) {
                String id = m.group(1).toUpperCase(Locale.ROOT);
                if (isValidChineseIdCard(id)) {
                    return id;
                }
                if (fallbackUnchecked.isEmpty()) {
                    fallbackUnchecked = id;
                }
            }
        }

        // 2. 常见 OCR 形近字容错（O->0, I/l->1, Z->2, S->5, B->8），仅在校验位完全通过时采纳
        for (String text : candidates) {
            Matcher m = ID_LOOSE.matcher(text);
            while (m.find()) {
                String fixed = fixOcrIdLookalikes(m.group());
                if (fixed.length() == 18 && isValidChineseIdCard(fixed)) {
                    return fixed;
                }
            }
        }

        return fallbackUnchecked;
    }

    public static boolean isValidChineseIdCard(String id) {
        if (id == null || id.length() != 18) return false;
        String upper = id.toUpperCase(Locale.ROOT);
        if (!upper.matches("[1-9]\\d{5}(?:19|20)\\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01])\\d{3}[0-9X]")) {
            return false;
        }
        int sum = 0;
        for (int i = 0; i < 17; i++) {
            sum += (upper.charAt(i) - '0') * ID_WEIGHTS[i];
        }
        return upper.charAt(17) == ID_CHECK_CODES[sum % 11];
    }

    private static IdCardOcrResult buildSuccess(String idCardNo) {
        String birthDate = idCardNo.substring(6, 10) + "-" + idCardNo.substring(10, 12) + "-" + idCardNo.substring(12, 14);
        int seqDigit = idCardNo.charAt(16) - '0';
        String gender = (seqDigit % 2 == 1) ? "男" : "女";
        return new IdCardOcrResult(true, idCardNo, gender, birthDate, "识别成功");
    }

    private static String normalizeFullWidth(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '０' && c <= '９') {
                sb.append((char) ('0' + (c - '０')));
            } else if (c == 'Ｘ' || c == 'ｘ') {
                sb.append('X');
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String fixOcrIdLookalikes(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            boolean last = (i == raw.length() - 1);
            if (last && (c == 'x' || c == 'X')) {
                sb.append('X');
            } else if (c == 'O' || c == 'o') {
                sb.append('0');
            } else if (c == 'I' || c == 'l' || c == '|') {
                sb.append('1');
            } else if (c == 'Z' || c == 'z') {
                sb.append('2');
            } else if (c == 'S' || c == 's') {
                sb.append('5');
            } else if (c == 'B' || c == 'b') {
                sb.append('8');
            } else {
                sb.append(Character.toUpperCase(c));
            }
        }
        return sb.toString();
    }

    private static byte[] rotateToPngBytes(BufferedImage src, int degrees) throws Exception {
        int w = src.getWidth();
        int h = src.getHeight();
        int nw = (degrees == 90 || degrees == 270) ? h : w;
        int nh = (degrees == 90 || degrees == 270) ? w : h;
        BufferedImage dst = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, nw, nh);
            AffineTransform at = new AffineTransform();
            at.translate(nw / 2.0, nh / 2.0);
            at.rotate(Math.toRadians(degrees));
            at.translate(-w / 2.0, -h / 2.0);
            g.drawImage(src, at, null);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(dst, "png", out);
        return out.toByteArray();
    }
}
