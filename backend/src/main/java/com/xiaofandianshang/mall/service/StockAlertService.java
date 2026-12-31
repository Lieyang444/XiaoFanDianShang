package com.xiaofandianshang.mall.service;

import org.springframework.stereotype.Service;

/**
 * 统一告警触发：库存归零（由 >0 变为 0）等场景。
 */
@Service
public class StockAlertService {

    private final AlertService alertService;

    public StockAlertService(AlertService alertService) {
        this.alertService = alertService;
    }

    /**
     * 在库存更新后调用（同事务）：仅当由 >0 变为 0 时触发。
     */
    public void alertIfZero(Long productId, int beforeStock, int afterStock, String source,
                            String orderNo, Long operatorId) {
        if (beforeStock > 0 && afterStock == 0) {
            alertService.stockZero(productId, beforeStock, afterStock, source, orderNo, operatorId);
        }
    }
}
