package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "分类新增/更新请求")
public record CategoryRequest(
        @Schema(description = "分类名称（唯一）", example = "数码家电")
        String name,
        @Schema(description = "排序值（越小越靠前）", example = "1")
        Integer sort
) {
}
