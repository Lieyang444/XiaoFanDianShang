package com.xiaofandianshang.mall.repository;

import com.xiaofandianshang.mall.entity.ReconDiff;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface ReconDiffMapper {

    String COLUMNS = "id, biz_date, transaction_id, order_no, diff_type, local_amount_cents, wx_amount_cents, " +
            "status, created_at, updated_at";

    @Insert("INSERT INTO recon_diff (biz_date, transaction_id, order_no, diff_type, local_amount_cents, " +
            "wx_amount_cents, status, created_at, updated_at) VALUES (#{bizDate}, #{transactionId}, #{orderNo}, " +
            "#{diffType}, #{localAmountCents}, #{wxAmountCents}, #{status}, #{createdAt}, #{updatedAt})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(ReconDiff diff);

    @Select("SELECT " + COLUMNS + " FROM recon_diff WHERE biz_date = #{bizDate} AND transaction_id = #{transactionId} " +
            "AND diff_type = #{diffType}")
    ReconDiff findByUnique(@Param("bizDate") LocalDate bizDate, @Param("transactionId") String transactionId,
                           @Param("diffType") String diffType);

    @Select("SELECT " + COLUMNS + " FROM recon_diff WHERE id = #{id}")
    ReconDiff findById(@Param("id") Long id);

    @Select("<script>" +
            "SELECT " + COLUMNS + " FROM recon_diff " +
            "<where>" +
            "<if test='bizDate != null'> AND biz_date = #{bizDate} </if>" +
            "<if test='status != null'> AND status = #{status} </if>" +
            "<if test='diffType != null'> AND diff_type = #{diffType} </if>" +
            "</where> " +
            "ORDER BY biz_date DESC, id DESC LIMIT #{limit} OFFSET #{offset}" +
            "</script>")
    List<ReconDiff> findAdmin(@Param("bizDate") LocalDate bizDate,
                              @Param("status") String status,
                              @Param("diffType") String diffType,
                              @Param("offset") int offset,
                              @Param("limit") int limit);

    @Select("<script>" +
            "SELECT COUNT(*) FROM recon_diff " +
            "<where>" +
            "<if test='bizDate != null'> AND biz_date = #{bizDate} </if>" +
            "<if test='status != null'> AND status = #{status} </if>" +
            "<if test='diffType != null'> AND diff_type = #{diffType} </if>" +
            "</where>" +
            "</script>")
    long countAdmin(@Param("bizDate") LocalDate bizDate,
                    @Param("status") String status,
                    @Param("diffType") String diffType);

    @Select("SELECT COUNT(*) FROM recon_diff WHERE status = 'OPEN'")
    long countOpen();

    @Update("UPDATE recon_diff SET status = 'RESOLVED', updated_at = #{now} WHERE id = #{id} AND status = 'OPEN'")
    int markResolved(@Param("id") Long id, @Param("now") LocalDateTime now);
}
