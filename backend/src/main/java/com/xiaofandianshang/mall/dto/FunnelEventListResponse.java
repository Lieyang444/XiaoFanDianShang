package com.xiaofandianshang.mall.dto;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 漏斗事件分页列表响应：data = PageResponse&lt;FunnelEventResponse&gt;。
 */
@JsonPropertyOrder({"code", "message", "data"})
@Schema(description = "漏斗事件分页列表响应封套")
public class FunnelEventListResponse extends BaseResponse {

    @Schema(description = "分页漏斗事件数据")
    private final PageResponse<FunnelEventResponse> data;

    public FunnelEventListResponse(PageResponse<FunnelEventResponse> data) {
        super();
        this.data = data;
    }

    public PageResponse<FunnelEventResponse> getData() {
        return data;
    }
}
