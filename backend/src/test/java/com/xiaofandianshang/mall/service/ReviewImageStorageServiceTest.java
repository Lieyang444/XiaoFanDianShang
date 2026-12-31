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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReviewImageStorageServiceTest {

    private static final byte[] JPEG = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10, 0x4A, 0x46};
    private static final byte[] PNG = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00};
    private static final byte[] WEBP = new byte[]{0x52, 0x49, 0x46, 0x46, 0x24, 0x00, 0x00, 0x00, 0x57, 0x45, 0x42, 0x50};

    @TempDir
    Path tempDir;

    private ReviewImageStorageService service;
    private Path reviewsDir;

    @BeforeEach
    void setUp() {
        UploadProperties properties = new UploadProperties();
        properties.setDir(tempDir.toString());
        service = new ReviewImageStorageService(properties);
        reviewsDir = tempDir.resolve("reviews");
    }

    private long storedFileCount() throws Exception {
        if (!Files.exists(reviewsDir)) {
            return 0;
        }
        try (Stream<Path> files = Files.list(reviewsDir)) {
            return files.count();
        }
    }

    @Test
    void storesPngWithGeneratedNameAndLoadsIt() throws Exception {
        MultipartFile file = new MockMultipartFile("file", "review.png", "image/png", PNG);
        String url = service.store(file);

        assertTrue(url.matches("^/api/files/reviews/[0-9a-f-]+\\.png$"), url);
        assertEquals(1, storedFileCount());
        String name = url.substring("/api/files/reviews/".length());
        ReviewImageStorageService.StoredImage stored = service.load(name);
        assertArrayEquals(PNG, stored.resource().getInputStream().readAllBytes());
        assertEquals("image/png", stored.contentType());
    }

    @Test
    void storesJpegAndWebp() throws Exception {
        String jpegUrl = service.store(new MockMultipartFile("file", "a.jpg", "image/jpeg", JPEG));
        String webpUrl = service.store(new MockMultipartFile("file", "a.webp", "image/webp", WEBP));
        assertTrue(jpegUrl.endsWith(".jpg"));
        assertTrue(webpUrl.endsWith(".webp"));
        assertEquals(2, storedFileCount());
        assertEquals("image/jpeg", service.load(jpegUrl.substring("/api/files/reviews/".length())).contentType());
        assertEquals("image/webp", service.load(webpUrl.substring("/api/files/reviews/".length())).contentType());
    }

    @Test
    void rejectsOversizedFileWithoutWriting() throws Exception {
        byte[] huge = new byte[5 * 1024 * 1024 + 1];
        System.arraycopy(JPEG, 0, huge, 0, JPEG.length);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.store(new MockMultipartFile("file", "big.jpg", "image/jpeg", huge)));
        assertEquals(413, ex.getStatus().value());
        assertEquals("PAYLOAD_TOO_LARGE", ex.getCode());
        assertEquals(0, storedFileCount());
    }

    @Test
    void rejectsUnsupportedContentTypeWithoutWriting() throws Exception {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.store(new MockMultipartFile("file", "a.gif", "image/gif", JPEG)));
        assertEquals(415, ex.getStatus().value());
        assertEquals("UNSUPPORTED_MEDIA_TYPE", ex.getCode());
        assertEquals(0, storedFileCount());
    }

    @Test
    void rejectsForgedContentTypeByMagicBytes() throws Exception {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.store(new MockMultipartFile("file", "fake.png", "image/png", "not an image".getBytes())));
        assertEquals(400, ex.getStatus().value());
        assertEquals("INVALID_REQUEST", ex.getCode());
        assertEquals(0, storedFileCount());
    }

    @Test
    void rejectsEmptyFileAndMismatchedMagic() throws Exception {
        BusinessException empty = assertThrows(BusinessException.class,
                () -> service.store(new MockMultipartFile("file", "a.png", "image/png", new byte[0])));
        assertEquals(400, empty.getStatus().value());
        assertEquals("INVALID_REQUEST", empty.getCode());
        assertTrue(empty.getFieldErrors().containsKey("file"));

        BusinessException mismatch = assertThrows(BusinessException.class,
                () -> service.store(new MockMultipartFile("file", "a.png", "image/png", JPEG)));
        assertEquals(400, mismatch.getStatus().value());
        assertEquals(0, storedFileCount());
    }

    @Test
    void loadRejectsInvalidNamesAndMissingFiles() {
        BusinessException traversal = assertThrows(BusinessException.class, () -> service.load("../secret.png"));
        assertEquals(404, traversal.getStatus().value());
        BusinessException badName = assertThrows(BusinessException.class, () -> service.load("evil.exe"));
        assertEquals(404, badName.getStatus().value());
        BusinessException missing = assertThrows(BusinessException.class,
                () -> service.load("550e8400-e29b-41d4-a716-446655440000.png"));
        assertEquals(404, missing.getStatus().value());
    }

    @Test
    void deleteQuietlyRemovesOwnFileOnly() throws Exception {
        String url = service.store(new MockMultipartFile("file", "a.png", "image/png", PNG));
        String name = url.substring("/api/files/reviews/".length());
        Path stored = reviewsDir.resolve(name);
        assertTrue(Files.exists(stored));

        service.deleteQuietly(url);
        assertFalse(Files.exists(stored));

        service.deleteQuietly("/api/files/reviews/../secret.png");
        service.deleteQuietly(null);
        service.deleteQuietly("https://example.com/a.png");
        assertEquals(0, storedFileCount());
    }
}
