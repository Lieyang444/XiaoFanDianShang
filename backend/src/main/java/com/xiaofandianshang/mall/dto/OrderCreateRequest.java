package com.xiaofandianshang.mall.dto;

public record OrderCreateRequest(Long addressId, Long productId, Integer quantity, String contactPhone) {
}
