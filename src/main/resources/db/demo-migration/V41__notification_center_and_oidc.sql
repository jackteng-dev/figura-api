-- Commerce V3 P6. Additive only; V1-V40 remain immutable. Controlled schema switch required.
CREATE TABLE customer_notification_channel (
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 category VARCHAR(20) NOT NULL, channel VARCHAR(8) NOT NULL, enabled BOOLEAN NOT NULL,
 PRIMARY KEY(customer_id,category,channel), FOREIGN KEY(customer_id) REFERENCES customer(id),
 CHECK(category IN ('ORDER','PREORDER','PRODUCT_ALERT','PROMOTION','LOYALTY')),
 CHECK(channel IN ('INBOX','EMAIL','PUSH')),
 CHECK(NOT(category IN ('ORDER','PREORDER') AND channel='INBOX' AND enabled=FALSE))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE customer_push_device (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 kind VARCHAR(8) NOT NULL, endpoint_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,
 endpoint_ciphertext TEXT NOT NULL, endpoint_suffix VARCHAR(6) NOT NULL,
 label VARCHAR(80) NOT NULL, enabled BOOLEAN NOT NULL DEFAULT TRUE, failure_count INT NOT NULL DEFAULT 0,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), last_seen_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(customer_id) REFERENCES customer(id), CHECK(kind IN ('WEB_PUSH','FCM')), CHECK(failure_count>=0),
 INDEX ix_push_owner(customer_id,enabled,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
-- endpoint_ciphertext is an AES-GCM envelope containing endpoint/token AND p256dh/auth; none are plaintext.
CREATE TABLE push_delivery (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 outbox_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 device_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 status VARCHAR(8) NOT NULL DEFAULT 'PENDING', attempts INT NOT NULL DEFAULT 0,
 next_attempt_at DATETIME(6) NULL DEFAULT CURRENT_TIMESTAMP(6), provider VARCHAR(16) NOT NULL DEFAULT 'MOCK',
 error VARCHAR(32) NULL, sent_at DATETIME(6) NULL, created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 UNIQUE(outbox_id,device_id), FOREIGN KEY(outbox_id) REFERENCES notification_outbox(id), FOREIGN KEY(device_id) REFERENCES customer_push_device(id),
 CHECK(status IN ('PENDING','SENT','FAILED','DEAD','SKIPPED')), CHECK(attempts BETWEEN 0 AND 5),
 INDEX ix_push_due(status,next_attempt_at,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
-- Independent mock receipt, no resource FK: acceptance survives a dispatcher rollback.
CREATE TABLE mock_push_receipt (
 delivery_key CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 accepted_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
ALTER TABLE notification_outbox ADD push_expanded_at DATETIME(6) NULL,
 ADD INDEX ix_notification_push_expansion(push_expanded_at,created_at,id);
CREATE TABLE notification_command (
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, result_json JSON NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), PRIMARY KEY(customer_id,request_id),
 FOREIGN KEY(customer_id) REFERENCES customer(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE customer_identity (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 provider VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 subject VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
 email VARCHAR(254) NULL, email_verified BOOLEAN NOT NULL DEFAULT FALSE,
 linked_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 UNIQUE(provider,subject), UNIQUE(customer_id,provider), FOREIGN KEY(customer_id) REFERENCES customer(id),
 CHECK(provider IN ('google','line','apple'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE customer_identity_audit (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 provider VARCHAR(8) NOT NULL, action VARCHAR(8) NOT NULL,
 ip_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(customer_id) REFERENCES customer(id), CHECK(action IN ('LINK','UNLINK','LOGIN')),
 INDEX ix_identity_audit(customer_id,created_at,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
INSERT INTO permissions_backend(id,name,description,parent_id,level,url,method,admin_router,code) VALUES
 (414,'推播派送列表','Commerce V3 推播模擬紀錄',NULL,1,'/api/admin/push-deliveries','GET','/admin/push-deliveries','push.deliveries.list'),
 (415,'顧客綁定身分','Commerce V3 身分安全投影',NULL,1,'/api/admin/customers/*/identities','GET',NULL,'identities.read');
INSERT INTO role_permission(role_id,permission_id) SELECT 1,id FROM permissions_backend WHERE id BETWEEN 414 AND 415;
INSERT INTO role_permission(role_id,permission_id) SELECT 2,id FROM permissions_backend WHERE id BETWEEN 414 AND 415;
