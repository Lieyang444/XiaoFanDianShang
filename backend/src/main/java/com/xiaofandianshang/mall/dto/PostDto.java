package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 文章数据 DTO（与 Entity 解耦，禁止直接返回 Entity）。
 */
@Schema(description = "文章数据")
public record PostDto(
        @Schema(description = "文章 ID", example = "1")
        Long id,
        @Schema(description = "作者用户 ID", example = "2")
        Long authorId,
        @Schema(description = "标题")
        String title,
        @Schema(description = "Markdown 正文")
        String content,
        @Schema(description = "封面地址（https://）", nullable = true)
        String coverImage,
        @Schema(description = "标签数组")
        List<String> tags,
        @Schema(description = "状态：draft / published", example = "draft")
        String status,
        @Schema(description = "创建时间（UTC+8）")
        LocalDateTime createdAt,
        @Schema(description = "更新时间（UTC+8）")
        LocalDateTime updatedAt
) {
}
