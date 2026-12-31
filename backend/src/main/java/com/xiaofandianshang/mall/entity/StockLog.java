package com.xiaofandianshang.mall.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 库存变更审计（只追加）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StockLog {
    private Long id;
    private Long productId;
    private Integer beforeStock;
    private Integer afterStock;
    private Integer delta;
    private Long operatorId;
    private String reason;
    private LocalDateTime createdAt;

    /**
     * 联表查询附加字段：操作运营昵称
     */
    private String operatorName;
}
