package com.xiaofandianshang.mall.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "商品新增/编辑请求（编辑接口禁止传 stock）")
public record ProductSaveRequest(
        @Schema(description = "商品标题，去空白后 1-128 个字符", example = "无线蓝牙耳机")
        String title,
        @Schema(description = "副标题/卖点，最多 255 个字符", example = "主动降噪 · 长续航")
        String subtitle,
        @Schema(description = "文字详情，最多 1000 个字符", example = "商品详细说明")
        String description,
        @Schema(description = "价格（整数分，必须大于 0）", example = "7900")
        Long priceCents,
        @Schema(description = "库存（仅新增可填，0-1000000；编辑时显式传入返回 400）", example = "10")
        Integer stock,
        @Schema(description = "低库存预警阈值（0-999，缺省 5；0 表示关闭预警）", example = "5")
        Integer stockAlert,
        @Schema(description = "主图 URL（必填）：站内 /api/files/products/{name} 或 https:// 图片地址",
                example = "/api/files/products/00000000-0000-0000-0000-000000000000.png")
        String coverUrl,
        @Schema(description = "详情图 URL 数组（选填，最多 9 张）")
        List<String> detailImages,
        @Schema(description = "分类 ID（需存在）", example = "1")
        Long categoryId,
        @Schema(description = "商品状态：draft（草稿）/ on（上架，新增默认）/ off（下架）", example = "on")
        String status,
        @Schema(description = "排序权重（预留，-999999 到 999999，缺省 0）", example = "0")
        Integer sortWeight
) {
}
