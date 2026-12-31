package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "评价图片上传响应")
public record ReviewImageUploadResponse(
        @Schema(description = "站内图片地址", example = "/api/files/reviews/00000000-0000-0000-0000-000000000000.png")
        String url
) {
}
