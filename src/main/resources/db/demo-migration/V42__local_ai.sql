-- Derived local indexes and staff-only AI audit. No existing business data is changed.
CREATE TABLE product_embedding (
 product_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 model VARCHAR(120) NOT NULL, dim INT NOT NULL,
 content_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 vector MEDIUMBLOB NOT NULL,
 updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(product_id) REFERENCES catalog_product(id), CHECK(dim BETWEEN 1 AND 16384)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE ai_knowledge_chunk (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 slug VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, revision INT NOT NULL, ordinal INT NOT NULL,
 text VARCHAR(600) NOT NULL, content_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 model VARCHAR(120) NOT NULL, vector MEDIUMBLOB NOT NULL,
 UNIQUE(slug,revision,ordinal), CHECK(revision>0 AND ordinal>=0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE ai_product_draft (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,
 actor_id INT NOT NULL, product_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 input_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 output JSON NOT NULL, model VARCHAR(120) NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(actor_id) REFERENCES user(id), FOREIGN KEY(product_id) REFERENCES catalog_product(id),
 INDEX ix_ai_drafts(product_id,created_at,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE product_image_signature (
 image_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 product_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 algo_version INT NOT NULL, dhash BIGINT NOT NULL, histogram VARBINARY(256) NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(image_id) REFERENCES product_image_asset(id), FOREIGN KEY(product_id) REFERENCES catalog_product(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE ai_ops_query (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,
 actor_id INT NOT NULL, question_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 tool VARCHAR(60) NULL, params JSON NOT NULL, outcome VARCHAR(24) NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(actor_id) REFERENCES user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
INSERT INTO permissions_backend(id,name,description,parent_id,level,url,method,admin_router,code) VALUES
 (416,'AI 狀態','本機 AI 狀態',NULL,1,'/api/admin/ai/status','GET','/admin/ai','ai.status.read'),
 (417,'AI 商品草稿產生','只建立草稿',NULL,1,'/api/admin/ai/product-drafts','POST',NULL,'ai.product-drafts.create'),
 (418,'AI 商品草稿列表','員工草稿',NULL,1,'/api/admin/ai/product-drafts','GET',NULL,'ai.product-drafts.read'),
 (419,'AI 營運問答','白名單報表',NULL,1,'/api/admin/ai/ops-questions','POST',NULL,'ai.ops.ask');
INSERT INTO role_permission(role_id,permission_id) SELECT 1,id FROM permissions_backend WHERE id BETWEEN 416 AND 419;
INSERT INTO role_permission(role_id,permission_id) SELECT 2,id FROM permissions_backend WHERE id IN (416,418);
