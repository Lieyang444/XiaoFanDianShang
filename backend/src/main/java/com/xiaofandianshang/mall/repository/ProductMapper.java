package com.xiaofandianshang.mall.repository;

import com.xiaofandianshang.mall.entity.Product;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface ProductMapper {

    String COLUMNS = "p.id, p.category_id, p.title, p.subtitle, p.description, p.cover_url, " +
            "p.detail_images AS detail_images_json, p.price_cents, p.stock, p.stock_alert, p.sort_weight, " +
            "p.sales, p.status, p.created_by, p.created_at, p.updated_at, c.name AS category_name";

    String JOINS = "FROM products p LEFT JOIN categories c ON c.id = p.category_id ";

    @Select("SELECT " + COLUMNS + " " + JOINS + "WHERE p.id = #{id}")
    Product findById(@Param("id") Long id);

    @Select("SELECT " + COLUMNS + " " + JOINS + "WHERE p.id = #{id} FOR UPDATE")
    Product findByIdForUpdate(@Param("id") Long id);

    @Select("<script>" +
            "SELECT " + COLUMNS + " " + JOINS +
            "WHERE p.status = 'on' " +
            "<if test='keyword != null'> AND (p.title LIKE CONCAT('%', #{keyword}, '%') OR p.subtitle LIKE CONCAT('%', #{keyword}, '%')) </if>" +
            "<if test='categoryId != null'> AND p.category_id = #{categoryId} </if>" +
            "<if test='minPriceCents != null'> AND p.price_cents &gt;= #{minPriceCents} </if>" +
            "<if test='maxPriceCents != null'> AND p.price_cents &lt;= #{maxPriceCents} </if>" +
            "<choose>" +
            "<when test=\"sort == 'sales'\"> ORDER BY p.sales DESC, p.id DESC </when>" +
            "<when test=\"sort == 'price_asc'\"> ORDER BY p.price_cents ASC, p.id DESC </when>" +
            "<when test=\"sort == 'price_desc'\"> ORDER BY p.price_cents DESC, p.id DESC </when>" +
            "<otherwise> ORDER BY p.created_at DESC, p.id DESC </otherwise>" +
            "</choose> " +
            "LIMIT #{limit} OFFSET #{offset}" +
            "</script>")
    List<Product> findPage(@Param("keyword") String keyword,
                           @Param("categoryId") Long categoryId,
                           @Param("minPriceCents") Long minPriceCents,
                           @Param("maxPriceCents") Long maxPriceCents,
                           @Param("sort") String sort,
                           @Param("offset") int offset,
                           @Param("limit") int limit);

    @Select("<script>" +
            "SELECT COUNT(*) FROM products p " +
            "WHERE p.status = 'on' " +
            "<if test='keyword != null'> AND (p.title LIKE CONCAT('%', #{keyword}, '%') OR p.subtitle LIKE CONCAT('%', #{keyword}, '%')) </if>" +
            "<if test='categoryId != null'> AND p.category_id = #{categoryId} </if>" +
            "<if test='minPriceCents != null'> AND p.price_cents &gt;= #{minPriceCents} </if>" +
            "<if test='maxPriceCents != null'> AND p.price_cents &lt;= #{maxPriceCents} </if>" +
            "</script>")
    long count(@Param("keyword") String keyword,
               @Param("categoryId") Long categoryId,
               @Param("minPriceCents") Long minPriceCents,
               @Param("maxPriceCents") Long maxPriceCents);

    @Select("<script>" +
            "SELECT " + COLUMNS + " " + JOINS +
            "WHERE 1 = 1 " +
            "<if test='keyword != null'> AND (p.title LIKE CONCAT('%', #{keyword}, '%') OR p.subtitle LIKE CONCAT('%', #{keyword}, '%')) </if>" +
            "<if test='status != null'> AND p.status = #{status} </if>" +
            "ORDER BY p.updated_at DESC, p.id DESC" +
            "</script>")
    List<Product> adminList(@Param("keyword") String keyword, @Param("status") String status);

    @Select("SELECT COUNT(*) FROM products")
    long countAll();

    @Select("SELECT COUNT(*) FROM products WHERE status = 'on' AND stock = 0")
    long countZeroStockOn();

    @Insert("INSERT INTO products (category_id, title, subtitle, description, cover_url, detail_images, price_cents, " +
            "stock, stock_alert, sort_weight, sales, status, created_by, created_at, updated_at) " +
            "VALUES (#{categoryId}, #{title}, #{subtitle}, #{description}, #{coverUrl}, #{detailImagesJson}, #{priceCents}, " +
            "#{stock}, #{stockAlert}, #{sortWeight}, #{sales}, #{status}, #{createdBy}, #{createdAt}, #{updatedAt})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(Product product);

    @Update("UPDATE products SET category_id = #{categoryId}, title = #{title}, subtitle = #{subtitle}, " +
            "description = #{description}, cover_url = #{coverUrl}, detail_images = #{detailImagesJson}, " +
            "price_cents = #{priceCents}, stock_alert = #{stockAlert}, sort_weight = #{sortWeight}, " +
            "status = #{status}, updated_at = #{updatedAt} WHERE id = #{id}")
    int update(Product product);

    @Update("UPDATE products SET stock = #{stock}, updated_at = #{updatedAt} WHERE id = #{id}")
    int updateStock(@Param("id") Long id, @Param("stock") int stock, @Param("updatedAt") LocalDateTime updatedAt);

    @Update("UPDATE products SET status = #{status}, updated_at = #{updatedAt} WHERE id = #{id}")
    int updateStatus(@Param("id") Long id, @Param("status") String status, @Param("updatedAt") LocalDateTime updatedAt);

    /**
     * 原子扣减库存：仅当商品在售且库存充足时才会更新成功。
     */
    @Update("UPDATE products SET stock = stock - #{quantity}, updated_at = #{updatedAt} " +
            "WHERE id = #{id} AND status = 'on' AND stock >= #{quantity}")
    int decreaseStock(@Param("id") Long id, @Param("quantity") int quantity,
                      @Param("updatedAt") LocalDateTime updatedAt);

    /**
     * 取消订单或退款时回补库存。
     */
    @Update("UPDATE products SET stock = stock + #{quantity}, updated_at = #{updatedAt} WHERE id = #{id}")
    int increaseStock(@Param("id") Long id, @Param("quantity") int quantity, @Param("updatedAt") LocalDateTime updatedAt);

    @Update("UPDATE products SET sales = sales + #{quantity} WHERE id = #{id}")
    int increaseSales(@Param("id") Long id, @Param("quantity") int quantity);
}
