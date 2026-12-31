package com.xiaofandianshang.mall.repository;

import com.xiaofandianshang.mall.entity.Refund;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface RefundMapper {

    String COLUMNS = "r.id, r.refund_no, r.order_id, r.order_no, r.user_id, r.amount_cents, r.reason, " +
            "r.description, r.status, r.reply, r.created_at, r.processed_at, u.username AS username";

    String JOINS = "FROM refunds r JOIN users u ON u.id = r.user_id ";

    @Insert("INSERT INTO refunds (refund_no, order_id, order_no, user_id, amount_cents, reason, description, status, created_at) " +
            "VALUES (#{refundNo}, #{orderId}, #{orderNo}, #{userId}, #{amountCents}, #{reason}, #{description}, #{status}, #{createdAt})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(Refund refund);

    @Select("SELECT " + COLUMNS + " " + JOINS + "WHERE r.refund_no = #{refundNo}")
    Refund findByRefundNo(@Param("refundNo") String refundNo);

    @Select("SELECT " + COLUMNS + " " + JOINS + "WHERE r.order_id = #{orderId} LIMIT 1")
    Refund findByOrderId(@Param("orderId") Long orderId);

    @Select("SELECT " + COLUMNS + " " + JOINS + "WHERE r.user_id = #{userId} ORDER BY r.id DESC LIMIT 100")
    List<Refund> findByUserId(@Param("userId") Long userId);

    @Select("<script>" +
            "SELECT " + COLUMNS + " " + JOINS +
            "<where><if test='status != null'> r.status = #{status} </if></where> " +
            "ORDER BY r.id DESC LIMIT 200" +
            "</script>")
    List<Refund> findAll(@Param("status") String status);

    @Select("SELECT COUNT(*) FROM refunds WHERE status = 'PENDING'")
    long countPending();

    @Update("UPDATE refunds SET status = 'APPROVED', reply = #{reply}, processed_at = #{now} " +
            "WHERE refund_no = #{refundNo} AND status = 'PENDING'")
    int markApproved(@Param("refundNo") String refundNo, @Param("reply") String reply, @Param("now") LocalDateTime now);
}
