package com.xiaofandianshang.mall.repository;

import com.xiaofandianshang.mall.entity.User;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface UserMapper {

    String COLUMNS = "id, username, password_hash, openid, nickname, email, avatar_url, phone, role, status, created_at";

    @Select("SELECT " + COLUMNS + " FROM users WHERE username = #{username}")
    User findByUsername(@Param("username") String username);

    @Select("SELECT " + COLUMNS + " FROM users WHERE openid = #{openid}")
    User findByOpenid(@Param("openid") String openid);

    @Select("SELECT " + COLUMNS + " FROM users WHERE id = #{id}")
    User findById(@Param("id") Long id);

    @Select("SELECT " + COLUMNS + " FROM users WHERE role = 'BUYER' AND phone = #{phone} ORDER BY id ASC")
    List<User> findBuyersByPhone(@Param("phone") String phone);

    @Select("SELECT " + COLUMNS + " FROM users ORDER BY id ASC")
    List<User> findAll();

    @Select("SELECT COUNT(*) FROM users")
    long count();

    @Insert("INSERT INTO users (username, password_hash, openid, nickname, email, avatar_url, phone, role, status, created_at) "
            + "VALUES (#{username}, #{passwordHash}, #{openid}, #{nickname}, #{email}, #{avatarUrl}, #{phone}, #{role}, #{status}, #{createdAt})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(User user);

    @Update("UPDATE users SET nickname = #{nickname} WHERE id = #{id}")
    int updateNickname(@Param("id") Long id, @Param("nickname") String nickname);

    @Update("UPDATE users SET avatar_url = #{avatarUrl} WHERE id = #{id}")
    int updateAvatar(@Param("id") Long id, @Param("avatarUrl") String avatarUrl);

    @Update("UPDATE users SET phone = #{phone} WHERE id = #{id}")
    int updatePhone(@Param("id") Long id, @Param("phone") String phone);

    @Update("UPDATE users SET role = #{role} WHERE id = #{id}")
    int updateRole(@Param("id") Long id, @Param("role") String role);

    @Update("UPDATE users SET status = #{status} WHERE id = #{id}")
    int updateStatus(@Param("id") Long id, @Param("status") String status);
}
