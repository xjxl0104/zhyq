package com.zhyq.park.marketing.v3;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.marketing.service.MktAuditService;
import com.zhyq.park.marketing.v3.persistence.V3Mappers;
import com.zhyq.park.receivable.service.FieldEncryptionService;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * 外部付款：财务登记收款主体、收验企业 6% 专票、个人依法预扣劳务个税、
 * 25~30 日生成发放记录、净余额不大于 0 暂停并结转、登记付款后台账记为已发放、余额对账。
 * 全部在内存 SQL 引擎上用真实迁移脚本建表执行，不使用模拟的持久层。
 */
class ExternalPayoutTest {

    private static final String MONTH = "2026-11";
    private static final String TAX_NO = "91440101MA5EXAMP01";

    private static SqlSessionFactory factory;
    private static JdbcTemplate jdbc;
    private SqlSession session;
    private ExternalPayoutService service;

    @BeforeAll
    static void bootRealDatabase() throws Exception {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:external_payout;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        ds.setPassword("");
        jdbc = new JdbcTemplate(ds);
        for (String migration : List.of(
                "V156__master_contract_multi_wh_claim.sql",
                "V187__external_payout.sql")) {
            String sql = Files.readString(Path.of("src/main/resources/db/migration", migration));
            StringBuilder clean = new StringBuilder();
            for (String line : sql.split("\n")) {
                String t = line.trim();
                if (t.startsWith("--") || t.isEmpty()) continue;
                clean.append(line).append("\n");
            }
            String normalized = clean.toString()
                    .replaceAll("(?i)ON UPDATE CURRENT_TIMESTAMP(\\(\\d+\\))?", "")
                    .replaceAll("(?i)COMMENT\\s*=\\s*'[^']*'", "")
                    .replaceAll("(?i)COMMENT\\s+'[^']*'", "")
                    .replaceAll("(?i)ENGINE=InnoDB[^;]*", "");
            for (String statement : normalized.split(";")) {
                if (!statement.trim().isEmpty()) jdbc.execute(statement.trim());
            }
        }
        // V184 给台账增加的并入月份列；内存 SQL 引擎不支持该脚本里同时追加唯一键的写法，这里只加本批用到的列
        jdbc.execute("ALTER TABLE crm_commission_v3_ledger ADD payroll_claim_month VARCHAR(7) NULL");
        jdbc.execute("""
                CREATE TABLE crm_promoter (id BIGINT PRIMARY KEY, tenant_id BIGINT NOT NULL DEFAULT 1, name VARCHAR(64),
                  phone VARCHAR(32), position_code VARCHAR(32), status INT DEFAULT 1, deleted INT DEFAULT 0)
                """);
        jdbc.execute("""
                CREATE TABLE crm_promoter_track_ext (promoter_id BIGINT PRIMARY KEY, tenant_id BIGINT NOT NULL DEFAULT 1,
                  staff_track VARCHAR(16))
                """);
        jdbc.update("INSERT INTO crm_promoter(id, tenant_id, name) VALUES (21,1,'个人甲'),(22,1,'企业乙'),"
                + "(23,1,'未登记丙'),(24,1,'冲红丁'),(31,1,'自聘戊'),(101,1,'云仓己')");
        jdbc.update("INSERT INTO crm_promoter_track_ext(promoter_id, tenant_id, staff_track) VALUES (31,1,'INT_D')");

        MybatisSqlSessionFactoryBean bean = new MybatisSqlSessionFactoryBean();
        bean.setDataSource(ds);
        MybatisConfiguration cfg = new MybatisConfiguration();
        cfg.setMapUnderscoreToCamelCase(true);
        for (Class<?> inner : V3Mappers.class.getDeclaredClasses()) {
            if (inner.isInterface()) cfg.addMapper(inner);
        }
        bean.setConfiguration(cfg);
        factory = bean.getObject();
    }

    @BeforeEach
    void openSession() {
        // 内存库在各用例间共用，每个用例从空表开始
        jdbc.update("DELETE FROM crm_commission_v3_ledger");
        jdbc.update("DELETE FROM crm_mkt_payee_entity");
        jdbc.update("DELETE FROM crm_mkt_external_invoice");
        jdbc.update("DELETE FROM crm_mkt_external_payout");
        session = factory.openSession(true);
        service = new ExternalPayoutService(session.getMapper(V3Mappers.CommissionV3LedgerMapper.class),
                session.getMapper(V3Mappers.PayeeEntityMapper.class),
                session.getMapper(V3Mappers.ExternalInvoiceMapper.class),
                session.getMapper(V3Mappers.ExternalPayoutMapper.class),
                new FieldEncryptionService(Base64.getEncoder().encodeToString(new byte[32])),
                mock(MktAuditService.class), new ObjectMapper(), jdbc);
    }

