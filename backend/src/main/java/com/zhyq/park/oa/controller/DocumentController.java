package com.zhyq.park.oa.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.common.result.PageResult;
import com.zhyq.park.common.result.Result;
import com.zhyq.park.file.entity.SysFile;
import com.zhyq.park.file.mapper.SysFileMapper;
import com.zhyq.park.file.service.FileStorageService;
import com.zhyq.park.oa.entity.Document;
import com.zhyq.park.oa.entity.OaDocumentConfig;
import com.zhyq.park.oa.entity.OaDocumentTemplate;
import com.zhyq.park.oa.mapper.DocumentMapper;
import com.zhyq.park.oa.mapper.OaDocumentConfigMapper;
import com.zhyq.park.oa.mapper.OaDocumentTemplateMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 园区公文管理(oa_document)
 * 4 大分类：TENANT_OUT(对租户发文) / INTERNAL(内部通知) / TENANT_IN(租户致函) / GOV_IN(行政收函)
 * 状态：1草稿 2待处理/核稿 3已签发 4已归档
 * 线上发文起草完成可直接一键「签发生效」；线下发函/收函支持直接拖拽上传并自动按规则编文号归档。
 */
@Tag(name = "办公管理-公文")
@RestController
@RequestMapping("/oa/document")
@RequiredArgsConstructor
public class DocumentController {

    public static final String BIZ_TYPE_DOC = "oa_document";
    public static final String DEFAULT_RED_HEADER = "DIPARK数智云仓产业园物业服务中心";

    private static final int ST_DRAFT = 1;
    private static final int ST_PENDING = 2;
    private static final int ST_SIGNED = 3;
    private static final int ST_ARCHIVED = 4;

    private static final Pattern SEQ_PATTERN = Pattern.compile("〔(\\d{4})〕(\\d+)号$");

    private final DocumentMapper documentMapper;
    private final OaDocumentConfigMapper configMapper;
    private final OaDocumentTemplateMapper templateMapper;
    private final SysFileMapper sysFileMapper;
    private final FileStorageService storageService;

    @Operation(summary = "分页查询公文")
    @GetMapping("/page")
    public Result<PageResult<Document>> page(@RequestParam(defaultValue = "1") int pageNo,
                                             @RequestParam(defaultValue = "10") int pageSize,
                                             @RequestParam(required = false) String title,
                                             @RequestParam(required = false) String keyword,
                                             @RequestParam(required = false) String category,
                                             @RequestParam(required = false) String sourceMode,
                                             @RequestParam(required = false) String docType,
                                             @RequestParam(required = false) Integer status) {
        String kw = StringUtils.hasText(keyword) ? keyword.trim() : (StringUtils.hasText(title) ? title.trim() : null);
        LambdaQueryWrapper<Document> qw = new LambdaQueryWrapper<>();
        qw.eq(StringUtils.hasText(category), Document::getCategory, category)
          .eq(StringUtils.hasText(sourceMode), Document::getSourceMode, sourceMode)
          .eq(StringUtils.hasText(docType), Document::getDocType, docType)
          .eq(status != null, Document::getStatus, status)
          .and(StringUtils.hasText(kw), w -> w.like(Document::getTitle, kw)
                  .or().like(Document::getDocNo, kw)
                  .or().like(Document::getRecipient, kw)
                  .or().like(Document::getFromUnit, kw)
                  .or().like(Document::getOrigDocNo, kw))
          .orderByDesc(Document::getId);
        IPage<Document> p = documentMapper.selectPage(new Page<>(pageNo, pageSize), qw);
        List<Document> records = p.getRecords();
        fillAttachmentCounts(records);
        return Result.ok(PageResult.of(p.getTotal(), records));
    }

    @Operation(summary = "公文分类统计")
    @GetMapping("/stats")
    public Result<Map<String, Object>> stats() {
        List<Document> all = documentMapper.selectList(new LambdaQueryWrapper<>());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("all", all.size());
        m.put("TENANT_OUT", all.stream().filter(d -> Document.CAT_TENANT_OUT.equals(d.getCategory())).count());
        m.put("INTERNAL", all.stream().filter(d -> Document.CAT_INTERNAL.equals(d.getCategory())).count());
        m.put("TENANT_IN", all.stream().filter(d -> Document.CAT_TENANT_IN.equals(d.getCategory())).count());
        m.put("GOV_IN", all.stream().filter(d -> Document.CAT_GOV_IN.equals(d.getCategory())).count());
        m.put("pendingHandle", all.stream().filter(d ->
                (Document.CAT_TENANT_IN.equals(d.getCategory()) || Document.CAT_GOV_IN.equals(d.getCategory()))
                        && Integer.valueOf(ST_PENDING).equals(d.getStatus())).count());
        return Result.ok(m);
    }

