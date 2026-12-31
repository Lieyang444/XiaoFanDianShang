package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.config.UploadProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProductImageStorageServiceTest {

    private static final byte[] JPEG = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10};
    private static final byte[] PNG = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00};
    private static final byte[] WEBP = new byte[]{0x52, 0x49, 0x46, 0x46, 0x24, 0x00, 0x00, 0x00, 0x57, 0x45, 0x42, 0x50};

    @TempDir
    Path tempDir;

    private ProductImageStorageService service;
    private Path productsDir;

    @BeforeEach
    void setUp() {
        UploadProperties properties = new UploadProperties();
        properties.setDir(tempDir.toString());
        service = new ProductImageStorageService(new LocalFileStorage(properties));
        productsDir = tempDir.resolve("products");
    }

    private long storedFileCount() throws Exception {
        if (!Files.exists(productsDir)) {
            return 0;
        }
        try (Stream<Path> files = Files.list(productsDir)) {
            return files.count();
        }
    }

    @Test
    void storesJpegPngWebpAndLoadsThem() throws Exception {
        String jpegUrl = service.store(new MockMultipartFile("file", "a.jpg", "image/jpeg", JPEG));
        String pngUrl = service.store(new MockMultipartFile("file", "a.png", "image/png", PNG));
        String webpUrl = service.store(new MockMultipartFile("file", "a.webp", "image/webp", WEBP));

        assertTrue(jpegUrl.matches("^/api/files/products/[0-9a-f-]+\\.jpg$"), jpegUrl);
        assertTrue(pngUrl.endsWith(".png"));
        assertTrue(webpUrl.endsWith(".webp"));
        assertEquals(3, storedFileCount());

        FileStorage.StoredFile stored = service.load(jpegUrl.substring("/api/files/products/".length()));
        assertArrayEquals(JPEG, stored.resource().getInputStream().readAllBytes());
        assertEquals("image/jpeg", stored.contentType());
        assertEquals("image/png", service.load(pngUrl.substring("/api/files/products/".length())).contentType());
        assertEquals("image/webp", service.load(webpUrl.substring("/api/files/products/".length())).contentType());
    }

    @Test
    void rejectsOversizedFileWith413WithoutWriting() throws Exception {
        byte[] huge = new byte[5 * 1024 * 1024 + 1];
        System.arraycopy(JPEG, 0, huge, 0, JPEG.length);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.store(new MockMultipartFile("file", "big.jpg", "image/jpeg", huge)));
        assertEquals(413, ex.getStatus().value());
        assertEquals("PAYLOAD_TOO_LARGE", ex.getCode());
        assertEquals(0, storedFileCount());
    }

    @Test
    void rejectsUnsupportedMediaTypeAndMissingFile() throws Exception {
        BusinessException gif = assertThrows(BusinessException.class,
                () -> service.store(new MockMultipartFile("file", "a.gif", "image/gif", "GIF89a".getBytes())));
        assertEquals(415, gif.getStatus().value());
        assertEquals("UNSUPPORTED_MEDIA_TYPE", gif.getCode());

        BusinessException empty = assertThrows(BusinessException.class,
                () -> service.store(new MockMultipartFile("file", "a.jpg", "image/jpeg", new byte[0])));
        assertEquals(400, empty.getStatus().value());
        assertTrue(empty.getFieldErrors().containsKey("file"));

        BusinessException missing = assertThrows(BusinessException.class, () -> service.store((MultipartFile) null));
        assertEquals(400, missing.getStatus().value());
        assertEquals(0, storedFileCount());
    }

    @Test
    void rejectsMagicMismatchWithoutWriting() throws Exception {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.store(new MockMultipartFile("file", "fake.png", "image/png", JPEG)));
        assertEquals(400, ex.getStatus().value());
        assertEquals("INVALID_REQUEST", ex.getCode());
        assertTrue(ex.getFieldErrors().containsKey("file"));
        assertEquals(0, storedFileCount());
    }

    @Test
    void loadRejectsInvalidNamesAndTraversal() {
        for (String bad : new String[]{"../secret.png", "a/b.png", "UPPER.png", "abc.txt", "abc"}) {
            BusinessException ex = assertThrows(BusinessException.class, () -> service.load(bad));
            assertEquals(404, ex.getStatus().value());
            assertEquals("NOT_FOUND", ex.getCode());
        }
    }
}
