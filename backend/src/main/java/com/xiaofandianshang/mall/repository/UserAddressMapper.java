package com.xiaofandianshang.mall.repository;

import com.xiaofandianshang.mall.entity.UserAddress;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface UserAddressMapper {

    String COLUMNS = "id, user_id, receiver_name, phone, region, detail_address, is_default, created_at";

    @Select("SELECT " + COLUMNS + " FROM user_addresses WHERE user_id = #{userId} ORDER BY is_default DESC, id DESC")
    List<UserAddress> findByUserId(@Param("userId") Long userId);

    @Select("SELECT " + COLUMNS + " FROM user_addresses WHERE id = #{id} AND user_id = #{userId}")
    UserAddress findByIdAndUser(@Param("id") Long id, @Param("userId") Long userId);

    @Select("SELECT COUNT(*) FROM user_addresses WHERE user_id = #{userId}")
    long countByUser(@Param("userId") Long userId);

    @Select("SELECT " + COLUMNS + " FROM user_addresses WHERE user_id = #{userId} ORDER BY id DESC LIMIT 1")
    UserAddress findLatestByUser(@Param("userId") Long userId);

    @Insert("INSERT INTO user_addresses (user_id, receiver_name, phone, region, detail_address, is_default) " +
            "VALUES (#{userId}, #{receiverName}, #{phone}, #{region}, #{detailAddress}, #{isDefault})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(UserAddress address);

    @Update("UPDATE user_addresses SET receiver_name = #{receiverName}, phone = #{phone}, region = #{region}, " +
            "detail_address = #{detailAddress}, is_default = #{isDefault} WHERE id = #{id} AND user_id = #{userId}")
    int update(UserAddress address);

    @Update("UPDATE user_addresses SET is_default = 0 WHERE user_id = #{userId}")
    int clearDefault(@Param("userId") Long userId);

    @Update("UPDATE user_addresses SET is_default = 1 WHERE id = #{id} AND user_id = #{userId}")
    int markDefault(@Param("id") Long id, @Param("userId") Long userId);

    @Delete("DELETE FROM user_addresses WHERE id = #{id} AND user_id = #{userId}")
    int delete(@Param("id") Long id, @Param("userId") Long userId);
}
