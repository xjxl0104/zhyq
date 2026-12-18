package com.zhyq.park.contract.service;

import com.zhyq.park.contract.entity.ParkContractTemplate;
import com.zhyq.park.contract.entity.SimpleContract;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ContractTemplateRenderAndDocxTest {

    private final ContractTemplateRenderService renderService = new ContractTemplateRenderService();
    private final ContractDocxExportService docxExportService = new ContractDocxExportService();

    @Test
    void convertsChineseMoneyAccurately() {
        assertEquals("贰仟元整", ContractTemplateRenderService.toChineseMoney(new BigDecimal("2000")));
        assertEquals("壹万陆仟元整", ContractTemplateRenderService.toChineseMoney(new BigDecimal("16000")));
        assertEquals("壹万零伍拾元整", ContractTemplateRenderService.toChineseMoney(new BigDecimal("10050")));
        assertEquals("贰仟伍佰元伍角陆分", ContractTemplateRenderService.toChineseMoney(new BigDecimal("2500.56")));
        assertEquals("贰仟伍佰元零伍分", ContractTemplateRenderService.toChineseMoney(new BigDecimal("2500.05")));
        assertEquals("", ContractTemplateRenderService.toChineseMoney(BigDecimal.ZERO));
    }

    @Test
    void convertsFloorAndBuildsPropertyAddress() {
        assertEquals("一楼", ContractTemplateRenderService.toChineseFloor(1));
        assertEquals("十楼", ContractTemplateRenderService.toChineseFloor(10));
        assertEquals("十二楼", ContractTemplateRenderService.toChineseFloor(12));
        assertEquals(
                "广州市花都区炭步镇茶塘路5号一楼自编号112房",
                ContractTemplateRenderService.buildPropertyAddress("广州市花都区炭步镇茶塘路5号", 1, "112")
        );
    }

    @Test
    void rendersSimpleContractAndExportsValidDocx() throws Exception {
        ParkContractTemplate tpl = new ParkContractTemplate();
        tpl.setContent(ContractTemplateRenderService.STANDARD_LEASE_TEMPLATE);
        tpl.setDefaultLessor("广州市昌记供应链有限公司");
        tpl.setDefaultAddressPrefix("广州市花都区炭步镇茶塘路5号");
        tpl.setDefaultUsage("仓配");

        SimpleContract c = new SimpleContract();
        c.setFloorNo(1);
        c.setRoomCode("112");
        c.setCompanyName("沈镇湖");
        c.setRentArea(new BigDecimal("50"));
        c.setStartDate(LocalDate.of(2026, 12, 18));
        c.setEndDate(LocalDate.of(2027, 11, 17));
        c.setMonthlyRent(new BigDecimal("2000"));
        c.setCopies(2);

        Map<String, String> vars = renderService.buildVariables(c, tpl);
        assertEquals("广州市昌记供应链有限公司", vars.get("lessorName"));
        assertEquals("沈镇湖", vars.get("lesseeName"));
        assertEquals("广州市花都区炭步镇茶塘路5号一楼自编号112房", vars.get("propertyAddress"));
        assertEquals("50", vars.get("rentArea"));
        assertEquals("2026年12月18日至 2027年11月17日", vars.get("leasePeriod"));
        assertEquals("2000", vars.get("monthlyRent"));
        assertEquals("贰仟元整", vars.get("monthlyRentUpper"));
        assertEquals("/", vars.get("deposit"));

        String rendered = renderService.render(tpl.getContent(), vars);
        assertTrue(rendered.contains("出租人（甲方）：广州市昌记供应链有限公司"));
        assertTrue(rendered.contains("承租人（乙方）：沈镇湖"));
        assertTrue(rendered.contains("坐落于广州市花都区炭步镇茶塘路5号一楼自编号112房"));
        assertTrue(rendered.contains("面积50平方米"));
        assertTrue(rendered.contains(ContractTemplateRenderService.RENT_TABLE_TOKEN));
        assertFalse(rendered.contains("{{"));

        byte[] docx = docxExportService.exportDocx(tpl.getContent(), vars);
        assertNotNull(docx);
        assertTrue(docx.length > 2000);

        String extracted = renderService.extractTextFromDocx(new ByteArrayInputStream(docx));
        assertTrue(extracted.contains("租  赁  合  同"));
        assertTrue(extracted.contains("沈镇湖"));
        assertTrue(extracted.contains("112房"));
        assertTrue(extracted.contains(ContractTemplateRenderService.RENT_TABLE_TOKEN));
        assertTrue(extracted.contains("乙方（姓名）："));
        assertTrue(extracted.contains("身份证号："));
        assertFalse(extracted.contains("统一社会信用代码："));
    }

    @Test
    void rendersCompanySignatureBlockWhenLesseeIsCompany() throws Exception {
        SimpleContract c = new SimpleContract();
        c.setFloorNo(1);
        c.setRoomCode("108");
        c.setLesseeType("COMPANY");
        c.setCompanyName("广州浩嘉网络科技有限公司");
        c.setCreditCode("91440114MA5D000001");
        c.setContactName("张三");
        c.setContactPhone("13800138000");

        Map<String, String> vars = renderService.buildVariables(c, null);
        assertEquals("COMPANY", vars.get("lesseeType"));
        assertEquals("91440114MA5D000001", vars.get("creditCode"));

        byte[] docx = docxExportService.exportDocx(ContractTemplateRenderService.STANDARD_LEASE_TEMPLATE, vars);
        String extracted = renderService.extractTextFromDocx(new ByteArrayInputStream(docx));
        assertTrue(extracted.contains("乙方（公司名称）："));
        assertTrue(extracted.contains("统一社会信用代码："));
        assertTrue(extracted.contains("91440114MA5D000001"));
        assertTrue(extracted.contains("法定代表人："));
        assertFalse(extracted.contains("身份证号："));
    }
}
