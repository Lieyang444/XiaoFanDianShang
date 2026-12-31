package com.xiaofandianshang.mall.service;

import java.util.Map;

/**
 * 分页参数解析：page 默认 1、size 默认 20，非法时写入 fieldErrors。
 */
final class Paging {

    private Paging() {
    }

    record Params(int page, int size, int offset) {
    }

    static Params parse(Integer page, Integer size, int defaultSize, int maxSize, Map<String, String> errors) {
        int currentPage = page == null ? 1 : page;
        if (currentPage < 1) {
            errors.putIfAbsent("page", "page 必须大于等于 1");
        }
        int pageSize = size == null ? defaultSize : size;
        if (pageSize < 1) {
            errors.putIfAbsent("size", "size 必须大于等于 1");
        } else if (pageSize > maxSize) {
            pageSize = maxSize;
        }
        if (!errors.isEmpty()) {
            return null;
        }
        return new Params(currentPage, pageSize, (currentPage - 1) * pageSize);
    }
}
