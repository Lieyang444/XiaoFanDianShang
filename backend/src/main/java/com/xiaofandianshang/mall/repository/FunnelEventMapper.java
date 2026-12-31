package com.xiaofandianshang.mall.repository;

import com.xiaofandianshang.mall.entity.FunnelEvent;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface FunnelEventMapper {

    String COLUMNS = "id, event_id, user_id, event_type, order_no, product_id, payload, created_at";

    @Insert("INSERT INTO funnel_event (event_id, user_id, event_type, order_no, product_id, payload, created_at) " +
            "VALUES (#{eventId}, #{userId}, #{eventType}, #{orderNo}, #{productId}, #{payload}, #{createdAt})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(FunnelEvent event);

    @Select("SELECT " + COLUMNS + " FROM funnel_event WHERE event_id = #{eventId}")
    FunnelEvent findByEventId(@Param("eventId") String eventId);

    @Select("<script>" +
            "SELECT " + COLUMNS + " FROM funnel_event " +
            "<where>" +
            "<if test='userId != null'> AND user_id = #{userId} </if>" +
            "<if test='orderNo != null'> AND order_no = #{orderNo} </if>" +
            "<if test='eventType != null'> AND event_type = #{eventType} </if>" +
            "</where> " +
            "ORDER BY created_at ASC, id ASC LIMIT #{limit} OFFSET #{offset}" +
            "</script>")
    List<FunnelEvent> findAdmin(@Param("userId") Long userId,
                                @Param("orderNo") String orderNo,
                                @Param("eventType") String eventType,
                                @Param("offset") int offset,
                                @Param("limit") int limit);

    @Select("<script>" +
            "SELECT COUNT(*) FROM funnel_event " +
            "<where>" +
            "<if test='userId != null'> AND user_id = #{userId} </if>" +
            "<if test='orderNo != null'> AND order_no = #{orderNo} </if>" +
            "<if test='eventType != null'> AND event_type = #{eventType} </if>" +
            "</where>" +
            "</script>")
    long countAdmin(@Param("userId") Long userId,
                    @Param("orderNo") String orderNo,
                    @Param("eventType") String eventType);
}
