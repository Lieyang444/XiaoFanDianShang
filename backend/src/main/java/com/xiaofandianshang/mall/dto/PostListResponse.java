package com.xiaofandianshang.mall.dto;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 文章分页列表响应：data = PageResponse&lt;PostDto&gt;。
 */
@JsonPropertyOrder({"code", "message", "data"})
@Schema(description = "文章分页列表响应封套")
public class PostListResponse extends BaseResponse {

    @Schema(description = "分页文章数据")
    private final PageResponse<PostDto> data;

    public PostListResponse(PageResponse<PostDto> data) {
        super();
        this.data = data;
    }

    public PageResponse<PostDto> getData() {
        return data;
    }
}