    @AfterEach
    void closeSession() {
        if (session != null) session.close();
    }

    private void ledger(long id, String month, String role, long payee, String status, String amount) {
        jdbc.update("INSERT INTO crm_commission_v3_ledger (id, tenant_id, biz_date, settle_month, contract_id, warehouse_id,"
                        + " payee_role, payee_id, pool_type, amount, hold_status) VALUES (?,1,?, ?,11,101,?,?,"
                        + "?,?,?)",
                id, LocalDate.parse(month + "-15"), month, role, payee,
                "REVERSAL".equals(status) ? "REVERSAL_OFFSET" : "BASE_POOL1", amount, status);
    }

    private void seed() {
        // 外部个人 21：10 月与 11 月各一笔已解冻，外加一笔未解冻
        ledger(1, "2026-10", "EXT_P4", 21, "CUSTOMER_PAID", "1000.00");
        ledger(2, MONTH, "EXT_P4", 21, "CUSTOMER_PAID", "2000.00");
        ledger(3, MONTH, "EXT_P4", 21, "HOLD_UNPAID", "999.00");
        // 外部企业 22
        ledger(4, MONTH, "P0", 22, "CUSTOMER_PAID", "5000.00");
        // 未登记主体 23
        ledger(5, MONTH, "MENTOR_P4", 23, "CUSTOMER_PAID", "300.00");
        // 冲红丁 24：正向 1000，负向冲红 1500，净额为负
        ledger(6, MONTH, "EXT_DIRECT", 24, "CUSTOMER_PAID", "1000.00");
        ledger(7, MONTH, "EXT_DIRECT", 24, "REVERSAL", "-1500.00");
        // 自聘直营、云仓履约款、平台净额不属于外部发放
        ledger(8, MONTH, "DIRECT_D", 31, "CUSTOMER_PAID", "800.00");
        ledger(9, MONTH, "WAREHOUSE", 101, "CUSTOMER_PAID", "700.00");
        ledger(10, MONTH, "PLATFORM_NET", 0, "CUSTOMER_PAID", "600.00");
    }

    private ExternalPayoutService.InvoiceView invoice(long promoter, String amount, String no) {
        return new ExternalPayoutService.InvoiceView(null, promoter, MONTH, "", no, TAX_NO,
                new BigDecimal(amount), 6, "*现代服务*招商推广服务费", LocalDate.of(2026, 11, 20),
                "/upload/" + no + ".pdf", null, null);
    }

    @Test
    @DisplayName("劳务报酬预扣预缴：800 元起征、20% 与 30% 减 2000、40% 减 7000 三档速算")
    void statutoryLaborTaxWithholdingBrackets() {
        assertEquals(new BigDecimal("0.00"), LaborTaxWithholding.withholding(new BigDecimal("800")));
        assertEquals(new BigDecimal("0.00"), LaborTaxWithholding.withholding(BigDecimal.ZERO));
        assertEquals(new BigDecimal("440.00"), LaborTaxWithholding.withholding(new BigDecimal("3000")));
        assertEquals(new BigDecimal("640.00"), LaborTaxWithholding.withholding(new BigDecimal("4000")));
        assertEquals(new BigDecimal("640.16"), LaborTaxWithholding.withholding(new BigDecimal("4001")));
        // 应纳税所得额 20000 元（收入 25000 元）是 20% 与 30% 两档的分界
        assertEquals(new BigDecimal("4000.00"), LaborTaxWithholding.withholding(new BigDecimal("25000")));
        assertEquals(new BigDecimal("4048.00"), LaborTaxWithholding.withholding(new BigDecimal("25200")));
        // 应纳税所得额 50000 元（收入 62500 元）是 30% 与 40% 两档的分界
        assertEquals(new BigDecimal("13000.00"), LaborTaxWithholding.withholding(new BigDecimal("62500")));
        assertEquals(new BigDecimal("13000.32"), LaborTaxWithholding.withholding(new BigDecimal("62501")));

        var calendar = new MktV3CalendarAndTaxOrchestrator(null, null, null, null, null, null, null);
        Map<String, Object> individual = calendar.validateTaxAndInvoiceCompliance(
                "INDIVIDUAL", null, null, new BigDecimal("3000.00"));
        assertEquals(new BigDecimal("440.00"), individual.get("withholdingTax"));
        assertEquals(new BigDecimal("2560.00"), individual.get("netTransferAmount"));
        // 收款主体未登记为企业或个人时不估算、不发放
        assertThrows(BizException.class, () -> calendar.validateTaxAndInvoiceCompliance(
                "UNKNOWN", null, null, new BigDecimal("3000.00")));
        assertEquals("2026年11月招商业务绩效报酬", MktV3CalendarAndTaxOrchestrator.bankTransferMemo(MONTH));
        assertThrows(java.time.format.DateTimeParseException.class,
                () -> MktV3CalendarAndTaxOrchestrator.bankTransferMemo("2026/11"));
    }

