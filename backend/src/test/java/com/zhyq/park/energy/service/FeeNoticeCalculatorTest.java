package com.zhyq.park.energy.service;

import com.zhyq.park.energy.entity.FeeNotice;
import com.zhyq.park.energy.entity.FeeNoticeItem;
import com.zhyq.park.energy.entity.FeePeriod;
import com.zhyq.park.energy.entity.MeterLink;
import com.zhyq.park.energy.service.FeeNoticeCalculator.NoticeBatch;
import com.zhyq.park.energy.service.FeeNoticeCalculator.SheetRow;
import com.zhyq.park.energy.service.FeeNoticeCalculator.UtilityResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 用 2026-10 线下《租户对账版 应收收费明细表》的数字钉死分摊口径。
 */
class FeeNoticeCalculatorTest {

    private static SheetRow row(long id, String area, String customer, Long tenantId, String type,
                                String usage, boolean share, String area2) {
        SheetRow r = new SheetRow();
        r.setMeterId(id);
        r.setCode("M" + id);
        r.setArea(area);
        r.setCustomerName(customer);
        r.setTenantRefId(tenantId);
        r.setTenantName(tenantId == null ? null : customer + "有限公司");
        r.setEnergyType(type);
        r.setMeterRole("TENANT");
        r.setSharePublic(share);
        r.setUsage(new BigDecimal(usage));
        r.setPrevReading(BigDecimal.ZERO);
        r.setCurrReading(new BigDecimal(usage));
        r.setLeaseArea(area2 == null ? null : new BigDecimal(area2));
        return r;
    }

    /** 10 月水表汇总:总表 1126,租户合计 675,公摊 451 */
    private static List<SheetRow> octoberWater() {
        String[][] data = {
                {"1层A区", "云帕", "19", "3300"}, {"1层B区", "云山快仓", "32", "3600"}, {"1层C区", "中印物流", "113", "3500"},
                {"2层A区", "云山快仓", "140", "13500"}, {"2层B区", "云山快仓", "15", null}, {"2层C区", "云山快仓", "18", null},
                {"3层A区", "云山快仓", "59", "13500"}, {"3层B区", "云山快仓", "27", null}, {"3层C区", "云山快仓", "8", null},
                {"4层A区", "微新云仓", "13", "13500"}, {"4层B区", "微新云仓", "11", null}, {"4层C区", "微新云仓", "8", null},
                {"5层A区", "昌泰云仓", "9", "4700"}, {"5层B区", "鑫晨云仓", "6", "9000"}, {"5层C区", "鑫晨云仓", "6", null},
                {"6层A区", "万能云仓", "5", "4700"}, {"6层B区", "云山快仓", "4", "8800"}, {"6层C区", "云山快仓", "102", null},
                {"7层A区", "云山快仓", "49", "13500"}, {"7层B区", "云山快仓", "17", null}, {"7层C区", "云山快仓", "14", null}};
        List<SheetRow> rows = new ArrayList<>();
        long id = 100;
        for (String[] d : data) {
            rows.add(row(id++, d[0], d[1], (long) d[1].hashCode(), "水", d[2], true, d[3]));
        }
        return rows;
    }

    @Test
    @DisplayName("水:公摊度数 = 总表 − 分表合计,按用量占比摊回,金额与线下表一致")
    void waterAllocationMatchesSheet() {
        UtilityResult r = FeeNoticeCalculator.allocate("水", new BigDecimal("1126"), new BigDecimal("5.51"), octoberWater());

        assertThat(r.submeterUsage()).isEqualByComparingTo("675");
        assertThat(r.publicUsage()).isEqualByComparingTo("451");
        SheetRow yunpa = r.rows().get(0);
        // 全部保留 2 位小数,12.6948 取 12.69;公摊费 = 12.69 × 5.51
        assertThat(yunpa.getPublicUsage()).isEqualByComparingTo("12.69");
        assertThat(yunpa.getFee()).isEqualByComparingTo("104.69");
        assertThat(yunpa.getPublicFee()).isEqualByComparingTo("69.92");
        // 各户公摊度数之和恰好等于公摊池 451,一分都不差
        BigDecimal allocated = r.rows().stream().map(SheetRow::getPublicUsage).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(allocated).isEqualByComparingTo("451");
        // 页面合计 = 各行之和
        BigDecimal feeSum = r.rows().stream().map(SheetRow::getTotalFee).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(r.totalFee()).isEqualByComparingTo(feeSum);
        assertThat(r.warnings()).isEmpty();
    }

