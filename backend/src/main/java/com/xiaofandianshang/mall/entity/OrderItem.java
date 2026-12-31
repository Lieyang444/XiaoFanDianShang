package com.xiaofandianshang.mall.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OrderItem {
    private Long id;
    private Long orderId;
    private Long productId;
    private String productTitle;
    private String imageUrl;
    /**
     * 下单时商品单价快照，单位分。
     */
    private Long unitPriceCents;
    private Integer qty;
    /**
     * 明细小计，单位分（= unitPriceCents × qty）。
     */
    private Long subtotalCents;
}