    @Test
    @DisplayName("收款主体由财务凭证明登记：企业填统一社会信用代码，个人身份证号加密保存并只回显脱敏值")
    void payeeEntityIsRegisteredByFinanceWithProof() {
        var enterprise = service.registerEntity(22L, "enterprise", " 某某科技有限公司 ", TAX_NO, null,
                "/upload/license.pdf", "finance");
        assertEquals("ENTERPRISE", enterprise.entityType());
        assertEquals("某某科技有限公司", enterprise.entityName());
        assertEquals(TAX_NO, enterprise.taxNo());

        var individual = service.registerEntity(21L, "INDIVIDUAL", "张三", null, "110101199001011234",
                "/upload/id.jpg", "finance");
        assertEquals("INDIVIDUAL", individual.entityType());
        assertNull(individual.taxNo());
        assertEquals("1101****1234", individual.idNoMasked());
        var stored = jdbc.queryForObject("SELECT id_no_enc FROM crm_mkt_payee_entity WHERE promoter_id=21", String.class);
        assertTrue(stored.startsWith("v1:"));
        assertFalse(stored.contains("110101199001011234"), "身份证号不得明文保存");

        assertThrows(BizException.class, () -> service.registerEntity(23L, "ENTERPRISE", "企业", "123", null,
                "/upload/license.pdf", "finance"));
        assertThrows(BizException.class, () -> service.registerEntity(23L, "ENTERPRISE", "企业", TAX_NO, "110101199001011234",
                "/upload/license.pdf", "finance"));
        assertThrows(BizException.class, () -> service.registerEntity(23L, "INDIVIDUAL", "个人", null, "123",
                "/upload/id.jpg", "finance"));
        assertThrows(BizException.class, () -> service.registerEntity(23L, "INDIVIDUAL", "个人", null, "110101199001011234",
                " ", "finance"));
        assertThrows(BizException.class, () -> service.registerEntity(23L, "COMPANY", "未知类型", null, null,
                "/upload/x.pdf", "finance"));
        assertThrows(BizException.class, () -> service.registerEntity(999L, "ENTERPRISE", "企业", TAX_NO, null,
                "/upload/license.pdf", "finance"));
        assertThrows(BizException.class, () -> service.registerEntity(23L, "ENTERPRISE", "企业", TAX_NO, null,
                "/upload/license.pdf", " "));
        // 未配置加密密钥时不能保存个人身份证号
        var noKey = new ExternalPayoutService(session.getMapper(V3Mappers.CommissionV3LedgerMapper.class),
                session.getMapper(V3Mappers.PayeeEntityMapper.class),
                session.getMapper(V3Mappers.ExternalInvoiceMapper.class),
                session.getMapper(V3Mappers.ExternalPayoutMapper.class),
                new FieldEncryptionService(""), mock(MktAuditService.class), new ObjectMapper(), jdbc);
        assertThrows(BizException.class, () -> noKey.registerEntity(23L, "INDIVIDUAL", "个人", null,
                "110101199001011234", "/upload/id.jpg", "finance"));

        // 重复登记以最近一次为准，仍然只有一条登记
        service.registerEntity(23L, "INDIVIDUAL", "未登记丙", null, "110101199001011235",
                "/upload/id2.jpg", "finance2");
        assertEquals("INDIVIDUAL", service.entityOf(23L).entityType());
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM crm_mkt_payee_entity", Integer.class));
        assertNull(service.entityOf(24L));
    }

