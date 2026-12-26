package com.zhyq.park.energy.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.energy.entity.FeeNotice;
import com.zhyq.park.energy.entity.FeeNoticeItem;
import com.zhyq.park.energy.entity.FeePeriod;
import com.zhyq.park.energy.entity.FeeSnapshot;
import com.zhyq.park.energy.entity.Meter;
import com.zhyq.park.energy.entity.MeterLink;
import com.zhyq.park.energy.entity.Reading;
import com.zhyq.park.energy.mapper.FeeNoticeItemMapper;
import com.zhyq.park.energy.mapper.FeeNoticeMapper;
import com.zhyq.park.energy.mapper.FeePeriodMapper;
import com.zhyq.park.energy.mapper.FeeSnapshotMapper;
import com.zhyq.park.energy.mapper.MeterLinkMapper;
import com.zhyq.park.energy.mapper.MeterMapper;
import com.zhyq.park.energy.mapper.ReadingMapper;
import com.zhyq.park.energy.service.FeeNoticeCalculator.NoticeBatch;
import com.zhyq.park.energy.service.FeeNoticeCalculator.SheetRow;
import com.zhyq.park.energy.service.FeeNoticeCalculator.UtilityResult;
import com.zhyq.park.finance.entity.Bill;
import com.zhyq.park.finance.mapper.BillMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 月度缴费账期:录总量 → 录读数 → 生成通知单 → 确认出账。
 *
 * <p>算法在 {@link FeeNoticeCalculator},这里只管取数、落库与状态流转。</p>
 */
@Service
@RequiredArgsConstructor
public class FeeNoticeService {

    private static final String FEE_TYPE_ENERGY = "能源费";
    private static final String DEFAULT_PARK = "DIPARK数智云仓产业园";

    private final FeePeriodMapper periodMapper;
    private final FeeNoticeMapper noticeMapper;
    private final FeeNoticeItemMapper itemMapper;
    private final MeterMapper meterMapper;
    private final ReadingMapper readingMapper;
    private final BillMapper billMapper;
    private final JdbcTemplate jdbc;
    private final FeeSnapshotMapper snapshotMapper;
    private final ObjectMapper objectMapper;
    private final FeeNoticePaymentService payments;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private NoticeHeaderProfileService headerProfiles;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private PaymentSummaryAndCarryoverService paymentSummaryService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private MeterLinkMapper meterLinkMapper;

    /** 一种能源的工作表:行 + 汇总 + 生效的表计关联规则,给 电费 / 水费 页面 */
    public record Sheet(FeePeriod period, String energyType, BigDecimal total, String totalSource,
                        BigDecimal submeterUsage, BigDecimal publicUsage, BigDecimal shareBase,
                        BigDecimal price, BigDecimal totalFee, List<SheetRow> rows, List<String> warnings,
                        List<MeterLink> meterLinks) {
        public Sheet {
            meterLinks = meterLinks == null ? List.of() : meterLinks;
        }

        public Sheet(FeePeriod period, String energyType, BigDecimal total, String totalSource,
                     BigDecimal submeterUsage, BigDecimal publicUsage, BigDecimal shareBase,
                     BigDecimal price, BigDecimal totalFee, List<SheetRow> rows, List<String> warnings) {
            this(period, energyType, total, totalSource, submeterUsage, publicUsage, shareBase,
                    price, totalFee, rows, warnings, List.of());
        }
    }

    /** 垃圾费工作表的一行 = 一个单元 */
    public record GarbageRow(String unit, String floorKey, String tenantName, boolean sharePublic,
                             BigDecimal leaseArea, BigDecimal ratio, BigDecimal domesticFee,
                             BigDecimal industrialFee, List<Long> meterIds, Boolean occupied) {
        public GarbageRow {
            occupied = occupied == null ? Boolean.TRUE : occupied;
        }

        public GarbageRow(String unit, String floorKey, String tenantName, boolean sharePublic,
                          BigDecimal leaseArea, BigDecimal ratio, BigDecimal domesticFee,
                          BigDecimal industrialFee, List<Long> meterIds) {
            this(unit, floorKey, tenantName, sharePublic, leaseArea, ratio, domesticFee, industrialFee, meterIds, Boolean.TRUE);
        }
    }

    public record GarbageSheet(FeePeriod period, BigDecimal totalLeaseArea, List<GarbageRow> rows) {}

    public record ReadingInput(Long meterId, BigDecimal prevReading, BigDecimal currReading) {}

    public record GenerateResult(FeePeriod period, List<FeeNotice> notices, List<String> warnings) {}

    // ------------------------------------------------------------------ 账期

    /** 取某月账期,没有就建一条,单价与抬头沿用最近一个账期 */
    @Transactional(rollbackFor = Exception.class)
    public FeePeriod open(String period, Long ignoredProjectId) {
        return decorate(openRaw(period));
    }

    private FeePeriod openRaw(String period) {
        // 园区只有一个,账期按月唯一;表计表里 project_id 历史上没统一填,这里不按项目过滤
        Long projectId = null;
        YearMonth ym = parse(period);
        FeePeriod existed = periodMapper.selectOne(new LambdaQueryWrapper<FeePeriod>()
                .eq(FeePeriod::getPeriod, ym.toString())
                .last("LIMIT 1"));
        if (existed != null) {
            LocalDate today = LocalDate.now();
            if (FeePeriod.ST_DRAFT.equals(existed.getStatus())
                    && existed.getGeneratedTime() == null
                    && !today.equals(existed.getIssueDate())) {
                existed.setIssueDate(today);
                periodMapper.update(null, new LambdaUpdateWrapper<FeePeriod>()
                        .eq(FeePeriod::getId, existed.getId())
                        .set(FeePeriod::getIssueDate, today));
            }
            return existed;
        }
        FeePeriod latest = periodMapper.selectOne(new LambdaQueryWrapper<FeePeriod>()
                .orderByDesc(FeePeriod::getPeriod).last("LIMIT 1"));
        FeePeriod p = new FeePeriod();
        p.setProjectId(projectId);
        p.setPeriod(ym.toString());
        p.setPeriodStart(ym.atDay(1));
        p.setPeriodEnd(ym.atEndOfMonth());
        p.setStatus(FeePeriod.ST_DRAFT);
        p.setIssueDate(LocalDate.now());
        p.setDueDate(LocalDate.now().plusDays(7));
        p.setElectricGridUsage(BigDecimal.ZERO);
        p.setElectricSolarUsage(BigDecimal.ZERO);
        p.setDomesticGarbageAmount(BigDecimal.ZERO);
        p.setIndustrialGarbageAmount(BigDecimal.ZERO);
        if (latest != null) {
            p.setParkName(latest.getParkName());
            p.setNoticePrefix(latest.getNoticePrefix());
            p.setElectricGridPrice(latest.getElectricGridPrice() != null ? latest.getElectricGridPrice() : latest.getElectricPrice());
            p.setElectricSolarPrice(latest.getElectricSolarPrice() != null ? latest.getElectricSolarPrice() : latest.getElectricPrice());
            p.setElectricPrice(latest.getElectricPrice());
            p.setWaterMainPrevReading(latest.getWaterMainCurrReading());
            p.setWaterPrice(latest.getWaterPrice());
            p.setDomesticGarbageNote(latest.getDomesticGarbageNote());
            p.setIndustrialGarbageNote(latest.getIndustrialGarbageNote());
            p.setContactName(latest.getContactName());
            p.setContactPhone(latest.getContactPhone());
            p.setPaymentAccount(latest.getPaymentAccount());
        } else {
            p.setParkName(DEFAULT_PARK);
            p.setNoticePrefix("DIPARK");
            p.setElectricGridPrice(new BigDecimal("1.03"));
            p.setElectricSolarPrice(new BigDecimal("1.03"));
            p.setElectricPrice(new BigDecimal("1.03"));
            p.setWaterPrice(new BigDecimal("5.51"));
        }
        try {
            periodMapper.insert(p);
        } catch (DuplicateKeyException e) {
            return periodMapper.selectOne(new LambdaQueryWrapper<FeePeriod>()
                    .eq(FeePeriod::getPeriod, ym.toString()).last("LIMIT 1"));
        }
        return p;
    }

    public FeePeriod require(Long id) {
        FeePeriod p = periodMapper.selectById(id);
        if (p == null) {
            throw new BizException("缴费账期不存在: " + id);
        }
        return decorate(p);
    }

    private FeePeriod requireDraft(Long id) {
        FeePeriod p = require(id);
        if (FeePeriod.ST_CONFIRMED.equals(p.getStatus())) {
            throw new BizException("该账期已确认出账,请先撤销确认再改动");
        }
        return p;
    }

    /** 改账期的录入项(总度数 / 单价 / 垃圾总额 / 抬头);状态与快照列不从前端收 */
    @Transactional(rollbackFor = Exception.class)
    public FeePeriod update(FeePeriod input) {
        FeePeriod existed = requireDraft(input.getId());
        validate(input);
        FeePeriod p = new FeePeriod();
        p.setId(existed.getId());
        p.setPeriodStart(input.getPeriodStart());
        p.setPeriodEnd(input.getPeriodEnd());
        p.setParkName(input.getParkName());
        p.setNoticePrefix(input.getNoticePrefix());
        BigDecimal gridUsage = nz(input.getElectricGridUsage());
        BigDecimal solarUsage = nz(input.getElectricSolarUsage());
        BigDecimal gridPrice = input.getElectricGridPrice();
        BigDecimal solarPrice = input.getElectricSolarPrice();
        p.setElectricGridUsage(gridUsage);
        p.setElectricSolarUsage(solarUsage);
        if (gridPrice != null || solarPrice != null) {
            p.setElectricGridPrice(gridPrice);
            p.setElectricSolarPrice(solarPrice);
            p.setElectricPrice(FeeNoticeCalculator.computeElectricCompositePrice(
                    gridUsage, gridPrice, solarUsage, solarPrice, input.getElectricPrice()));
        } else {
            p.setElectricPrice(nz(input.getElectricPrice()));
        }
        p.setWaterPrice(nz(input.getWaterPrice()));
        p.setDomesticGarbageAmount(nz(input.getDomesticGarbageAmount()));
        p.setDomesticGarbageNote(input.getDomesticGarbageNote());
        p.setIndustrialGarbageAmount(nz(input.getIndustrialGarbageAmount()));
        p.setIndustrialGarbageNote(input.getIndustrialGarbageNote());
        p.setIssueDate(input.getIssueDate());
        p.setDueDate(input.getDueDate());
        p.setContactName(input.getContactName());
        p.setContactPhone(input.getContactPhone());
        p.setPaymentAccount(input.getPaymentAccount());
        p.setRemark(input.getRemark());
        periodMapper.updateById(p);
        // 水总表上下期读数与总用水量允许清空;当上下期总表读数均填写时,自动计算 总表用水量 = 本期 − 上期
        BigDecimal waterPrev = input.getWaterMainPrevReading();
        BigDecimal waterCurr = input.getWaterMainCurrReading();
        BigDecimal resolvedWaterTotal = input.getWaterTotalUsage();
        if (waterPrev != null && waterCurr != null) {
            if (waterCurr.compareTo(waterPrev) < 0) {
                throw new BizException("水表本期总表读数不能小于上期总表读数");
            }
            resolvedWaterTotal = waterCurr.subtract(waterPrev).setScale(2, RoundingMode.HALF_UP);
        }
        periodMapper.update(null, new LambdaUpdateWrapper<FeePeriod>()
                .eq(FeePeriod::getId, existed.getId())
                .set(FeePeriod::getWaterMainPrevReading, waterPrev)
                .set(FeePeriod::getWaterMainCurrReading, waterCurr)
                .set(FeePeriod::getWaterTotalUsage, resolvedWaterTotal));
        // 公摊度数手工值允许清空(清空 = 回到自动算),updateById 跳过 null,单独写
        periodMapper.update(null, new LambdaUpdateWrapper<FeePeriod>()
                .eq(FeePeriod::getId, existed.getId())
                .set(FeePeriod::getElectricPublicManual, input.getElectricPublicManual())
                .set(FeePeriod::getWaterPublicManual, input.getWaterPublicManual()));
        touch(existed.getId());
        return require(existed.getId());
    }

