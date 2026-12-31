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
public class Review {
    private Long id;
    private Long orderId;
    private Long orderItemId;
    private Long userId;
    private Long productId;
    private Integer rating;
    private String content;
    private LocalDateTime createdAt;

    /**
     * 联表查询附加字段：评价人昵称
     */
    private String nickname;
    /**
     * 联表查询附加字段：商品名称
     */
    private String productName;
    /**
     * 联表查询附加字段：商品图片
     */
    private String productImageUrl;
}
