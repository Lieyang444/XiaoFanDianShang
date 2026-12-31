package com.xiaofandianshang.mall.repository;

import com.xiaofandianshang.mall.entity.Payment;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface PaymentMapper {

    String COLUMNS = "p.id, p.order_id, p.order_no, p.transaction_id, p.amount_cents, p.pay_channel, p.status, " +
            "p.paid_at, p.raw_callback, p.created_at, p.updated_at";

    @Insert("INSERT INTO payment (order_id, order_no, transaction_id, amount_cents, pay_channel, status, paid_at, " +
            "raw_callback, created_at, updated_at) VALUES (#{orderId}, #{orderNo}, #{transactionId}, #{amountCents}, " +
            "#{payChannel}, #{status}, #{paidAt}, #{rawCallback}, #{createdAt}, #{updatedAt})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(Payment payment);

    @Select("SELECT " + COLUMNS + " FROM payment p WHERE p.transaction_id = #{transactionId}")
    Payment findByTransactionId(@Param("transactionId") String transactionId);

    @Select("SELECT " + COLUMNS + " FROM payment p WHERE p.order_no = #{orderNo}")
    Payment findByOrderNo(@Param("orderNo") String orderNo);

    @Select("<script>" +
            "SELECT " + COLUMNS + " FROM payment p WHERE p.order_id IN " +
            "<foreach collection='orderIds' item='orderId' open='(' separator=',' close=')'>#{orderId}</foreach>" +
            "</script>")
    List<Payment> findByOrderIds(@Param("orderIds") List<Long> orderIds);

    @Select("<script>" +
            "SELECT " + COLUMNS + " FROM payment p " +
            "<where>" +
            "<if test='orderNo != null'> AND p.order_no = #{orderNo} </if>" +
            "<if test='transactionId != null'> AND p.transaction_id = #{transactionId} </if>" +
            "<if test='status != null'> AND p.status = #{status} </if>" +
            "</where> " +
            "ORDER BY p.paid_at DESC, p.id DESC" +
            "</script>")
    List<Payment> findAdmin(@Param("orderNo") String orderNo,
                            @Param("transactionId") String transactionId,
                            @Param("status") String status);

    @Update("UPDATE payment SET status = #{status}, updated_at = #{now} WHERE order_no = #{orderNo}")
    int updateStatusByOrderNo(@Param("orderNo") String orderNo, @Param("status") String status,
                              @Param("now") LocalDateTime now);

    @Select("SELECT " + COLUMNS + " FROM payment p WHERE p.paid_at >= #{start} AND p.paid_at < #{endExclusive} " +
            "ORDER BY p.paid_at ASC, p.id ASC")
    List<Payment> findByPaidAtRange(@Param("start") LocalDateTime start,
                                    @Param("endExclusive") LocalDateTime endExclusive);
}
