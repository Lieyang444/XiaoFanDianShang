package com.xiaofandianshang.mall.dto;

public record AddressRequest(
        String receiverName,
        String phone,
        String region,
        String detailAddress,
        Boolean isDefault
) {
}
