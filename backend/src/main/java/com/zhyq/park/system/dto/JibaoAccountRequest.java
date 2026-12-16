package com.zhyq.park.system.dto;

import lombok.Data;

/** 集包账号新增/编辑：只能改基本资料、密码和启停，权限固定为“仅集包管理”。 */
@Data
public class JibaoAccountRequest {
    private Long id;
    private String username;
    private String password;
    private String nickname;
    private String phone;
    private Integer status;
    private String remark;
}
