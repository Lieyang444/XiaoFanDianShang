package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "发表评价请求（仅已完成订单）")
public record ReviewRequest(
        @Schema(description = "评分（1-5 星）", example = "5")
        Integer rating,
        @Schema(description = "评价内容（选填，最多 500 字符）", example = "发货很快，质量不错")
        String content,
        @Schema(description = "评价图片地址列表（选填，最多 6 张，须为 /api/files/reviews/ 站内地址）")
        List<String> images
) {
}
