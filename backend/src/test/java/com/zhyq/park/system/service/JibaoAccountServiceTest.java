package com.zhyq.park.system.service;

import com.zhyq.park.common.exception.BizException;
import com.zhyq.park.system.dto.JibaoAccountRequest;
import com.zhyq.park.system.dto.SysUserSaveRequest;
import com.zhyq.park.system.entity.SysUser;
import com.zhyq.park.system.mapper.JibaoAccountMapper;
import com.zhyq.park.system.mapper.SysUserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JibaoAccountServiceTest {

    private final JibaoAccountMapper jibaoMapper = mock(JibaoAccountMapper.class);
    private final SysUserMapper userMapper = mock(SysUserMapper.class);
    private final UserManagementService users = mock(UserManagementService.class);
    private final JibaoAccountService service = new JibaoAccountService(jibaoMapper, userMapper, users);

    @BeforeEach
    void menus() {
        when(jibaoMapper.selectMenuIdByPath("ops/jibao")).thenReturn(508L);
        when(jibaoMapper.selectMenuIdByPath("suggestion/mine")).thenReturn(290L);
    }

    @Test
    void createsAccountWithJibaoOnlyMenusAndNoRoles() {
        JibaoAccountRequest request = new JibaoAccountRequest();
        request.setUsername(" newjb ");
        request.setPassword("secret1");
        request.setNickname("新同事");
        service.create(request);

        ArgumentCaptor<SysUserSaveRequest> saved = ArgumentCaptor.forClass(SysUserSaveRequest.class);
        verify(users).create(saved.capture());
        assertEquals("newjb", saved.getValue().getUsername());
        assertEquals(List.of(508L, 290L), saved.getValue().getMenuIds());
        assertTrue(saved.getValue().getRoleIds().isEmpty());
        assertEquals(1, saved.getValue().getStatus());
    }

    @Test
    void refusesToEditAccountsOutsideJibaoScope() {
        when(jibaoMapper.selectJibaoOnlyUserIds(eq(508L), anyList())).thenReturn(List.of(20L));
        JibaoAccountRequest request = new JibaoAccountRequest();
        request.setId(15L);
        request.setNickname("管理员");
        BizException error = assertThrows(BizException.class, () -> service.update(request));
        assertEquals(403, error.getCode());
        verify(users, never()).update(any());
    }

    @Test
    void editKeepsExistingMenusAndProfileFields() {
        when(jibaoMapper.selectJibaoOnlyUserIds(eq(508L), anyList())).thenReturn(List.of(20L));
        SysUser existing = new SysUser();
        existing.setId(20L);
        existing.setStatus(1);
        existing.setEmail("a@b.c");
        existing.setUserType(1);
        when(userMapper.selectById(20L)).thenReturn(existing);
        when(jibaoMapper.selectMenuIdsByUserId(20L)).thenReturn(List.of(508L));
        JibaoAccountRequest request = new JibaoAccountRequest();
        request.setId(20L);
        request.setNickname("楚微");
        request.setStatus(0);
        service.update(request);

        ArgumentCaptor<SysUserSaveRequest> saved = ArgumentCaptor.forClass(SysUserSaveRequest.class);
        verify(users).update(saved.capture());
        assertEquals(List.of(508L), saved.getValue().getMenuIds());
        assertTrue(saved.getValue().getRoleIds().isEmpty());
        assertEquals("a@b.c", saved.getValue().getEmail());
        assertEquals(0, saved.getValue().getStatus());
    }
}
