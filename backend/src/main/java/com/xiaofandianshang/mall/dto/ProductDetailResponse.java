package com.xiaofandianshang.mall.dto;

import com.xiaofandianshang.mall.entity.Product;

public record ProductDetailResponse(Product product, Double ratingAvg, long reviewCount) {
}
