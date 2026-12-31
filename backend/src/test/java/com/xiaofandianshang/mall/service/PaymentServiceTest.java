package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaofandianshang.mall.config.OrderProperties;
import com.xiaofandianshang.mall.config.WxPayProperties;
import com.xiaofandianshang.mall.dto.ConfirmPaymentCommand;
import com.xiaofandianshang.mall.dto.PayParamsResponse;
import com.xiaofandianshang.mall.dto.PaymentResponse;
import com.xiaofandianshang.mall.entity.Order;
import com.xiaofandianshang.mall.entity.OrderItem;
import com.xiaofandianshang.mall.entity.Payment;
import com.xiaofandianshang.mall.entity.User;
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

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaymentServiceTest {

    private OrderMapper orderMapper;
    private OrderItemMapper orderItemMapper;
    private UserMapper userMapper;
    private PaymentMapper paymentMapper;
    private StubConfirmationService confirmationService;
    private StubTimeoutService timeoutService;
    private WxPayProperties payProperties;
    private PaymentService service;
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai"));
    private final LocalDateTime NOW = LocalDateTime.of(2026, 12, 31, 13, 45, 0);

    static class StubConfirmationService extends PaymentConfirmationService {
        final List<ConfirmPaymentCommand> confirmed = new ArrayList<>();

        StubConfirmationService() {
            super(null, null, null, null, Clock.systemDefaultZone(), null, null);
        }

        @Override
        public void confirm(ConfirmPaymentCommand command) {
            confirmed.add(command);
        }

        @Override
        public void recordAnomaly(String orderNo, String transactionId, Long amountCents,
                                  String rawCallback, String reason) {
        }
    }

    static class StubTimeoutService extends OrderTimeoutService {
        final List<String> closedOrderNos = new ArrayList<>();

        StubTimeoutService() {
            super(null, null, null, null, null, Clock.systemDefaultZone());
        }

        @Override
        public boolean closeExpiredOrder(String orderNo, LocalDateTime now) {
            closedOrderNos.add(orderNo);
            return true;
        }
    }

    @BeforeEach
    void setUp() {
        orderMapper = mock(OrderMapper.class);
        orderItemMapper = mock(OrderItemMapper.class);
        userMapper = mock(UserMapper.class);
        paymentMapper = mock(PaymentMapper.class);
        ProductMapper productMapper = mock(ProductMapper.class);
        ReviewMapper reviewMapper = mock(ReviewMapper.class);
        OrderProperties orderProperties = new OrderProperties();
        confirmationService = new StubConfirmationService();
        timeoutService = new StubTimeoutService();
        payProperties = new WxPayProperties();
        payProperties.setMock(true);
        OrderService orderService = new OrderService(orderMapper, orderItemMapper, productMapper,
                mock(UserAddressMapper.class), reviewMapper, userMapper, mock(ProductSnapshotProvider.class),
                mock(StockLogMapper.class), paymentMapper, orderProperties, clock,
                mock(AuditService.class), mock(FunnelEventService.class), mock(StockAlertService.class));
        WechatPayGateway stubWechatGateway = new WechatPayGateway(payProperties, null, new ObjectMapper(), clock) {
            @Override
            public PayParamsResponse prepay(PayPrepayCommand command) {
                return new PayParamsResponse("wx-app", "1700000000", "nonce", "prepay_id=wx123", "RSA", "sign");
            }
        };
        service = new PaymentService(orderMapper, orderItemMapper, userMapper, paymentMapper,
                new MockPayGateway(clock), stubWechatGateway, payProperties,
                confirmationService, timeoutService, orderService, clock);
        when(orderItemMapper.findByOrderId(100L)).thenReturn(List.of(OrderItem.builder()
                .id(501L).orderId(100L).productId(7L).productTitle("机械键盘")
                .imageUrl("img").unitPriceCents(7900L).qty(2).subtotalCents(15800L).build()));
        when(reviewMapper.findReviewedOrderItemIds(any())).thenReturn(List.of());
        when(userMapper.findById(1L)).thenReturn(User.builder().id(1L).username("wx_a").openid("openid-1").build());
    }

    private Order order(String status, LocalDateTime expiresAt) {
        return Order.builder().id(100L).orderNo("ORD1").userId(1L).totalAmountCents(15800L)
                .status(status).receiverAddress("湖北省 武汉市 洪山区 1 号").receiverName("张三")
                .receiverPhone("13912345678").expiresAt(expiresAt).abnormalFlag(0)
                .createdAt(NOW).updatedAt(NOW).build();
    }

    @Test
    void mockModeConfirmsSynchronouslyAndReturnsPayParams() {
        Order pending = order("PENDING_PAY", NOW.plusMinutes(30));
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(pending);

        var response = service.pay(1L, "ORD1", "WECHAT");

        assertNotNull(response.payParams());
        assertTrue(response.payParams().packageValue().startsWith("prepay_id="));
        assertEquals("RSA", response.payParams().signType());
        assertEquals("mock-sign", response.payParams().paySign());
        assertNotNull(response.order());
        assertEquals(1, confirmationService.confirmed.size());
        ConfirmPaymentCommand command = confirmationService.confirmed.get(0);
        assertEquals("ORD1", command.orderNo());
        assertEquals(15800L, command.amountCents());
        assertTrue(command.transactionId().startsWith("MOCK-ORD1-"));
        assertTrue(command.rawCallback().contains("ORD1"));
        assertTrue(timeoutService.closedOrderNos.isEmpty());
    }

    @Test
    void realModeReturnsPayParamsAndKeepsOrderPendingWithoutPayment() {
        payProperties.setMock(false);
        Order pending = order("PENDING_PAY", NOW.plusMinutes(30));
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(pending);

        var response = service.pay(1L, "ORD1", null);

        assertEquals("prepay_id=wx123", response.payParams().packageValue());
        assertEquals("wx-app", response.payParams().appId());
        assertEquals("PENDING_PAY", response.order().status());
        assertTrue(confirmationService.confirmed.isEmpty());
        assertTrue(timeoutService.closedOrderNos.isEmpty());
    }

    @Test
    void expiredOrderReturns409AndClosesLazilyWithoutGatewayOrConfirm() {
        Order expired = order("PENDING_PAY", NOW);
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(expired);

        BusinessException ex = assertThrows(BusinessException.class, () -> service.pay(1L, "ORD1", "WECHAT"));

        assertEquals(409, ex.getStatus().value());
        assertEquals("ORDER_EXPIRED", ex.getCode());
        assertEquals(List.of("ORD1"), timeoutService.closedOrderNos);
        assertTrue(confirmationService.confirmed.isEmpty());
    }

    @Test
    void nonPendingOrderReturns409InvalidStateTransition() {
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(order("PAID", NOW.plusMinutes(30)));

        BusinessException ex = assertThrows(BusinessException.class, () -> service.pay(1L, "ORD1", "WECHAT"));

        assertEquals(409, ex.getStatus().value());
        assertEquals("INVALID_STATE_TRANSITION", ex.getCode());
        assertTrue(confirmationService.confirmed.isEmpty());
    }

    @Test
    void invalidPaymentChannelReturns400FieldError() {
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(order("PENDING_PAY", NOW.plusMinutes(30)));

        BusinessException ex = assertThrows(BusinessException.class, () -> service.pay(1L, "ORD1", "ALIPAY"));

        assertEquals(400, ex.getStatus().value());
        assertEquals("INVALID_REQUEST", ex.getCode());
        assertTrue(ex.getFieldErrors().containsKey("paymentMethod"));
        assertTrue(confirmationService.confirmed.isEmpty());
    }

    @Test
    void missingOrderReturns404() {
        BusinessException ex = assertThrows(BusinessException.class, () -> service.pay(1L, "ORD-X", "WECHAT"));
        assertEquals(404, ex.getStatus().value());
        assertEquals("NOT_FOUND", ex.getCode());
    }

    @Test
    void listAdminFiltersAndMapsPaymentsWithoutRawCallback() {
        Payment payment = Payment.builder().id(9L).orderId(100L).orderNo("ORD1").transactionId("WX123")
                .amountCents(15800L).payChannel("WECHAT").status("SUCCESS")
                .paidAt(NOW).rawCallback("{\"secret\":true}").createdAt(NOW).build();
        when(paymentMapper.findAdmin(null, "WX123", "SUCCESS")).thenReturn(List.of(payment));

        List<PaymentResponse> result = service.listAdmin(" ", " WX123 ", "success");

        assertEquals(1, result.size());
        PaymentResponse item = result.get(0);
        assertEquals("ORD1", item.orderNo());
        assertEquals("WX123", item.transactionId());
        assertEquals(15800L, item.amountCents());
        assertEquals("SUCCESS", item.status());
        assertEquals(NOW, item.paidAt());

        BusinessException ex = assertThrows(BusinessException.class, () -> service.listAdmin(null, null, "ALIPAY"));
        assertEquals(400, ex.getStatus().value());
        verify(paymentMapper, never()).findAdmin(null, null, "ALIPAY");
    }
}
