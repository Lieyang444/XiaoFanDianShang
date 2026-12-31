package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.OrderCreateRequest;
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
        service = new OrderService(orderMapper, orderItemMapper, productMapper, addressMapper, reviewMapper, userMapper, clock);
    }

    private UserAddress address() {
        return UserAddress.builder().id(5L).userId(1L).receiverName("张三").phone("13800000000")
                .region("湖北省 武汉市").detailAddress("洪山区 1 号").isDefault(1).build();
    }

    private Product product(long priceCents, int stock) {
        return Product.builder().id(7L).name("机械键盘").imageUrl("img").priceCents(priceCents)
                .stock(stock).status(1).build();
    }

    private Order order(String orderNo, String status) {
        return Order.builder().id(100L).orderNo(orderNo).userId(1L).totalAmountCents(15800L)
                .status(status).createdAt(LocalDateTime.now(clock)).build();
    }

    private OrderItem item() {
        return OrderItem.builder().id(501L).orderId(100L).productId(7L).productName("机械键盘")
                .imageUrl("img").priceCents(7900L).quantity(2).build();
    }

    @Test
    void createSingleProductOrderComputesCentsExactly() {
        when(addressMapper.findByIdAndUser(5L, 1L)).thenReturn(address());
        when(productMapper.findById(7L)).thenReturn(product(7900L, 10));
        when(productMapper.decreaseStock(7L, 2)).thenReturn(1);
        AtomicReference<Order> saved = new AtomicReference<>();
        when(orderMapper.insert(any(Order.class))).thenAnswer(inv -> {
            Order candidate = inv.getArgument(0);
            candidate.setId(100L);
            saved.set(candidate);
            return 1;
        });
        when(orderMapper.findByOrderNoAndUser(anyString(), eq(1L))).thenAnswer(inv -> saved.get());
        when(orderItemMapper.findByOrderId(100L)).thenReturn(List.of(item()));

        var response = service.create(1L, new OrderCreateRequest(5L, 7L, 2, PHONE));

        ArgumentCaptor<Order> orderCaptor = ArgumentCaptor.forClass(Order.class);
        verify(orderMapper).insert(orderCaptor.capture());
        assertEquals(15800L, orderCaptor.getValue().getTotalAmountCents());
        assertEquals("PENDING_PAY", orderCaptor.getValue().getStatus());
        assertTrue(orderCaptor.getValue().getOrderNo().startsWith("ORD"));
        ArgumentCaptor<OrderItem> itemCaptor = ArgumentCaptor.forClass(OrderItem.class);
        verify(orderItemMapper).insert(itemCaptor.capture());
        assertEquals(7900L, itemCaptor.getValue().getPriceCents());
        assertEquals(2, itemCaptor.getValue().getQuantity());
        assertEquals(PHONE, orderCaptor.getValue().getReceiverPhone());
        verify(userMapper).updatePhone(1L, PHONE);
        assertEquals(15800L, response.totalAmountCents());
        assertEquals("PENDING_PAY", response.status());
        assertEquals(1, response.items().size());
    }

    @Test
    void createRejectsInvalidQuantityAndStock() {
        BusinessException badQuantity = assertThrows(BusinessException.class,
                () -> service.create(1L, new OrderCreateRequest(5L, 7L, 0, PHONE)));
        assertEquals(400, badQuantity.getStatus().value());
        assertTrue(badQuantity.getFieldErrors().containsKey("quantity"));
        verify(orderMapper, never()).insert(any());

        when(addressMapper.findByIdAndUser(5L, 1L)).thenReturn(address());
        when(productMapper.findById(7L)).thenReturn(product(7900L, 1));
        BusinessException stock = assertThrows(BusinessException.class,
                () -> service.create(1L, new OrderCreateRequest(5L, 7L, 2, PHONE)));
        assertEquals(400, stock.getStatus().value());
        assertTrue(stock.getFieldErrors().containsKey("quantity"));
    }

    @Test
    void createRejectsMissingOrInvalidContactPhoneWithoutSideEffects() {
        for (String bad : new String[]{null, "", "   ", "1391234567", "12912345678", "139 1234 5678", "1391234567a"}) {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.create(1L, new OrderCreateRequest(5L, 7L, 1, bad)));
            assertEquals(400, ex.getStatus().value());
            assertEquals("INVALID_REQUEST", ex.getCode());
            assertTrue(ex.getFieldErrors().containsKey("contactPhone"));
        }
        verify(productMapper, never()).decreaseStock(anyLong(), anyInt());
        verify(orderMapper, never()).insert(any());
        verify(userMapper, never()).updatePhone(anyLong(), anyString());
    }

    @Test
    void adminOrderListAndShipMaskReceiverPhoneWhileBuyerKeepsFullPhone() {
        Order order = Order.builder().id(100L).orderNo("ORD1").userId(1L).username("wx_a")
                .totalAmountCents(7900L).status("PAID").receiverName("张三").receiverPhone(PHONE)
                .createdAt(LocalDateTime.now(clock)).build();
        OrderItem item = OrderItem.builder().id(501L).orderId(100L).productId(7L).productName("机械键盘")
                .imageUrl("img").priceCents(7900L).quantity(1).build();
        when(orderMapper.findAll(null)).thenReturn(List.of(order));
        when(orderItemMapper.findByOrderIds(List.of(100L))).thenReturn(List.of(item));
        when(reviewMapper.findReviewedOrderItemIds(List.of(501L))).thenReturn(List.of());

        var adminList = service.adminList(null);
        assertEquals("139****5678", adminList.get(0).receiverPhone());

        when(orderMapper.findByOrderNo("ORD1")).thenReturn(order);
        when(orderMapper.markShipped(eq("ORD1"), any())).thenReturn(1);
        when(orderMapper.findByOrderNoAndUser("ORD1", 1L)).thenReturn(order);
        when(orderItemMapper.findByOrderId(100L)).thenReturn(List.of(item));
        assertEquals("139****5678", service.shipOrder("ORD1").receiverPhone());

        assertEquals(PHONE, service.getByOrderNo(1L, "ORD1").receiverPhone());
    }

    @Test
    void payOnlyFromPendingPay() {
        Order pending = order("ORD1", "PENDING_PAY");
        Order paid = order("ORD1", "PAID");
        when(orderMapper.findByOrderNoAndUser("ORD1", 1L)).thenReturn(pending, paid);
        when(orderMapper.markPaid(eq("ORD1"), eq(1L), eq("WECHAT"), any())).thenReturn(1);
        when(orderItemMapper.findByOrderId(100L)).thenReturn(List.of(item()));

        var response = service.pay(1L, "ORD1", "WECHAT");

        assertEquals("PAID", response.status());
        verify(productMapper).increaseSales(7L, 2);

        when(orderMapper.findByOrderNoAndUser("ORD2", 1L)).thenReturn(order("ORD2", "PAID"));
        BusinessException ex = assertThrows(BusinessException.class, () -> service.pay(1L, "ORD2", "WECHAT"));
        assertEquals(409, ex.getStatus().value());
        assertEquals("INVALID_STATE_TRANSITION", ex.getCode());
    }

    @Test
    void cancelOnlyFromPendingPayAndRestoresStock() {
        Order pending = order("ORD1", "PENDING_PAY");
        Order cancelled = order("ORD1", "CANCELLED");
        when(orderMapper.findByOrderNoAndUser("ORD1", 1L)).thenReturn(pending, cancelled);
        when(orderMapper.markCancelled(eq("ORD1"), eq(1L), any())).thenReturn(1);
        when(orderItemMapper.findByOrderId(100L)).thenReturn(List.of(item()));

        var response = service.cancel(1L, "ORD1");
        assertEquals("CANCELLED", response.status());
        verify(productMapper).increaseStock(7L, 2);

        when(orderMapper.findByOrderNoAndUser("ORD2", 1L)).thenReturn(order("ORD2", "PAID"));
        BusinessException ex = assertThrows(BusinessException.class, () -> service.cancel(1L, "ORD2"));
        assertEquals(409, ex.getStatus().value());
        assertEquals("INVALID_STATE_TRANSITION", ex.getCode());
    }

    @Test
    void shipOnlyFromPaidAndConfirmOnlyFromShipped() {
        when(orderMapper.findByOrderNo("ORD1")).thenReturn(order("ORD1", "PAID"), order("ORD1", "SHIPPED"));
        when(orderMapper.markShipped(eq("ORD1"), any())).thenReturn(1);
        when(orderMapper.findByOrderNoAndUser("ORD1", 1L)).thenReturn(order("ORD1", "SHIPPED"));
        when(orderItemMapper.findByOrderId(100L)).thenReturn(List.of());
        assertEquals("SHIPPED", service.shipOrder("ORD1").status());

        when(orderMapper.findByOrderNo("ORD2")).thenReturn(order("ORD2", "PENDING_PAY"));
        BusinessException shipEx = assertThrows(BusinessException.class, () -> service.shipOrder("ORD2"));
        assertEquals(409, shipEx.getStatus().value());

        when(orderMapper.findByOrderNoAndUser("ORD3", 1L)).thenReturn(order("ORD3", "PENDING_PAY"));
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
