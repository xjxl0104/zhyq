package com.zhyq.park.contract.service;

import com.zhyq.park.contract.entity.Contract;
import com.zhyq.park.contract.entity.ParkContractTemplate;
import com.zhyq.park.contract.entity.SimpleContract;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 合同模板正文渲染与变量自动填充服务：
 * 1. 统一维护标准占位符清单（前后端一致）
 * 2. 负责将简易合同 / 正式合同中的变动信息（房号、租期、面积、租金大小写等）自动填充进模板正文
 * 3. 提供规范人民币大写转换、中文楼层转换、Word(.docx) 正文导入提取
 */
@Service
public class ContractTemplateRenderService {

    public static final String DEFAULT_LESSOR = "广州市昌记供应链有限公司";
    public static final String DEFAULT_ADDRESS_PREFIX = "广州市花都区炭步镇茶塘路5号";
    public static final String DEFAULT_USAGE = "仓配";
    public static final String RENT_TABLE_TOKEN = "[[租金表]]";
    public static final String SIGNATURE_BLOCK_TOKEN = "[[签章区]]";
    public static final String LESSEE_PERSONAL = "PERSONAL";
    public static final String LESSEE_COMPANY = "COMPANY";

    public static final String STANDARD_LEASE_TEMPLATE = String.join("\n",
            "租赁合同",
            "第一条  合同当事人",
            "出租人（甲方）：{{lessorName}}",
            "承租人（乙方）：{{lesseeName}}",
            "根据国家、省、市有关法律、法规及有关规定，甲乙双方本着平等、自愿的原则，经协商一致订立本合同，并共同遵守。",
            "第二条  甲方同意将坐落于{{propertyAddress}}的房地产（房地产权证号码{{propertyCertNo}}）出租给乙方作{{usagePurpose}}用途使用，建筑（或使用）面积{{rentArea}}平方米。该房屋产权清晰、无权属纠纷、符合消防与安全标准，可合法用于{{usagePurpose}}用途。",
            "第三条  甲乙双方协定的租赁期限、租金情况如下：",
            RENT_TABLE_TOKEN,
            "注：1、期限超过20年的，超过部分无效。",
            "2、上述租金金额含物业管理费。",
            "租金按月结算。乙方应于本合同签订之日内向甲方支付首月（当月）租金，此后每月30日前支付下一个月租金，均以转账方式支付给甲方。甲方应提供合法有效的收款账户与发票。",
            "第四条  乙方向甲方交纳（人民币）{{deposit}}元保证金，甲方应在租赁期满或解除合同之日将保证金无息全额退回乙方（退回乙方、抵偿租金）。",
            "第五条  双方的主要职责：",
            "1．甲乙双方应当履行《中华人民共和国民法典》、《广东省城镇房屋租赁条例》、《广州市房屋租赁管理规定》等有关法律法规的规定和义务。",
            "2．甲乙双方应当协助、配合有关部门做好房屋租赁、房屋安全、消防安全、治安、计划生育及生产销售假冒伪劣商品的查处工作。",
            "第六条  甲方的权利和义务：",
            "1．依照合同约定将房屋及设备交付乙方使用。",
            "2．甲方应负的修缮责任：负责房屋主体结构、外墙、屋顶、水电主线路、消防设施的维修与保养，确保房屋可正常安全使用。",
            "3．租赁期间转让该房屋时，须提前 3 个月（不少于3个月）书面通知乙方；乙方在同等条件下享有优先购买权。抵押该房屋须提前 30 日书面通知乙方，不得影响乙方正常使用。",
            "4．发现乙方擅自改变房屋结构、用途致使租赁物受到损失的，或者乙方未按本合同约定的时间足额支付租金的，甲方可解除合同并收回房屋。甲方解除合同的，乙方应立即腾退房屋，并结清租金、水电费及违约金。",
            "第七条  乙方的权利和义务：",
            "1．按本合同约定的时间足额交纳租金及水电费，不得以任何理由拖延、暂缓或拒付。",
            "2．乙方应负的修缮责任：负责自身使用造成的损坏、内部小件维修、自用设备维护，不承担主体结构与固有设施老化维修。",
            "3．租赁期届满，应将原承租房屋交回甲方；如需继续承租房屋，应提前 30 日与甲方协商，双方另行签订合同。",
            "4．乙方不得因甲方的维修事项或其他任何原因暂缓、拖欠或抵扣租金；乙方认为甲方未履行维修义务的，应书面通知甲方，不影响其按期足额支付租金的义务。",
            "第八条  其他约定：",
            "1．逾期付款违约金：乙方逾期支付租金的，每逾期一日，按逾期未付金额的0.05%向甲方支付违约金，不设宽限期。乙方未按本合同约定的时间支付租金的，甲方有权解除合同，违约金不影响甲方解除合同的权利。",
            "2．水电费：租赁期内的水费、电费由乙方承担，按各自独立计量表读数据实结算，乙方应按甲方通知的时间支付。",
            "3．禁止转租：乙方不得将房屋或其任何部分转租、分租或出借给第三方使用，不得以其他任何方式交由第三方占有使用。乙方违反的，甲方有权解除合同并收回房屋，乙方应赔偿由此给甲方造成的损失。",
            "第九条  甲乙任何一方未能履行本合同条款或者违反有关法律、法规，经催告后在合理期限内仍未履行的，造成的损失由责任方承担。",
            "第十条  在租赁期内，如遇不可抗力，致使合同无法履行时，甲乙双方应按有关法律规定及时协商处理。",
            "第十一条  本合同一式{{copies}}份，甲乙双方各持一份，具有同等法律效力。",
            "第十二条  本合同在履行中如发生争议，双方应协商解决，协商不成时，依法向租赁物业所在地广州市花都区人民法院起诉，或向{{arbitrationCommission}}仲裁委员会申请仲裁。",
            "第十三条  本合同自双方签字之日起生效。",
            "",
            SIGNATURE_BLOCK_TOKEN
    );

    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\{\\{\\s*([a-zA-Z0-9_]+)\\s*}}");
    private static final String[] CN_DIGITS = {"零", "壹", "贰", "叁", "肆", "伍", "陆", "柒", "捌", "玖"};
    private static final String[] CN_RADICES = {"", "拾", "佰", "仟"};
    private static final String[] CN_BIG_RADICES = {"", "万", "亿", "兆"};
    private static final String[] FLOOR_CN = {"", "一", "二", "三", "四", "五", "六", "七", "八", "九"};

