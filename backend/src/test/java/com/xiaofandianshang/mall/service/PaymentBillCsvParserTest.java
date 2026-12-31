package com.xiaofandianshang.mall.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaymentBillCsvParserTest {

    private static final String CSV = "\uFEFF"
            + "微信支付交易账单\r\n"
            + "业务时间：2026-12-30\r\n"
            + "交易时间,公众账号ID,商户号,微信订单号,商户订单号,交易状态,订单金额\r\n"
            + "2026-12-30 10:00:00,wx-app,mch-1,WX-TXN-1,ORD1,SUCCESS,158.00\r\n"
            + "2026-12-30 10:05:00,wx-app,mch-1,WX-TXN-2,ORD2,REFUND,20.00\r\n"
            + "2026-12-30 10:06:00,wx-app,mch-1,WX-TXN-3,ORD3,SUCCESS,0.01\r\n"
            + "2026-12-30 10:07:00,wx-app,mch-1,,ORD4,SUCCESS,9.90\r\n"
            + "2026-12-30 10:08:00,wx-app,mch-1,WX-TXN-5,ORD5,SUCCESS,1234.56\r\n";

    @Test
    void parsesHeaderByNameSkipsNonSuccessAndConvertsYuanToCents() {
        var rows = PaymentBillCsvParser.parse(CSV);
        assertEquals(3, rows.size());
        assertEquals("WX-TXN-1", rows.get(0).transactionId());
        assertEquals("ORD1", rows.get(0).orderNo());
        assertEquals(15800L, rows.get(0).amountCents());
        assertEquals("WX-TXN-3", rows.get(1).transactionId());
        assertEquals(1L, rows.get(1).amountCents());
        assertEquals("WX-TXN-5", rows.get(2).transactionId());
        assertEquals(123456L, rows.get(2).amountCents());
    }

    @Test
    void supportsQuotedHeaderAndDifferentColumnOrder() {
        String csv = "交易状态,订单金额,商户订单号,微信订单号\n"
                + "SUCCESS,19.9,ORD9,WX-9\n";
        var rows = PaymentBillCsvParser.parse(csv);
        assertEquals(1, rows.size());
        assertEquals("ORD9", rows.get(0).orderNo());
        assertEquals(1990L, rows.get(0).amountCents());
    }

    @Test
    void returnsEmptyForBlankAndThrowsWhenHeaderMissing() {
        assertTrue(PaymentBillCsvParser.parse(null).isEmpty());
        assertTrue(PaymentBillCsvParser.parse("  ").isEmpty());
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> PaymentBillCsvParser.parse("a,b,c\n1,2,3"));
        assertTrue(ex.getMessage().contains("表头"));
    }

    @Test
    void convertsAmountsStrictly() {
        assertEquals(100L, PaymentBillCsvParser.toCents("1"));
        assertEquals(5L, PaymentBillCsvParser.toCents("0.05"));
        assertThrows(IllegalStateException.class, () -> PaymentBillCsvParser.toCents(""));
        assertThrows(IllegalStateException.class, () -> PaymentBillCsvParser.toCents("abc"));
        assertThrows(IllegalStateException.class, () -> PaymentBillCsvParser.toCents("0.001"));
    }
}
