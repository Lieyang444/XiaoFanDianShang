package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.config.OrderProperties;
import com.xiaofandianshang.mall.dto.OrderCreateRequest;
import com.xiaofandianshang.mall.dto.OrderItemResponse;
import com.xiaofandianshang.mall.dto.OrderResponse;
import com.xiaofandianshang.mall.dto.PageResponse;
import com.xiaofandianshang.mall.dto.PaymentSummary;
import com.xiaofandianshang.mall.dto.ProductSnapshot;
import com.xiaofandianshang.mall.dto.ShipRequest;
import com.xiaofandianshang.mall.entity.Order;
import com.xiaofandianshang.mall.entity.OrderItem;
import com.xiaofandianshang.mall.entity.Payment;
import com.xiaofandianshang.mall.entity.StockLog;
import com.xiaofandianshang.mall.entity.UserAddress;
import com.xiaofandianshang.mall.repository.OrderItemMapper;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.repository.PaymentMapper;
import com.xiaofandianshang.mall.repository.ProductMapper;
import com.xiaofandianshang.mall.repository.ReviewMapper;
import com.xiaofandianshang.mall.repository.StockLogMapper;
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
import java.util.HashMap;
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
    private static final int MIN_QUANTITY = 1;
    private static final int MAX_QUANTITY = 99;
    private static final int REMARK_MAX_LENGTH = 255;
    private static final int LOGISTICS_MAX_LENGTH = 64;
    private static final DateTimeFormatter ORDER_NO_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final ProductMapper productMapper;
    private final UserAddressMapper addressMapper;
    private final ReviewMapper reviewMapper;
    private final UserMapper userMapper;
    private final ProductSnapshotProvider productSnapshotProvider;
    private final StockLogMapper stockLogMapper;
    private final PaymentMapper paymentMapper;
    private final OrderProperties orderProperties;
    private final Clock clock;
    private final AuditService auditService;
    private final FunnelEventService funnelEventService;
    private final StockAlertService stockAlertService;

    /**
     * 单笔订单仅含 1 个商品：直接购买 { addressId, productId, quantity, contactPhone, remark? }，金额以分计算。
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
        String remark = null;
        if (request.remark() != null) {
            String trimmed = request.remark().strip();
            if (trimmed.length() > REMARK_MAX_LENGTH) {
                errors.put("remark", "备注不能超过 " + REMARK_MAX_LENGTH + " 个字符");
            } else if (!trimmed.isEmpty()) {
                remark = trimmed;
            }
        }
        if (!errors.isEmpty()) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        UserAddress address = addressMapper.findByIdAndUser(request.addressId(), userId);
        if (address == null) {
            errors.put("addressId", "收货地址不存在");
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        ProductSnapshot snapshot = productSnapshotProvider.lockSnapshot(request.productId());
        if (snapshot == null || !ProductService.STATUS_ON.equals(snapshot.status())) {
            errors.put("productId", "商品不存在或已下架");
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        if (snapshot.stock() == null || request.quantity() > snapshot.stock()) {
            errors.put("quantity", "库存不足");
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        long subtotalCents;
        try {
            subtotalCents = Math.multiplyExact(snapshot.priceCents(), request.quantity().longValue());
        } catch (ArithmeticException ex) {
            errors.put("quantity", "订单金额超出上限");
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        long totalAmountCents = subtotalCents;

        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime expiresAt = now.plusMinutes(orderProperties.getExpireMinutes());
        String finalRemark = remark;
        Order order = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            Order candidate = Order.builder()
                    .orderNo(generateOrderNo(now))
                    .userId(userId)
                    .totalAmountCents(totalAmountCents)
                    .status(STATUS_PENDING_PAY)
                    .receiverAddress(address.getRegion() + " " + address.getDetailAddress())
                    .receiverName(address.getReceiverName())
                    .receiverPhone(contactPhone)
                    .remark(finalRemark)
                    .expiresAt(expiresAt)
                    .abnormalFlag(0)
                    .createdAt(now)
                    .updatedAt(now)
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
        if (productMapper.decreaseStock(snapshot.id(), request.quantity(), now) == 0) {
            errors.put("quantity", "库存不足");
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        int beforeStock = snapshot.stock() == null ? 0 : snapshot.stock();
        int afterStock = beforeStock - request.quantity();
        stockLogMapper.insert(StockLog.builder()
                .productId(snapshot.id())
                .beforeStock(beforeStock)
                .afterStock(afterStock)
                .delta(-request.quantity())
                .operatorId(null)
                .reason("ORDER_CREATE:" + order.getOrderNo())
                .createdAt(now)
                .build());
        stockAlertService.alertIfZero(snapshot.id(), beforeStock, afterStock,
                "ORDER_CREATE", order.getOrderNo(), null);
        userMapper.updatePhone(userId, contactPhone);
        orderItemMapper.insert(OrderItem.builder()
                .orderId(order.getId())
                .productId(snapshot.id())
                .productTitle(snapshot.title())
                .imageUrl(snapshot.coverUrl())
                .unitPriceCents(snapshot.priceCents())
                .qty(request.quantity())
                .subtotalCents(subtotalCents)
                .build());
        funnelEventService.recordServerEvent(FunnelEventService.TYPE_ORDER_CREATED, userId,
                order.getOrderNo(), snapshot.id(), now);
        return getByOrderNo(userId, order.getOrderNo());
    }

    public List<OrderResponse> list(Long userId, String status) {
        List<Order> orders = orderMapper.findByUserId(userId, normalizeStatus(status));
        return assemble(orders, false);
    }

    public OrderResponse getByOrderNo(Long userId, String orderNo) {
        Order order = requireOwnOrder(userId, orderNo, "无权查看该订单");
        List<OrderItem> items = orderItemMapper.findByOrderId(order.getId());
        return toResponse(order, items, reviewedItemIds(items), false, paymentMapper.findByOrderNo(orderNo));
    }

    @Transactional
    public OrderResponse cancel(Long userId, String orderNo) {
        Order order = requireOwnOrder(userId, orderNo, "无权操作该订单");
        if (!STATUS_PENDING_PAY.equals(order.getStatus())) {
            throw stateConflict("仅待支付订单可以取消");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (orderMapper.markCancelled(orderNo, userId, now) == 0) {
            throw stateConflict("仅待支付订单可以取消");
        }
        restoreStock(order.getId(), "ORDER_CANCEL:" + order.getOrderNo(), now);
        return getByOrderNo(userId, orderNo);
    }

    @Transactional
    public OrderResponse confirmReceipt(Long userId, String orderNo) {
        Order order = requireOwnOrder(userId, orderNo, "无权操作该订单");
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
     * 运营发货：校验物流信息，PAID → SHIPPED 并写物流字段；相同物流重复提交幂等，不同物流/非 PAID 409。
     */
    @Transactional
    public OrderResponse shipOrder(String orderNo, ShipRequest request, Long operatorId) {
        Map<String, String> errors = new LinkedHashMap<>();
        String company = request == null || request.shippingCompany() == null ? "" : request.shippingCompany().strip();
        String shippingNo = request == null || request.shippingNo() == null ? "" : request.shippingNo().strip();
        if (company.isEmpty() || company.length() > LOGISTICS_MAX_LENGTH) {
            errors.put("shippingCompany", "物流公司长度需为 1-" + LOGISTICS_MAX_LENGTH + " 个字符");
        }
        if (shippingNo.isEmpty() || shippingNo.length() > LOGISTICS_MAX_LENGTH) {
            errors.put("shippingNo", "物流单号长度需为 1-" + LOGISTICS_MAX_LENGTH + " 个字符");
        }
        if (!errors.isEmpty()) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        Order order = orderMapper.findByOrderNo(orderNo);
        if (order == null) {
            throw BusinessException.notFound("订单不存在");
        }
        if (STATUS_SHIPPED.equals(order.getStatus())) {
            if (company.equals(order.getShippingCompany()) && shippingNo.equals(order.getShippingNo())) {
                return adminView(order);
            }
            throw stateConflict("订单已发货，物流信息不可修改");
        }
        if (!STATUS_PAID.equals(order.getStatus())) {
            throw stateConflict("仅待发货订单可以发货");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (orderMapper.markShippedWithLogistics(orderNo, company, shippingNo, now) == 0) {
            Order latest = orderMapper.findByOrderNo(orderNo);
            if (latest != null && STATUS_SHIPPED.equals(latest.getStatus())
                    && company.equals(latest.getShippingCompany())
                    && shippingNo.equals(latest.getShippingNo())) {
                return adminView(latest);
            }
            throw stateConflict("仅待发货订单可以发货");
        }
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("status", STATUS_PAID);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("status", STATUS_SHIPPED);
        after.put("shippingCompany", company);
        after.put("shippingNo", shippingNo);
        after.put("shippedAt", now.toString());
        auditService.record(operatorId, AuditService.ACTION_ORDER_SHIP, AuditService.TARGET_ORDER,
                order.getId(), before, after);
        List<OrderItem> items = orderItemMapper.findByOrderId(order.getId());
        Long productId = items.isEmpty() ? null : items.get(0).getProductId();
        funnelEventService.recordServerEvent(FunnelEventService.TYPE_ORDER_SHIPPED, order.getUserId(),
                orderNo, productId, now);
        Order shipped = orderMapper.findByOrderNo(orderNo);
        return toResponse(shipped == null ? order : shipped, items, reviewedItemIds(items), true,
                paymentMapper.findByOrderNo(orderNo));
    }

    /**
     * 后台分页看板：status 缺省 PAID，ALL 查全部；page/size 默认 1/20，size 上限 50（超出钳制）。
     */
    public PageResponse<OrderResponse> adminPage(String status, Boolean abnormal, Integer page, Integer size) {
        String normalizedStatus;
        if (status == null || status.isBlank()) {
            normalizedStatus = STATUS_PAID;
        } else {
            String candidate = status.trim().toUpperCase();
            if ("ALL".equals(candidate)) {
                normalizedStatus = null;
            } else if (ALL_STATUSES.contains(candidate)) {
                normalizedStatus = candidate;
            } else {
                Map<String, String> statusErrors = new LinkedHashMap<>();
                statusErrors.put("status", "订单状态参数不正确");
                throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                        "订单状态参数不正确", statusErrors);
            }
        }
        Map<String, String> errors = new LinkedHashMap<>();
        Paging.Params params = Paging.parse(page, size, 20, 50, errors);
        if (!errors.isEmpty() || params == null) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        long total = orderMapper.countAdmin(normalizedStatus, abnormal);
        List<OrderResponse> items = total == 0
                ? List.of()
                : assemble(orderMapper.findAdminPage(normalizedStatus, abnormal, params.offset(), params.size()), true);
        return new PageResponse<>(items, total, params.page(), params.size());
    }

    public OrderResponse getAdminOrder(String orderNo) {
        Order order = orderMapper.findByOrderNo(orderNo);
        if (order == null) {
            throw BusinessException.notFound("订单不存在");
        }
        List<OrderItem> items = orderItemMapper.findByOrderId(order.getId());
        return toResponse(order, items, reviewedItemIds(items), true, paymentMapper.findByOrderNo(orderNo));
    }

    private OrderResponse adminView(Order order) {
        List<OrderItem> items = orderItemMapper.findByOrderId(order.getId());
        return toResponse(order, items, reviewedItemIds(items), true, paymentMapper.findByOrderNo(order.getOrderNo()));
    }

    private List<OrderResponse> assemble(List<Order> orders, boolean maskPhone) {
        if (orders.isEmpty()) {
            return List.of();
        }
        List<Long> orderIds = orders.stream().map(Order::getId).toList();
        List<OrderItem> allItems = orderItemMapper.findByOrderIds(orderIds);
        Set<Long> reviewed = reviewedItemIds(allItems);
        Map<Long, List<OrderItem>> itemsByOrder = new HashMap<>();
        for (OrderItem item : allItems) {
            itemsByOrder.computeIfAbsent(item.getOrderId(), k -> new java.util.ArrayList<>()).add(item);
        }
        Map<Long, Payment> paymentsByOrder = new HashMap<>();
        for (Payment payment : paymentMapper.findByOrderIds(orderIds)) {
            paymentsByOrder.put(payment.getOrderId(), payment);
        }
        return orders.stream()
                .map(order -> toResponse(order, itemsByOrder.getOrDefault(order.getId(), List.of()), reviewed,
                        maskPhone, paymentsByOrder.get(order.getId())))
                .toList();
    }

    private Set<Long> reviewedItemIds(List<OrderItem> items) {
        List<Long> itemIds = items.stream().map(OrderItem::getId).filter(java.util.Objects::nonNull).toList();
        if (itemIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(reviewMapper.findReviewedOrderItemIds(itemIds));
    }

    private Order requireOwnOrder(Long userId, String orderNo, String forbiddenMessage) {
        Order order = orderMapper.findByOrderNo(orderNo);
        if (order == null) {
            throw BusinessException.notFound("订单不存在");
        }
        if (!order.getUserId().equals(userId)) {
            throw BusinessException.forbidden(forbiddenMessage);
        }
        return order;
    }

    private void restoreStock(Long orderId, String reason, LocalDateTime now) {
        for (OrderItem item : orderItemMapper.findByOrderId(orderId)) {
            ProductSnapshot snapshot = productSnapshotProvider.lockSnapshot(item.getProductId());
            if (snapshot == null) {
                continue;
            }
            int before = snapshot.stock() == null ? 0 : snapshot.stock();
            productMapper.increaseStock(item.getProductId(), item.getQty(), now);
            stockLogMapper.insert(StockLog.builder()
                    .productId(item.getProductId())
                    .beforeStock(before)
                    .afterStock(before + item.getQty())
                    .delta(item.getQty())
                    .operatorId(null)
                    .reason(reason)
                    .createdAt(now)
                    .build());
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

    private OrderResponse toResponse(Order order, List<OrderItem> items, Set<Long> reviewed, boolean maskPhone,
                                     Payment payment) {
        List<OrderItemResponse> itemResponses = items.stream()
                .map(item -> new OrderItemResponse(
                        item.getId(),
                        item.getProductId(),
                        item.getProductTitle(),
                        item.getImageUrl(),
                        item.getUnitPriceCents(),
                        item.getQty(),
                        item.getSubtotalCents(),
                        reviewed.contains(item.getId())))
                .toList();
        PaymentSummary paymentSummary = payment == null ? null : new PaymentSummary(
                payment.getTransactionId(),
                payment.getPayChannel(),
                payment.getStatus(),
                payment.getPaidAt());
        return new OrderResponse(
                order.getId(),
                order.getOrderNo(),
                order.getUserId(),
                order.getUsername(),
                order.getTotalAmountCents(),
                order.getStatus(),
                order.getReceiverAddress(),
                order.getReceiverName(),
                maskPhone ? PhoneUtils.maskPhone(order.getReceiverPhone()) : order.getReceiverPhone(),
                order.getRemark(),
                order.getExpiresAt(),
                order.getShippingCompany(),
                order.getShippingNo(),
                order.getAbnormalFlag() != null && order.getAbnormalFlag() == 1,
                order.getAbnormalReason(),
                order.getPaymentMethod(),
                order.getCreatedAt(),
                order.getPaidAt(),
                order.getShippedAt(),
                order.getCompletedAt(),
                order.getCancelledAt(),
                order.getRefundedAt(),
                paymentSummary,
                itemResponses);
    }
}
