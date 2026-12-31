package com.xiaofandianshang.mall.repository;

import com.xiaofandianshang.mall.entity.Product;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface ProductMapper {

    String COLUMNS = "p.id, p.category_id, p.name, p.description, p.price_cents, p.stock, p.sales, p.image_url, p.status, p.created_at, " +
            "c.name AS category_name";

    String JOINS = "FROM products p LEFT JOIN categories c ON c.id = p.category_id ";

    @Select("SELECT " + COLUMNS + " " + JOINS + "WHERE p.id = #{id}")
    Product findById(@Param("id") Long id);

    @Select("<script>" +
            "SELECT " + COLUMNS + " " + JOINS +
            "WHERE p.status = 1 " +
            "<if test='keyword != null'> AND (p.name LIKE CONCAT('%', #{keyword}, '%') OR p.description LIKE CONCAT('%', #{keyword}, '%')) </if>" +
            "<if test='categoryId != null'> AND p.category_id = #{categoryId} </if>" +
            "<if test='minPriceCents != null'> AND p.price_cents &gt;= #{minPriceCents} </if>" +
            "<if test='maxPriceCents != null'> AND p.price_cents &lt;= #{maxPriceCents} </if>" +
            "<choose>" +
            "<when test=\"sort == 'sales'\"> ORDER BY p.sales DESC, p.id DESC </when>" +
            "<when test=\"sort == 'price_asc'\"> ORDER BY p.price_cents ASC, p.id DESC </when>" +
            "<when test=\"sort == 'price_desc'\"> ORDER BY p.price_cents DESC, p.id DESC </when>" +
            "<when test=\"sort == 'newest'\"> ORDER BY p.created_at DESC, p.id DESC </when>" +
            "<otherwise> ORDER BY p.sales DESC, p.id DESC </otherwise>" +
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
            "WHERE p.status = 1 " +
            "<if test='keyword != null'> AND (p.name LIKE CONCAT('%', #{keyword}, '%') OR p.description LIKE CONCAT('%', #{keyword}, '%')) </if>" +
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
            "<if test='keyword != null'> AND (p.name LIKE CONCAT('%', #{keyword}, '%') OR p.description LIKE CONCAT('%', #{keyword}, '%')) </if>" +
            "<if test='status != null'> AND p.status = #{status} </if>" +
            "ORDER BY p.id DESC" +
            "</script>")
    List<Product> adminList(@Param("keyword") String keyword, @Param("status") Integer status);

    @Select("SELECT COUNT(*) FROM products")
    long countAll();

    @Insert("INSERT INTO products (category_id, name, description, price_cents, stock, sales, image_url, status, created_at) " +
            "VALUES (#{categoryId}, #{name}, #{description}, #{priceCents}, #{stock}, #{sales}, #{imageUrl}, #{status}, #{createdAt})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(Product product);

    @Update("UPDATE products SET category_id = #{categoryId}, name = #{name}, description = #{description}, price_cents = #{priceCents}, " +
            "stock = #{stock}, image_url = #{imageUrl}, status = #{status} WHERE id = #{id}")
    int update(Product product);

    @Update("UPDATE products SET status = #{status} WHERE id = #{id}")
    int updateStatus(@Param("id") Long id, @Param("status") int status);

    /**
     * 原子扣减库存：仅当商品上架且库存充足时才会更新成功。
     */
    @Update("UPDATE products SET stock = stock - #{quantity} WHERE id = #{id} AND status = 1 AND stock >= #{quantity}")
    int decreaseStock(@Param("id") Long id, @Param("quantity") int quantity);

    /**
     * 取消订单或退款时回补库存。
     */
    @Update("UPDATE products SET stock = stock + #{quantity} WHERE id = #{id}")
    int increaseStock(@Param("id") Long id, @Param("quantity") int quantity);

    @Update("UPDATE products SET sales = sales + #{quantity} WHERE id = #{id}")
    int increaseSales(@Param("id") Long id, @Param("quantity") int quantity);
}
