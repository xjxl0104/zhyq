package com.zhyq.park.energy.service;

import com.zhyq.park.energy.service.NoticeDocumentAiService.CheckItem;
import com.zhyq.park.energy.service.NoticeDocumentAiService.ExtractedFields;
import com.zhyq.park.energy.service.NoticeDocumentAiService.NoticeCandidate;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class NoticeDocumentAiServiceTest {

    @Test
    void receiptParseAndStrictMatchPassesOnlyWhenAllFourFieldsMatch() {
        String bankText = """
                中国工商银行网上银行电子回单
                付款人名称：广州云帕供应链管理有限公司
                收款人名称：广州数智云仓产业园运营管理有限公司
                收款人账号：4405 0147 0101 0000 1234
                交易金额：RMB 34,983.86
                """;
        ExtractedFields ex = NoticeDocumentAiService.parseReceiptText(bankText, "PDF_TEXT");
        assertEquals("广州云帕供应链管理有限公司", ex.payerName());
        assertEquals("广州数智云仓产业园运营管理有限公司", ex.payeeName());
        assertEquals("44050147010100001234", ex.payeeAccount());
        assertEquals(new BigDecimal("34983.86"), ex.amount());

        NoticeCandidate hit = new NoticeCandidate(
                10L, "DIPARK-202610-01", "广州云帕供应链管理有限公司", "水电/垃圾费", "2026-10",
                "广州数智云仓产业园运营管理有限公司",
                "户名：广州数智云仓产业园运营管理有限公司\n账号：44050147010100001234",
                Set.of("44050147010100001234"),
                new BigDecimal("34983.86")
        );
        List<CheckItem> okChecks = NoticeDocumentAiService.evaluateReceipt(hit, ex);
        assertTrue(okChecks.stream().allMatch(CheckItem::passed));

        // 金额差 0.01 元也必须拦截，交由人工核对
        NoticeCandidate wrongAmt = new NoticeCandidate(
                10L, "DIPARK-202610-01", "广州云帕供应链管理有限公司", "水电/垃圾费", "2026-10",
                "广州数智云仓产业园运营管理有限公司", "", Set.of("44050147010100001234"),
                new BigDecimal("34983.85")
        );
        assertFalse(NoticeDocumentAiService.evaluateReceipt(wrongAmt, ex).stream().allMatch(CheckItem::passed));

        // 收款账号不匹配必须拦截
        NoticeCandidate wrongAcc = new NoticeCandidate(
                10L, "DIPARK-202610-01", "广州云帕供应链管理有限公司", "水电/垃圾费", "2026-10",
                "广州数智云仓产业园运营管理有限公司", "", Set.of("44050147010100009999"),
                new BigDecimal("34983.86")
        );
        assertFalse(NoticeDocumentAiService.evaluateReceipt(wrongAcc, ex).stream().allMatch(CheckItem::passed));
    }

    @Test
    void invoiceParseAndStrictMatchWorksForShuzhiAndChangji() {
        String invoiceText = """
                电子发票（普通发票）
                发票号码：26442000000123456789
                购买方信息 名称：广州云帕供应链管理有限公司 销售方信息 名称：广州昌记物流有限公司
                价税合计（大写）玖万玖仟元整 （小写）¥99,000.00
                """;
        ExtractedFields ex = NoticeDocumentAiService.parseInvoiceText(invoiceText, "PDF_TEXT");
        assertEquals("广州云帕供应链管理有限公司", ex.buyerName());
        assertEquals("广州昌记物流有限公司", ex.sellerName());
        assertEquals(new BigDecimal("99000.00"), ex.taxInclusiveAmount());
        assertEquals("26442000000123456789", ex.invoiceNo());

        NoticeCandidate hit = new NoticeCandidate(
                20L, "DIPARK-ZJ-202610-01", "广州云帕供应链管理有限公司", "租金", "2026-10",
                "广州昌记物流有限公司", "", Set.of(),
                new BigDecimal("99000.00")
        );
        assertTrue(NoticeDocumentAiService.evaluateInvoice(hit, ex).stream().allMatch(CheckItem::passed));

        // 非数智云仓/昌记开具的发票必须拦截
        ExtractedFields foreignSeller = new ExtractedFields(
                null, null, null, null,
                "广州云帕供应链管理有限公司", "其他第三方有限公司", new BigDecimal("99000.00"), "12345678",
                null, null, "PDF_TEXT", null
        );
        assertFalse(NoticeDocumentAiService.evaluateInvoice(hit, foreignSeller).stream().allMatch(CheckItem::passed));
    }

    @Test
    void ocrSpacedTwoColumnBankReceiptParsesCleanly() {
        String ocrText = """
                银 行 电 子 回 单
                付 款 人                           收 款 人
                户 名 ： 广 州 云 帕 供 应 链 管 理 有 限 公 司   户 名 ： 广 州 市 昌 记 供 应 链 有 限 公 司
                账 号 ： 4400 1234 5678 9012                 账 号 ： 6600 7523 9348
                金 额 ： ¥ 99,000.00
                """;
        ExtractedFields ex = NoticeDocumentAiService.parseReceiptText(ocrText, "OCR");
        assertEquals("广州云帕供应链管理有限公司", ex.payerName());
        assertEquals("广州市昌记供应链有限公司", ex.payeeName());
        assertEquals("660075239348", ex.payeeAccount());
        assertEquals(new BigDecimal("99000.00"), ex.amount());
    }

    @Test
    void rapidOcrRecognizesRealIcbcReceiptImageWhenPresent() throws Exception {
        java.nio.file.Path sample = java.nio.file.Path.of(
                "C:/Users/27896/.gemini/antigravity/brain/b8db1729-839e-4646-97e6-1a92bfb60dc1/.user_uploaded/media_1795750657006_f2cc25c4.jpg");
        if (!java.nio.file.Files.isRegularFile(sample)) return;
        RapidOcrEngine engine = new RapidOcrEngine();
        String ocrText = engine.recognize(java.nio.file.Files.readAllBytes(sample), "jpg");
        System.out.println("=== RAPID OCR REAL ICBC OUTPUT ===\n" + ocrText + "\n=== END ===");
        ExtractedFields ex = NoticeDocumentAiService.parseReceiptText(ocrText, "RAPID_OCR");
        System.out.println("EXTRACTED = " + ex);
        assertEquals("广州昌泰供应链科技有限公司", ex.payerName());
        assertEquals("广州数智云仓产业园运营有限公司", ex.payeeName());
        assertEquals("44050129162500000277", ex.payeeAccount());
        assertEquals(new BigDecimal("9400.00"), ex.amount());
    }

    @Test
    void clearElfExecStackFlagClearsPtGnuStackXBit() throws Exception {
        // 构造最小 ELF64 little-endian 头 + 1 个 PT_GNU_STACK(p_flags=R|W|X=0x7) 程序头
        byte[] elf = new byte[64 + 56];
        elf[0] = 0x7F; elf[1] = 'E'; elf[2] = 'L'; elf[3] = 'F';
        elf[4] = 2; // ELF64
        elf[5] = 1; // little-endian
        java.nio.ByteBuffer bb = java.nio.ByteBuffer.wrap(elf).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        bb.putLong(32, 64L);          // e_phoff
        bb.putShort(54, (short) 56);  // e_phentsize
        bb.putShort(56, (short) 1);   // e_phnum
        bb.putInt(64, 0x6474e551);    // PT_GNU_STACK
        bb.putInt(68, 0x7);           // PF_R | PF_W | PF_X

        java.nio.file.Path tmp = java.nio.file.Files.createTempFile("elf-test-", ".so");
        try {
            java.nio.file.Files.write(tmp, elf);
            assertTrue(RapidOcrEngine.clearElfExecStackFlag(tmp));
            // 幂等：再次调用返回 false，且标志位已变为 PF_R | PF_W (0x6)
            assertFalse(RapidOcrEngine.clearElfExecStackFlag(tmp));
            byte[] after = java.nio.file.Files.readAllBytes(tmp);
            int flags = java.nio.ByteBuffer.wrap(after).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(68);
            assertEquals(0x6, flags);
        } finally {
            java.nio.file.Files.deleteIfExists(tmp);
        }
    }

    @Test
    void cleanExtractedNameStripsTwoColumnVerticalHeaderNoiseWithoutCorruptingValidNames() {
        // 实测场景：双栏回单右侧竖排「收款人」的「收」字落到付款人户名同行末尾
        assertEquals("广州好易点数字服务有限公司",
                NoticeDocumentAiService.cleanExtractedName("广州好易点数字服务有限公司 收"));
        assertEquals("广州好易点数字服务有限公司",
                NoticeDocumentAiService.cleanExtractedName("广州好易点数字服务有限公司收"));
        assertEquals("广州好易点数字服务有限公司",
                NoticeDocumentAiService.cleanExtractedName("广州好易点数字服务有限公司 | 收款"));
        assertEquals("广州好易点数字服务有限公司",
                NoticeDocumentAiService.cleanExtractedName("广州好易点数字服务有限公司 付 款"));
        // 正常企业名称（含「收」字在中间、或正常分公司/服务中心后缀）绝不能被误截断
        assertEquals("广州海收贸易有限公司",
                NoticeDocumentAiService.cleanExtractedName("广州海收贸易有限公司"));
        assertEquals("广州数智云仓产业园运营有限公司",
                NoticeDocumentAiService.cleanExtractedName("广州数智云仓产业园运营有限公司"));
        assertEquals("广州数智云仓产业园运营有限公司第一分公司",
                NoticeDocumentAiService.cleanExtractedName("广州数智云仓产业园运营有限公司第一分公司"));

        // 完整双栏 OCR 文本端到端测试
        String ocr = """
                户名   广州好易点数字服务有限公司   收   户名   广州数智云仓产业园运营有限公司
                账号   4400123456789012345   款   账号   44050129162500000277
                金额   ¥370.67
                """;
        ExtractedFields ex = NoticeDocumentAiService.parseReceiptText(ocr, "RAPID_OCR");
        assertEquals("广州好易点数字服务有限公司", ex.payerName());
        assertEquals("广州数智云仓产业园运营有限公司", ex.payeeName());
        assertEquals("44050129162500000277", ex.payeeAccount());
        assertEquals(new BigDecimal("370.67"), ex.amount());
    }

    @Test
    void abcMobileBankingReceiptWithWrappedPayeeLineParsesAllFourFieldsLocally() {
        String abcOcr = """
                中国农业银行
                AGRICULTURALBANK OF CHINA
                转账交易成功
                广州数智云仓产业园运营有限公司
                收款方户名
                限
                收款方账号   44050129162500000277
                金额   4,870.56
                交易时间   2026-11-2114:05:25
                付款方户名   广州鑫晨供应链有限公司
                付款方账号   44-085901040021657
                农行企业掌银APP
                """;
        ExtractedFields ex = NoticeDocumentAiService.parseReceiptText(abcOcr, "RAPID_OCR");
        assertEquals("广州鑫晨供应链有限公司", ex.payerName());
        assertEquals("广州数智云仓产业园运营有限公司", ex.payeeName());
        assertEquals("44050129162500000277", ex.payeeAccount());
        assertEquals(new BigDecimal("4870.56"), ex.amount());
    }

    @Test
    void wrappedMobileScreenshotAndMaskedAccountRecognizeCleanly() {
        String mobileScreenshot = """
                招商银行企业APP
                转账成功
                -4,009.79
                收款方   广州数智云仓产业园运营有
                限公司
                收款账户   4405****0277
                付款方   广东分享智联供应链管理有
                限公司
                """;
        NoticeCandidate hit = new NoticeCandidate(
                31L, "DIPARK-202610-07", "广东分享智联供应链管理有限公司", "水电/垃圾费", "2026-10",
                "广州数智云仓产业园运营有限公司",
                "户名：广州数智云仓产业园运营有限公司\n账号：44050129162500000277",
                Set.of("44050129162500000277"),
                new BigDecimal("4009.79")
        );
        ExtractedFields parsed = NoticeDocumentAiService.parseReceiptText(mobileScreenshot, "RAPID_OCR");
        ExtractedFields recovered = NoticeDocumentAiService.recoverReceiptFromCandidates(
                mobileScreenshot, List.of(hit), parsed);
        assertEquals("广东分享智联供应链管理有限公司", recovered.payerName());
        assertEquals("广州数智云仓产业园运营有限公司", recovered.payeeName());
        assertEquals("4405****0277", recovered.payeeAccount());
        assertEquals(new BigDecimal("4009.79"), recovered.amount());
        assertTrue(NoticeDocumentAiService.evaluateReceipt(hit, recovered).stream().allMatch(CheckItem::passed));
    }

    @Test
    void invoiceVerificationCrossChecksAgainstReceiptReceivedAmount() {
        NoticeCandidate withReceipt = new NoticeCandidate(
                40L, "DIPARK-202610-06", "广州鑫晨供应链有限公司", "水电/垃圾费", "2026-10",
                "广州数智云仓产业园运营有限公司", "", Set.of(),
                new BigDecimal("4870.58"), new BigDecimal("4870.56")
        );
        // 发票金额等于通知单(4870.58)，但与回执实收(4870.56)不一致 → 必须拦截并标出「发票与回执实收」失败
        ExtractedFields inv = new ExtractedFields(
                null, null, null, null,
                "广州鑫晨供应链有限公司", "广州数智云仓产业园运营有限公司",
                new BigDecimal("4870.58"), "26442000000999888777",
                null, null, "PDF_TEXT", null
        );
        List<CheckItem> checks = NoticeDocumentAiService.evaluateInvoice(withReceipt, inv);
        assertEquals(4, checks.size());
        assertFalse(checks.stream().allMatch(CheckItem::passed));
        assertTrue(checks.stream().anyMatch(c -> "发票与回执实收".equals(c.label()) && !c.passed()));

        // 当通知单、回执实收、发票金额三者一致时全部通过
        NoticeCandidate matchingReceipt = new NoticeCandidate(
                40L, "DIPARK-202610-06", "广州鑫晨供应链有限公司", "水电/垃圾费", "2026-10",
                "广州数智云仓产业园运营有限公司", "", Set.of(),
                new BigDecimal("4870.58"), new BigDecimal("4870.58")
        );
        List<CheckItem> ok = NoticeDocumentAiService.evaluateInvoice(matchingReceipt, inv);
        assertEquals(4, ok.size());
        assertTrue(ok.stream().allMatch(CheckItem::passed));
    }

    @Test
    void buildStandardFileNameFormatsMonthTenantCategoryDocAndAmount() {
        assertEquals("2026年11月_广东分享智联供应链管理有限公司_租金回执_56400.00元.jpg",
                NoticeDocumentAiService.buildStandardFileName("2026-11", "广东分享智联供应链管理有限公司", "租金", "回执",
                        new BigDecimal("56400.00"), "IMG_9981.JPG"));
        assertEquals("2026年10月_广州云帕供应链管理有限公司_水电垃圾费发票_34983.86元.pdf",
                NoticeDocumentAiService.buildStandardFileName("2026-10", "广州云帕供应链管理有限公司", "水电/垃圾费", "发票",
                        new BigDecimal("34983.86"), "fp-001.pdf"));
        assertEquals("保证金_广州昌泰供应链科技有限公司_物业保证金回执_18800.00元.png",
                NoticeDocumentAiService.buildStandardFileName("保证金", "广州昌泰供应链科技有限公司", "物业保证金", "回执",
                        new BigDecimal("18800"), "wechat.png"));
    }

    @Test
    void cmbMobilePaymentScreenshotAndChineseUpperAmountParseCleanly() {
        String cmbOcr = """
                14:09   三
                详情   B
                网银支付
                ￥56,400.00
                伍万陆仟肆佰元整
                广东分享智联供应链管理有限公司
                付   1209********002   Y
                招商银行
                广州市昌记供应链有限公司
                收   6600********
                中国银行股份有限公司广州花都文旅城支行
                当前状态银行处理中   展开业务流程
                详情
                支付金额   人民币56,400.00
                用途   房租
                """;
        ExtractedFields ex = NoticeDocumentAiService.parseReceiptText(cmbOcr, "RAPID_OCR");
        assertEquals("广东分享智联供应链管理有限公司", ex.payerName());
        assertEquals("广州市昌记供应链有限公司", ex.payeeName());
        assertEquals("6600********", ex.payeeAccount());
        assertEquals(new BigDecimal("56400.00"), ex.amount());

        NoticeCandidate hit = new NoticeCandidate(
                99L, "DIPARK-ZJ-202612-01", "广东分享智联供应链管理有限公司", "租金", "2026-12",
                "广州市昌记供应链有限公司",
                "户名：广州市昌记供应链有限公司\n账号：660075239348",
                Set.of("660075239348"),
                new BigDecimal("56400.00")
        );
        List<CheckItem> checks = NoticeDocumentAiService.evaluateReceipt(hit, ex);
        assertTrue(checks.stream().allMatch(CheckItem::passed), "All 4 CMB checks should pass: " + checks);

        // 大写金额兜底测试（当阿拉伯数字被遮挡或 OCR 漏识别时）
        String upperOnly = """
                转账详情
                付款人名称：广东分享智联供应链管理有限公司
                收款人名称：广州市昌记供应链有限公司
                收款人账号：6600********
                大写：伍万陆仟肆佰元整
                """;
        ExtractedFields exUpper = NoticeDocumentAiService.parseReceiptText(upperOnly, "RAPID_OCR");
        assertEquals(new BigDecimal("56400.00"), exUpper.amount());
    }

    @Test
    void rapidOcrInspectCmbMobilePaymentImageWhenPresent() throws Exception {
        java.nio.file.Path sample = java.nio.file.Path.of(
                "C:/Users/27896/.gemini/antigravity/brain/b8db1729-839e-4646-97e6-1a92bfb60dc1/.user_uploaded/media_1796713757205_df9c41e4.jpg");
        if (!java.nio.file.Files.isRegularFile(sample)) return;
        RapidOcrEngine engine = new RapidOcrEngine();
        String ocrText = engine.recognize(java.nio.file.Files.readAllBytes(sample), "jpg");
        ExtractedFields ex = NoticeDocumentAiService.parseReceiptText(ocrText, "RAPID_OCR");
        assertEquals("广东分享智联供应链管理有限公司", ex.payerName());
        assertEquals("广州市昌记供应链有限公司", ex.payeeName());
        assertEquals("6600********", ex.payeeAccount());
        assertEquals(new BigDecimal("56400.00"), ex.amount());
        NoticeCandidate hit = new NoticeCandidate(
                99L, "DIPARK-ZJ-202612-01", "广东分享智联供应链管理有限公司", "租金", "2026-12",
                "广州市昌记供应链有限公司",
                "户名：广州市昌记供应链有限公司\n账号：660075239348",
                Set.of("660075239348"),
                new BigDecimal("56400.00")
        );
        assertTrue(NoticeDocumentAiService.evaluateReceipt(hit, ex).stream().allMatch(CheckItem::passed));
    }
}