    private static void validate(FeePeriod p) {
        for (BigDecimal v : new BigDecimal[]{p.getElectricGridUsage(), p.getElectricGridPrice(),
                p.getElectricSolarUsage(), p.getElectricSolarPrice(), p.getElectricPrice(),
                p.getWaterMainPrevReading(), p.getWaterMainCurrReading(),
                p.getWaterTotalUsage(), p.getWaterPrice(), p.getElectricPublicManual(), p.getWaterPublicManual(),
                p.getDomesticGarbageAmount(), p.getIndustrialGarbageAmount()}) {
            if (v != null && v.signum() < 0) {
                throw new BizException("度数、单价与金额都不能为负");
            }
        }
        if (p.getPeriodStart() != null && p.getPeriodEnd() != null && p.getPeriodEnd().isBefore(p.getPeriodStart())) {
            throw new BizException("计费期间止不能早于起");
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        payments.lockPeriod(id);
        requireDraft(id);
        payments.assertCanDelete(noticeMapper.selectList(new LambdaQueryWrapper<FeeNotice>().eq(FeeNotice::getFeePeriodId, id)));
        itemMapper.delete(new LambdaQueryWrapper<FeeNoticeItem>().eq(FeeNoticeItem::getFeePeriodId, id));
        noticeMapper.delete(new LambdaQueryWrapper<FeeNotice>().eq(FeeNotice::getFeePeriodId, id));
        snapshotMapper.delete(new LambdaQueryWrapper<FeeSnapshot>().eq(FeeSnapshot::getFeePeriodId, id));
        periodMapper.deleteById(id);
    }

    // ------------------------------------------------------------------ 工作表

    public Sheet sheet(Long periodId, String energyType) {
        return sheetOf(require(periodId), energyType);
    }

    /** 已确认出账的月份读确认时冻结的快照;草稿月份实时计算 */
    private Sheet sheetOf(FeePeriod p, String energyType) {
        if (FeePeriod.ST_CONFIRMED.equals(p.getStatus())) {
            Sheet frozen = readSnapshot(p.getId(), kindOf(energyType), Sheet.class);
            if (frozen != null) {
                return new Sheet(p, frozen.energyType(), frozen.total(), frozen.totalSource(), frozen.submeterUsage(),
                        frozen.publicUsage(), frozen.shareBase(), frozen.price(), frozen.totalFee(), frozen.rows(),
                        frozen.warnings(), frozen.meterLinks());
            }
        }
        return sheet(p, energyType);
    }

    private Sheet sheet(FeePeriod p, String energyType) {
        List<SheetRow> rows = loadRows(p, energyType);
        List<MeterLink> activeLinks = FeeNoticeCalculator.TYPE_WATER.equals(energyType)
                ? activeLinksFor(p, rows) : List.of();
        FeeNoticeCalculator.applyMeterLinks(rows, activeLinks);
        BigDecimal total;
        String source;
        BigDecimal price;
        if (FeeNoticeCalculator.TYPE_WATER.equals(energyType)) {
            price = p.getWaterPrice();
            if (p.getWaterTotalUsage() != null) {
                total = p.getWaterTotalUsage();
                source = (p.getWaterMainPrevReading() != null && p.getWaterMainCurrReading() != null)
                        ? "总表上下期读数" : "手工填写";
            } else if (p.getWaterMainPrevReading() != null && p.getWaterMainCurrReading() != null) {
                total = p.getWaterMainCurrReading().subtract(p.getWaterMainPrevReading())
                        .max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
                source = "总表上下期读数";
            } else {
                total = mainMeterUsage(p, energyType);
                source = total == null ? "无总表读数" : "总表抄表";
            }
        } else {
            price = p.getElectricPrice();
            total = nz(p.getElectricGridUsage()).add(nz(p.getElectricSolarUsage()));
            source = "南网 + 光伏";
        }
        BigDecimal manual = FeeNoticeCalculator.TYPE_WATER.equals(energyType)
                ? p.getWaterPublicManual() : p.getElectricPublicManual();
        UtilityResult r = FeeNoticeCalculator.allocate(energyType, total, price, rows, manual);
        if (manual != null) {
            source = source + "(公摊度数手工填写)";
        }
        return new Sheet(p, energyType, total, source, r.submeterUsage(), r.publicUsage(), r.shareBase(),
                r.price(), r.totalFee(), r.rows(), r.warnings(), activeLinks);
    }

    /** 该账期内所有在用分表(租户表 + 物业表)及其本期读数;没抄的行读数为空、用量 0 */
    private List<SheetRow> loadRows(FeePeriod p, String energyType) {
        LambdaQueryWrapper<Meter> qw = new LambdaQueryWrapper<Meter>()
                .eq(Meter::getStatus, 1)
                .eq(Meter::getEnergyType, energyType)
                .in(Meter::getMeterRole, "TENANT", "PROPERTY")
                .orderByAsc(Meter::getArea).orderByAsc(Meter::getId);
        List<Meter> meters = meterMapper.selectList(qw);
        if (meters.isEmpty()) {
            return new ArrayList<>();
        }
        Map<Long, Map<String, Object>> readings = readingsOfPeriod(p, meters);
        Map<Long, BigDecimal> prevByMeter = lastReadingBefore(p, meters);
        RoomTenantLookup roomTenants = tenantByRoom(p);
        Map<String, Map<String, Object>> tenantByName = activeTenantByName(p);

        List<SheetRow> rows = new ArrayList<>();
        for (Meter m : meters) {
            SheetRow r = new SheetRow();
            r.setMeterId(m.getId());
            r.setCode(m.getCode());
            r.setName(m.getName());
            r.setArea(m.getArea());
            r.setCustomerName(m.getCustomerName());
            r.setEnergyType(m.getEnergyType());
            r.setMeterRole(m.getMeterRole());
            r.setSharePublic(m.getSharePublic() == null || m.getSharePublic() == 1);
            r.setLeaseArea(m.getLeaseArea());
            r.setRatio(m.getRatio() == null || m.getRatio().signum() <= 0 ? BigDecimal.ONE : m.getRatio());
            Map<String, Object> t = m.getRoomId() == null ? null : roomTenants.byRoom().get(m.getRoomId());
            if (t == null
                    && "TENANT".equals(m.getMeterRole())
                    && (m.getRoomId() == null || !roomTenants.ambiguousRooms().contains(m.getRoomId()))
                    && m.getCustomerName() != null && !m.getCustomerName().isBlank()) {
                t = tenantByName.get(m.getCustomerName().trim());
            }
            if (t != null) {
                r.setTenantRefId(((Number) t.get("tenant_ref_id")).longValue());
                r.setTenantName((String) t.get("tenant_name"));
            }
            Map<String, Object> rd = readings.get(m.getId());
            if (rd != null) {
                r.setReadingId(((Number) rd.get("id")).longValue());
                r.setPrevReading((BigDecimal) rd.get("prev_reading"));
                r.setCurrReading((BigDecimal) rd.get("curr_reading"));
                r.setUsage(nz((BigDecimal) rd.get("usage_amount")));
                Object occ = rd.get("occupied");
                r.setOccupied(occ == null || ((Number) occ).intValue() != 0);
            } else {
                BigDecimal prev = prevByMeter.get(m.getId());
                r.setPrevReading(prev != null ? prev : m.getLastReading());
                r.setUsage(BigDecimal.ZERO);
                r.setOccupied(true);
            }
            rows.add(r);
        }
        return rows;
    }

    /** 本期抄表:同一块表同账期多条时取 id 最大的;老数据 period 为空的按抄表月份归 */
    private Map<Long, Map<String, Object>> readingsOfPeriod(FeePeriod p, List<Meter> meters) {
        String ids = meters.stream().map(m -> String.valueOf(m.getId())).collect(Collectors.joining(","));
        Map<Long, Map<String, Object>> out = new LinkedHashMap<>();
        for (Map<String, Object> row : jdbc.queryForList(
                "SELECT e.id, e.meter_id, e.prev_reading, e.curr_reading, e.usage_amount, e.occupied FROM eng_reading e JOIN ("
                        + " SELECT meter_id, MAX(id) AS max_id FROM eng_reading"
                        + " WHERE deleted = 0 AND meter_id IN (" + ids + ")"
                        + "   AND (period = ? OR (period IS NULL AND DATE_FORMAT(read_time, '%Y-%m') = ?))"
                        + " GROUP BY meter_id) l ON l.max_id = e.id", p.getPeriod(), p.getPeriod())) {
            out.put(((Number) row.get("meter_id")).longValue(), row);
        }
        return out;
    }

    /** 账期之前最后一次抄表的本期读数,作为没抄表那些行的默认上期读数 */
    private Map<Long, BigDecimal> lastReadingBefore(FeePeriod p, List<Meter> meters) {
        String ids = meters.stream().map(m -> String.valueOf(m.getId())).collect(Collectors.joining(","));
        LocalDate start = p.getPeriodStart() != null ? p.getPeriodStart() : parse(p.getPeriod()).atDay(1);
        Map<Long, BigDecimal> out = new LinkedHashMap<>();
        for (Map<String, Object> row : jdbc.queryForList(
                "SELECT meter_id, curr_reading FROM ("
                        + " SELECT meter_id, curr_reading,"
                        + "   ROW_NUMBER() OVER (PARTITION BY meter_id ORDER BY read_time DESC, id DESC) AS rn"
                        + " FROM eng_reading WHERE deleted = 0 AND curr_reading IS NOT NULL AND meter_id IN (" + ids + ") AND read_time < ?"
                        + "   AND (period IS NULL OR period < ?)) t WHERE rn = 1",
                Timestamp.valueOf(start.atStartOfDay()), p.getPeriod())) {
            out.put(((Number) row.get("meter_id")).longValue(), (BigDecimal) row.get("curr_reading"));
        }
        return out;
    }

    private record RoomTenantLookup(Map<Long, Map<String, Object>> byRoom, Set<Long> ambiguousRooms) {}

    /**
     * 按账期匹配房间唯一在租承租人：只要账期内该房间仅由同一家在租租户承租（含月中起租/退租），
     * 即自动归属到该租户；仅当同一账期内出现 ≥2 家租户交接时留空待核对。
     */
    private RoomTenantLookup tenantByRoom(FeePeriod period) {
        YearMonth month = parse(period.getPeriod());
        LocalDate start = period.getPeriodStart() == null ? month.atDay(1) : period.getPeriodStart();
        LocalDate end = period.getPeriodEnd() == null ? month.atEndOfMonth() : period.getPeriodEnd();
        Map<Long, Map<String, Object>> byRoom = new LinkedHashMap<>();
        Set<Long> ambiguous = new HashSet<>();
        for (var row : jdbc.queryForList("""
                SELECT cr.room_id, COUNT(DISTINCT t.id) AS tenant_cnt,
                       MIN(t.id) AS tenant_ref_id, MIN(t.name) AS tenant_name
                FROM biz_contract_room cr
                JOIN biz_contract c ON c.id = cr.contract_id AND c.deleted = 0 AND c.status IN (5,8,9)
                JOIN biz_tenant t ON t.id = c.tenant_ref_id AND t.deleted = 0
                WHERE cr.deleted = 0 AND c.start_date <= ?
                  AND LEAST(c.end_date, COALESCE(c.terminate_date, c.end_date)) >= ?
                GROUP BY cr.room_id
                """, end, start)) {
            Long roomId = ((Number) row.get("room_id")).longValue();
            int cnt = row.get("tenant_cnt") == null ? 1 : ((Number) row.get("tenant_cnt")).intValue();
            if (cnt == 1) {
                byRoom.put(roomId, row);
            } else if (cnt > 1) {
                ambiguous.add(roomId);
            }
        }
        return new RoomTenantLookup(byRoom, ambiguous);
    }

    /** 兜底按当期有效在租合同的租户全称匹配（解决表计未绑 room_id 或房源尚未挂接合同时的关联） */
    private Map<String, Map<String, Object>> activeTenantByName(FeePeriod period) {
        YearMonth month = parse(period.getPeriod());
        LocalDate start = period.getPeriodStart() == null ? month.atDay(1) : period.getPeriodStart();
        LocalDate end = period.getPeriodEnd() == null ? month.atEndOfMonth() : period.getPeriodEnd();
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        for (var row : jdbc.queryForList("""
                SELECT DISTINCT t.id AS tenant_ref_id, t.name AS tenant_name
                FROM biz_contract c
                JOIN biz_tenant t ON t.id = c.tenant_ref_id AND t.deleted = 0
                WHERE c.deleted = 0 AND c.status IN (5,8,9)
                  AND c.start_date <= ?
                  AND LEAST(c.end_date, COALESCE(c.terminate_date, c.end_date)) >= ?
                """, end, start)) {
            Object nameObj = row.get("tenant_name");
            if (nameObj != null) {
                String name = nameObj.toString().trim();
                if (!name.isEmpty()) out.putIfAbsent(name, row);
            }
        }
        return out;
    }

    /** 发票总表(MAIN)当月用量;没有总表或没抄表返回 null */
    private BigDecimal mainMeterUsage(FeePeriod p, String energyType) {
        List<Meter> mains = meterMapper.selectList(new LambdaQueryWrapper<Meter>()
                .eq(Meter::getStatus, 1).eq(Meter::getEnergyType, energyType).eq(Meter::getMeterRole, "MAIN"));
        if (mains.isEmpty()) {
            return null;
        }
        Map<Long, Map<String, Object>> readings = readingsOfPeriod(p, mains);
        if (readings.isEmpty()) {
            return null;
        }
        BigDecimal total = BigDecimal.ZERO;
        for (Map<String, Object> r : readings.values()) {
            total = total.add(nz((BigDecimal) r.get("usage_amount")));
        }
        return total;
    }

    // ------------------------------------------------------------------ 录读数

    /**
     * 批量保存本期读数:同一块表同账期只有一条(库里有 uk_eng_reading_active 兜底),
     * 有就改、没有就插;用量 = (本期 − 上期) × 倍率;本期读数为空的行跳过。
     */
    @Transactional(rollbackFor = Exception.class)
    public int saveReadings(Long periodId, List<ReadingInput> inputs) {
        FeePeriod p = requireDraft(periodId);
        if (inputs == null || inputs.isEmpty()) {
            return 0;
        }
        LocalDate end = p.getPeriodEnd() != null ? p.getPeriodEnd() : parse(p.getPeriod()).atEndOfMonth();
        LocalDateTime readTime = end.atTime(23, 59, 0);
        int saved = 0;
        for (ReadingInput in : inputs) {
            if (in == null || in.meterId() == null || in.currReading() == null) {
                continue;
            }
            Meter meter = meterMapper.selectById(in.meterId());
            if (meter == null) {
                throw new BizException("表计不存在: " + in.meterId());
            }
            BigDecimal ratio = meter.getRatio() == null || meter.getRatio().signum() <= 0 ? BigDecimal.ONE : meter.getRatio();
            BigDecimal price = FeeNoticeCalculator.TYPE_WATER.equals(meter.getEnergyType())
                    ? nz(p.getWaterPrice()) : nz(p.getElectricPrice());
            Reading existed = readingMapper.selectOne(new LambdaQueryWrapper<Reading>()
                    .eq(Reading::getMeterId, meter.getId()).eq(Reading::getPeriod, p.getPeriod()).last("LIMIT 1"));
            BigDecimal prev = in.prevReading();
            if (prev == null) {
                prev = existed != null && existed.getPrevReading() != null ? existed.getPrevReading()
                        : lastReadingBefore(p, List.of(meter)).getOrDefault(meter.getId(), nz(meter.getLastReading()));
            }
            BigDecimal usage = in.currReading().subtract(prev).max(BigDecimal.ZERO)
                    .multiply(ratio).setScale(2, RoundingMode.HALF_UP);
            Reading r = existed != null ? existed : new Reading();
            int occupiedFlag = (existed != null && existed.getOccupied() != null) ? existed.getOccupied() : 1;
            r.setMeterId(meter.getId());
            r.setPeriod(p.getPeriod());
            r.setPrevReading(prev);
            r.setCurrReading(in.currReading());
            r.setUsageAmount(usage);
            r.setOccupied(occupiedFlag);
            r.setFee(occupiedFlag == 0 ? BigDecimal.ZERO : usage.multiply(price).setScale(2, RoundingMode.HALF_UP));
            if (existed == null) {
                r.setReadSource("人工");
                r.setReadTime(readTime);
                readingMapper.insert(r);
            } else {
                readingMapper.updateById(r);
            }
            // 本月读数就是下个月的上期读数:下个月已经录过的,把它的上期读数、用量、费用一起改过来
            cascadeNext(meter, p, in.currReading());
            // 没有更晚的抄表时把表计「上次读数」同步成本期读数
            Long later = readingMapper.selectCount(new LambdaQueryWrapper<Reading>()
                    .eq(Reading::getMeterId, meter.getId()).gt(Reading::getReadTime, r.getReadTime()));
            if (later == null || later == 0) {
                meterMapper.update(null, new LambdaUpdateWrapper<Meter>()
                        .eq(Meter::getId, meter.getId()).set(Meter::getLastReading, in.currReading()));
            }
            saved++;
        }
        touch(periodId);
        return saved;
    }

    /** 切换某账期某块表（或某单元多块表）的「是否入住」状态：1=已入住正常计费，0=未入住仅抄表不计费 */
    @Transactional(rollbackFor = Exception.class)
    public void updateReadingOccupied(Long periodId, Long meterId, List<Long> meterIds, Integer occupied) {
        FeePeriod p = requireDraft(periodId);
        List<Long> targets = new ArrayList<>();
        if (meterIds != null) {
            meterIds.stream().filter(java.util.Objects::nonNull).distinct().forEach(targets::add);
        }
        if (meterId != null && !targets.contains(meterId)) {
            targets.add(meterId);
        }
        if (targets.isEmpty()) {
            throw new BizException("请指定表计");
        }
        int flag = (occupied != null && occupied == 0) ? 0 : 1;
        LocalDate end = p.getPeriodEnd() != null ? p.getPeriodEnd() : parse(p.getPeriod()).atEndOfMonth();
        for (Long mid : targets) {
            Meter meter = meterMapper.selectById(mid);
            if (meter == null) {
                throw new BizException("表计不存在: " + mid);
            }
            BigDecimal price = FeeNoticeCalculator.TYPE_WATER.equals(meter.getEnergyType())
                    ? nz(p.getWaterPrice()) : nz(p.getElectricPrice());
            Reading existed = readingMapper.selectOne(new LambdaQueryWrapper<Reading>()
                    .eq(Reading::getMeterId, mid).eq(Reading::getPeriod, p.getPeriod()).last("LIMIT 1"));
            if (existed != null) {
                existed.setOccupied(flag);
                existed.setFee(flag == 0 ? BigDecimal.ZERO : nz(existed.getUsageAmount()).multiply(price).setScale(2, RoundingMode.HALF_UP));
                readingMapper.updateById(existed);
            } else {
                BigDecimal prev = lastReadingBefore(p, List.of(meter)).getOrDefault(meter.getId(), nz(meter.getLastReading()));
                Reading r = new Reading();
                r.setMeterId(mid);
                r.setPeriod(p.getPeriod());
                r.setPrevReading(prev);
                r.setCurrReading(null);
                r.setUsageAmount(BigDecimal.ZERO);
                r.setOccupied(flag);
                r.setFee(BigDecimal.ZERO);
                r.setReadSource("人工");
                r.setReadTime(end.atTime(23, 59, 0));
                readingMapper.insert(r);
            }
        }
        touch(periodId);
    }

    /** 改表计的「参与公摊」与「计租面积」(同区域的表一起改面积) */
    @Transactional(rollbackFor = Exception.class)
    public void updateMeterFlags(Long meterId, Integer sharePublic, BigDecimal leaseArea, boolean applyAreaToUnit) {
        Meter meter = meterMapper.selectById(meterId);
        if (meter == null) {
            throw new BizException("表计不存在: " + meterId);
        }
        if (leaseArea != null && leaseArea.signum() < 0) {
            throw new BizException("计租面积不能为负");
        }
        LambdaUpdateWrapper<Meter> uw = new LambdaUpdateWrapper<Meter>().eq(Meter::getId, meterId);
        if (sharePublic != null) {
            uw.set(Meter::getSharePublic, sharePublic == 0 ? 0 : 1);
        }
        if (leaseArea != null) {
            uw.set(Meter::getLeaseArea, leaseArea);
        }
        if (sharePublic != null || leaseArea != null) {
            meterMapper.update(null, uw);
        }
        if (leaseArea != null && applyAreaToUnit && StringUtils.hasText(meter.getArea())) {
            setUnitLeaseArea(meter.getId(), meter.getArea(), meter.getRoomId(), meter.getCustomerName(), leaseArea);
        }
        touchDrafts();
    }

    // ------------------------------------------------------------------ 垃圾费工作表

    public GarbageSheet garbageSheet(Long periodId) {
        return garbageOf(require(periodId));
    }

    private GarbageSheet garbageOf(FeePeriod p) {
        if (FeePeriod.ST_CONFIRMED.equals(p.getStatus())) {
            GarbageSheet frozen = readSnapshot(p.getId(), KIND_GARBAGE, GarbageSheet.class);
            if (frozen != null) {
                return new GarbageSheet(p, frozen.totalLeaseArea(), frozen.rows());
            }
        }
        return garbageLive(p);
    }

    /** 切换某账期某单元「垃圾处理费」的是否入住状态（独立于水电表，仅影响垃圾费分摊） */
    @Transactional(rollbackFor = Exception.class)
    public void updateGarbageOccupied(Long periodId, String unit, Integer occupied) {
        FeePeriod p = requireDraft(periodId);
        if (!StringUtils.hasText(unit)) {
            throw new BizException("请指定区域/单元");
        }
        String u = unit.trim();
        int flag = (occupied != null && occupied == 0) ? 0 : 1;
        jdbc.update(
                "INSERT INTO eng_garbage_occupied (period, unit, occupied, update_by, update_time) VALUES (?, ?, ?, 'manual', NOW()) "
                        + "ON DUPLICATE KEY UPDATE occupied = VALUES(occupied), update_by = VALUES(update_by), update_time = NOW()",
                p.getPeriod(), u, flag);
        touch(periodId);
    }

    private Set<String> garbageUnoccupiedUnits(String period) {
        Set<String> out = new HashSet<>();
        for (Map<String, Object> row : jdbc.queryForList(
                "SELECT unit FROM eng_garbage_occupied WHERE period = ? AND occupied = 0", period)) {
            Object u = row.get("unit");
            if (u != null && StringUtils.hasText(u.toString())) {
                out.add(u.toString().trim());
            }
        }
        return out;
    }

    /** 与通知单共用 FeeNoticeCalculator.splitGarbage,两边金额逐分一致 */
    private GarbageSheet garbageLive(FeePeriod p) {
        List<SheetRow> rows = new ArrayList<>();
        rows.addAll(loadRows(p, FeeNoticeCalculator.TYPE_WATER));
        rows.addAll(loadRows(p, FeeNoticeCalculator.TYPE_ELECTRIC));
        FeeNoticeCalculator.GarbageSplit split = FeeNoticeCalculator.splitGarbage(p, rows, garbageUnoccupiedUnits(p.getPeriod()));
        Map<FeeNoticeCalculator.UnitTenant, List<SheetRow>> byUnit = new LinkedHashMap<>();
        for (SheetRow r : rows) {
            if (r.isTenant()) {
                byUnit.computeIfAbsent(new FeeNoticeCalculator.UnitTenant(FeeNoticeCalculator.unitKey(r), FeeNoticeCalculator.tenantKey(r)), k -> new ArrayList<>()).add(r);
            }
        }
        List<GarbageRow> out = new ArrayList<>();
        for (var entry : split.units().entrySet()) {
            FeeNoticeCalculator.UnitShare us = entry.getValue();
            List<SheetRow> unitRows = byUnit.get(entry.getKey());
            SheetRow first = unitRows.get(0);
            out.add(new GarbageRow(us.unit(), FeeNoticeCalculator.floorKey(first.getArea()),
                    FeeNoticeCalculator.firstNonBlank(first.getTenantName(), first.getCustomerName(), "-"),
                    us.share(), us.area(), us.ratio(), us.domestic(), us.industrial(),
                    unitRows.stream().map(SheetRow::getMeterId).distinct().toList(), us.occupied()));
        }
        return new GarbageSheet(p, split.totalArea(), out);
    }

    // ------------------------------------------------------------------ 生成通知单

    /** 按当前读数与录入项重新生成全部通知单(幂等:先清后插,手工字段按户保留) */
    @Transactional(rollbackFor = Exception.class)
    public GenerateResult generate(Long periodId) {
        payments.lockPeriod(periodId);
        FeePeriod p = requireDraft(periodId);
        Sheet water = sheet(p, FeeNoticeCalculator.TYPE_WATER);
        Sheet electric = sheet(p, FeeNoticeCalculator.TYPE_ELECTRIC);
        UtilityResult wr = new UtilityResult(water.energyType(), water.total(), water.submeterUsage(),
                water.publicUsage(), water.shareBase(), water.price(), water.totalFee(), water.rows(), water.warnings());
        UtilityResult er = new UtilityResult(electric.energyType(), electric.total(), electric.submeterUsage(),
                electric.publicUsage(), electric.shareBase(), electric.price(), electric.totalFee(), electric.rows(),
                electric.warnings());

        // 上一版通知单连同明细行一起带上:手工新增的收费行、手工改过的备注要按户找回
        List<FeeNotice> olds = noticeMapper.selectList(new LambdaQueryWrapper<FeeNotice>()
                .eq(FeeNotice::getFeePeriodId, periodId));
        Map<Long, FeeNotice> oldById = new LinkedHashMap<>();
        olds.forEach(old -> oldById.put(old.getId(), old));
        for (FeeNoticeItem it : itemMapper.selectList(new LambdaQueryWrapper<FeeNoticeItem>()
                .eq(FeeNoticeItem::getFeePeriodId, periodId).orderByAsc(FeeNoticeItem::getSort))) {
            FeeNotice owner = oldById.get(it.getNoticeId());
            if (owner != null) {
                owner.getItems().add(it);
            }
        }
        // 旧版是按楼层/区域分开出的,一个租户可能有好几张;按租户归并后再找回手工内容
        NoticeBatch batch = FeeNoticeCalculator.buildNotices(
                p, wr, er, FeeNoticeCalculator.mergePrevious(olds), garbageUnoccupiedUnits(p.getPeriod()));
        Map<String, List<Long>> paymentSources = payments.prepareRegeneration(olds, batch.notices());

        itemMapper.delete(new LambdaQueryWrapper<FeeNoticeItem>().eq(FeeNoticeItem::getFeePeriodId, periodId));
        noticeMapper.delete(new LambdaQueryWrapper<FeeNotice>().eq(FeeNotice::getFeePeriodId, periodId));
        BigDecimal totalAmount = BigDecimal.ZERO;
        Map<String, com.zhyq.park.energy.entity.NoticeHeaderProfile> customHeaders = headerProfiles != null
                ? headerProfiles.mapByScope(NoticeHeaderProfileService.SCOPE_UTILITY)
                : Map.of();
        for (FeeNotice n : batch.notices()) {
            if (headerProfiles != null && StringUtils.hasText(n.getTenantName())) {
                com.zhyq.park.energy.entity.NoticeHeaderProfile prof = customHeaders.get(n.getTenantName().trim());
                if (prof != null) {
                    headerProfiles.applyToUtilityNotice(p, n, prof);
                }
            }
            noticeMapper.insert(n);
            payments.moveAttachments(paymentSources, n);
            for (FeeNoticeItem it : n.getItems()) {
                it.setNoticeId(n.getId());
                it.setFeePeriodId(periodId);
                itemMapper.insert(it);
            }
            totalAmount = totalAmount.add(nz(n.getTotalDue()));
        }

        FeePeriod snap = new FeePeriod();
        snap.setId(periodId);
        snap.setElectricSubmeterUsage(electric.submeterUsage());
        snap.setElectricPublicUsage(electric.publicUsage());
        snap.setWaterUsedTotal(nz(water.total()));
        snap.setWaterSubmeterUsage(water.submeterUsage());
        snap.setWaterPublicUsage(water.publicUsage());
        snap.setTotalLeaseArea(batch.totalLeaseArea());
        snap.setNoticeCount(batch.notices().size());
        snap.setTotalAmount(totalAmount);
        snap.setCalculationVersion(2);
        snap.setIssueDate(LocalDate.now());
        snap.setGeneratedTime(LocalDateTime.now());
        periodMapper.updateById(snap);
        FeePeriod latestPeriod = require(periodId);
        if (paymentSummaryService != null) {
            int applied = paymentSummaryService.autoApplyCreditsForPeriod(
                    PaymentSummaryAndCarryoverService.MODE_UTILITY, latestPeriod.getPeriod());
            if (applied > 0) {
                return new GenerateResult(latestPeriod, notices(periodId), batch.warnings());
            }
        }
        return new GenerateResult(latestPeriod, batch.notices(), batch.warnings());
    }

    public List<FeeNotice> notices(Long periodId) {
        List<FeeNotice> list = noticeMapper.selectList(new LambdaQueryWrapper<FeeNotice>()
                .eq(FeeNotice::getFeePeriodId, periodId).orderByAsc(FeeNotice::getSort).orderByAsc(FeeNotice::getId));
        if (list.isEmpty()) {
            return list;
        }
        Map<Long, FeeNotice> byId = new LinkedHashMap<>();
        list.forEach(n -> byId.put(n.getId(), FeeNoticePaymentService.normalizeStatus(n)));
        for (FeeNoticeItem it : itemMapper.selectList(new LambdaQueryWrapper<FeeNoticeItem>()
                .eq(FeeNoticeItem::getFeePeriodId, periodId).orderByAsc(FeeNoticeItem::getSort))) {
            FeeNotice n = byId.get(it.getNoticeId());
            if (n != null) {
                n.getItems().add(it);
            }
        }
        return list;
    }

    /**
     * 旧接口:只改 已付 / 前期欠费 / 其他费用(单个金额) / 租户名 / 单元名 / 备注。
     * 其他费用折成一行手工收费项,统一走 {@link #editNotice};页面上的调整弹窗用的是 editNotice。
     */
    @Transactional(rollbackFor = Exception.class)
    public FeeNotice updateNotice(FeeNotice input) {
        List<ManualItemInput> manual = null;
        if (input.getOtherFee() != null) {
            manual = input.getOtherFee().signum() == 0 ? List.of()
                    : List.of(new ManualItemInput(StringUtils.hasText(input.getOtherFeeNote()) ? input.getOtherFeeNote() : "其他费用",
                    "元", null, null, input.getOtherFee(), null));
        }
        return editNotice(new NoticeEdit(input.getId(), input.getTenantName(), input.getUnitName(), input.getPaidAmount(),
                input.getPriorArrears(), input.getRemark(), null, manual));
    }

    /** 调整通知单时手工新增的一行收费项:金额可直接填,也可填数量 × 单价自动算 */
    public record ManualItemInput(String feeItem, String unit, BigDecimal quantity, BigDecimal unitPrice,
                                  BigDecimal amount, String remark) {}

    /**
     * 通知单整单调整:基本信息、抬头覆盖、各行备注、手工收费行一次保存。
     * itemRemarks = 自动行(水费/电费/垃圾费…)id → 新备注;manualItems = 手工收费行的完整清单(整体替换)。
     */
    public record NoticeEdit(Long id, String noticeNo, String tenantName, String unitName, BigDecimal paidAmount,
                             BigDecimal priorArrears, String remark, String headerOverrideJson,
                             Map<Long, String> itemRemarks, List<ManualItemInput> manualItems) {
        public NoticeEdit(Long id, String tenantName, String unitName, BigDecimal paidAmount,
                          BigDecimal priorArrears, String remark, Map<Long, String> itemRemarks,
                          List<ManualItemInput> manualItems) {
            this(id, null, tenantName, unitName, paidAmount, priorArrears, remark, null, itemRemarks, manualItems);
        }
    }

    private static final int MAX_MANUAL_ITEMS = 30;

    @Transactional(rollbackFor = Exception.class)
    public FeeNotice editNotice(NoticeEdit in) {
        FeeNotice n = noticeMapper.selectById(in.id());
        if (n == null) {
            throw new BizException("通知单不存在: " + in.id());
        }
        requireDraft(n.getFeePeriodId());
        if (StringUtils.hasText(in.noticeNo())) {
            n.setNoticeNo(in.noticeNo().trim());
        }
        if (StringUtils.hasText(in.tenantName())) {
            n.setTenantName(in.tenantName().trim());
        }
        if (StringUtils.hasText(in.unitName())) {
            n.setUnitName(in.unitName().trim());
        }
        if (in.paidAmount() != null) {
            n.setPaidAmount(in.paidAmount());
        }
        if (in.priorArrears() != null) {
            n.setPriorArrears(in.priorArrears());
        }
        if (in.remark() != null) {
            n.setRemark(in.remark());
        }
        if (in.headerOverrideJson() != null) {
            n.setHeaderOverrideJson(StringUtils.hasText(in.headerOverrideJson()) ? in.headerOverrideJson() : null);
        }

        List<FeeNoticeItem> current = itemMapper.selectList(new LambdaQueryWrapper<FeeNoticeItem>()
                .eq(FeeNoticeItem::getNoticeId, n.getId()).orderByAsc(FeeNoticeItem::getSort));
        // 1) 自动行的备注(改了才记为手工备注,重新生成时才会保留)
        if (in.itemRemarks() != null) {
            for (FeeNoticeItem it : current) {
                if (it.isManualItem() || !in.itemRemarks().containsKey(it.getId())) {
                    continue;
                }
                String next = in.itemRemarks().get(it.getId());
                next = next == null ? "" : next.trim();
                if (!next.equals(it.getRemark() == null ? "" : it.getRemark())) {
                    it.setRemark(next);
                    it.setRemarkEdited(1);
                    itemMapper.updateById(it);
                }
            }
        }
        // 2) 手工收费行:整体替换
        if (in.manualItems() != null) {
            if (in.manualItems().size() > MAX_MANUAL_ITEMS) {
                throw new BizException("手工收费项最多 " + MAX_MANUAL_ITEMS + " 行");
            }
            for (FeeNoticeItem it : current) {
                if (it.isManualItem()) {
                    itemMapper.deleteById(it.getId());
                }
            }
            long top = current.stream().filter(i -> !i.isManualItem() && !i.isDetail()).count();
            int idx = 0;
            for (ManualItemInput m : in.manualItems()) {
                idx++;
                if (!StringUtils.hasText(m.feeItem())) {
                    throw new BizException("第 " + idx + " 行手工收费项没有填费用项目名称");
                }
                if (m.feeItem().trim().length() > 64) {
                    throw new BizException("第 " + idx + " 行费用项目名称太长(最多 64 字)");
                }
                BigDecimal amount = m.amount();
                if (amount == null && m.quantity() != null && m.unitPrice() != null) {
                    amount = m.quantity().multiply(m.unitPrice());
                }
                if (amount == null) {
                    throw new BizException("第 " + idx + " 行「" + m.feeItem().trim() + "」没有金额,请填金额或数量 × 单价");
                }
                FeeNoticeItem it = new FeeNoticeItem();
                it.setNoticeId(n.getId());
                it.setFeePeriodId(n.getFeePeriodId());
                it.setItemType(FeeNoticeItem.T_CUSTOM);
                it.setManual(1);
                it.setSeq(String.valueOf(top + idx));
                it.setFeeItem(m.feeItem().trim());
                it.setUnit(StringUtils.hasText(m.unit()) ? m.unit().trim() : "元");
                it.setQuantity(m.quantity());
                it.setUnitPrice(m.unitPrice());
                it.setAmount(FeeNoticeCalculator.money(amount));
                it.setRemark(StringUtils.hasText(m.remark()) ? m.remark().trim() : null);
                it.setSort(900 + idx);
                itemMapper.insert(it);
            }
        }
        // 3) 其他费用 = 手工收费行之和,小计/应收跟着重算
        List<FeeNoticeItem> after = itemMapper.selectList(new LambdaQueryWrapper<FeeNoticeItem>()
                .eq(FeeNoticeItem::getNoticeId, n.getId()).orderByAsc(FeeNoticeItem::getSort));
        FeeNoticeCalculator.applyOtherFee(n, after);
        FeeNoticeCalculator.recalcTotals(n);
        noticeMapper.updateById(n);
        n.setItems(after);
        return FeeNoticePaymentService.normalizeStatus(n);
    }

    // ------------------------------------------------------------------ 出账

    /** 确认出账:每张能关联到租户的通知单生成一张能源费账单(幂等键 fee-notice:{id}),账期锁定 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> confirm(Long periodId) {
        FeePeriod p = requireDraft(periodId);
        List<FeeNotice> notices = notices(periodId);
        if (notices.isEmpty()) {
            throw new BizException("还没有生成通知单,请先点「生成通知单」");
        }
        if (Boolean.TRUE.equals(p.getNoticeStale())) {
            throw new BizException("生成通知单之后读数、总量或表计又有改动,请先重新生成通知单再确认出账");
        }
        YearMonth ym = parse(p.getPeriod());
        int inserted = 0;
        int skipped = 0;
        for (FeeNotice n : notices) {
            if (n.getTenantRefId() == null || nz(n.getSubtotal()).signum() <= 0) {
                skipped++;
                continue;
            }
            String key = "fee-notice:" + n.getId();
            Bill existed = billMapper.selectOne(new LambdaQueryWrapper<Bill>().eq(Bill::getBillingKey, key).last("LIMIT 1"));
            if (existed != null) {
                n.setBillId(existed.getId());
                noticeMapper.updateById(n);
                skipped++;
                continue;
            }
            Bill b = new Bill();
            b.setCode("UT" + ym.toString().replace("-", "") + "-" + n.getId());
            b.setBillingKey(key);
            b.setTenantRefId(n.getTenantRefId());
            b.setProjectId(p.getProjectId());
            b.setDirection(1);
            b.setFeeType(FEE_TYPE_ENERGY);
            b.setSource("抄表");
            b.setStatus(3);
            b.setAmount(nz(n.getSubtotal()));
            b.setPaidAmount(BigDecimal.ZERO);
            b.setLateFee(BigDecimal.ZERO);
            b.setPeriodStart(p.getPeriodStart() != null ? p.getPeriodStart() : ym.atDay(1));
            b.setPeriodEnd(p.getPeriodEnd() != null ? p.getPeriodEnd() : ym.atEndOfMonth());
            b.setDueDate(p.getDueDate() != null ? p.getDueDate() : ym.atEndOfMonth().plusDays(7));
            b.setInvoiceStatus(0);
            b.setRemark("%s %s 缴费通知单 %s:水费 %s + 公摊水费 %s + 电费 %s + 公摊电费 %s + 生活垃圾 %s + 工业垃圾 %s + 其他 %s".formatted(
                    p.getPeriod(), n.getUnitName(), n.getNoticeNo(),
                    nz(n.getWaterFee()).toPlainString(), nz(n.getWaterPublicFee()).toPlainString(),
                    nz(n.getElectricFee()).toPlainString(), nz(n.getElectricPublicFee()).toPlainString(),
                    nz(n.getDomesticGarbageFee()).toPlainString(), nz(n.getIndustrialGarbageFee()).toPlainString(),
                    nz(n.getOtherFee()).toPlainString()));
            billMapper.insert(b);
            n.setBillId(b.getId());
            noticeMapper.updateById(n);
            inserted++;
        }
        freeze(p);
        int updated = periodMapper.update(null, new LambdaUpdateWrapper<FeePeriod>()
                .eq(FeePeriod::getId, periodId).eq(FeePeriod::getStatus, FeePeriod.ST_DRAFT)
                .set(FeePeriod::getStatus, FeePeriod.ST_CONFIRMED));
        if (updated == 0) {
            throw new BizException("账期状态已变化,请刷新后重试");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("inserted", inserted);
        m.put("skipped", skipped);
        return m;
    }

    /** 撤销确认:删掉未收款的账单,账期放回草稿;有已收款的账单直接拦下 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> revoke(Long periodId) {
        FeePeriod p = require(periodId);
        if (!FeePeriod.ST_CONFIRMED.equals(p.getStatus())) {
            throw new BizException("该账期不是已确认状态");
        }
        List<FeeNotice> notices = noticeMapper.selectList(new LambdaQueryWrapper<FeeNotice>()
                .eq(FeeNotice::getFeePeriodId, periodId).isNotNull(FeeNotice::getBillId).orderByAsc(FeeNotice::getBillId));
        int kept = 0;
        for (FeeNotice n : notices) {
            Bill b = billMapper.lockActive(n.getBillId());
            if (b != null && b.getPaidAmount() != null && b.getPaidAmount().signum() > 0) {
                kept++;
            }
        }
        if (kept > 0) {
            throw new BizException("有 " + kept + " 张账单已收款,不能撤销;请先在收款记录里红冲后重试");
        }
        int removed = 0;
        for (FeeNotice n : notices) {
            if (billMapper.lockActive(n.getBillId()) != null) {
                billMapper.deleteById(n.getBillId());
                removed++;
            }
            noticeMapper.update(null, new LambdaUpdateWrapper<FeeNotice>()
                    .eq(FeeNotice::getId, n.getId()).set(FeeNotice::getBillId, null));
        }
        snapshotMapper.delete(new LambdaQueryWrapper<FeeSnapshot>().eq(FeeSnapshot::getFeePeriodId, periodId));
        int updated = periodMapper.update(null, new LambdaUpdateWrapper<FeePeriod>()
                .eq(FeePeriod::getId, periodId).eq(FeePeriod::getStatus, FeePeriod.ST_CONFIRMED)
                .set(FeePeriod::getStatus, FeePeriod.ST_DRAFT));
        if (updated == 0) {
            throw new BizException("账期状态已变化,请刷新后重试");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("removed", removed);
        return m;
    }

    // ------------------------------------------------------------------ 账期状态、冻结快照与下月衔接

    private static final String KIND_ELECTRIC = "ELECTRIC";
    private static final String KIND_WATER = "WATER";
    private static final String KIND_GARBAGE = "GARBAGE";

    /** 派生状态:生成通知单之后读数 / 总量 / 表计又改过 → 通知单是旧的 */
    private FeePeriod decorate(FeePeriod p) {
        if (p != null) {
            p.setNoticeStale(p.getGeneratedTime() != null && FeePeriod.ST_DRAFT.equals(p.getStatus())
                    && (!Integer.valueOf(2).equals(p.getCalculationVersion()) || (p.getInputsChangedTime() != null
                    && p.getInputsChangedTime().isAfter(p.getGeneratedTime()))));
        }
        return p;
    }

    public List<FeePeriod> decorate(List<FeePeriod> list) {
        list.forEach(this::decorate);
        return list;
    }

    private void touch(Long periodId) {
        periodMapper.update(null, new LambdaUpdateWrapper<FeePeriod>()
                .eq(FeePeriod::getId, periodId).set(FeePeriod::getInputsChangedTime, LocalDateTime.now()));
    }

    /** 表计增减、改区域等影响所有未出账月份 */
    private void touchDrafts() {
        periodMapper.update(null, new LambdaUpdateWrapper<FeePeriod>()
                .eq(FeePeriod::getStatus, FeePeriod.ST_DRAFT)
                .set(FeePeriod::getInputsChangedTime, LocalDateTime.now()));
    }

    private static String kindOf(String energyType) {
        return FeeNoticeCalculator.TYPE_WATER.equals(energyType) ? KIND_WATER : KIND_ELECTRIC;
    }

    private <T> T readSnapshot(Long periodId, String kind, Class<T> type) {
        FeeSnapshot s = snapshotMapper.selectOne(new LambdaQueryWrapper<FeeSnapshot>()
                .eq(FeeSnapshot::getFeePeriodId, periodId).eq(FeeSnapshot::getKind, kind)
                .orderByDesc(FeeSnapshot::getId).last("LIMIT 1"));
        if (s == null || s.getContent() == null) {
            return null;
        }
        try {
            return objectMapper.copy().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                    .readValue(s.getContent(), type);
        } catch (JsonProcessingException e) {
            return null; // 快照读不出来就退回实时计算,不拦住页面
        }
    }

    private void writeSnapshot(Long periodId, String kind, Object value) {
        snapshotMapper.delete(new LambdaQueryWrapper<FeeSnapshot>()
                .eq(FeeSnapshot::getFeePeriodId, periodId).eq(FeeSnapshot::getKind, kind));
        FeeSnapshot s = new FeeSnapshot();
        s.setFeePeriodId(periodId);
        s.setKind(kind);
        try {
            s.setContent(objectMapper.writeValueAsString(value));
        } catch (JsonProcessingException e) {
            throw new BizException("冻结账期数据失败,请重试");
        }
        snapshotMapper.insert(s);
    }

    /** 确认出账时把当月三张工作表冻结下来,之后表计增减不再影响这个月 */
    private void freeze(FeePeriod p) {
        Sheet e = sheet(p, FeeNoticeCalculator.TYPE_ELECTRIC);
        Sheet w = sheet(p, FeeNoticeCalculator.TYPE_WATER);
        GarbageSheet g = garbageLive(p);
        writeSnapshot(p.getId(), KIND_ELECTRIC, new Sheet(null, e.energyType(), e.total(), e.totalSource(),
                e.submeterUsage(), e.publicUsage(), e.shareBase(), e.price(), e.totalFee(), e.rows(), e.warnings(), e.meterLinks()));
        writeSnapshot(p.getId(), KIND_WATER, new Sheet(null, w.energyType(), w.total(), w.totalSource(),
                w.submeterUsage(), w.publicUsage(), w.shareBase(), w.price(), w.totalFee(), w.rows(), w.warnings(), w.meterLinks()));
        writeSnapshot(p.getId(), KIND_GARBAGE, new GarbageSheet(null, g.totalLeaseArea(), g.rows()));
    }

    /**
     * 本月读数就是下个月的上期读数。本月读数改了,下个月已经录过的同一块表要跟着改上期读数、用量与费用,
     * 否则抄表记录与能耗统计里下个月的用量会对不上;下个月已确认出账的不能悄悄改,直接拦下。
     */
    private void cascadeNext(Meter meter, FeePeriod p, BigDecimal curr) {
        Reading next = readingMapper.selectOne(new LambdaQueryWrapper<Reading>()
                .eq(Reading::getMeterId, meter.getId()).isNotNull(Reading::getPeriod).gt(Reading::getPeriod, p.getPeriod())
                .orderByAsc(Reading::getPeriod).orderByDesc(Reading::getId).last("LIMIT 1"));
        if (next == null) {
            return;
        }
        FeePeriod np = periodMapper.selectOne(new LambdaQueryWrapper<FeePeriod>()
                .eq(FeePeriod::getPeriod, next.getPeriod()).last("LIMIT 1"));
        if (np != null && FeePeriod.ST_CONFIRMED.equals(np.getStatus())) {
            throw new BizException("「" + np.getPeriod() + "」已确认出账,改「" + p.getPeriod()
                    + "」的读数会牵动它的上期读数;请先撤销「" + np.getPeriod() + "」的确认");
        }
        BigDecimal ratio = meter.getRatio() == null || meter.getRatio().signum() <= 0 ? BigDecimal.ONE : meter.getRatio();
        BigDecimal usage = nz(next.getCurrReading()).subtract(curr).max(BigDecimal.ZERO)
                .multiply(ratio).setScale(2, RoundingMode.HALF_UP);
        next.setPrevReading(curr);
        next.setUsageAmount(usage);
        if (np != null) {
            BigDecimal price = FeeNoticeCalculator.TYPE_WATER.equals(meter.getEnergyType())
                    ? nz(np.getWaterPrice()) : nz(np.getElectricPrice());
            next.setFee(usage.multiply(price).setScale(2, RoundingMode.HALF_UP));
        }
        readingMapper.updateById(next);
        if (np != null) {
            touch(np.getId());
        }
    }

    // ------------------------------------------------------------------ 年月表

    /** 年月表上每个月一个按钮:总用电量与电费、总用水量与水费、垃圾费、应收合计与已留存的单据数 */
    public record MonthOverview(String period, Long periodId, String status, Boolean noticeStale,
                                BigDecimal electricUsage, BigDecimal electricFee,
                                BigDecimal waterUsage, BigDecimal waterFee,
                                BigDecimal garbageTotal, BigDecimal garbageFee,
                                BigDecimal totalDue, int noticeCount,
                                int electricFiles, int waterFiles, int garbageFiles) {}

    public List<MonthOverview> overview(int year) {
        if (year < 2000 || year > 2100) {
            throw new BizException("年份不合法");
        }
        List<FeePeriod> periods = decorate(periodMapper.selectList(new LambdaQueryWrapper<FeePeriod>()
                .ge(FeePeriod::getPeriod, year + "-01").le(FeePeriod::getPeriod, year + "-12")
                .orderByAsc(FeePeriod::getPeriod)));
        if (periods.isEmpty()) {
            return List.of();
        }
        String ids = periods.stream().map(x -> String.valueOf(x.getId())).collect(Collectors.joining(","));
        Map<Long, BigDecimal> dueByPeriod = new LinkedHashMap<>();
        Map<Long, Integer> countByPeriod = new LinkedHashMap<>();
        for (Map<String, Object> r : jdbc.queryForList(
                "SELECT fee_period_id, COUNT(*) AS c, COALESCE(SUM(total_due), 0) AS s FROM eng_fee_notice"
                        + " WHERE deleted = 0 AND fee_period_id IN (" + ids + ") GROUP BY fee_period_id")) {
            Long id = ((Number) r.get("fee_period_id")).longValue();
            countByPeriod.put(id, ((Number) r.get("c")).intValue());
            dueByPeriod.put(id, (BigDecimal) r.get("s"));
        }
        Map<String, Integer> files = new LinkedHashMap<>();
        for (Map<String, Object> r : jdbc.queryForList(
                "SELECT biz_type, biz_id, COUNT(*) AS c FROM sys_file WHERE deleted = 0"
                        + " AND biz_type IN ('energy_fee_electric','energy_fee_water','energy_fee_garbage')"
                        + " AND biz_id IN (" + ids + ") GROUP BY biz_type, biz_id")) {
            files.put(r.get("biz_type") + ":" + r.get("biz_id"), ((Number) r.get("c")).intValue());
        }
        List<MonthOverview> out = new ArrayList<>();
        for (FeePeriod p : periods) {
            Sheet e = sheetOf(p, FeeNoticeCalculator.TYPE_ELECTRIC);
            Sheet w = sheetOf(p, FeeNoticeCalculator.TYPE_WATER);
            GarbageSheet g = garbageOf(p);
            BigDecimal garbageFee = BigDecimal.ZERO;
            for (GarbageRow row : g.rows()) {
                garbageFee = garbageFee.add(nz(row.domesticFee())).add(nz(row.industrialFee()));
            }
            int count = countByPeriod.getOrDefault(p.getId(), 0);
            out.add(new MonthOverview(p.getPeriod(), p.getId(), p.getStatus(), p.getNoticeStale(),
                    nz(e.total()), e.totalFee(), nz(w.total()), w.totalFee(),
                    nz(p.getDomesticGarbageAmount()).add(nz(p.getIndustrialGarbageAmount())), garbageFee,
                    count == 0 ? null : dueByPeriod.get(p.getId()), count,
                    files.getOrDefault("energy_fee_electric:" + p.getId(), 0),
                    files.getOrDefault("energy_fee_water:" + p.getId(), 0),
                    files.getOrDefault("energy_fee_garbage:" + p.getId(), 0)));
        }
        return out;
    }

    // ------------------------------------------------------------------ 删除通知单

    /**
     * 删除通知单:指定若干张,或 all=true 一键删除本期全部。
     * 已确认出账的通知单连同它生成的账单一起删,但账单收过款的不能删(要先红冲)。
     * 删掉的户在重新生成通知单时会按读数重新出现;想永久去掉某个区域/用户,请在电费、水费页删除对应表计。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> deleteNotices(Long periodId, List<Long> ids, boolean all) {
        payments.lockPeriod(periodId);
        FeePeriod p = require(periodId);
        LambdaQueryWrapper<FeeNotice> qw = new LambdaQueryWrapper<FeeNotice>().eq(FeeNotice::getFeePeriodId, periodId);
        if (!all) {
            if (ids == null || ids.isEmpty()) {
                throw new BizException("请先选择要删除的通知单");
            }
            qw.in(FeeNotice::getId, ids);
        }
        List<FeeNotice> targets = noticeMapper.selectList(qw.orderByAsc(FeeNotice::getBillId));
        Map<String, Object> m = new LinkedHashMap<>();
        if (targets.isEmpty()) {
            m.put("deleted", 0);
            m.put("bills", 0);
            return m;
        }
        payments.assertCanDelete(targets);
        int paid = 0;
        for (FeeNotice n : targets) {
            Bill b = n.getBillId() == null ? null : billMapper.lockActive(n.getBillId());
            if (b != null && b.getPaidAmount() != null && b.getPaidAmount().signum() > 0) {
                paid++;
            }
        }
        if (paid > 0) {
            throw new BizException("有 " + paid + " 张通知单对应的账单已收款,不能删除;请先在收款记录里红冲后重试");
        }
        int bills = 0;
        List<Long> noticeIds = new ArrayList<>();
        for (FeeNotice n : targets) {
            noticeIds.add(n.getId());
            if (n.getBillId() != null && billMapper.lockActive(n.getBillId()) != null) {
                billMapper.deleteById(n.getBillId());
                bills++;
            }
        }
        itemMapper.delete(new LambdaQueryWrapper<FeeNoticeItem>().in(FeeNoticeItem::getNoticeId, noticeIds));
        noticeMapper.deleteBatchIds(noticeIds);
        if (paymentSummaryService != null) {
            paymentSummaryService.onNoticesDeleted(PaymentSummaryAndCarryoverService.MODE_UTILITY, noticeIds);
        }

        List<FeeNotice> left = noticeMapper.selectList(new LambdaQueryWrapper<FeeNotice>().eq(FeeNotice::getFeePeriodId, periodId));
        BigDecimal due = BigDecimal.ZERO;
        for (FeeNotice n : left) {
            due = due.add(nz(n.getTotalDue()));
        }
        periodMapper.update(null, new LambdaUpdateWrapper<FeePeriod>().eq(FeePeriod::getId, periodId)
                .set(FeePeriod::getNoticeCount, left.size()).set(FeePeriod::getTotalAmount, due));
        if (left.isEmpty() && FeePeriod.ST_CONFIRMED.equals(p.getStatus())) {
            snapshotMapper.delete(new LambdaQueryWrapper<FeeSnapshot>().eq(FeeSnapshot::getFeePeriodId, periodId));
            periodMapper.update(null, new LambdaUpdateWrapper<FeePeriod>().eq(FeePeriod::getId, periodId)
                    .set(FeePeriod::getStatus, FeePeriod.ST_DRAFT));
        }
        m.put("deleted", noticeIds.size());
        m.put("bills", bills);
        return m;
    }

    // ------------------------------------------------------------------ 应收金额校准（核对原导入表格 / 尾差）

    public record CalibrateNoticeInput(Long noticeId, BigDecimal targetTotalDue, String remark) {}

    private static final String CALIBRATE_ITEM_NAME = "系统与原表核算差异校准";

    /** 解析用户上传的原 Excel 对账表（支持「应收收费明细表」横向矩阵及常规纵表），返回逐户比对建议 */
    public Map<String, Object> parseCalibrationExcel(Long periodId, org.springframework.web.multipart.MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BizException("请上传有效的水电费 Excel 文件（.xlsx / .xls）");
        }
        require(periodId);
        List<FeeNotice> curNotices = notices(periodId);
        Map<String, BigDecimal> parsedByCompany = new LinkedHashMap<>();

        try (var is = file.getInputStream();
             org.apache.poi.ss.usermodel.Workbook wb = org.apache.poi.ss.usermodel.WorkbookFactory.create(is)) {
            org.apache.poi.ss.usermodel.DataFormatter fmt = new org.apache.poi.ss.usermodel.DataFormatter();
            org.apache.poi.ss.usermodel.FormulaEvaluator eval = wb.getCreationHelper().createFormulaEvaluator();

            // 按名称优先级扫描所有 sheet：优先「应收收费明细表 / 明细 / 汇总」
            List<org.apache.poi.ss.usermodel.Sheet> sheets = new ArrayList<>();
            for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                sheets.add(wb.getSheetAt(i));
            }
            sheets.sort((a, b) -> {
                int sa = scoreSheetName(a.getSheetName());
                int sb = scoreSheetName(b.getSheetName());
                return Integer.compare(sb, sa);
            });

            for (org.apache.poi.ss.usermodel.Sheet sh : sheets) {
                extractMatrixFromSheet(sh, fmt, eval, parsedByCompany);
                if (parsedByCompany.isEmpty()) {
                    extractVerticalTableFromSheet(sh, fmt, eval, parsedByCompany);
                }
                if (!parsedByCompany.isEmpty()) break;
            }
            // 若仍为空，尝试从逐户分 sheet 中抽取
            if (parsedByCompany.isEmpty()) {
                for (org.apache.poi.ss.usermodel.Sheet sh : sheets) {
                    extractSingleNoticeSheet(sh, fmt, eval, parsedByCompany);
                }
            }
        } catch (BizException be) {
            throw be;
        } catch (Exception e) {
            throw new BizException("解析 Excel 失败，请确认文件格式为 .xlsx / .xls：" + e.getMessage());
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        int matchedCount = 0;
        int diffCount = 0;
        for (FeeNotice n : curNotices) {
            BigDecimal excelDue = findMatchedExcelAmount(n, parsedByCompany);
            if (excelDue != null) matchedCount++;
            BigDecimal curDue = nz(n.getTotalDue()).setScale(2, RoundingMode.HALF_UP);
            BigDecimal diff = excelDue != null ? excelDue.subtract(curDue).setScale(2, RoundingMode.HALF_UP) : null;
            if (diff != null && diff.abs().compareTo(new BigDecimal("0.01")) >= 0) diffCount++;

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("noticeId", n.getId());
            row.put("noticeNo", n.getNoticeNo());
            row.put("tenantName", n.getTenantName());
            row.put("unitName", n.getUnitName());
            row.put("currentTotalDue", curDue);
            row.put("receivedAmount", n.getReceivedAmount());
            row.put("excelTotalDue", excelDue);
            row.put("targetTotalDue", excelDue != null ? excelDue : curDue);
            row.put("diff", diff);
            rows.add(row);
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("parsedEntryCount", parsedByCompany.size());
        res.put("matchedCount", matchedCount);
        res.put("diffCount", diffCount);
        res.put("rows", rows);
        return res;
    }

    /**
     * 按校准后的应收合计逐户精准调平通知单（支持已确认出账与草稿账期）：
     * - 通过「系统与原表核算差异校准」手工收费行记录差额，完整保留水/电/垃圾分项明细与所有已传回执/发票；
     * - 同步重算费用小计、本期应收合计、通知单缴费状态（已缴/部分缴）、账期总应收及未收款财务账单金额。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> calibrateNotices(Long periodId, List<CalibrateNoticeInput> inputs) {
        payments.lockPeriod(periodId);
        FeePeriod p = require(periodId);
        if (inputs == null || inputs.isEmpty()) {
            return Map.of("updatedNotices", 0, "syncedBills", 0, "skippedPaidBills", 0,
                    "periodTotalAmount", nz(p.getTotalAmount()));
        }
        int updatedNotices = 0;
        int syncedBills = 0;
        int skippedPaidBills = 0;

        for (CalibrateNoticeInput in : inputs) {
            if (in == null || in.noticeId() == null || in.targetTotalDue() == null) continue;
            if (in.targetTotalDue().signum() < 0) {
                throw new BizException("目标应收金额不能为负数");
            }
            FeeNotice n = noticeMapper.selectById(in.noticeId());
            if (n == null || !java.util.Objects.equals(n.getFeePeriodId(), periodId)) continue;

            BigDecimal target = FeeNoticeCalculator.money(in.targetTotalDue());
            BigDecimal current = FeeNoticeCalculator.money(nz(n.getTotalDue()));
            BigDecimal diff = target.subtract(current).setScale(2, RoundingMode.HALF_UP);
            if (diff.abs().compareTo(new BigDecimal("0.01")) < 0) continue;

            List<FeeNoticeItem> curItems = itemMapper.selectList(
                    new LambdaQueryWrapper<FeeNoticeItem>()
                            .eq(FeeNoticeItem::getNoticeId, n.getId())
                            .orderByAsc(FeeNoticeItem::getSort));
            FeeNoticeItem calItem = curItems.stream()
                    .filter(it -> it.isManualItem() && CALIBRATE_ITEM_NAME.equals(it.getFeeItem()))
                    .findFirst()
                    .orElse(null);

            String note = StringUtils.hasText(in.remark()) ? in.remark().trim() : "按原导入表/实收核对校准应收";
            if (calItem != null) {
                BigDecimal nextAmt = FeeNoticeCalculator.money(nz(calItem.getAmount()).add(diff));
                if (nextAmt.abs().compareTo(new BigDecimal("0.01")) < 0) {
                    itemMapper.deleteById(calItem.getId());
                } else {
                    calItem.setAmount(nextAmt);
                    calItem.setRemark(note);
                    itemMapper.updateById(calItem);
                }
            } else {
                long top = curItems.stream().filter(i -> !i.isManualItem() && !i.isDetail()).count();
                FeeNoticeItem item = new FeeNoticeItem();
                item.setNoticeId(n.getId());
                item.setFeePeriodId(periodId);
                item.setItemType(FeeNoticeItem.T_CUSTOM);
                item.setManual(1);
                item.setSeq(String.valueOf(top + curItems.stream().filter(FeeNoticeItem::isManualItem).count() + 1));
                item.setFeeItem(CALIBRATE_ITEM_NAME);
                item.setUnit("元");
                item.setAmount(diff);
                item.setRemark(note);
                item.setSort(990);
                itemMapper.insert(item);
            }

            List<FeeNoticeItem> after = itemMapper.selectList(
                    new LambdaQueryWrapper<FeeNoticeItem>()
                            .eq(FeeNoticeItem::getNoticeId, n.getId())
                            .orderByAsc(FeeNoticeItem::getSort));
            FeeNoticeCalculator.applyOtherFee(n, after);
            FeeNoticeCalculator.recalcTotals(n);
            n.setPaymentStatus(FeeNoticePaymentService.resolvePaymentStatus(
                    n.getTotalDue(), n.getReceivedAmount(), n.getPaymentStatus()));
            noticeMapper.updateById(n);
            updatedNotices++;

            if (n.getBillId() != null) {
                Bill bill = billMapper.lockActive(n.getBillId());
                if (bill != null) {
                    if (bill.getPaidAmount() == null || bill.getPaidAmount().signum() == 0) {
                        billMapper.update(null, new LambdaUpdateWrapper<Bill>()
                                .eq(Bill::getId, bill.getId())
                                .set(Bill::getAmount, FeeNoticeCalculator.money(nz(n.getSubtotal()))));
                        syncedBills++;
                    } else {
                        skippedPaidBills++;
                    }
                }
            }
        }

        List<FeeNotice> allLeft = noticeMapper.selectList(
                new LambdaQueryWrapper<FeeNotice>().eq(FeeNotice::getFeePeriodId, periodId));
        BigDecimal totalDueSum = allLeft.stream().map(n -> nz(n.getTotalDue())).reduce(BigDecimal.ZERO, BigDecimal::add);
        periodMapper.update(null, new LambdaUpdateWrapper<FeePeriod>()
                .eq(FeePeriod::getId, periodId)
                .set(FeePeriod::getTotalAmount, FeeNoticeCalculator.money(totalDueSum)));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("updatedNotices", updatedNotices);
        out.put("syncedBills", syncedBills);
        out.put("skippedPaidBills", skippedPaidBills);
        out.put("periodTotalAmount", FeeNoticeCalculator.money(totalDueSum));
        return out;
    }

    private static int scoreSheetName(String name) {
        if (!StringUtils.hasText(name)) return 0;
        if (name.contains("应收收费明细")) return 10;
        if (name.contains("明细") || name.contains("汇总")) return 6;
        return 1;
    }

    private void extractMatrixFromSheet(org.apache.poi.ss.usermodel.Sheet sh,
                                        org.apache.poi.ss.usermodel.DataFormatter fmt,
                                        org.apache.poi.ss.usermodel.FormulaEvaluator eval,
                                        Map<String, BigDecimal> out) {
        int maxRow = Math.min(sh.getLastRowNum(), 45);
        int headerRowIdx = -1;
        Map<Integer, String> colNames = new LinkedHashMap<>();
        for (int r = 0; r <= maxRow; r++) {
            org.apache.poi.ss.usermodel.Row row = sh.getRow(r);
            if (row == null) continue;
            String label0 = cellStr(row.getCell(0), fmt, eval);
            String label1 = cellStr(row.getCell(1), fmt, eval);
            if (label0.contains("序号") || label1.contains("费用项目")) {
                for (int c = 2; c < row.getLastCellNum(); c++) {
                    String h = cellStr(row.getCell(c), fmt, eval);
                    if (!StringUtils.hasText(h) || h.contains("计费期间") || h.contains("合计") || h.contains("金额/元")) continue;
                    String company = h.split("[\\r\\n（(]")[0].trim();
                    if (StringUtils.hasText(company) && company.length() >= 2) {
                        colNames.put(c, company);
                    }
                }
                if (!colNames.isEmpty()) {
                    headerRowIdx = r;
                    break;
                }
            }
        }
        if (headerRowIdx < 0 || colNames.isEmpty()) return;

        int targetRow = -1;
        for (int r = headerRowIdx + 1; r <= maxRow; r++) {
            org.apache.poi.ss.usermodel.Row row = sh.getRow(r);
            if (row == null) continue;
            String lbl = cellStr(row.getCell(1), fmt, eval) + " " + cellStr(row.getCell(0), fmt, eval);
            if (lbl.contains("本期应收合计") || lbl.contains("应收合计") || lbl.contains("本期应收")) {
                targetRow = r;
                break;
            }
        }
        if (targetRow < 0) return;

        org.apache.poi.ss.usermodel.Row dataRow = sh.getRow(targetRow);
        for (Map.Entry<Integer, String> e : colNames.entrySet()) {
            BigDecimal val = cellMoney(dataRow.getCell(e.getKey()), fmt, eval);
            if (val != null) {
                out.put(e.getValue(), val);
            }
        }
    }

    private void extractVerticalTableFromSheet(org.apache.poi.ss.usermodel.Sheet sh,
                                               org.apache.poi.ss.usermodel.DataFormatter fmt,
                                               org.apache.poi.ss.usermodel.FormulaEvaluator eval,
                                               Map<String, BigDecimal> out) {
        int maxRow = Math.min(sh.getLastRowNum(), 200);
        int nameCol = -1, amtCol = -1, headerRow = -1;
        for (int r = 0; r <= Math.min(maxRow, 15); r++) {
            org.apache.poi.ss.usermodel.Row row = sh.getRow(r);
            if (row == null) continue;
            int candName = -1, candAmt = -1, amtPriority = 0;
            for (int c = 0; c < row.getLastCellNum(); c++) {
                String txt = cellStr(row.getCell(c), fmt, eval);
                if (!StringUtils.hasText(txt)) continue;
                if (txt.contains("租户") || txt.contains("公司") || txt.contains("单位名称") || "单位".equals(txt)) {
                    if (candName < 0) candName = c;
                }
                int p = txt.contains("本期应收合计") ? 4 : (txt.contains("应收合计") ? 3 : (txt.contains("应收金额") ? 2 : (txt.contains("应收") ? 1 : 0)));
                if (p > amtPriority) {
                    amtPriority = p;
                    candAmt = c;
                }
            }
            if (candName >= 0 && candAmt >= 0) {
                nameCol = candName;
                amtCol = candAmt;
                headerRow = r;
                break;
            }
        }
        if (headerRow < 0) return;
        for (int r = headerRow + 1; r <= maxRow; r++) {
            org.apache.poi.ss.usermodel.Row row = sh.getRow(r);
            if (row == null) continue;
            String name = cellStr(row.getCell(nameCol), fmt, eval);
            if (!StringUtils.hasText(name) || name.contains("合计") || name.contains("总计")) continue;
            BigDecimal val = cellMoney(row.getCell(amtCol), fmt, eval);
            if (val != null) out.put(name.trim(), val);
        }
    }

    private void extractSingleNoticeSheet(org.apache.poi.ss.usermodel.Sheet sh,
                                          org.apache.poi.ss.usermodel.DataFormatter fmt,
                                          org.apache.poi.ss.usermodel.FormulaEvaluator eval,
                                          Map<String, BigDecimal> out) {
        String sname = sh.getSheetName();
        if (!StringUtils.hasText(sname) || sname.contains("汇总") || sname.contains("分摊")) return;
        for (int r = 0; r <= Math.min(sh.getLastRowNum(), 60); r++) {
            org.apache.poi.ss.usermodel.Row row = sh.getRow(r);
            if (row == null) continue;
            String line = "";
            for (int c = 0; c < Math.min(row.getLastCellNum(), 12); c++) {
                line += cellStr(row.getCell(c), fmt, eval) + " ";
            }
            if (line.contains("本期应收合计") || line.contains("应收合计")) {
                for (int c = row.getLastCellNum() - 1; c >= 0; c--) {
                    BigDecimal val = cellMoney(row.getCell(c), fmt, eval);
                    if (val != null) {
                        out.put(sname.trim(), val);
                        return;
                    }
                }
            }
        }
    }

    private static BigDecimal findMatchedExcelAmount(FeeNotice n, Map<String, BigDecimal> parsed) {
        if (parsed.isEmpty() || !StringUtils.hasText(n.getTenantName())) return null;
        String full = normCorp(n.getTenantName());
        String shortForm = normCorp(n.getTenantName()
                .replaceAll("(?:有限责任公司|股份有限公司|有限公司|公司)$", "")
                .replaceAll("^(?:广州|广东|深圳|佛山|中国)", ""));
        for (Map.Entry<String, BigDecimal> e : parsed.entrySet()) {
            String k = normCorp(e.getKey());
            if (k.isEmpty()) continue;
            if (k.equals(full) || (!shortForm.isEmpty() && (k.equals(shortForm) || full.contains(k) || k.contains(shortForm)))) {
                return e.getValue();
            }
        }
        return null;
    }

    private static String normCorp(String s) {
        if (!StringUtils.hasText(s)) return "";
        return s.trim().replace('（', '(').replace('）', ')').replaceAll("[\\s　]+", "");
    }

    private static String cellStr(org.apache.poi.ss.usermodel.Cell cell,
                                  org.apache.poi.ss.usermodel.DataFormatter fmt,
                                  org.apache.poi.ss.usermodel.FormulaEvaluator eval) {
        if (cell == null) return "";
        try {
            return fmt.formatCellValue(cell, eval).trim();
        } catch (Exception e) {
            return "";
        }
    }

    private static BigDecimal cellMoney(org.apache.poi.ss.usermodel.Cell cell,
                                        org.apache.poi.ss.usermodel.DataFormatter fmt,
                                        org.apache.poi.ss.usermodel.FormulaEvaluator eval) {
        if (cell == null) return null;
        try {
            if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.NUMERIC) {
                return BigDecimal.valueOf(cell.getNumericCellValue()).setScale(2, RoundingMode.HALF_UP);
            }
            if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.FORMULA && eval != null) {
                var cv = eval.evaluate(cell);
                if (cv != null && cv.getCellType() == org.apache.poi.ss.usermodel.CellType.NUMERIC) {
                    return BigDecimal.valueOf(cv.getNumberValue()).setScale(2, RoundingMode.HALF_UP);
                }
            }
            String txt = fmt.formatCellValue(cell, eval).replace(",", "").replace("¥", "").replace("￥", "").replace("元", "").trim();
            if (txt.matches("-?\\d+(?:\\.\\d+)?")) {
                return new BigDecimal(txt).setScale(2, RoundingMode.HALF_UP);
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    // ------------------------------------------------------------------ 增减区域 / 用户(表计)

    public record MeterInput(Long id, String energyType, String area, String customerName, String code,
                             BigDecimal ratio, Integer sharePublic, BigDecimal leaseArea, BigDecimal lastReading,
                             Long roomId) {}

    /**
     * 新增或修改一块租户分表(= 一个区域下的一个用户)。新增时表计编号可不填,自动按「电/水 + 区域」生成。
     * 计租面积没填且同区域已有表计填过时沿用,免得同一单元要重复填。
     */
    @Transactional(rollbackFor = Exception.class)
    public Meter saveMeter(MeterInput in) {
        String type = in.energyType() == null ? null : in.energyType().trim();
        String area = in.area() == null ? "" : in.area().trim();
        if (in.id() == null) {
            if (!FeeNoticeCalculator.TYPE_ELECTRIC.equals(type) && !FeeNoticeCalculator.TYPE_WATER.equals(type)) {
                throw new BizException("表计类型只能是「电」或「水」");
            }
            if (area.isEmpty()) {
                throw new BizException("请填写区域,如 2层D区");
            }
            validateMeter(in);
            Meter m = new Meter();
            m.setEnergyType(type);
            m.setArea(area);
            m.setCustomerName(trimToNull(in.customerName()));
            m.setName(area + (StringUtils.hasText(in.customerName()) ? " " + in.customerName().trim() : ""));
            m.setCode(StringUtils.hasText(in.code()) ? in.code().trim() : nextMeterCode(type, area));
            if (meterMapper.selectCount(new LambdaQueryWrapper<Meter>().eq(Meter::getCode, m.getCode())) > 0) {
                throw new BizException("表计编号「" + m.getCode() + "」已存在");
            }
            m.setMeterRole("TENANT");
            m.setSharePublic(in.sharePublic() != null && in.sharePublic() == 0 ? 0 : 1);
            m.setRatio(in.ratio() == null || in.ratio().signum() <= 0 ? BigDecimal.ONE : in.ratio());
            m.setLastReading(in.lastReading() == null ? BigDecimal.ZERO : in.lastReading());
            m.setRoomId(in.roomId());
            m.setStatus(1);
            m.setLeaseArea(in.leaseArea() != null ? in.leaseArea() : sameAreaLeaseArea(area, m.getRoomId(), m.getCustomerName()));
            try {
                meterMapper.insert(m);
            } catch (DuplicateKeyException e) {
                throw new BizException("表计编号「" + m.getCode() + "」已存在");
            }
            touchDrafts();
            return m;
        }
        Meter m = meterMapper.selectById(in.id());
        if (m == null) {
            throw new BizException("表计不存在: " + in.id());
        }
        validateMeter(in);
        LambdaUpdateWrapper<Meter> uw = new LambdaUpdateWrapper<Meter>().eq(Meter::getId, m.getId());
        if (!area.isEmpty()) {
            uw.set(Meter::getArea, area);
        }
        if (in.customerName() != null) {
            uw.set(Meter::getCustomerName, trimToNull(in.customerName()));
        }
        if (in.ratio() != null && in.ratio().signum() > 0) {
            uw.set(Meter::getRatio, in.ratio());
        }
        if (in.sharePublic() != null) {
            uw.set(Meter::getSharePublic, in.sharePublic() == 0 ? 0 : 1);
        }
        if (in.roomId() != null) {
            uw.set(Meter::getRoomId, in.roomId());
        }
        meterMapper.update(null, uw);
        if (in.leaseArea() != null) {
            String targetArea = area.isEmpty() ? m.getArea() : area;
            setUnitLeaseArea(m.getId(), targetArea, in.roomId() == null ? m.getRoomId() : in.roomId(),
                    in.customerName() == null ? m.getCustomerName() : trimToNull(in.customerName()), in.leaseArea());
        }
        touchDrafts();
        return meterMapper.selectById(m.getId());
    }

    /** 删除区域/用户:把这些表计逻辑删除。历史已出账月份读冻结快照,不受影响 */
    @Transactional(rollbackFor = Exception.class)
    public int deleteMeters(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            throw new BizException("请选择要删除的区域/用户");
        }
        int n = meterMapper.deleteBatchIds(ids);
        touchDrafts();
        return n;
    }

