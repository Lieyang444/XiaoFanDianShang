package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.dto.CategoryRequest;
import com.xiaofandianshang.mall.entity.Category;
import com.xiaofandianshang.mall.repository.CategoryMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class CategoryService {

    private static final int NAME_MAX_LENGTH = 64;

    private final CategoryMapper categoryMapper;

    public List<Category> list() {
        return categoryMapper.findAll();
    }

    public Category create(CategoryRequest request) {
        String name = validateName(request.name());
        if (categoryMapper.findByName(name) != null) {
            throw BusinessException.conflict("分类名称已存在");
        }
        Category category = Category.builder()
                .name(name)
                .sort(request.sort() == null ? 0 : request.sort())
                .build();
        categoryMapper.insert(category);
        return categoryMapper.findById(category.getId());
    }

    public Category update(Long id, CategoryRequest request) {
        Category existing = categoryMapper.findById(id);
        if (existing == null) {
            throw BusinessException.notFound("分类不存在");
        }
        String name = validateName(request.name());
        Category sameName = categoryMapper.findByName(name);
        if (sameName != null && !sameName.getId().equals(id)) {
            throw BusinessException.conflict("分类名称已存在");
        }
        Category updated = Category.builder()
                .id(id)
                .name(name)
                .sort(request.sort() == null ? existing.getSort() : request.sort())
                .build();
        categoryMapper.update(updated);
        return categoryMapper.findById(id);
    }

    public void delete(Long id) {
        Category existing = categoryMapper.findById(id);
        if (existing == null) {
            throw BusinessException.notFound("分类不存在");
        }
        categoryMapper.delete(id);
    }

    private String validateName(String rawName) {
        String name = rawName == null ? "" : rawName.trim();
        if (name.isEmpty() || name.length() > NAME_MAX_LENGTH) {
            throw BusinessException.badRequest("分类名称长度需为 1-" + NAME_MAX_LENGTH + " 个字符");
        }
        return name;
    }
}
