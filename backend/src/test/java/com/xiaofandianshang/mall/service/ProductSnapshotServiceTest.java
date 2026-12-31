package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.ProductSnapshot;
import com.xiaofandianshang.mall.entity.Product;
import com.xiaofandianshang.mall.repository.ProductMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProductSnapshotServiceTest {

    private ProductMapper productMapper;
    private ProductSnapshotService service;

    @BeforeEach
    void setUp() {
        productMapper = mock(ProductMapper.class);
        service = new ProductSnapshotService(productMapper);
    }

    @Test
    void returnsSnapshotFields() {
        when(productMapper.findById(7L)).thenReturn(Product.builder().id(7L).title("机械键盘")
                .priceCents(7900L).status("on").stock(8).coverUrl("https://example.com/c.png").build());

        ProductSnapshot snapshot = service.getSnapshot(7L);

        assertEquals(7L, snapshot.id());
        assertEquals("机械键盘", snapshot.title());
        assertEquals(7900L, snapshot.priceCents());
        assertEquals("on", snapshot.status());
        assertEquals(8, snapshot.stock());
        assertEquals("https://example.com/c.png", snapshot.coverUrl());
    }

    @Test
    void lockSnapshotUsesForUpdateQueryAndHandlesMissing() {
        when(productMapper.findByIdForUpdate(7L)).thenReturn(Product.builder().id(7L).title("机械键盘")
                .priceCents(7900L).status("off").stock(0).coverUrl("img").build());
        ProductSnapshot snapshot = service.lockSnapshot(7L);
        verify(productMapper).findByIdForUpdate(7L);
        assertEquals("off", snapshot.status());

        assertNull(service.getSnapshot(99L));
        assertNull(service.getSnapshot(null));
    }
}
