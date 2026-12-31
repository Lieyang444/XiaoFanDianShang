package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "小程序调起微信支付收银台参数（wx.requestPayment / uni.requestPayment）")
public record PayParamsResponse(
        @Schema(description = "小程序 AppID")
        String appId,
        @Schema(description = "时间戳（秒）")
        String timeStamp,
        @Schema(description = "随机字符串")
        String nonceStr,
        @Schema(description = "统一下单接口返回的 prepay_id 参数值", example = "prepay_id=wx201410272009395522657a690389285100")
        String packageValue,
        @Schema(description = "签名类型", example = "RSA")
        String signType,
        @Schema(description = "签名值（商户私钥 RSA-SHA256）")
        String paySign
) {
}
