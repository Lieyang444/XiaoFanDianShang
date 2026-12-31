package com.xiaofandianshang.mall.repository;

import com.xiaofandianshang.mall.entity.StockLog;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface StockLogMapper {

    String COLUMNS = "l.id, l.product_id, l.before_stock, l.after_stock, l.delta, l.operator_id, l.reason, l.created_at, " +
            "u.nickname AS operator_name";

    @Insert("INSERT INTO stock_log (product_id, before_stock, after_stock, delta, operator_id, reason, created_at) " +
            "VALUES (#{productId}, #{beforeStock}, #{afterStock}, #{delta}, #{operatorId}, #{reason}, #{createdAt})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(StockLog stockLog);

    @Select("SELECT " + COLUMNS + " FROM stock_log l LEFT JOIN users u ON u.id = l.operator_id " +
            "WHERE l.product_id = #{productId} ORDER BY l.created_at DESC, l.id DESC")
    List<StockLog> findByProductId(@Param("productId") Long productId);
}
