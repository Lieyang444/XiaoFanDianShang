package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.config.UploadProperties;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 本地磁盘文件存储：按分类子目录（如 avatars/products）落盘，UUID 随机命名，读取仅接受白名单文件名。
 */
@Component
public class LocalFileStorage implements FileStorage {

    private static final Pattern FILE_NAME_PATTERN = Pattern.compile("^[a-f0-9-]+\\.(jpg|jpeg|png|webp)$");
    private static final Pattern CATEGORY_PATTERN = Pattern.compile("^[a-z]+$");
    private static final String TYPE_JPEG = "image/jpeg";
    private static final String TYPE_PNG = "image/png";
    private static final String TYPE_WEBP = "image/webp";

    private final Path uploadRoot;

    public LocalFileStorage(UploadProperties properties) {
        String dir = properties.getDir() == null || properties.getDir().isBlank()
                ? "uploads"
                : properties.getDir();
        this.uploadRoot = Paths.get(dir).toAbsolutePath().normalize();
    }

    @Override
    public String store(String category, byte[] content, String extension) {
        Path categoryDir = resolveCategoryDir(category);
        String filename = UUID.randomUUID() + "." + extension;
        Path target = categoryDir.resolve(filename).normalize();
        if (!target.startsWith(categoryDir)) {
            throw BusinessException.of(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "文件名非法");
        }
        try {
            Files.createDirectories(categoryDir);
            Files.write(target, content);
        } catch (IOException ex) {
            try {
                Files.deleteIfExists(target);
            } catch (IOException ignored) {
                // 清理失败不影响错误返回
            }
            throw BusinessException.of(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "服务器内部错误");
        }
        return "/api/files/" + category + "/" + filename;
    }

    @Override
    public StoredFile load(String category, String name) {
        if (name == null || !FILE_NAME_PATTERN.matcher(name).matches() || !CATEGORY_PATTERN.matcher(category).matches()) {
            throw BusinessException.notFound("文件不存在");
        }
        Path categoryDir = resolveCategoryDir(category);
        Path target = categoryDir.resolve(name).normalize();
        if (!target.startsWith(categoryDir) || !Files.isRegularFile(target)) {
            throw BusinessException.notFound("文件不存在");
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
        return new StoredFile(new FileSystemResource(target), contentType);
    }

    @Override
    public void deleteQuietly(String category, String publicUrl) {
        String prefix = "/api/files/" + category + "/";
        if (publicUrl == null || !publicUrl.startsWith(prefix)) {
            return;
        }
        String name = publicUrl.substring(prefix.length());
        if (!FILE_NAME_PATTERN.matcher(name).matches()) {
            return;
        }
        Path categoryDir = resolveCategoryDir(category);
        Path target = categoryDir.resolve(name).normalize();
        if (target.startsWith(categoryDir)) {
            try {
                Files.deleteIfExists(target);
            } catch (IOException ignored) {
                // 清理失败不影响主流程
            }
        }
    }

    private Path resolveCategoryDir(String category) {
        if (!CATEGORY_PATTERN.matcher(category).matches()) {
            throw BusinessException.of(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "文件目录非法");
        }
        Path dir = uploadRoot.resolve(category).normalize();
        if (!dir.startsWith(uploadRoot)) {
            throw BusinessException.of(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "文件目录非法");
        }
        return dir;
    }
}
