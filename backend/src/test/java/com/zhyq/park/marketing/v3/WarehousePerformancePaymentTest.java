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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * 云仓差额履约款：凭物流专票付款、自动扣除背靠背理赔、净额不大于 0 暂停、登记付款后台账记为已付款；
 * 外部个人劳务报酬扣缴申报明细导出。全部在内存 SQL 引擎上用真实迁移脚本建表执行。
 */
class WarehousePerformancePaymentTest {

    private static final String MONTH = "2026-11";
    private static final String TAX_NO = "91440101MA5EXAMP01";

    private static SqlSessionFactory factory;
    private static JdbcTemplate jdbc;
    private SqlSession session;
    private WarehousePerformancePaymentService service;
    private ExternalPayoutService externalPayoutService;

    @BeforeAll
    static void bootRealDatabase() throws Exception {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:warehouse_payment;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        ds.setPassword("");
        jdbc = new JdbcTemplate(ds);
        for (String migration : List.of("V156__master_contract_multi_wh_claim.sql", "V187__external_payout.sql")) {
            runMigration(migration);
        }
        jdbc.execute("ALTER TABLE crm_commission_v3_ledger ADD payroll_claim_month VARCHAR(7) NULL");
        jdbc.execute("""
                CREATE TABLE crm_warehouse (id BIGINT PRIMARY KEY, tenant_id BIGINT NOT NULL DEFAULT 1,
                  name VARCHAR(128), deleted INT DEFAULT 0)
                """);
        jdbc.execute("""
                CREATE TABLE crm_warehouse_claim_order (id BIGINT PRIMARY KEY, tenant_id BIGINT NOT NULL DEFAULT 1,
                  claim_no VARCHAR(64), warehouse_id BIGINT, approved_payout DECIMAL(18,2) NOT NULL DEFAULT 0,
                  deduct_status VARCHAR(32) NOT NULL DEFAULT 'PENDING_DEDUCT')
                """);
        jdbc.execute("""
                CREATE TABLE crm_promoter (id BIGINT PRIMARY KEY, tenant_id BIGINT NOT NULL DEFAULT 1, name VARCHAR(64),
                  deleted INT DEFAULT 0)
                """);
        jdbc.execute("""
                CREATE TABLE crm_promoter_track_ext (promoter_id BIGINT PRIMARY KEY, tenant_id BIGINT NOT NULL DEFAULT 1,
                  staff_track VARCHAR(16))
                """);
        runMigration("V188__warehouse_performance_payment.sql");
        jdbc.update("INSERT INTO crm_warehouse(id, tenant_id, name) VALUES (101,1,'云仓甲'),(102,1,'云仓乙')");
        jdbc.update("INSERT INTO crm_promoter(id, tenant_id, name) VALUES (21,1,'个人甲')");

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

    private static void runMigration(String migration) throws Exception {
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

    @BeforeEach
    void openSession() {
        jdbc.update("DELETE FROM crm_commission_v3_ledger");
        jdbc.update("DELETE FROM crm_contract_v3_ext");
        jdbc.update("DELETE FROM crm_mkt_warehouse_invoice");
        jdbc.update("DELETE FROM crm_mkt_warehouse_payment");
        jdbc.update("DELETE FROM crm_warehouse_claim_order");
        jdbc.update("DELETE FROM crm_mkt_payee_entity");
        jdbc.update("DELETE FROM crm_mkt_external_payout");
        session = factory.openSession(true);
        var audit = mock(MktAuditService.class);
        var encryption = new FieldEncryptionService(Base64.getEncoder().encodeToString(new byte[32]));
        service = new WarehousePerformancePaymentService(session.getMapper(V3Mappers.CommissionV3LedgerMapper.class),
                session.getMapper(V3Mappers.WarehouseInvoiceMapper.class),
                session.getMapper(V3Mappers.WarehousePaymentMapper.class), audit, new ObjectMapper(), jdbc);
        externalPayoutService = new ExternalPayoutService(session.getMapper(V3Mappers.CommissionV3LedgerMapper.class),
                session.getMapper(V3Mappers.PayeeEntityMapper.class),
                session.getMapper(V3Mappers.ExternalInvoiceMapper.class),
                session.getMapper(V3Mappers.ExternalPayoutMapper.class), encryption, audit, new ObjectMapper(), jdbc);
    }

    @AfterEach
    void closeSession() {
        if (session != null) session.close();
    }

    private void ledger(long id, long warehouse, String status, String amount) {
        jdbc.update("INSERT INTO crm_commission_v3_ledger (id, tenant_id, biz_date, settle_month, contract_id, warehouse_id,"
                        + " payee_role, payee_id, pool_type, amount, hold_status) VALUES (?,1,?,?,?,?, 'WAREHOUSE',?,"
                        + "'BONUS_POOL2',?,?)",
                id, LocalDate.parse(MONTH + "-15"), MONTH, 11, warehouse, warehouse, amount, status);
    }

    private void claim(long id, long warehouse, String amount) {
        jdbc.update("INSERT INTO crm_warehouse_claim_order(id, claim_no, warehouse_id, approved_payout) VALUES (?,?,?,?)",
                id, "CLM-" + id, warehouse, new BigDecimal(amount));
    }

    private WarehousePerformancePaymentService.InvoiceView invoice(long warehouse, String amount, String no, String seller) {
        return new WarehousePerformancePaymentService.InvoiceView(null, warehouse, MONTH, "", no, seller,
                new BigDecimal(amount), 9, LocalDate.of(2026, 11, 18), "/upload/" + no + ".pdf", null, null);
    }

    @Test
    @DisplayName("应付履约款扣除背靠背理赔，专票与应付金额完全相等才付款，登记付款后台账与理赔同时入账")
    void paysWarehouseAgainstInvoiceAfterClaimDeduction() {
        ledger(1, 101, "CUSTOMER_PAID", "7000.00");
        ledger(2, 101, "CUSTOMER_PAID", "3000.00");
        ledger(3, 101, "HOLD_UNPAID", "500.00");
        claim(1, 101, "400.00");
        claim(2, 101, "100.00");
        claim(3, 102, "999.00");

        var bills = service.preview(MONTH);
        assertEquals(1, bills.size(), "只有存在已解冻履约款的云仓进入付款");
        var bill = bills.get(0);
        assertEquals(101L, bill.warehouseId());
        assertEquals(new BigDecimal("10000.00"), bill.ledgerNet());
        assertEquals(new BigDecimal("500.00"), bill.pendingClaims());
        assertEquals(new BigDecimal("500.00"), bill.claimDeduct());
        assertEquals(new BigDecimal("9500.00"), bill.payable());
        assertTrue(bill.blockReason().startsWith("已收验专票价税合计 0.00 元"));

        // 金额不一致不付款
        service.registerInvoice(invoice(101, "9000.00", "NO1", TAX_NO), "finance");
        var held = service.prepare(MONTH, "finance");
        assertEquals(0, held.get("readyToTransfer"));
        assertEquals(1, held.get("heldForManualReview"));
        assertTrue(service.payments(null, null).isEmpty());
        assertEquals("PENDING_DEDUCT", jdbc.queryForObject(
                "SELECT deduct_status FROM crm_warehouse_claim_order WHERE id=1", String.class));

        // 补足专票后付款：理赔全部扣除，流水并入
        service.registerInvoice(invoice(101, "500.00", "NO2", TAX_NO), "finance");
        var ready = service.prepare(MONTH, "finance");
        assertEquals(1, ready.get("readyToTransfer"));
        var payment = service.payments(MONTH, null).get(0);
        assertEquals(WarehousePerformancePaymentService.STATUS_READY, payment.status());
        assertEquals(new BigDecimal("9500.00"), payment.payableAmount());
        assertEquals(new BigDecimal("500.00"), payment.claimDeductAmount());
        assertEquals(2, payment.sourceCount());
        assertEquals(2, jdbc.queryForObject(
                "SELECT COUNT(*) FROM crm_warehouse_claim_order WHERE deduct_status='DEDUCTED_IN_SETTLEMENT'"
                        + " AND performance_payment_id IS NOT NULL", Integer.class));
        assertEquals(2, jdbc.queryForObject(
                "SELECT COUNT(*) FROM crm_commission_v3_ledger WHERE payroll_claim_month=? AND id IN (1,2)", Integer.class, MONTH));
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM crm_commission_v3_ledger WHERE payroll_claim_month IS NULL", Integer.class),
                "未解冻的流水不并入付款");

        // 同一结算月重复生成不重复付款：可并入的流水已全部并入，不会产生第二笔付款
        var again = service.prepare(MONTH, "finance");
        assertEquals(0, again.get("readyToTransfer"));
        assertEquals(1, service.payments(MONTH, null).size());
        // 已生成付款记录的结算月不能作废专票
        Long invoiceId = service.invoices(101L, MONTH).get(0).id();
        assertThrows(BizException.class, () -> service.voidInvoice(invoiceId, "开票有误", "finance"));

        var paid = service.confirmPaid(payment.id(), "BANK-001", null, "finance");
        assertEquals(WarehousePerformancePaymentService.STATUS_PAID, paid.status());
        assertEquals("BANK-001", paid.transferVoucher());
        assertEquals(2, jdbc.queryForObject(
                "SELECT COUNT(*) FROM crm_commission_v3_ledger WHERE hold_status='PAID_OUT' AND id IN (1,2)", Integer.class));
        assertThrows(BizException.class, () -> service.confirmPaid(payment.id(), "BANK-002", null, "finance"));
    }

    @Test
    @DisplayName("理赔超过履约款时只扣到零并暂停结转，剩余理赔保持待扣，后续月份一并扣除")
    void pausesWhenClaimsExceedPerformanceFee() {
        ledger(1, 101, "CUSTOMER_PAID", "300.00");
        claim(1, 101, "500.00");

        var bill = service.preview(MONTH).get(0);
        assertEquals(new BigDecimal("300.00"), bill.claimDeduct());
        assertEquals(new BigDecimal("0.00"), bill.payable());
        assertEquals("净额扣除理赔后不大于 0，暂不付款并结转", bill.blockReason());

        var result = service.prepare(MONTH, "finance");
        assertEquals(1, result.get("pausedNegativeCarryover"));
        var paused = service.payments(MONTH, null).get(0);
        assertEquals(WarehousePerformancePaymentService.STATUS_PAUSED, paused.status());
        assertEquals("PENDING_DEDUCT", jdbc.queryForObject(
                "SELECT deduct_status FROM crm_warehouse_claim_order WHERE id=1", String.class));
        assertNull(jdbc.queryForObject("SELECT payroll_claim_month FROM crm_commission_v3_ledger WHERE id=1", String.class));

        // 下月新增履约款后，连同上月未并入的流水与全部待扣理赔一并核算
        jdbc.update("INSERT INTO crm_commission_v3_ledger (id, tenant_id, biz_date, settle_month, contract_id, warehouse_id,"
                + " payee_role, payee_id, pool_type, amount, hold_status) VALUES (2,1,'2026-12-15','2026-12',11,101,"
                + "'WAREHOUSE',101,'BONUS_POOL2',1200.00,'CUSTOMER_PAID')");
        var next = service.preview("2026-12").get(0);
        assertEquals(new BigDecimal("1500.00"), next.ledgerNet());
        assertEquals(new BigDecimal("500.00"), next.claimDeduct());
        assertEquals(new BigDecimal("1000.00"), next.payable());
    }

    @Test
    @DisplayName("同一仓的专票销方识别号须一致，同一张发票不能重复登记，作废须填原因")
    void invoiceSellerAndDuplicatesAreChecked() {
        service.registerInvoice(invoice(101, "100.00", "NO1", TAX_NO), "finance");
        assertThrows(BizException.class, () -> service.registerInvoice(invoice(101, "100.00", "NO2", "91440101MA5BADX999"), "finance"));
        assertThrows(BizException.class, () -> service.registerInvoice(invoice(101, "100.00", "NO1", TAX_NO), "finance"));
        assertThrows(BizException.class, () -> service.registerInvoice(invoice(101, "-1.00", "NO3", TAX_NO), "finance"));
        assertThrows(BizException.class, () -> service.registerInvoice(invoice(101, "100.00", "NO3", "SHORT"), "finance"));
        assertThrows(BizException.class, () -> service.registerInvoice(invoice(999, "100.00", "NO4", TAX_NO), "finance"));

        // NO1 已作为该仓销方识别号的基线，另登记一张验证作废流程
        service.registerInvoice(invoice(101, "100.00", "NO5", TAX_NO), "finance");
        Long no5 = service.invoices(101L, MONTH).stream().filter(i -> "NO5".equals(i.invoiceNo())).findFirst().orElseThrow().id();
        assertThrows(BizException.class, () -> service.voidInvoice(no5, " ", "finance"));
        assertEquals("VOID", service.voidInvoice(no5, "开票有误", "finance").status());
        assertThrows(BizException.class, () -> service.voidInvoice(no5, "重复作废", "finance"));
        assertEquals(1, service.invoices(101L, MONTH).stream().filter(i -> "VERIFIED".equals(i.status())).count());
    }

    @Test
    @DisplayName("外部个人劳务报酬扣缴申报明细：含身份证号明文与三档预扣金额，可导出 CSV")
    void exportsLaborTaxDeclaration() {
        externalPayoutService.registerEntity(21L, "INDIVIDUAL", "个人甲", null, "110101199001011234",
                "/upload/id.jpg", "finance");
        jdbc.update("INSERT INTO crm_commission_v3_ledger (id, tenant_id, biz_date, settle_month, contract_id, warehouse_id,"
                + " payee_role, payee_id, pool_type, amount, hold_status) VALUES (1,1,'2026-11-15','2026-11',11,101,"
                + "'EXT_P4',21,'BASE_POOL1',26000.00,'CUSTOMER_PAID')");
        externalPayoutService.prepare(MONTH, "finance");
        var payout = externalPayoutService.payouts(MONTH, null).get(0);
        externalPayoutService.confirmPaid(payout.id(), "BANK-009", null, "finance");

        var rows = externalPayoutService.taxDeclaration(MONTH);
        assertEquals(1, rows.size());
        var row = rows.get(0);
        assertEquals("个人甲", row.entityName());
        assertEquals("110101199001011234", row.idCardNo());
        assertEquals(new BigDecimal("26000.00"), row.income());
        assertEquals(new BigDecimal("20800.00"), row.taxableIncome());
        assertEquals(30, row.taxRatePct());
        assertEquals(new BigDecimal("4240.00"), row.withholdingTax());
        assertEquals("BANK-009", row.transferVoucher());

        String csv = ExternalPayoutService.taxDeclarationCsv(rows);
        assertTrue(csv.startsWith("\uFEFF所得人姓名,身份证号码,结算月"));
        assertTrue(csv.contains("个人甲,110101199001011234,2026-11,26000.00,20800.00,30,2000.00,4240.00,BANK-009"), csv);
        assertTrue(externalPayoutService.taxDeclaration("2026-10").isEmpty());
    }

    @Test
    @DisplayName("过渡期云仓代收(SETTLE_TRUST_WH)合同不进入平台差额履约款付款，防止重复付款")
    void excludesTrustCollectionContractsFromWarehousePerformancePayment() {
        // 合同 11 为平台统收(SETTLE_PARK)，合同 12 为过渡期云仓代收(SETTLE_TRUST_WH)
        jdbc.update("INSERT INTO crm_contract_v3_ext(contract_id, tenant_id, settle_channel) VALUES (11,1,'SETTLE_PARK'),(12,1,'SETTLE_TRUST_WH')");
        jdbc.update("INSERT INTO crm_commission_v3_ledger (id, tenant_id, biz_date, settle_month, contract_id, warehouse_id,"
                + " payee_role, payee_id, pool_type, amount, hold_status) VALUES "
                + "(1,1,'2026-11-15','2026-11',11,101,'WAREHOUSE',101,'BONUS_POOL2',500.00,'CUSTOMER_PAID'),"
                + "(2,1,'2026-11-15','2026-11',12,101,'WAREHOUSE',101,'BONUS_POOL2',900.00,'CUSTOMER_PAID'),"
                + "(3,1,'2026-11-15','2026-11',12,102,'WAREHOUSE',102,'BONUS_POOL2',800.00,'CUSTOMER_PAID')");

        var bills = service.preview(MONTH);
        assertEquals(1, bills.size(), "仅包含 SETTLE_PARK 合同所属云仓 101，纯 SETTLE_TRUST_WH 的云仓 102 不应出现");
        assertEquals(101L, bills.get(0).warehouseId());
        assertEquals(new BigDecimal("500.00"), bills.get(0).payable());
    }
}
