package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.ProductSnapshot;
import com.xiaofandianshang.mall.entity.Product;
import com.xiaofandianshang.mall.repository.ProductMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 向订单模块提供只读商品快照（id、标题、单价、上下架状态、可售库存与主图）。
 */
@Service
@RequiredArgsConstructor
public class ProductSnapshotService implements ProductSnapshotProvider {

    private final ProductMapper productMapper;

    @Override
    public ProductSnapshot getSnapshot(Long productId) {
        if (productId == null) {
            return null;
        }
        return toSnapshot(productMapper.findById(productId));
    }

    /**
     * 事务内加锁读取商品快照，用于库存扣减/回补时保证前后库存值一致。
     */
    @Override
    public ProductSnapshot lockSnapshot(Long productId) {
        if (productId == null) {
            return null;
        }
        return toSnapshot(productMapper.findByIdForUpdate(productId));
    }

    private ProductSnapshot toSnapshot(Product product) {
        if (product == null) {
            return null;
        }
        return new ProductSnapshot(
                product.getId(),
                product.getTitle(),
                product.getPriceCents(),
                product.getStatus(),
                product.getStock(),
                product.getCoverUrl());
    }
}