    @Operation(summary = "预生成下一条公文编号")
    @GetMapping("/next-no")
    public Result<Map<String, Object>> nextNo(
            @RequestParam(defaultValue = "TENANT_OUT") String category,
            @RequestParam(required = false) Integer year) {
        String cat = normalizeCategory(category);
        int y = (year != null && year >= 2020 && year <= 2100) ? year : LocalDate.now().getYear();
        String no = generateNextDocNo(cat, y);
        return Result.ok(Map.of("docNo", no, "category", cat, "year", y));
    }

    @Operation(summary = "公文详情")
    @GetMapping("/{id}")
    public Result<Document> get(@PathVariable Long id) {
        Document doc = documentMapper.selectById(id);
        if (doc != null) fillAttachmentCounts(List.of(doc));
        return Result.ok(doc);
    }

    @Operation(summary = "新增公文（支持直接签发生效，自动按规则编文号）")
    @Transactional(rollbackFor = Exception.class)
    @PostMapping
    public Result<Document> add(@RequestBody Document document) {
        if (document == null || !StringUtils.hasText(document.getTitle())) {
            throw new BizException("公文标题不能为空");
        }
        String cat = normalizeCategory(document.getCategory(), document.getDocType());
        document.setId(null);
        document.setCategory(cat);
        document.setDocType(isIncoming(cat) ? "收文" : "发文");
        if (!StringUtils.hasText(document.getSourceMode())) {
            document.setSourceMode(Document.MODE_ONLINE);
        }
        if (document.getDocDate() == null) {
            document.setDocDate(LocalDate.now());
        }
        OaDocumentConfig cfg = loadOrDefaultConfig();
        if (!StringUtils.hasText(document.getRedHeaderOrg())) {
            document.setRedHeaderOrg(cfg.getRedHeaderOrg());
        }
        if (!StringUtils.hasText(document.getFromUnit()) && !isIncoming(cat)) {
            document.setFromUnit(cfg.getSignOrg());
        }
        if (!StringUtils.hasText(document.getDocNo())) {
            document.setDocNo(generateNextDocNo(cat, document.getDocDate().getYear()));
        }
        if (document.getStatus() == null) {
            document.setStatus(isIncoming(cat) ? ST_PENDING : ST_DRAFT);
        }
        if (Integer.valueOf(ST_SIGNED).equals(document.getStatus())) {
            if (!StringUtils.hasText(document.getSignBy())) document.setSignBy(currentOperator());
            if (document.getSignTime() == null) document.setSignTime(LocalDateTime.now());
        }
        documentMapper.insert(document);
        return Result.ok(document);
    }

    @Operation(summary = "修改公文")
    @PutMapping
    public Result<Void> update(@RequestBody Document document) {
        if (document == null || document.getId() == null) throw new BizException("缺少公文ID");
        if (StringUtils.hasText(document.getCategory())) {
            String cat = normalizeCategory(document.getCategory(), document.getDocType());
            document.setCategory(cat);
            document.setDocType(isIncoming(cat) ? "收文" : "发文");
        }
        if (Integer.valueOf(ST_SIGNED).equals(document.getStatus()) && document.getSignTime() == null) {
            document.setSignBy(StringUtils.hasText(document.getSignBy()) ? document.getSignBy() : currentOperator());
            document.setSignTime(LocalDateTime.now());
        }
        documentMapper.updateById(document);
        return Result.ok();
    }

