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
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblBorders;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblCellMar;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblGrid;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblWidth;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTcPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STBorder;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STMerge;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STTblWidth;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STVerticalJc;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 合同规范 Word(.docx) 生成器：
 * 还原园区《租赁合同》A4 标准公文排版，包括居中加粗标题、加粗条款序号、
 * 填充字段下划线、标准三行三列合并表头租金表及甲乙双方签章区。
 */
@Service
public class ContractDocxExportService {

    private static final String FONT_FAMILY = "宋体";
    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\{\\{\\s*([a-zA-Z0-9_]+)\\s*}}");
    private static final Pattern ARTICLE_HEAD_PATTERN = Pattern.compile("^(第[一二三四五六七八九十百]+条)(\\s*)(.*)$");
    private static final Set<String> NO_UNDERLINE_KEYS = Set.of("signDateCn", "lessorLegalRep", "lessorPhone", "contactName", "idCardNo", "contactPhone");

    /**
     * 导出规范 .docx 字节流。
     *
     * @param sourceText 合同模板正文（含 {{占位符}}）或已手工调整后的正文
     * @param vars       合同变量字典（用于替换占位符、下划线渲染及填充 [[租金表]]）
     */
    public byte[] exportDocx(String sourceText, Map<String, String> vars) throws IOException {
        String text = StringUtils.hasText(sourceText) ? sourceText : ContractTemplateRenderService.STANDARD_LEASE_TEMPLATE;
        Map<String, String> safeVars = vars == null ? Map.of() : vars;

        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            configurePageA4(doc);

            String[] lines = text.replace("\r\n", "\n").replace("\r", "\n").split("\n", -1);
            boolean titleRendered = false;

            for (String rawLine : lines) {
                String trimmed = rawLine == null ? "" : rawLine.trim();

                if (ContractTemplateRenderService.RENT_TABLE_TOKEN.equals(trimmed)) {
                    appendRentTable(doc, safeVars);
                    continue;
                }

                if (!titleRendered && StringUtils.hasText(trimmed)) {
                    titleRendered = true;
                    XWPFParagraph tp = doc.createParagraph();
                    tp.setAlignment(ParagraphAlignment.CENTER);
                    tp.setSpacingAfter(220);
                    tp.setSpacingLineRule(org.apache.poi.xwpf.usermodel.LineSpacingRule.AUTO);
                    String resolvedTitle = replacePlain(trimmed, safeVars);
                    XWPFRun tr = tp.createRun();
                    styleRun(tr, 18, true, false);
                    tr.setText(resolvedTitle);
                    continue;
                }

                XWPFParagraph p = doc.createParagraph();
                p.setSpacingAfter(80);
                p.setSpacingBetween(1.35);

                if (!StringUtils.hasText(trimmed)) {
                    continue;
                }

                Matcher articleMatcher = ARTICLE_HEAD_PATTERN.matcher(rawLine);
                if (articleMatcher.matches()) {
                    XWPFRun headRun = p.createRun();
                    styleRun(headRun, 14, true, false);
                    headRun.setText(articleMatcher.group(1));

                    String sep = articleMatcher.group(2);
                    String rest = articleMatcher.group(3);
                    if (StringUtils.hasText(sep) || StringUtils.hasText(rest)) {
                        appendRichRuns(p, (sep.isEmpty() ? "  " : sep) + rest, safeVars);
                    }
                } else {
                    appendRichRuns(p, rawLine, safeVars);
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
                styleRun(normal, 14, false, false);
                normal.setText(line.substring(cursor, m.start()));
            }
            String key = m.group(1);
            String val = vars.getOrDefault(key, "");
            boolean underline = !NO_UNDERLINE_KEYS.contains(key);
            XWPFRun valRun = p.createRun();
            styleRun(valRun, 14, false, underline);
            if (underline) {
                String padded = StringUtils.hasText(val) ? (" " + val.trim() + " ") : "        ";
                valRun.setText(padded);
            } else {
                valRun.setText(val == null ? "" : val);
            }
            cursor = m.end();
        }
        if (!foundAny) {
            XWPFRun normal = p.createRun();
            styleRun(normal, 14, false, false);
            normal.setText(line);
        } else if (cursor < line.length()) {
            XWPFRun tail = p.createRun();
            styleRun(tail, 14, false, false);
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
        setBorder(borders.isSetTop() ? borders.getTop() : borders.addNewTop());
        setBorder(borders.isSetBottom() ? borders.getBottom() : borders.addNewBottom());
        setBorder(borders.isSetLeft() ? borders.getLeft() : borders.addNewLeft());
        setBorder(borders.isSetRight() ? borders.getRight() : borders.addNewRight());
        setBorder(borders.isSetInsideH() ? borders.getInsideH() : borders.addNewInsideH());
        setBorder(borders.isSetInsideV() ? borders.getInsideV() : borders.addNewInsideV());

        CTTblCellMar cellMar = tblPr.isSetTblCellMar() ? tblPr.getTblCellMar() : tblPr.addNewTblCellMar();
        setCellMargin(cellMar);

        int[] colWidths = {4400, 1800, 3000};
        CTTblGrid grid = table.getCTTbl().getTblGrid();
        if (grid == null) grid = table.getCTTbl().addNewTblGrid();
        while (grid.sizeOfGridColArray() > 0) grid.removeGridCol(0);
        for (int w : colWidths) {
            grid.addNewGridCol().setW(BigInteger.valueOf(w));
        }

        // Row 0: 租赁期限(纵向合并) | 月租金额（币种：人民币）元(横向合并两列)
        XWPFTableRow r0 = table.getRow(0);
        r0.setHeight(420);
        setCellWidth(r0.getCell(0), colWidths[0]);
        setVMerge(r0.getCell(0), STMerge.RESTART);
        setCellText(r0.getCell(0), "租赁期限", 13, false);

        setCellWidth(r0.getCell(1), colWidths[1] + colWidths[2]);
        setGridSpan(r0.getCell(1), 2);
        setCellText(r0.getCell(1), "月租金额（币种：人民币）元", 13, false);
        r0.getCtRow().removeTc(2);

        // Row 1: (纵向续合并) | 小写 | 大写
        XWPFTableRow r1 = table.getRow(1);
        r1.setHeight(380);
        setCellWidth(r1.getCell(0), colWidths[0]);
        setVMerge(r1.getCell(0), STMerge.CONTINUE);
        setCellText(r1.getCell(0), "", 13, false);

        setCellWidth(r1.getCell(1), colWidths[1]);
        setCellText(r1.getCell(1), "小写", 13, false);

        setCellWidth(r1.getCell(2), colWidths[2]);
        setCellText(r1.getCell(2), "大写", 13, false);

        // Row 2: 实际起止日期 | 小写租金 | 大写租金
        XWPFTableRow r2 = table.getRow(2);
        r2.setHeight(480);
        setCellWidth(r2.getCell(0), colWidths[0]);
        setCellText(r2.getCell(0), vars.getOrDefault("leasePeriod", ""), 13, false);

        setCellWidth(r2.getCell(1), colWidths[1]);
        setCellText(r2.getCell(1), vars.getOrDefault("monthlyRent", ""), 13, false);

        setCellWidth(r2.getCell(2), colWidths[2]);
        setCellText(r2.getCell(2), vars.getOrDefault("monthlyRentUpper", ""), 13, false);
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

    private static void styleRun(XWPFRun run, int fontSizePt, boolean bold, boolean underline) {
        run.setFontFamily(FONT_FAMILY);
        run.setFontSize(fontSizePt);
        run.setBold(bold);
        if (underline) {
            run.setUnderline(UnderlinePatterns.SINGLE);
        }
        CTRPr rPr = run.getCTR().isSetRPr() ? run.getCTR().getRPr() : run.getCTR().addNewRPr();
        CTFonts fonts = rPr.sizeOfRFontsArray() > 0 ? rPr.getRFontsArray(0) : rPr.addNewRFonts();
        fonts.setAscii(FONT_FAMILY);
        fonts.setHAnsi(FONT_FAMILY);
        fonts.setEastAsia(FONT_FAMILY);
        fonts.setCs(FONT_FAMILY);
    }

    private static void setBorder(CTBorder b) {
        b.setVal(STBorder.SINGLE);
        b.setSz(BigInteger.valueOf(6));
        b.setSpace(BigInteger.ZERO);
        b.setColor("000000");
    }

    private static void setCellMargin(CTTblCellMar mar) {
        (mar.isSetTop() ? mar.getTop() : mar.addNewTop()).setW(BigInteger.valueOf(80));
        (mar.isSetBottom() ? mar.getBottom() : mar.addNewBottom()).setW(BigInteger.valueOf(80));
        (mar.isSetLeft() ? mar.getLeft() : mar.addNewLeft()).setW(BigInteger.valueOf(120));
        (mar.isSetRight() ? mar.getRight() : mar.addNewRight()).setW(BigInteger.valueOf(120));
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
        styleRun(r, fontSizePt, bold, false);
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
