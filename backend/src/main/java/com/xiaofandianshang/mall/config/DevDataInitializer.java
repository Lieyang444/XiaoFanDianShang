package com.xiaofandianshang.mall.config;

import com.xiaofandianshang.mall.entity.Category;
import com.xiaofandianshang.mall.entity.Product;
import com.xiaofandianshang.mall.entity.User;
import com.xiaofandianshang.mall.repository.CategoryMapper;
import com.xiaofandianshang.mall.repository.ProductMapper;
import com.xiaofandianshang.mall.repository.UserMapper;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * 开发环境（dev profile）种子数据：首次启动（categories 为空）时写入运营账号、分类与单规格商品（价格以分存储）。
 * 运营账号：admin/admin123（ADMIN）；买家通过微信登录（dev mock）自动创建。
 */
@Component
@Profile("dev")
@RequiredArgsConstructor
public class DevDataInitializer implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DevDataInitializer.class);

    private final CategoryMapper categoryMapper;
    private final UserMapper userMapper;
    private final ProductMapper productMapper;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;

    @Override
    @Transactional
    public void run(String... args) {
        if (categoryMapper.count() > 0) {
            return;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        Map<String, Long> categoryIds = new HashMap<>();
        seedCategory(categoryIds, "数码家电", 1, now);
        seedCategory(categoryIds, "服饰鞋包", 2, now);
        seedCategory(categoryIds, "美妆个护", 3, now);
        seedCategory(categoryIds, "家居生活", 4, now);
        seedCategory(categoryIds, "食品生鲜", 5, now);
        seedCategory(categoryIds, "运动户外", 6, now);
        seedCategory(categoryIds, "母婴玩具", 7, now);
        seedCategory(categoryIds, "图书文娱", 8, now);

        User admin = User.builder()
                .username("admin")
                .passwordHash(passwordEncoder.encode("admin123"))
                .nickname("平台运营")
                .role("ADMIN")
                .status("active")
                .createdAt(now)
                .build();
        userMapper.insert(admin);

        Long adminId = admin.getId();
        seedProduct(categoryIds.get("数码家电"), adminId, "樊城机械键盘 87 键热插拔", "87 键热插拔，办公游戏兼顾", "87 键热插拔机械键盘，办公与游戏兼顾，支持三大厂轴体", 29900L, 120, 328, "keyboard", now);
        seedProduct(categoryIds.get("数码家电"), adminId, "无线静音鼠标", "轻量化人体工学设计", "轻量化人体工学无线鼠标，支持多设备切换，办公静音", 8900L, 200, 526, "mouse", now);
        seedProduct(categoryIds.get("数码家电"), adminId, "27 英寸 2K 显示器", "2K IPS 低蓝光护眼", "2K 分辨率 IPS 显示器，支持 75Hz 刷新率，低蓝光护眼", 109900L, 30, 86, "monitor", now);
        seedProduct(categoryIds.get("数码家电"), adminId, "USB-C 多功能扩展坞", "铝合金机身 多口扩展", "含 HDMI、USB 3.0 与 PD 充电接口，铝合金机身", 19900L, 80, 173, "dock", now);
        seedProduct(categoryIds.get("数码家电"), adminId, "蓝牙降噪头戴耳机", "主动降噪 40 小时续航", "主动降噪，40 小时长续航，轻盈佩戴不压耳", 39900L, 60, 245, "headphone", now);
        seedProduct(categoryIds.get("数码家电"), adminId, "智能手表运动款", "心率血氧 5ATM 防水", "心率血氧监测，多种运动模式，5ATM 防水", 59900L, 45, 132, "watch", now);

        seedProduct(categoryIds.get("服饰鞋包"), adminId, "纯棉宽松圆领 T 恤", "新疆长绒棉 柔软透气", "新疆长绒棉，柔软透气不易变形，多色可选", 7900L, 300, 812, "tshirt", now);
        seedProduct(categoryIds.get("服饰鞋包"), adminId, "情侣休闲运动鞋", "轻弹缓震 透气飞织", "轻弹缓震鞋底，透气飞织鞋面，日常百搭", 23900L, 150, 467, "shoes", now);
        seedProduct(categoryIds.get("服饰鞋包"), adminId, "简约双肩通勤背包", "防泼水 15.6 英寸电脑仓", "大容量防泼水面料，独立 15.6 英寸电脑仓", 15900L, 120, 298, "backpack", now);
        seedProduct(categoryIds.get("服饰鞋包"), adminId, "轻薄防晒衣", "UPF50+ 可收纳", "UPF50+ 防晒指数，轻薄透气，可收纳便携", 12900L, 180, 355, "jacket", now);

        seedProduct(categoryIds.get("美妆个护"), adminId, "保湿修护面霜", "神经酰胺深层滋润", "神经酰胺配方，深层滋润，改善干燥紧绷", 13900L, 220, 610, "cream", now);
        seedProduct(categoryIds.get("美妆个护"), adminId, "氨基酸温和洁面乳", "弱酸性温和清洁", "弱酸性氨基酸配方，温和清洁不紧绷", 6900L, 260, 725, "cleanser", now);
        seedProduct(categoryIds.get("家居生活"), adminId, "北欧风陶瓷马克杯", "380ml 高温釉面", "高温釉面，容量 380ml，办公居家两相宜", 3900L, 400, 930, "mug", now);
        seedProduct(categoryIds.get("家居生活"), adminId, "可折叠收纳箱", "加厚环保 PP 材质", "加厚环保 PP 材质，折叠省空间，承重 30kg", 5900L, 300, 421, "box", now);
        seedProduct(categoryIds.get("食品生鲜"), adminId, "云南小粒咖啡豆 500g", "中度烘焙 坚果焦糖风味", "中度烘焙，坚果与焦糖风味，新鲜烘焙直发", 8800L, 160, 388, "coffee", now);
        seedProduct(categoryIds.get("食品生鲜"), adminId, "每日坚果混合装 30 包", "六种坚果 独立锁鲜", "六种坚果果干科学配比，独立小包装锁鲜", 9900L, 200, 544, "nuts", now);
        seedProduct(categoryIds.get("运动户外"), adminId, "加厚防滑瑜伽垫", "8mm TPE 双面防滑", "8mm 加厚 TPE 材质，双面防滑，回弹舒适", 10900L, 140, 267, "yoga", now);
        seedProduct(categoryIds.get("运动户外"), adminId, "户外便携保温杯", "316 内胆 24 小时保温", "316 不锈钢内胆，24 小时保温，便携提手", 7900L, 200, 512, "cup", now);
        seedProduct(categoryIds.get("母婴玩具"), adminId, "儿童益智积木套装", "200 粒大颗粒 环保 ABS", "环保 ABS 材质，200 粒大颗粒，锻炼动手能力", 14900L, 90, 156, "blocks", now);
        seedProduct(categoryIds.get("图书文娱"), adminId, "精装版现代文学套装", "四册精装典藏", "精选现当代文学作品四册，精装典藏", 16800L, 70, 98, "books", now);

        log.info("开发环境种子数据初始化完成：8 个分类、20 件商品，运营账号 admin/admin123");
    }

    private void seedCategory(Map<String, Long> categoryIds, String name, int sort, LocalDateTime now) {
        Category category = Category.builder().name(name).sort(sort).createdAt(now).build();
        categoryMapper.insert(category);
        categoryIds.put(name, category.getId());
    }

    private void seedProduct(Long categoryId, Long createdBy, String title, String subtitle, String description,
                             long priceCents, int stock, int sales, String imageSeed, LocalDateTime now) {
        Product product = Product.builder()
                .categoryId(categoryId)
                .title(title)
                .subtitle(subtitle)
                .description(description)
                .coverUrl("https://picsum.photos/seed/" + imageSeed + "/600/600")
                .detailImagesJson("[\"https://picsum.photos/seed/" + imageSeed + "-detail-1/800/800\",\"https://picsum.photos/seed/" + imageSeed + "-detail-2/800/800\"]")
                .priceCents(priceCents)
                .stock(stock)
                .stockAlert(5)
                .sortWeight(0)
                .sales(sales)
                .status("on")
                .createdBy(createdBy)
                .createdAt(now)
                .updatedAt(now)
                .build();
        productMapper.insert(product);
    }
}