    public record PlaceholderMeta(String key, String label, String sample, String group) {}

    public List<PlaceholderMeta> listPlaceholders() {
        return List.of(
                new PlaceholderMeta("lessorName", "出租人（甲方）", DEFAULT_LESSOR, "当事人"),
                new PlaceholderMeta("lesseeName", "承租人（乙方/公司名）", "沈镇湖", "当事人"),
                new PlaceholderMeta("propertyAddress", "房屋坐落全称", "广州市花都区炭步镇茶塘路5号一楼自编号112房", "房屋信息"),
                new PlaceholderMeta("floorCn", "中文楼层", "一楼", "房屋信息"),
                new PlaceholderMeta("floorNo", "数字楼层", "1", "房屋信息"),
                new PlaceholderMeta("roomCode", "自编号房号", "112", "房屋信息"),
                new PlaceholderMeta("propertyCertNo", "房地产权证号码", "/", "房屋信息"),
                new PlaceholderMeta("usagePurpose", "租赁用途", DEFAULT_USAGE, "房屋信息"),
                new PlaceholderMeta("rentArea", "建筑/使用面积(㎡)", "50", "房屋信息"),
                new PlaceholderMeta("leasePeriod", "租赁期限", "2026年12月18日至 2027年11月17日", "期限与租金"),
                new PlaceholderMeta("startDateCn", "起始日期", "2026年12月18日", "期限与租金"),
                new PlaceholderMeta("endDateCn", "到期日期", "2027年11月17日", "期限与租金"),
                new PlaceholderMeta("monthlyRent", "月租金额（小写）", "2000", "期限与租金"),
                new PlaceholderMeta("monthlyRentUpper", "月租金额（大写）", "贰仟元整", "期限与租金"),
                new PlaceholderMeta("deposit", "保证金（元）", "/", "期限与租金"),
                new PlaceholderMeta("copies", "合同一式份数", "2", "签署条款"),
                new PlaceholderMeta("arbitrationCommission", "仲裁委员会", "/", "签署条款"),
                new PlaceholderMeta("contractNo", "合同编号", "JY-2026-112", "签署条款"),
                new PlaceholderMeta("lessorLegalRep", "甲方法定代表人", "", "签章信息"),
                new PlaceholderMeta("lessorPhone", "甲方联系电话", "", "签章信息"),
                new PlaceholderMeta("creditCode", "乙方统一社会信用代码", "", "签章信息"),
                new PlaceholderMeta("contactName", "乙方姓名/法定代表人", "", "签章信息"),
                new PlaceholderMeta("idCardNo", "乙方身份证号", "", "签章信息"),
                new PlaceholderMeta("contactPhone", "乙方联系电话", "", "签章信息"),
                new PlaceholderMeta("signDateCn", "签订日期", "    年    月    日", "签章信息")
        );
    }

