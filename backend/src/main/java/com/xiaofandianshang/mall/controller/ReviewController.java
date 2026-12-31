package com.xiaofandianshang.mall.controller;

import com.xiaofandianshang.mall.dto.ReviewImageUploadResponse;
import com.xiaofandianshang.mall.dto.ReviewRequest;
import com.xiaofandianshang.mall.dto.ReviewResponse;
import com.xiaofandianshang.mall.security.UserPrincipal;
import com.xiaofandianshang.mall.service.ReviewImageStorageService;
import com.xiaofandianshang.mall.service.ReviewService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@Tag(name = "评价", description = "商品评价列表、买家评价与删除（仅评价作者本人可删，商家/运营不可修改或删除）")
@RequiredArgsConstructor
public class ReviewController {

    private final ReviewService reviewService;
    private final ReviewImageStorageService reviewImageStorageService;

    @GetMapping("/api/products/{productId}/reviews")
    @Operation(summary = "商品评价列表", description = "公开接口，按商品返回评价（含评分、文字、图片、评价人昵称与 userId），按 id 倒序最多 100 条")
    public List<ReviewResponse> listByProduct(
            @Parameter(description = "商品 ID") @PathVariable Long productId) {
        return reviewService.listByProduct(productId);
    }

    @GetMapping("/api/reviews/mine")
    @Operation(summary = "我的评价", description = "需登录；返回当前用户全部评价（含图片）")
    public List<ReviewResponse> listMine(@AuthenticationPrincipal UserPrincipal principal) {
        return reviewService.listMine(principal.getId());
    }

    @PostMapping("/api/orders/{orderNo}/reviews")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "发表评价", description = "仅本人已完成（COMPLETED）订单可评价；每订单一条，重复提交返回 409 REVIEW_EXISTS；"
            + "rating 1-5 必填、content 0-500 字符、images 0-6 张站内地址；需登录与 Idempotency-Key")
    public ReviewResponse create(@AuthenticationPrincipal UserPrincipal principal,
                                 @Parameter(description = "订单号") @PathVariable String orderNo,
                                 @RequestBody ReviewRequest request) {
        return reviewService.create(principal.getId(), orderNo, request);
    }

    @PostMapping(value = "/api/reviews/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "上传评价图片", description = "multipart 字段 file；≤5MB，仅支持 JPEG/PNG/WebP（校验魔数），返回站内地址 { url }；需登录与 Idempotency-Key")
    public ReviewImageUploadResponse uploadImage(
            @RequestPart(value = "file", required = false) MultipartFile file) {
        return new ReviewImageUploadResponse(reviewImageStorageService.store(file));
    }

    @DeleteMapping("/api/reviews/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "删除评价", description = "仅评价作者本人可删除；他人或运营账号返回 403 FORBIDDEN，不存在返回 404 NOT_FOUND；需登录与 Idempotency-Key")
    public void delete(@AuthenticationPrincipal UserPrincipal principal,
                       @Parameter(description = "评价 ID") @PathVariable Long id) {
        reviewService.delete(principal.getId(), id);
    }
}
