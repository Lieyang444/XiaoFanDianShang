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
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class ReviewService {

    private static final int CONTENT_MAX_LENGTH = 500;
    private static final int MAX_IMAGES = 6;
    private static final Pattern REVIEW_IMAGE_URL_PATTERN = Pattern.compile(
            "^/api/files/reviews/[a-f0-9-]+\\.(jpg|jpeg|png|webp)$");

    private final ReviewMapper reviewMapper;
    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final ReviewImageStorageService reviewImageStorageService;
    private final Clock clock;

    public List<ReviewResponse> listByProduct(Long productId) {
        return assemble(reviewMapper.findByProductId(productId));
    }

    public List<ReviewResponse> listMine(Long userId) {
        return assemble(reviewMapper.findByUserId(userId));
    }

    @Transactional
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
        ReviewRequest safeRequest = request == null ? new ReviewRequest(null, null, null) : request;
        Integer rating = safeRequest.rating();
        if (rating == null || rating < 1 || rating > 5) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败",
                    Map.of("rating", "评分需在 1-5 星之间"));
        }
        String content = safeRequest.content() == null ? "" : safeRequest.content().trim();
        if (content.length() > CONTENT_MAX_LENGTH) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败",
                    Map.of("content", "评价内容不能超过 " + CONTENT_MAX_LENGTH + " 个字符"));
        }
        List<String> images = normalizeImages(safeRequest.images());
        if (reviewMapper.findByOrderItemId(item.getId()) != null) {
            throw BusinessException.of(HttpStatus.CONFLICT, "REVIEW_EXISTS", "该订单已评价");
        }
        Review review = Review.builder()
                .orderId(order.getId())
                .orderItemId(item.getId())
                .userId(userId)
                .productId(item.getProductId())
                .rating(rating)
                .content(content)
                .build();
        try {
            reviewMapper.insert(review);
        } catch (DuplicateKeyException ex) {
            throw BusinessException.of(HttpStatus.CONFLICT, "REVIEW_EXISTS", "该订单已评价");
        }
        for (int i = 0; i < images.size(); i++) {
            reviewMapper.insertImage(review.getId(), images.get(i), i);
        }
        return toResponse(reviewMapper.findDetailById(review.getId()), images);
    }

    @Transactional
    public void delete(Long userId, Long reviewId) {
        Review review = reviewMapper.findById(reviewId);
        if (review == null) {
            throw BusinessException.notFound("评价不存在");
        }
        if (!userId.equals(review.getUserId())) {
            throw BusinessException.forbidden("无权删除该评价");
        }
        List<String> imageUrls = reviewMapper.findImagesByReviewIds(List.of(reviewId)).stream()
                .map(ReviewImage::getUrl)
                .toList();
        reviewMapper.deleteImagesByReviewId(reviewId);
        reviewMapper.deleteById(reviewId);
        imageUrls.forEach(reviewImageStorageService::deleteQuietly);
    }

    private List<String> normalizeImages(List<String> rawImages) {
        if (rawImages == null || rawImages.isEmpty()) {
            return List.of();
        }
        if (rawImages.size() > MAX_IMAGES) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败",
                    Map.of("images", "最多上传 " + MAX_IMAGES + " 张图片"));
        }
        for (String url : rawImages) {
            if (url == null || !REVIEW_IMAGE_URL_PATTERN.matcher(url).matches()) {
                throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败",
                        Map.of("images", "图片地址无效"));
            }
        }
        return List.copyOf(rawImages);
    }

    private List<ReviewResponse> assemble(List<Review> reviews) {
        if (reviews.isEmpty()) {
            return List.of();
        }
        List<Long> reviewIds = reviews.stream().map(Review::getId).toList();
        Map<Long, List<String>> imagesByReview = new HashMap<>();
        for (ReviewImage image : reviewMapper.findImagesByReviewIds(reviewIds)) {
            imagesByReview.computeIfAbsent(image.getReviewId(), key -> new ArrayList<>()).add(image.getUrl());
        }
        return reviews.stream()
                .map(review -> toResponse(review, imagesByReview.getOrDefault(review.getId(), List.of())))
                .toList();
    }

    private ReviewResponse toResponse(Review review, List<String> images) {
        return new ReviewResponse(review.getId(), review.getOrderId(), review.getUserId(), review.getProductId(),
                review.getProductName(), review.getProductImageUrl(), review.getRating(),
                review.getContent(), review.getNickname(), images, review.getCreatedAt());
    }
}
