package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.entity.Payment;
import com.xiaofandianshang.mall.repository.PaymentMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * dev/测试环境 mock 账单网关：由本地 payment 表生成同结构账单行（对账默认一致）。
 */
@Component
@RequiredArgsConstructor
public class MockPayBillGateway implements PayBillGateway {

    private final PaymentMapper paymentMapper;

    @Override
    public List<TradeBillRow> fetchTradeBill(LocalDate bizDate) {
        List<Payment> payments = paymentMapper.findByPaidAtRange(
                bizDate.atStartOfDay(), bizDate.plusDays(1).atStartOfDay());
        List<TradeBillRow> rows = new ArrayList<>();
        if (payments != null) {
            for (Payment payment : payments) {
                if (payment.getTransactionId() == null || payment.getTransactionId().isBlank()) {
                    continue;
                }
                rows.add(new TradeBillRow(payment.getTransactionId(), payment.getOrderNo(),
                        payment.getAmountCents() == null ? 0L : payment.getAmountCents()));
            }
        }
        return rows;
    }
}
