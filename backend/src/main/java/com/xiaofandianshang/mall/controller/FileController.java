package com.xiaofandianshang.mall.controller;

import com.xiaofandianshang.mall.service.AvatarStorageService;
import com.xiaofandianshang.mall.service.FileStorage;
import com.xiaofandianshang.mall.service.ProductImageStorageService;
import com.xiaofandianshang.mall.service.ReviewImageStorageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/files")
@RequiredArgsConstructor
@Tag(name = "文件", description = "头像与商品图片公开读取接口")
public class FileController {

    private final AvatarStorageService avatarStorageService;
    private final ProductImageStorageService productImageStorageService;
    private final ReviewImageStorageService reviewImageStorageService;

    @GetMapping("/avatars/{name}")
    @Operation(summary = "读取头像", description = "公开只读，按白名单文件名校验防路径穿越，响应带 Cache-Control: public, max-age=86400")
    public ResponseEntity<Resource> getAvatar(@Parameter(description = "头像文件名（UUID.扩展名）") @PathVariable String name,
                                              HttpServletResponse response) {
        AvatarStorageService.StoredAvatar stored = avatarStorageService.load(name);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "public, max-age=86400");
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(stored.contentType()))
                .body(stored.resource());
    }

    @GetMapping("/products/{name}")
    @Operation(summary = "读取商品图片", description = "公开只读，按白名单文件名校验防路径穿越，响应带 Cache-Control: public, max-age=86400")
    public ResponseEntity<Resource> getProductImage(
            @Parameter(description = "商品图片文件名（UUID.扩展名）") @PathVariable String name,
            HttpServletResponse response) {
        FileStorage.StoredFile stored = productImageStorageService.load(name);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "public, max-age=86400");
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(stored.contentType()))
                .body(stored.resource());
    }

    @GetMapping("/reviews/{name}")
    @Operation(summary = "读取评价图片", description = "公开只读，按白名单文件名校验防路径穿越，响应带 Cache-Control: public, max-age=86400")
    public ResponseEntity<Resource> getReviewImage(
            @Parameter(description = "评价图片文件名（UUID.扩展名）") @PathVariable String name,
            HttpServletResponse response) {
        ReviewImageStorageService.StoredImage stored = reviewImageStorageService.load(name);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "public, max-age=86400");
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(stored.contentType()))
                .body(stored.resource());
    }
}
