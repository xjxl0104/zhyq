package com.zhyq.park.energy.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.energy.entity.FeeNotice;
import com.zhyq.park.energy.entity.FeeNoticeItem;
import com.zhyq.park.energy.entity.FeePeriod;
import com.zhyq.park.energy.entity.FeeSnapshot;
import com.zhyq.park.energy.entity.Meter;
import com.zhyq.park.energy.entity.Reading;
import com.zhyq.park.energy.mapper.FeeNoticeItemMapper;
import com.zhyq.park.energy.mapper.FeeNoticeMapper;
import com.zhyq.park.energy.mapper.FeePeriodMapper;
import com.zhyq.park.energy.mapper.FeeSnapshotMapper;
import com.zhyq.park.energy.mapper.MeterMapper;
import com.zhyq.park.energy.mapper.ReadingMapper;
import com.zhyq.park.energy.service.FeeNoticeCalculator.SheetRow;
import com.zhyq.park.finance.entity.Bill;
import com.zhyq.park.finance.mapper.BillMapper;
import com.zhyq.park.file.entity.SysFile;
import com.zhyq.park.file.mapper.SysFileMapper;
import com.zhyq.park.file.service.FileStorageService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class FeeNoticeServiceTest {

    @Mock private FeePeriodMapper periodMapper;
    @Mock private FeeNoticeMapper noticeMapper;
    @Mock private FeeNoticeItemMapper itemMapper;
    @Mock private MeterMapper meterMapper;
    @Mock private ReadingMapper readingMapper;
    @Mock private BillMapper billMapper;
    @Mock private JdbcTemplate jdbc;
    @Mock private FeeSnapshotMapper snapshotMapper;
    @Mock private FeeNoticePaymentService payments;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private FeeNoticeService service;

    /** LambdaUpdateWrapper.set(...) 需要表信息;单测里没有 Spring 容器,手动登记一次 */
    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        for (Class<?> c : new Class<?>[]{FeePeriod.class, FeeNotice.class, FeeNoticeItem.class, SysFile.class, Meter.class, Reading.class}) {
            TableInfoHelper.initTableInfo(assistant, c);
        }
    }

    @BeforeEach
    void setUp() {
        service = new FeeNoticeService(periodMapper, noticeMapper, itemMapper, meterMapper, readingMapper,
                billMapper, jdbc, snapshotMapper, objectMapper, payments);
    }

    private static FeePeriod period(String status) {
        FeePeriod p = new FeePeriod();
        p.setId(1L);
        p.setPeriod("2026-10");
        p.setStatus(status);
        return p;
    }

    private static FeeNotice notice(long id, Long billId) {
        FeeNotice n = new FeeNotice();
        n.setId(id);
        n.setFeePeriodId(1L);
        n.setBillId(billId);
        n.setTotalDue(new BigDecimal("10"));
        return n;
    }

    @Test
    void noticesPresentLegacyNullPaymentStatusAsUnpaid() {
        FeeNotice n = notice(11L, null);
        when(noticeMapper.selectList(any())).thenReturn(List.of(n));
        assertThat(service.notices(1L).get(0).getPaymentStatus()).isZero();
    }

    @Test
    void regenerationRefusesToLosePaidHouseholdOrPaymentAttachmentsBeforeDeletingAnything() {
        SysFileMapper files = mock(SysFileMapper.class);
        FeeNoticePaymentService realPayments = new FeeNoticePaymentService(jdbc, noticeMapper, itemMapper, files, mock(FileStorageService.class));
        service = new FeeNoticeService(periodMapper, noticeMapper, itemMapper, meterMapper, readingMapper,
                billMapper, jdbc, snapshotMapper, objectMapper, realPayments);
        when(jdbc.queryForList(contains("FOR UPDATE"), eq(Long.class), eq(1L))).thenReturn(List.of(1L));
        FeePeriod p = period(FeePeriod.ST_DRAFT); p.setWaterTotalUsage(BigDecimal.ZERO);
        when(periodMapper.selectById(1L)).thenReturn(p);
        FeeNotice old = notice(11L, null); old.setTenantRefId(7L); old.setTenantName("原租户"); old.setPaymentStatus(1);
        when(noticeMapper.selectList(any())).thenReturn(List.of(old));
        assertThatThrownBy(() -> service.generate(1L)).isInstanceOf(BizException.class).hasMessageContaining("原租户");
        old.setPaymentStatus(0);
        SysFile evidence = new SysFile(); evidence.setBizId(11L);
        when(files.selectList(any())).thenReturn(List.of(evidence));
        assertThatThrownBy(() -> service.generate(1L)).hasMessageContaining("附件");
        verify(itemMapper, never()).delete(any());
        verify(noticeMapper, never()).delete(any());
        verify(noticeMapper, never()).insert(any(FeeNotice.class));
    }

    @Test
    void regenerationPreservesPaymentStatusAndMovesEvidenceToReplacementNotice() {
        SysFileMapper files = mock(SysFileMapper.class);
        FeeNoticePaymentService realPayments = new FeeNoticePaymentService(jdbc, noticeMapper, itemMapper, files, mock(FileStorageService.class));
        service = new FeeNoticeService(periodMapper, noticeMapper, itemMapper, meterMapper, readingMapper,
                billMapper, jdbc, snapshotMapper, objectMapper, realPayments);
        when(jdbc.queryForList(contains("FOR UPDATE"), eq(Long.class), eq(1L))).thenReturn(List.of(1L));
        FeePeriod p = period(FeePeriod.ST_DRAFT); p.setWaterTotalUsage(BigDecimal.ZERO);
        when(periodMapper.selectById(1L)).thenReturn(p);
        Meter meter = new Meter(); meter.setId(7L); meter.setArea("1层A区"); meter.setCustomerName("原租户");
        meter.setEnergyType("水"); meter.setMeterRole("TENANT"); meter.setSharePublic(0); meter.setLastReading(BigDecimal.ZERO);
        when(meterMapper.selectList(any())).thenReturn(List.of(meter), List.of());
        FeeNotice old = notice(11L, null); old.setTenantName("原租户"); old.setPaymentStatus(1);
        when(noticeMapper.selectList(any())).thenReturn(List.of(old));
        SysFile evidence = new SysFile(); evidence.setBizId(11L);
        when(files.selectList(any())).thenReturn(List.of(evidence));
        when(noticeMapper.insert(any(FeeNotice.class))).thenAnswer(call -> {
            call.<FeeNotice>getArgument(0).setId(42L); return 1;
        });
        var result = service.generate(1L);
        assertThat(result.notices()).hasSize(1);
        assertThat(result.notices().get(0).getId()).isEqualTo(42L);
        assertThat(result.notices().get(0).getPaymentStatus()).isEqualTo(1);
        var changes = org.mockito.ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper.class);
        verify(files).update(isNull(), changes.capture());
        changes.getValue().getSqlSegment();
        assertThat(changes.getValue().getParamNameValuePairs().values()).contains(11L, 42L, FeeNoticePaymentService.BIZ_TYPE);
    }

    @Test
    @DisplayName("已确认出账的月份读冻结快照:不再查表计,金额逐分等于确认时的数")
    void confirmedPeriodReadsFrozenSheet() throws Exception {
        FeePeriod p = period(FeePeriod.ST_CONFIRMED);
        when(periodMapper.selectById(1L)).thenReturn(p);
        SheetRow row = new SheetRow();
        row.setMeterId(7L);
        row.setCode("DB-1");
        row.setArea("1层A区");
        row.setEnergyType("电");
        row.setMeterRole("TENANT");
        row.setUsage(new BigDecimal("8003.40"));
        row.setPublicUsage(new BigDecimal("1895.60"));
        row.setFee(new BigDecimal("8243.50"));
        row.setPublicFee(new BigDecimal("1952.47"));
        row.setTotalFee(new BigDecimal("10195.97"));
        FeeNoticeService.Sheet frozen = new FeeNoticeService.Sheet(null, "电", new BigDecimal("176300"), "南网 + 光伏",
                new BigDecimal("8003.40"), new BigDecimal("1895.60"), new BigDecimal("8003.40"), new BigDecimal("1.03"),
                new BigDecimal("10195.97"), List.of(row), List.of("警告"));
        FeeSnapshot snap = new FeeSnapshot();
        snap.setContent(objectMapper.writeValueAsString(frozen));
        when(snapshotMapper.selectOne(any())).thenReturn(snap);

        FeeNoticeService.Sheet read = service.sheet(1L, "电");

        assertThat(read.period()).isSameAs(p);
        assertThat(read.total()).isEqualByComparingTo("176300");
        assertThat(read.totalFee()).isEqualByComparingTo("10195.97");
        assertThat(read.rows()).hasSize(1);
        assertThat(read.rows().get(0).getCode()).isEqualTo("DB-1");
        assertThat(read.rows().get(0).getTotalFee()).isEqualByComparingTo("10195.97");
        verify(meterMapper, never()).selectList(any());
    }

    @Test
    @DisplayName("生成通知单之后又改了读数 → 标记通知单已过期")
    void noticeStaleWhenInputsChangedAfterGenerate() {
        FeePeriod p = period(FeePeriod.ST_DRAFT);
        p.setGeneratedTime(LocalDateTime.of(2026, 11, 1, 10, 0, 0));
        p.setInputsChangedTime(LocalDateTime.of(2026, 11, 1, 10, 5, 0));
        when(periodMapper.selectById(1L)).thenReturn(p);
        assertThat(service.require(1L).getNoticeStale()).isTrue();

        p.setInputsChangedTime(LocalDateTime.of(2026, 11, 1, 9, 59, 0));
        assertThat(service.require(1L).getNoticeStale()).isTrue(); // 旧版草稿要按归属期重算
        p.setCalculationVersion(2);
        assertThat(service.require(1L).getNoticeStale()).isFalse();
    }

    @Test
    @DisplayName("删除通知单:对应账单已收款时拦下,什么都不删")
    void deleteNoticesRefusedWhenBillAlreadyPaid() {
        when(periodMapper.selectById(1L)).thenReturn(period(FeePeriod.ST_CONFIRMED));
        when(noticeMapper.selectList(any())).thenReturn(List.of(notice(11L, 5L)));
        Bill paid = new Bill();
        paid.setId(5L);
        paid.setPaidAmount(new BigDecimal("1.00"));
        when(billMapper.lockActive(5L)).thenReturn(paid);

        assertThatThrownBy(() -> service.deleteNotices(1L, List.of(11L), false))
                .isInstanceOf(BizException.class).hasMessageContaining("已收款");
        verify(billMapper, never()).deleteById(any(java.io.Serializable.class));
        verify(noticeMapper, never()).deleteBatchIds(anyList());
    }

    @Test
    @DisplayName("删除通知单:未收款的连账单一起删,不选任何单据会提示")
    void deleteNoticesRemovesUnpaidBillToo() {
        when(periodMapper.selectById(1L)).thenReturn(period(FeePeriod.ST_DRAFT));
        when(noticeMapper.selectList(any())).thenReturn(List.of(notice(11L, 5L)), List.of());
        Bill unpaid = new Bill();
        unpaid.setId(5L);
        unpaid.setPaidAmount(BigDecimal.ZERO);
        when(billMapper.lockActive(5L)).thenReturn(unpaid);

        var r = service.deleteNotices(1L, List.of(11L), false);

        assertThat(r.get("deleted")).isEqualTo(1);
        assertThat(r.get("bills")).isEqualTo(1);
        verify(billMapper).deleteById(5L);
        verify(noticeMapper).deleteBatchIds(List.of(11L));
        assertThatThrownBy(() -> service.deleteNotices(1L, List.of(), false))
                .isInstanceOf(BizException.class).hasMessageContaining("选择");
    }

    @Test
    @DisplayName("改本月读数时,下个月已确认出账就拦下;下个月是草稿则把上期读数、用量、费用一起改")
    void savingReadingCascadesIntoNextMonthOrRefuses() {
        FeePeriod p = period(FeePeriod.ST_DRAFT);
        p.setElectricPrice(new BigDecimal("1.03"));
        when(periodMapper.selectById(1L)).thenReturn(p);
        Meter meter = new Meter();
        meter.setId(7L);
        meter.setEnergyType("电");
        meter.setRatio(new BigDecimal("30"));
        meter.setLastReading(BigDecimal.ZERO);
        when(meterMapper.selectById(7L)).thenReturn(meter);
        Reading next = new Reading();
        next.setId(99L);
        next.setMeterId(7L);
        next.setPeriod("2026-11");
        next.setPrevReading(new BigDecimal("100"));
        next.setCurrReading(new BigDecimal("160"));
        when(readingMapper.selectOne(any())).thenReturn(null, next);
        FeePeriod nextPeriod = new FeePeriod();
        nextPeriod.setId(2L);
        nextPeriod.setPeriod("2026-11");
        nextPeriod.setStatus(FeePeriod.ST_DRAFT);
        nextPeriod.setElectricPrice(new BigDecimal("1.03"));
        when(periodMapper.selectOne(any())).thenReturn(nextPeriod);

        service.saveReadings(1L, List.of(new FeeNoticeService.ReadingInput(7L, new BigDecimal("100"), new BigDecimal("120"))));

        // 下个月的上期读数 = 本月本期读数 120,用量 = (160 − 120) × 30 = 1200,费用 = 1200 × 1.03
        assertThat(next.getPrevReading()).isEqualByComparingTo("120");
        assertThat(next.getUsageAmount()).isEqualByComparingTo("1200.00");
        assertThat(next.getFee()).isEqualByComparingTo("1236.00");
        verify(readingMapper).updateById(next);

        // 下个月已确认出账 → 不能悄悄改
        nextPeriod.setStatus(FeePeriod.ST_CONFIRMED);
        when(readingMapper.selectOne(any())).thenReturn(null, next);
        assertThatThrownBy(() -> service.saveReadings(1L,
                List.of(new FeeNoticeService.ReadingInput(7L, new BigDecimal("100"), new BigDecimal("125")))))
                .isInstanceOf(BizException.class).hasMessageContaining("已确认出账");
    }

    private static FeeNoticeItem item(long id, String type, String name, String amount, String remark, int manual) {
        FeeNoticeItem it = new FeeNoticeItem();
        it.setId(id);
        it.setNoticeId(3L);
        it.setItemType(type);
        it.setFeeItem(name);
        it.setAmount(amount == null ? null : new BigDecimal(amount));
        it.setRemark(remark);
        it.setManual(manual);
        it.setSort((int) id);
        return it;
    }

    @Test
    @DisplayName("整单调整:改自动行备注 + 整体替换手工收费行,其他费用与应收合计跟着重算")
    void editNoticeReplacesManualItemsAndRecalculates() {
        when(periodMapper.selectById(1L)).thenReturn(period(FeePeriod.ST_DRAFT));
        FeeNotice n = notice(3L, null);
        n.setElectricFee(new BigDecimal("100.00"));
        n.setElectricPublicFee(new BigDecimal("20.00"));
        when(noticeMapper.selectById(3L)).thenReturn(n);
        FeeNoticeItem electric = item(5, FeeNoticeItem.T_ELECTRIC, "电费", "100.00", "自动备注", 0);
        FeeNoticeItem oldOther = item(6, FeeNoticeItem.T_OTHER, "税金", "3.75", null, 1);
        FeeNoticeItem fix = item(901, FeeNoticeItem.T_CUSTOM, "设备维修费", "201.00", null, 1);
        FeeNoticeItem discount = item(902, FeeNoticeItem.T_CUSTOM, "减免", "-50.00", null, 1);
        when(itemMapper.selectList(any())).thenReturn(List.of(electric, oldOther), List.of(electric, fix, discount));

        FeeNotice out = service.editNotice(new FeeNoticeService.NoticeEdit(3L, null, null, new BigDecimal("10"), null,
                "本月含补抄", java.util.Map.of(5L, "手工备注"),
                List.of(new FeeNoticeService.ManualItemInput("设备维修费", null, new BigDecimal("2"), new BigDecimal("100.5"), null, null),
                        new FeeNoticeService.ManualItemInput("减免", null, null, null, new BigDecimal("-50"), "老客户"))));

        assertThat(electric.getRemark()).isEqualTo("手工备注");
        assertThat(electric.getRemarkEdited()).isEqualTo(1);
        verify(itemMapper).deleteById(6L);               // 旧的手工行被整体替换
        verify(itemMapper, times(2)).insert(any(FeeNoticeItem.class));
        assertThat(out.getOtherFee()).isEqualByComparingTo("151.00");   // 201 - 50
        assertThat(out.getOtherFeeNote()).isEqualTo("设备维修费、减免");
        // 小计 100 + 20 + 151 = 271;应收 = 271 - 已付 10
        assertThat(out.getSubtotal()).isEqualByComparingTo("271.00");
        assertThat(out.getTotalDue()).isEqualByComparingTo("261.00");
        assertThat(out.getRemark()).isEqualTo("本月含补抄");
    }

    @Test
    @DisplayName("整单调整:手工行没填名称或金额会被拦下,已出账的月份不能调整")
    void editNoticeValidatesInput() {
        when(noticeMapper.selectById(3L)).thenReturn(notice(3L, null));
        when(itemMapper.selectList(any())).thenReturn(List.of());
        when(periodMapper.selectById(1L)).thenReturn(period(FeePeriod.ST_DRAFT));

        assertThatThrownBy(() -> service.editNotice(new FeeNoticeService.NoticeEdit(3L, null, null, null, null, null, null,
                List.of(new FeeNoticeService.ManualItemInput(" ", null, null, null, new BigDecimal("1"), null)))))
                .isInstanceOf(BizException.class).hasMessageContaining("费用项目");
        assertThatThrownBy(() -> service.editNotice(new FeeNoticeService.NoticeEdit(3L, null, null, null, null, null, null,
                List.of(new FeeNoticeService.ManualItemInput("维修费", null, null, null, null, null)))))
                .isInstanceOf(BizException.class).hasMessageContaining("金额");

        when(periodMapper.selectById(1L)).thenReturn(period(FeePeriod.ST_CONFIRMED));
        assertThatThrownBy(() -> service.editNotice(new FeeNoticeService.NoticeEdit(3L, null, null, null, null, "x", null, null)))
                .isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("整单调整的请求体能从 JSON 反序列化(备注 map 的 key 是明细行 id)")
    void noticeEditDeserializes() throws Exception {
        FeeNoticeService.NoticeEdit e = objectMapper.readValue("""
                {"id":3,"paidAmount":0,"remark":"r","itemRemarks":{"5":"手工备注"},
                 "manualItems":[{"feeItem":"维修费","quantity":2,"unitPrice":100.5,"remark":"x"}]}""",
                FeeNoticeService.NoticeEdit.class);
        assertThat(e.itemRemarks()).containsEntry(5L, "手工备注");
        assertThat(e.manualItems().get(0).unitPrice()).isEqualByComparingTo("100.5");
    }

    @Test
    @DisplayName("月中起租合同与未绑room_id但租户名匹配的电表均自动关联在租合同，双租户交接房保留未关联")
    void sheetLinksMidMonthContractAndNameFallbackWhileKeepingHandoverAmbiguous() {
        FeePeriod p = period(FeePeriod.ST_DRAFT);
        p.setPeriod("2026-08");
        p.setElectricGridUsage(new BigDecimal("1000"));
        p.setElectricPrice(new BigDecimal("1.0524"));
        when(periodMapper.selectById(1L)).thenReturn(p);

        Meter mMidMonth = new Meter();
        mMidMonth.setId(101L); mMidMonth.setCode("DB-1-02-01"); mMidMonth.setArea("1层B区");
        mMidMonth.setCustomerName("广东云山供应链科技有限公司"); mMidMonth.setEnergyType("电");
        mMidMonth.setMeterRole("TENANT"); mMidMonth.setStatus(1); mMidMonth.setRoomId(102L);

        Meter mNoRoom = new Meter();
        mNoRoom.setId(102L); mNoRoom.setCode("DB-1-02-02"); mNoRoom.setArea("1层B区");
        mNoRoom.setCustomerName("广东云山供应链科技有限公司"); mNoRoom.setEnergyType("电");
        mNoRoom.setMeterRole("TENANT"); mNoRoom.setStatus(1); mNoRoom.setRoomId(null);

        Meter mHandover = new Meter();
        mHandover.setId(103L); mHandover.setCode("DB-5-01-01"); mHandover.setArea("5层A区");
        mHandover.setCustomerName("广东云山供应链科技有限公司"); mHandover.setEnergyType("电");
        mHandover.setMeterRole("TENANT"); mHandover.setStatus(1); mHandover.setRoomId(501L);

        when(meterMapper.selectList(any())).thenReturn(List.of(mMidMonth, mNoRoom, mHandover));
        when(jdbc.queryForList(contains("FROM biz_contract_room"), any(java.time.LocalDate.class), any(java.time.LocalDate.class))).thenReturn(List.of(
                java.util.Map.of("room_id", 102L, "tenant_cnt", 1, "tenant_ref_id", 7L, "tenant_name", "广东云山供应链科技有限公司"),
                java.util.Map.of("room_id", 501L, "tenant_cnt", 2, "tenant_ref_id", 7L, "tenant_name", "广东云山供应链科技有限公司")
        ));
        when(jdbc.queryForList(contains("SELECT DISTINCT t.id AS tenant_ref_id"), any(java.time.LocalDate.class), any(java.time.LocalDate.class))).thenReturn(List.of(
                java.util.Map.of("tenant_ref_id", 7L, "tenant_name", "广东云山供应链科技有限公司")
        ));

        FeeNoticeService.Sheet sheet = service.sheet(1L, "电");
        assertThat(sheet.rows()).hasSize(3);
        assertThat(sheet.rows().get(0).getTenantRefId()).isEqualTo(7L);
        assertThat(sheet.rows().get(1).getTenantRefId()).isEqualTo(7L);
        assertThat(sheet.rows().get(2).getTenantRefId()).isNull();
    }
}
