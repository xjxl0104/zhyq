package com.zhyq.park.marketing.action;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.file.entity.SysFile;
import com.zhyq.park.file.mapper.SysFileMapper;
import com.zhyq.park.file.service.FileStorageService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 动作证据文件与现场定位（开发手册第十二章 S1~S3 采集要求）。
 * <ul>
 *   <li>证据文件先上传取得引用 {@code file:<编号>}，提交动作时逐项核对归属与文件类型，他人上传的文件不能作为证据。</li>
 *   <li>S3 的距离在服务端计算：设备实时定位与运营登记的客户坐标求球面距离，不采信客户端上报的距离。</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class ActionEvidenceService {

    public static final String BIZ_TYPE = "mkt_action_evidence";
    public static final String KIND_IMAGE = "image";
    public static final String KIND_AUDIO = "audio";
    /** 各阶段要求上传的证据文件及其类型。 */
    public static final Map<String, Map<String, String>> FILE_FIELDS = Map.of(
            "S1", Map.of("callRecording", KIND_AUDIO),
            "S2", Map.of("wechatScreenshot", KIND_IMAGE, "shopScreenshot", KIND_IMAGE),
            "S3", Map.of("watermarkPhotos", KIND_IMAGE, "auxEvidenceFile", KIND_IMAGE));
    private static final Map<String, Set<String>> EXTENSIONS = Map.of(
            KIND_IMAGE, Set.of("jpg", "jpeg", "png"),
            KIND_AUDIO, Set.of("mp3", "m4a", "aac", "amr", "wav"));
    private static final Map<String, Long> SIZE_LIMITS = Map.of(
            KIND_IMAGE, 10L * 1024 * 1024, KIND_AUDIO, 20L * 1024 * 1024);
    private static final double EARTH_RADIUS_METERS = 6_371_000d;

    private final SysFileMapper files;
    private final FileStorageService storage;
    private final JdbcTemplate jdbc;

    /** 上传一份证据文件，归属当前提交人。 */
    public Map<String, Object> upload(MultipartFile file, Long promoterId, String kind) {
        if (promoterId == null || promoterId <= 0) throw new BizException(403, "请先登录后再上传");
        if (file == null || file.isEmpty()) throw new BizException(400, "请选择文件");
        if (!EXTENSIONS.containsKey(kind)) throw new BizException(400, "证据文件类型不支持");
        String ext = FileStorageService.extOf(file.getOriginalFilename());
        if (!EXTENSIONS.get(kind).contains(ext)) {
            throw new BizException(400, KIND_AUDIO.equals(kind) ? "须上传 MP3、M4A、AAC、AMR 或 WAV 格式的录音" : "须上传 JPG 或 PNG 图片");
        }
        if (file.getSize() > SIZE_LIMITS.get(kind)) {
            throw new BizException(400, KIND_AUDIO.equals(kind) ? "录音不能超过 20MB" : "图片不能超过 10MB");
        }
        var stored = storage.store(file);
        SysFile record = new SysFile();
        record.setBizType(BIZ_TYPE);
        record.setBizId(promoterId);
        record.setOriginalName(stored.originalName());
        record.setStorePath(stored.storePath());
        record.setUrl(stored.url());
        record.setFileSize(stored.size());
        record.setExt(stored.ext());
        record.setContentType(stored.contentType());
        try {
            files.insert(record);
        } catch (RuntimeException failure) {
            storage.deletePhysical(stored.storePath());
            throw failure;
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("reference", "file:" + record.getId());
        view.put("name", record.getOriginalName());
        view.put("size", record.getFileSize());
        view.put("kind", kind);
        return view;
    }

    public record EvidenceFileResource(java.nio.file.Path path, String contentType, String originalName) {
        public String safeFilename(Long fileId) {
            String ext = FileStorageService.extOf(originalName);
            if (ext == null || ext.isBlank()) {
                ext = switch (contentType == null ? "" : contentType.toLowerCase(java.util.Locale.ROOT)) {
                    case "audio/mpeg" -> "mp3";
                    case "audio/mp4", "audio/x-m4a" -> "m4a";
                    case "audio/aac" -> "aac";
                    case "audio/amr" -> "amr";
                    case "audio/wav" -> "wav";
                    case "image/png" -> "png";
                    case "image/jpeg" -> "jpg";
                    default -> "";
                };
            }
            String safeExt = ext.replaceAll("[^a-z0-9]", "");
            return "evidence_" + (fileId == null ? "0" : fileId) + (safeExt.isEmpty() ? "" : "." + safeExt);
        }
    }

    /** 按编号读取已上传的动作证据文件（录音或图片），供后台在线播放与预览。 */
    public EvidenceFileResource loadEvidenceFile(Long fileId) {
        SysFile file = requireEvidenceFileRecord(fileId);
        return toEvidenceResource(file);
    }

    /** 小程序端按编号读取动作证据文件：仅允许上传本人、其直属上级经理 M 或指派审核经理读取。 */
    public EvidenceFileResource loadEvidenceFileForPromoter(Long fileId, Long requesterId) {
        if (requesterId == null || requesterId <= 0) throw new BizException(403, "请先登录后再查看证据");
        SysFile file = requireEvidenceFileRecord(fileId);
        Long ownerId = file.getBizId();
        boolean allowed = requesterId.equals(ownerId);
        if (!allowed && ownerId != null) {
            Integer directSub = jdbc.queryForObject("""
                    SELECT COUNT(1) FROM crm_promoter p
                      JOIN crm_promoter m ON m.id=?
                     WHERE p.id=? AND p.parent_id=m.id
                       AND (p.tenant_id IS NULL OR m.tenant_id IS NULL OR p.tenant_id=m.tenant_id)
                    """, Integer.class, requesterId, ownerId);
            allowed = directSub != null && directSub > 0;
        }
        if (!allowed && ownerId != null) {
            Integer assignedMgr = jdbc.queryForObject(
                    "SELECT COUNT(1) FROM crm_action_record WHERE promoter_id=? AND manager_id=?",
                    Integer.class, ownerId, requesterId);
            allowed = assignedMgr != null && assignedMgr > 0;
        }
        if (!allowed) {
            throw new BizException(403, "无权查看该动作证据文件");
        }
        return toEvidenceResource(file);
    }

    private SysFile requireEvidenceFileRecord(Long fileId) {
        if (fileId == null || fileId <= 0) throw new BizException(400, "无效的证据文件编号");
        SysFile file = files.selectById(fileId);
        if (file == null || !BIZ_TYPE.equals(file.getBizType())) {
            throw new BizException(404, "证据文件不存在");
        }
        return file;
    }

    private EvidenceFileResource toEvidenceResource(SysFile file) {
        java.nio.file.Path physical = storage.resolveExisting(file.getStorePath());
        String ext = file.getExt() == null ? "" : file.getExt().trim().toLowerCase(java.util.Locale.ROOT);
        String ct = file.getContentType();
        if (ct == null || ct.isBlank()
                || "audio/x-m4a".equalsIgnoreCase(ct.trim())
                || "application/octet-stream".equalsIgnoreCase(ct.trim())) {
            ct = switch (ext) {
                case "mp3" -> "audio/mpeg";
                case "m4a" -> "audio/mp4";
                case "aac" -> "audio/aac";
                case "amr" -> "audio/amr";
                case "wav" -> "audio/wav";
                case "png" -> "image/png";
                case "jpg", "jpeg" -> "image/jpeg";
                default -> "application/octet-stream";
            };
        }
        String name = (file.getOriginalName() != null && !file.getOriginalName().isBlank())
                ? file.getOriginalName() : (ext.isEmpty() ? "evidence" : "evidence." + ext);
        return new EvidenceFileResource(physical, ct, name);
    }

    /**
     * 核对证据文件：每个文件引用须为 {@code file:<编号>}，由提交人本人上传，且类型与阶段要求一致。
     * 返回内容相同的证据副本，文件引用保持原样。
     */
    public Map<String, Object> verifyOwnership(String stage, Map<String, Object> evidence, Long promoterId) {
        Map<String, Object> copy = new LinkedHashMap<>(evidence == null ? Map.of() : evidence);
        Map<String, String> fields = FILE_FIELDS.getOrDefault(stage, Map.of());
        for (Map.Entry<String, String> field : fields.entrySet()) {
            Object value = copy.get(field.getKey());
            if (value == null) continue;
            String kind = field.getValue();
            if (value instanceof Collection<?> many) {
                List<String> kept = new ArrayList<>();
                for (Object item : many) {
                    requireReference(String.valueOf(item), promoterId, kind);
                    kept.add(String.valueOf(item));
                }
                copy.put(field.getKey(), kept);
            } else {
                requireReference(String.valueOf(value), promoterId, kind);
            }
        }
        return copy;
    }

    /** 设备实时定位是否齐全：纬度、经度须为有效数字，定位时间须有。 */
    public static Map<String, Object> requireDeviceLocation(Map<String, Object> evidence) {
        Object raw = evidence == null ? null : evidence.get("deviceLocation");
        if (!(raw instanceof Map<?, ?> location)) throw new BizException(400, "S3 校验未通过：须上传设备实时定位");
        Double latitude = number(location.get("latitude"));
        Double longitude = number(location.get("longitude"));
        if (latitude == null || longitude == null) throw new BizException(400, "S3 校验未通过：设备实时定位缺少经纬度");
        if (Math.abs(latitude) > 90 || Math.abs(longitude) > 180) throw new BizException(400, "S3 校验未通过：设备实时定位的经纬度超出范围");
        if (location.get("recordedAt") == null || String.valueOf(location.get("recordedAt")).trim().isEmpty()) {
            throw new BizException(400, "S3 校验未通过：设备实时定位缺少定位时间");
        }
        Map<String, Object> normalized = new LinkedHashMap<>();
        normalized.put("latitude", latitude);
        normalized.put("longitude", longitude);
        normalized.put("recordedAt", String.valueOf(location.get("recordedAt")).trim());
        Object accuracy = location.get("accuracy");
        normalized.put("accuracy", number(accuracy));
        return normalized;
    }

    /**
     * 设备实时定位到客户登记坐标的球面距离（米，四舍五入取整）。
     * 客户未登记地址坐标时返回 {@code null}（由 S3 首次拜访流程放行并进入经理 48h 核验，审核通过后自动沉淀基线坐标）；
     * 客户未建档、不存在或已删除时仍拒绝。
     */
    public Integer distanceToCustomerOrNull(Long customerId, Map<String, Object> deviceLocation) {
        if (customerId == null || customerId <= 0) {
            throw new BizException(400, "提交现场动作须选择已建档的客户，不能只填写客户名称");
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT latitude, longitude FROM crm_customer WHERE id=? AND deleted=0", customerId);
        if (rows.isEmpty()) throw new BizException(404, "客户不存在或已删除");
        BigDecimal latitude = (BigDecimal) rows.get(0).get("latitude");
        BigDecimal longitude = (BigDecimal) rows.get(0).get("longitude");
        if (latitude == null || longitude == null) {
            return null;
        }
        return (int) Math.round(haversineMeters(latitude.doubleValue(), longitude.doubleValue(),
                (Double) deviceLocation.get("latitude"), (Double) deviceLocation.get("longitude")));
    }

    /** 设备实时定位到客户登记坐标的球面距离（米，四舍五入取整）；客户未登记坐标时拒绝，不估算。 */
    public int distanceToCustomer(Long customerId, Map<String, Object> deviceLocation) {
        Integer distance = distanceToCustomerOrNull(customerId, deviceLocation);
        if (distance == null) {
            throw new BizException(400, "该客户尚未登记地址坐标，请运营在客户档案用地图选点登记后再提交现场动作");
        }
        return distance;
    }

    /** 经理审核通过首次现场拜访（无基线坐标）后，自动将本次有效定位沉淀为客户基线坐标（不覆盖已有坐标）。 */
    public boolean backfillCustomerLocationIfUnregistered(Long customerId, BigDecimal longitude, BigDecimal latitude) {
        if (customerId == null || customerId <= 0 || longitude == null || latitude == null) return false;
        if (longitude.abs().compareTo(BigDecimal.valueOf(180)) > 0 || latitude.abs().compareTo(BigDecimal.valueOf(90)) > 0) {
            return false;
        }
        int changed = jdbc.update("""
                UPDATE crm_customer SET longitude=?, latitude=?, version=version+1, update_time=NOW()
                 WHERE id=? AND deleted=0 AND (longitude IS NULL OR latitude IS NULL)
                """, longitude.setScale(6, java.math.RoundingMode.HALF_UP),
                latitude.setScale(6, java.math.RoundingMode.HALF_UP), customerId);
        return changed == 1;
    }

    /** 纯函数：两个坐标之间的球面距离（米）。 */
    public static double haversineMeters(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * EARTH_RADIUS_METERS * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    /** 运营登记客户地址坐标。 */
    public Map<String, Object> saveCustomerLocation(Long customerId, BigDecimal longitude, BigDecimal latitude, String operator) {
        if (customerId == null || customerId <= 0) throw new BizException(400, "请指定客户");
        if (longitude == null || latitude == null) throw new BizException(400, "请在地图上选择客户地址");
        if (longitude.abs().compareTo(BigDecimal.valueOf(180)) > 0 || latitude.abs().compareTo(BigDecimal.valueOf(90)) > 0) {
            throw new BizException(400, "坐标超出范围");
        }
        int changed = jdbc.update("""
                UPDATE crm_customer SET longitude=?, latitude=?, version=version+1, update_time=NOW()
                 WHERE id=? AND deleted=0
                """, longitude.setScale(6, java.math.RoundingMode.HALF_UP), latitude.setScale(6, java.math.RoundingMode.HALF_UP), customerId);
        if (changed != 1) throw new BizException(404, "客户不存在或已删除");
        Map<String, Object> saved = new LinkedHashMap<>();
        saved.put("customerId", customerId);
        saved.put("longitude", longitude.setScale(6, java.math.RoundingMode.HALF_UP));
        saved.put("latitude", latitude.setScale(6, java.math.RoundingMode.HALF_UP));
        saved.put("operator", operator);
        return saved;
    }

    /** 小程序端查询本人可见客户（本人推荐或本人团队成员推荐）的地址坐标。 */
    public Map<String, Object> customerLocationFor(Long customerId, Long promoterId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT c.longitude, c.latitude FROM crm_customer c
                  LEFT JOIN crm_promoter p ON p.id=c.referrer_id
                 WHERE c.id=? AND c.deleted=0 AND (c.referrer_id=? OR p.parent_id=?)
                """, customerId, promoterId, promoterId);
        if (rows.isEmpty()) throw new BizException(404, "客户不存在或不属于您或您的团队");
        Map<String, Object> location = new LinkedHashMap<>();
        location.put("customerId", customerId);
        location.put("longitude", rows.get(0).get("longitude"));
        location.put("latitude", rows.get(0).get("latitude"));
        location.put("registered", rows.get(0).get("longitude") != null && rows.get(0).get("latitude") != null);
        return location;
    }

    public Map<String, Object> customerLocation(Long customerId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT longitude, latitude FROM crm_customer WHERE id=? AND deleted=0", customerId);
        if (rows.isEmpty()) throw new BizException(404, "客户不存在或已删除");
        Map<String, Object> location = new LinkedHashMap<>();
        location.put("customerId", customerId);
        location.put("longitude", rows.get(0).get("longitude"));
        location.put("latitude", rows.get(0).get("latitude"));
        return location;
    }

    private SysFile requireReference(String reference, Long promoterId, String kind) {
        if (reference == null || !reference.matches("file:[1-9][0-9]*")) {
            throw new BizException(400, "证据须为已上传的文件，不能填写链接或本机路径");
        }
        long id;
        try {
            id = Long.parseLong(reference.substring(5));
        } catch (NumberFormatException tooLarge) {
            throw new BizException(400, "证据文件编号无效");
        }
        SysFile file = files.selectById(id);
        if (file == null || !BIZ_TYPE.equals(file.getBizType()) || !promoterId.equals(file.getBizId())) {
            throw new BizException(400, "证据文件不存在或不是本人上传的，请重新上传");
        }
        if (!EXTENSIONS.get(kind).contains(file.getExt())) {
            throw new BizException(400, KIND_AUDIO.equals(kind) ? "通话证据须为录音文件" : "截图与照片须为 JPG 或 PNG 图片");
        }
        return file;
    }

    private static Double number(Object value) {
        if (value instanceof Number number) return number.doubleValue();
        if (value == null) return null;
        try {
            return Double.parseDouble(String.valueOf(value).trim());
        } catch (NumberFormatException notNumber) {
            return null;
        }
    }
}
