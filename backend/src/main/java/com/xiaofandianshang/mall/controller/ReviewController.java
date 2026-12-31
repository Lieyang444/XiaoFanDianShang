package com.xiaofandianshang.mall.controller;

import com.xiaofandianshang.mall.dto.ReviewRequest;
import com.xiaofandianshang.mall.dto.ReviewResponse;
import com.xiaofandianshang.mall.security.UserPrincipal;
import com.xiaofandianshang.mall.service.ReviewService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequiredArgsConstructor
public class ReviewController {

    private final ReviewService reviewService;

    @GetMapping("/api/products/{productId}/reviews")
    public List<ReviewResponse> listByProduct(@PathVariable Long productId) {
        return reviewService.listByProduct(productId);
    }

    @GetMapping("/api/reviews/mine")
    public List<ReviewResponse> listMine(@AuthenticationPrincipal UserPrincipal principal) {
        return reviewService.listMine(principal.getId());
    }

    @PostMapping("/api/orders/{orderNo}/reviews")
    @ResponseStatus(HttpStatus.CREATED)
    public ReviewResponse create(@AuthenticationPrincipal UserPrincipal principal,
                                 @PathVariable String orderNo,
                                 @RequestBody ReviewRequest request) {
        return reviewService.create(principal.getId(), orderNo, request);
    }
}
