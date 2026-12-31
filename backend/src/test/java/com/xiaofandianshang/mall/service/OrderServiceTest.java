package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.config.OrderProperties;
import com.xiaofandianshang.mall.dto.OrderCreateRequest;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderServiceTest {

    private OrderMapper orderMapper;
    private OrderItemMapper orderItemMapper;
    private ProductMapper productMapper;
    private UserAddressMapper addressMapper;
    private ReviewMapper reviewMapper;
    private UserMapper userMapper;
    private ProductSnapshotProvider productSnapshotProvider;
    private StockLogMapper stockLogMapper;
    private PaymentMapper paymentMapper;
    private OrderProperties orderProperties;
    private AuditService auditService;
    private FunnelEventService funnelEventService;
    private AlertService alertService;
    private OrderService service;
    private static final String PHONE = "13912345678";
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai"));

    @BeforeEach
    void setUp() {
        orderMapper = mock(OrderMapper.class);
        orderItemMapper = mock(OrderItemMapper.class);
        productMapper = mock(ProductMapper.class);
        addressMapper = mock(UserAddressMapper.class);
        reviewMapper = mock(ReviewMapper.class);
        userMapper = mock(UserMapper.class);
        productSnapshotProvider = mock(ProductSnapshotProvider.class);
        stockLogMapper = mock(StockLogMapper.class);
        paymentMapper = mock(PaymentMapper.class);
        orderProperties = new OrderProperties();
        auditService = mock(AuditService.class);
        funnelEventService = mock(FunnelEventService.class);
        alertService = mock(AlertService.class);
        service = new OrderService(orderMapper, orderItemMapper, productMapper, addressMapper, reviewMapper,
                userMapper, productSnapshotProvider, stockLogMapper, paymentMapper, orderProperties, clock,
                auditService, funnelEventService, new StockAlertService(alertService));
    }

    private UserAddress address() {
        return UserAddress.builder().id(5L).userId(1L).receiverName("张三").phone("13800000000")
                .region("湖北省 武汉市").detailAddress("洪山区 1 号").isDefault(1).build();
    }

    private ProductSnapshot snapshot(long priceCents, int stock, String status) {
        return new ProductSnapshot(7L, "机械键盘", priceCents, status, stock, "img");
    }

    private Order order(String orderNo, String status) {
        return Order.builder().id(100L).orderNo(orderNo).userId(1L).totalAmountCents(15800L)
                .status(status).receiverAddress("湖北省 武汉市 洪山区 1 号").receiverName("张三")
                .receiverPhone(PHONE).expiresAt(LocalDateTime.now(clock).plusMinutes(30))
                .abnormalFlag(0).createdAt(LocalDateTime.now(clock)).updatedAt(LocalDateTime.now(clock)).build();
    }

    private OrderItem item() {
        return OrderItem.builder().id(501L).orderId(100L).productId(7L).productTitle("机械键盘")
                .imageUrl("img").unitPriceCents(7900L).qty(2).subtotalCents(15800L).build();
    }

    @Test
    void createSingleProductOrderUsesSnapshotAndWritesStockLogAndEvents() {
        when(addressMapper.findByIdAndUser(5L, 1L)).thenReturn(address());
        when(productSnapshotProvider.lockSnapshot(7L)).thenReturn(snapshot(7900L, 10, "on"));
        when(productMapper.decreaseStock(eq(7L), eq(2), any())).thenReturn(1);
        AtomicReference<Order> saved = new AtomicReference<>();
        when(orderMapper.insert(any(Order.class))).thenAnswer(inv -> {
            Order candidate = inv.getArgument(0);
            candidate.setId(100L);
            saved.set(candidate);
            return 1;
        });
        when(orderMapper.findByOrderNo(anyString())).thenAnswer(inv -> saved.get());
        when(orderItemMapper.findByOrderId(100L)).thenReturn(List.of(item()));

        var response = service.create(1L, new OrderCreateRequest(5L, 7L, 2, PHONE, " 尽快发货 "));

        ArgumentCaptor<Order> orderCaptor = ArgumentCaptor.forClass(Order.class);
        verify(orderMapper).insert(orderCaptor.capture());
        LocalDateTime fixedNow = LocalDateTime.of(2026, 12, 31, 13, 45, 0);
        assertEquals(15800L, orderCaptor.getValue().getTotalAmountCents());
        assertEquals("PENDING_PAY", orderCaptor.getValue().getStatus());
        assertTrue(orderCaptor.getValue().getOrderNo().startsWith("ORD"));
        assertEquals("尽快发货", orderCaptor.getValue().getRemark());
        assertEquals(fixedNow, orderCaptor.getValue().getCreatedAt());
        assertEquals(fixedNow.plusMinutes(30), orderCaptor.getValue().getExpiresAt());
        ArgumentCaptor<StockLog> logCaptor = ArgumentCaptor.forClass(StockLog.class);
        verify(stockLogMapper).insert(logCaptor.capture());
        assertEquals(7L, logCaptor.getValue().getProductId());
        assertEquals(10, logCaptor.getValue().getBeforeStock());
        assertEquals(8, logCaptor.getValue().getAfterStock());
        assertEquals(-2, logCaptor.getValue().getDelta());
        assertNull(logCaptor.getValue().getOperatorId());
        assertEquals("ORDER_CREATE:" + orderCaptor.getValue().getOrderNo(), logCaptor.getValue().getReason());
        verify(funnelEventService).recordServerEvent(eq("ORDER_CREATED"), eq(1L),
                eq(orderCaptor.getValue().getOrderNo()), eq(7L), eq(fixedNow));
        verify(alertService, never()).stockZero(anyLong(), anyInt(), anyInt(), anyString(), any(), any());
        assertEquals(15800L, response.totalAmountCents());
        assertEquals("PENDING_PAY", response.status());
        assertEquals(1, response.items().size());
        assertFalse(response.abnormalFlag());
    }

    @Test
    void createTriggersStockZeroAlertOnlyWhenStockBecomesZero() {
        when(addressMapper.findByIdAndUser(5L, 1L)).thenReturn(address());
        when(productSnapshotProvider.lockSnapshot(7L)).thenReturn(snapshot(7900L, 2, "on"));
        when(productMapper.decreaseStock(eq(7L), eq(2), any())).thenReturn(1);
        AtomicReference<Order> saved = new AtomicReference<>();
        when(orderMapper.insert(any(Order.class))).thenAnswer(inv -> {
            Order candidate = inv.getArgument(0);
            candidate.setId(100L);
            saved.set(candidate);
            return 1;
        });
        when(orderMapper.findByOrderNo(anyString())).thenAnswer(inv -> saved.get());
        when(orderItemMapper.findByOrderId(100L)).thenReturn(List.of(item()));

        service.create(1L, new OrderCreateRequest(5L, 7L, 2, PHONE, null));

        verify(alertService).stockZero(eq(7L), eq(2), eq(0), eq("ORDER_CREATE"),
                eq(saved.get().getOrderNo()), eq(null));
    }

    @Test
    void createNormalizesBlankRemarkToNullAndUsesConfiguredExpireMinutes() {
        orderProperties.setExpireMinutes(15);
        when(addressMapper.findByIdAndUser(5L, 1L)).thenReturn(address());
        when(productSnapshotProvider.lockSnapshot(7L)).thenReturn(snapshot(7900L, 10, "on"));
        when(productMapper.decreaseStock(eq(7L), eq(2), any())).thenReturn(1);
        AtomicReference<Order> saved = new AtomicReference<>();
        when(orderMapper.insert(any(Order.class))).thenAnswer(inv -> {
            Order candidate = inv.getArgument(0);
            candidate.setId(100L);
            saved.set(candidate);
            return 1;
        });
        when(orderMapper.findByOrderNo(anyString())).thenAnswer(inv -> saved.get());
        when(orderItemMapper.findByOrderId(100L)).thenReturn(List.of(item()));

        var response = service.create(1L, new OrderCreateRequest(5L, 7L, 2, PHONE, "   "));

        LocalDateTime fixedNow = LocalDateTime.of(2026, 12, 31, 13, 45, 0);
        assertNull(response.remark());
        assertEquals(fixedNow.plusMinutes(15), response.expiresAt());
    }

    @Test
    void createRejectsRemarkTooLongWithoutSideEffects() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.create(1L, new OrderCreateRequest(5L, 7L, 1, PHONE, "a".repeat(256))));
        assertEquals(400, ex.getStatus().value());
        assertEquals("INVALID_REQUEST", ex.getCode());
        assertTrue(ex.getFieldErrors().containsKey("remark"));
        verify(orderMapper, never()).insert(any());
        verify(productMapper, never()).decreaseStock(anyLong(), anyInt(), any());
        verify(stockLogMapper, never()).insert(any());
        verify(funnelEventService, never()).recordServerEvent(any(), any(), any(), any(), any());
    }

    @Test
    void createRejectsInvalidQuantityAndStock() {
        BusinessException badQuantity = assertThrows(BusinessException.class,
                () -> service.create(1L, new OrderCreateRequest(5L, 7L, 0, PHONE, null)));
        assertEquals(400, badQuantity.getStatus().value());
        assertTrue(badQuantity.getFieldErrors().containsKey("quantity"));
        verify(orderMapper, never()).insert(any());

        when(addressMapper.findByIdAndUser(5L, 1L)).thenReturn(address());
        when(productSnapshotProvider.lockSnapshot(7L)).thenReturn(snapshot(7900L, 1, "on"));
        BusinessException stock = assertThrows(BusinessException.class,
                () -> service.create(1L, new OrderCreateRequest(5L, 7L, 2, PHONE, null)));
        assertEquals(400, stock.getStatus().value());
        assertTrue(stock.getFieldErrors().containsKey("quantity"));
        verify(productMapper, never()).decreaseStock(anyLong(), anyInt(), any());
    }

    @Test
    void createRollsBackWhenConditionalStockDecreaseAffectsZeroRows() {
        when(addressMapper.findByIdAndUser(5L, 1L)).thenReturn(address());
        when(productSnapshotProvider.lockSnapshot(7L)).thenReturn(snapshot(7900L, 5, "on"));
        when(orderMapper.insert(any(Order.class))).thenAnswer(inv -> {
            Order candidate = inv.getArgument(0);
            candidate.setId(100L);
            return 1;
        });
        when(productMapper.decreaseStock(eq(7L), eq(2), any())).thenReturn(0);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.create(1L, new OrderCreateRequest(5L, 7L, 2, PHONE, null)));

        assertEquals(400, ex.getStatus().value());
        assertTrue(ex.getFieldErrors().containsKey("quantity"));
        verify(stockLogMapper, never()).insert(any());
        verify(orderItemMapper, never()).insert(any());
        verify(userMapper, never()).updatePhone(anyLong(), anyString());
        verify(funnelEventService, never()).recordServerEvent(any(), any(), any(), any(), any());
    }

    @Test
    void createRejectsNonOnSaleProduct() {
        when(addressMapper.findByIdAndUser(5L, 1L)).thenReturn(address());
        when(productSnapshotProvider.lockSnapshot(7L)).thenReturn(snapshot(7900L, 5, "off"));
        BusinessException off = assertThrows(BusinessException.class,
                () -> service.create(1L, new OrderCreateRequest(5L, 7L, 1, PHONE, null)));
        assertEquals(400, off.getStatus().value());
        assertTrue(off.getFieldErrors().containsKey("productId"));

        when(productSnapshotProvider.lockSnapshot(7L)).thenReturn(snapshot(7900L, 5, "draft"));
        BusinessException draft = assertThrows(BusinessException.class,
                () -> service.create(1L, new OrderCreateRequest(5L, 7L, 1, PHONE, null)));
        assertTrue(draft.getFieldErrors().containsKey("productId"));
        verify(orderMapper, never()).insert(any());
    }

    @Test
    void createRejectsMissingOrInvalidContactPhoneWithoutSideEffects() {
        for (String bad : new String[]{null, "", "   ", "1391234567", "12912345678", "139 1234 5678", "1391234567a"}) {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.create(1L, new OrderCreateRequest(5L, 7L, 1, bad, null)));
            assertEquals(400, ex.getStatus().value());
            assertTrue(ex.getFieldErrors().containsKey("contactPhone"));
        }
        verify(productSnapshotProvider, never()).lockSnapshot(anyLong());
        verify(productMapper, never()).decreaseStock(anyLong(), anyInt(), any());
        verify(orderMapper, never()).insert(any());
    }

    @Test
    void adminPageDefaultsToPaidWithPaginationAndMasksPhone() {
        Order order = Order.builder().id(100L).orderNo("ORD1").userId(1L).username("wx_a")
                .totalAmountCents(7900L).status("PAID").receiverName("张三").receiverPhone(PHONE)
                .receiverAddress("湖北省 武汉市 洪山区 1 号").remark("备注")
                .createdAt(LocalDateTime.now(clock)).updatedAt(LocalDateTime.now(clock)).build();
        OrderItem item = OrderItem.builder().id(501L).orderId(100L).productId(7L).productTitle("机械键盘")
                .imageUrl("img").unitPriceCents(7900L).qty(1).subtotalCents(7900L).build();
        Payment payment = Payment.builder().id(9L).orderId(100L).orderNo("ORD1").transactionId("WX123")
                .amountCents(7900L).payChannel("WECHAT").status("SUCCESS")
                .paidAt(LocalDateTime.now(clock)).build();
        when(orderMapper.countAdmin("PAID", null)).thenReturn(1L);
        when(orderMapper.findAdminPage("PAID", null, 0, 20)).thenReturn(List.of(order));
        when(orderItemMapper.findByOrderIds(List.of(100L))).thenReturn(List.of(item));
        when(reviewMapper.findReviewedOrderItemIds(List.of(501L))).thenReturn(List.of());
        when(paymentMapper.findByOrderIds(List.of(100L))).thenReturn(List.of(payment));

        var page = service.adminPage(null, null, null, null);

        assertEquals(1L, page.total());
        assertEquals(1, page.page());
        assertEquals(20, page.size());
        assertEquals("139****5678", page.items().get(0).receiverPhone());
        assertEquals("WX123", page.items().get(0).payment().transactionId());

        when(orderMapper.countAdmin(null, null)).thenReturn(5L);
        when(orderMapper.findAdminPage(null, null, 2, 2)).thenReturn(List.of(order));
        var allPage = service.adminPage("ALL", null, 2, 2);
        assertEquals(5L, allPage.total());
        assertEquals(2, allPage.page());
        assertEquals(2, allPage.size());
    }

    @Test
    void adminPageClampsSizeAndRejectsInvalidParams() {
        when(orderMapper.countAdmin("PAID", null)).thenReturn(0L);
        var clamped = service.adminPage(null, null, 1, 100);
        assertEquals(50, clamped.size());

        BusinessException badStatus = assertThrows(BusinessException.class,
                () -> service.adminPage("UNKNOWN", null, 1, 20));
        assertEquals(400, badStatus.getStatus().value());
        assertEquals("INVALID_REQUEST", badStatus.getCode());
        assertTrue(badStatus.getFieldErrors().containsKey("status"));

        BusinessException badPage = assertThrows(BusinessException.class,
                () -> service.adminPage(null, null, 0, 20));
        assertEquals(400, badPage.getStatus().value());
        assertTrue(badPage.getFieldErrors().containsKey("page"));

        BusinessException badSize = assertThrows(BusinessException.class,
                () -> service.adminPage(null, null, 1, 0));
        assertTrue(badSize.getFieldErrors().containsKey("size"));
    }

    @Test
    void adminOrderDetailNotFoundAndBuyerKeepsFullPhone() {
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(null);
        BusinessException missing = assertThrows(BusinessException.class, () -> service.getAdminOrder("ORD1"));
        assertEquals(404, missing.getStatus().value());

        Order order = Order.builder().id(100L).orderNo("ORD1").userId(1L).totalAmountCents(7900L)
                .status("PAID").receiverName("张三").receiverPhone(PHONE)
                .receiverAddress("湖北省 武汉市 洪山区 1 号").createdAt(LocalDateTime.now(clock)).build();
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(order);
        when(orderItemMapper.findByOrderId(100L)).thenReturn(List.of());
        assertEquals("139****5678", service.getAdminOrder("ORD1").receiverPhone());
        assertEquals(PHONE, service.getByOrderNo(1L, "ORD1").receiverPhone());
    }

    @Test
    void buyerQueryingOthersOrderReturns403WithoutLeakingFields() {
        Order other = Order.builder().id(100L).orderNo("ORD1").userId(2L).totalAmountCents(7900L)
                .status("PAID").receiverName("张三").receiverPhone(PHONE)
                .receiverAddress("湖北省 武汉市").createdAt(LocalDateTime.now(clock)).build();
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(other);

        BusinessException detail = assertThrows(BusinessException.class, () -> service.getByOrderNo(1L, "ORD1"));
        assertEquals(403, detail.getStatus().value());
        assertEquals("FORBIDDEN", detail.getCode());
        assertNull(detail.getFieldErrors());

        BusinessException cancel = assertThrows(BusinessException.class, () -> service.cancel(1L, "ORD1"));
        assertEquals(403, cancel.getStatus().value());

        BusinessException confirm = assertThrows(BusinessException.class, () -> service.confirmReceipt(1L, "ORD1"));
        assertEquals(403, confirm.getStatus().value());

        when(orderMapper.findByOrderNo("ORD-MISSING")).thenReturn(null);
        BusinessException missing = assertThrows(BusinessException.class, () -> service.getByOrderNo(1L, "ORD-MISSING"));
        assertEquals(404, missing.getStatus().value());
        verify(orderMapper, never()).markCancelled(anyString(), anyLong(), any());
    }

    @Test
    void shipWritesLogisticsAuditAndFunnelEvent() {
        Order paid = Order.builder().id(100L).orderNo("ORD1").userId(1L).totalAmountCents(7900L)
                .status("PAID").receiverName("张三").receiverPhone(PHONE)
                .receiverAddress("湖北省 武汉市").createdAt(LocalDateTime.now(clock)).build();
        Order shipped = Order.builder().id(100L).orderNo("ORD1").userId(1L).totalAmountCents(7900L)
                .status("SHIPPED").shippingCompany("顺丰速运").shippingNo("SF1234567890")
                .receiverName("张三").receiverPhone(PHONE).receiverAddress("湖北省 武汉市")
                .shippedAt(LocalDateTime.now(clock)).createdAt(LocalDateTime.now(clock)).build();
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(paid, shipped);
        when(orderMapper.markShippedWithLogistics(eq("ORD1"), eq("顺丰速运"), eq("SF1234567890"), any()))
                .thenReturn(1);
        when(orderItemMapper.findByOrderId(100L)).thenReturn(List.of(item()));
        when(paymentMapper.findByOrderNo("ORD1")).thenReturn(null);

        var response = service.shipOrder("ORD1", new ShipRequest(" 顺丰速运 ", " SF1234567890 "), 9L);

        assertEquals("SHIPPED", response.status());
        assertEquals("顺丰速运", response.shippingCompany());
        assertEquals("SF1234567890", response.shippingNo());
        assertEquals("139****5678", response.receiverPhone());
        verify(auditService).record(eq(9L), eq("ORDER_SHIP"), eq("ORDER"), eq(100L), any(), any());
        verify(funnelEventService).recordServerEvent(eq("ORDER_SHIPPED"), eq(1L), eq("ORD1"), eq(7L), any());
    }

    @Test
    void shipIsIdempotentForSameLogisticsAndConflictsForDifferentLogisticsOrNonPaid() {
        Order shipped = Order.builder().id(100L).orderNo("ORD1").userId(1L).totalAmountCents(7900L)
                .status("SHIPPED").shippingCompany("顺丰速运").shippingNo("SF1234567890")
                .receiverName("张三").receiverPhone(PHONE).receiverAddress("湖北省 武汉市").build();
        OrderItem item = item();
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(shipped);
        when(orderItemMapper.findByOrderId(100L)).thenReturn(List.of(item));
        when(paymentMapper.findByOrderNo("ORD1")).thenReturn(null);

        var idempotent = service.shipOrder("ORD1", new ShipRequest("顺丰速运", "SF1234567890"), 9L);
        assertEquals("SHIPPED", idempotent.status());
        verify(orderMapper, never()).markShippedWithLogistics(anyString(), anyString(), anyString(), any());
        verify(auditService, never()).record(any(), any(), any(), any(), any(), any());
        verify(funnelEventService, never()).recordServerEvent(any(), any(), any(), any(), any());

        BusinessException different = assertThrows(BusinessException.class,
                () -> service.shipOrder("ORD1", new ShipRequest("顺丰速运", "SF-OTHER"), 9L));
        assertEquals(409, different.getStatus().value());
        assertEquals("INVALID_STATE_TRANSITION", different.getCode());

        when(orderMapper.findByOrderNo("ORD2")).thenReturn(order("ORD2", "PENDING_PAY"));
        BusinessException nonPaid = assertThrows(BusinessException.class,
                () -> service.shipOrder("ORD2", new ShipRequest("顺丰速运", "SF1"), 9L));
        assertEquals(409, nonPaid.getStatus().value());
        assertEquals("INVALID_STATE_TRANSITION", nonPaid.getCode());

        when(orderMapper.findByOrderNo("ORD3")).thenReturn(null);
        BusinessException missing = assertThrows(BusinessException.class,
                () -> service.shipOrder("ORD3", new ShipRequest("顺丰速运", "SF1"), 9L));
        assertEquals(404, missing.getStatus().value());
    }

    @Test
    void shipValidatesLogisticsFieldsWithoutSideEffects() {
        for (ShipRequest bad : new ShipRequest[]{
                new ShipRequest(" ", "SF1"), new ShipRequest(null, "SF1"),
                new ShipRequest("顺丰", " "), new ShipRequest("顺丰", null),
                new ShipRequest("a".repeat(65), "SF1"), new ShipRequest("顺丰", "b".repeat(65))}) {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.shipOrder("ORD1", bad, 9L));
            assertEquals(400, ex.getStatus().value());
            assertEquals("INVALID_REQUEST", ex.getCode());
            assertTrue(ex.getFieldErrors().containsKey("shippingCompany")
                    || ex.getFieldErrors().containsKey("shippingNo"));
        }
        verify(orderMapper, never()).findByOrderNo(anyString());
        verify(orderMapper, never()).markShippedWithLogistics(anyString(), anyString(), anyString(), any());
    }

    @Test
    void cancelOnlyFromPendingPayAndRestoresStockWithLog() {
        Order pending = order("ORD1", "PENDING_PAY");
        Order cancelled = order("ORD1", "CANCELLED");
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(pending, cancelled);
        when(orderMapper.markCancelled(eq("ORD1"), eq(1L), any())).thenReturn(1);
        when(orderItemMapper.findByOrderId(100L)).thenReturn(List.of(item()));
        when(productSnapshotProvider.lockSnapshot(7L)).thenReturn(snapshot(7900L, 8, "on"));

        var response = service.cancel(1L, "ORD1");
        assertEquals("CANCELLED", response.status());
        verify(productMapper).increaseStock(eq(7L), eq(2), any());
        ArgumentCaptor<StockLog> logCaptor = ArgumentCaptor.forClass(StockLog.class);
        verify(stockLogMapper).insert(logCaptor.capture());
        assertEquals(8, logCaptor.getValue().getBeforeStock());
        assertEquals(10, logCaptor.getValue().getAfterStock());
        assertEquals("ORDER_CANCEL:ORD1", logCaptor.getValue().getReason());

        when(orderMapper.findByOrderNo("ORD2")).thenReturn(order("ORD2", "PAID"));
        BusinessException ex = assertThrows(BusinessException.class, () -> service.cancel(1L, "ORD2"));
        assertEquals(409, ex.getStatus().value());
        assertEquals("INVALID_STATE_TRANSITION", ex.getCode());
    }

    @Test
    void confirmOnlyFromShipped() {
        Order shipped = order("ORD1", "SHIPPED");
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(shipped, order("ORD1", "COMPLETED"));
        when(orderMapper.markCompleted(eq("ORD1"), eq(1L), any())).thenReturn(1);
        when(orderItemMapper.findByOrderId(100L)).thenReturn(List.of());
        assertEquals("COMPLETED", service.confirmReceipt(1L, "ORD1").status());

        when(orderMapper.findByOrderNo("ORD3")).thenReturn(order("ORD3", "PENDING_PAY"));
        BusinessException confirmEx = assertThrows(BusinessException.class, () -> service.confirmReceipt(1L, "ORD3"));
        assertEquals(409, confirmEx.getStatus().value());
        assertEquals("INVALID_STATE_TRANSITION", confirmEx.getCode());
    }

    @Test
    void listRejectsUnknownStatus() {
        BusinessException ex = assertThrows(BusinessException.class, () -> service.list(1L, "PENDING"));
        assertEquals(400, ex.getStatus().value());
        verify(orderMapper, never()).findByUserId(anyLong(), anyString());
        verify(orderMapper, never()).findByUserId(1L, null);
    }
}
