package com.zhyq.park.system.dto;

import com.zhyq.park.system.entity.SysUser;

import java.time.LocalDateTime;

public record JibaoAccountView(Long id, String username, String nickname, String phone,
                               Integer status, String remark, String createBy, LocalDateTime createTime) {
    public static JibaoAccountView of(SysUser user) {
        return new JibaoAccountView(user.getId(), user.getUsername(), user.getNickname(), user.getPhone(),
                user.getStatus(), user.getRemark(), user.getCreateBy(), user.getCreateTime());
    }
}