    @Test
    @DisplayName("电:南网+光伏 − 全部分表 = 公摊;充电桩与未租单元不参与公摊、只付自身用量")
    void electricExcludesNonSharingMeters() {
        List<SheetRow> rows = List.of(
                row(1, "1层A区", "云帕", 1L, "电", "8003.4", true, null),
                row(2, "1层A区", "云帕", 1L, "电", "19200", true, null),
                row(3, "2层A区", "云山快仓", 2L, "电", "14481.6", true, null),
                row(4, "室外", "充电柱", null, "电", "364", false, null),
                row(5, "8层A区", "未租", null, "电", "54.4", false, null));
        // 总度数 = 南网 + 光伏;公摊 = 42103.4 − 41703.4 ... 这里构造一个整数好核的场景
        BigDecimal total = new BigDecimal("50103.4");
        UtilityResult r = FeeNoticeCalculator.allocate("电", total, new BigDecimal("1.03"), rows);

        // 公摊池 = 总度数 − 参与公摊租户用量;充电桩、未租单元既不参与也不扣
        assertThat(r.submeterUsage()).isEqualByComparingTo("41685");
        assertThat(r.publicUsage()).isEqualByComparingTo("8418.40");
        assertThat(r.shareBase()).isEqualByComparingTo("41685");
        SheetRow pile = r.rows().get(3);
        assertThat(pile.getPublicUsage()).isEqualByComparingTo("0");
        assertThat(pile.getFee()).isEqualByComparingTo("374.92");
        assertThat(pile.getTotalFee()).isEqualByComparingTo("374.92");
        BigDecimal shared = r.rows().stream().filter(SheetRow::isSharing)
                .map(SheetRow::getPublicUsage).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(shared).isEqualByComparingTo("8418.40");
    }

    @Test
    @DisplayName("手工填公摊度数:直接用它,仍按各户实际用量占比摊;留空才自动算")
    void manualPublicUsageOverridesPool() {
        List<SheetRow> rows = List.of(
                row(1, "1层A区", "云帕", 1L, "电", "8003.4", true, null),
                row(2, "1层A区", "云帕", 1L, "电", "19200", true, null),
                row(3, "2层A区", "云山快仓", 2L, "电", "14481.6", true, null),
                row(4, "室外", "充电柱", null, "电", "364", false, null));
        UtilityResult r = FeeNoticeCalculator.allocate("电", new BigDecimal("176300"), new BigDecimal("1.03"), rows,
                new BigDecimal("33762.8"));

        assertThat(r.publicUsage()).isEqualByComparingTo("33762.80");
        BigDecimal shared = r.rows().stream().map(SheetRow::getPublicUsage).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(shared).isEqualByComparingTo("33762.80");
        // 云帕两块表合计用量 27203.4,占参与公摊用量 41685 的份额 × 手工公摊度数
        BigDecimal expected = new BigDecimal("27203.4").multiply(new BigDecimal("33762.8"))
                .divide(new BigDecimal("41685"), 4, java.math.RoundingMode.HALF_UP);
        BigDecimal yunpa = r.rows().get(0).getPublicUsage().add(r.rows().get(1).getPublicUsage());
        assertThat(yunpa.subtract(expected).abs()).isLessThan(new BigDecimal("0.02"));
    }

    @Test
    @DisplayName("分表合计超过总度数时公摊按 0 并给出警告")
    void negativePoolIsClampedWithWarning() {
        UtilityResult r = FeeNoticeCalculator.allocate("电", new BigDecimal("100"), BigDecimal.ONE,
                new ArrayList<>(List.of(row(1, "1层A区", "甲", 1L, "电", "150", true, null))));
        assertThat(r.publicUsage()).isEqualByComparingTo("0");
        assertThat(r.warnings()).anyMatch(w -> w.contains("超过总度数"));
    }

