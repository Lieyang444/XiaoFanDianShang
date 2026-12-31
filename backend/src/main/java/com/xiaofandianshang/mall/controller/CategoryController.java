package com.xiaofandianshang.mall.controller;

import com.xiaofandianshang.mall.entity.Category;
import com.xiaofandianshang.mall.service.CategoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/categories")
@RequiredArgsConstructor
@Tag(name = "分类", description = "公开分类列表")
public class CategoryController {

    private final CategoryService categoryService;

    @GetMapping
    @Operation(summary = "分类列表")
    public List<Category> list() {
        return categoryService.list();
    }
}
