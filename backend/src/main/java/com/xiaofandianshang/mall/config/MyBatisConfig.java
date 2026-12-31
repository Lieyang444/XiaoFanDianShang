package com.xiaofandianshang.mall.config;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;

@Configuration
@MapperScan("com.xiaofandianshang.mall.repository")
public class MyBatisConfig {
}
