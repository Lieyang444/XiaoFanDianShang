package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.AddressRequest;
import com.xiaofandianshang.mall.entity.UserAddress;
import com.xiaofandianshang.mall.repository.UserAddressMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AddressServiceTest {

    private final UserAddressMapper addressMapper = mock(UserAddressMapper.class);
    private final AddressService service = new AddressService(addressMapper);

    @Test
    void createRejectsNonMainlandMobilePhone() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.create(1L, new AddressRequest("张三", "12345", "湖北省 武汉市", "洪山区 1 号", true)));
        assertEquals(400, ex.getStatus().value());
        verify(addressMapper, never()).insert(any());
    }

    @Test
    void createAcceptsElevenDigitMainlandPhone() {
        when(addressMapper.countByUser(1L)).thenReturn(0L);
        when(addressMapper.findByUserId(1L)).thenReturn(List.of());
        service.create(1L, new AddressRequest("张三", " 13912345678 ", "湖北省 武汉市", "洪山区 1 号", true));
        ArgumentCaptor<UserAddress> captor = ArgumentCaptor.forClass(UserAddress.class);
        verify(addressMapper).insert(captor.capture());
        assertEquals("13912345678", captor.getValue().getPhone());
    }
}
