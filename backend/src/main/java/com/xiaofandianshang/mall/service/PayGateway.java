package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.PayParamsResponse;

/**
 * 支付网关抽象：生成小程序调起微信收银台参数。
 */
public interface PayGateway {

    PayParamsResponse prepay(PayPrepayCommand command);
}
