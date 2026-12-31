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
public class UserAddress {
    private Long id;
    private Long userId;
    private String receiverName;
    private String phone;
    private String region;
    private String detailAddress;
    /**
     * 1=默认地址 0=普通地址
     */
    private Integer isDefault;
    private LocalDateTime createdAt;
}
