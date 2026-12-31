package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.AdminProductResponse;
import com.xiaofandianshang.mall.dto.AdminStatsResponse;
import com.xiaofandianshang.mall.dto.AdminUserResponse;
import com.xiaofandianshang.mall.dto.ProductSaveRequest;
import com.xiaofandianshang.mall.dto.StockAdjustRequest;
import com.xiaofandianshang.mall.dto.StockLogResponse;
import com.xiaofandianshang.mall.entity.User;
import com.xiaofandianshang.mall.entity.UserStatus;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.repository.ProductMapper;
import com.xiaofandianshang.mall.repository.ReconDiffMapper;
import com.xiaofandianshang.mall.repository.RefundMapper;
import com.xiaofandianshang.mall.repository.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class AdminService {

    private final UserMapper userMapper;
    private final ProductMapper productMapper;
    private final OrderMapper orderMapper;
    private final RefundMapper refundMapper;
    private final ProductService productService;
    private final ReconDiffMapper reconDiffMapper;
    private final Clock clock;

    public AdminStatsResponse stats() {
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDate today = now.toLocalDate();
        LocalDateTime todayStart = today.atStartOfDay();
        LocalDateTime last7Start = today.minusDays(6).atStartOfDay();
        AdminStatsResponse.OverviewMetrics todayMetrics = metrics(todayStart, now);
        AdminStatsResponse.OverviewMetrics last7Metrics = metrics(last7Start, now);
        return new AdminStatsResponse(
                userMapper.count(),
                productMapper.countAll(),
                orderMapper.count(),
                refundMapper.countPending(),
                orderMapper.sumSalesCents(),
                todayMetrics,
                last7Metrics,
                orderMapper.countAbnormal(),
                reconDiffMapper.countOpen(),
                refundMapper.countFailed(),
                productMapper.countZeroStockOn());
    }

    private AdminStatsResponse.OverviewMetrics metrics(LocalDateTime start, LocalDateTime end) {
        long orderCount = orderMapper.countCreatedBetween(start, end);
        long paidOrderCount = orderMapper.countPaidBetween(start, end);
        Long gmv = orderMapper.sumPaidGmvCentsBetween(start, end);
        long refundedOrderCount = refundMapper.countRefundedBetween(start, end);
        return new AdminStatsResponse.OverviewMetrics(
                start,
                end,
                orderCount,
                paidOrderCount,
                gmv == null ? 0L : gmv,
                rate(paidOrderCount, orderCount),
                refundedOrderCount,
                rate(refundedOrderCount, paidOrderCount));
    }

    private BigDecimal rate(long numerator, long denominator) {
        if (denominator <= 0) {
            return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        }
        return BigDecimal.valueOf(numerator)
                .divide(BigDecimal.valueOf(denominator), 4, RoundingMode.HALF_UP);
    }

    public List<AdminUserResponse> listUsers() {
        return userMapper.findAll().stream().map(this::toUserResponse).toList();
    }

    public AdminUserResponse updateUserStatus(Long adminId, Long userId, String status) {
        if (!UserStatus.ACTIVE.equals(status) && !UserStatus.LOCKED.equals(status)) {
            Map<String, String> errors = new LinkedHashMap<>();
            errors.put("status", "状态值只能为 active 或 locked");
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST,
                    "INVALID_REQUEST", "状态值只能为 active 或 locked", errors);
        }
        User target = userMapper.findById(userId);
        if (target == null) {
            throw BusinessException.of(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "用户不存在");
        }
        String current = target.getStatus();
        if (UserStatus.DELETED.equals(current)) {
            throw BusinessException.of(HttpStatus.CONFLICT, "INVALID_STATE_TRANSITION", "已注销账号不可变更状态");
        }
        if (!UserStatus.isKnown(current)) {
            throw BusinessException.of(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "服务器内部错误");
        }
        if (adminId.equals(userId)) {
            throw BusinessException.badRequest("不能修改自己的账号状态");
        }
        if ("ADMIN".equals(target.getRole()) && UserStatus.LOCKED.equals(status)) {
            throw BusinessException.badRequest("不能禁用管理员账号");
        }
        userMapper.updateStatus(userId, status);
        return toUserResponse(userMapper.findById(userId));
    }

    public List<AdminProductResponse> listProducts(String keyword, String status) {
        return productService.listAdmin(keyword, status);
    }

    public AdminProductResponse createProduct(Long adminId, ProductSaveRequest request) {
        return productService.create(adminId, request);
    }

    public AdminProductResponse updateProduct(Long adminId, Long productId, ProductSaveRequest request) {
        return productService.update(adminId, productId, request);
    }

    public AdminProductResponse updateProductStatus(Long adminId, Long productId, String status) {
        return productService.updateStatus(adminId, productId, status);
    }

    public void deleteProduct(Long adminId, Long productId) {
        productService.softDelete(adminId, productId);
    }

    public AdminProductResponse adjustProductStock(Long adminId, Long productId, StockAdjustRequest request) {
        return productService.adjustStock(adminId, productId, request);
    }

    public List<StockLogResponse> listProductStockLogs(Long productId) {
        return productService.listStockLogs(productId);
    }

    private AdminUserResponse toUserResponse(User user) {
        return new AdminUserResponse(user.getId(), user.getUsername(), user.getNickname(),
                user.getEmail(), user.getRole(), user.getStatus(), user.getCreatedAt(),
                user.getAvatarUrl(), PhoneUtils.maskPhone(user.getPhone()));
    }
}
