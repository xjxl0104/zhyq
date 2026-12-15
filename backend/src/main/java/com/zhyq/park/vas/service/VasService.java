package com.zhyq.park.vas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.energy.entity.FeePeriod;
import com.zhyq.park.energy.mapper.FeePeriodMapper;
import com.zhyq.park.vas.entity.VasMonthlyRecord;
import com.zhyq.park.vas.entity.VasProject;
import com.zhyq.park.vas.mapper.VasMonthlyRecordMapper;
import com.zhyq.park.vas.mapper.VasProjectMapper;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 园区增值（多种经营/增值创收）核心服务：
 * 1) 可自由扩展的项目目录（预置 13 项，支持任意增删改）；
 * 2) 轻量月度看板数据汇集（外部系统月报 + 光伏电费差价自动同步 + 外部 API 推送）；
 * 3) 年度/月度经营看板聚合、单项目下钻与 Excel 导出。
 */
@Service
@RequiredArgsConstructor
public class VasService {

    private static final Set<String> VALID_CATEGORIES = Set.of(
            VasProject.CAT_VENUE, VasProject.CAT_TRAFFIC, VasProject.CAT_ENERGY_SPREAD,
            VasProject.CAT_COMMISSION, VasProject.CAT_OTHER);
    private static final Set<String> VALID_SOURCES = Set.of(
            VasProject.SRC_EXTERNAL_MANUAL, VasProject.SRC_INTERNAL_SOLAR, VasProject.SRC_EXTERNAL_API);
    private static final Set<String> VALID_STATUSES = Set.of(
            VasProject.ST_ACTIVE, VasProject.ST_VACANT, VasProject.ST_DISABLED);

    private final VasProjectMapper projectMapper;
    private final VasMonthlyRecordMapper recordMapper;

    @Autowired(required = false)
    private FeePeriodMapper feePeriodMapper;

    public record RecordInput(Long projectId, BigDecimal revenue, BigDecimal cost,
                              BigDecimal metricValue, String sourceType, String remark) {}

    public record MonthlySheetRow(Long projectId, String code, String name, String category,
                                  String dataSource, String opStatus, String partnerName,
                                  String metricLabel, String metricUnit, BigDecimal annualTarget,
                                  Long recordId, String period, BigDecimal revenue, BigDecimal cost,
                                  BigDecimal netProfit, BigDecimal metricValue, String sourceType, String remark) {}

    public record MonthPoint(String period, String label, BigDecimal revenue, BigDecimal cost, BigDecimal netProfit) {}

    public record ProjectRank(Long projectId, String code, String name, String category,
                              String dataSource, String opStatus, String partnerName,
                              String contractNo, LocalDate contractStart, LocalDate contractEnd,
                              BigDecimal contractAmount, String billingTerms, String contactName, String contactPhone,
                              String metricLabel, String metricUnit,
                              BigDecimal revenue, BigDecimal cost, BigDecimal netProfit,
                              BigDecimal sharePct, BigDecimal annualTarget, BigDecimal targetRate,
                              BigDecimal metricValue, String remark) {}

    public record DashboardSummary(int year, String month,
                                   BigDecimal totalRevenue, BigDecimal totalCost, BigDecimal totalNetProfit,
                                   BigDecimal totalTarget, BigDecimal targetRate,
                                   int totalProjects, int activeCount, int vacantCount, int disabledCount) {}

    public record DashboardView(DashboardSummary summary, List<MonthPoint> monthlySeries,
                                List<ProjectRank> projectBreakdown, List<VasProject> vacantProjects) {}

    // ------------------------------------------------------------------ 项目目录

    public List<VasProject> listProjects(boolean includeDisabled) {
        LambdaQueryWrapper<VasProject> qw = new LambdaQueryWrapper<VasProject>()
                .ne(!includeDisabled, VasProject::getOpStatus, VasProject.ST_DISABLED)
                .orderByAsc(VasProject::getSortOrder)
                .orderByAsc(VasProject::getId);
        return projectMapper.selectList(qw);
    }