    public Map<String, String> buildSampleVariables(ParkContractTemplate tpl) {
        String lessor = (tpl != null && StringUtils.hasText(tpl.getDefaultLessor()))
                ? tpl.getDefaultLessor().trim() : DEFAULT_LESSOR;
        String prefix = (tpl != null && StringUtils.hasText(tpl.getDefaultAddressPrefix()))
                ? tpl.getDefaultAddressPrefix().trim() : DEFAULT_ADDRESS_PREFIX;
        String usage = (tpl != null && StringUtils.hasText(tpl.getDefaultUsage()))
                ? tpl.getDefaultUsage().trim() : DEFAULT_USAGE;

        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("lessorName", lessor);
        vars.put("lesseeName", "沈镇湖");
        vars.put("lesseeType", LESSEE_PERSONAL);
        vars.put("floorNo", "1");
        vars.put("floorCn", "一楼");
        vars.put("roomCode", "112");
        vars.put("propertyAddress", buildPropertyAddress(prefix, 1, "112"));
        vars.put("propertyCertNo", "/");
        vars.put("usagePurpose", usage);
        vars.put("rentArea", "50");
        vars.put("startDateCn", "2026年12月18日");
        vars.put("endDateCn", "2027年11月17日");
        vars.put("leasePeriod", "2026年12月18日至 2027年11月17日");
        vars.put("monthlyRent", "2000");
        vars.put("monthlyRentUpper", "贰仟元整");
        vars.put("deposit", "/");
        vars.put("copies", "2");
        vars.put("arbitrationCommission", "/");
        vars.put("contractNo", "JY-2026-112");
        vars.put("lessorLegalRep", "");
        vars.put("lessorPhone", "");
        vars.put("creditCode", "");
        vars.put("contactName", "");
        vars.put("idCardNo", "");
        vars.put("contactPhone", "");
        vars.put("signDateCn", "    年    月    日");
        return vars;
    }

