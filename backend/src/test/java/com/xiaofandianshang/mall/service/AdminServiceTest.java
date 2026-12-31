package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.entity.User;
import com.xiaofandianshang.mall.entity.UserStatus;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.repository.ProductMapper;
import com.xiaofandianshang.mall.repository.RefundMapper;
import com.xiaofandianshang.mall.repository.UserMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdminServiceTest {

    private final UserMapper userMapper = mock(UserMapper.class);
    private final AdminService service = new AdminService(userMapper, mock(ProductMapper.class),
            mock(OrderMapper.class), mock(RefundMapper.class), null);

    @Test
    void listUsersMasksPhoneAndKeepsAvatar() {
        User bound = User.builder().id(1L).username("wx_a").nickname("小明").role("BUYER")
                .status(UserStatus.ACTIVE).phone("13912345678").avatarUrl("/api/files/avatars/a.png").build();
        User unbound = User.builder().id(2L).username("wx_b").nickname("小红").role("BUYER")
                .status(UserStatus.ACTIVE).build();
        when(userMapper.findAll()).thenReturn(List.of(bound, unbound));

        var users = service.listUsers();

        assertEquals("139****5678", users.get(0).phone());
        assertEquals("/api/files/avatars/a.png", users.get(0).avatarUrl());
        assertNull(users.get(1).phone());
    }
}
