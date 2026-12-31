package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "运营审核驳回退款请求")
public record RefundRejectRequest(
        @Schema(description = "驳回理由（必填，去空白后 1-500 字符）", example = "不符合退款条件")
        String rejectReason
) {
}
