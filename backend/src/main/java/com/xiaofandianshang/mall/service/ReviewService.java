package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.ReviewRequest;
import com.xiaofandianshang.mall.dto.ReviewResponse;
import com.xiaofandianshang.mall.entity.Order;
import com.xiaofandianshang.mall.entity.OrderItem;
import com.xiaofandianshang.mall.entity.Review;
import com.xiaofandianshang.mall.repository.OrderItemMapper;
import com.xiaofandianshang.mall.repository.OrderMapper;
import com.xiaofandianshang.mall.repository.ReviewMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ReviewService {

    private static final int CONTENT_MAX_LENGTH = 500;

    private final ReviewMapper reviewMapper;
    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final Clock clock;

    public List<ReviewResponse> listByProduct(Long productId) {
        return reviewMapper.findByProductId(productId).stream().map(this::toResponse).toList();
    }

    public List<ReviewResponse> listMine(Long userId) {
        return reviewMapper.findByUserId(userId).stream().map(this::toResponse).toList();
    }

    public ReviewResponse create(Long userId, String orderNo, ReviewRequest request) {
        Order order = orderMapper.findByOrderNoAndUser(orderNo, userId);
        if (order == null) {
            throw BusinessException.notFound("订单不存在");
        }
        if (!OrderService.STATUS_COMPLETED.equals(order.getStatus())) {
            throw BusinessException.badRequest("订单完成后才可以评价");
        }
        List<OrderItem> items = orderItemMapper.findByOrderId(order.getId());
        if (items.isEmpty()) {
            throw BusinessException.notFound("订单商品不存在");
        }
        OrderItem item = items.get(0);
        Integer rating = request.rating();
        if (rating == null || rating < 1 || rating > 5) {
            throw BusinessException.badRequest("评分需在 1-5 星之间");
        }
        String content = request.content() == null ? "" : request.content().trim();
        if (content.length() > CONTENT_MAX_LENGTH) {
            throw BusinessException.badRequest("评价内容不能超过 " + CONTENT_MAX_LENGTH + " 个字符");
        }
        if (reviewMapper.findByOrderItemId(item.getId()) != null) {
            throw BusinessException.conflict("该商品已评价");
        }
        Review review = Review.builder()
                .orderId(order.getId())
                .orderItemId(item.getId())
                .userId(userId)
                .productId(item.getProductId())
                .rating(rating)
                .content(content)
                .build();
        reviewMapper.insert(review);
        return toResponse(reviewMapper.findDetailById(review.getId()));
    }

    private ReviewResponse toResponse(Review review) {
        return new ReviewResponse(review.getId(), review.getOrderId(), review.getProductId(),
                review.getProductName(), review.getProductImageUrl(), review.getRating(),
                review.getContent(), review.getNickname(), review.getCreatedAt());
    }
}
