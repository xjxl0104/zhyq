package com.zhyq.park.system.service;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.parkapp.ParkReviewAccounts;
import com.zhyq.park.system.dto.JibaoAccountRequest;
import com.zhyq.park.system.dto.JibaoAccountView;
import com.zhyq.park.system.dto.SysUserSaveRequest;
import com.zhyq.park.system.entity.SysUser;
import com.zhyq.park.system.mapper.JibaoAccountMapper;
import com.zhyq.park.system.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * 集包账号管理（前端入口：系统管理 → 用户管理 → 集包账号）：给持有 ops:jibao-account:manage 的人（如林总）新建、编辑“仅集包管理”类账号（如楚微）。
 * 只能碰这一类账号，权限固定为 集包管理 + 我的建议，不能分配角色或其它菜单，也不能删除。
 */
@Service
@RequiredArgsConstructor
public class JibaoAccountService {

    static final String JIBAO_PATH = "ops/jibao";
    static final String SUGGESTION_PATH = "suggestion/mine";

    private final JibaoAccountMapper jibaoAccountMapper;
    private final SysUserMapper userMapper;
    private final UserManagementService userManagementService;

    public List<JibaoAccountView> list() {
        List<Long> ids = jibaoOnlyUserIds();
        if (ids.isEmpty()) return List.of();
        return userMapper.selectBatchIds(ids).stream()
                .sorted(Comparator.comparing(SysUser::getId).reversed())
                .map(JibaoAccountView::of)
                .toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public Long create(JibaoAccountRequest request) {
        String username = request.getUsername() == null ? null : request.getUsername().trim();
        if (ParkReviewAccounts.isReviewOnly(username)) throw new BizException("账号已存在");
        SysUserSaveRequest save = new SysUserSaveRequest();
        save.setUsername(username);
        save.setPassword(request.getPassword());
        save.setNickname(request.getNickname());
        save.setPhone(trimToNull(request.getPhone()));
        save.setRemark(trimToNull(request.getRemark()));
        save.setStatus(requireStatus(request.getStatus() == null ? 1 : request.getStatus()));
        save.setUserType(1);
        save.setRoleIds(List.of());
        save.setMenuIds(jibaoMenuIds());
        return userManagementService.create(save);
    }

    @Transactional(rollbackFor = Exception.class)
    public void update(JibaoAccountRequest request) {
        Long id = request.getId();
        if (id == null || !jibaoOnlyUserIds().contains(id)) {
            throw new BizException(403, "只能编辑仅有集包管理权限的账号");
        }
        SysUser existing = userMapper.selectById(id);
        SysUserSaveRequest save = new SysUserSaveRequest();
        save.setId(id);
        save.setPassword(request.getPassword());
        save.setNickname(request.getNickname());
        save.setPhone(trimToNull(request.getPhone()));
        save.setRemark(trimToNull(request.getRemark()));
        save.setStatus(requireStatus(request.getStatus() == null ? existing.getStatus() : request.getStatus()));
        // 其余资料原样保留，角色保持为空，菜单保持现状（已校验只含集包管理/我的建议）
        save.setDeptId(existing.getDeptId());
        save.setPostId(existing.getPostId());
        save.setEmail(existing.getEmail());
        save.setGender(existing.getGender());
        save.setAvatar(existing.getAvatar());
        save.setUserType(existing.getUserType());
        save.setRoleIds(List.of());
        save.setMenuIds(jibaoAccountMapper.selectMenuIdsByUserId(id));
        userManagementService.update(save);
    }

    private List<Long> jibaoOnlyUserIds() {
        List<Long> allowed = jibaoMenuIds();
        return jibaoAccountMapper.selectJibaoOnlyUserIds(allowed.get(0), allowed);
    }

    /** 第一个元素是集包管理菜单，其后是默认开放的“我的建议”。 */
    private List<Long> jibaoMenuIds() {
        Long jibao = jibaoAccountMapper.selectMenuIdByPath(JIBAO_PATH);
        if (jibao == null) throw new BizException("系统未配置集包管理菜单");
        List<Long> ids = new ArrayList<>(List.of(jibao));
        Long suggestion = jibaoAccountMapper.selectMenuIdByPath(SUGGESTION_PATH);
        if (suggestion != null && !Objects.equals(suggestion, jibao)) ids.add(suggestion);
        return ids;
    }

    private static Integer requireStatus(Integer status) {
        if (!Integer.valueOf(1).equals(status) && !Integer.valueOf(0).equals(status)) {
            throw new BizException("状态只能是正常或停用");
        }
        return status;
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
