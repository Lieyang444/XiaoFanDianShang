package com.xiaofandianshang.mall.dto;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 对账差异分页列表响应：data = PageResponse&lt;ReconDiffResponse&gt;。
 */
@JsonPropertyOrder({"code", "message", "data"})
@Schema(description = "对账差异分页列表响应封套")
public class ReconDiffListResponse extends BaseResponse {

    @Schema(description = "分页对账差异数据")
    private final PageResponse<ReconDiffResponse> data;

    public ReconDiffListResponse(PageResponse<ReconDiffResponse> data) {
        super();
        this.data = data;
    }

    public PageResponse<ReconDiffResponse> getData() {
        return data;
    }
}
