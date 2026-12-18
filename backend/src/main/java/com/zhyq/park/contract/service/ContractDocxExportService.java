package com.zhyq.park.contract.service;

import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.TableRowAlign;
import org.apache.poi.xwpf.usermodel.UnderlinePatterns;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTBorder;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTFonts;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageMar;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageSz;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSectPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTShd;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblBorders;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblCellMar;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblGrid;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblWidth;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTcPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STBorder;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STMerge;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STShd;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STTblWidth;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STVerticalJc;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 合同规范 Word(.docx) 生成器：
 * 采用标准公文/合同 A4 排版（页眉合同号、居中主标题、首行缩进两字符+两端对齐正文、
 * 加粗条款序号、浅灰表头 3×3 租金表、以及支持个人/公司自动切换的无边框左右双栏签章区）。
 */
@Service
public class ContractDocxExportService {

    private static final String FONT_BODY = "宋体";
    private static final String FONT_TITLE = "黑体";
    private static final int BODY_FONT_PT = 13;
    private static final int FIRST_LINE_INDENT_TWIPS = 520; // 2 个 13pt 汉字宽度
    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\{\\{\\s*([a-zA-Z0-9_]+)\\s*}}");
    private static final Pattern ARTICLE_HEAD_PATTERN = Pattern.compile("^(第[一二三四五六七八九十百]+条)(\\s*)(.*)$");
    private static final Set<String> NO_UNDERLINE_KEYS = Set.of(
            "signDateCn", "lessorLegalRep", "lessorPhone", "contactName", "idCardNo", "contactPhone", "creditCode"
    );

