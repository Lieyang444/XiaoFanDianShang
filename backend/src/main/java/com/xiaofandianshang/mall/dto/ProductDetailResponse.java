package com.xiaofandianshang.mall.dto;

public record ProductDetailResponse(ProductDetailView product, Double ratingAvg, long reviewCount) {
}
