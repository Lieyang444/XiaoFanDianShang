package com.xiaofandianshang.mall.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaofandianshang.mall.dto.AdminProductResponse;
import com.xiaofandianshang.mall.dto.PageResponse;
import com.xiaofandianshang.mall.dto.ProductDetailResponse;
import com.xiaofandianshang.mall.dto.ProductResponse;
import com.xiaofandianshang.mall.dto.ProductSaveRequest;
import com.xiaofandianshang.mall.dto.StockAdjustRequest;
import com.xiaofandianshang.mall.entity.Category;
import com.xiaofandianshang.mall.entity.Product;
import com.xiaofandianshang.mall.entity.StockLog;
import com.xiaofandianshang.mall.repository.CategoryMapper;
import com.xiaofandianshang.mall.repository.ProductMapper;
import com.xiaofandianshang.mall.repository.ReviewMapper;
import com.xiaofandianshang.mall.repository.StockLogMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProductServiceTest {

    private ProductMapper productMapper;
    private CategoryMapper categoryMapper;
    private StockLogMapper stockLogMapper;
    private AuditService auditService;
    private AlertService alertService;
    private ProductService service;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai"));
    private static final String COVER = "https://example.com/cover.png";

    @BeforeEach
    void setUp() {
        productMapper = mock(ProductMapper.class);
        categoryMapper = mock(CategoryMapper.class);
        StockLogMapper stockLogMapper = mock(StockLogMapper.class);
        this.stockLogMapper = stockLogMapper;
        ReviewMapper reviewMapper = mock(ReviewMapper.class);
        auditService = mock(AuditService.class);
        alertService = mock(AlertService.class);
        service = new ProductService(productMapper, categoryMapper, reviewMapper, stockLogMapper, objectMapper, clock,
                auditService, new StockAlertService(alertService));
        when(categoryMapper.findById(3L)).thenReturn(Category.builder().id(3L).name("数码").build());
    }

    private ProductSaveRequest validCreateRequest() {
        return new ProductSaveRequest("机械键盘", "87 键热插拔", "描述", 7900L, 10, null,
                COVER, List.of("https://example.com/detail-1.png"), 3L, null, null);
    }

    private Product existingProduct(long id, String status, int stock, int stockAlert) {
        LocalDateTime created = LocalDateTime.of(2026, 12, 31, 12, 0);
        return Product.builder().id(id).categoryId(3L).categoryName("数码")
                .title("机械键盘").subtitle("副标题").description("描述")
                .coverUrl(COVER).detailImagesJson("[\"https://example.com/d.png\"]")
                .priceCents(7900L).stock(stock).stockAlert(stockAlert).sortWeight(0).sales(0)
                .status(status).createdBy(1L).createdAt(created).updatedAt(created).build();
    }

    @Test
    void createStoresIntegerCentsAndInitialStockLog() {
        AtomicReference<Product> saved = new AtomicReference<>();
        when(productMapper.insert(any(Product.class))).thenAnswer(inv -> {
            Product p = inv.getArgument(0);
            p.setId(55L);
            saved.set(p);
            return 1;
        });
        when(productMapper.findById(55L)).thenAnswer(inv -> saved.get());

        AdminProductResponse response = service.create(1L, validCreateRequest());

        ArgumentCaptor<Product> captor = ArgumentCaptor.forClass(Product.class);
        verify(productMapper).insert(captor.capture());
        Product value = captor.getValue();
        assertEquals(7900L, value.getPriceCents());
        assertEquals("机械键盘", value.getTitle());
        assertEquals("on", value.getStatus());
        assertEquals(5, value.getStockAlert());
        assertEquals(0, value.getSortWeight());
        assertEquals(1L, value.getCreatedBy());
        assertTrue(value.getDetailImagesJson().contains("detail-1.png"));
        assertEquals(7900L, response.priceCents());
        assertEquals("on", response.status());
        assertFalse(response.lowStock());
        assertEquals(List.of("https://example.com/detail-1.png"), response.detailImages());

        ArgumentCaptor<StockLog> logCaptor = ArgumentCaptor.forClass(StockLog.class);
        verify(stockLogMapper).insert(logCaptor.capture());
        assertEquals(0, logCaptor.getValue().getBeforeStock());
        assertEquals(10, logCaptor.getValue().getAfterStock());
        assertEquals(10, logCaptor.getValue().getDelta());
        assertEquals(1L, logCaptor.getValue().getOperatorId());
        assertEquals("商品新建初始库存", logCaptor.getValue().getReason());
    }

    @Test
    void createRejectsInvalidFieldsWithoutSideEffects() {
        List<ProductSaveRequest> badRequests = new ArrayList<>();
        badRequests.add(new ProductSaveRequest("  ", null, null, 7900L, 10, null, COVER, null, 3L, "on", 0));
        badRequests.add(new ProductSaveRequest("x".repeat(129), null, null, 7900L, 10, null, COVER, null, 3L, "on", 0));
        badRequests.add(new ProductSaveRequest("鼠标", null, null, 0L, 10, null, COVER, null, 3L, "on", 0));
        badRequests.add(new ProductSaveRequest("鼠标", null, null, -1L, 10, null, COVER, null, 3L, "on", 0));
        badRequests.add(new ProductSaveRequest("鼠标", null, null, 9999999999999L, 10, null, COVER, null, 3L, "on", 0));
        badRequests.add(new ProductSaveRequest("鼠标", null, null, null, 10, null, COVER, null, 3L, "on", 0));
        badRequests.add(new ProductSaveRequest("鼠标", null, null, 7900L, -1, null, COVER, null, 3L, "on", 0));
        badRequests.add(new ProductSaveRequest("鼠标", null, null, 7900L, 10, null, null, null, 3L, "on", 0));
        badRequests.add(new ProductSaveRequest("鼠标", null, null, 7900L, 10, null, "javascript:alert(1)", null, 3L, "on", 0));
        badRequests.add(new ProductSaveRequest("鼠标", null, null, 7900L, 10, null, "/api/files/products/bad name.png", null, 3L, "on", 0));
        badRequests.add(new ProductSaveRequest("鼠标", null, null, 7900L, 10, null, COVER, List.of("x"), 3L, "on", 0));
        badRequests.add(new ProductSaveRequest("鼠标", null, null, 7900L, 10, 1000, COVER, null, 3L, "on", 0));
        badRequests.add(new ProductSaveRequest("鼠标", null, null, 7900L, 10, null, COVER, null, 3L, "invalid", 0));
        badRequests.add(new ProductSaveRequest("鼠标", null, null, 7900L, 10, null, COVER, null, null, "on", 2_000_000));
        for (ProductSaveRequest request : badRequests) {
            BusinessException ex = assertThrows(BusinessException.class, () -> service.create(1L, request));
            assertEquals(400, ex.getStatus().value());
            assertEquals("INVALID_REQUEST", ex.getCode());
            assertNotNull(ex.getFieldErrors());
            assertFalse(ex.getFieldErrors().isEmpty());
        }
        // 未知分类
        BusinessException category = assertThrows(BusinessException.class, () -> service.create(1L,
                new ProductSaveRequest("鼠标", null, null, 7900L, 10, null, COVER, null, 999L, "on", 0)));
        assertTrue(category.getFieldErrors().containsKey("categoryId"));
        // 详情图超过 9 张
        List<String> tenImages = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            tenImages.add("https://example.com/" + i + ".png");
        }
        BusinessException tooMany = assertThrows(BusinessException.class, () -> service.create(1L,
                new ProductSaveRequest("鼠标", null, null, 7900L, 10, null, COVER, tenImages, 3L, "on", 0)));
        assertTrue(tooMany.getFieldErrors().containsKey("detailImages"));
        verify(productMapper, never()).insert(any());
        verify(stockLogMapper, never()).insert(any());
    }

    @Test
    void listRejectsInvalidPagingAndMapsBuyerFields() {
        assertThrows(BusinessException.class, () -> service.list(null, null, -1L, null, null, 1, 12));
        assertThrows(BusinessException.class, () -> service.list(null, null, 100L, 50L, null, 1, 12));
        assertThrows(BusinessException.class, () -> service.list(null, null, null, null, null, 0, 12));
        assertThrows(BusinessException.class, () -> service.list(null, null, null, null, null, 1, 101));

        Product soldOut = existingProduct(1L, "on", 0, 5);
        when(productMapper.count(null, null, null, null)).thenReturn(1L);
        when(productMapper.findPage(null, null, null, null, "default", 0, 12)).thenReturn(List.of(soldOut));
        PageResponse<ProductResponse> page = service.list(null, null, null, null, null, 1, 12);
        assertEquals(1, page.items().size());
        ProductResponse item = page.items().get(0);
        assertEquals("机械键盘", item.title());
        assertEquals(0, item.stock());
        assertTrue(item.soldOut());
        assertEquals(COVER, item.coverUrl());
    }

    @Test
    void detailOnlyAllowsOnSaleAndReturnsImages() {
        when(productMapper.findById(1L)).thenReturn(existingProduct(1L, "off", 5, 5));
        BusinessException off = assertThrows(BusinessException.class, () -> service.getDetail(1L));
        assertEquals(404, off.getStatus().value());
        assertEquals("NOT_FOUND", off.getCode());

        Product onSale = existingProduct(2L, "on", 3, 5);
        when(productMapper.findById(2L)).thenReturn(onSale);
        ProductDetailResponse detail = service.getDetail(2L);
        assertEquals("机械键盘", detail.product().title());
        assertEquals(List.of("https://example.com/d.png"), detail.product().detailImages());
        assertEquals(0.0, detail.ratingAvg());
        assertFalse(detail.product().soldOut());
    }

    @Test
    void updateRejectsStockChangesAndAppliesEdits() {
        when(productMapper.findById(1L)).thenReturn(existingProduct(1L, "on", 8, 5));
        ProductSaveRequest withStock = new ProductSaveRequest("新标题", null, null, 8900L, 8, null,
                COVER, null, 3L, "on", 0);
        BusinessException ex = assertThrows(BusinessException.class, () -> service.update(1L, 1L, withStock));
        assertTrue(ex.getFieldErrors().containsKey("stock"));
        verify(productMapper, never()).update(any());

        ProductSaveRequest valid = new ProductSaveRequest(" 新标题 ", "新副标题", "新描述", 8900L, null, 3,
                COVER, List.of(), 3L, "on", 12);
        AtomicReference<Product> saved = new AtomicReference<>();
        when(productMapper.update(any(Product.class))).thenAnswer(inv -> {
            Product p = inv.getArgument(0);
            saved.set(p);
            return 1;
        });
        when(productMapper.findById(1L)).thenReturn(existingProduct(1L, "on", 8, 5))
                .thenAnswer(inv -> saved.get());
        AdminProductResponse response = service.update(1L, 1L, valid);
        assertEquals("新标题", response.title());
        assertEquals(8900L, response.priceCents());
        assertEquals(8, response.stock());
        assertEquals(3, response.stockAlert());
        assertEquals(12, response.sortWeight());
        assertTrue(response.detailImages().isEmpty());
    }

    @Test
    void statusMachineAndSoftDelete() {
        when(productMapper.findById(1L)).thenReturn(existingProduct(1L, "on", 5, 5));
        BusinessException illegal = assertThrows(BusinessException.class, () -> service.updateStatus(1L, 1L, "draft"));
        assertEquals(409, illegal.getStatus().value());
        assertEquals("INVALID_STATE_TRANSITION", illegal.getCode());

        BusinessException invalid = assertThrows(BusinessException.class, () -> service.updateStatus(1L, 1L, "bad"));
        assertEquals(400, invalid.getStatus().value());
        assertTrue(invalid.getFieldErrors().containsKey("status"));

        when(productMapper.updateStatus(eq(1L), eq("off"), any())).thenReturn(1);
        when(productMapper.findById(1L)).thenReturn(existingProduct(1L, "on", 5, 5), existingProduct(1L, "off", 5, 5));
        AdminProductResponse off = service.updateStatus(1L, 1L, "off");
        assertEquals("off", off.status());
        verify(productMapper).updateStatus(eq(1L), eq("off"), any());

        // 同状态幂等不更新
        AdminProductResponse same = service.updateStatus(1L, 1L, "off");
        assertEquals("off", same.status());
        assertEquals(1, org.mockito.Mockito.mockingDetails(productMapper).getInvocations().stream()
                .filter(inv -> inv.getMethod().getName().equals("updateStatus")).count());

        // 下架商品不可直接改草稿
        BusinessException offToDraft = assertThrows(BusinessException.class, () -> service.updateStatus(1L, 1L, "draft"));
        assertEquals(409, offToDraft.getStatus().value());

        // 下架可重新上架
        when(productMapper.findById(2L)).thenReturn(existingProduct(2L, "off", 5, 5), existingProduct(2L, "on", 5, 5));
        when(productMapper.updateStatus(eq(2L), eq("on"), any())).thenReturn(1);
        assertEquals("on", service.updateStatus(1L, 2L, "on").status());

        // draft -> on 允许
        when(productMapper.findById(3L)).thenReturn(existingProduct(3L, "draft", 5, 5), existingProduct(3L, "on", 5, 5));
        when(productMapper.updateStatus(eq(3L), eq("on"), any())).thenReturn(1);
        assertEquals("on", service.updateStatus(1L, 3L, "on").status());
    }

    @Test
    void softDeleteRejectsMissingProduct() {
        when(productMapper.findById(99L)).thenReturn(null);
        BusinessException ex = assertThrows(BusinessException.class, () -> service.softDelete(1L, 99L));
        assertEquals(404, ex.getStatus().value());
    }

    @Test
    void adjustStockWritesLogAndRejectsInvalidDelta() {
        Product locked = existingProduct(1L, "on", 5, 5);
        when(productMapper.findByIdForUpdate(1L)).thenReturn(locked);
        when(productMapper.findById(1L)).thenReturn(existingProduct(1L, "on", 2, 5));
        when(productMapper.updateStock(eq(1L), eq(2), any())).thenReturn(1);

        AdminProductResponse response = service.adjustStock(9L, 1L, new StockAdjustRequest(-3, " 盘亏修正 "));
        assertEquals(2, response.stock());
        ArgumentCaptor<StockLog> logCaptor = ArgumentCaptor.forClass(StockLog.class);
        verify(stockLogMapper).insert(logCaptor.capture());
        assertEquals(5, logCaptor.getValue().getBeforeStock());
        assertEquals(2, logCaptor.getValue().getAfterStock());
        assertEquals(-3, logCaptor.getValue().getDelta());
        assertEquals(9L, logCaptor.getValue().getOperatorId());
        assertEquals("盘亏修正", logCaptor.getValue().getReason());
        verify(productMapper).updateStock(eq(1L), eq(2), any());

        BusinessException negative = assertThrows(BusinessException.class,
                () -> service.adjustStock(9L, 1L, new StockAdjustRequest(-6, "过度扣减")));
        assertEquals(400, negative.getStatus().value());
        assertTrue(negative.getFieldErrors().containsKey("delta"));
        verify(productMapper, org.mockito.Mockito.times(1)).updateStock(eq(1L), eq(2), any());

        BusinessException zero = assertThrows(BusinessException.class,
                () -> service.adjustStock(9L, 1L, new StockAdjustRequest(0, "无效")));
        assertTrue(zero.getFieldErrors().containsKey("delta"));
        BusinessException blankReason = assertThrows(BusinessException.class,
                () -> service.adjustStock(9L, 1L, new StockAdjustRequest(1, "   ")));
        assertTrue(blankReason.getFieldErrors().containsKey("reason"));
        BusinessException longReason = assertThrows(BusinessException.class,
                () -> service.adjustStock(9L, 1L, new StockAdjustRequest(1, "x".repeat(101))));
        assertTrue(longReason.getFieldErrors().containsKey("reason"));
    }

    @Test
    void listAdminLowStockBoundaryAndStatusValidation() {
        when(productMapper.adminList(null, null)).thenReturn(List.of(
                existingProduct(1L, "on", 4, 5),
                existingProduct(2L, "on", 5, 5),
                existingProduct(3L, "on", 0, 0),
                existingProduct(4L, "on", 0, 5)));
        List<AdminProductResponse> list = service.listAdmin(null, null);
        assertTrue(list.get(0).lowStock());
        assertFalse(list.get(1).lowStock());
        assertFalse(list.get(2).lowStock());
        assertTrue(list.get(3).lowStock());

        BusinessException invalid = assertThrows(BusinessException.class, () -> service.listAdmin(null, "bad"));
        assertEquals(400, invalid.getStatus().value());
        assertTrue(invalid.getFieldErrors().containsKey("status"));
    }
}
