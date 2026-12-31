-- 小樊电商平台表结构（微信小程序买家 + Web 运营后台，MySQL 8，utf8mb4）
-- 金额统一为整数分（BIGINT）；时间由服务端按 UTC+8 写入 DATETIME(3)。
CREATE TABLE IF NOT EXISTS users (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    username VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    password_hash VARCHAR(255) NULL,
    openid VARCHAR(64) NULL,
    nickname VARCHAR(64) NOT NULL,
    email VARCHAR(254) NULL,
    avatar_url VARCHAR(512) NULL,
    phone VARCHAR(20) NULL,
    role VARCHAR(32) NOT NULL DEFAULT 'BUYER' COMMENT 'BUYER=买家 ADMIN=运营',
    status VARCHAR(32) NOT NULL DEFAULT 'active' COMMENT 'active/locked/deleted',
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_users_username (username),
    UNIQUE KEY uk_users_openid (openid),
    CONSTRAINT chk_users_status CHECK (status IN ('active', 'locked', 'deleted')),
    CONSTRAINT chk_users_role CHECK (role IN ('BUYER', 'ADMIN'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS categories (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    name VARCHAR(64) NOT NULL,
    sort INT NOT NULL DEFAULT 0,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_categories_name (name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS products (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    category_id BIGINT NULL,
    title VARCHAR(128) NOT NULL,
    subtitle VARCHAR(255) NOT NULL DEFAULT '',
    description VARCHAR(1000) NOT NULL DEFAULT '',
    cover_url VARCHAR(512) NOT NULL,
    detail_images JSON NULL,
    price_cents BIGINT NOT NULL,
    stock INT NOT NULL DEFAULT 0,
    stock_alert INT NOT NULL DEFAULT 5,
    sales INT NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'on' COMMENT 'draft/on/off',
    sort_weight INT NOT NULL DEFAULT 0,
    created_by BIGINT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    KEY idx_products_status_created (status, created_at),
    KEY idx_products_category (category_id),
    CONSTRAINT chk_products_price_cents CHECK (price_cents > 0),
    CONSTRAINT chk_products_stock CHECK (stock >= 0),
    CONSTRAINT chk_products_stock_alert CHECK (stock_alert >= 0),
    CONSTRAINT chk_products_status CHECK (status IN ('draft', 'on', 'off')),
    CONSTRAINT fk_products_category FOREIGN KEY (category_id) REFERENCES categories (id) ON DELETE SET NULL,
    CONSTRAINT fk_products_created_by FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS stock_log (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    product_id BIGINT NOT NULL,
    before_stock INT NOT NULL,
    after_stock INT NOT NULL,
    delta INT NOT NULL,
    operator_id BIGINT NULL,
    reason VARCHAR(255) NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    KEY idx_stock_log_product_created (product_id, created_at),
    CONSTRAINT chk_stock_log_before CHECK (before_stock >= 0),
    CONSTRAINT chk_stock_log_after CHECK (after_stock >= 0),
    CONSTRAINT chk_stock_log_delta CHECK (after_stock - before_stock = delta),
    CONSTRAINT fk_stock_log_product FOREIGN KEY (product_id) REFERENCES products (id),
    CONSTRAINT fk_stock_log_operator FOREIGN KEY (operator_id) REFERENCES users (id) ON DELETE SET NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS user_addresses (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    receiver_name VARCHAR(64) NOT NULL,
    phone VARCHAR(32) NOT NULL,
    region VARCHAR(128) NOT NULL COMMENT '省 / 市 / 区',
    detail_address VARCHAR(255) NOT NULL,
    is_default TINYINT NOT NULL DEFAULT 0,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    KEY idx_addresses_user (user_id),
    CONSTRAINT fk_addresses_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS orders (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    order_no VARCHAR(64) NOT NULL,
    user_id BIGINT NOT NULL,
    total_amount_cents BIGINT NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING_PAY'
        COMMENT 'PENDING_PAY/PAID/SHIPPED/COMPLETED/CANCELLED/REFUNDING/REFUNDED',
    receiver_address VARCHAR(512) NOT NULL,
    receiver_name VARCHAR(64) NOT NULL DEFAULT '',
    receiver_phone VARCHAR(32) NOT NULL DEFAULT '',
    remark VARCHAR(255) NULL,
    payment_method VARCHAR(32) NULL,
    expires_at DATETIME(3) NOT NULL,
    shipping_company VARCHAR(64) NULL,
    shipping_no VARCHAR(64) NULL,
    abnormal_flag TINYINT NOT NULL DEFAULT 0,
    abnormal_reason VARCHAR(255) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    paid_at DATETIME(3) NULL,
    shipped_at DATETIME(3) NULL,
    completed_at DATETIME(3) NULL,
    cancelled_at DATETIME(3) NULL,
    refunded_at DATETIME(3) NULL,
    UNIQUE KEY uk_orders_order_no (order_no),
    KEY idx_orders_user_created (user_id, created_at),
    KEY idx_orders_status (status),
    KEY idx_orders_status_created (status, created_at),
    KEY idx_orders_paid_at (paid_at),
    KEY idx_orders_status_expires (status, expires_at),
    CONSTRAINT chk_orders_amount_cents CHECK (total_amount_cents >= 0),
    CONSTRAINT chk_orders_abnormal_flag CHECK (abnormal_flag IN (0, 1)),
    CONSTRAINT chk_orders_status CHECK (status IN ('PENDING_PAY', 'PAID', 'SHIPPED', 'COMPLETED', 'CANCELLED', 'REFUNDING', 'REFUNDED')),
    CONSTRAINT fk_orders_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS order_items (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    order_id BIGINT NOT NULL,
    product_id BIGINT NOT NULL,
    product_title VARCHAR(128) NOT NULL,
    image_url VARCHAR(512) NULL,
    unit_price_cents BIGINT NOT NULL,
    qty INT NOT NULL,
    subtotal_cents BIGINT NOT NULL,
    KEY idx_order_items_order (order_id),
    KEY idx_order_items_product (product_id),
    CONSTRAINT chk_order_items_unit_price_cents CHECK (unit_price_cents >= 0),
    CONSTRAINT chk_order_items_qty CHECK (qty > 0),
    CONSTRAINT chk_order_items_subtotal_cents CHECK (subtotal_cents >= 0),
    CONSTRAINT fk_order_items_order FOREIGN KEY (order_id) REFERENCES orders (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS payment (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    order_id BIGINT NOT NULL,
    order_no VARCHAR(64) NOT NULL,
    transaction_id VARCHAR(64) NOT NULL,
    amount_cents BIGINT NOT NULL,
    pay_channel VARCHAR(32) NOT NULL DEFAULT 'WECHAT',
    status VARCHAR(16) NOT NULL DEFAULT 'SUCCESS' COMMENT 'SUCCESS/EXCEPTION/REFUNDED',
    paid_at DATETIME(3) NOT NULL,
    raw_callback JSON NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_payment_order_no (order_no),
    UNIQUE KEY uk_payment_transaction_id (transaction_id),
    KEY idx_payment_order (order_id),
    KEY idx_payment_paid (paid_at),
    CONSTRAINT chk_payment_amount_cents CHECK (amount_cents > 0),
    CONSTRAINT chk_payment_channel CHECK (pay_channel IN ('WECHAT')),
    CONSTRAINT chk_payment_status CHECK (status IN ('SUCCESS', 'EXCEPTION', 'REFUNDED')),
    CONSTRAINT fk_payment_order FOREIGN KEY (order_id) REFERENCES orders (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS reviews (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    order_id BIGINT NOT NULL,
    order_item_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    product_id BIGINT NOT NULL,
    rating TINYINT NOT NULL DEFAULT 5,
    content VARCHAR(1000) NOT NULL DEFAULT '',
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_reviews_order_item (order_item_id),
    KEY idx_reviews_product (product_id, created_at),
    KEY idx_reviews_user (user_id),
    CONSTRAINT fk_reviews_order FOREIGN KEY (order_id) REFERENCES orders (id) ON DELETE CASCADE,
    CONSTRAINT fk_reviews_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS review_images (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    review_id BIGINT NOT NULL,
    url VARCHAR(512) NOT NULL,
    sort_order INT NOT NULL DEFAULT 0,
    KEY idx_review_images_review (review_id),
    CONSTRAINT fk_review_images_review FOREIGN KEY (review_id) REFERENCES reviews (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS refunds (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    refund_no VARCHAR(64) NOT NULL,
    order_id BIGINT NOT NULL,
    order_no VARCHAR(64) NOT NULL,
    user_id BIGINT NOT NULL,
    amount_cents BIGINT NOT NULL,
    reason VARCHAR(255) NOT NULL,
    description VARCHAR(1000) NOT NULL DEFAULT '',
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING'
        COMMENT 'PENDING/REFUNDING/REFUNDED/REJECTED/FAILED',
    reply VARCHAR(500) NULL,
    reject_reason VARCHAR(500) NULL,
    operator_id BIGINT NULL,
    reviewed_at DATETIME(3) NULL,
    wx_refund_id VARCHAR(64) NULL,
    fail_reason VARCHAR(255) NULL,
    fail_code VARCHAR(64) NULL,
    retry_count INT NOT NULL DEFAULT 0,
    pre_refund_order_status VARCHAR(16) NULL,
    refunded_at DATETIME(3) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    active_order_id BIGINT GENERATED ALWAYS AS (
        CASE WHEN status IN ('PENDING', 'REFUNDING', 'FAILED') THEN order_id ELSE NULL END
    ) STORED,
    UNIQUE KEY uk_refunds_refund_no (refund_no),
    UNIQUE KEY uk_refunds_active_order (active_order_id),
    KEY idx_refunds_order (order_id),
    KEY idx_refunds_order_no (order_no),
    KEY idx_refunds_user (user_id),
    KEY idx_refunds_status (status),
    KEY idx_refunds_refunded_at (refunded_at),
    CONSTRAINT chk_refunds_amount_cents CHECK (amount_cents >= 0),
    CONSTRAINT chk_refunds_status CHECK (status IN ('PENDING', 'REFUNDING', 'REFUNDED', 'REJECTED', 'FAILED')),
    CONSTRAINT chk_refunds_pre_status CHECK (pre_refund_order_status IS NULL OR pre_refund_order_status IN ('PAID', 'SHIPPED')),
    CONSTRAINT fk_refunds_order FOREIGN KEY (order_id) REFERENCES orders (id) ON DELETE RESTRICT,
    CONSTRAINT fk_refunds_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_refunds_operator FOREIGN KEY (operator_id) REFERENCES users (id) ON DELETE SET NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS funnel_event (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    event_id VARCHAR(64) NOT NULL,
    user_id BIGINT NOT NULL,
    event_type VARCHAR(32) NOT NULL
        COMMENT 'PRODUCT_EXPOSURE/PRODUCT_VIEW/ORDER_CREATED/PAY_SUCCESS/ORDER_SHIPPED/REPURCHASE',
    order_no VARCHAR(64) NULL,
    product_id BIGINT NULL,
    payload JSON NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_funnel_event_event_id (event_id),
    KEY idx_funnel_user_created (user_id, created_at),
    KEY idx_funnel_order (order_no),
    KEY idx_funnel_type_created (event_type, created_at),
    KEY idx_funnel_product_created (product_id, created_at),
    CONSTRAINT chk_funnel_event_type CHECK (event_type IN ('PRODUCT_EXPOSURE', 'PRODUCT_VIEW', 'ORDER_CREATED', 'PAY_SUCCESS', 'ORDER_SHIPPED', 'REPURCHASE'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS recon_diff (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    biz_date DATE NOT NULL,
    transaction_id VARCHAR(64) NOT NULL,
    order_no VARCHAR(64) NULL,
    diff_type VARCHAR(24) NOT NULL COMMENT 'LOCAL_ONLY/WX_ONLY/AMOUNT_MISMATCH',
    local_amount_cents BIGINT NULL,
    wx_amount_cents BIGINT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN/RESOLVED',
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_recon_diff (biz_date, transaction_id, diff_type),
    KEY idx_recon_biz_status (biz_date, status),
    KEY idx_recon_order (order_no),
    KEY idx_recon_tx (transaction_id),
    CONSTRAINT chk_recon_diff_type CHECK (diff_type IN ('LOCAL_ONLY', 'WX_ONLY', 'AMOUNT_MISMATCH')),
    CONSTRAINT chk_recon_diff_status CHECK (status IN ('OPEN', 'RESOLVED')),
    CONSTRAINT chk_recon_local_amount CHECK (local_amount_cents IS NULL OR local_amount_cents >= 0),
    CONSTRAINT chk_recon_wx_amount CHECK (wx_amount_cents IS NULL OR wx_amount_cents >= 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS audit_log (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    operator_id BIGINT NOT NULL,
    action VARCHAR(64) NOT NULL
        COMMENT 'PRODUCT_PRICE_CHANGE/PRODUCT_STATUS_CHANGE/STOCK_ADJUST/ORDER_SHIP/REFUND_APPROVE/REFUND_REJECT',
    target_type VARCHAR(32) NOT NULL COMMENT 'PRODUCT/ORDER/REFUND',
    target_id BIGINT NOT NULL,
    before_value JSON NULL,
    after_value JSON NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    KEY idx_audit_created (created_at),
    KEY idx_audit_target (target_type, target_id),
    KEY idx_audit_operator (operator_id),
    KEY idx_audit_action (action),
    CONSTRAINT chk_audit_target_type CHECK (target_type IN ('PRODUCT', 'ORDER', 'REFUND')),
    CONSTRAINT chk_audit_action CHECK (action IN ('PRODUCT_PRICE_CHANGE', 'PRODUCT_STATUS_CHANGE', 'STOCK_ADJUST', 'ORDER_SHIP', 'REFUND_APPROVE', 'REFUND_REJECT')),
    CONSTRAINT fk_audit_operator FOREIGN KEY (operator_id) REFERENCES users (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS idempotency_records (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    actor_type VARCHAR(16) NOT NULL,
    actor_id BIGINT NOT NULL,
    method VARCHAR(8) NOT NULL,
    route_key VARCHAR(255) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    request_hash CHAR(64) NOT NULL,
    response_status INT NOT NULL DEFAULT 0,
    response_body MEDIUMTEXT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    expires_at DATETIME(3) NOT NULL,
    UNIQUE KEY uk_idempotency_scope (actor_type, actor_id, method, route_key, idempotency_key),
    KEY idx_idempotency_expires (expires_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS posts (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    author_id BIGINT NOT NULL,
    title VARCHAR(200) NOT NULL,
    content MEDIUMTEXT NOT NULL COMMENT 'Markdown 正文',
    cover_image VARCHAR(500) NULL,
    tags JSON NOT NULL COMMENT '标签字符串数组',
    status VARCHAR(16) NOT NULL DEFAULT 'draft' COMMENT 'draft/published',
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    KEY idx_posts_status_created (status, created_at),
    KEY idx_posts_author (author_id),
    CONSTRAINT chk_posts_status CHECK (status IN ('draft', 'published')),
    CONSTRAINT fk_posts_author FOREIGN KEY (author_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;