    @Transactional(rollbackFor = Exception.class)
    public VasProject saveProject(VasProject input) {
        if (input == null || !StringUtils.hasText(input.getName())) {
            throw new BizException("请填写增值项目名称");
        }
        String name = input.getName().trim();
        String category = StringUtils.hasText(input.getCategory()) ? input.getCategory().trim().toUpperCase() : VasProject.CAT_OTHER;
        if (!VALID_CATEGORIES.contains(category)) {
            category = VasProject.CAT_OTHER;
        }
        String dataSource = StringUtils.hasText(input.getDataSource()) ? input.getDataSource().trim().toUpperCase() : VasProject.SRC_EXTERNAL_MANUAL;
        if (!VALID_SOURCES.contains(dataSource)) {
            dataSource = VasProject.SRC_EXTERNAL_MANUAL;
        }
        String opStatus = StringUtils.hasText(input.getOpStatus()) ? input.getOpStatus().trim().toUpperCase() : VasProject.ST_ACTIVE;
        if (!VALID_STATUSES.contains(opStatus)) {
            opStatus = VasProject.ST_ACTIVE;
        }
        BigDecimal annualTarget = nz(input.getAnnualTarget()).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);

        VasProject entity;
        if (input.getId() != null) {
            entity = projectMapper.selectById(input.getId());
            if (entity == null) {
                throw new BizException("增值项目不存在: " + input.getId());
            }
        } else {
            entity = new VasProject();
            entity.setCode(StringUtils.hasText(input.getCode()) ? input.getCode().trim() : nextCode());
        }
        if (StringUtils.hasText(input.getCode())) {
            entity.setCode(input.getCode().trim());
        }
        entity.setName(name);
        entity.setCategory(category);
        entity.setDataSource(dataSource);
        entity.setOpStatus(opStatus);
        entity.setPartnerName(trimToNull(input.getPartnerName()));
        entity.setContractNo(trimToNull(input.getContractNo()));
        entity.setContractStart(input.getContractStart());
        entity.setContractEnd(input.getContractEnd());
        entity.setContractAmount(input.getContractAmount() == null ? null : input.getContractAmount().max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP));
        entity.setBillingTerms(trimToNull(input.getBillingTerms()));
        entity.setContactName(trimToNull(input.getContactName()));
        entity.setContactPhone(trimToNull(input.getContactPhone()));
        entity.setMetricLabel(trimToNull(input.getMetricLabel()));
        entity.setMetricUnit(trimToNull(input.getMetricUnit()));
        entity.setAnnualTarget(annualTarget);
        entity.setSortOrder(input.getSortOrder() != null ? input.getSortOrder()
                : (entity.getSortOrder() != null ? entity.getSortOrder() : nextSortOrder()));
        entity.setRemark(trimToNull(input.getRemark()));

        if (entity.getId() == null) {
            projectMapper.insert(entity);
        } else {
            projectMapper.updateById(entity);
        }
        return entity;
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteProject(Long id) {
        if (id == null) return;
        projectMapper.deleteById(id);
        recordMapper.delete(new LambdaQueryWrapper<VasMonthlyRecord>().eq(VasMonthlyRecord::getProjectId, id));
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteRecord(Long id) {
        if (id == null) return;
        recordMapper.deleteById(id);
    }

    // ------------------------------------------------------------------ 月度填报

    public List<MonthlySheetRow> monthlySheet(String period) {
        YearMonth ym = parsePeriod(period);
        String p = ym.toString();
        List<VasProject> projects = listProjects(false);
        Map<Long, VasMonthlyRecord> byProj = new LinkedHashMap<>();
        if (!projects.isEmpty()) {
            List<VasMonthlyRecord> recs = recordMapper.selectList(new LambdaQueryWrapper<VasMonthlyRecord>()
                    .eq(VasMonthlyRecord::getPeriod, p)
                    .orderByAsc(VasMonthlyRecord::getId));
            for (VasMonthlyRecord r : recs) {
                byProj.put(r.getProjectId(), r);
            }
        }
        List<MonthlySheetRow> out = new ArrayList<>();
        for (VasProject proj : projects) {
            VasMonthlyRecord r = byProj.get(proj.getId());
            BigDecimal rev = r != null ? nz(r.getRevenue()) : BigDecimal.ZERO;
            BigDecimal cost = r != null ? nz(r.getCost()) : BigDecimal.ZERO;
            BigDecimal net = r != null ? nz(r.getNetProfit()) : rev.subtract(cost);
            out.add(new MonthlySheetRow(
                    proj.getId(), proj.getCode(), proj.getName(), proj.getCategory(),
                    proj.getDataSource(), proj.getOpStatus(), proj.getPartnerName(),
                    proj.getMetricLabel(), proj.getMetricUnit(), nz(proj.getAnnualTarget()),
                    r != null ? r.getId() : null, p, rev, cost, net,
                    r != null ? r.getMetricValue() : null,
                    r != null ? r.getSourceType() : VasMonthlyRecord.SOURCE_MANUAL,
                    r != null ? r.getRemark() : null));
        }
        return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public int saveMonthlyBatch(String period, List<RecordInput> inputs) {
        String p = parsePeriod(period).toString();
        if (inputs == null || inputs.isEmpty()) {
            return 0;
        }
        int saved = 0;
        for (RecordInput in : inputs) {
            if (in == null || in.projectId() == null) {
                continue;
            }
            VasProject proj = projectMapper.selectById(in.projectId());
            if (proj == null) {
                throw new BizException("增值项目不存在: " + in.projectId());
            }
            BigDecimal rev = nz(in.revenue()).setScale(2, RoundingMode.HALF_UP);
            BigDecimal cost = nz(in.cost()).setScale(2, RoundingMode.HALF_UP);
            BigDecimal net = rev.subtract(cost).setScale(2, RoundingMode.HALF_UP);
            BigDecimal metric = in.metricValue() == null ? null : in.metricValue().setScale(2, RoundingMode.HALF_UP);
            String srcType = StringUtils.hasText(in.sourceType()) ? in.sourceType().trim().toUpperCase() : VasMonthlyRecord.SOURCE_MANUAL;

            VasMonthlyRecord existed = recordMapper.selectOne(new LambdaQueryWrapper<VasMonthlyRecord>()
                    .eq(VasMonthlyRecord::getProjectId, in.projectId())
                    .eq(VasMonthlyRecord::getPeriod, p)
                    .orderByDesc(VasMonthlyRecord::getId)
                    .last("LIMIT 1"));
            VasMonthlyRecord r = existed != null ? existed : new VasMonthlyRecord();
            r.setProjectId(in.projectId());
            r.setPeriod(p);
            r.setRevenue(rev);
            r.setCost(cost);
            r.setNetProfit(net);
            r.setMetricValue(metric);
            r.setSourceType(srcType);
            r.setRemark(trimToNull(in.remark()));
            if (existed == null) {
                recordMapper.insert(r);
            } else {
                recordMapper.updateById(r);
            }
            saved++;
        }
        return saved;
    }

    /**
     * 一键从水电费账期（eng_fee_period）同步当月「光伏电费差价」数据：
     * 收入 = 光伏用电量 × 综合电价（或南网单价）；成本 = 光伏用电量 × 光伏单价；净收益 = 收入 − 成本。
     */
    @Transactional(rollbackFor = Exception.class)
    public VasMonthlyRecord syncSolarSpread(String period) {
        String p = parsePeriod(period).toString();
        if (feePeriodMapper == null) {
            throw new BizException("水电账期服务未就绪");
        }
        FeePeriod fp = feePeriodMapper.selectOne(new LambdaQueryWrapper<FeePeriod>()
                .eq(FeePeriod::getPeriod, p).last("LIMIT 1"));
        if (fp == null) {
            throw new BizException("水电费模块尚未创建「" + p + "」账期，请先在水电及垃圾费中录入当月光伏用电数据");
        }
        VasProject solarProj = projectMapper.selectOne(new LambdaQueryWrapper<VasProject>()
                .eq(VasProject::getDataSource, VasProject.SRC_INTERNAL_SOLAR)
                .ne(VasProject::getOpStatus, VasProject.ST_DISABLED)
                .orderByAsc(VasProject::getId)
                .last("LIMIT 1"));
        if (solarProj == null) {
            throw new BizException("未找到数据源为「水电账期光伏差价」的增值项目，请在项目目录中配置");
        }
        BigDecimal solarUsage = nz(fp.getElectricSolarUsage());
        BigDecimal sellPrice = fp.getElectricPrice() != null && fp.getElectricPrice().signum() > 0
                ? fp.getElectricPrice()
                : nz(fp.getElectricGridPrice());
        BigDecimal solarCostPrice = fp.getElectricSolarPrice() != null ? fp.getElectricSolarPrice() : sellPrice;

        BigDecimal revenue = solarUsage.multiply(sellPrice).setScale(2, RoundingMode.HALF_UP);
        BigDecimal cost = solarUsage.multiply(solarCostPrice).setScale(2, RoundingMode.HALF_UP);
        String remark = String.format("同步水电账期 %s：光伏 %s 度，结算单价 ¥%s，光伏成本单价 ¥%s",
                p, solarUsage.stripTrailingZeros().toPlainString(),
                sellPrice.stripTrailingZeros().toPlainString(),
                solarCostPrice.stripTrailingZeros().toPlainString());

        saveMonthlyBatch(p, List.of(new RecordInput(
                solarProj.getId(), revenue, cost, solarUsage, VasMonthlyRecord.SOURCE_AUTO_SOLAR, remark)));
        return recordMapper.selectOne(new LambdaQueryWrapper<VasMonthlyRecord>()
                .eq(VasMonthlyRecord::getProjectId, solarProj.getId())
                .eq(VasMonthlyRecord::getPeriod, p)
                .orderByDesc(VasMonthlyRecord::getId)
                .last("LIMIT 1"));
    }

    /** 预留给外部独立系统（小卖部/停车场/地磅/充电桩）按项目编码推送月度汇总数据 */
    @Transactional(rollbackFor = Exception.class)
    public VasMonthlyRecord syncByProjectCode(String projectCode, String period,
                                              BigDecimal revenue, BigDecimal cost,
                                              BigDecimal metricValue, String remark) {
        if (!StringUtils.hasText(projectCode)) {
            throw new BizException("请提供项目编码 projectCode");
        }
        VasProject proj = projectMapper.selectOne(new LambdaQueryWrapper<VasProject>()
                .eq(VasProject::getCode, projectCode.trim()).last("LIMIT 1"));
        if (proj == null) {
            throw new BizException("未找到编码为「" + projectCode + "」的增值项目");
        }
        String p = parsePeriod(period).toString();
        saveMonthlyBatch(p, List.of(new RecordInput(
                proj.getId(), revenue, cost, metricValue, VasMonthlyRecord.SOURCE_API, remark)));
        return recordMapper.selectOne(new LambdaQueryWrapper<VasMonthlyRecord>()
                .eq(VasMonthlyRecord::getProjectId, proj.getId())
                .eq(VasMonthlyRecord::getPeriod, p)
                .orderByDesc(VasMonthlyRecord::getId)
                .last("LIMIT 1"));
    }

    // ------------------------------------------------------------------ 看板聚合

    public DashboardView dashboard(int year, String month) {
        if (year < 2000 || year > 2100) {
            throw new BizException("年份不合法");
        }
        String filterMonth = StringUtils.hasText(month) ? parsePeriod(month).toString() : null;
        List<VasProject> allProjects = listProjects(true);
        int activeCount = 0;
        int vacantCount = 0;
        int disabledCount = 0;
        BigDecimal totalTarget = BigDecimal.ZERO;
        List<VasProject> vacantProjects = new ArrayList<>();
        for (VasProject p : allProjects) {
            if (VasProject.ST_ACTIVE.equals(p.getOpStatus())) {
                activeCount++;
                totalTarget = totalTarget.add(nz(p.getAnnualTarget()));
            } else if (VasProject.ST_VACANT.equals(p.getOpStatus())) {
                vacantCount++;
                vacantProjects.add(p);
                totalTarget = totalTarget.add(nz(p.getAnnualTarget()));
            } else {
                disabledCount++;
            }
        }

        String from = year + "-01";
        String to = year + "-12";
        List<VasMonthlyRecord> yearRecords = recordMapper.selectList(new LambdaQueryWrapper<VasMonthlyRecord>()
                .ge(VasMonthlyRecord::getPeriod, from)
                .le(VasMonthlyRecord::getPeriod, to));

        // 12 个月趋势序列（始终展示全年 1~12 月趋势）
        Map<String, BigDecimal> mRev = new LinkedHashMap<>();
        Map<String, BigDecimal> mCost = new LinkedHashMap<>();
        Map<String, BigDecimal> mNet = new LinkedHashMap<>();
        for (int m = 1; m <= 12; m++) {
            String key = String.format("%04d-%02d", year, m);
            mRev.put(key, BigDecimal.ZERO);
            mCost.put(key, BigDecimal.ZERO);
            mNet.put(key, BigDecimal.ZERO);
        }
        for (VasMonthlyRecord r : yearRecords) {
            if (mRev.containsKey(r.getPeriod())) {
                mRev.merge(r.getPeriod(), nz(r.getRevenue()), BigDecimal::add);
                mCost.merge(r.getPeriod(), nz(r.getCost()), BigDecimal::add);
                mNet.merge(r.getPeriod(), nz(r.getNetProfit()), BigDecimal::add);
            }
        }
        List<MonthPoint> series = new ArrayList<>(12);
        for (int m = 1; m <= 12; m++) {
            String key = String.format("%04d-%02d", year, m);
            series.add(new MonthPoint(key, m + "月",
                    mRev.get(key).setScale(2, RoundingMode.HALF_UP),
                    mCost.get(key).setScale(2, RoundingMode.HALF_UP),
                    mNet.get(key).setScale(2, RoundingMode.HALF_UP)));
        }

        // 按项目聚合（若选了具体月份，则按当月聚合；否则按全年累计聚合）
        Map<Long, BigDecimal> pRev = new LinkedHashMap<>();
        Map<Long, BigDecimal> pCost = new LinkedHashMap<>();
        Map<Long, BigDecimal> pNet = new LinkedHashMap<>();
        Map<Long, BigDecimal> pMetric = new LinkedHashMap<>();
        BigDecimal totalRevenue = BigDecimal.ZERO;
        BigDecimal totalCost = BigDecimal.ZERO;
        BigDecimal totalNet = BigDecimal.ZERO;

        for (VasMonthlyRecord r : yearRecords) {
            if (filterMonth != null && !filterMonth.equals(r.getPeriod())) {
                continue;
            }
            BigDecimal rev = nz(r.getRevenue());
            BigDecimal cost = nz(r.getCost());
            BigDecimal net = nz(r.getNetProfit());
            pRev.merge(r.getProjectId(), rev, BigDecimal::add);
            pCost.merge(r.getProjectId(), cost, BigDecimal::add);
            pNet.merge(r.getProjectId(), net, BigDecimal::add);
            if (r.getMetricValue() != null) {
                pMetric.merge(r.getProjectId(), r.getMetricValue(), BigDecimal::add);
            }
            totalRevenue = totalRevenue.add(rev);
            totalCost = totalCost.add(cost);
            totalNet = totalNet.add(net);
        }

        List<ProjectRank> breakdown = new ArrayList<>();
        for (VasProject p : allProjects) {
            if (VasProject.ST_DISABLED.equals(p.getOpStatus()) && !pRev.containsKey(p.getId())) {
                continue;
            }
            BigDecimal rev = pRev.getOrDefault(p.getId(), BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
            BigDecimal cost = pCost.getOrDefault(p.getId(), BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
            BigDecimal net = pNet.getOrDefault(p.getId(), BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
            BigDecimal sharePct = totalRevenue.signum() > 0
                    ? rev.multiply(BigDecimal.valueOf(100)).divide(totalRevenue, 2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;
            BigDecimal target = nz(p.getAnnualTarget());
            BigDecimal targetRate = target.signum() > 0
                    ? rev.multiply(BigDecimal.valueOf(100)).divide(target, 2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;
            breakdown.add(new ProjectRank(
                    p.getId(), p.getCode(), p.getName(), p.getCategory(),
                    p.getDataSource(), p.getOpStatus(), p.getPartnerName(),
                    p.getContractNo(), p.getContractStart(), p.getContractEnd(),
                    p.getContractAmount(), p.getBillingTerms(), p.getContactName(), p.getContactPhone(),
                    p.getMetricLabel(), p.getMetricUnit(),
                    rev, cost, net, sharePct, target, targetRate,
                    pMetric.get(p.getId()), p.getRemark()));
        }
        breakdown.sort(Comparator.comparing(ProjectRank::revenue).reversed()
                .thenComparing(ProjectRank::code));

        BigDecimal overallTargetRate = totalTarget.signum() > 0
                ? totalRevenue.multiply(BigDecimal.valueOf(100)).divide(totalTarget, 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        DashboardSummary summary = new DashboardSummary(
                year, filterMonth,
                totalRevenue.setScale(2, RoundingMode.HALF_UP),
                totalCost.setScale(2, RoundingMode.HALF_UP),
                totalNet.setScale(2, RoundingMode.HALF_UP),
                totalTarget.setScale(2, RoundingMode.HALF_UP),
                overallTargetRate,
                allProjects.size(), activeCount, vacantCount, disabledCount);
        return new DashboardView(summary, series, breakdown, vacantProjects);
    }

    public List<VasMonthlyRecord> projectHistory(Long projectId, int year) {
        if (projectId == null) return List.of();
        return recordMapper.selectList(new LambdaQueryWrapper<VasMonthlyRecord>()
                .eq(VasMonthlyRecord::getProjectId, projectId)
                .ge(VasMonthlyRecord::getPeriod, year + "-01")
                .le(VasMonthlyRecord::getPeriod, year + "-12")
                .orderByAsc(VasMonthlyRecord::getPeriod));
    }

    // ------------------------------------------------------------------ Excel 导出

    public byte[] exportExcel(int year) {
        DashboardView view = dashboard(year, null);
        List<VasMonthlyRecord> yearRecords = recordMapper.selectList(new LambdaQueryWrapper<VasMonthlyRecord>()
                .ge(VasMonthlyRecord::getPeriod, year + "-01")
                .le(VasMonthlyRecord::getPeriod, year + "-12")
                .orderByAsc(VasMonthlyRecord::getPeriod)
                .orderByAsc(VasMonthlyRecord::getProjectId));
        Map<Long, VasProject> projMap = new LinkedHashMap<>();
        for (VasProject p : listProjects(true)) {
            projMap.put(p.getId(), p);
        }

        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle headStyle = wb.createCellStyle();
            Font bold = wb.createFont();
            bold.setBold(true);
            headStyle.setFont(bold);

            // Sheet 1: 年度汇总
            Sheet s1 = wb.createSheet(year + "年增值汇总");
            String[] h1 = {"编码", "增值项目", "分类", "经营状态", "合作方/系统", "全年收入(元)", "全年成本(元)", "全年净收益(元)", "创收占比(%)", "年度目标(元)", "完成率(%)"};
            writeHeader(s1, h1, headStyle);
            int r1 = 1;
            for (ProjectRank p : view.projectBreakdown()) {
                Row row = s1.createRow(r1++);
                row.createCell(0).setCellValue(str(p.code()));
                row.createCell(1).setCellValue(str(p.name()));
                row.createCell(2).setCellValue(categoryLabel(p.category()));
                row.createCell(3).setCellValue(statusLabel(p.opStatus()));
                row.createCell(4).setCellValue(str(p.partnerName()));
                row.createCell(5).setCellValue(nz(p.revenue()).doubleValue());
                row.createCell(6).setCellValue(nz(p.cost()).doubleValue());
                row.createCell(7).setCellValue(nz(p.netProfit()).doubleValue());
                row.createCell(8).setCellValue(nz(p.sharePct()).doubleValue());
                row.createCell(9).setCellValue(nz(p.annualTarget()).doubleValue());
                row.createCell(10).setCellValue(nz(p.targetRate()).doubleValue());
            }
            Row sumRow = s1.createRow(r1);
            sumRow.createCell(0).setCellValue("合计");
            sumRow.createCell(5).setCellValue(nz(view.summary().totalRevenue()).doubleValue());
            sumRow.createCell(6).setCellValue(nz(view.summary().totalCost()).doubleValue());
            sumRow.createCell(7).setCellValue(nz(view.summary().totalNetProfit()).doubleValue());
            sumRow.createCell(9).setCellValue(nz(view.summary().totalTarget()).doubleValue());
            sumRow.createCell(10).setCellValue(nz(view.summary().targetRate()).doubleValue());

            // Sheet 2: 月度明细
            Sheet s2 = wb.createSheet(year + "年月度明细");
            String[] h2 = {"月份", "编码", "增值项目", "本月收入(元)", "本月成本(元)", "本月净收益(元)", "业务指标", "数据来源", "备注"};
            writeHeader(s2, h2, headStyle);
            int r2 = 1;
            for (VasMonthlyRecord rec : yearRecords) {
                VasProject proj = projMap.get(rec.getProjectId());
                Row row = s2.createRow(r2++);
                row.createCell(0).setCellValue(str(rec.getPeriod()));
                row.createCell(1).setCellValue(proj != null ? str(proj.getCode()) : "");
                row.createCell(2).setCellValue(proj != null ? str(proj.getName()) : ("#" + rec.getProjectId()));
                row.createCell(3).setCellValue(nz(rec.getRevenue()).doubleValue());
                row.createCell(4).setCellValue(nz(rec.getCost()).doubleValue());
                row.createCell(5).setCellValue(nz(rec.getNetProfit()).doubleValue());
                String metricStr = rec.getMetricValue() == null ? ""
                        : rec.getMetricValue().stripTrailingZeros().toPlainString()
                        + (proj != null && StringUtils.hasText(proj.getMetricUnit()) ? proj.getMetricUnit() : "");
                row.createCell(6).setCellValue(metricStr);
                row.createCell(7).setCellValue(str(rec.getSourceType()));
                row.createCell(8).setCellValue(str(rec.getRemark()));
            }
            wb.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new BizException("导出园区增值汇总表失败: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ 工具方法

    private String nextCode() {
        long count = projectMapper.selectCount(new LambdaQueryWrapper<>());
        int seq = (int) count + 1;
        String code = String.format("VAS-%02d", seq);
        while (projectMapper.selectCount(new LambdaQueryWrapper<VasProject>().eq(VasProject::getCode, code)) > 0) {
            code = String.format("VAS-%02d", ++seq);
        }
        return code;
    }

    private int nextSortOrder() {
        List<VasProject> all = projectMapper.selectList(new LambdaQueryWrapper<VasProject>()
                .orderByDesc(VasProject::getSortOrder).last("LIMIT 1"));
        return all.isEmpty() || all.get(0).getSortOrder() == null ? 10 : all.get(0).getSortOrder() + 10;
    }

    private static void writeHeader(Sheet sheet, String[] cols, CellStyle style) {
        Row head = sheet.createRow(0);
        for (int i = 0; i < cols.length; i++) {
            Cell c = head.createCell(i);
            c.setCellValue(cols[i]);
            c.setCellStyle(style);
            sheet.setColumnWidth(i, 4200);
        }
    }

    private static String categoryLabel(String cat) {
        if (cat == null) return "其他";
        return switch (cat) {
            case VasProject.CAT_VENUE -> "场地承包";
            case VasProject.CAT_TRAFFIC -> "流量/计量分成";
            case VasProject.CAT_ENERGY_SPREAD -> "能源差价";
            case VasProject.CAT_COMMISSION -> "佣金/服务";
            default -> "其他";
        };
    }

    private static String statusLabel(String st) {
        if (st == null) return "在营";
        return switch (st) {
            case VasProject.ST_VACANT -> "空置待招";
            case VasProject.ST_DISABLED -> "已停用";
            default -> "在营";
        };
    }

    private static YearMonth parsePeriod(String period) {
        try {
            return YearMonth.parse(period);
        } catch (Exception e) {
            throw new BizException("月份格式应为 yyyy-MM，如 " + YearMonth.now());
        }
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static String trimToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static String str(String v) {
        return v == null ? "" : v;
    }
}
