-- Commerce V3 Phase 2: member tiers, points and store credit ledgers, birthday, referrals.
-- V1–V35 are immutable. Additive only: no existing row changes; customers start with no tier,
-- zero balances and no birthday. Points and store credit redeemed at checkout are recorded as
-- non-cash deductions in order_tender_line and included in the order's discount_twd (V35), so every
-- total (subtotal+shipping-discount) and its CHECK constraints stay valid without new columns.

ALTER TABLE customer
 ADD birthday DATE NULL,
 ADD birthday_set_at DATETIME(6) NULL,
 ADD referral_code VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NULL,
 ADD referred_by CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 ADD referred_at DATETIME(6) NULL,
 ADD CONSTRAINT uk_customer_referral_code UNIQUE (referral_code),
 ADD CONSTRAINT fk_customer_referred_by FOREIGN KEY (referred_by) REFERENCES customer(id),
 ADD CONSTRAINT ck_customer_referral CHECK((referred_by IS NULL AND referred_at IS NULL) OR (referred_by IS NOT NULL AND referred_at IS NOT NULL AND referred_by<>id));

-- Staff-defined tiers. rank_no orders tiers (higher is better). threshold_twd = net spend over the
-- last 365 days needed to reach the tier. point_rate_bp = points per 10,000 TWD paid (100 = 1%).
CREATE TABLE member_tier (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 code VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 name VARCHAR(40) NOT NULL,
 rank_no INT NOT NULL,
 threshold_twd BIGINT NOT NULL,
 point_rate_bp INT NOT NULL,
 birthday_points INT NOT NULL DEFAULT 0,
 benefits VARCHAR(500) NULL,
 enabled BOOLEAN NOT NULL DEFAULT TRUE,
 version INT NOT NULL DEFAULT 1,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 CONSTRAINT uk_member_tier_code UNIQUE (code),
 CONSTRAINT uk_member_tier_rank UNIQUE (rank_no),
 CONSTRAINT ck_member_tier CHECK(code REGEXP '^[A-Z][A-Z0-9_]{1,23}$' AND rank_no BETWEEN 0 AND 100 AND threshold_twd BETWEEN 0 AND 9999999999
  AND point_rate_bp BETWEEN 0 AND 2000 AND birthday_points BETWEEN 0 AND 100000 AND version>=1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Current tier per customer. valid_until: a downgrade is applied only after it passes.
CREATE TABLE customer_tier (
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 tier_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 spend_twd BIGINT NOT NULL DEFAULT 0,
 evaluated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 valid_until DATETIME(6) NULL,
 version INT NOT NULL DEFAULT 1,
 CONSTRAINT fk_customer_tier_customer FOREIGN KEY (customer_id) REFERENCES customer(id),
 CONSTRAINT fk_customer_tier_tier FOREIGN KEY (tier_id) REFERENCES member_tier(id),
 CONSTRAINT ck_customer_tier CHECK(spend_twd>=0 AND version>=1)
) ENGINE=InnoDB;

CREATE TABLE customer_tier_history (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 from_tier_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 to_tier_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 spend_twd BIGINT NOT NULL,
 reason VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 actor_id INT NULL,
 note VARCHAR(500) NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 CONSTRAINT fk_tier_history_customer FOREIGN KEY (customer_id) REFERENCES customer(id),
 CONSTRAINT fk_tier_history_actor FOREIGN KEY (actor_id) REFERENCES user(id),
 CONSTRAINT ck_tier_history CHECK(reason IN ('UPGRADE','DOWNGRADE','RENEW','ADJUST')),
 INDEX ix_tier_history_customer(customer_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Balances. Only changed together with a loyalty_entry row in the same transaction.
CREATE TABLE loyalty_account (
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 account VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 balance BIGINT NOT NULL DEFAULT 0,
 version INT NOT NULL DEFAULT 1,
 PRIMARY KEY (customer_id, account),
 CONSTRAINT fk_loyalty_account_customer FOREIGN KEY (customer_id) REFERENCES customer(id),
 CONSTRAINT ck_loyalty_account CHECK(account IN ('POINTS','CREDIT') AND balance>=0 AND version>=1)
) ENGINE=InnoDB;

-- Immutable ledger. Positive POINTS rows are buckets with remaining/expires_at, consumed FIFO by
-- expiry date. source_key makes system entries idempotent (one EARN per order, one BIRTHDAY per year).
CREATE TABLE loyalty_entry (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 account VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 kind VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 delta BIGINT NOT NULL,
 balance_after BIGINT NOT NULL,
 remaining BIGINT NULL,
 expires_at DATETIME(6) NULL,
 source_key VARCHAR(96) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 actor_id INT NULL,
 actor_username VARCHAR(64) NULL,
 note VARCHAR(500) NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 CONSTRAINT fk_loyalty_entry_customer FOREIGN KEY (customer_id) REFERENCES customer(id),
 CONSTRAINT fk_loyalty_entry_actor FOREIGN KEY (actor_id) REFERENCES user(id),
 CONSTRAINT uk_loyalty_entry_source UNIQUE (customer_id, account, source_key),
 CONSTRAINT ck_loyalty_entry CHECK(account IN ('POINTS','CREDIT') AND delta<>0 AND balance_after>=0
  AND kind IN ('EARN','REDEEM','RELEASE','RESTORE','CLAWBACK','EXPIRE','ADJUST','BIRTHDAY','REFERRAL','GRANT')
  AND (remaining IS NULL OR (remaining BETWEEN 0 AND delta AND delta>0))),
 INDEX ix_loyalty_entry_ledger(customer_id, account, created_at),
 INDEX ix_loyalty_entry_buckets(account, expires_at, remaining)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Points / store credit used to pay part of an order (non-cash; part of the order's discount_twd).
-- Staff adjustment commands: global request id (idempotent across customers) with the original content.
CREATE TABLE loyalty_command (
 request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 account VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 delta BIGINT NOT NULL,
 reason VARCHAR(500) NOT NULL,
 actor_id INT NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 CONSTRAINT fk_loyalty_command_customer FOREIGN KEY (customer_id) REFERENCES customer(id),
 CONSTRAINT fk_loyalty_command_actor FOREIGN KEY (actor_id) REFERENCES user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Outcome of clawing back points earned by a refunded order, including when nothing could be recovered.
CREATE TABLE loyalty_clawback (
 order_kind VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 order_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 requested BIGINT NOT NULL,
 recovered BIGINT NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 PRIMARY KEY (order_kind, order_id),
 CONSTRAINT fk_loyalty_clawback_customer FOREIGN KEY (customer_id) REFERENCES customer(id),
 CONSTRAINT ck_loyalty_clawback CHECK(requested>0 AND recovered BETWEEN 0 AND requested)
) ENGINE=InnoDB;

CREATE TABLE order_tender_line (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 checkout_group_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 order_kind VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 order_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 account VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 amount_twd BIGINT NOT NULL,
 reversed_at DATETIME(6) NULL,
 CONSTRAINT fk_tender_group FOREIGN KEY (checkout_group_id) REFERENCES checkout_group(id),
 CONSTRAINT ck_tender_line CHECK(order_kind IN ('STOCK','PREORDER') AND account IN ('POINTS','CREDIT') AND amount_twd>0),
 CONSTRAINT uk_tender_line UNIQUE (order_kind, order_id, account),
 INDEX ix_tender_group(checkout_group_id)
) ENGINE=InnoDB;

ALTER TABLE checkout_group ADD points_twd BIGINT NOT NULL DEFAULT 0, ADD credit_twd BIGINT NOT NULL DEFAULT 0;

INSERT INTO permissions_backend(id,name,description,parent_id,level,url,method,admin_router,code) VALUES
 (295,'會員列表','會員等級、點數、購物金與消費',NULL,1,'/api/admin/members','GET','/admin/members','members.list'),
 (296,'會員詳情','會員等級歷程與點數／購物金明細',NULL,1,'/api/admin/members/*','GET','/admin/members','members.detail'),
 (297,'調整點數與購物金','人工增減點數或購物金（需原因）',NULL,1,'/api/admin/members/*/adjustments','POST','/admin/members','members.adjust'),
 (298,'會員等級設定','檢視會員等級',NULL,1,'/api/admin/member-tiers','GET','/admin/members','tiers.list'),
 (299,'編輯會員等級','新增或修改會員等級',NULL,1,'/api/admin/member-tiers','POST','/admin/members','tiers.create'),
 (300,'修改會員等級','修改會員等級',NULL,1,'/api/admin/member-tiers/*','PUT','/admin/members','tiers.update'),
 (301,'會員分群統計','依等級與消費的會員統計',NULL,1,'/api/admin/member-segments','GET','/admin/members','members.segments'),
 (302,'設定會員生日','員工更正會員生日',NULL,1,'/api/admin/members/*/birthday','PUT','/admin/members','members.birthday');
INSERT INTO role_permission VALUES(1,295),(1,296),(1,297),(1,298),(1,299),(1,300),(1,301),(1,302),(2,295),(2,296),(2,298),(2,301);
