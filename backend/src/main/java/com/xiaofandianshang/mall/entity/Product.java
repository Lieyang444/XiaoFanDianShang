package com.xiaofandianshang.mall.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Product {
    private Long id;
    private Long categoryId;
    private String title;
    private String subtitle;
    private String description;
    private String coverUrl;
    /**
     * 详情图 URL 数组的 JSON 字符串（数据库 JSON 列）。
     */
    private String detailImagesJson;
    /**
     * 商品单价，单位为分（整数）。
     */
    private Long priceCents;
    private Integer stock;
    private Integer stockAlert;
    private Integer sortWeight;
    private Integer sales;
    /**
     * draft=草稿 on=在售 off=下架（软删除）
     */
    private String status;
    private Long createdBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    /**
     * 联表查询附加字段：分类名称
     */
    private String categoryName;
}