    @Test
    @DisplayName("通知单按租户出:同一租户的多个区域在一张单上,明细按区域分行;垃圾费按各区计租面积分摊,不参与公摊的户不摊垃圾")
    void noticesGroupByTenant() {
        FeePeriod p = new FeePeriod();
        p.setId(9L);
        p.setPeriod("2026-10");
        p.setNoticePrefix("DIPARK");
        p.setDomesticGarbageAmount(new BigDecimal("2402.78"));
        p.setDomesticGarbageNote("6桶*单价13.35元/桶");
        p.setIndustrialGarbageAmount(new BigDecimal("1854"));

        List<SheetRow> water = new ArrayList<>(List.of(
                row(10, "2层A区", "云山快仓", 2L, "水", "140", true, "4700"),
                row(11, "2层B区", "云山快仓", 2L, "水", "15", true, "4100"),
                row(12, "2层C区", "云山快仓", 2L, "水", "18", true, "4700"),
                row(13, "1层A区", "云帕", 1L, "水", "19", true, "3300")));
        List<SheetRow> electric = new ArrayList<>(List.of(
                row(20, "2层A区", "云山快仓", 2L, "电", "14481.6", true, "4700"),
                row(21, "1层A区", "云帕", 1L, "电", "8003.4", true, "3300"),
                row(22, "1层A区", "云帕", 1L, "电", "19200", true, "3300"),
                row(23, "室外", "充电柱", null, "电", "364", false, null)));
        UtilityResult wr = FeeNoticeCalculator.allocate("水", new BigDecimal("300"), new BigDecimal("5.51"), water);
        UtilityResult er = FeeNoticeCalculator.allocate("电", new BigDecimal("50000"), new BigDecimal("1.03"), electric);

        NoticeBatch batch = FeeNoticeCalculator.buildNotices(p, wr, er, Map.of());

        // 3 个租户 → 3 张通知单,编号按租户顺延
        assertThat(batch.notices()).extracting(FeeNotice::getUnitName).containsExactly("1层A区", "2层A~C区", "室外");
        assertThat(batch.notices()).extracting(FeeNotice::getNoticeNo)
                .containsExactly("DIPARK-202610-01", "DIPARK-202610-02", "DIPARK-202610-03");
        assertThat(batch.totalLeaseArea()).isEqualByComparingTo("16800");

        // 只有一个区域的租户:费用项目不带区域前缀
        FeeNotice yunpa = batch.notices().get(0);
        assertThat(yunpa.getElectricUsage()).isEqualByComparingTo("27203.4");
        List<FeeNoticeItem> electricItems = yunpa.getItems().stream()
                .filter(i -> i.getItemType().startsWith("ELECTRIC") && !i.getItemType().endsWith("PUBLIC")).toList();
        assertThat(electricItems).hasSize(3);
        assertThat(electricItems.get(0).getFeeItem()).isEqualTo("电费");
        assertThat(electricItems.get(1).getSeq()).isEqualTo("3.1");
        assertThat(electricItems.get(1).getAmount()).isNull();
        assertThat(yunpa.getDomesticGarbageFee()).isEqualByComparingTo("471.97");
        assertThat(yunpa.getIndustrialGarbageFee()).isEqualByComparingTo("364.18");

        // 云山 2层 A/B/C:一张单,用量、垃圾费是三个区之和,明细按区域分行
        FeeNotice yunshan = batch.notices().get(1);
        assertThat(yunshan.getWaterUsage()).isEqualByComparingTo("173");
        assertThat(yunshan.getLeaseArea()).isEqualByComparingTo("13500");
        assertThat(yunshan.getDomesticGarbageFee()).isEqualByComparingTo("1930.81");
        List<FeeNoticeItem> domesticRows = yunshan.getItems().stream()
                .filter(i -> "GARBAGE_DOMESTIC".equals(i.getItemType())).toList();
        assertThat(domesticRows).extracting(FeeNoticeItem::getFeeItem)
                .containsExactly("2层A区 生活垃圾清运费", "2层B区 生活垃圾清运费", "2层C区 生活垃圾清运费");
        assertThat(domesticRows).allSatisfy(it -> assertThat(it.getRemark()).doesNotContain("㎡").contains("按计租面积分摊"));
        assertThat(domesticRows).extracting(FeeNoticeItem::getAmount)
                .usingComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .containsExactly(new BigDecimal("672.21"), new BigDecimal("586.39"), new BigDecimal("672.21"));
        assertThat(yunshan.getItems()).extracting(FeeNoticeItem::getFeeItem)
                .contains("2层A区 水费", "2层B区 水费", "2层C区 水费", "2层A区 电费");
        // 序号连续,不重号
        List<String> seqs = yunshan.getItems().stream().filter(i -> !i.isDetail()).map(FeeNoticeItem::getSeq).toList();
        assertThat(seqs).doesNotHaveDuplicates();
        // 备注里只写项目名,区域已经在项目名前面
        assertThat(yunshan.getItems().stream().filter(i -> "2层B区 水费".equals(i.getFeeItem())).findFirst().orElseThrow().getRemark())
                .startsWith("本期水费");
        assertThat(yunshan.getSubtotal()).isEqualByComparingTo(
                yunshan.getWaterFee().add(yunshan.getWaterPublicFee()).add(yunshan.getElectricFee())
                        .add(yunshan.getElectricPublicFee()).add(yunshan.getDomesticGarbageFee())
                        .add(yunshan.getIndustrialGarbageFee()));

        FeeNotice pile = batch.notices().get(2);
        assertThat(pile.getSharePublic()).isZero();
        assertThat(pile.getDomesticGarbageFee()).isEqualByComparingTo("0");
        assertThat(pile.getItems()).noneMatch(i -> i.getItemType().startsWith("GARBAGE"));
        assertThat(batch.warnings()).anyMatch(w -> w.contains("没有关联到在租合同"));
        assertThat(batch.warnings()).noneMatch(w -> w.contains("没有填计租面积"));
        // 通知单上的垃圾费之和恰好等于两笔总额
        assertThat(batch.notices().stream().map(FeeNotice::getDomesticGarbageFee).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("2402.78");
        assertThat(batch.notices().stream().map(FeeNotice::getIndustrialGarbageFee).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("1854");
    }

    @Test
    @DisplayName("旧版按楼层/区域分开出的多张通知单,按租户归并:已付/前期欠费相加,手工收费行全部带上")
    void mergePreviousByTenant() {
        FeeNotice a = new FeeNotice();
        a.setTenantRefId(2L);
        a.setTenantName("云山");
        a.setPaidAmount(new BigDecimal("10"));
        a.setPriorArrears(new BigDecimal("1"));
        FeeNoticeItem tax = new FeeNoticeItem();
        tax.setItemType(FeeNoticeItem.T_OTHER);
        tax.setFeeItem("税金");
        tax.setAmount(new BigDecimal("3.75"));
        a.getItems().add(tax);
        FeeNotice b = new FeeNotice();
        b.setTenantRefId(2L);
        b.setTenantName("云山");
        b.setPaidAmount(new BigDecimal("20"));
        b.setRemark("第二张的备注");
        FeeNoticeItem fix = new FeeNoticeItem();
        fix.setItemType(FeeNoticeItem.T_CUSTOM);
        fix.setManual(1);
        fix.setFeeItem("维修费");
        fix.setAmount(new BigDecimal("100"));
        b.getItems().add(fix);
        FeeNotice other = new FeeNotice();
        other.setTenantName("充电柱");

        Map<String, FeeNotice> merged = FeeNoticeCalculator.mergePrevious(List.of(a, b, other));

        assertThat(merged).hasSize(2);
        FeeNotice yunshan = merged.get(FeeNoticeCalculator.noticeKey(a));
        assertThat(yunshan.getPaidAmount()).isEqualByComparingTo("30");
        assertThat(yunshan.getPriorArrears()).isEqualByComparingTo("1");
        assertThat(yunshan.getRemark()).isEqualTo("第二张的备注");
        assertThat(yunshan.getItems()).extracting(FeeNoticeItem::getFeeItem).containsExactly("税金", "维修费");
        // 原来的对象不被改动
        assertThat(a.getPaidAmount()).isEqualByComparingTo("10");
        assertThat(a.getItems()).hasSize(1);
    }


    @Test
    @DisplayName("新通知单默认未缴费，重新生成保留登记状态而不改费用金额")
    void paymentStatusDefaultsAndSurvivesRegenerationWithoutChangingAmounts() {
        FeePeriod p = new FeePeriod();
        p.setId(1L);
        p.setPeriod("2026-10");
        UtilityResult er = FeeNoticeCalculator.allocate("电", new BigDecimal("120"), BigDecimal.ONE,
                new ArrayList<>(List.of(row(1, "1层A区", "客户", 1L, "电", "100", true, "3300"))));
        UtilityResult wr = UtilityResult.empty("水", BigDecimal.ONE);
        FeeNotice original = FeeNoticeCalculator.buildNotices(p, wr, er, Map.of()).notices().get(0);
        assertThat(original.getPaymentStatus()).isZero();
        original.setPaymentStatus(1);
        FeeNotice regenerated = FeeNoticeCalculator.buildNotices(p, wr, er,
                FeeNoticeCalculator.mergePrevious(List.of(original))).notices().get(0);
        assertThat(regenerated.getPaymentStatus()).isEqualTo(1);
        assertThat(regenerated.getPaidAmount()).isEqualByComparingTo(original.getPaidAmount());
        assertThat(regenerated.getSubtotal()).isEqualByComparingTo(original.getSubtotal());
        assertThat(regenerated.getTotalDue()).isEqualByComparingTo(original.getTotalDue());
    }

    @Test
    @DisplayName("同租户旧单归并仅全部已缴才已缴，空状态按未缴处理")
    void mergingNoticesRequiresEveryOldNoticeToBePaid() {
        FeeNotice a = new FeeNotice();
        a.setTenantRefId(8L);
        a.setPaymentStatus(1);
        FeeNotice b = new FeeNotice();
        b.setTenantRefId(8L);
        for (Integer status : java.util.Arrays.asList(null, 0, 1)) {
            b.setPaymentStatus(status);
            FeeNotice merged = FeeNoticeCalculator.mergePrevious(List.of(a, b)).get("T8");
            assertThat(merged.getPaymentStatus()).isEqualTo(Integer.valueOf(1).equals(status) ? 1 : 0);
            assertThat(a.getPaymentStatus()).isEqualTo(1);
            assertThat(b.getPaymentStatus()).isEqualTo(status);
        }
    }

    @Test
    @DisplayName("重新生成时找回手工新增的收费行和手改的备注,其他费用 = 手工行金额之和")
    void regenerateKeepsManualItemsAndRemarks() {
        FeePeriod p = new FeePeriod();
        p.setId(1L);
        p.setPeriod("2026-10");
        List<SheetRow> electric = new ArrayList<>(List.of(row(1, "1层A区", "云帕", 1L, "电", "100", true, "3300")));
        UtilityResult er = FeeNoticeCalculator.allocate("电", new BigDecimal("120"), BigDecimal.ONE, electric);
        UtilityResult wr = UtilityResult.empty("水", BigDecimal.ONE);

        FeeNotice first = FeeNoticeCalculator.buildNotices(p, wr, er, Map.of()).notices().get(0);
        // 用户在调整弹窗里:电费行改备注 + 新增两行(一行数量×单价,一行减免)
        FeeNoticeItem electricRow = first.getItems().stream().filter(i -> "ELECTRIC".equals(i.getItemType())).findFirst().orElseThrow();
        electricRow.setRemark("手工备注:含上月补抄");
        electricRow.setRemarkEdited(1);
        FeeNoticeItem fee = new FeeNoticeItem();
        fee.setItemType(FeeNoticeItem.T_CUSTOM);
        fee.setManual(1);
        fee.setFeeItem("设备维修费");
        fee.setAmount(new BigDecimal("200.00"));
        FeeNoticeItem discount = new FeeNoticeItem();
        discount.setItemType(FeeNoticeItem.T_CUSTOM);
        discount.setManual(1);
        discount.setFeeItem("减免");
        discount.setAmount(new BigDecimal("-50.00"));
        first.getItems().add(fee);
        first.getItems().add(discount);

        FeeNotice second = FeeNoticeCalculator.buildNotices(p, wr, er,
                Map.of(FeeNoticeCalculator.noticeKey(first), first)).notices().get(0);
        assertThat(second.getItems()).filteredOn(FeeNoticeItem::isManualItem).extracting(FeeNoticeItem::getFeeItem)
                .containsExactly("设备维修费", "减免");
        assertThat(second.getOtherFee()).isEqualByComparingTo("150.00");
        assertThat(second.getOtherFeeNote()).isEqualTo("设备维修费、减免");
        assertThat(second.getItems()).filteredOn(i -> "ELECTRIC".equals(i.getItemType()))
                .extracting(FeeNoticeItem::getRemark).containsExactly("手工备注:含上月补抄");
        // 小计 = 电费 100 + 公摊 20 + 其他 150
        assertThat(second.getSubtotal()).isEqualByComparingTo("270.00");
        // 没手改过备注的行(公摊电费)仍是自动备注,不被旧文本覆盖
        assertThat(second.getItems()).filteredOn(i -> "ELECTRIC_PUBLIC".equals(i.getItemType()))
                .allMatch(i -> i.getRemarkEdited() == null);
    }

    @Test
    @DisplayName("重新生成时按户找回手工填写的已付/前期欠费/其他费用")
    void regenerateKeepsManualFields() {
        FeePeriod p = new FeePeriod();
        p.setId(1L);
        p.setPeriod("2026-10");
        List<SheetRow> electric = new ArrayList<>(List.of(row(1, "1层A区", "云帕", 1L, "电", "100", true, "3300")));
        UtilityResult er = FeeNoticeCalculator.allocate("电", new BigDecimal("120"), BigDecimal.ONE, electric);
        UtilityResult wr = UtilityResult.empty("水", BigDecimal.ONE);

        FeeNotice first = FeeNoticeCalculator.buildNotices(p, wr, er, Map.of()).notices().get(0);
        first.setPaidAmount(new BigDecimal("50"));
        first.setOtherFee(new BigDecimal("3.75"));
        first.setOtherFeeNote("税金");
        FeeNoticeCalculator.recalcTotals(first);

        FeeNotice second = FeeNoticeCalculator.buildNotices(p, wr, er,
                Map.of(FeeNoticeCalculator.noticeKey(first), first)).notices().get(0);
        assertThat(second.getPaidAmount()).isEqualByComparingTo("50");
        assertThat(second.getOtherFee()).isEqualByComparingTo("3.75");
        assertThat(second.getItems()).anyMatch(i -> "OTHER".equals(i.getItemType()) && "税金".equals(i.getFeeItem()));
        // 小计 100 + 20 公摊 + 3.75 = 123.75;应收 = 123.75 − 50
        assertThat(second.getSubtotal()).isEqualByComparingTo("123.75");
        assertThat(second.getTotalDue()).isEqualByComparingTo("73.75");
    }

    @Test
    @DisplayName("最大余数法:平均分三份 100 元,三份相加恰好 100.00")
    void apportionSumsExactly() {
        List<BigDecimal> parts = FeeNoticeCalculator.apportion(new BigDecimal("100"),
                List.of(BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE));
        assertThat(parts).extracting(BigDecimal::toPlainString).containsExactly("33.34", "33.33", "33.33");
        assertThat(parts.stream().reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("100.00");
        assertThat(FeeNoticeCalculator.apportion(new BigDecimal("50"), List.of(BigDecimal.ZERO, BigDecimal.ZERO)))
                .allMatch(x -> x.signum() == 0);
    }

    @Test
    @DisplayName("垃圾费按单元面积分摊:不参与的单元不摊,各单元合计等于总额")
    void garbageSplitSumsToTotal() {
        FeePeriod p = new FeePeriod();
        p.setDomesticGarbageAmount(new BigDecimal("2402.78"));
        p.setIndustrialGarbageAmount(new BigDecimal("1854"));
        List<SheetRow> rows = List.of(
                row(1, "1层A区", "甲", 1L, "电", "1", true, "3300"),
                row(2, "1层B区", "乙", 2L, "电", "1", true, "3600"),
                row(3, "1层C区", "丙", 3L, "电", "1", true, "3500"),
                row(4, "室外", "充电柱", null, "电", "1", false, "999"));
        FeeNoticeCalculator.GarbageSplit split = FeeNoticeCalculator.splitGarbage(p, rows);

        assertThat(split.totalArea()).isEqualByComparingTo("10400");
        assertThat(split.units().get(new FeeNoticeCalculator.UnitTenant("室外", "N充电柱")).domestic()).isEqualByComparingTo("0");
        BigDecimal domestic = split.units().values().stream().map(FeeNoticeCalculator.UnitShare::domestic)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal industrial = split.units().values().stream().map(FeeNoticeCalculator.UnitShare::industrial)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(domestic).isEqualByComparingTo("2402.78");
        assertThat(industrial).isEqualByComparingTo("1854");
    }

    @Test
    void twoTenantsWithTheSameAreaLabelShareOneHundredExactlyOnce() {
        FeePeriod period = new FeePeriod();
        period.setId(1L);
        period.setPeriod("2026-10");
        period.setDomesticGarbageAmount(new BigDecimal("100"));
        List<SheetRow> meters = List.of(row(1, "一区", "甲", 10L, "电", "1", true, "30"),
                row(2, "一区", "乙", 20L, "电", "1", true, "70"),
                row(3, "一区", "乙", 20L, "电", "1", true, "70"));
        var electricity = FeeNoticeCalculator.allocate("电", new BigDecimal("3"), BigDecimal.ONE, meters);
        var water = FeeNoticeCalculator.allocate("水", BigDecimal.ZERO, BigDecimal.ONE, List.of());
        var amounts = FeeNoticeCalculator.buildNotices(period, water, electricity, Map.of()).notices()
                .stream().map(FeeNotice::getDomesticGarbageFee).toList();
        assertThat(amounts).usingElementComparator(BigDecimal::compareTo)
                .containsExactlyInAnyOrder(new BigDecimal("30"), new BigDecimal("70"));
    }

    @Test
    @DisplayName("楼层与单元名解析:数字/中文楼层、连续与不连续分区")
    void floorAndUnitNaming() {
        assertThat(FeeNoticeCalculator.floorKey("2层A区")).isEqualTo("2");
        assertThat(FeeNoticeCalculator.floorKey("八楼B区")).isEqualTo("8");
        assertThat(FeeNoticeCalculator.floorKey("室外")).isEqualTo("室外");
        assertThat(FeeNoticeCalculator.unitName("2", new java.util.LinkedHashSet<>(List.of("2层A区", "2层B区", "2层C区"))))
                .isEqualTo("2层A~C区");
        assertThat(FeeNoticeCalculator.unitName("5", new java.util.LinkedHashSet<>(List.of("5层A区", "5层C区"))))
                .isEqualTo("5层A、C区");
    }

    @Test
    @DisplayName("南网与光伏单价不一致时，自动按 综合单价=总费用/总度数 核算")
    void compositeElectricPriceFormula() {
        // 例：南网 110600 度 × 1.00 元 + 光伏 38228 度 × 0.76 元 = 110600 + 29053.28 = 139653.28 元
        // 总度数 = 148828 度，综合单价 = 139653.28 / 148828 = 0.9383535... -> 0.9384 元/度
        BigDecimal gridUsage = new BigDecimal("110600.00");
        BigDecimal gridPrice = new BigDecimal("1.0000");
        BigDecimal solarUsage = new BigDecimal("38228.00");
        BigDecimal solarPrice = new BigDecimal("0.7600");

        BigDecimal totalCost = FeeNoticeCalculator.computeElectricTotalCost(gridUsage, gridPrice, solarUsage, solarPrice);
        assertThat(totalCost).isEqualByComparingTo("139653.28");

        BigDecimal composite = FeeNoticeCalculator.computeElectricCompositePrice(
                gridUsage, gridPrice, solarUsage, solarPrice, new BigDecimal("0.9400"));
        assertThat(composite).isEqualByComparingTo("0.9384");

        // 同单价时完全兼容历史单价
        BigDecimal same = FeeNoticeCalculator.computeElectricCompositePrice(
                gridUsage, new BigDecimal("0.9400"), solarUsage, new BigDecimal("0.9400"), new BigDecimal("0.9400"));
        assertThat(same).isEqualByComparingTo("0.9400");

        // 总度数为 0 时安全回退不除零
        BigDecimal zeroFallback = FeeNoticeCalculator.computeElectricCompositePrice(
                BigDecimal.ZERO, gridPrice, BigDecimal.ZERO, solarPrice, new BigDecimal("0.9400"));
        assertThat(zeroFallback).isEqualByComparingTo("1.0000");

        // 历史接口未传分项单价时保持原 electricPrice
        BigDecimal legacy = FeeNoticeCalculator.computeElectricCompositePrice(
                gridUsage, null, solarUsage, null, new BigDecimal("0.9400"));
        assertThat(legacy).isEqualByComparingTo("0.9400");
    }

    @Test
    @DisplayName("一楼云帕/云山/中印物流共用两表关联：云帕云山50%/50%(193-158=35→各17.5)，中印扣云山水表(162-78=84)，其他楼层不变")
    void firstFloorSharedWaterMeterLinks() {
        SheetRow yunpa = row(1L, "1层A区", "云帕", 10L, "水", "35", true, "3300");
        yunpa.setPrevReading(new BigDecimal("158"));
        yunpa.setCurrReading(new BigDecimal("193"));

        SheetRow yunshan = row(2L, "1层B区", "云山", 20L, "水", "78", true, "3600");
        yunshan.setPrevReading(new BigDecimal("52"));
        yunshan.setCurrReading(new BigDecimal("130"));

        SheetRow zhongyin = row(3L, "1层C区", "中印物流", 30L, "水", "162", true, "3500");
        zhongyin.setPrevReading(new BigDecimal("349"));
        zhongyin.setCurrReading(new BigDecimal("511"));

        SheetRow otherFloor = row(4L, "2层A区", "其他租户", 40L, "水", "100", true, "13500");
        otherFloor.setPrevReading(new BigDecimal("200"));
        otherFloor.setCurrReading(new BigDecimal("300"));

        MeterLink split = new MeterLink();
        split.setSourceMeterId(1L);
        split.setTargetMeterId(2L);
        split.setLinkType(MeterLink.TYPE_SPLIT);
        split.setRatio(new BigDecimal("0.5000"));
        split.setStatus(1);

        MeterLink deduct = new MeterLink();
        deduct.setSourceMeterId(2L);
        deduct.setTargetMeterId(3L);
        deduct.setLinkType(MeterLink.TYPE_DEDUCT);
        deduct.setRatio(new BigDecimal("1.0000"));
        deduct.setStatus(1);

        List<SheetRow> rows = List.of(yunpa, yunshan, zhongyin, otherFloor);
        FeeNoticeCalculator.applyMeterLinks(rows, List.of(split, deduct));

        // 1) 云帕 = (193 - 158) × 50% = 17.50
        assertThat(yunpa.getRawUsage()).isEqualByComparingTo("35.00");
        assertThat(yunpa.getUsage()).isEqualByComparingTo("17.50");
        assertThat(yunpa.getLinkFormula()).contains("50%").contains("17.5");

        // 2) 云山 = (130 - 52) + 17.50 = 95.50
        assertThat(yunshan.getRawUsage()).isEqualByComparingTo("78.00");
        assertThat(yunshan.getUsage()).isEqualByComparingTo("95.50");
        assertThat(yunshan.getLinkFormula()).contains("+17.5").contains("95.5");

        // 3) 中印物流 = (511 - 349) - (130 - 52) = 162 - 78 = 84.00
        assertThat(zhongyin.getRawUsage()).isEqualByComparingTo("162.00");
        assertThat(zhongyin.getUsage()).isEqualByComparingTo("84.00");
        assertThat(zhongyin.getLinkFormula()).contains("-78").contains("84");

        // 4) 三家实际用量之和 = 17.50 + 95.50 + 84.00 = 197.00 = 两块总表原始用量之和 (35 + 162)
        BigDecimal firstFloorSum = yunpa.getUsage().add(yunshan.getUsage()).add(zhongyin.getUsage());
        assertThat(firstFloorSum).isEqualByComparingTo("197.00");

        // 5) 未关联的 2层A区完全不受影响
        assertThat(otherFloor.getUsage()).isEqualByComparingTo("100");
        assertThat(otherFloor.getRawUsage()).isNull();
        assertThat(otherFloor.getLinkFormula()).isNull();

        // 6) 进入公摊分摊和通知单生成后，总分表用量与备注口径完全一致
        UtilityResult wr = FeeNoticeCalculator.allocate("水", new BigDecimal("500"), new BigDecimal("5.51"), rows);
        assertThat(wr.submeterUsage()).isEqualByComparingTo("297.00");
        assertThat(wr.publicUsage()).isEqualByComparingTo("203.00");

        FeePeriod p = new FeePeriod();
        p.setId(11L);
        p.setPeriod("2026-11");
        p.setNoticePrefix("DIPARK");
        NoticeBatch batch = FeeNoticeCalculator.buildNotices(p, wr, UtilityResult.empty("电", BigDecimal.ONE), Map.of());
        FeeNotice zhongyinNotice = batch.notices().stream()
                .filter(n -> "中印物流有限公司".equals(n.getTenantName())).findFirst().orElseThrow();
        assertThat(zhongyinNotice.getWaterUsage()).isEqualByComparingTo("84.00");
        assertThat(zhongyinNotice.getItems().get(0).getRemark()).contains("扣除").contains("84");
    }
}