    public Map<String, String> buildVariables(SimpleContract c, ParkContractTemplate tpl) {
        String defaultLessor = (tpl != null && StringUtils.hasText(tpl.getDefaultLessor()))
                ? tpl.getDefaultLessor().trim() : DEFAULT_LESSOR;
        String defaultPrefix = (tpl != null && StringUtils.hasText(tpl.getDefaultAddressPrefix()))
                ? tpl.getDefaultAddressPrefix().trim() : DEFAULT_ADDRESS_PREFIX;
        String defaultUsage = (tpl != null && StringUtils.hasText(tpl.getDefaultUsage()))
                ? tpl.getDefaultUsage().trim() : DEFAULT_USAGE;

        String lessor = firstNonBlank(c.getLessorName(), defaultLessor);
        String lessee = firstNonBlank(c.getCompanyName(), "");
        int floorNo = c.getFloorNo() == null ? 1 : c.getFloorNo();
        String floorCn = toChineseFloor(floorNo);
        String roomCode = firstNonBlank(c.getRoomCode(), "");
        String address = StringUtils.hasText(c.getRegAddress())
                ? c.getRegAddress().trim()
                : buildPropertyAddress(defaultPrefix, floorNo, roomCode);
        String certNo = firstNonBlank(c.getPropertyCertNo(), "/");
        String usage = firstNonBlank(c.getUsagePurpose(), defaultUsage);
        String area = formatNumber(c.getRentArea());

        String startCn = formatDateCn(c.getStartDate());
        String endCn = formatDateCn(c.getEndDate());
        String leasePeriod = (StringUtils.hasText(startCn) || StringUtils.hasText(endCn))
                ? (firstNonBlank(startCn, "____年__月__日") + "至 " + firstNonBlank(endCn, "____年__月__日"))
                : "";

        BigDecimal rentVal = c.getMonthlyRent();
        if ((rentVal == null || rentVal.compareTo(BigDecimal.ZERO) <= 0)
                && c.getAnnualFee() != null && c.getAnnualFee().compareTo(BigDecimal.ZERO) > 0) {
            rentVal = c.getAnnualFee();
        }
        String rentLower = formatNumber(rentVal);
        String rentUpper = StringUtils.hasText(c.getMonthlyRentUpper())
                ? c.getMonthlyRentUpper().trim()
                : toChineseMoney(rentVal);

        String deposit = (c.getDeposit() != null && c.getDeposit().compareTo(BigDecimal.ZERO) > 0)
                ? formatNumber(c.getDeposit())
                : "/";

        String copies = (c.getCopies() != null && c.getCopies() > 0) ? String.valueOf(c.getCopies()) : "2";
        String signDateCn = c.getSignDate() != null ? formatDateCn(c.getSignDate()) : "    年    月    日";

        String lesseeType = StringUtils.hasText(c.getLesseeType())
                ? ("COMPANY".equalsIgnoreCase(c.getLesseeType().trim()) ? LESSEE_COMPANY : LESSEE_PERSONAL)
                : inferLesseeType(lessee, c.getCreditCode());

        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("lessorName", lessor);
        vars.put("lesseeName", lessee);
        vars.put("lesseeType", lesseeType);
        vars.put("floorNo", String.valueOf(floorNo));
        vars.put("floorCn", floorCn);
        vars.put("roomCode", roomCode);
        vars.put("propertyAddress", address);
        vars.put("propertyCertNo", certNo);
        vars.put("usagePurpose", usage);
        vars.put("rentArea", area);
        vars.put("startDateCn", startCn);
        vars.put("endDateCn", endCn);
        vars.put("leasePeriod", leasePeriod);
        vars.put("monthlyRent", rentLower);
        vars.put("monthlyRentUpper", rentUpper);
        vars.put("deposit", deposit);
        vars.put("copies", copies);
        vars.put("arbitrationCommission", "/");
        vars.put("contractNo", firstNonBlank(c.getContractNo(), ""));
        vars.put("lessorLegalRep", firstNonBlank(c.getLessorLegalRep(), ""));
        vars.put("lessorPhone", firstNonBlank(c.getLessorPhone(), ""));
        vars.put("creditCode", firstNonBlank(c.getCreditCode(), ""));
        vars.put("contactName", firstNonBlank(c.getContactName(), ""));
        vars.put("idCardNo", firstNonBlank(c.getIdCardNo(), ""));
        vars.put("contactPhone", firstNonBlank(c.getContactPhone(), ""));
        vars.put("signDateCn", signDateCn);
        return vars;
    }

