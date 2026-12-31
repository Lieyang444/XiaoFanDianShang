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
            "r.description, r.status, r.reply, r.reject_reason, r.operator_id, r.reviewed_at, r.wx_refund_id, " +
            "r.fail_reason, r.fail_code, r.retry_count, r.pre_refund_order_status, r.refunded_at, r.created_at, " +
            "r.updated_at, u.username AS username";

    String JOINS = "FROM refunds r JOIN users u ON u.id = r.user_id ";

    @Insert("INSERT INTO refunds (refund_no, order_id, order_no, user_id, amount_cents, reason, description, status, " +
            "pre_refund_order_status, retry_count, created_at, updated_at) VALUES (#{refundNo}, #{orderId}, #{orderNo}, " +
            "#{userId}, #{amountCents}, #{reason}, #{description}, #{status}, #{preRefundOrderStatus}, 0, #{createdAt}, #{updatedAt})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(Refund refund);

    @Select("SELECT " + COLUMNS + " " + JOINS + "WHERE r.refund_no = #{refundNo}")
    Refund findByRefundNo(@Param("refundNo") String refundNo);

    @Select("SELECT " + COLUMNS + " " + JOINS + "WHERE r.order_id = #{orderId} ORDER BY r.id DESC LIMIT 1")
    Refund findLatestByOrderId(@Param("orderId") Long orderId);

    @Select("SELECT " + COLUMNS + " " + JOINS +
            "WHERE r.order_id = #{orderId} AND r.status IN ('PENDING', 'REFUNDING', 'FAILED') ORDER BY r.id DESC LIMIT 1")
    Refund findActiveByOrderId(@Param("orderId") Long orderId);

    @Select("<script>" +
            "SELECT " + COLUMNS + " " + JOINS +
            "WHERE r.user_id = #{userId} " +
            "<if test='orderNo != null'> AND r.order_no = #{orderNo} </if>" +
            "ORDER BY r.id DESC LIMIT 100" +
            "</script>")
    List<Refund> findByUserId(@Param("userId") Long userId, @Param("orderNo") String orderNo);

    @Select("<script>" +
            "SELECT " + COLUMNS + " " + JOINS +
            "<where>" +
            "<if test='status != null'> AND r.status = #{status} </if>" +
            "<if test='orderNo != null'> AND r.order_no = #{orderNo} </if>" +
            "</where> " +
            "ORDER BY r.id DESC LIMIT 200" +
            "</script>")
    List<Refund> findAll(@Param("status") String status, @Param("orderNo") String orderNo);

    @Select("SELECT COUNT(*) FROM refunds WHERE status = 'PENDING'")
    long countPending();

    @Select("SELECT COUNT(*) FROM refunds WHERE status = 'REFUNDED' AND refunded_at >= #{start} AND refunded_at <= #{end}")
    long countRefundedBetween(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("SELECT COUNT(*) FROM refunds WHERE (status = 'REFUNDING' AND fail_reason IS NOT NULL) OR status = 'FAILED'")
    long countFailed();

    @Update("UPDATE refunds SET status = 'REFUNDING', operator_id = #{operatorId}, reply = #{reply}, " +
            "reviewed_at = #{now}, fail_reason = NULL, fail_code = NULL, updated_at = #{now} " +
            "WHERE refund_no = #{refundNo} AND status = 'PENDING'")
    int markReviewing(@Param("refundNo") String refundNo, @Param("operatorId") Long operatorId,
                      @Param("reply") String reply, @Param("now") LocalDateTime now);

    @Update("UPDATE refunds SET status = 'REJECTED', reject_reason = #{rejectReason}, operator_id = #{operatorId}, " +
            "reviewed_at = #{now}, updated_at = #{now} WHERE refund_no = #{refundNo} AND status = 'PENDING'")
    int markRejected(@Param("refundNo") String refundNo, @Param("rejectReason") String rejectReason,
                     @Param("operatorId") Long operatorId, @Param("now") LocalDateTime now);

    @Update("UPDATE refunds SET status = 'REFUNDED', wx_refund_id = COALESCE(#{wxRefundId}, wx_refund_id), " +
            "refunded_at = #{now}, fail_reason = NULL, fail_code = NULL, updated_at = #{now} " +
            "WHERE refund_no = #{refundNo} AND status = 'REFUNDING'")
    int markRefunded(@Param("refundNo") String refundNo, @Param("wxRefundId") String wxRefundId,
                     @Param("now") LocalDateTime now);

    @Update("UPDATE refunds SET wx_refund_id = COALESCE(#{wxRefundId}, wx_refund_id), fail_reason = NULL, " +
            "fail_code = NULL, updated_at = #{now} WHERE refund_no = #{refundNo} AND status = 'REFUNDING'")
    int markProcessing(@Param("refundNo") String refundNo, @Param("wxRefundId") String wxRefundId,
                       @Param("now") LocalDateTime now);

    @Update("UPDATE refunds SET fail_reason = #{failReason}, fail_code = #{failCode}, " +
            "wx_refund_id = COALESCE(#{wxRefundId}, wx_refund_id), updated_at = #{now} " +
            "WHERE refund_no = #{refundNo} AND status = 'REFUNDING'")
    int markFailed(@Param("refundNo") String refundNo, @Param("failCode") String failCode,
                   @Param("failReason") String failReason, @Param("wxRefundId") String wxRefundId,
                   @Param("now") LocalDateTime now);

    @Update("UPDATE refunds SET retry_count = retry_count + 1, updated_at = #{now} " +
            "WHERE refund_no = #{refundNo} AND status = 'REFUNDING'")
    int incrementRetry(@Param("refundNo") String refundNo, @Param("now") LocalDateTime now);
}
