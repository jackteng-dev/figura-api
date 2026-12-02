-- Commerce V3 P11 Part A only. V1-V44 immutable; V46 reserved for privacy/risk.
-- Protected CD contract: controlled schema switch required before merge.
CREATE TABLE customer_mfa (
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 secret_enc TEXT NOT NULL, enabled BOOLEAN NOT NULL DEFAULT TRUE,
 generation CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 last_step BIGINT NOT NULL DEFAULT 0,
 confirmed_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(customer_id) REFERENCES customer(id), CHECK(last_step>=0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE customer_mfa_backup_code (
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 code_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 used_at DATETIME(6) NULL, PRIMARY KEY(customer_id,code_hash),
 FOREIGN KEY(customer_id) REFERENCES customer(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE customer_login_device (
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 realm VARCHAR(3) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 device_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 first_seen_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 last_seen_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 client_summary VARCHAR(60) NOT NULL, ip_masked VARCHAR(64) NOT NULL,
 PRIMARY KEY(customer_id,realm,device_id), FOREIGN KEY(customer_id) REFERENCES customer(id),
 CHECK(realm IN ('WEB','APP'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE customer_security_event (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 kind VARCHAR(32) NOT NULL, realm VARCHAR(3) NULL,
 client_summary VARCHAR(60) NOT NULL, ip_masked VARCHAR(64) NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(customer_id) REFERENCES customer(id),
 CHECK(kind IN ('LOGIN_NEW_DEVICE','LOGIN_LOCKED','MFA_ENABLED','MFA_DISABLED','MFA_BACKUP_REGENERATED','SESSION_REVOKED','PASSWORD_CHANGED','PRIVACY_EXPORT','DELETION_REQUESTED','DELETION_CANCELLED')),
 CHECK(realm IS NULL OR realm IN ('WEB','APP')),
 INDEX ix_customer_security_event(customer_id,created_at,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
-- No credentials or recoverable backup codes in command results.
CREATE TABLE customer_security_command (
 request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 targets_json JSON NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(customer_id) REFERENCES customer(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
-- MySQL 8 generates these names for V41's unnamed CHECKs, in declaration order.
ALTER TABLE customer_notification_channel DROP CHECK customer_notification_channel_chk_1,
 DROP CHECK customer_notification_channel_chk_3,
 ADD CONSTRAINT ck_notification_category_v45 CHECK(category IN ('ORDER','PREORDER','PRODUCT_ALERT','PROMOTION','LOYALTY','SECURITY')),
 ADD CONSTRAINT ck_notification_inbox_v45 CHECK(NOT(category IN ('ORDER','PREORDER','SECURITY') AND channel='INBOX' AND enabled=FALSE));
ALTER TABLE notification_outbox
 ADD security_event_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 ADD FOREIGN KEY(security_event_id) REFERENCES customer_security_event(id),
 DROP CHECK ck_notification_parent_v27,
 ADD CONSTRAINT ck_notification_parent_v45 CHECK((order_id IS NOT NULL)+(preorder_order_id IS NOT NULL)+(product_id IS NOT NULL)+(security_event_id IS NOT NULL)=1);
