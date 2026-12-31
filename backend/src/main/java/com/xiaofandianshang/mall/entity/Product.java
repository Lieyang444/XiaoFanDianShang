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
    private String name;
    private String description;
    /**
     * 商品单价，单位为分（整数）。
     */
    private Long priceCents;
    private Integer stock;
    private Integer sales;
    private String imageUrl;
    /**
     * 1=上架 0=下架
     */
    private Integer status;
    private LocalDateTime createdAt;

    /**
     * 联表查询附加字段：分类名称
     */
    private String categoryName;
}