    public Map<String, String> buildVariables(Contract c, String tenantName, ParkContractTemplate tpl) {
        String defaultLessor = (tpl != null && StringUtils.hasText(tpl.getDefaultLessor()))
                ? tpl.getDefaultLessor().trim() : DEFAULT_LESSOR;
        String defaultUsage = (tpl != null && StringUtils.hasText(tpl.getDefaultUsage()))
                ? tpl.getDefaultUsage().trim() : DEFAULT_USAGE;

        BigDecimal monthlyRent = BigDecimal.ZERO;
        if (c.getRentPrice() != null && c.getRentPrice().compareTo(BigDecimal.ZERO) > 0) {
            if (Integer.valueOf(2).equals(c.getChargeMode())) {
                monthlyRent = c.getRentPrice();
            } else if (c.getRentArea() != null && c.getRentArea().compareTo(BigDecimal.ZERO) > 0) {
                monthlyRent = c.getRentPrice().multiply(c.getRentArea()).setScale(2, RoundingMode.HALF_UP);
            }
        }
        String startCn = formatDateCn(c.getStartDate());
        String endCn = formatDateCn(c.getEndDate());
        String leasePeriod = (StringUtils.hasText(startCn) || StringUtils.hasText(endCn))
                ? (firstNonBlank(startCn, "____年__月__日") + "至 " + firstNonBlank(endCn, "____年__月__日"))
                : "";
        String deposit = (c.getDeposit() != null && c.getDeposit().compareTo(BigDecimal.ZERO) > 0)
                ? formatNumber(c.getDeposit()) : "/";

        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("lessorName", firstNonBlank(c.getLessorName(), defaultLessor));
        vars.put("lesseeName", firstNonBlank(tenantName, ""));
        vars.put("lesseeType", inferLesseeType(tenantName, null));
        vars.put("floorNo", "");
        vars.put("floorCn", "");
        vars.put("roomCode", firstNonBlank(c.getLeaseScope(), ""));
        vars.put("propertyAddress", firstNonBlank(c.getLeaseScope(), ""));
        vars.put("propertyCertNo", firstNonBlank(c.getPropertyCertNo(), "/"));
        vars.put("usagePurpose", firstNonBlank(c.getUsagePurpose(), defaultUsage));
        vars.put("rentArea", formatNumber(c.getRentArea()));
        vars.put("startDateCn", startCn);
        vars.put("endDateCn", endCn);
        vars.put("leasePeriod", leasePeriod);
        vars.put("monthlyRent", monthlyRent.compareTo(BigDecimal.ZERO) > 0 ? formatNumber(monthlyRent) : "");
        vars.put("monthlyRentUpper", monthlyRent.compareTo(BigDecimal.ZERO) > 0 ? toChineseMoney(monthlyRent) : "");
        vars.put("deposit", deposit);
        vars.put("copies", "2");
        vars.put("arbitrationCommission", "/");
        vars.put("contractNo", firstNonBlank(c.getCode(), ""));
        vars.put("lessorLegalRep", "");
        vars.put("lessorPhone", "");
        vars.put("creditCode", "");
        vars.put("contactName", "");
        vars.put("idCardNo", "");
        vars.put("contactPhone", "");
        vars.put("signDateCn", c.getSignDate() != null ? formatDateCn(c.getSignDate()) : "    年    月    日");
        return vars;
    }

    public static String inferLesseeType(String name, String creditCode) {
        if (StringUtils.hasText(creditCode)) return LESSEE_COMPANY;
        if (StringUtils.hasText(name)) {
            String n = name.trim();
            if (n.contains("公司") || n.contains("企业") || n.contains("商行")
                    || n.contains("中心") || n.contains("经营部") || n.contains("工作室")
                    || n.contains("事务所") || n.endsWith("厂")) {
                return LESSEE_COMPANY;
            }
        }
        return LESSEE_PERSONAL;
    }

    /** 将模板正文中的 {{key}} 替换为对应变量值（保留 [[租金表]] 标记以便展示与 Word 导出） */
    public String render(String templateContent, Map<String, String> vars) {
        String source = StringUtils.hasText(templateContent) ? templateContent : STANDARD_LEASE_TEMPLATE;
        if (vars == null || vars.isEmpty()) return source;
        Matcher m = PLACEHOLDER_PATTERN.matcher(source);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String key = m.group(1);
            String val = vars.getOrDefault(key, "");
            m.appendReplacement(sb, Matcher.quoteReplacement(val == null ? "" : val));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    public static String buildPropertyAddress(String prefix, Integer floorNo, String roomCode) {
        String p = StringUtils.hasText(prefix) ? prefix.trim() : DEFAULT_ADDRESS_PREFIX;
        String fl = toChineseFloor(floorNo == null ? 1 : floorNo);
        String rc = StringUtils.hasText(roomCode) ? roomCode.trim() : "";
        if (!StringUtils.hasText(rc)) {
            return p + fl;
        }
        return p + fl + "自编号" + rc + "房";
    }

    public static String toChineseFloor(Integer floorNo) {
        if (floorNo == null || floorNo <= 0) return "一楼";
        if (floorNo < 10) return FLOOR_CN[floorNo] + "楼";
        if (floorNo == 10) return "十楼";
        if (floorNo < 20) return "十" + FLOOR_CN[floorNo - 10] + "楼";
        if (floorNo < 100) {
            int tens = floorNo / 10;
            int ones = floorNo % 10;
            return FLOOR_CN[tens] + "十" + (ones == 0 ? "" : FLOOR_CN[ones]) + "楼";
        }
        return floorNo + "楼";
    }

    public static String formatDateCn(LocalDate date) {
        if (date == null) return "";
        return date.getYear() + "年" + date.getMonthValue() + "月" + date.getDayOfMonth() + "日";
    }

    public static String formatNumber(BigDecimal n) {
        if (n == null) return "";
        BigDecimal stripped = n.stripTrailingZeros();
        if (stripped.scale() < 0) {
            stripped = stripped.setScale(0);
        }
        return stripped.toPlainString();
    }

    /** 将金额转换为标准人民币大写（如 2000 -> 贰仟元整，16000 -> 壹万陆仟元整） */
    public static String toChineseMoney(BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) return "";
        BigDecimal rounded = amount.setScale(2, RoundingMode.HALF_UP);
        long fenTotal = rounded.movePointRight(2).longValueExact();
        if (fenTotal == 0) return "零元整";

        long integerPart = fenTotal / 100;
        int jiao = (int) ((fenTotal % 100) / 10);
        int fen = (int) (fenTotal % 10);

        StringBuilder sb = new StringBuilder();
        if (integerPart > 0) {
            sb.append(convertIntegerToCn(integerPart)).append("元");
        }
        if (jiao == 0 && fen == 0) {
            sb.append("整");
        } else {
            if (jiao == 0 && integerPart > 0) {
                sb.append("零");
            }
            if (jiao > 0) {
                sb.append(CN_DIGITS[jiao]).append("角");
            }
            if (fen > 0) {
                sb.append(CN_DIGITS[fen]).append("分");
            }
        }
        return sb.toString();
    }