    @Test
    @DisplayName("企业专票收验：硬校验 6% 税率、法定品目、销方识别号，重复发票拒绝，已生成发放的结算月不能作废")
    void invoiceRegistrationHardChecks() {
        // 未登记收款主体的推广人不能收验专票
        assertThrows(BizException.class, () -> service.registerInvoice(invoice(22, "5000.00", "NO1"), "finance"));
        service.registerEntity(22L, "ENTERPRISE", "某某科技有限公司", TAX_NO, null, "/upload/license.pdf", "finance");
        service.registerEntity(21L, "INDIVIDUAL", "张三", null, "110101199001011234", "/upload/id.jpg", "finance");

        var valid = service.registerInvoice(invoice(22, "5000.00", "NO1"), "finance");
        assertEquals("VERIFIED", valid.status());
        assertEquals("5000.00", valid.amount().toPlainString());
        assertEquals(TAX_NO, valid.sellerTaxNo());
        // 同一张发票不能重复登记
        assertThrows(BizException.class, () -> service.registerInvoice(invoice(22, "5000.00", "no1"), "finance"));
        // 已登记为个人的主体不收专票
        assertThrows(BizException.class, () -> service.registerInvoice(
                new ExternalPayoutService.InvoiceView(null, 21L, MONTH, "", "NO2", TAX_NO, new BigDecimal("1.00"), 6,
                        "*现代服务*招商推广服务费", LocalDate.of(2026, 11, 20), "/upload/a.pdf", null, null), "finance"));

        String badItem = "*餐饮服务*餐费";
        assertThrows(BizException.class, () -> service.registerInvoice(
                new ExternalPayoutService.InvoiceView(null, 22L, MONTH, "", "NO3", TAX_NO, new BigDecimal("1.00"), 6,
                        badItem, LocalDate.of(2026, 11, 20), "/upload/a.pdf", null, null), "finance"));
        assertThrows(BizException.class, () -> service.registerInvoice(
                new ExternalPayoutService.InvoiceView(null, 22L, MONTH, "", "NO4", TAX_NO, new BigDecimal("1.00"), 3,
                        "*现代服务*商务辅助服务费", LocalDate.of(2026, 11, 20), "/upload/a.pdf", null, null), "finance"));
        assertThrows(BizException.class, () -> service.registerInvoice(
                new ExternalPayoutService.InvoiceView(null, 22L, MONTH, "", "NO5", "91440101MA5BADX999",
                        new BigDecimal("1.00"), 6, "*现代服务*企业管理咨询服务费", LocalDate.of(2026, 11, 20),
                        "/upload/a.pdf", null, null), "finance"));
        assertThrows(BizException.class, () -> service.registerInvoice(invoice(22, "0.00", "NO6"), "finance"));
        assertThrows(BizException.class, () -> service.registerInvoice(
                new ExternalPayoutService.InvoiceView(null, 22L, "2026-13", "", "NO7", TAX_NO, new BigDecimal("1.00"), 6,
                        "*现代服务*企业管理咨询服务费", LocalDate.of(2026, 11, 20), "/upload/a.pdf", null, null), "finance"));
        assertThrows(BizException.class, () -> service.registerInvoice(
                new ExternalPayoutService.InvoiceView(null, 22L, MONTH, "", "NO8", TAX_NO, new BigDecimal("1.00"), 6,
                        "*现代服务*企业管理咨询服务费", null, "/upload/a.pdf", null, null), "finance"));
        assertEquals(1, service.invoicesOf(22L, MONTH).size());
        assertEquals(0, service.invoicesOf(21L, MONTH).size());

        // 作废须填写原因；作废后这张发票不再计入已收验金额
        service.registerInvoice(invoice(22, "100.00", "NO9"), "finance");
        Long voidable = service.invoicesOf(22L, MONTH).stream().filter(i -> "NO9".equals(i.invoiceNo()))
                .findFirst().orElseThrow().id();
        assertThrows(BizException.class, () -> service.voidInvoice(voidable, " ", "finance"));
        assertThrows(BizException.class, () -> service.voidInvoice(999999L, "不存在", "finance"));
        var voided = service.voidInvoice(voidable, "开票有误", "finance");
        assertEquals("VOID", voided.status());
        assertEquals("开票有误", voided.voidReason());
        assertThrows(BizException.class, () -> service.voidInvoice(voidable, "重复作废", "finance"));

        // 已生成发放记录的结算月不能作废专票
        ledger(4, MONTH, "P0", 22, "CUSTOMER_PAID", "5000.00");
        service.prepare(MONTH, "finance");
        Long invoiceId = service.invoicesOf(22L, MONTH).get(0).id();
        assertThrows(BizException.class, () -> service.voidInvoice(invoiceId, "开票有误", "finance"));
        assertEquals("VERIFIED", service.invoicesOf(22L, MONTH).get(0).status());
    }