    public byte[] exportDocx(String sourceText, Map<String, String> vars) throws IOException {
        String text = StringUtils.hasText(sourceText) ? sourceText : ContractTemplateRenderService.STANDARD_LEASE_TEMPLATE;
        Map<String, String> safeVars = vars == null ? Map.of() : vars;

        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            configurePageA4(doc);

            // 顶部右对齐合同编号（如有）
            String contractNo = safeVars.getOrDefault("contractNo", "").trim();
            if (StringUtils.hasText(contractNo)) {
                XWPFParagraph noP = doc.createParagraph();
                noP.setAlignment(ParagraphAlignment.RIGHT);
                noP.setSpacingAfter(80);
                XWPFRun noRun = noP.createRun();
                styleRun(noRun, FONT_BODY, 10, false, false, "555555");
                noRun.setText("合同编号：" + contractNo);
            }

            String[] lines = text.replace("\r\n", "\n").replace("\r", "\n").split("\n", -1);
            boolean titleRendered = false;

            for (String rawLine : lines) {
                String trimmed = rawLine == null ? "" : rawLine.trim();

                if (ContractTemplateRenderService.RENT_TABLE_TOKEN.equals(trimmed)) {
                    appendRentTable(doc, safeVars);
                    continue;
                }

                if (ContractTemplateRenderService.SIGNATURE_BLOCK_TOKEN.equals(trimmed)) {
                    appendSignatureBlock(doc, safeVars);
                    continue;
                }

                if (!titleRendered && StringUtils.hasText(trimmed)) {
                    titleRendered = true;
                    XWPFParagraph tp = doc.createParagraph();
                    tp.setAlignment(ParagraphAlignment.CENTER);
                    tp.setSpacingBefore(60);
                    tp.setSpacingAfter(260);
                    String resolvedTitle = replacePlain(trimmed, safeVars);
                    String spacedTitle = resolvedTitle.length() <= 6
                            ? String.join("  ", resolvedTitle.split(""))
                            : resolvedTitle;
                    XWPFRun tr = tp.createRun();
                    styleRun(tr, FONT_TITLE, 20, true, false, "111111");
                    tr.setText(spacedTitle);
                    continue;
                }

                if (!StringUtils.hasText(trimmed)) {
                    XWPFParagraph sp = doc.createParagraph();
                    sp.setSpacingAfter(60);
                    continue;
                }

                XWPFParagraph p = doc.createParagraph();
                p.setAlignment(ParagraphAlignment.BOTH);
                p.setIndentationFirstLine(FIRST_LINE_INDENT_TWIPS);
                p.setSpacingAfter(80);
                p.setSpacingBetween(1.45);

                Matcher articleMatcher = ARTICLE_HEAD_PATTERN.matcher(trimmed);
                if (articleMatcher.matches()) {
                    p.setSpacingBefore(120);
                    XWPFRun headRun = p.createRun();
                    styleRun(headRun, FONT_BODY, BODY_FONT_PT, true, false, "111111");
                    headRun.setText(articleMatcher.group(1));

                    String rest = articleMatcher.group(3);
                    if (StringUtils.hasText(rest)) {
                        appendRichRuns(p, "  " + rest, safeVars);
                    }
                } else {
                    appendRichRuns(p, trimmed, safeVars);
                }
            }

            doc.write(out);
            return out.toByteArray();
        }
    }

    private void appendRichRuns(XWPFParagraph p, String line, Map<String, String> vars) {
        Matcher m = PLACEHOLDER_PATTERN.matcher(line);
        int cursor = 0;
        boolean foundAny = false;
        while (m.find()) {
            foundAny = true;
            if (m.start() > cursor) {
                XWPFRun normal = p.createRun();
                styleRun(normal, FONT_BODY, BODY_FONT_PT, false, false, "111111");
                normal.setText(line.substring(cursor, m.start()));
            }
            String key = m.group(1);
            String val = vars.getOrDefault(key, "");
            boolean underline = !NO_UNDERLINE_KEYS.contains(key);
            XWPFRun valRun = p.createRun();
            styleRun(valRun, FONT_BODY, BODY_FONT_PT, false, underline, "111111");
            if (underline) {
                String padded = StringUtils.hasText(val) ? ("  " + val.trim() + "  ") : "            ";
                valRun.setText(padded);
            } else {
                valRun.setText(val == null ? "" : val);
            }
            cursor = m.end();
        }
        if (!foundAny) {
            XWPFRun normal = p.createRun();
            styleRun(normal, FONT_BODY, BODY_FONT_PT, false, false, "111111");
            normal.setText(line);
        } else if (cursor < line.length()) {
            XWPFRun tail = p.createRun();
            styleRun(tail, FONT_BODY, BODY_FONT_PT, false, false, "111111");
            tail.setText(line.substring(cursor));
        }
    }

    private void appendRentTable(XWPFDocument doc, Map<String, String> vars) {
        XWPFTable table = doc.createTable(3, 3);
        table.setTableAlignment(TableRowAlign.CENTER);

        CTTblPr tblPr = table.getCTTbl().getTblPr();
        if (tblPr == null) tblPr = table.getCTTbl().addNewTblPr();
        CTTblWidth tblW = tblPr.isSetTblW() ? tblPr.getTblW() : tblPr.addNewTblW();
        tblW.setType(STTblWidth.DXA);
        tblW.setW(BigInteger.valueOf(9200));

        CTTblBorders borders = tblPr.isSetTblBorders() ? tblPr.getTblBorders() : tblPr.addNewTblBorders();
        setBorder(borders.isSetTop() ? borders.getTop() : borders.addNewTop(), "222222");
        setBorder(borders.isSetBottom() ? borders.getBottom() : borders.addNewBottom(), "222222");
        setBorder(borders.isSetLeft() ? borders.getLeft() : borders.addNewLeft(), "222222");
        setBorder(borders.isSetRight() ? borders.getRight() : borders.addNewRight(), "222222");
        setBorder(borders.isSetInsideH() ? borders.getInsideH() : borders.addNewInsideH(), "222222");
        setBorder(borders.isSetInsideV() ? borders.getInsideV() : borders.addNewInsideV(), "222222");

        CTTblCellMar cellMar = tblPr.isSetTblCellMar() ? tblPr.getTblCellMar() : tblPr.addNewTblCellMar();
        setCellMargin(cellMar, 100, 140);

        int[] colWidths = {4400, 1800, 3000};
        setGridCols(table, colWidths);

        // Row 0: 表头（浅灰底加粗）
        XWPFTableRow r0 = table.getRow(0);
        r0.setHeight(460);
        r0.setCantSplitRow(true);
        setCellWidth(r0.getCell(0), colWidths[0]);
        setCellShading(r0.getCell(0), "F3F4F6");
        setVMerge(r0.getCell(0), STMerge.RESTART);
        setCellText(r0.getCell(0), "租赁期限", 12, true);

        setCellWidth(r0.getCell(1), colWidths[1] + colWidths[2]);
        setCellShading(r0.getCell(1), "F3F4F6");
        setGridSpan(r0.getCell(1), 2);
        setCellText(r0.getCell(1), "月租金额（币种：人民币）元", 12, true);
        r0.getCtRow().removeTc(2);

        // Row 1: 子表头
        XWPFTableRow r1 = table.getRow(1);
        r1.setHeight(400);
        r1.setCantSplitRow(true);
        setCellWidth(r1.getCell(0), colWidths[0]);
        setCellShading(r1.getCell(0), "F3F4F6");
        setVMerge(r1.getCell(0), STMerge.CONTINUE);
        setCellText(r1.getCell(0), "", 12, true);

        setCellWidth(r1.getCell(1), colWidths[1]);
        setCellShading(r1.getCell(1), "F3F4F6");
        setCellText(r1.getCell(1), "小写", 12, true);

        setCellWidth(r1.getCell(2), colWidths[2]);
        setCellShading(r1.getCell(2), "F3F4F6");
        setCellText(r1.getCell(2), "大写", 12, true);

        // Row 2: 填充数据行
        XWPFTableRow r2 = table.getRow(2);
        r2.setHeight(520);
        r2.setCantSplitRow(true);
        setCellWidth(r2.getCell(0), colWidths[0]);
        setCellText(r2.getCell(0), vars.getOrDefault("leasePeriod", ""), 12, false);

        setCellWidth(r2.getCell(1), colWidths[1]);
        setCellText(r2.getCell(1), vars.getOrDefault("monthlyRent", ""), 12, false);

        setCellWidth(r2.getCell(2), colWidths[2]);
        setCellText(r2.getCell(2), vars.getOrDefault("monthlyRentUpper", ""), 12, false);

        // 表后留白
        XWPFParagraph afterTbl = doc.createParagraph();
        afterTbl.setSpacingAfter(60);
    }

    /** 正规无边框左右双栏签章区：左侧甲方、右侧乙方（自动区分个人/公司） */
    private void appendSignatureBlock(XWPFDocument doc, Map<String, String> vars) {
        // 顶部留白 + 细分隔线
        XWPFParagraph divider = doc.createParagraph();
        divider.setSpacingBefore(220);
        divider.setSpacingAfter(140);
        divider.setBorderBottom(org.apache.poi.xwpf.usermodel.Borders.SINGLE);

        boolean isCompany = ContractTemplateRenderService.LESSEE_COMPANY
                .equalsIgnoreCase(vars.getOrDefault("lesseeType", ContractTemplateRenderService.LESSEE_PERSONAL));

        List<String[]> leftRows = List.of(
                new String[]{"甲方（签章）：", vars.getOrDefault("lessorName", "")},
                new String[]{"法定代表人：", vars.getOrDefault("lessorLegalRep", "")},
                new String[]{"联系电话：", vars.getOrDefault("lessorPhone", "")},
                new String[]{"日期：", vars.getOrDefault("signDateCn", "    年    月    日")}
        );

        List<String[]> rightRows = isCompany
                ? List.of(
                        new String[]{"乙方（公司名称）：", vars.getOrDefault("lesseeName", "")},
                        new String[]{"统一社会信用代码：", vars.getOrDefault("creditCode", "")},
                        new String[]{"法定代表人：", vars.getOrDefault("contactName", "")},
                        new String[]{"联系电话：", vars.getOrDefault("contactPhone", "")},
                        new String[]{"日期：", vars.getOrDefault("signDateCn", "    年    月    日")}
                )
                : List.of(
                        new String[]{"乙方（姓名）：", vars.getOrDefault("lesseeName", "")},
                        new String[]{"身份证号：", vars.getOrDefault("idCardNo", "")},
                        new String[]{"联系电话：", vars.getOrDefault("contactPhone", "")},
                        new String[]{"日期：", vars.getOrDefault("signDateCn", "    年    月    日")}
                );

        XWPFTable table = doc.createTable(1, 2);
        table.setTableAlignment(TableRowAlign.CENTER);

        CTTblPr tblPr = table.getCTTbl().getTblPr();
        if (tblPr == null) tblPr = table.getCTTbl().addNewTblPr();
        CTTblWidth tblW = tblPr.isSetTblW() ? tblPr.getTblW() : tblPr.addNewTblW();
        tblW.setType(STTblWidth.DXA);
        tblW.setW(BigInteger.valueOf(9200));

        // 无边框
        CTTblBorders borders = tblPr.isSetTblBorders() ? tblPr.getTblBorders() : tblPr.addNewTblBorders();
        clearBorder(borders.isSetTop() ? borders.getTop() : borders.addNewTop());
        clearBorder(borders.isSetBottom() ? borders.getBottom() : borders.addNewBottom());
        clearBorder(borders.isSetLeft() ? borders.getLeft() : borders.addNewLeft());
        clearBorder(borders.isSetRight() ? borders.getRight() : borders.addNewRight());
        clearBorder(borders.isSetInsideH() ? borders.getInsideH() : borders.addNewInsideH());
        clearBorder(borders.isSetInsideV() ? borders.getInsideV() : borders.addNewInsideV());

        CTTblCellMar cellMar = tblPr.isSetTblCellMar() ? tblPr.getTblCellMar() : tblPr.addNewTblCellMar();
        setCellMargin(cellMar, 60, 100);
        setGridCols(table, new int[]{4600, 4600});

        XWPFTableRow row = table.getRow(0);
        row.setCantSplitRow(true);
        fillSignatureColumn(row.getCell(0), 4600, leftRows);
        fillSignatureColumn(row.getCell(1), 4600, rightRows);
    }

    private void fillSignatureColumn(XWPFTableCell cell, int widthTwips, List<String[]> rows) {
        CTTcPr tcPr = cell.getCTTc().isSetTcPr() ? cell.getCTTc().getTcPr() : cell.getCTTc().addNewTcPr();
        CTTblWidth w = tcPr.isSetTcW() ? tcPr.getTcW() : tcPr.addNewTcW();
        w.setType(STTblWidth.DXA);
        w.setW(BigInteger.valueOf(widthTwips));
        (tcPr.isSetVAlign() ? tcPr.getVAlign() : tcPr.addNewVAlign()).setVal(STVerticalJc.TOP);

        for (int i = 0; i < rows.size(); i++) {
            XWPFParagraph p = (i == 0 && !cell.getParagraphs().isEmpty())
                    ? cell.getParagraphs().get(0)
                    : cell.addParagraph();
            p.setAlignment(ParagraphAlignment.LEFT);
            p.setSpacingBefore(i == 0 ? 40 : 120);
            p.setSpacingAfter(60);
            p.setSpacingBetween(1.4);

            String label = rows.get(i)[0];
            String value = rows.get(i)[1];
            boolean isDate = label.startsWith("日期");

            XWPFRun lr = p.createRun();
            styleRun(lr, FONT_BODY, 12, i == 0, false, "111111");
            lr.setText(label);

            XWPFRun vr = p.createRun();
            if (isDate) {
                styleRun(vr, FONT_BODY, 12, false, false, "111111");
                vr.setText(StringUtils.hasText(value) ? value : "    年    月    日");
            } else if (StringUtils.hasText(value)) {
                styleRun(vr, FONT_BODY, 12, false, true, "111111");
                vr.setText(" " + value.trim() + " ");
            } else {
                styleRun(vr, FONT_BODY, 12, false, true, "111111");
                vr.setText("                ");
            }
        }
    }

    private static void configurePageA4(XWPFDocument doc) {
        CTSectPr sectPr = doc.getDocument().getBody().isSetSectPr()
                ? doc.getDocument().getBody().getSectPr()
                : doc.getDocument().getBody().addNewSectPr();
        CTPageSz pgSz = sectPr.isSetPgSz() ? sectPr.getPgSz() : sectPr.addNewPgSz();
        pgSz.setW(BigInteger.valueOf(11906));
        pgSz.setH(BigInteger.valueOf(16838));

        CTPageMar pgMar = sectPr.isSetPgMar() ? sectPr.getPgMar() : sectPr.addNewPgMar();
        pgMar.setTop(BigInteger.valueOf(1247));
        pgMar.setBottom(BigInteger.valueOf(1247));
        pgMar.setLeft(BigInteger.valueOf(1350));
        pgMar.setRight(BigInteger.valueOf(1350));
    }

    private static void styleRun(XWPFRun run, String fontFamily, int fontSizePt, boolean bold, boolean underline, String colorHex) {
        run.setFontFamily(fontFamily);
        run.setFontSize(fontSizePt);
        run.setBold(bold);
        if (StringUtils.hasText(colorHex)) {
            run.setColor(colorHex);
        }
        if (underline) {
            run.setUnderline(UnderlinePatterns.SINGLE);
        }
        CTRPr rPr = run.getCTR().isSetRPr() ? run.getCTR().getRPr() : run.getCTR().addNewRPr();
        CTFonts fonts = rPr.sizeOfRFontsArray() > 0 ? rPr.getRFontsArray(0) : rPr.addNewRFonts();
        fonts.setAscii(fontFamily);
        fonts.setHAnsi(fontFamily);
        fonts.setEastAsia(fontFamily);
        fonts.setCs(fontFamily);
    }

    private static void setBorder(CTBorder b, String colorHex) {
        b.setVal(STBorder.SINGLE);
        b.setSz(BigInteger.valueOf(6));
        b.setSpace(BigInteger.ZERO);
        b.setColor(colorHex);
    }

    private static void clearBorder(CTBorder b) {
        b.setVal(STBorder.NONE);
        b.setSz(BigInteger.ZERO);
        b.setSpace(BigInteger.ZERO);
        b.setColor("auto");
    }

    private static void setGridCols(XWPFTable table, int[] colWidths) {
        CTTblGrid grid = table.getCTTbl().getTblGrid();
        if (grid == null) grid = table.getCTTbl().addNewTblGrid();
        while (grid.sizeOfGridColArray() > 0) grid.removeGridCol(0);
        for (int w : colWidths) {
            grid.addNewGridCol().setW(BigInteger.valueOf(w));
        }
    }

    private static void setCellMargin(CTTblCellMar mar, int vTwips, int hTwips) {
        (mar.isSetTop() ? mar.getTop() : mar.addNewTop()).setW(BigInteger.valueOf(vTwips));
        (mar.isSetBottom() ? mar.getBottom() : mar.addNewBottom()).setW(BigInteger.valueOf(vTwips));
        (mar.isSetLeft() ? mar.getLeft() : mar.addNewLeft()).setW(BigInteger.valueOf(hTwips));
        (mar.isSetRight() ? mar.getRight() : mar.addNewRight()).setW(BigInteger.valueOf(hTwips));
    }

    private static void setCellShading(XWPFTableCell cell, String fillHex) {
        CTTcPr tcPr = cell.getCTTc().isSetTcPr() ? cell.getCTTc().getTcPr() : cell.getCTTc().addNewTcPr();
        CTShd shd = tcPr.isSetShd() ? tcPr.getShd() : tcPr.addNewShd();
        shd.setVal(STShd.CLEAR);
        shd.setColor("auto");
        shd.setFill(fillHex);
    }

    private static void setCellWidth(XWPFTableCell cell, int widthTwips) {
        CTTcPr tcPr = cell.getCTTc().isSetTcPr() ? cell.getCTTc().getTcPr() : cell.getCTTc().addNewTcPr();
        CTTblWidth w = tcPr.isSetTcW() ? tcPr.getTcW() : tcPr.addNewTcW();
        w.setType(STTblWidth.DXA);
        w.setW(BigInteger.valueOf(widthTwips));
        (tcPr.isSetVAlign() ? tcPr.getVAlign() : tcPr.addNewVAlign()).setVal(STVerticalJc.CENTER);
    }

    private static void setVMerge(XWPFTableCell cell, STMerge.Enum val) {
        CTTcPr tcPr = cell.getCTTc().isSetTcPr() ? cell.getCTTc().getTcPr() : cell.getCTTc().addNewTcPr();
        (tcPr.isSetVMerge() ? tcPr.getVMerge() : tcPr.addNewVMerge()).setVal(val);
    }

    private static void setGridSpan(XWPFTableCell cell, int span) {
        CTTcPr tcPr = cell.getCTTc().isSetTcPr() ? cell.getCTTc().getTcPr() : cell.getCTTc().addNewTcPr();
        (tcPr.isSetGridSpan() ? tcPr.getGridSpan() : tcPr.addNewGridSpan()).setVal(BigInteger.valueOf(span));
    }

    private static void setCellText(XWPFTableCell cell, String text, int fontSizePt, boolean bold) {
        XWPFParagraph p = cell.getParagraphs().isEmpty() ? cell.addParagraph() : cell.getParagraphs().get(0);
        p.setAlignment(ParagraphAlignment.CENTER);
        p.setSpacingAfter(0);
        p.setSpacingBefore(0);
        XWPFRun r = p.createRun();
        styleRun(r, FONT_BODY, fontSizePt, bold, false, "111111");
        r.setText(text == null ? "" : text);
    }

    private static String replacePlain(String s, Map<String, String> vars) {
        Matcher m = PLACEHOLDER_PATTERN.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String val = vars.getOrDefault(m.group(1), "");
            m.appendReplacement(sb, Matcher.quoteReplacement(val == null ? "" : val));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
