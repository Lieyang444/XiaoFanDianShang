package com.xiaofandianshang.mall.dto;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 单篇文章响应（创建/详情/更新）：data = PostDto。
 */
@JsonPropertyOrder({"code", "message", "data"})
@Schema(description = "单篇文章响应封套")
public class PostResponse extends BaseResponse {

    @Schema(description = "文章数据")
    private final PostDto data;

    public PostResponse(PostDto data) {
        super();
        this.data = data;
    }

    public PostDto getData() {
        return data;
    }
}
