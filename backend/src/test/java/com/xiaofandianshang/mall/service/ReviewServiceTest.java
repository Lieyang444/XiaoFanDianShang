package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.ReviewRequest;
import com.xiaofandianshang.mall.dto.ReviewResponse;
import com.xiaofandianshang.mall.entity.Order;
import com.xiaofandianshang.mall.entity.OrderItem;
import com.xiaofandianshang.mall.entity.Review;
import com.xiaofandianshang.mall.entity.ReviewImage;
import com.xiaofandianshang.mall.repository.OrderItemMapper;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.repository.ReviewMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReviewServiceTest {

    private static final long USER_ID = 78L;
    private static final long OTHER_USER_ID = 99L;
    private static final long ORDER_ID = 300L;
    private static final long ITEM_ID = 501L;
    private static final long PRODUCT_ID = 13L;
    private static final String ORDER_NO = "ORD20261231184220654997891";
    private static final String IMG1 = "/api/files/reviews/00000000-0000-0000-0000-000000000001.png";
    private static final String IMG2 = "/api/files/reviews/00000000-0000-0000-0000-000000000002.jpg";

    private ReviewMapper reviewMapper;
    private OrderMapper orderMapper;
    private OrderItemMapper orderItemMapper;
    private ReviewImageStorageService storageService;
    private ReviewService service;

    @BeforeEach
    void setUp() {
        reviewMapper = mock(ReviewMapper.class);
        orderMapper = mock(OrderMapper.class);
        orderItemMapper = mock(OrderItemMapper.class);
        storageService = mock(ReviewImageStorageService.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-31T10:00:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new ReviewService(reviewMapper, orderMapper, orderItemMapper, storageService, clock);
    }

    private Order order(String status) {
        return Order.builder().id(ORDER_ID).orderNo(ORDER_NO).userId(USER_ID).status(status).build();
    }

    private OrderItem item() {
        return OrderItem.builder().id(ITEM_ID).orderId(ORDER_ID).productId(PRODUCT_ID)
                .productTitle("北欧风陶瓷马克杯").imageUrl("https://example.com/mug.png").qty(1).build();
    }

    private Review detail(Long id, int rating, String content, Long userId) {
        return Review.builder().id(id).orderId(ORDER_ID).orderItemId(ITEM_ID).userId(userId)
                .productId(PRODUCT_ID).rating(rating).content(content)
                .nickname("用户5678").productName("北欧风陶瓷马克杯").productImageUrl("https://example.com/mug.png")
                .createdAt(LocalDateTime.parse("2026-12-31T18:00:00")).build();
    }

    private void stubOrder(String status) {
        when(orderMapper.findByOrderNoAndUser(ORDER_NO, USER_ID)).thenReturn(order(status));
        when(orderItemMapper.findByOrderId(ORDER_ID)).thenReturn(List.of(item()));
    }

    @Test
    void createsReviewForCompletedOrderWithImages() {
        stubOrder("COMPLETED");
        when(reviewMapper.findByOrderItemId(ITEM_ID)).thenReturn(null);
        doAnswer(invocation -> {
            Review review = invocation.getArgument(0);
            review.setId(900L);
            return 1;
        }).when(reviewMapper).insert(any(Review.class));
        when(reviewMapper.findDetailById(900L)).thenReturn(detail(900L, 5, "质量很好", USER_ID));

        ReviewResponse response = service.create(USER_ID, ORDER_NO,
                new ReviewRequest(5, "  质量很好  ", List.of(IMG1, IMG2)));

        assertEquals(900L, response.id());
        assertEquals(USER_ID, response.userId());
        assertEquals(5, response.rating());
        assertEquals("质量很好", response.content());
        assertEquals(List.of(IMG1, IMG2), response.images());
        assertEquals("用户5678", response.nickname());
        verify(reviewMapper).insertImage(900L, IMG1, 0);
        verify(reviewMapper).insertImage(900L, IMG2, 1);
        verify(storageService, never()).deleteQuietly(any());
    }

    @Test
    void acceptsEmptyImagesAndContentWhenAbsent() {
        stubOrder("COMPLETED");
        when(reviewMapper.findByOrderItemId(ITEM_ID)).thenReturn(null);
        doAnswer(invocation -> {
            Review review = invocation.getArgument(0);
            review.setId(901L);
            return 1;
        }).when(reviewMapper).insert(any(Review.class));
        when(reviewMapper.findDetailById(901L)).thenReturn(detail(901L, 4, "", USER_ID));

        ReviewResponse response = service.create(USER_ID, ORDER_NO, new ReviewRequest(4, null, null));

        assertEquals(4, response.rating());
        assertEquals("", response.content());
        assertTrue(response.images().isEmpty());
        verify(reviewMapper, never()).insertImage(anyLong(), any(), anyInt());
    }

    @Test
    void rejectsNonCompletedOrder() {
        for (String status : new String[] {"PENDING_PAY", "PAID", "SHIPPED", "CANCELLED", "REFUNDING", "REFUNDED"}) {
            stubOrder(status);
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.create(USER_ID, ORDER_NO, new ReviewRequest(5, "好", null)));
            assertEquals(400, ex.getStatus().value());
            assertEquals("INVALID_REQUEST", ex.getCode());
            verify(reviewMapper, never()).insert(any(Review.class));
        }
    }

    @Test
    void rejectsForeignOrMissingOrderAsNotFound() {
        when(orderMapper.findByOrderNoAndUser(ORDER_NO, USER_ID)).thenReturn(null);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.create(USER_ID, ORDER_NO, new ReviewRequest(5, "好", null)));
        assertEquals(404, ex.getStatus().value());
        assertEquals("NOT_FOUND", ex.getCode());
        verify(reviewMapper, never()).insert(any(Review.class));
    }

    @Test
    void rejectsInvalidRatingWithFieldErrors() {
        for (Integer rating : new Integer[] {null, 0, 6, -1}) {
            stubOrder("COMPLETED");
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.create(USER_ID, ORDER_NO, new ReviewRequest(rating, "好", null)));
            assertEquals(400, ex.getStatus().value());
            assertEquals("INVALID_REQUEST", ex.getCode());
            assertTrue(ex.getFieldErrors().containsKey("rating"));
            verify(reviewMapper, never()).insert(any(Review.class));
        }
    }

    @Test
    void rejectsContentLongerThan500Chars() {
        stubOrder("COMPLETED");
        String tooLong = "好".repeat(501);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.create(USER_ID, ORDER_NO, new ReviewRequest(5, tooLong, null)));
        assertEquals(400, ex.getStatus().value());
        assertEquals("INVALID_REQUEST", ex.getCode());
        assertTrue(ex.getFieldErrors().containsKey("content"));
        verify(reviewMapper, never()).insert(any(Review.class));
    }

    @Test
    void rejectsMoreThanSixImagesAndInvalidImageUrls() {
        stubOrder("COMPLETED");
        List<String> seven = List.of(
                "/api/files/reviews/00000000-0000-0000-0000-000000000001.png",
                "/api/files/reviews/00000000-0000-0000-0000-000000000002.png",
                "/api/files/reviews/00000000-0000-0000-0000-000000000003.png",
                "/api/files/reviews/00000000-0000-0000-0000-000000000004.png",
                "/api/files/reviews/00000000-0000-0000-0000-000000000005.png",
                "/api/files/reviews/00000000-0000-0000-0000-000000000006.png",
                "/api/files/reviews/00000000-0000-0000-0000-000000000007.png");
        BusinessException tooMany = assertThrows(BusinessException.class,
                () -> service.create(USER_ID, ORDER_NO, new ReviewRequest(5, "好", seven)));
        assertEquals(400, tooMany.getStatus().value());
        assertEquals("INVALID_REQUEST", tooMany.getCode());
        assertTrue(tooMany.getFieldErrors().containsKey("images"));

        for (String bad : new String[] {
                "https://evil.example.com/x.png",
                "/api/files/products/00000000-0000-0000-0000-000000000001.png",
                "/api/files/reviews/../secret.png",
                "/api/files/reviews/not-a-uuid.png",
                "/api/files/reviews/00000000-0000-0000-0000-000000000001.exe",
                ""}) {
            BusinessException invalid = assertThrows(BusinessException.class,
                    () -> service.create(USER_ID, ORDER_NO, new ReviewRequest(5, "好", List.of(bad))));
            assertEquals(400, invalid.getStatus().value());
            assertEquals("INVALID_REQUEST", invalid.getCode());
            assertTrue(invalid.getFieldErrors().containsKey("images"));
        }
        verify(reviewMapper, never()).insert(any(Review.class));
    }

    @Test
    void rejectsDuplicateReviewAndConcurrentDuplicateKey() {
        stubOrder("COMPLETED");
        when(reviewMapper.findByOrderItemId(ITEM_ID)).thenReturn(detail(900L, 5, "old", USER_ID));
        BusinessException existed = assertThrows(BusinessException.class,
                () -> service.create(USER_ID, ORDER_NO, new ReviewRequest(5, "新评价", null)));
        assertEquals(409, existed.getStatus().value());
        assertEquals("REVIEW_EXISTS", existed.getCode());

        when(reviewMapper.findByOrderItemId(ITEM_ID)).thenReturn(null);
        doThrow(new DuplicateKeyException("uk_reviews_order_item")).when(reviewMapper).insert(any(Review.class));
        BusinessException concurrent = assertThrows(BusinessException.class,
                () -> service.create(USER_ID, ORDER_NO, new ReviewRequest(5, "新评价", null)));
        assertEquals(409, concurrent.getStatus().value());
        assertEquals("REVIEW_EXISTS", concurrent.getCode());
        verify(reviewMapper, never()).insertImage(anyLong(), any(), anyInt());
    }

    @Test
    void listsProductReviewsWithImagesGroupedByReview() {
        Review first = detail(902L, 4, "不错", OTHER_USER_ID);
        Review second = detail(901L, 5, "很好", USER_ID);
        when(reviewMapper.findByProductId(PRODUCT_ID)).thenReturn(List.of(first, second));
        when(reviewMapper.findImagesByReviewIds(List.of(902L, 901L))).thenReturn(List.of(
                image(902L, IMG1, 0),
                image(902L, IMG2, 1)));

        List<ReviewResponse> result = service.listByProduct(PRODUCT_ID);

        assertEquals(2, result.size());
        assertEquals(902L, result.get(0).id());
        assertEquals(OTHER_USER_ID, result.get(0).userId());
        assertEquals(List.of(IMG1, IMG2), result.get(0).images());
        assertEquals(901L, result.get(1).id());
        assertTrue(result.get(1).images().isEmpty());
    }

    @Test
    void listsMineReviewsWithImages() {
        Review mine = detail(901L, 5, "很好", USER_ID);
        when(reviewMapper.findByUserId(USER_ID)).thenReturn(List.of(mine));
        when(reviewMapper.findImagesByReviewIds(List.of(901L))).thenReturn(List.of(image(901L, IMG1, 0)));

        List<ReviewResponse> result = service.listMine(USER_ID);

        assertEquals(1, result.size());
        assertEquals(List.of(IMG1), result.get(0).images());
        assertEquals(USER_ID, result.get(0).userId());
    }

    @Test
    void emptyReviewListSkipsImageQuery() {
        when(reviewMapper.findByProductId(PRODUCT_ID)).thenReturn(List.of());
        assertTrue(service.listByProduct(PRODUCT_ID).isEmpty());
        verify(reviewMapper, never()).findImagesByReviewIds(anyList());
    }

    @Test
    void rejectsDeleteOfMissingReview() {
        when(reviewMapper.findById(900L)).thenReturn(null);
        BusinessException ex = assertThrows(BusinessException.class, () -> service.delete(USER_ID, 900L));
        assertEquals(404, ex.getStatus().value());
        assertEquals("NOT_FOUND", ex.getCode());
        verify(reviewMapper, never()).deleteById(anyLong());
    }

    @Test
    void rejectsDeleteByOtherUser() {
        when(reviewMapper.findById(900L)).thenReturn(detail(900L, 5, "好", USER_ID));
        BusinessException ex = assertThrows(BusinessException.class, () -> service.delete(OTHER_USER_ID, 900L));
        assertEquals(403, ex.getStatus().value());
        assertEquals("FORBIDDEN", ex.getCode());
        verify(reviewMapper, never()).deleteById(anyLong());
        verify(reviewMapper, never()).deleteImagesByReviewId(anyLong());
        verify(storageService, never()).deleteQuietly(any());
    }

    @Test
    void ownerDeletesReviewImagesAndFiles() {
        when(reviewMapper.findById(900L)).thenReturn(detail(900L, 5, "好", USER_ID));
        when(reviewMapper.findImagesByReviewIds(List.of(900L))).thenReturn(List.of(
                image(900L, IMG1, 0),
                image(900L, IMG2, 1)));

        service.delete(USER_ID, 900L);

        verify(reviewMapper).deleteImagesByReviewId(900L);
        verify(reviewMapper).deleteById(900L);
        verify(storageService).deleteQuietly(IMG1);
        verify(storageService).deleteQuietly(IMG2);
    }

    private ReviewImage image(Long reviewId, String url, int sortOrder) {
        ReviewImage image = new ReviewImage();
        image.setReviewId(reviewId);
        image.setUrl(url);
        image.setSortOrder(sortOrder);
        return image;
    }
}