    private static void validateMeter(MeterInput in) {
        for (BigDecimal v : new BigDecimal[]{in.leaseArea(), in.lastReading()}) {
            if (v != null && v.signum() < 0) {
                throw new BizException("面积与读数不能为负");
            }
        }
    }

    private String nextMeterCode(String type, String area) {
        String base = (FeeNoticeCalculator.TYPE_ELECTRIC.equals(type) ? "DB-" : "SB-") + area;
        String code = base;
        int i = 2;
        while (meterMapper.selectCount(new LambdaQueryWrapper<Meter>().eq(Meter::getCode, code)) > 0) {
            code = base + "-" + i++;
        }
        return code;
    }

    private void setUnitLeaseArea(Long meterId, String area, Long roomId, String customer, BigDecimal size) {
        var update = new LambdaUpdateWrapper<Meter>().set(Meter::getLeaseArea, size);
        if (!StringUtils.hasText(area) || (roomId == null && !StringUtils.hasText(customer))) {
            update.eq(Meter::getId, meterId);
        } else {
            update.eq(Meter::getArea, area).eq(roomId != null, Meter::getRoomId, roomId)
                    .isNull(roomId == null, Meter::getRoomId).eq(roomId == null, Meter::getCustomerName, customer);
        }
        meterMapper.update(null, update);
    }

