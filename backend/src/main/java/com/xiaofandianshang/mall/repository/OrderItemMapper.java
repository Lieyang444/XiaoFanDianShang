package com.xiaofandianshang.mall.repository;

import com.xiaofandianshang.mall.entity.OrderItem;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface OrderItemMapper {

    String COLUMNS = "oi.id, oi.order_id, oi.product_id, oi.product_title, oi.image_url, oi.unit_price_cents, " +
            "oi.qty, oi.subtotal_cents";

    @Insert("INSERT INTO order_items (order_id, product_id, product_title, image_url, unit_price_cents, qty, subtotal_cents) " +
            "VALUES (#{orderId}, #{productId}, #{productTitle}, #{imageUrl}, #{unitPriceCents}, #{qty}, #{subtotalCents})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(OrderItem item);

    @Select("SELECT " + COLUMNS + " FROM order_items oi WHERE oi.order_id = #{orderId} ORDER BY oi.id ASC")
    List<OrderItem> findByOrderId(@Param("orderId") Long orderId);

    @Select("<script>" +
            "SELECT " + COLUMNS + " FROM order_items oi " +
            "WHERE oi.order_id IN " +
            "<foreach collection='orderIds' item='orderId' open='(' separator=',' close=')'>#{orderId}</foreach> " +
            "ORDER BY oi.id ASC" +
            "</script>")
    List<OrderItem> findByOrderIds(@Param("orderIds") List<Long> orderIds);
}
