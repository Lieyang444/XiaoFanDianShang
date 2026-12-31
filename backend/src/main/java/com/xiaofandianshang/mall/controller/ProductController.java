package com.xiaofandianshang.mall.controller;

import com.xiaofandianshang.mall.dto.PageResponse;
import com.xiaofandianshang.mall.dto.ProductDetailResponse;
import com.xiaofandianshang.mall.dto.ProductResponse;
import com.xiaofandianshang.mall.service.ProductService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/products")
@RequiredArgsConstructor
@Tag(name = "商品", description = "买家端公开商品列表与详情（仅返回 status=on 的在售商品）")
public class ProductController {

    private final ProductService productService;

    @GetMapping
    @Operation(summary = "商品列表", description = "支持关键词、分类、价格区间（整数分）筛选与分页；默认按创建时间倒序，返回 soldOut 标记")
    public PageResponse<ProductResponse> list(
            @Parameter(description = "按标题或副标题模糊搜索") @RequestParam(required = false) String keyword,
            @Parameter(description = "分类 ID") @RequestParam(required = false) Long categoryId,
            @Parameter(description = "最低价格（整数分）") @RequestParam(required = false) Long minPriceCents,
            @Parameter(description = "最高价格（整数分）") @RequestParam(required = false) Long maxPriceCents,
            @Parameter(description = "排序：newest（默认）/ sales / price_asc / price_desc")
            @RequestParam(required = false) String sort,
            @Parameter(description = "页码，从 1 开始") @RequestParam(defaultValue = "1") int page,
            @Parameter(description = "每页数量，1-100") @RequestParam(defaultValue = "12") int size) {
        return productService.list(keyword, categoryId, minPriceCents, maxPriceCents, sort, page, size);
    }

    @GetMapping("/{id}")
    @Operation(summary = "商品详情", description = "返回商品图文详情、评分与评价数；非在售或不存在返回 404 NOT_FOUND")
    public ProductDetailResponse getById(@Parameter(description = "商品 ID") @PathVariable Long id) {
        return productService.getDetail(id);
    }
}
