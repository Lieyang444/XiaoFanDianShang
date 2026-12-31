package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaofandianshang.mall.dto.AdminProductResponse;
import com.xiaofandianshang.mall.dto.PageResponse;
import com.xiaofandianshang.mall.dto.ProductDetailResponse;
import com.xiaofandianshang.mall.dto.ProductDetailView;
import com.xiaofandianshang.mall.dto.ProductResponse;
import com.xiaofandianshang.mall.dto.ProductSaveRequest;
import com.xiaofandianshang.mall.dto.StockAdjustRequest;
import com.xiaofandianshang.mall.dto.StockLogResponse;
import com.xiaofandianshang.mall.entity.Product;
import com.xiaofandianshang.mall.entity.StockLog;
import com.xiaofandianshang.mall.repository.CategoryMapper;
import com.xiaofandianshang.mall.repository.ProductMapper;
import com.xiaofandianshang.mall.repository.ReviewMapper;
import com.xiaofandianshang.mall.repository.StockLogMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class ProductService {

    public static final String STATUS_DRAFT = "draft";
    public static final String STATUS_ON = "on";
    public static final String STATUS_OFF = "off";
    public static final Set<String> STATUSES = Set.of(STATUS_DRAFT, STATUS_ON, STATUS_OFF);
    private static final Map<String, Set<String>> STATUS_TRANSITIONS = Map.of(
            STATUS_DRAFT, Set.of(STATUS_ON, STATUS_OFF),
            STATUS_ON, Set.of(STATUS_OFF),
            STATUS_OFF, Set.of(STATUS_ON));

    private static final int MAX_PAGE_SIZE = 100;
    private static final Set<String> SORTS = Set.of("default", "sales", "price_asc", "price_desc", "newest");
    private static final int TITLE_MAX = 128;
    private static final int SUBTITLE_MAX = 255;
    private static final int DESCRIPTION_MAX = 1000;
    private static final int URL_MAX = 512;
    private static final int MAX_DETAIL_IMAGES = 9;
    private static final long MAX_PRICE_CENTS = 100_000_000_000L;
    private static final int MAX_STOCK = 1_000_000;
    private static final int MAX_STOCK_ALERT = 999;
    private static final int MAX_SORT_WEIGHT = 999_999;
    private static final int DEFAULT_STOCK_ALERT = 5;
    private static final String STOCK_REASON_CREATE = "商品新建初始库存";
    private static final int MAX_FIELD_ERRORS = 20;
    private static final Pattern LOCAL_IMAGE_NAME =
            Pattern.compile("^[a-f0-9-]+\\.(jpg|jpeg|png|webp)$");
    private static final String LOCAL_IMAGE_PREFIX = "/api/files/products/";

    private final ProductMapper productMapper;
    private final CategoryMapper categoryMapper;
    private final ReviewMapper reviewMapper;
    private final StockLogMapper stockLogMapper;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final AuditService auditService;
    private final StockAlertService stockAlertService;

    public PageResponse<ProductResponse> list(String keyword, Long categoryId,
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
        return new PageResponse<>(items.stream().map(this::toProductResponse).toList(), total, currentPage, pageSize);
    }

    public ProductDetailResponse getDetail(Long id) {
        Product product = productMapper.findById(id);
        if (product == null || !STATUS_ON.equals(product.getStatus())) {
            throw BusinessException.notFound("商品不存在或已下架");
        }
        Double ratingAvg = reviewMapper.avgRating(id);
        long reviewCount = reviewMapper.countByProductId(id);
        return new ProductDetailResponse(toDetailView(product), ratingAvg == null ? 0.0 : ratingAvg, reviewCount);
    }

    public List<AdminProductResponse> listAdmin(String keyword, String status) {
        String normalizedKeyword = keyword == null || keyword.isBlank() ? null : keyword.trim();
        String normalizedStatus = status == null || status.isBlank() ? null : status.trim();
        if (normalizedStatus != null && !STATUSES.contains(normalizedStatus)) {
            Map<String, String> errors = new LinkedHashMap<>();
            errors.put("status", "商品状态参数不正确");
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        return productMapper.adminList(normalizedKeyword, normalizedStatus).stream()
                .map(this::toAdminResponse)
                .toList();
    }

    public AdminProductResponse getAdminProduct(Long id) {
        Product product = productMapper.findById(id);
        if (product == null) {
            throw BusinessException.notFound("商品不存在");
        }
        return toAdminResponse(product);
    }

    @Transactional
    public AdminProductResponse create(Long adminId, ProductSaveRequest request) {
        Map<String, String> errors = new LinkedHashMap<>();
        LocalDateTime now = LocalDateTime.now(clock);
        validateCommon(request, errors);
        Integer stock = request.stock();
        if (stock == null || stock < 0) {
            putError(errors, "stock", "商品库存不能小于 0");
        } else if (stock > MAX_STOCK) {
            putError(errors, "stock", "商品库存过大");
        }
        String status = normalizeStatus(request.status(), STATUS_ON, errors);
        int stockAlert = request.stockAlert() == null ? DEFAULT_STOCK_ALERT : request.stockAlert();
        int sortWeight = request.sortWeight() == null ? 0 : request.sortWeight();
        if (!errors.isEmpty()) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        Product product = Product.builder()
                .categoryId(request.categoryId())
                .title(trimToEmpty(request.title()))
                .subtitle(trimToEmpty(request.subtitle()))
                .description(trimToEmpty(request.description()))
                .coverUrl(request.coverUrl() == null ? null : request.coverUrl().trim())
                .detailImagesJson(writeDetailImages(normalizeDetailImages(request.detailImages())))
                .priceCents(request.priceCents())
                .stock(stock)
                .stockAlert(stockAlert)
                .sortWeight(sortWeight)
                .sales(0)
                .status(status)
                .createdBy(adminId)
                .createdAt(now)
                .updatedAt(now)
                .build();
        productMapper.insert(product);
        if (stock > 0) {
            stockLogMapper.insert(StockLog.builder()
                    .productId(product.getId())
                    .beforeStock(0)
                    .afterStock(stock)
                    .delta(stock)
                    .operatorId(adminId)
                    .reason(STOCK_REASON_CREATE)
                    .createdAt(now)
                    .build());
        }
        return getAdminProduct(product.getId());
    }

    @Transactional
    public AdminProductResponse update(Long adminId, Long id, ProductSaveRequest request) {
        Product existing = productMapper.findById(id);
        if (existing == null) {
            throw BusinessException.notFound("商品不存在");
        }
        String previousStatus = existing.getStatus();
        Long previousPriceCents = existing.getPriceCents();
        Map<String, String> errors = new LinkedHashMap<>();
        if (request.stock() != null) {
            putError(errors, "stock", "库存请通过库存调整接口修改");
        }
        validateCommon(request, errors);
        String nextStatus = existing.getStatus();
        if (request.status() != null && !request.status().isBlank()) {
            String requestedStatus = request.status().trim();
            if (!STATUSES.contains(requestedStatus)) {
                putError(errors, "status", "商品状态只能为 draft/on/off");
            } else {
                nextStatus = requestedStatus;
            }
        }
        if (!errors.isEmpty()) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        if (nextStatus != null && !nextStatus.equals(existing.getStatus())
                && !STATUS_TRANSITIONS.getOrDefault(existing.getStatus(), Set.of()).contains(nextStatus)) {
            throw BusinessException.of(HttpStatus.CONFLICT, "INVALID_STATE_TRANSITION",
                    "当前商品状态不可变更为 " + nextStatus);
        }
        LocalDateTime now = LocalDateTime.now(clock);
        existing.setCategoryId(request.categoryId());
        existing.setTitle(trimToEmpty(request.title()));
        existing.setSubtitle(trimToEmpty(request.subtitle()));
        existing.setDescription(trimToEmpty(request.description()));
        existing.setCoverUrl(request.coverUrl() == null ? null : request.coverUrl().trim());
        existing.setDetailImagesJson(writeDetailImages(normalizeDetailImages(request.detailImages())));
        existing.setPriceCents(request.priceCents());
        existing.setStockAlert(request.stockAlert() == null
                ? (existing.getStockAlert() == null ? DEFAULT_STOCK_ALERT : existing.getStockAlert())
                : request.stockAlert());
        existing.setSortWeight(request.sortWeight() == null
                ? (existing.getSortWeight() == null ? 0 : existing.getSortWeight())
                : request.sortWeight());
        existing.setStatus(nextStatus);
        existing.setUpdatedAt(now);
        productMapper.update(existing);
        if (previousPriceCents != null && !previousPriceCents.equals(request.priceCents())) {
            Map<String, Object> before = new LinkedHashMap<>();
            before.put("priceCents", previousPriceCents);
            Map<String, Object> after = new LinkedHashMap<>();
            after.put("priceCents", request.priceCents());
            auditService.record(adminId, AuditService.ACTION_PRODUCT_PRICE_CHANGE,
                    AuditService.TARGET_PRODUCT, id, before, after);
        }
        if (previousStatus != null && nextStatus != null && !previousStatus.equals(nextStatus)) {
            Map<String, Object> before = new LinkedHashMap<>();
            before.put("status", previousStatus);
            Map<String, Object> after = new LinkedHashMap<>();
            after.put("status", nextStatus);
            auditService.record(adminId, AuditService.ACTION_PRODUCT_STATUS_CHANGE,
                    AuditService.TARGET_PRODUCT, id, before, after);
        }
        return getAdminProduct(id);
    }

    @Transactional
    public AdminProductResponse updateStatus(Long adminId, Long id, String status) {
        Map<String, String> errors = new LinkedHashMap<>();
        String normalized = normalizeStatus(status, null, errors);
        if (normalized == null) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        Product existing = productMapper.findById(id);
        if (existing == null) {
            throw BusinessException.notFound("商品不存在");
        }
        if (normalized.equals(existing.getStatus())) {
            return toAdminResponse(existing);
        }
        if (!STATUS_TRANSITIONS.getOrDefault(existing.getStatus(), Set.of()).contains(normalized)) {
            throw BusinessException.of(HttpStatus.CONFLICT, "INVALID_STATE_TRANSITION",
                    "当前商品状态不可变更为 " + normalized);
        }
        LocalDateTime now = LocalDateTime.now(clock);
        productMapper.updateStatus(id, normalized, now);
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("status", existing.getStatus());
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("status", normalized);
        auditService.record(adminId, AuditService.ACTION_PRODUCT_STATUS_CHANGE,
                AuditService.TARGET_PRODUCT, id, before, after);
        return getAdminProduct(id);
    }

    @Transactional
    public void softDelete(Long adminId, Long id) {
        updateStatus(adminId, id, STATUS_OFF);
    }

    @Transactional
    public AdminProductResponse adjustStock(Long adminId, Long id, StockAdjustRequest request) {
        Map<String, String> errors = new LinkedHashMap<>();
        Integer delta = request == null ? null : request.delta();
        if (delta == null) {
            putError(errors, "delta", "请输入库存调整数量");
        } else if (delta == 0) {
            putError(errors, "delta", "库存调整数量不能为 0");
        }
        String reason = request == null || request.reason() == null ? "" : request.reason().trim();
        if (reason.isEmpty() || reason.length() > 100) {
            putError(errors, "reason", "请填写调整原因（1-100 字符）");
        }
        if (!errors.isEmpty()) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        Product product = productMapper.findByIdForUpdate(id);
        if (product == null) {
            throw BusinessException.notFound("商品不存在");
        }
        int before = product.getStock() == null ? 0 : product.getStock();
        long afterCandidate = (long) before + delta;
        if (afterCandidate < 0) {
            Map<String, String> stockErrors = new LinkedHashMap<>();
            stockErrors.put("delta", "库存不能为负");
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", stockErrors);
        }
        if (afterCandidate > MAX_STOCK) {
            Map<String, String> stockErrors = new LinkedHashMap<>();
            stockErrors.put("delta", "库存过大");
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", stockErrors);
        }
        int after = (int) afterCandidate;
        LocalDateTime now = LocalDateTime.now(clock);
        productMapper.updateStock(id, after, now);
        stockLogMapper.insert(StockLog.builder()
                .productId(id)
                .beforeStock(before)
                .afterStock(after)
                .delta(delta)
                .operatorId(adminId)
                .reason(reason)
                .createdAt(now)
                .build());
        Map<String, Object> auditBefore = new LinkedHashMap<>();
        auditBefore.put("stock", before);
        Map<String, Object> auditAfter = new LinkedHashMap<>();
        auditAfter.put("stock", after);
        auditAfter.put("delta", delta);
        auditAfter.put("reason", reason);
        auditService.record(adminId, AuditService.ACTION_STOCK_ADJUST, AuditService.TARGET_PRODUCT,
                id, auditBefore, auditAfter);
        stockAlertService.alertIfZero(id, before, after, "STOCK_ADJUST", null, adminId);
        return getAdminProduct(id);
    }

    public List<StockLogResponse> listStockLogs(Long productId) {
        if (productMapper.findById(productId) == null) {
            throw BusinessException.notFound("商品不存在");
        }
        return stockLogMapper.findByProductId(productId).stream()
                .map(log -> new StockLogResponse(
                        log.getId(),
                        log.getProductId(),
                        log.getBeforeStock(),
                        log.getAfterStock(),
                        log.getDelta(),
                        log.getOperatorId(),
                        log.getOperatorName(),
                        log.getReason(),
                        log.getCreatedAt()))
                .toList();
    }

    private void validateCommon(ProductSaveRequest request, Map<String, String> errors) {
        String title = trimToEmpty(request.title());
        if (title.isEmpty() || title.length() > TITLE_MAX) {
            putError(errors, "title", "商品标题长度需为 1-" + TITLE_MAX + " 个字符");
        }
        String subtitle = trimToEmpty(request.subtitle());
        if (subtitle.length() > SUBTITLE_MAX) {
            putError(errors, "subtitle", "商品副标题不能超过 " + SUBTITLE_MAX + " 个字符");
        }
        String description = trimToEmpty(request.description());
        if (description.length() > DESCRIPTION_MAX) {
            putError(errors, "description", "商品描述不能超过 " + DESCRIPTION_MAX + " 个字符");
        }
        Long priceCents = request.priceCents();
        if (priceCents == null) {
            putError(errors, "priceCents", "商品价格（分）不能为空");
        } else if (priceCents <= 0) {
            putError(errors, "priceCents", "商品价格（分）必须大于 0");
        } else if (priceCents > MAX_PRICE_CENTS) {
            putError(errors, "priceCents", "商品价格（分）过大");
        }
        String coverUrl = request.coverUrl() == null ? "" : request.coverUrl().trim();
        if (coverUrl.isEmpty()) {
            putError(errors, "coverUrl", "请上传商品主图");
        } else if (!isValidImageUrl(coverUrl)) {
            putError(errors, "coverUrl", "主图地址需为已上传的商品图片路径或 https 地址");
        }
        List<String> detailImages = request.detailImages();
        if (detailImages != null) {
            if (detailImages.size() > MAX_DETAIL_IMAGES) {
                putError(errors, "detailImages", "详情图最多上传 " + MAX_DETAIL_IMAGES + " 张");
            } else {
                for (String url : detailImages) {
                    if (url == null || url.isBlank() || !isValidImageUrl(url.trim())) {
                        putError(errors, "detailImages", "详情图地址需为已上传的商品图片路径或 https 地址");
                        break;
                    }
                }
            }
        }
        if (request.stockAlert() != null
                && (request.stockAlert() < 0 || request.stockAlert() > MAX_STOCK_ALERT)) {
            putError(errors, "stockAlert", "库存预警阈值需为 0-" + MAX_STOCK_ALERT + " 的整数");
        }
        if (request.sortWeight() != null
                && (request.sortWeight() < -MAX_SORT_WEIGHT || request.sortWeight() > MAX_SORT_WEIGHT)) {
            putError(errors, "sortWeight", "排序权重超出范围");
        }
        if (request.categoryId() != null && categoryMapper.findById(request.categoryId()) == null) {
            putError(errors, "categoryId", "商品分类不存在");
        }
    }

    private String normalizeStatus(String raw, String defaultValue, Map<String, String> errors) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        String value = raw.trim();
        if (!STATUSES.contains(value)) {
            putError(errors, "status", "商品状态只能为 draft/on/off");
            return null;
        }
        return value;
    }

    private List<String> normalizeDetailImages(List<String> detailImages) {
        if (detailImages == null || detailImages.isEmpty()) {
            return List.of();
        }
        List<String> normalized = new ArrayList<>();
        for (String url : detailImages) {
            normalized.add(url == null ? null : url.trim());
        }
        return normalized;
    }

    private boolean isValidImageUrl(String url) {
        if (url == null || url.isBlank() || url.length() > URL_MAX) {
            return false;
        }
        if (url.startsWith(LOCAL_IMAGE_PREFIX)) {
            String name = url.substring(LOCAL_IMAGE_PREFIX.length());
            return LOCAL_IMAGE_NAME.matcher(name).matches();
        }
        try {
            URI uri = URI.create(url);
            return "https".equalsIgnoreCase(uri.getScheme())
                    && uri.getHost() != null && !uri.getHost().isBlank();
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private List<String> parseDetailImages(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> parsed = objectMapper.readValue(json, new TypeReference<List<String>>() { });
            return parsed == null ? List.of() : parsed;
        } catch (JsonProcessingException ex) {
            return List.of();
        }
    }

    private String writeDetailImages(List<String> detailImages) {
        if (detailImages == null || detailImages.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(detailImages);
        } catch (JsonProcessingException ex) {
            throw BusinessException.of(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "服务器内部错误");
        }
    }

    private ProductResponse toProductResponse(Product product) {
        return new ProductResponse(
                product.getId(),
                product.getCategoryId(),
                product.getCategoryName(),
                product.getTitle(),
                product.getSubtitle(),
                product.getCoverUrl(),
                product.getPriceCents(),
                product.getStock(),
                isSoldOut(product),
                product.getSales(),
                product.getCreatedAt());
    }

    private ProductDetailView toDetailView(Product product) {
        return new ProductDetailView(
                product.getId(),
                product.getCategoryId(),
                product.getCategoryName(),
                product.getTitle(),
                product.getSubtitle(),
                product.getDescription(),
                product.getCoverUrl(),
                parseDetailImages(product.getDetailImagesJson()),
                product.getPriceCents(),
                product.getStock(),
                isSoldOut(product),
                product.getSales(),
                product.getCreatedAt());
    }

    private AdminProductResponse toAdminResponse(Product product) {
        return new AdminProductResponse(
                product.getId(),
                product.getCategoryId(),
                product.getCategoryName(),
                product.getTitle(),
                product.getSubtitle(),
                product.getDescription(),
                product.getCoverUrl(),
                parseDetailImages(product.getDetailImagesJson()),
                product.getPriceCents(),
                product.getStock(),
                product.getStockAlert(),
                isLowStock(product),
                product.getStatus(),
                product.getSortWeight(),
                product.getSales(),
                product.getCreatedBy(),
                product.getCreatedAt(),
                product.getUpdatedAt());
    }

    private boolean isLowStock(Product product) {
        Integer stock = product.getStock();
        Integer alert = product.getStockAlert();
        return stock != null && alert != null && stock < alert;
    }

    private boolean isSoldOut(Product product) {
        return product.getStock() != null && product.getStock() == 0;
    }

    private void putError(Map<String, String> errors, String field, String message) {
        if (errors.size() < MAX_FIELD_ERRORS) {
            errors.putIfAbsent(field, message);
        }
    }

    private String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }
}
