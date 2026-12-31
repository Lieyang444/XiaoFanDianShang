package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.ProductSnapshot;

/**
 * 商品快照读取契约（订单模块依赖该接口，不直接依赖商品表可变字段）。
 */
public interface ProductSnapshotProvider {

    ProductSnapshot getSnapshot(Long productId);

    ProductSnapshot lockSnapshot(Long productId);
}
