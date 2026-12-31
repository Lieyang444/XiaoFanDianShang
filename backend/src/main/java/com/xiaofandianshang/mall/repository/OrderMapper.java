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

    String COLUMNS = "o.id, o.order_no, o.user_id, o.total_amount_cents, o.status, o.receiver_address, o.receiver_name, " +
            "o.receiver_phone, o.remark, o.payment_method, o.expires_at, o.shipping_company, o.shipping_no, " +
            "o.abnormal_flag, o.abnormal_reason, o.created_at, o.updated_at, o.paid_at, o.shipped_at, o.completed_at, " +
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
            "<where>" +
            "<if test='status != null'> AND o.status = #{status} </if>" +
            "<if test='abnormal != null'> AND o.abnormal_flag = " +
            "<choose><when test='abnormal'>1</when><otherwise>0</otherwise></choose> </if>" +
            "</where> " +
            "ORDER BY o.created_at DESC, o.id DESC" +
            "</script>")
    List<Order> findAll(@Param("status") String status, @Param("abnormal") Boolean abnormal);

    @Select("<script>" +
            "SELECT " + WITH_USER_COLUMNS + " FROM orders o JOIN users u ON u.id = o.user_id " +
            "<where>" +
            "<if test='status != null'> AND o.status = #{status} </if>" +
            "<if test='abnormal != null'> AND o.abnormal_flag = " +
            "<choose><when test='abnormal'>1</when><otherwise>0</otherwise></choose> </if>" +
            "</where> " +
            "ORDER BY o.created_at DESC, o.id DESC LIMIT #{limit} OFFSET #{offset}" +
            "</script>")
    List<Order> findAdminPage(@Param("status") String status, @Param("abnormal") Boolean abnormal,
                              @Param("offset") int offset, @Param("limit") int limit);

    @Select("<script>" +
            "SELECT COUNT(*) FROM orders o " +
            "<where>" +
            "<if test='status != null'> AND o.status = #{status} </if>" +
            "<if test='abnormal != null'> AND o.abnormal_flag = " +
            "<choose><when test='abnormal'>1</when><otherwise>0</otherwise></choose> </if>" +
            "</where>" +
            "</script>")
    long countAdmin(@Param("status") String status, @Param("abnormal") Boolean abnormal);

    @Select("SELECT COUNT(*) FROM orders WHERE created_at >= #{start} AND created_at <= #{end}")
    long countCreatedBetween(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("SELECT COUNT(*) FROM orders WHERE paid_at IS NOT NULL AND paid_at >= #{start} AND paid_at <= #{end}")
    long countPaidBetween(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("SELECT COALESCE(SUM(total_amount_cents), 0) FROM orders " +
            "WHERE paid_at IS NOT NULL AND paid_at >= #{start} AND paid_at <= #{end}")
    Long sumPaidGmvCentsBetween(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("SELECT COUNT(*) FROM orders WHERE abnormal_flag = 1")
    long countAbnormal();

    @Select("SELECT COUNT(*) FROM orders WHERE user_id = #{userId} AND paid_at IS NOT NULL AND id <> #{excludeOrderId}")
    long countOtherPaidOrders(@Param("userId") Long userId, @Param("excludeOrderId") Long excludeOrderId);

    @Select("<script>" +
            "SELECT " + COLUMNS + " FROM orders o WHERE o.status = 'PENDING_PAY' " +
            "AND o.expires_at &lt;= #{now} ORDER BY o.expires_at ASC, o.id ASC LIMIT #{limit}" +
            "</script>")
    List<Order> findExpiredPending(@Param("now") LocalDateTime now, @Param("limit") int limit);

    @Select("SELECT COUNT(*) FROM orders")
    long count();

    @Select("SELECT COALESCE(SUM(total_amount_cents), 0) FROM orders WHERE status IN ('PAID', 'SHIPPED', 'COMPLETED')")
    Long sumSalesCents();

    @Insert("INSERT INTO orders (order_no, user_id, total_amount_cents, status, receiver_address, receiver_name, " +
            "receiver_phone, remark, expires_at, abnormal_flag, created_at, updated_at) VALUES (#{orderNo}, #{userId}, " +
            "#{totalAmountCents}, #{status}, #{receiverAddress}, #{receiverName}, #{receiverPhone}, #{remark}, " +
            "#{expiresAt}, #{abnormalFlag}, #{createdAt}, #{updatedAt})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(Order order);

    @Update("UPDATE orders SET status = 'PAID', payment_method = #{paymentMethod}, paid_at = #{paidAt}, " +
            "updated_at = #{now} WHERE order_no = #{orderNo} AND status = 'PENDING_PAY'")
    int markPaidByPayment(@Param("orderNo") String orderNo, @Param("paymentMethod") String paymentMethod,
                          @Param("paidAt") LocalDateTime paidAt, @Param("now") LocalDateTime now);

    @Update("UPDATE orders SET status = 'CANCELLED', cancelled_at = #{now} " +
            "WHERE order_no = #{orderNo} AND user_id = #{userId} AND status = 'PENDING_PAY'")
    int markCancelled(@Param("orderNo") String orderNo, @Param("userId") Long userId, @Param("now") LocalDateTime now);

    @Update("UPDATE orders SET status = 'CANCELLED', cancelled_at = #{now}, updated_at = #{now} " +
            "WHERE order_no = #{orderNo} AND status = 'PENDING_PAY'")
    int markCancelledByTimeout(@Param("orderNo") String orderNo, @Param("now") LocalDateTime now);

    @Update("UPDATE orders SET abnormal_flag = 1, abnormal_reason = #{reason}, updated_at = #{now} " +
            "WHERE order_no = #{orderNo}")
    int markAbnormal(@Param("orderNo") String orderNo, @Param("reason") String reason, @Param("now") LocalDateTime now);

    @Update("UPDATE orders SET status = 'SHIPPED', shipped_at = #{now} " +
            "WHERE order_no = #{orderNo} AND status = 'PAID'")
    int markShipped(@Param("orderNo") String orderNo, @Param("now") LocalDateTime now);

    @Update("UPDATE orders SET status = 'SHIPPED', shipping_company = #{shippingCompany}, " +
            "shipping_no = #{shippingNo}, shipped_at = #{now}, updated_at = #{now} " +
            "WHERE order_no = #{orderNo} AND status = 'PAID'")
    int markShippedWithLogistics(@Param("orderNo") String orderNo, @Param("shippingCompany") String shippingCompany,
                                 @Param("shippingNo") String shippingNo, @Param("now") LocalDateTime now);

    @Update("UPDATE orders SET status = 'COMPLETED', completed_at = #{now} " +
            "WHERE order_no = #{orderNo} AND user_id = #{userId} AND status = 'SHIPPED'")
    int markCompleted(@Param("orderNo") String orderNo, @Param("userId") Long userId, @Param("now") LocalDateTime now);

    @Update("UPDATE orders SET status = 'REFUNDING' " +
            "WHERE order_no = #{orderNo} AND user_id = #{userId} AND status IN ('PAID', 'SHIPPED')")
    int markRefunding(@Param("orderNo") String orderNo, @Param("userId") Long userId);

    @Update("UPDATE orders SET status = 'REFUNDED', refunded_at = #{now} " +
            "WHERE order_no = #{orderNo} AND status = 'REFUNDING'")
    int markRefunded(@Param("orderNo") String orderNo, @Param("now") LocalDateTime now);

    @Update("UPDATE orders SET status = #{status}, updated_at = #{now} " +
            "WHERE order_no = #{orderNo} AND status = 'REFUNDING'")
    int revertRefund(@Param("orderNo") String orderNo, @Param("status") String status,
                     @Param("now") LocalDateTime now);
}