    @Test
    @DisplayName("25~30 日发放：个人依法代扣个税，企业凭等额专票 0 代扣，未登记或专票对不上不发放，净余额为负暂停结转")
    void preparePayoutsPerCalendarAndCarryNegativeBalanceOver() {
        seed();
        service.registerEntity(21L, "INDIVIDUAL", "张三", null, "110101199001011234", "/upload/id.jpg", "finance");
        service.registerEntity(22L, "ENTERPRISE", "某某科技有限公司", TAX_NO, null, "/upload/license.pdf", "finance");

        Map<Long, ExternalPayoutService.PayeeBill> preview = bills(MONTH);
        assertEquals(java.util.Set.of(21L, 22L, 23L, 24L), preview.keySet(), "自聘直营、云仓与平台净额不进入外部发放");
        assertNull(preview.get(21L).blockReason());
        assertEquals(new BigDecimal("3000.00"), preview.get(21L).net(), "未解冻的流水不计入待发");
        assertEquals(2, preview.get(21L).sourceCount());
        assertEquals("未登记收款主体", preview.get(23L).blockReason());
        assertEquals("净余额不大于 0，暂停打款并结转", preview.get(24L).blockReason());
        assertEquals(new BigDecimal("1500.00"), preview.get(24L).reversal());
        assertTrue(preview.get(22L).blockReason().contains("0.00"), "企业未收验专票时不发放");

        var first = service.prepare(MONTH, "finance");
        assertEquals(1, first.get("readyToTransfer"));
        assertEquals(1, first.get("pausedNegativeCarryover"));
        assertEquals(2, first.get("heldForManualReview"));
        assertEquals(Map.of(23L, "未登记收款主体", 22L, preview.get(22L).blockReason()),
                first.get("pendingManualReview"));

        var individual = payout(21L, MONTH);
        assertEquals("READY_TO_TRANSFER", individual.status());
        assertEquals("INDIVIDUAL", individual.entityType());
        assertEquals(new BigDecimal("3000.00"), individual.grossAmount());
        assertEquals(new BigDecimal("440.00"), individual.withholdingTax());
        assertEquals(new BigDecimal("2560.00"), individual.netTransfer());
        assertEquals("2026年11月招商业务绩效报酬", individual.bankTransferMemo());
        assertEquals(2, individual.sourceCount());
        // 并入发放的流水已被占用，不再进入之后的发放
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM crm_commission_v3_ledger WHERE payee_id=21"
                + " AND payroll_claim_month='2026-11'", Integer.class));

        var paused = payout(24L, MONTH);
        assertEquals("PAUSED_NEGATIVE_CARRYOVER", paused.status());
        assertEquals(new BigDecimal("-500.00"), paused.carryOver());
        assertEquals(new BigDecimal("0.00"), paused.netTransfer());
        assertEquals(0, paused.sourceCount());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM crm_commission_v3_ledger WHERE payee_id=24"
                + " AND payroll_claim_month IS NOT NULL", Integer.class), "暂停时流水不并入，留待补正后核算");

        // 同一结算月重复生成不重复发放：已并入的流水不再出现，未登记与专票对不上的人仍然不发放
        var again = service.prepare(MONTH, "finance");
        assertEquals(0, again.get("readyToTransfer"));
        assertEquals(1, again.get("alreadyPrepared"));
        assertEquals(2, again.get("heldForManualReview"));
        assertFalse(bills(MONTH).containsKey(21L));
        assertEquals("净余额不大于 0，暂停打款并结转", bills(MONTH).get(24L).blockReason());

        // 企业专票价税合计与应付款不一致时不发放；补足等额专票后可以发放
        service.registerInvoice(invoice(22, "3000.00", "A1"), "finance");
        assertTrue(bills(MONTH).get(22L).blockReason().contains("3000.00"));
        service.registerInvoice(invoice(22, "2000.00", "A2"), "finance");
        assertNull(bills(MONTH).get(22L).blockReason());
        service.prepare(MONTH, "finance");
        var enterprise = payout(22L, MONTH);
        assertEquals("READY_TO_TRANSFER", enterprise.status());
        assertEquals("ENTERPRISE", enterprise.entityType());
        assertEquals(new BigDecimal("5000.00"), enterprise.netTransfer());
        assertEquals(new BigDecimal("0.00"), enterprise.withholdingTax());

        assertThrows(BizException.class, () -> service.prepare("2026-13", "finance"));
        assertThrows(BizException.class, () -> service.prepare(MONTH, " "));
    }

    @Test
    @DisplayName("登记银行付款凭证后发放记录与并入的台账才记为已发放；余额对账对不上时只标记不平")
    void confirmPaidMarksLedgerAndBalanceReconciles() {
        seed();
        service.registerEntity(21L, "INDIVIDUAL", "张三", null, "110101199001011234", "/upload/id.jpg", "finance");
        service.prepare(MONTH, "finance");
        var ready = payout(21L, MONTH);

        var before = service.balance(21L);
        assertTrue(before.balanced());
        assertEquals(new BigDecimal("3000.00"), before.ledgerReleased());
        assertEquals(new BigDecimal("999.00"), before.unreleased(), "未解冻的流水单列，不属于待发");
        assertEquals(new BigDecimal("2560.00"), before.readyToTransfer());
        assertEquals(new BigDecimal("0.00"), before.paid());
        assertEquals(new BigDecimal("440.00"), before.withheldTax());
        assertEquals(new BigDecimal("-500.00"), service.balance(24L).carryOver());

        assertThrows(BizException.class, () -> service.confirmPaid(ready.id(), " ", null, "finance"));
        assertThrows(BizException.class, () -> service.confirmPaid(ready.id(), "BANK-001", null, " "));
        var paid = service.confirmPaid(ready.id(), " BANK-20261125-001 ", "/upload/receipt.pdf", "finance");
        assertEquals("PAID", paid.status());
        assertEquals("BANK-20261125-001", paid.transferVoucher());
        assertEquals("finance", paid.paidBy());
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM crm_commission_v3_ledger WHERE payee_id=21"
                + " AND hold_status='PAID_OUT' AND payroll_claim_month='2026-11'", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM crm_commission_v3_ledger WHERE payee_id=21"
                + " AND hold_status='HOLD_UNPAID'", Integer.class));
        assertThrows(BizException.class, () -> service.confirmPaid(ready.id(), "BANK-002", null, "finance"));

        var after = service.balance(21L);
        assertTrue(after.balanced(), "台账已解冻 3000 = 已发放 2560 + 代扣个税 440");
        assertEquals(new BigDecimal("2560.00"), after.paid());
        assertEquals(new BigDecimal("0.00"), after.readyToTransfer());
        assertEquals(new BigDecimal("0.00"), after.payableUnclaimed());

        // 台账被改动后与发放记录对不上，只标记不平，不调整任何金额
        jdbc.update("UPDATE crm_commission_v3_ledger SET amount=900.00 WHERE id=1");
        var tampered = service.balance(21L);
        assertFalse(tampered.balanced());
        assertEquals(new BigDecimal("2900.00"), tampered.ledgerReleased());

        assertThrows(BizException.class, () -> service.balance(null));
        assertThrows(BizException.class, () -> service.balance(999L));
    }

    @Test
    @DisplayName("暂停结转的负余额在后续月份与新的正向流水一并核算")
    void negativeCarryOverIsOffsetInLaterMonth() {
        ledger(6, MONTH, "EXT_DIRECT", 24, "CUSTOMER_PAID", "1000.00");
        ledger(7, MONTH, "EXT_DIRECT", 24, "REVERSAL", "-1500.00");
        service.prepare(MONTH, "finance");
        assertEquals(new BigDecimal("-500.00"), payout(24L, MONTH).carryOver());

        // 次月补入 300 元，净额仍为负：继续暂停，结转金额随新的流水重新核算
        ledger(8, "2026-12", "EXT_DIRECT", 24, "CUSTOMER_PAID", "300.00");
        var second = service.prepare("2026-12", "finance");
        assertEquals(1, second.get("pausedNegativeCarryover"));
        assertEquals(new BigDecimal("-200.00"), payout(24L, "2026-12").carryOver());

        // 再次补正后净额转正，登记主体后可以发放；三个流水笔、两个月的正负流水并入同一次发放
        ledger(9, "2027-01", "EXT_DIRECT", 24, "CUSTOMER_PAID", "1200.00");
        service.registerEntity(24L, "INDIVIDUAL", "冲红丁", null, "110101199001011236", "/upload/id.jpg", "finance");
        var third = service.prepare("2027-01", "finance");
        assertEquals(1, third.get("readyToTransfer"));
        var payout = payout(24L, "2027-01");
        assertEquals("READY_TO_TRANSFER", payout.status());
        assertEquals(4, payout.sourceCount());
        assertEquals(new BigDecimal("2500.00"), payout.grossAmount());
        assertEquals(new BigDecimal("1500.00"), payout.reversalAmount());
        assertEquals(new BigDecimal("1000.00"), payout.netTransfer().add(payout.withholdingTax()));
        assertEquals(new BigDecimal("40.00"), payout.withholdingTax(), "收入 1000 元减除 800 元后按 20% 预扣 40 元");
        assertEquals(new BigDecimal("960.00"), payout.netTransfer());
        assertEquals("2027年01月招商业务绩效报酬", payout.bankTransferMemo());
        assertEquals(new BigDecimal("-700.00"), service.balance(24L).carryOver(),
                "两次暂停的结转记录原样保留，余额对账时累计结转；并入的净额与发放对得上");
        assertTrue(service.balance(24L).balanced());
    }

    @Test
    @DisplayName("同月负余额补正转正后允许重跑更新 PAUSED_NEGATIVE_CARRYOVER，且内部直营防私接直赔不进入外部发放")
    void pausedRowCanRePrepareSameMonthAndInternalAntiPoachIsExcluded() {
        ledger(1, MONTH, "EXT_DIRECT", 24, "CUSTOMER_PAID", "1000.00");
        ledger(2, MONTH, "EXT_DIRECT", 24, "REVERSAL", "-1500.00");
        // 内部直营 31 的防私接直赔走 16 日并表发薪，外部 21 的防私接直赔走外部发放
        ledger(3, MONTH, "ANTI_POACH_COMP", 31, "CUSTOMER_PAID", "25000.00");
        ledger(4, MONTH, "ANTI_POACH_COMP", 21, "CUSTOMER_PAID", "10000.00");
        service.registerEntity(21L, "INDIVIDUAL", "张三", null, "110101199001011234", "/upload/id.jpg", "finance");
        service.registerEntity(24L, "INDIVIDUAL", "冲红丁", null, "110101199001011236", "/upload/id.jpg", "finance");

        var preview = bills(MONTH);
        assertFalse(preview.containsKey(31L), "内部直营 INT_D 的 ANTI_POACH_COMP 不得进入外部发放");
        assertTrue(preview.containsKey(21L), "外部人员的 ANTI_POACH_COMP 正常进入外部发放");

        var first = service.prepare(MONTH, "finance");
        assertEquals(1, first.get("readyToTransfer"));
        assertEquals(1, first.get("pausedNegativeCarryover"));
        assertEquals(ExternalPayoutService.STATUS_PAUSED, payout(24L, MONTH).status());

        // 同月补正正向流水使 24 净额转正 (+500.00)，重跑同月应将 PAUSED 原位更新为 READY_TO_TRANSFER
        ledger(5, MONTH, "EXT_DIRECT", 24, "CUSTOMER_PAID", "1000.00");
        var second = service.prepare(MONTH, "finance");
        assertEquals(1, second.get("readyToTransfer"));
        var updated = payout(24L, MONTH);
        assertEquals(ExternalPayoutService.STATUS_READY, updated.status());
        assertEquals(new BigDecimal("500.00"), updated.netTransfer());
        assertEquals(new BigDecimal("0.00"), updated.carryOver());
    }

    private Map<Long, ExternalPayoutService.PayeeBill> bills(String month) {
        Map<Long, ExternalPayoutService.PayeeBill> result = new java.util.LinkedHashMap<>();
        for (var bill : service.preview(month)) result.put(bill.promoterId(), bill);
        return result;
    }

    private ExternalPayoutService.PayoutView payout(long promoterId, String month) {
        return service.payouts(month, promoterId).stream()
                .filter(p -> p.promoterId() == promoterId).findFirst().orElseThrow();
    }
}
