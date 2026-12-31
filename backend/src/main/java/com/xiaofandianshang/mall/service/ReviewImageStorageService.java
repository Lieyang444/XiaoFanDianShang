package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.config.UploadProperties;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 评价图片本地存储：校验类型/大小/魔数，以服务端随机 UUID 命名写入 app.upload.dir/reviews/；
 * 读取仅接受白名单文件名，拒绝路径穿越。
 */
@Service
public class ReviewImageStorageService {

    public static final long MAX_REVIEW_IMAGE_BYTES = 5L * 1024 * 1024;
    public static final String PUBLIC_PREFIX = "/api/files/reviews/";

    private static final Pattern IMAGE_NAME_PATTERN = Pattern.compile("^[a-f0-9-]+\\.(jpg|jpeg|png|webp)$");
    private static final String TYPE_JPEG = "image/jpeg";
    private static final String TYPE_PNG = "image/png";
    private static final String TYPE_WEBP = "image/webp";

    private final Path reviewsDir;

    public ReviewImageStorageService(UploadProperties properties) {
        String dir = properties.getDir() == null || properties.getDir().isBlank()
                ? "uploads"
                : properties.getDir();
        this.reviewsDir = Paths.get(dir).toAbsolutePath().normalize().resolve("reviews");
    }

    public String store(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败",
                    Map.of("file", "请选择图片文件"));
        }
        if (file.getSize() > MAX_REVIEW_IMAGE_BYTES) {
            throw BusinessException.of(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE", "图片文件不能超过 5MB");
        }
        String declaredType = normalizeMediaType(file.getContentType());
        if (!TYPE_JPEG.equals(declaredType) && !TYPE_PNG.equals(declaredType) && !TYPE_WEBP.equals(declaredType)) {
            throw BusinessException.of(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE",
                    "图片仅支持 JPEG、PNG、WebP 格式");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败",
                    Map.of("file", "图片文件读取失败"));
        }
        if (bytes.length > MAX_REVIEW_IMAGE_BYTES) {
            throw BusinessException.of(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE", "图片文件不能超过 5MB");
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
        String filename = UUID.randomUUID() + "." + extension;
        Path target = reviewsDir.resolve(filename).normalize();
        if (!target.startsWith(reviewsDir)) {
            throw BusinessException.of(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "文件名非法");
        }
        try {
            Files.createDirectories(reviewsDir);
            Files.write(target, bytes);
        } catch (IOException ex) {
            try {
                Files.deleteIfExists(target);
            } catch (IOException ignored) {
                // 清理失败不影响错误返回
            }
            throw BusinessException.of(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "服务器内部错误");
        }
        return PUBLIC_PREFIX + filename;
    }

    public StoredImage load(String name) {
        if (name == null || !IMAGE_NAME_PATTERN.matcher(name).matches()) {
            throw BusinessException.notFound("图片不存在");
        }
        Path target = reviewsDir.resolve(name).normalize();
        if (!target.startsWith(reviewsDir) || !Files.isRegularFile(target)) {
            throw BusinessException.notFound("图片不存在");
        }
        String lower = name.toLowerCase(Locale.ROOT);
        String contentType;
        if (lower.endsWith(".png")) {
            contentType = TYPE_PNG;
        } else if (lower.endsWith(".webp")) {
            contentType = TYPE_WEBP;
        } else {
            contentType = TYPE_JPEG;
        }
        return new StoredImage(new FileSystemResource(target), contentType);
    }

    public boolean isPublicImageUrl(String url) {
        return url != null && IMAGE_NAME_PATTERN.matcher(url.startsWith(PUBLIC_PREFIX)
                ? url.substring(PUBLIC_PREFIX.length()) : "").matches();
    }

    public void deleteQuietly(String reviewImageUrl) {
        if (reviewImageUrl == null || !reviewImageUrl.startsWith(PUBLIC_PREFIX)) {
            return;
        }
        String name = reviewImageUrl.substring(PUBLIC_PREFIX.length());
        if (!IMAGE_NAME_PATTERN.matcher(name).matches()) {
            return;
        }
        Path target = reviewsDir.resolve(name).normalize();
        if (target.startsWith(reviewsDir)) {
            try {
                Files.deleteIfExists(target);
            } catch (IOException ignored) {
                // 清理失败不影响主流程
            }
        }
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

    public record StoredImage(Resource resource, String contentType) {
    }
}
