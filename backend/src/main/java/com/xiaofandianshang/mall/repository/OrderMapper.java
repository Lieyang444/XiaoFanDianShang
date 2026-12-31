package com.xiaofandianshang.mall.repository;

import com.xiaofandianshang.mall.entity.Order;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface OrderMapper {

    String COLUMNS = "o.id, o.order_no, o.user_id, o.total_amount_cents, o.status, o.shipping_address, o.receiver_name, " +
            "o.receiver_phone, o.payment_method, o.created_at, o.paid_at, o.shipped_at, o.completed_at, " +
            "o.cancelled_at, o.refunded_at";

    String WITH_USER_COLUMNS = COLUMNS + ", u.username AS username, u.nickname AS nickname";

    @Select("SELECT " + COLUMNS + " FROM orders o WHERE o.order_no = #{orderNo}")
    Order findByOrderNo(@Param("orderNo") String orderNo);

    @Select("SELECT " + COLUMNS + " FROM orders o WHERE o.order_no = #{orderNo} AND o.user_id = #{userId}")
    Order findByOrderNoAndUser(@Param("orderNo") String orderNo, @Param("userId") Long userId);

    @Select("<script>" +
            "SELECT " + COLUMNS + " FROM orders o WHERE o.user_id = #{userId} " +
            "<if test='status != null'> AND o.status = #{status} </if>" +
            "ORDER BY o.created_at DESC, o.id DESC" +
            "</script>")
    List<Order> findByUserId(@Param("userId") Long userId, @Param("status") String status);

    @Select("<script>" +
            "SELECT " + WITH_USER_COLUMNS + " FROM orders o JOIN users u ON u.id = o.user_id " +
            "<where><if test='status != null'> o.status = #{status} </if></where> " +
            "ORDER BY o.created_at DESC, o.id DESC" +
            "</script>")
    List<Order> findAll(@Param("status") String status);

    @Select("SELECT COUNT(*) FROM orders")
    long count();

    @Select("SELECT COALESCE(SUM(total_amount_cents), 0) FROM orders WHERE status IN ('PAID', 'SHIPPED', 'COMPLETED')")
    Long sumSalesCents();

    @Insert("INSERT INTO orders (order_no, user_id, total_amount_cents, status, shipping_address, receiver_name, " +
            "receiver_phone, created_at) VALUES (#{orderNo}, #{userId}, #{totalAmountCents}, #{status}, " +
            "#{shippingAddress}, #{receiverName}, #{receiverPhone}, #{createdAt})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(Order order);

    @Update("UPDATE orders SET status = 'PAID', payment_method = #{paymentMethod}, paid_at = #{now} " +
            "WHERE order_no = #{orderNo} AND user_id = #{userId} AND status = 'PENDING_PAY'")
    int markPaid(@Param("orderNo") String orderNo, @Param("userId") Long userId,
                 @Param("paymentMethod") String paymentMethod, @Param("now") LocalDateTime now);

    @Update("UPDATE orders SET status = 'CANCELLED', cancelled_at = #{now} " +
            "WHERE order_no = #{orderNo} AND user_id = #{userId} AND status = 'PENDING_PAY'")
    int markCancelled(@Param("orderNo") String orderNo, @Param("userId") Long userId, @Param("now") LocalDateTime now);

    @Update("UPDATE orders SET status = 'SHIPPED', shipped_at = #{now} " +
            "WHERE order_no = #{orderNo} AND status = 'PAID'")
    int markShipped(@Param("orderNo") String orderNo, @Param("now") LocalDateTime now);

    @Update("UPDATE orders SET status = 'COMPLETED', completed_at = #{now} " +
            "WHERE order_no = #{orderNo} AND user_id = #{userId} AND status = 'SHIPPED'")
    int markCompleted(@Param("orderNo") String orderNo, @Param("userId") Long userId, @Param("now") LocalDateTime now);

    @Update("UPDATE orders SET status = 'REFUNDING' " +
            "WHERE order_no = #{orderNo} AND user_id = #{userId} AND status IN ('PAID', 'SHIPPED')")
    int markRefunding(@Param("orderNo") String orderNo, @Param("userId") Long userId);

    @Update("UPDATE orders SET status = 'REFUNDED', refunded_at = #{now} " +
            "WHERE order_no = #{orderNo} AND status = 'REFUNDING'")
    int markRefunded(@Param("orderNo") String orderNo, @Param("now") LocalDateTime now);
}
