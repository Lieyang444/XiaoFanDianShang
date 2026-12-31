package com.xiaofandianshang.mall.controller;

import com.xiaofandianshang.mall.dto.PageResponse;
import com.xiaofandianshang.mall.dto.ProductDetailResponse;
import com.xiaofandianshang.mall.entity.Product;
import com.xiaofandianshang.mall.service.ProductService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/products")
@RequiredArgsConstructor
public class ProductController {

    private final ProductService productService;

    @GetMapping
    public PageResponse<Product> list(@RequestParam(required = false) String keyword,
                                      @RequestParam(required = false) Long categoryId,
                                      @RequestParam(required = false) Long minPriceCents,
                                      @RequestParam(required = false) Long maxPriceCents,
                                      @RequestParam(required = false) String sort,
                                      @RequestParam(defaultValue = "1") int page,
                                      @RequestParam(defaultValue = "12") int size) {
        return productService.list(keyword, categoryId, minPriceCents, maxPriceCents, sort, page, size);
    }

    @GetMapping("/{id}")
    public ProductDetailResponse getById(@PathVariable Long id) {
        return productService.getDetail(id);
    }
}
