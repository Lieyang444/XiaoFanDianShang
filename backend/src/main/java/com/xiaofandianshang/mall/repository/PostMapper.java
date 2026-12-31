package com.xiaofandianshang.mall.repository;

import com.xiaofandianshang.mall.entity.PostEntity;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface PostMapper {

    String COLUMNS = "id, author_id, title, content, cover_image, tags, status, created_at, updated_at";

    @Select("SELECT " + COLUMNS + " FROM posts WHERE id = #{id}")
    PostEntity findById(@Param("id") Long id);

    @Select("SELECT " + COLUMNS + " FROM posts WHERE status = 'published' " +
            "ORDER BY created_at DESC, id DESC LIMIT #{limit} OFFSET #{offset}")
    List<PostEntity> findPublishedPage(@Param("offset") int offset, @Param("limit") int limit);

    @Select("SELECT COUNT(*) FROM posts WHERE status = 'published'")
    long countPublished();

    @Insert("INSERT INTO posts (author_id, title, content, cover_image, tags, status, created_at, updated_at) " +
            "VALUES (#{authorId}, #{title}, #{content}, #{coverImage}, #{tags}, #{status}, #{createdAt}, #{updatedAt})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(PostEntity post);

    @Update("UPDATE posts SET title = #{title}, content = #{content}, cover_image = #{coverImage}, " +
            "tags = #{tags}, status = #{status}, updated_at = #{updatedAt} WHERE id = #{id}")
    int update(PostEntity post);

    @Delete("DELETE FROM posts WHERE id = #{id}")
    int deleteById(@Param("id") Long id);
}