    private BigDecimal sameAreaLeaseArea(String area, Long roomId, String customer) {
        if (roomId == null && !StringUtils.hasText(customer)) return null;
        return meterMapper.selectList(new LambdaQueryWrapper<Meter>().eq(Meter::getArea, area)
                .eq(roomId != null, Meter::getRoomId, roomId).isNull(roomId == null, Meter::getRoomId)
                .eq(roomId == null, Meter::getCustomerName, customer).isNotNull(Meter::getLeaseArea))
                .stream().map(Meter::getLeaseArea).filter(a -> a.signum() > 0).max(BigDecimal::compareTo).orElse(null);
    }

    private static String trimToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    // ------------------------------------------------------------------ 表计关联规则

    /** 查询某账期当前能源工作表生效的表计关联规则 */
    private List<MeterLink> activeLinksFor(FeePeriod p, List<SheetRow> rows) {
        if (meterLinkMapper == null || rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<Long> meterIds = rows.stream().map(SheetRow::getMeterId).filter(java.util.Objects::nonNull).toList();
        if (meterIds.isEmpty()) {
            return List.of();
        }
        List<MeterLink> candidates = meterLinkMapper.selectList(new LambdaQueryWrapper<MeterLink>()
                .eq(MeterLink::getStatus, 1)
                .in(MeterLink::getSourceMeterId, meterIds)
                .in(MeterLink::getTargetMeterId, meterIds)
                .orderByAsc(MeterLink::getId));
        if (candidates.isEmpty()) {
            return List.of();
        }
        String periodStr = p == null ? null : p.getPeriod();
        return candidates.stream()
                .filter(l -> !StringUtils.hasText(l.getEffectiveFrom())
                        || !StringUtils.hasText(periodStr)
                        || periodStr.compareTo(l.getEffectiveFrom().trim()) >= 0)
                .toList();
    }

    /** 查询指定能源类型的全部表计关联规则 */
    public List<MeterLink> listMeterLinks(String energyType) {
        if (meterLinkMapper == null) {
            return List.of();
        }
        List<MeterLink> all = meterLinkMapper.selectList(new LambdaQueryWrapper<MeterLink>().orderByAsc(MeterLink::getId));
        if (!StringUtils.hasText(energyType) || all.isEmpty()) {
            return all;
        }
        List<Long> validIds = meterMapper.selectList(new LambdaQueryWrapper<Meter>()
                        .eq(Meter::getStatus, 1).eq(Meter::getEnergyType, energyType))
                .stream().map(Meter::getId).toList();
        if (validIds.isEmpty()) {
            return List.of();
        }
        var idSet = new java.util.HashSet<>(validIds);
        return all.stream()
                .filter(l -> idSet.contains(l.getSourceMeterId()) && idSet.contains(l.getTargetMeterId()))
                .toList();
    }

    /** 新增或修改表计关联规则 */
    @Transactional(rollbackFor = Exception.class)
    public MeterLink saveMeterLink(MeterLink input) {
        if (meterLinkMapper == null) {
            throw new BizException("表计关联服务未启用");
        }
        if (input == null || input.getSourceMeterId() == null || input.getTargetMeterId() == null) {
            throw new BizException("请选择来源表计与目标表计");
        }
        if (input.getSourceMeterId().equals(input.getTargetMeterId())) {
            throw new BizException("来源表计与目标表计不能是同一块表");
        }
        String linkType = input.getLinkType() == null ? "" : input.getLinkType().trim().toUpperCase();
        if (!MeterLink.TYPE_SPLIT.equals(linkType) && !MeterLink.TYPE_DEDUCT.equals(linkType)) {
            throw new BizException("关联类型只能是 SPLIT（共用分摊）或 DEDUCT（子表扣减）");
        }
        BigDecimal ratio = input.getRatio() == null ? BigDecimal.ONE : input.getRatio();
        if (ratio.signum() <= 0 || ratio.compareTo(BigDecimal.ONE) > 0) {
            throw new BizException("比例必须在 0 到 1 之间（例如 0.5 表示 50%，1 表示 100%）");
        }
        Meter src = meterMapper.selectById(input.getSourceMeterId());
        Meter tgt = meterMapper.selectById(input.getTargetMeterId());
        if (src == null || tgt == null) {
            throw new BizException("所选表计不存在");
        }
        if (!java.util.Objects.equals(src.getEnergyType(), tgt.getEnergyType())) {
            throw new BizException("来源表计与目标表计必须是同一种能源类型");
        }
        if (!FeeNoticeCalculator.TYPE_WATER.equals(src.getEnergyType())) {
            throw new BizException("表计关联规则仅适用于水表，电表无需配置共用表关联");
        }
        String effectiveFrom = trimToNull(input.getEffectiveFrom());
        if (effectiveFrom != null) {
            parse(effectiveFrom);
        }
        MeterLink entity;
        if (input.getId() != null) {
            entity = meterLinkMapper.selectById(input.getId());
            if (entity == null) {
                throw new BizException("关联规则不存在: " + input.getId());
            }
        } else {
            entity = new MeterLink();
        }
        entity.setSourceMeterId(input.getSourceMeterId());
        entity.setTargetMeterId(input.getTargetMeterId());
        entity.setLinkType(linkType);
        entity.setRatio(ratio.setScale(4, RoundingMode.HALF_UP));
        entity.setEffectiveFrom(effectiveFrom);
        entity.setRemark(trimToNull(input.getRemark()));
        entity.setStatus(input.getStatus() == null ? 1 : (input.getStatus() == 0 ? 0 : 1));
        if (entity.getId() == null) {
            meterLinkMapper.insert(entity);
        } else {
            meterLinkMapper.updateById(entity);
        }
        touchDrafts();
        return entity;
    }

    /** 删除表计关联规则 */
    @Transactional(rollbackFor = Exception.class)
    public void deleteMeterLink(Long id) {
        if (meterLinkMapper == null || id == null) {
            return;
        }
        meterLinkMapper.deleteById(id);
        touchDrafts();
    }

    // ------------------------------------------------------------------ 工具

    private static YearMonth parse(String period) {
        try {
            return YearMonth.parse(period);
        } catch (Exception e) {
            throw new BizException("账期格式应为 yyyy-MM,如 " + YearMonth.now());
        }
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
