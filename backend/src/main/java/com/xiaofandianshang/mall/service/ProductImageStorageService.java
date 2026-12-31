package com.xiaofandianshang.mall.service;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;

/**
 * 商品图片存储：仅接受 jpeg/png/webp 且 ≤5MB，校验声明类型与文件魔数，经 FileStorage 落盘/读取。
 */
@Service
public class ProductImageStorageService {

    public static final long MAX_IMAGE_BYTES = 5L * 1024 * 1024;
    public static final String CATEGORY = "products";
    public static final String PUBLIC_PREFIX = "/api/files/products/";

    private static final String TYPE_JPEG = "image/jpeg";
    private static final String TYPE_PNG = "image/png";
    private static final String TYPE_WEBP = "image/webp";

    private final FileStorage fileStorage;

    public ProductImageStorageService(FileStorage fileStorage) {
        this.fileStorage = fileStorage;
    }

    public String store(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败",
                    Map.of("file", "请选择商品图片"));
        }
        if (file.getSize() > MAX_IMAGE_BYTES) {
            throw BusinessException.of(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE", "商品图片不能超过 5MB");
        }
        String declaredType = normalizeMediaType(file.getContentType());
        if (!TYPE_JPEG.equals(declaredType) && !TYPE_PNG.equals(declaredType) && !TYPE_WEBP.equals(declaredType)) {
            throw BusinessException.of(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE",
                    "商品图片仅支持 JPEG、PNG、WebP 格式");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败",
                    Map.of("file", "商品图片读取失败"));
        }
        if (bytes.length > MAX_IMAGE_BYTES) {
            throw BusinessException.of(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE", "商品图片不能超过 5MB");
        }
        String detectedType = detectType(bytes);
        if (detectedType == null || !detectedType.equals(declaredType)) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败",
                    Map.of("file", "图片文件内容与类型不匹配"));
        }
        String extension = switch (detectedType) {
            case TYPE_PNG -> "png";
            case TYPE_WEBP -> "webp";
            default -> "jpg";
        };
        return fileStorage.store(CATEGORY, bytes, extension);
    }

    public FileStorage.StoredFile load(String name) {
        return fileStorage.load(CATEGORY, name);
    }

    private static String normalizeMediaType(String contentType) {
        if (contentType == null) {
            return null;
        }
        int semicolon = contentType.indexOf(';');
        String base = semicolon >= 0 ? contentType.substring(0, semicolon) : contentType;
        return base.trim().toLowerCase(Locale.ROOT);
    }

    private static String detectType(byte[] bytes) {
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8 && (bytes[2] & 0xFF) == 0xFF) {
            return TYPE_JPEG;
        }
        if (bytes.length >= 8 && (bytes[0] & 0xFF) == 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4E && bytes[3] == 0x47
                && bytes[4] == 0x0D && bytes[5] == 0x0A && bytes[6] == 0x1A && bytes[7] == 0x0A) {
            return TYPE_PNG;
        }
        if (bytes.length >= 12 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') {
            return TYPE_WEBP;
        }
        return null;
    }
}