    private static String convertIntegerToCn(long num) {
        String s = String.valueOf(num);
        int len = s.length();
        StringBuilder out = new StringBuilder();
        int zeroCount = 0;
        for (int i = 0; i < len; i++) {
            int digit = s.charAt(i) - '0';
            int pos = len - 1 - i;
            int sectionIdx = pos / 4;
            int unitIdx = pos % 4;
            if (digit == 0) {
                zeroCount++;
            } else {
                if (zeroCount > 0 && out.length() > 0) {
                    out.append("零");
                }
                zeroCount = 0;
                out.append(CN_DIGITS[digit]).append(CN_RADICES[unitIdx]);
            }
            if (unitIdx == 0 && sectionIdx > 0 && zeroCount < 4) {
                out.append(CN_BIG_RADICES[sectionIdx]);
                zeroCount = 0;
            }
        }
        return out.toString();
    }

    /** 从上传的 Word (.docx) 提取模板正文文本；若检测到租赁期限/月租金额表则自动转为 [[租金表]] */
    public String extractTextFromDocx(InputStream in) throws IOException {
        try (XWPFDocument doc = new XWPFDocument(in)) {
            List<String> lines = new ArrayList<>();
            for (IBodyElement el : doc.getBodyElements()) {
                if (el instanceof XWPFParagraph p) {
                    String text = p.getText();
                    if (text != null) {
                        lines.add(text.replace('\u00A0', ' ').replaceAll("\\s+$", ""));
                    }
                } else if (el instanceof XWPFTable tbl) {
                    StringBuilder flat = new StringBuilder();
                    List<String> rowLines = new ArrayList<>();
                    for (XWPFTableRow row : tbl.getRows()) {
                        List<String> cells = new ArrayList<>();
                        for (XWPFTableCell cell : row.getTableCells()) {
                            String ct = cell.getText() == null ? "" : cell.getText().trim();
                            cells.add(ct);
                            flat.append(ct);
                        }
                        rowLines.add(String.join(" | ", cells));
                    }
                    String all = flat.toString();
                    if (all.contains("租赁期限") && (all.contains("月租金额") || all.contains("小写"))) {
                        lines.add(RENT_TABLE_TOKEN);
                    } else {
                        lines.addAll(rowLines);
                    }
                }
            }
            while (!lines.isEmpty() && !StringUtils.hasText(lines.get(lines.size() - 1))) {
                lines.remove(lines.size() - 1);
            }
            return String.join("\n", lines);
        }
    }

    private static String firstNonBlank(String a, String fallback) {
        return StringUtils.hasText(a) ? a.trim() : (fallback == null ? "" : fallback);
    }
}
