package com.zhyq.park.marketing.service;

import com.zhyq.park.common.exception.BizException;

import java.util.Locale;

public final class MktCustomerCreditCode {
    private static final String ALPHABET = "0123456789ABCDEFGHJKLMNPQRTUWXY";
    private static final int[] WEIGHTS = {1, 3, 9, 27, 19, 26, 16, 17, 20, 29, 25, 13, 8, 24, 10, 30, 28};

    private MktCustomerCreditCode() {}

    public static String normalize(Object input) {
        if (input == null || input.toString().isBlank()) return null;
        String code = validOrNull(input);
        if (code == null) throw new BizException(400, "请填写有效的 18 位统一社会信用代码");
        return code;
    }

    public static String validOrNull(Object input) {
        if (input == null) return null;
        String raw = input.toString().strip();
        if (!raw.matches("[0-9A-Za-z]{18}")) return null;
        String code = raw.toUpperCase(Locale.ROOT);
        int sum = 0;
        for (int i = 0; i < WEIGHTS.length; i++) {
            int index = ALPHABET.indexOf(code.charAt(i));
            if (index < 0) return null;
            sum += index * WEIGHTS[i];
        }
        return ALPHABET.charAt((31 - sum % 31) % 31) == code.charAt(17) ? code : null;
    }
}
