package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.OrderCreateRequest;
import com.xiaofandianshang.mall.dto.OrderItemResponse;
import com.xiaofandianshang.mall.dto.OrderResponse;
import com.xiaofandianshang.mall.entity.Order;
import com.xiaofandianshang.mall.entity.OrderItem;
import com.xiaofandianshang.mall.entity.Product;
import com.xiaofandianshang.mall.entity.UserAddress;
import com.xiaofandianshang.mall.repository.OrderItemMapper;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.repository.ProductMapper;
import com.xiaofandianshang.mall.repository.ReviewMapper;
import com.xiaofandianshang.mall.repository.UserAddressMapper;
import com.xiaofandianshang.mall.repository.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class OrderService {

    public static final String STATUS_PENDING_PAY = "PENDING_PAY";
    public static final String STATUS_PAID = "PAID";
    public static final String STATUS_SHIPPED = "SHIPPED";
    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_CANCELLED = "CANCELLED";
    public static final String STATUS_REFUNDING = "REFUNDING";
    public static final String STATUS_REFUNDED = "REFUNDED";

    private static final Set<String> ALL_STATUSES = Set.of(
            STATUS_PENDING_PAY, STATUS_PAID, STATUS_SHIPPED, STATUS_COMPLETED,
            STATUS_CANCELLED, STATUS_REFUNDING, STATUS_REFUNDED);
    private static final String PAYMENT_WECHAT = "WECHAT";
    private static final int MIN_QUANTITY = 1;
    private static final int MAX_QUANTITY = 99;
    private static final DateTimeFormatter ORDER_NO_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final ProductMapper productMapper;
    private final UserAddressMapper addressMapper;
    private final ReviewMapper reviewMapper;
    private final UserMapper userMapper;
    private final Clock clock;

    /**
     * 单笔订单仅含 1 个商品：直接购买 { addressId, productId, quantity, contactPhone }，金额以分计算。
     */
    @Transactional
    public OrderResponse create(Long userId, OrderCreateRequest request) {
        Map<String, String> errors = new LinkedHashMap<>();
        if (request.addressId() == null) {
            errors.put("addressId", "请选择收货地址");
        }
        if (request.productId() == null) {
            errors.put("productId", "请选择商品");
        }
        if (request.quantity() == null || request.quantity() < MIN_QUANTITY || request.quantity() > MAX_QUANTITY) {
            errors.put("quantity", "购买数量需为 " + MIN_QUANTITY + "-" + MAX_QUANTITY + " 的整数");
        }
        String contactPhone = PhoneUtils.normalize(request.contactPhone());
        if (contactPhone == null) {
            errors.put("contactPhone", "请输入正确的 11 位手机号");
        }
        if (!errors.isEmpty()) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        UserAddress address = addressMapper.findByIdAndUser(request.addressId(), userId);
        if (address == null) {
            errors.put("addressId", "收货地址不存在");
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        Product product = productMapper.findById(request.productId());
        if (product == null || product.getStatus() == null || product.getStatus() != 1) {
            errors.put("productId", "商品不存在或已下架");
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        if (product.getStock() == null || request.quantity() > product.getStock()) {
            errors.put("quantity", "库存不足");
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        long totalAmountCents;
        try {
            totalAmountCents = Math.multiplyExact(product.getPriceCents(), request.quantity().longValue());
        } catch (ArithmeticException ex) {
            errors.put("quantity", "订单金额超出上限");
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        if (productMapper.decreaseStock(product.getId(), request.quantity()) == 0) {
            errors.put("quantity", "库存不足");
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        userMapper.updatePhone(userId, contactPhone);

        LocalDateTime now = LocalDateTime.now(clock);
        Order order = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            Order candidate = Order.builder()
                    .orderNo(generateOrderNo(now))
                    .userId(userId)
                    .totalAmountCents(totalAmountCents)
                    .status(STATUS_PENDING_PAY)
                    .shippingAddress(address.getRegion() + " " + address.getDetailAddress())
                    .receiverName(address.getReceiverName())
                    .receiverPhone(contactPhone)
                    .createdAt(now)
                    .build();
            try {
                orderMapper.insert(candidate);
                order = candidate;
                break;
            } catch (DuplicateKeyException ex) {
                // 订单号全局唯一：冲突时重试生成
            }
        }
        if (order == null) {
            throw BusinessException.of(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "服务器内部错误");
        }
        orderItemMapper.insert(OrderItem.builder()
                .orderId(order.getId())
                .productId(product.getId())
                .productName(product.getName())
                .imageUrl(product.getImageUrl())
                .priceCents(product.getPriceCents())
                .quantity(request.quantity())
                .build());
        return getByOrderNo(userId, order.getOrderNo());
    }

    public List<OrderResponse> list(Long userId, String status) {
        List<Order> orders = orderMapper.findByUserId(userId, normalizeStatus(status));
        return assemble(orders);
    }

    public OrderResponse getByOrderNo(Long userId, String orderNo) {
        Order order = orderMapper.findByOrderNoAndUser(orderNo, userId);
        if (order == null) {
            throw BusinessException.notFound("订单不存在");
        }
        List<OrderItem> items = orderItemMapper.findByOrderId(order.getId());
        return toResponse(order, items, reviewedItemIds(items), false);
    }

    @Transactional
    public OrderResponse pay(Long userId, String orderNo, String paymentMethod) {
        Order order = requireOwnOrder(userId, orderNo);
        if (!STATUS_PENDING_PAY.equals(order.getStatus())) {
            throw stateConflict("当前订单状态不可支付");
        }
        String method = paymentMethod == null || paymentMethod.isBlank() ? PAYMENT_WECHAT : paymentMethod.trim().toUpperCase();
        if (!PAYMENT_WECHAT.equals(method)) {
            throw BusinessException.badRequest("不支持的支付方式");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (orderMapper.markPaid(orderNo, userId, method, now) == 0) {
            throw stateConflict("当前订单状态不可支付");
        }
        for (OrderItem item : orderItemMapper.findByOrderId(order.getId())) {
            productMapper.increaseSales(item.getProductId(), item.getQuantity());
        }
        return getByOrderNo(userId, orderNo);
    }

    @Transactional
    public OrderResponse cancel(Long userId, String orderNo) {
        Order order = requireOwnOrder(userId, orderNo);
        if (!STATUS_PENDING_PAY.equals(order.getStatus())) {
            throw stateConflict("仅待支付订单可以取消");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (orderMapper.markCancelled(orderNo, userId, now) == 0) {
            throw stateConflict("仅待支付订单可以取消");
        }
        restoreStock(order.getId());
        return getByOrderNo(userId, orderNo);
    }

    @Transactional
    public OrderResponse confirmReceipt(Long userId, String orderNo) {
        Order order = requireOwnOrder(userId, orderNo);
        if (!STATUS_SHIPPED.equals(order.getStatus())) {
            throw stateConflict("仅已发货订单可以确认收货");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (orderMapper.markCompleted(orderNo, userId, now) == 0) {
            throw stateConflict("仅已发货订单可以确认收货");
        }
        return getByOrderNo(userId, orderNo);
    }

    /**
     * 运营发货：订单状态 PAID → SHIPPED。
     */
    @Transactional
    public OrderResponse shipOrder(String orderNo) {
        Order order = orderMapper.findByOrderNo(orderNo);
        if (order == null) {
            throw BusinessException.notFound("订单不存在");
        }
        if (!STATUS_PAID.equals(order.getStatus())) {
            throw stateConflict("仅待发货订单可以发货");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (orderMapper.markShipped(orderNo, now) == 0) {
            throw stateConflict("仅待发货订单可以发货");
        }
        Order shipped = orderMapper.findByOrderNo(orderNo);
        if (shipped == null) {
            throw BusinessException.notFound("订单不存在");
        }
        List<OrderItem> items = orderItemMapper.findByOrderId(shipped.getId());
        return toResponse(shipped, items, reviewedItemIds(items), true);
    }

    /**
     * 后台视角：全部订单（可按状态筛选）。
     */
    public List<OrderResponse> adminList(String status) {
        List<Order> orders = orderMapper.findAll(normalizeStatus(status));
        return assemble(orders, true);
    }

    private List<OrderResponse> assemble(List<Order> orders) {
        return assemble(orders, false);
    }

    private List<OrderResponse> assemble(List<Order> orders, boolean maskPhone) {
        if (orders.isEmpty()) {
            return List.of();
        }
        List<Long> orderIds = orders.stream().map(Order::getId).toList();
        List<OrderItem> allItems = orderItemMapper.findByOrderIds(orderIds);
        Set<Long> reviewed = reviewedItemIds(allItems);
        Map<Long, List<OrderItem>> itemsByOrder = new java.util.HashMap<>();
        for (OrderItem item : allItems) {
            itemsByOrder.computeIfAbsent(item.getOrderId(), k -> new java.util.ArrayList<>()).add(item);
        }
        return orders.stream()
                .map(order -> toResponse(order, itemsByOrder.getOrDefault(order.getId(), List.of()), reviewed, maskPhone))
                .toList();
    }

    private Set<Long> reviewedItemIds(List<OrderItem> items) {
        List<Long> itemIds = items.stream().map(OrderItem::getId).filter(java.util.Objects::nonNull).toList();
        if (itemIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(reviewMapper.findReviewedOrderItemIds(itemIds));
    }

    private Order requireOwnOrder(Long userId, String orderNo) {
        Order order = orderMapper.findByOrderNoAndUser(orderNo, userId);
        if (order == null) {
            throw BusinessException.notFound("订单不存在");
        }
        return order;
    }

    private void restoreStock(Long orderId) {
        for (OrderItem item : orderItemMapper.findByOrderId(orderId)) {
            productMapper.increaseStock(item.getProductId(), item.getQuantity());
        }
    }

    private String normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        String normalized = status.trim().toUpperCase();
        if (!ALL_STATUSES.contains(normalized)) {
            throw BusinessException.badRequest("订单状态参数不正确");
        }
        return normalized;
    }

    private BusinessException stateConflict(String message) {
        return BusinessException.of(HttpStatus.CONFLICT, "INVALID_STATE_TRANSITION", message);
    }

    private String generateOrderNo(LocalDateTime now) {
        String suffix = String.format("%06d", RANDOM.nextInt(1_000_000));
        return "ORD" + now.format(ORDER_NO_FORMATTER) + suffix;
    }

    private OrderResponse toResponse(Order order, List<OrderItem> items, Set<Long> reviewed, boolean maskPhone) {
        List<OrderItemResponse> itemResponses = items.stream()
                .map(item -> new OrderItemResponse(
                        item.getId(),
                        item.getProductId(),
                        item.getProductName(),
                        item.getImageUrl(),
                        item.getPriceCents(),
                        item.getQuantity(),
                        reviewed.contains(item.getId())))
                .toList();
        return new OrderResponse(
                order.getId(),
                order.getOrderNo(),
                order.getUserId(),
                order.getUsername(),
                order.getTotalAmountCents(),
                order.getStatus(),
                order.getShippingAddress(),
                order.getReceiverName(),
                maskPhone ? PhoneUtils.maskPhone(order.getReceiverPhone()) : order.getReceiverPhone(),
                order.getPaymentMethod(),
                order.getCreatedAt(),
                order.getPaidAt(),
                order.getShippedAt(),
                order.getCompletedAt(),
                order.getCancelledAt(),
                order.getRefundedAt(),
                itemResponses);
    }
}
