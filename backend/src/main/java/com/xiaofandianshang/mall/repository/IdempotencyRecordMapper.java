package com.xiaofandianshang.mall.repository;

import com.xiaofandianshang.mall.entity.IdempotencyRecord;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface IdempotencyRecordMapper {

    String COLUMNS = "id, actor_type, actor_id, method, route_key, idempotency_key, request_hash, " +
            "response_status, response_body, created_at, expires_at";

    @Insert("INSERT INTO idempotency_records (actor_type, actor_id, method, route_key, idempotency_key, " +
            "request_hash, response_status, response_body, expires_at) VALUES (#{actorType}, #{actorId}, #{method}, " +
            "#{routeKey}, #{idempotencyKey}, #{requestHash}, #{responseStatus}, #{responseBody}, #{expiresAt})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(IdempotencyRecord record);

    @Select("SELECT " + COLUMNS + " FROM idempotency_records WHERE actor_type = #{actorType} AND actor_id = #{actorId} " +
            "AND method = #{method} AND route_key = #{routeKey} AND idempotency_key = #{idempotencyKey}")
    IdempotencyRecord findByScope(@Param("actorType") String actorType, @Param("actorId") Long actorId,
                                  @Param("method") String method, @Param("routeKey") String routeKey,
                                  @Param("idempotencyKey") String idempotencyKey);

    @Update("UPDATE idempotency_records SET response_status = #{responseStatus}, response_body = #{responseBody} " +
            "WHERE id = #{id}")
    int markCompleted(@Param("id") Long id, @Param("responseStatus") int responseStatus,
                      @Param("responseBody") String responseBody);

    @Delete("DELETE FROM idempotency_records WHERE id = #{id}")
    int deleteById(@Param("id") Long id);

    @Delete("DELETE FROM idempotency_records WHERE expires_at < NOW()")
    int deleteExpired();
}
