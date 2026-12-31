package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 文章创建/更新请求（白名单字段；authorId 由登录主体决定，传入将被拒绝）。
 */
@Schema(description = "文章创建/更新请求")
public record PostSaveRequest(
        @Schema(description = "标题（去空白后 1-200 字符）", example = "我的第一篇文章")
        String title,
        @Schema(description = "Markdown 正文（必填非空白，最多 100000 字符）", example = "# 标题\n\n正文")
        String content,
        @Schema(description = "封面地址（选填，需 https:// 开头且不超过 500 字符）", nullable = true)
        String coverImage,
        @Schema(description = "标签数组（选填，最多 20 个，每个 1-50 字符）")
        List<String> tags,
        @Schema(description = "状态：draft / published；创建缺省 draft，更新省略则保持原值", example = "draft")
        String status
) {
}
