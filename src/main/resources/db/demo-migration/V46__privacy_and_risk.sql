-- Commerce V3 P11 Part B: privacy requests, marketing consent and risk rules.
-- Additive only; V1-V45 immutable. Protected CD contract: controlled schema switch required before merge.
CREATE TABLE customer_marketing_consent (
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 marketing_email BOOLEAN NOT NULL DEFAULT FALSE, marketing_push BOOLEAN NOT NULL DEFAULT FALSE,
 version INT NOT NULL DEFAULT 1, updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(customer_id) REFERENCES customer(id), CHECK(version>0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
-- Immutable history; request_id makes each consent command idempotent.
CREATE TABLE customer_marketing_consent_history (
 request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 marketing_email BOOLEAN NOT NULL, marketing_push BOOLEAN NOT NULL,
 source VARCHAR(12) NOT NULL, version INT NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(customer_id) REFERENCES customer(id),
 CHECK(source IN ('WEB','APP','ADMIN_IMPORT')),
 INDEX ix_consent_history(customer_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE customer_privacy_export (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 status VARCHAR(10) NOT NULL, content LONGTEXT NULL, size_bytes INT NOT NULL DEFAULT 0,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), expires_at DATETIME(6) NOT NULL,
 FOREIGN KEY(customer_id) REFERENCES customer(id),
 CHECK(status IN ('READY','EXPIRED')), CHECK(size_bytes>=0),
 INDEX ix_privacy_export(customer_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE customer_deletion_request (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 status VARCHAR(12) NOT NULL, reason VARCHAR(500) NULL,
 -- Generated column: at most one open (REQUESTED/APPROVED) request per customer.
 open_customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin
  GENERATED ALWAYS AS (CASE WHEN status IN ('REQUESTED','APPROVED') THEN customer_id ELSE NULL END) STORED,
 cooling_until DATETIME(6) NOT NULL, retention_until DATE NULL,
 reviewed_by INT NULL, reviewed_at DATETIME(6) NULL, review_note VARCHAR(2000) NULL,
 executed_by INT NULL, executed_at DATETIME(6) NULL,
 version INT NOT NULL DEFAULT 1,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(customer_id) REFERENCES customer(id), FOREIGN KEY(reviewed_by) REFERENCES user(id), FOREIGN KEY(executed_by) REFERENCES user(id),
 UNIQUE(open_customer_id),
 CHECK(status IN ('REQUESTED','CANCELLED','APPROVED','REJECTED','EXECUTED')), CHECK(version>0),
 INDEX ix_deletion_status(status,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE privacy_event (
 request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 actor_id INT NULL, deletion_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 action VARCHAR(12) NOT NULL, before_version INT NOT NULL, after_version INT NOT NULL,
 fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, note VARCHAR(2000) NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(actor_id) REFERENCES user(id), FOREIGN KEY(deletion_id) REFERENCES customer_deletion_request(id),
 CHECK(action IN ('CANCEL','APPROVE','REJECT','EXECUTE')), CHECK(after_version=before_version+1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
-- Customers whose retained order/payment data must be anonymized once retention_until passes.
CREATE TABLE customer_retention (
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 retention_until DATE NOT NULL, anonymized_at DATETIME(6) NULL,
 FOREIGN KEY(customer_id) REFERENCES customer(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE risk_rule (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 type VARCHAR(24) NOT NULL, params JSON NOT NULL, action VARCHAR(8) NOT NULL,
 public_message VARCHAR(200) NOT NULL, enabled BOOLEAN NOT NULL DEFAULT TRUE,
 version INT NOT NULL DEFAULT 1, created_by INT NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(created_by) REFERENCES user(id),
 CHECK(type IN ('PRODUCT_LIMIT','ORDER_VELOCITY','NEW_ACCOUNT_HIGH_VALUE','SHARED_ADDRESS')),
 CHECK(action IN ('BLOCK','REVIEW')), CHECK(version>0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
-- Serializes rule writes; evaluation reads committed rules only.
CREATE TABLE risk_rule_guard (id TINYINT PRIMARY KEY, CHECK(id=1)) ENGINE=InnoDB;
INSERT INTO risk_rule_guard(id) VALUES(1);
CREATE TABLE risk_event (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 rule_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 order_kind VARCHAR(8) NOT NULL, order_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 status VARCHAR(10) NOT NULL, detail VARCHAR(500) NOT NULL,
 reviewed_by INT NULL, reviewed_at DATETIME(6) NULL, review_note VARCHAR(2000) NULL,
 version INT NOT NULL DEFAULT 1, created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(rule_id) REFERENCES risk_rule(id), FOREIGN KEY(customer_id) REFERENCES customer(id), FOREIGN KEY(reviewed_by) REFERENCES user(id),
 CHECK(order_kind IN ('STOCK','PREORDER')), CHECK(status IN ('OPEN','APPROVED','REJECTED')), CHECK(version>0),
 INDEX ix_risk_event_order(order_kind,order_id,status), INDEX ix_risk_event_status(status,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
-- Global requestId audit for staff privacy/risk commands.
CREATE TABLE risk_command (
 request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 actor_id INT NOT NULL, target_type VARCHAR(8) NOT NULL, target_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 action VARCHAR(12) NOT NULL, before_version INT NOT NULL, after_version INT NOT NULL,
 fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, note VARCHAR(2000) NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(actor_id) REFERENCES user(id),
 CHECK(target_type IN ('RULE','EVENT')), CHECK(action IN ('CREATE','UPDATE','APPROVE','REJECT'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
INSERT INTO permissions_backend(id,name,description,parent_id,level,url,method,admin_router,code) VALUES
 (432,'個資申請','讀取個資刪除申請',NULL,1,'/api/admin/privacy/deletion-requests','GET','/admin/privacy','privacy.read'),
 (433,'個資申請詳情','讀取單筆刪除申請',NULL,1,'/api/admin/privacy/deletion-requests/*','GET',NULL,'privacy.read.detail'),
 (434,'個資審核','核准、駁回或執行刪除申請',NULL,1,'/api/admin/privacy/deletion-requests/*/*','POST',NULL,'privacy.review'),
 (435,'風險規則','讀取風險規則',NULL,1,'/api/admin/risk/rules','GET','/admin/risk','risk.read'),
 (436,'新增風險規則','新增風險規則',NULL,1,'/api/admin/risk/rules','POST',NULL,'risk.write'),
 (437,'修改風險規則','修改或停用風險規則',NULL,1,'/api/admin/risk/rules/*','PUT',NULL,'risk.write.update'),
 (438,'風險事件','讀取風險事件',NULL,1,'/api/admin/risk/events','GET',NULL,'risk.read.events'),
 (439,'審核風險事件','核准或駁回風險事件',NULL,1,'/api/admin/risk/events/*/*','POST',NULL,'risk.review');
INSERT INTO role_permission(role_id,permission_id) SELECT 1,id FROM permissions_backend WHERE id BETWEEN 432 AND 439;
INSERT INTO role_permission(role_id,permission_id) SELECT 2,id FROM permissions_backend WHERE id IN (432,433,435,438);
