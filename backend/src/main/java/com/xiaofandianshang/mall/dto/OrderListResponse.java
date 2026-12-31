package com.xiaofandianshang.mall.dto;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 后台订单分页列表响应：data = PageResponse&lt;OrderResponse&gt;。
 */
@JsonPropertyOrder({"code", "message", "data"})
@Schema(description = "后台订单分页列表响应封套")
public class OrderListResponse extends BaseResponse {

    @Schema(description = "分页订单数据")
    private final PageResponse<OrderResponse> data;

    public OrderListResponse(PageResponse<OrderResponse> data) {
        super();
        this.data = data;
    }

    public PageResponse<OrderResponse> getData() {
        return data;
    }
}
