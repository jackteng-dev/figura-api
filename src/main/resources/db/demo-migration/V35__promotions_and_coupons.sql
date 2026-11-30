-- Commerce V3 Phase 1: promotions, coupon codes, member coupons, redemptions and per-line discount
-- allocation. V1–V34 are immutable. Additive only: existing orders get discount_twd=0, so every
-- total computed by older code (subtotal+shipping) stays identical for rows it can create.

CREATE TABLE promotion (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 name VARCHAR(80) NOT NULL,
 description VARCHAR(500) NULL,
 kind VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 trigger_mode VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 audience VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'ALL',
 scope VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'ALL',
 rules JSON NOT NULL,
 targets JSON NOT NULL,
 min_subtotal_twd INT NOT NULL DEFAULT 0,
 max_discount_twd INT NULL,
 stackable BOOLEAN NOT NULL DEFAULT FALSE,
 priority INT NOT NULL DEFAULT 100,
 starts_at DATETIME(6) NOT NULL,
 ends_at DATETIME(6) NOT NULL,
 coupon_valid_days INT NULL,
 total_limit INT NULL,
 per_customer_limit INT NULL,
 issue_limit INT NULL,
 issued_count INT NOT NULL DEFAULT 0,
 budget_twd BIGINT NULL,
 used_count INT NOT NULL DEFAULT 0,
 used_twd BIGINT NOT NULL DEFAULT 0,
 status VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'DRAFT',
 version INT NOT NULL DEFAULT 1,
 created_by INT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 CONSTRAINT ck_promotion_kind CHECK(kind IN ('AMOUNT_OFF','PERCENT_OFF','TIERED','FREE_SHIPPING','MULTI_BUY','BUY_X_GET_Y','BUNDLE','SALE_PRICE')),
 CONSTRAINT ck_promotion_trigger CHECK(trigger_mode IN ('AUTO','CODE','CLAIM')),
 CONSTRAINT ck_promotion_audience CHECK(audience IN ('ALL','NEW_MEMBER','BIRTHDAY','TIER')),
 CONSTRAINT ck_promotion_scope CHECK(scope IN ('ALL','STOCK','PREORDER')),
 CONSTRAINT ck_promotion_status CHECK(status IN ('DRAFT','ACTIVE','PAUSED','ENDED')),
 CONSTRAINT ck_promotion_numbers CHECK(version>=1 AND min_subtotal_twd BETWEEN 0 AND 99999999 AND (max_discount_twd IS NULL OR max_discount_twd BETWEEN 1 AND 99999999)
  AND priority BETWEEN 0 AND 10000 AND ends_at>starts_at AND (coupon_valid_days IS NULL OR coupon_valid_days BETWEEN 1 AND 365)
  AND (total_limit IS NULL OR total_limit>=1) AND (per_customer_limit IS NULL OR per_customer_limit>=1) AND (issue_limit IS NULL OR issue_limit>=1)
  AND issued_count>=0 AND (budget_twd IS NULL OR budget_twd>=1) AND used_count>=0 AND used_twd>=0),
 CONSTRAINT fk_promotion_creator FOREIGN KEY(created_by) REFERENCES user(id),
 INDEX ix_promotion_active(status,trigger_mode,starts_at,ends_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Codes are stored upper-case ASCII; one promotion may have several codes.
CREATE TABLE promotion_code (
 code VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 promotion_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 CONSTRAINT fk_promotion_code_promotion FOREIGN KEY(promotion_id) REFERENCES promotion(id),
 CONSTRAINT ck_promotion_code CHECK(code REGEXP '^[A-Z0-9][A-Z0-9_-]{2,31}$'),
 INDEX ix_promotion_code_promotion(promotion_id)
) ENGINE=InnoDB;

-- A coupon held by one member (claimed by the member or granted by staff / a member event).
CREATE TABLE customer_coupon (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 promotion_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 source VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 source_ref VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 status VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'AVAILABLE',
 expires_at DATETIME(6) NOT NULL,
 claimed_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 used_at DATETIME(6) NULL,
 version INT NOT NULL DEFAULT 1,
 CONSTRAINT fk_customer_coupon_promotion FOREIGN KEY(promotion_id) REFERENCES promotion(id),
 CONSTRAINT fk_customer_coupon_customer FOREIGN KEY(customer_id) REFERENCES customer(id),
 CONSTRAINT ck_customer_coupon CHECK(source IN ('CLAIM','GRANT','NEW_MEMBER','BIRTHDAY','TIER','REFERRAL') AND status IN ('AVAILABLE','RESERVED','USED','REVOKED')
  AND ((status='USED' AND used_at IS NOT NULL) OR (status<>'USED' AND used_at IS NULL)) AND version>=1),
 UNIQUE KEY uk_customer_coupon_source(promotion_id,customer_id,source,source_ref),
 INDEX ix_customer_coupon_owner(customer_id,status,expires_at)
) ENGINE=InnoDB;

-- One applied promotion in one checkout. RESERVED at order placement, CONSUMED at the first settled
-- payment of any order in the group, RELEASED when every order of the group closed unpaid.
-- reversed_twd records discount that no longer applies: an order of the group was refunded or closed
-- unpaid while another order kept the redemption (budget returns; the coupon is not re-issued).
CREATE TABLE promotion_redemption (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 promotion_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 checkout_group_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 coupon_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 code VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL,
 goods_discount_twd BIGINT NOT NULL,
 shipping_discount_twd BIGINT NOT NULL,
 reversed_twd BIGINT NOT NULL DEFAULT 0,
 snapshot JSON NOT NULL,
 status VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'RESERVED',
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 CONSTRAINT fk_redemption_promotion FOREIGN KEY(promotion_id) REFERENCES promotion(id),
 CONSTRAINT fk_redemption_customer FOREIGN KEY(customer_id) REFERENCES customer(id),
 CONSTRAINT fk_redemption_group FOREIGN KEY(checkout_group_id) REFERENCES checkout_group(id),
 CONSTRAINT fk_redemption_coupon FOREIGN KEY(coupon_id) REFERENCES customer_coupon(id),
 CONSTRAINT ck_redemption CHECK(status IN ('RESERVED','CONSUMED','RELEASED') AND goods_discount_twd>=0 AND shipping_discount_twd>=0
  AND goods_discount_twd+shipping_discount_twd>0 AND reversed_twd BETWEEN 0 AND goods_discount_twd+shipping_discount_twd),
 UNIQUE KEY uk_redemption_group(checkout_group_id,promotion_id),
 INDEX ix_redemption_customer(customer_id,promotion_id,status),
 INDEX ix_redemption_promotion(promotion_id,status)
) ENGINE=InnoDB;

-- Discount allocated to each order line (GOODS, by SKU) or to the order's shipping fee (SHIPPING).
-- Sum per order equals the order's discount_twd. Basis for refunds and line-level net amounts.
CREATE TABLE order_discount_line (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 redemption_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 order_kind VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 order_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 line_type VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 sku_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 amount_twd BIGINT NOT NULL,
 reversed_at DATETIME(6) NULL,
 CONSTRAINT fk_discount_line_redemption FOREIGN KEY(redemption_id) REFERENCES promotion_redemption(id),
 CONSTRAINT ck_discount_line CHECK(order_kind IN ('STOCK','PREORDER') AND amount_twd>0
  AND ((line_type='GOODS' AND sku_id IS NOT NULL) OR (line_type='SHIPPING' AND sku_id IS NULL))),
 INDEX ix_discount_line_order(order_kind,order_id),
 INDEX ix_discount_line_redemption(redemption_id)
) ENGINE=InnoDB;

-- Staff commands on promotions (create, update, status, codes, grants). Global request ids make
-- unknown-ACK retries idempotent; snapshot keeps the definition after the change.
CREATE TABLE promotion_audit (
 request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 promotion_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 actor_id INT NOT NULL,
 actor_username VARCHAR(64) NOT NULL,
 action VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 before_version INT NULL,
 after_version INT NOT NULL,
 note VARCHAR(500) NULL,
 snapshot JSON NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 CONSTRAINT fk_promotion_audit_promotion FOREIGN KEY(promotion_id) REFERENCES promotion(id),
 CONSTRAINT fk_promotion_audit_actor FOREIGN KEY(actor_id) REFERENCES user(id),
 INDEX ix_promotion_audit_promotion(promotion_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

ALTER TABLE checkout_group ADD discount_twd BIGINT NOT NULL DEFAULT 0;

-- Totals are subtotal+shipping-discount. Each order keeps at least 1 TWD payable.
ALTER TABLE customer_order
 ADD discount_twd BIGINT NOT NULL DEFAULT 0,
 ADD CONSTRAINT ck_order_discount CHECK(discount_twd=0 OR discount_twd BETWEEN 1 AND subtotal_twd+shipping_twd-1);

-- Deposit orders: the discount comes off the balance only, so deposit+balance=subtotal+shipping-discount.
-- Old code always writes discount_twd=0, for which the new rule equals the V22 rule.
ALTER TABLE preorder_order DROP CHECK ck_preorder_order_terms;
ALTER TABLE preorder_order
 ADD discount_twd BIGINT NOT NULL DEFAULT 0,
 ADD CONSTRAINT ck_preorder_order_discount CHECK(discount_twd=0 OR discount_twd BETWEEN 1 AND subtotal_twd+shipping_twd-1),
 ADD CONSTRAINT ck_preorder_order_terms_v35 CHECK(
  (payment_mode='FULL' AND deposit_twd=0 AND balance_twd=0 AND balance_status='NONE' AND balance_due_at IS NULL AND balance_paid_at IS NULL) OR
  (payment_mode='DEPOSIT' AND deposit_twd>0 AND balance_twd>0 AND deposit_twd+balance_twd=subtotal_twd+shipping_twd-discount_twd AND (
   (balance_status='NOT_DUE' AND balance_due_at IS NULL AND balance_paid_at IS NULL) OR
   (balance_status='DUE' AND balance_due_at IS NOT NULL AND balance_paid_at IS NULL AND status IN ('PAID','REFUNDED')) OR
   (balance_status='PAID' AND balance_due_at IS NOT NULL AND balance_paid_at IS NOT NULL AND status IN ('PAID','REFUNDED')))));

-- Staff permissions. Administrators (role 1) get everything; staff (role 2) read and preview.
INSERT INTO permissions_backend(id,name,description,parent_id,level,url,method,admin_router,code) VALUES
 (286,'促銷活動列表','促銷活動與優惠券狀態、使用統計',NULL,1,'/api/admin/promotions','GET','/admin/promotions','promotions.list'),
 (287,'促銷活動詳情','活動條件、優惠碼、使用紀錄與稽核',NULL,1,'/api/admin/promotions/*','GET','/admin/promotions','promotions.detail'),
 (288,'建立促銷活動','建立草稿活動',NULL,1,'/api/admin/promotions','POST','/admin/promotions','promotions.create'),
 (289,'編輯促銷活動','修改草稿或已排程活動',NULL,1,'/api/admin/promotions/*','PUT','/admin/promotions','promotions.update'),
 (290,'促銷活動狀態','啟用、暫停、結束活動',NULL,1,'/api/admin/promotions/*/status','POST','/admin/promotions','promotions.status'),
 (291,'新增優惠碼','為活動新增優惠碼',NULL,1,'/api/admin/promotions/*/codes','POST','/admin/promotions','promotions.codes'),
 (292,'優惠試算','以指定商品試算優惠',NULL,1,'/api/admin/promotions/preview','POST','/admin/promotions','promotions.preview'),
 (293,'發放會員優惠券','發放優惠券給指定會員',NULL,1,'/api/admin/promotions/*/grants','POST','/admin/promotions','promotions.grant'),
 (294,'訂單折扣明細','訂單套用的優惠與分攤',NULL,1,'/api/admin/promotions/order-discounts/*/*','GET','/admin/promotions','promotions.order-discounts');
INSERT INTO role_permission VALUES(1,286),(1,287),(1,288),(1,289),(1,290),(1,291),(1,292),(1,293),(1,294),(2,286),(2,287),(2,292),(2,294);