    @Operation(summary = "线下发函/收函一键拖拽上传并自动按规则编文号归档")
    @Transactional(rollbackFor = Exception.class)
    @PostMapping(value = "/offline-upload", consumes = "multipart/form-data")
    public Result<Document> offlineUpload(
            @RequestParam("file") MultipartFile file,
            @RequestParam("category") String category,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "fromUnit", required = false) String fromUnit,
            @RequestParam(value = "recipient", required = false) String recipient,
            @RequestParam(value = "origDocNo", required = false) String origDocNo,
            @RequestParam(value = "docDate", required = false) String docDate,
            @RequestParam(value = "deadline", required = false) String deadline,
            @RequestParam(value = "remark", required = false) String remark) {
        if (file == null || file.isEmpty()) {
            throw new BizException("请拖入或选择需要上传的公文文件");
        }
        String cat = normalizeCategory(category);
        LocalDate parsedDate = parseDateOrDefault(docDate, LocalDate.now());
        LocalDate parsedDeadline = parseDateOrNull(deadline);

        String origName = file.getOriginalFilename() == null ? "线下公文" : file.getOriginalFilename().trim();
        String autoTitle = StringUtils.hasText(title) ? title.trim() : stripExtension(origName);
        if (!StringUtils.hasText(autoTitle)) autoTitle = "线下公文";

        OaDocumentConfig cfg = loadOrDefaultConfig();
        String docNo = generateNextDocNo(cat, parsedDate.getYear());

        Document doc = new Document();
        doc.setDocNo(docNo);
        doc.setTitle(autoTitle.length() > 180 ? autoTitle.substring(0, 180) : autoTitle);
        doc.setCategory(cat);
        doc.setDocType(isIncoming(cat) ? "收文" : "发文");
        doc.setSourceMode(Document.MODE_OFFLINE);
        doc.setFromUnit(StringUtils.hasText(fromUnit) ? fromUnit.trim() : (isIncoming(cat) ? "" : cfg.getSignOrg()));
        doc.setRecipient(StringUtils.hasText(recipient) ? recipient.trim() : "");
        doc.setOrigDocNo(StringUtils.hasText(origDocNo) ? origDocNo.trim() : "");
        doc.setDocDate(parsedDate);
        doc.setDeadline(parsedDeadline);
        doc.setRedHeaderOrg(cfg.getRedHeaderOrg());
        doc.setRemark(StringUtils.hasText(remark) ? remark.trim() : "线下拖拽上传自动编号归档");
        doc.setContent("");
        // 线下发函直接归档；线下收函（租户致函/行政收函）默认进入待处理，方便跟进复函或办结归档
        doc.setStatus(isIncoming(cat) ? ST_PENDING : ST_ARCHIVED);
        doc.setSignBy(currentOperator());
        doc.setSignTime(LocalDateTime.now());
        documentMapper.insert(doc);

        FileStorageService.StoredResult stored = storageService.store(file);
        SysFile sf = new SysFile();
        sf.setBizType(BIZ_TYPE_DOC);
        sf.setBizId(doc.getId());
        sf.setOriginalName(origName);
        sf.setStorePath(stored.storePath());
        sf.setUrl(stored.url());
        sf.setExt(stored.ext());
        sf.setContentType(stored.contentType());
        sf.setFileSize(stored.size());
        sysFileMapper.insert(sf);

        doc.setAttachmentCount(1);
        return Result.ok(doc);
    }

    @Operation(summary = "删除公文")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        documentMapper.deleteById(id);
        return Result.ok();
    }

    @Operation(summary = "核稿:草稿→待处理/核稿")
    @PostMapping("/{id}/review")
    public Result<Void> review(@PathVariable Long id) {
        int updated = documentMapper.update(null, new LambdaUpdateWrapper<Document>()
                .eq(Document::getId, id)
                .eq(Document::getStatus, ST_DRAFT)
                .set(Document::getStatus, ST_PENDING));
        if (updated == 0) {
            throw new BizException("当前状态不可执行该操作");
        }
        return Result.ok();
    }

    @Operation(summary = "签发生效:草稿/核稿直接→已签发")
    @PostMapping("/{id}/sign")
    public Result<Void> sign(@PathVariable Long id) {
        int updated = documentMapper.update(null, new LambdaUpdateWrapper<Document>()
                .eq(Document::getId, id)
                .in(Document::getStatus, ST_DRAFT, ST_PENDING)
                .set(Document::getStatus, ST_SIGNED)
                .set(Document::getSignBy, currentOperator())
                .set(Document::getSignTime, LocalDateTime.now()));
        if (updated == 0) {
            throw new BizException("当前状态不可执行签发操作");
        }
        return Result.ok();
    }

    @Operation(summary = "办结归档:待处理/已签发→已归档")
    @PostMapping("/{id}/archive")
    public Result<Void> archive(@PathVariable Long id) {
        int updated = documentMapper.update(null, new LambdaUpdateWrapper<Document>()
                .eq(Document::getId, id)
                .in(Document::getStatus, ST_DRAFT, ST_PENDING, ST_SIGNED)
                .set(Document::getStatus, ST_ARCHIVED));
        if (updated == 0) {
            throw new BizException("当前状态不可执行归档操作");
        }
        return Result.ok();
    }

    // ---- 红头与文号规则配置 ----

    @Operation(summary = "读取公文红头与文号规则配置")
    @GetMapping("/config")
    public Result<OaDocumentConfig> getConfig() {
        return Result.ok(loadOrDefaultConfig());
    }

    @Operation(summary = "保存公文红头与文号规则配置")
    @PutMapping("/config")
    public Result<OaDocumentConfig> saveConfig(@RequestBody OaDocumentConfig req) {
        if (req == null) throw new BizException("配置不能为空");
        List<OaDocumentConfig> list = configMapper.selectList(new LambdaQueryWrapper<OaDocumentConfig>().orderByAsc(OaDocumentConfig::getId));
        OaDocumentConfig target = list.isEmpty() ? new OaDocumentConfig() : list.get(0);
        target.setRedHeaderOrg(StringUtils.hasText(req.getRedHeaderOrg()) ? req.getRedHeaderOrg().trim() : DEFAULT_RED_HEADER);
        target.setSignOrg(StringUtils.hasText(req.getSignOrg()) ? req.getSignOrg().trim() : target.getRedHeaderOrg());
        target.setPrefixTenantOut(StringUtils.hasText(req.getPrefixTenantOut()) ? req.getPrefixTenantOut().trim() : "DP租发");
        target.setPrefixInternal(StringUtils.hasText(req.getPrefixInternal()) ? req.getPrefixInternal().trim() : "DP内通");
        target.setPrefixTenantIn(StringUtils.hasText(req.getPrefixTenantIn()) ? req.getPrefixTenantIn().trim() : "DP租函");
        target.setPrefixGovIn(StringUtils.hasText(req.getPrefixGovIn()) ? req.getPrefixGovIn().trim() : "DP政函");
        if (target.getId() == null) configMapper.insert(target);
        else configMapper.updateById(target);
        return Result.ok(target);
    }

    // ---- 固定模板库管理 ----

    @Operation(summary = "查询公文模板列表")
    @GetMapping("/templates")
    public Result<List<OaDocumentTemplate>> listTemplates(@RequestParam(required = false) String category) {
        return Result.ok(templateMapper.selectList(new LambdaQueryWrapper<OaDocumentTemplate>()
                .eq(StringUtils.hasText(category), OaDocumentTemplate::getCategory, category)
                .orderByAsc(OaDocumentTemplate::getCategory)
                .orderByAsc(OaDocumentTemplate::getSort)
                .orderByAsc(OaDocumentTemplate::getId)));
    }

    @Operation(summary = "新增公文模板")
    @PostMapping("/templates")
    public Result<OaDocumentTemplate> addTemplate(@RequestBody OaDocumentTemplate tpl) {
        validateTemplate(tpl);
        tpl.setId(null);
        if (tpl.getSort() == null) tpl.setSort(50);
        templateMapper.insert(tpl);
        return Result.ok(tpl);
    }

    @Operation(summary = "修改公文模板")
    @PutMapping("/templates")
    public Result<OaDocumentTemplate> updateTemplate(@RequestBody OaDocumentTemplate tpl) {
        if (tpl == null || tpl.getId() == null) throw new BizException("缺少模板ID");
        validateTemplate(tpl);
        templateMapper.updateById(tpl);
        return Result.ok(tpl);
    }

    @Operation(summary = "删除公文模板")
    @DeleteMapping("/templates/{id}")
    public Result<Void> deleteTemplate(@PathVariable Long id) {
        templateMapper.deleteById(id);
        return Result.ok();
    }

    // ---- 内部辅助 ----

    private void validateTemplate(OaDocumentTemplate tpl) {
        if (tpl == null || !StringUtils.hasText(tpl.getName())) throw new BizException("模板名称不能为空");
        if (!StringUtils.hasText(tpl.getTitleTemplate())) throw new BizException("默认标题不能为空");
        if (!StringUtils.hasText(tpl.getContentTemplate())) throw new BizException("正文模板不能为空");
        tpl.setCategory(Document.CAT_INTERNAL.equalsIgnoreCase(tpl.getCategory()) ? Document.CAT_INTERNAL : Document.CAT_TENANT_OUT);
    }

    synchronized String generateNextDocNo(String category, int year) {
        OaDocumentConfig cfg = loadOrDefaultConfig();
        String prefix = switch (category) {
            case Document.CAT_INTERNAL -> cfg.getPrefixInternal();
            case Document.CAT_TENANT_IN -> cfg.getPrefixTenantIn();
            case Document.CAT_GOV_IN -> cfg.getPrefixGovIn();
            default -> cfg.getPrefixTenantOut();
        };
        String marker = prefix + "〔" + year + "〕";
        List<Document> existing = documentMapper.selectList(new LambdaQueryWrapper<Document>()
                .likeRight(Document::getDocNo, marker));
        int maxSeq = 0;
        for (Document d : existing) {
            if (!StringUtils.hasText(d.getDocNo())) continue;
            Matcher m = SEQ_PATTERN.matcher(d.getDocNo().trim());
            if (m.find() && String.valueOf(year).equals(m.group(1))) {
                try {
                    int seq = Integer.parseInt(m.group(2));
                    if (seq > maxSeq) maxSeq = seq;
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return marker + String.format("%03d", maxSeq + 1) + "号";
    }

    private OaDocumentConfig loadOrDefaultConfig() {
        List<OaDocumentConfig> rows = configMapper.selectList(new LambdaQueryWrapper<OaDocumentConfig>().orderByAsc(OaDocumentConfig::getId));
        if (!rows.isEmpty()) return rows.get(0);
        OaDocumentConfig def = new OaDocumentConfig();
        def.setRedHeaderOrg(DEFAULT_RED_HEADER);
        def.setSignOrg(DEFAULT_RED_HEADER);
        def.setPrefixTenantOut("DP租发");
        def.setPrefixInternal("DP内通");
        def.setPrefixTenantIn("DP租函");
        def.setPrefixGovIn("DP政函");
        return def;
    }

    private void fillAttachmentCounts(List<Document> records) {
        if (records == null || records.isEmpty()) return;
        List<Long> ids = records.stream().map(Document::getId).filter(Objects::nonNull).toList();
        if (ids.isEmpty()) return;
        List<SysFile> files = sysFileMapper.selectList(new LambdaQueryWrapper<SysFile>()
                .eq(SysFile::getBizType, BIZ_TYPE_DOC)
                .in(SysFile::getBizId, ids));
        Map<Long, Integer> cnt = new HashMap<>();
        for (SysFile f : files) {
            if (f.getBizId() != null) cnt.merge(f.getBizId(), 1, Integer::sum);
        }
        for (Document d : records) {
            d.setAttachmentCount(cnt.getOrDefault(d.getId(), 0));
        }
    }

    private static String normalizeCategory(String category) {
        return normalizeCategory(category, null);
    }

    private static String normalizeCategory(String category, String docType) {
        if (StringUtils.hasText(category)) {
            String c = category.trim().toUpperCase(Locale.ROOT);
            if (Document.CAT_TENANT_OUT.equals(c) || Document.CAT_INTERNAL.equals(c)
                    || Document.CAT_TENANT_IN.equals(c) || Document.CAT_GOV_IN.equals(c)) {
                return c;
            }
        }
        return "收文".equals(docType) ? Document.CAT_TENANT_IN : Document.CAT_TENANT_OUT;
    }

    private static boolean isIncoming(String cat) {
        return Document.CAT_TENANT_IN.equals(cat) || Document.CAT_GOV_IN.equals(cat);
    }

    private static String stripExtension(String name) {
        if (!StringUtils.hasText(name)) return "";
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot).trim() : name.trim();
    }

    private static LocalDate parseDateOrDefault(String s, LocalDate def) {
        LocalDate d = parseDateOrNull(s);
        return d != null ? d : def;
    }

    private static LocalDate parseDateOrNull(String s) {
        if (!StringUtils.hasText(s)) return null;
        try {
            return LocalDate.parse(s.trim().substring(0, Math.min(10, s.trim().length())));
        } catch (Exception e) {
            return null;
        }
    }

    private static String currentOperator() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && StringUtils.hasText(auth.getName()) && !"anonymousUser".equals(auth.getName())) {
            return auth.getName();
        }
        return "admin";
    }
}
