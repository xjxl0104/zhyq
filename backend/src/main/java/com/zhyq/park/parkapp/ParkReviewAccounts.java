package com.zhyq.park.parkapp;

import java.util.Locale;
import java.util.Set;

/**
 * 微信小程序审核用的演示账号（sys_user）。
 * 密码会写进小程序审核备注，等于半公开，所以：只能登录园区服务小程序（PC 后台拒绝登录），
 * 在小程序里只读——能看园区数据，不能接单、打卡、派单、登记或提交报修。
 */
public final class ParkReviewAccounts {
    private static final Set<String> USERNAMES = Set.of("vxreview");

    private ParkReviewAccounts() {}

    public static boolean isReviewOnly(String username) {
        return username != null && USERNAMES.contains(username.trim().toLowerCase(Locale.ROOT));
    }
}
