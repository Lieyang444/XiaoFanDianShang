package com.xiaofandianshang.mall.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 支付配置（app.pay.*）。dev 默认 mock=true；生产 mock=false 并通过环境变量注入微信支付 APIv3 凭证。
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "app.pay")
public class WxPayProperties {

    /**
     * 是否使用 mock 支付网关（不访问真实微信网络，由内部确认逻辑同步成功）。
     */
    private boolean mock;

    /**
     * 支付结果回调地址（HTTPS），微信支付 APIv3 notify_url。
     */
    private String notifyUrl;

    /**
     * 退款结果回调地址（HTTPS），真实模式必填。
     */
    private String refundNotifyUrl;

    /**
     * 仅 dev/测试：mock 退款网关是否返回失败，用于验收失败与人工重试流程。
     */
    private boolean mockRefundFailure;

    private Wxpay wxpay = new Wxpay();

    /**
     * 兼容直接绑定 app.pay.wxpay.* 的嵌套结构。
     */
    public Wxpay getWxpay() {
        return wxpay;
    }

    public void setWxpay(Wxpay wxpay) {
        this.wxpay = wxpay == null ? new Wxpay() : wxpay;
    }

    @Getter
    @Setter
    public static class Wxpay {
        private String appid;
        private String mchid;
        private String apiV3Key;
        private String certSerial;
        private String privateKeyPath;
        private String platformCertPath;
        private String platformSerial;
        private String jsapiUrl = "https://api.mch.weixin.qq.com/v3/pay/transactions/jsapi";
        private String refundUrl = "https://api.mch.weixin.qq.com/v3/refund/domestic/refunds";
        private String refundQueryUrl = "https://api.mch.weixin.qq.com/v3/refund/domestic/refunds/{refundNo}";
        private String billUrl = "https://api.mch.weixin.qq.com/v3/bill/tradebill";
    }
}
