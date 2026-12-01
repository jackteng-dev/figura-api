-- Additive only. V1--V42 immutable. Requires controlled schema switch before merge.
CREATE TABLE product_model_asset (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 product_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 version_no INT NOT NULL, status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
 active_product_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin
  GENERATED ALWAYS AS (CASE WHEN status='ACTIVE' THEN product_id ELSE NULL END) STORED,
 object_key VARCHAR(160) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,
 sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 size_bytes INT NOT NULL, triangle_count INT NOT NULL, vertex_count INT NOT NULL, image_count INT NOT NULL,
 source_type VARCHAR(20) NOT NULL, license_name VARCHAR(200) NULL, license_url VARCHAR(1000) NULL,
 attribution VARCHAR(1000) NULL, ai_generated BOOLEAN NOT NULL DEFAULT FALSE,
 real_scale BOOLEAN NOT NULL DEFAULT FALSE, ar_enabled BOOLEAN NOT NULL DEFAULT FALSE,
 rights_confirmed_by INT NULL, rights_confirmed_at DATETIME(6) NULL, note VARCHAR(2000) NULL,
 created_by INT NOT NULL, created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), version INT NOT NULL DEFAULT 1,
 UNIQUE(product_id,version_no), UNIQUE(active_product_id),
 FOREIGN KEY(product_id) REFERENCES catalog_product(id),
 FOREIGN KEY(created_by) REFERENCES user(id), FOREIGN KEY(rights_confirmed_by) REFERENCES user(id),
 CHECK(status IN ('DRAFT','ACTIVE','RETIRED','DELETED')),
 CHECK(source_type IN ('OFFICIAL','LICENSED','SELF_MADE','AI_GENERATED')),
 CHECK(version_no>0 AND version>0 AND size_bytes>0 AND triangle_count BETWEEN 0 AND 500000 AND vertex_count BETWEEN 0 AND 1000000 AND image_count BETWEEN 0 AND 16),
 CHECK(NOT ar_enabled OR real_scale),
 CHECK((rights_confirmed_by IS NULL AND rights_confirmed_at IS NULL) OR (rights_confirmed_by IS NOT NULL AND rights_confirmed_at IS NOT NULL)),
 CHECK(status<>'ACTIVE' OR rights_confirmed_by IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE product_model_event (
 request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 actor_id INT NOT NULL, actor_username VARCHAR(64) NOT NULL,
 product_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 model_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 action VARCHAR(16) NOT NULL, before_version INT NOT NULL, after_version INT NOT NULL,
 fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 note VARCHAR(2000) NULL,
 -- Activation also records the former ACTIVE model/version changed by this command.
 retired_model_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 retired_before_version INT NULL, retired_after_version INT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(actor_id) REFERENCES user(id), FOREIGN KEY(product_id) REFERENCES catalog_product(id),
 FOREIGN KEY(model_id) REFERENCES product_model_asset(id), FOREIGN KEY(retired_model_id) REFERENCES product_model_asset(id),
 INDEX ix_model_event_product(product_id,created_at),
 CHECK(action IN ('UPLOAD','PATCH','ACTIVATE','RETIRE','DELETE')),
 CHECK(before_version>=0 AND after_version=before_version+1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
-- No FK: committed independently of product/actor locks before S3 PUT.
CREATE TABLE product_model_cleanup (
 object_key VARCHAR(160) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 not_before DATETIME(6) NOT NULL DEFAULT (CURRENT_TIMESTAMP(6)+INTERVAL 10 MINUTE),
 attempts INT NOT NULL DEFAULT 0, CHECK(attempts>=0)
) ENGINE=InnoDB;
-- A unique code and an exact verb per router grant; no new admin menu.
INSERT INTO permissions_backend(id,name,description,parent_id,level,url,method,admin_router,code) VALUES
 (420,'模型列表','讀取模型版本',NULL,1,'/api/admin/products/*/models','GET',NULL,'models.read'),
 (421,'模型上傳','上傳草稿模型',NULL,1,'/api/admin/products/*/models','POST',NULL,'models.write'),
 (422,'模型修改','修改模型草稿',NULL,1,'/api/admin/products/*/models/*','PATCH',NULL,'models.write.patch'),
 (423,'模型刪除','刪除非啟用模型',NULL,1,'/api/admin/products/*/models/*','DELETE',NULL,'models.write.delete'),
 (424,'模型啟用','確認權利與啟用模型',NULL,1,'/api/admin/products/*/models/*/activate','POST',NULL,'models.activate'),
 (425,'模型退役','退役模型',NULL,1,'/api/admin/products/*/models/*/retire','POST',NULL,'models.activate.retire');
INSERT INTO role_permission(role_id,permission_id) SELECT 1,id FROM permissions_backend WHERE id BETWEEN 420 AND 425;
INSERT INTO role_permission(role_id,permission_id) SELECT 2,id FROM permissions_backend WHERE id=420;
