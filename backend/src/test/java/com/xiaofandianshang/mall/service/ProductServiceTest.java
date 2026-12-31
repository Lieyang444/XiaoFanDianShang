package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.ProductSaveRequest;
import com.xiaofandianshang.mall.entity.Product;
import com.xiaofandianshang.mall.repository.CategoryMapper;
import com.xiaofandianshang.mall.repository.ProductMapper;
import com.xiaofandianshang.mall.repository.ReviewMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProductServiceTest {

    private ProductMapper productMapper;
    private CategoryMapper categoryMapper;
    private ProductService service;

    @BeforeEach
    void setUp() {
        productMapper = mock(ProductMapper.class);
        categoryMapper = mock(CategoryMapper.class);
        ReviewMapper reviewMapper = mock(ReviewMapper.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-31T05:45:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new ProductService(productMapper, categoryMapper, reviewMapper, clock);
    }

    @Test
    void createStoresIntegerCents() {
        when(categoryMapper.findById(3L)).thenReturn(com.xiaofandianshang.mall.entity.Category.builder().id(3L).name("数码").build());
        AtomicReference<Product> saved = new AtomicReference<>();
        when(productMapper.insert(any(Product.class))).thenAnswer(inv -> {
            Product p = inv.getArgument(0);
            p.setId(55L);
            saved.set(p);
            return 1;
        });
        when(productMapper.findById(55L)).thenAnswer(inv -> saved.get());

        Product product = service.create(new ProductSaveRequest("鼠标", "描述", 7900L, 10, "img", 3L, 1));

        ArgumentCaptor<Product> captor = ArgumentCaptor.forClass(Product.class);
        verify(productMapper).insert(captor.capture());
        assertEquals(7900L, captor.getValue().getPriceCents());
        assertEquals(7900L, product.getPriceCents());
        assertEquals(1, product.getStatus());
    }

    @Test
    void rejectsNegativeOrMissingCents() {
        BusinessException negative = assertThrows(BusinessException.class,
                () -> service.create(new ProductSaveRequest("鼠标", "描述", -1L, 10, null, null, 1)));
        assertEquals(400, negative.getStatus().value());
        assertTrue(negative.getFieldErrors().containsKey("priceCents"));
        verify(productMapper, never()).insert(any());

        BusinessException missing = assertThrows(BusinessException.class,
                () -> service.create(new ProductSaveRequest("鼠标", "描述", null, 10, null, null, 1)));
        assertTrue(missing.getFieldErrors().containsKey("priceCents"));
    }

    @Test
    void listRejectsNegativeAndInvertedPriceRange() {
        assertThrows(BusinessException.class, () -> service.list(null, null, -1L, null, null, 1, 12));
        assertThrows(BusinessException.class, () -> service.list(null, null, 100L, 50L, null, 1, 12));
    }
}
