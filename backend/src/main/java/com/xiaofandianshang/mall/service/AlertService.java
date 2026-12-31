package com.xiaofandianshang.mall.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 统一告警通道：输出结构化单行日志 ALERT type=... key=value。
 * 不落库、不接外部告警平台；日志不包含密钥、证书、完整手机号、完整地址、原始敏感报文。
 */
@Service
public class AlertService {

    private static final Logger log = LoggerFactory.getLogger(AlertService.class);

    public void paymentAbnormal(String reason, String orderNo, String transactionId, Long amountCents) {
        log.warn("ALERT type=PAYMENT_ABNORMAL reason={} orderNo={} transactionId={} amountCents={}",
                safe(reason), safe(orderNo), safe(transactionId), amountCents == null ? "-" : amountCents);
    }

    public void refundFailed(String refundNo, String orderNo, String failCode, String failReason) {
        log.warn("ALERT type=REFUND_FAILED refundNo={} orderNo={} failCode={} failReason={}",
                safe(refundNo), safe(orderNo), safe(failCode), safe(failReason));
    }

    public void reconDiff(String bizDate, String transactionId, String orderNo, String diffType,
                          Long localAmountCents, Long wxAmountCents) {
        log.warn("ALERT type=RECON_DIFF bizDate={} transactionId={} orderNo={} diffType={} "
                        + "localAmountCents={} wxAmountCents={}",
                safe(bizDate), safe(transactionId), safe(orderNo), safe(diffType),
                localAmountCents == null ? "-" : localAmountCents,
                wxAmountCents == null ? "-" : wxAmountCents);
    }

    public void reconFailed(String bizDate, String code, String message) {
        log.error("ALERT type=RECON_FAILED bizDate={} code={} message={}",
                safe(bizDate), safe(code), safe(message));
    }

    public void stockZero(Long productId, int beforeStock, int afterStock, String source,
                          String orderNo, Long operatorId) {
        log.warn("ALERT type=STOCK_ZERO productId={} beforeStock={} afterStock={} source={} orderNo={} operatorId={}",
                productId, beforeStock, afterStock, safe(source),
                orderNo == null ? "-" : orderNo, operatorId == null ? "-" : operatorId);
    }

    private String safe(String value) {
        if (value == null) {
            return "-";
        }
        String singleLine = value.replaceAll("[\\r\\n\\t]+", " ").strip();
        return singleLine.length() > 200 ? singleLine.substring(0, 200) : singleLine;
    }
}
