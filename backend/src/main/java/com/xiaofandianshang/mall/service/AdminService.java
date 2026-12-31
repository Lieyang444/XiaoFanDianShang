package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.AdminStatsResponse;
import com.xiaofandianshang.mall.dto.AdminUserResponse;
import com.xiaofandianshang.mall.dto.ProductSaveRequest;
import com.xiaofandianshang.mall.entity.Product;
import com.xiaofandianshang.mall.entity.User;
import com.xiaofandianshang.mall.entity.UserStatus;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.repository.ProductMapper;
import com.xiaofandianshang.mall.repository.RefundMapper;
import com.xiaofandianshang.mall.repository.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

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

    public AdminStatsResponse stats() {
        return new AdminStatsResponse(
                userMapper.count(),
                productMapper.countAll(),
                orderMapper.count(),
                refundMapper.countPending(),
                orderMapper.sumSalesCents());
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

    public List<Product> listProducts(String keyword, Integer status) {
        String normalizedKeyword = keyword == null || keyword.isBlank() ? null : keyword.trim();
        Integer normalizedStatus = status == null ? null : validateStatus(status);
        return productMapper.adminList(normalizedKeyword, normalizedStatus);
    }

    public Product createProduct(ProductSaveRequest request) {
        return productService.create(request);
    }

    public Product updateProduct(Long productId, ProductSaveRequest request) {
        return productService.update(productId, request);
    }

    public Product updateProductStatus(Long productId, Integer status) {
        int value = validateStatus(status);
        Product product = productMapper.findById(productId);
        if (product == null) {
            throw BusinessException.notFound("商品不存在");
        }
        productMapper.updateStatus(productId, value);
        return productMapper.findById(productId);
    }

    private int validateStatus(Integer status) {
        if (status == null || (status != 0 && status != 1)) {
            throw BusinessException.badRequest("状态值只能为 0 或 1");
        }
        return status;
    }

    private AdminUserResponse toUserResponse(User user) {
        return new AdminUserResponse(user.getId(), user.getUsername(), user.getNickname(),
                user.getEmail(), user.getRole(), user.getStatus(), user.getCreatedAt(),
                user.getAvatarUrl(), PhoneUtils.maskPhone(user.getPhone()));
    }
}
