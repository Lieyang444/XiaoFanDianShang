package com.xiaofandianshang.mall.service;

public record PayPrepayCommand(
        String orderNo,
        Long amountCents,
        String description,
        String openid,
        String appId
) {
}
