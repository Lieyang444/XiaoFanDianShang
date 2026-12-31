package com.xiaofandianshang.mall.service;

import java.time.LocalDate;
import java.util.List;

/**
 * 微信支付账单网关抽象：返回解析后的交易账单行。
 */
public interface PayBillGateway {

    List<TradeBillRow> fetchTradeBill(LocalDate bizDate);

    record TradeBillRow(String transactionId, String orderNo, long amountCents) {
    }
}
