package com.xiaofandianshang.mall.repository;

import com.xiaofandianshang.mall.entity.Review;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface ReviewMapper {

    String COLUMNS = "r.id, r.order_id, r.order_item_id, r.user_id, r.product_id, r.rating, r.content, r.created_at, " +
            "u.nickname AS nickname, p.name AS product_name, p.image_url AS product_image_url";

    @Insert("INSERT INTO reviews (order_id, order_item_id, user_id, product_id, rating, content) " +
            "VALUES (#{orderId}, #{orderItemId}, #{userId}, #{productId}, #{rating}, #{content})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(Review review);

    @Select("SELECT " + COLUMNS + " FROM reviews r JOIN users u ON u.id = r.user_id LEFT JOIN products p ON p.id = r.product_id " +
            "WHERE r.product_id = #{productId} ORDER BY r.id DESC LIMIT 100")
    List<Review> findByProductId(@Param("productId") Long productId);

    @Select("SELECT " + COLUMNS + " FROM reviews r JOIN users u ON u.id = r.user_id LEFT JOIN products p ON p.id = r.product_id " +
            "WHERE r.user_id = #{userId} ORDER BY r.id DESC LIMIT 100")
    List<Review> findByUserId(@Param("userId") Long userId);

    @Select("SELECT " + COLUMNS + " FROM reviews r JOIN users u ON u.id = r.user_id LEFT JOIN products p ON p.id = r.product_id " +
            "WHERE r.id = #{id}")
    Review findDetailById(@Param("id") Long id);

    @Select("SELECT id, order_id, order_item_id, user_id, product_id, rating, content, created_at FROM reviews WHERE order_item_id = #{orderItemId}")
    Review findByOrderItemId(@Param("orderItemId") Long orderItemId);

    @Select("SELECT COALESCE(AVG(rating), 0) FROM reviews WHERE product_id = #{productId}")
    Double avgRating(@Param("productId") Long productId);

    @Select("SELECT COUNT(*) FROM reviews WHERE product_id = #{productId}")
    long countByProductId(@Param("productId") Long productId);

    @Select("<script>" +
            "SELECT order_item_id FROM reviews WHERE order_item_id IN " +
            "<foreach collection='orderItemIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>" +
            "</script>")
    List<Long> findReviewedOrderItemIds(@Param("orderItemIds") List<Long> orderItemIds);
}
