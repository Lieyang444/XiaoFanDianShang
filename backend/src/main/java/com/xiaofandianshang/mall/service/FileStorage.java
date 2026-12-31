package com.xiaofandianshang.mall.service;

import org.springframework.core.io.Resource;

/**
 * 图片文件存储抽象：当前由 LocalFileStorage 落盘实现，后续可替换为对象存储适配器。
 */
public interface FileStorage {

    String store(String category, byte[] content, String extension);

    StoredFile load(String category, String name);

    void deleteQuietly(String category, String publicUrl);

    record StoredFile(Resource resource, String contentType) {
    }
}
