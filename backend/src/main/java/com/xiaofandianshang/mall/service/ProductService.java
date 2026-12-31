package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.PageResponse;
import com.xiaofandianshang.mall.dto.ProductDetailResponse;
import com.xiaofandianshang.mall.dto.ProductSaveRequest;
import com.xiaofandianshang.mall.entity.Product;
import com.xiaofandianshang.mall.repository.CategoryMapper;
import com.xiaofandianshang.mall.repository.ProductMapper;
import com.xiaofandianshang.mall.repository.ReviewMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class ProductService {

    private static final int MAX_PAGE_SIZE = 100;
    private static final Set<String> SORTS = Set.of("default", "sales", "price_asc", "price_desc", "newest");
    private static final int PRODUCT_NAME_MAX = 128;
    private static final int PRODUCT_DESC_MAX = 1000;
    private static final int URL_MAX = 512;
    private static final long MAX_PRICE_CENTS = 100_000_000_000L;
    private static final int MAX_STOCK = 1_000_000;
    private static final int MAX_FIELD_ERRORS = 20;

    private final ProductMapper productMapper;
    private final CategoryMapper categoryMapper;
    private final ReviewMapper reviewMapper;
    private final Clock clock;

    public PageResponse<Product> list(String keyword, Long categoryId,
                                      Long minPriceCents, Long maxPriceCents,
                                      String sort, Integer page, Integer size) {
        int currentPage = page == null ? 1 : page;
        int pageSize = size == null ? 12 : size;
        if (currentPage < 1) {
            throw BusinessException.badRequest("page 必须大于等于 1");
        }
        if (pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            throw BusinessException.badRequest("size 必须在 1-" + MAX_PAGE_SIZE + " 之间");
        }
        if (minPriceCents != null && minPriceCents < 0) {
            throw BusinessException.badRequest("最低价不能小于 0");
        }
        if (maxPriceCents != null && maxPriceCents < 0) {
            throw BusinessException.badRequest("最高价不能小于 0");
        }
        if (minPriceCents != null && maxPriceCents != null && minPriceCents > maxPriceCents) {
            throw BusinessException.badRequest("最低价不能大于最高价");
        }
        String normalizedKeyword = keyword == null || keyword.isBlank() ? null : keyword.trim();
        String normalizedSort = sort == null || sort.isBlank() || !SORTS.contains(sort) ? "default" : sort;
        long total = productMapper.count(normalizedKeyword, categoryId, minPriceCents, maxPriceCents);
        if (total == 0) {
            return new PageResponse<>(List.of(), 0, currentPage, pageSize);
        }
        int offset = (currentPage - 1) * pageSize;
        List<Product> items = productMapper.findPage(normalizedKeyword, categoryId, minPriceCents, maxPriceCents,
                normalizedSort, offset, pageSize);
        return new PageResponse<>(items, total, currentPage, pageSize);
    }

    public ProductDetailResponse getDetail(Long id) {
        Product product = productMapper.findById(id);
        if (product == null || product.getStatus() == null || product.getStatus() != 1) {
            throw BusinessException.notFound("商品不存在或已下架");
        }
        Double ratingAvg = reviewMapper.avgRating(id);
        long reviewCount = reviewMapper.countByProductId(id);
        return new ProductDetailResponse(product, ratingAvg == null ? 0.0 : ratingAvg, reviewCount);
    }

    public Product create(ProductSaveRequest request) {
        Product product = Product.builder()
                .sales(0)
                .createdAt(LocalDateTime.now(clock))
                .build();
        apply(product, request, 1);
        productMapper.insert(product);
        return productMapper.findById(product.getId());
    }

    public Product update(Long id, ProductSaveRequest request) {
        Product product = productMapper.findById(id);
        if (product == null) {
            throw BusinessException.notFound("商品不存在");
        }
        apply(product, request, product.getStatus() == null ? 1 : product.getStatus());
        productMapper.update(product);
        return productMapper.findById(id);
    }

    private void apply(Product product, ProductSaveRequest request, int defaultStatus) {
        Map<String, String> errors = new LinkedHashMap<>();
        String name = request.name() == null ? "" : request.name().trim();
        if (name.isEmpty() || name.length() > PRODUCT_NAME_MAX) {
            putError(errors, "name", "商品名称长度需为 1-" + PRODUCT_NAME_MAX + " 个字符");
        }
        String description = request.description() == null ? "" : request.description().trim();
        if (description.length() > PRODUCT_DESC_MAX) {
            putError(errors, "description", "商品描述不能超过 " + PRODUCT_DESC_MAX + " 个字符");
        }
        Long priceCents = request.priceCents();
        if (priceCents == null) {
            putError(errors, "priceCents", "商品价格（分）不能为空");
        } else if (priceCents < 0) {
            putError(errors, "priceCents", "商品价格（分）不能小于 0");
        } else if (priceCents > MAX_PRICE_CENTS) {
            putError(errors, "priceCents", "商品价格（分）过大");
        }
        Integer stock = request.stock();
        if (stock == null || stock < 0) {
            putError(errors, "stock", "商品库存不能小于 0");
        } else if (stock > MAX_STOCK) {
            putError(errors, "stock", "商品库存过大");
        }
        if (request.categoryId() != null && categoryMapper.findById(request.categoryId()) == null) {
            putError(errors, "categoryId", "商品分类不存在");
        }
        String imageUrl = request.imageUrl() == null || request.imageUrl().isBlank() ? null : request.imageUrl().trim();
        if (imageUrl != null && imageUrl.length() > URL_MAX) {
            putError(errors, "imageUrl", "图片地址过长");
        }
        int status = defaultStatus;
        if (request.status() != null) {
            if (request.status() != 0 && request.status() != 1) {
                putError(errors, "status", "状态值只能为 0 或 1");
            } else {
                status = request.status();
            }
        }
        if (!errors.isEmpty()) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        product.setName(name);
        product.setDescription(description);
        product.setPriceCents(priceCents);
        product.setStock(stock);
        product.setCategoryId(request.categoryId());
        product.setImageUrl(imageUrl);
        product.setStatus(status);
    }

    private void putError(Map<String, String> errors, String field, String message) {
        if (errors.size() < MAX_FIELD_ERRORS) {
            errors.putIfAbsent(field, message);
        }
    }
}
