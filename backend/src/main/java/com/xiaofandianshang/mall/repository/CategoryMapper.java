package com.xiaofandianshang.mall.repository;

import com.xiaofandianshang.mall.entity.Category;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface CategoryMapper {

    @Select("SELECT id, name, sort, created_at FROM categories ORDER BY sort ASC, id ASC")
    List<Category> findAll();

    @Select("SELECT id, name, sort, created_at FROM categories WHERE id = #{id}")
    Category findById(@Param("id") Long id);

    @Select("SELECT id, name, sort, created_at FROM categories WHERE name = #{name}")
    Category findByName(@Param("name") String name);

    @Select("SELECT COUNT(*) FROM categories")
    long count();

    @Insert("INSERT INTO categories (name, sort) VALUES (#{name}, #{sort})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(Category category);

    @Update("UPDATE categories SET name = #{name}, sort = #{sort} WHERE id = #{id}")
    int update(Category category);

    @Delete("DELETE FROM categories WHERE id = #{id}")
    int delete(@Param("id") Long id);
}
