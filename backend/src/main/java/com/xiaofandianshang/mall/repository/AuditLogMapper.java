package com.xiaofandianshang.mall.repository;

import com.xiaofandianshang.mall.entity.AuditLog;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 审计日志只追加：仅提供 insert 与只读查询，不提供任何 update/delete 方法。
 */
@Mapper
public interface AuditLogMapper {

    String COLUMNS = "a.id, a.operator_id, a.action, a.target_type, a.target_id, a.before_value, a.after_value, " +
            "a.created_at, u.username AS operator_name";

    @Insert("INSERT INTO audit_log (operator_id, action, target_type, target_id, before_value, after_value, created_at) " +
            "VALUES (#{operatorId}, #{action}, #{targetType}, #{targetId}, #{beforeValue}, #{afterValue}, #{createdAt})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(AuditLog auditLog);

    @Select("<script>" +
            "SELECT " + COLUMNS + " FROM audit_log a LEFT JOIN users u ON u.id = a.operator_id " +
            "<where>" +
            "<if test='action != null'> AND a.action = #{action} </if>" +
            "<if test='targetType != null'> AND a.target_type = #{targetType} </if>" +
            "<if test='targetId != null'> AND a.target_id = #{targetId} </if>" +
            "<if test='operatorId != null'> AND a.operator_id = #{operatorId} </if>" +
            "<if test='from != null'> AND a.created_at &gt;= #{from} </if>" +
            "<if test='to != null'> AND a.created_at &lt;= #{to} </if>" +
            "</where> " +
            "ORDER BY a.created_at DESC, a.id DESC LIMIT #{limit} OFFSET #{offset}" +
            "</script>")
    List<AuditLog> findAdmin(@Param("action") String action,
                             @Param("targetType") String targetType,
                             @Param("targetId") Long targetId,
                             @Param("operatorId") Long operatorId,
                             @Param("from") LocalDateTime from,
                             @Param("to") LocalDateTime to,
                             @Param("offset") int offset,
                             @Param("limit") int limit);

    @Select("<script>" +
            "SELECT COUNT(*) FROM audit_log a " +
            "<where>" +
            "<if test='action != null'> AND a.action = #{action} </if>" +
            "<if test='targetType != null'> AND a.target_type = #{targetType} </if>" +
            "<if test='targetId != null'> AND a.target_id = #{targetId} </if>" +
            "<if test='operatorId != null'> AND a.operator_id = #{operatorId} </if>" +
            "<if test='from != null'> AND a.created_at &gt;= #{from} </if>" +
            "<if test='to != null'> AND a.created_at &lt;= #{to} </if>" +
            "</where>" +
            "</script>")
    long countAdmin(@Param("action") String action,
                    @Param("targetType") String targetType,
                    @Param("targetId") Long targetId,
                    @Param("operatorId") Long operatorId,
                    @Param("from") LocalDateTime from,
                    @Param("to") LocalDateTime to);
}
