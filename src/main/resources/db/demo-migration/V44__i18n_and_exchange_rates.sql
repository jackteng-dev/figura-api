-- Additive only; V1--V43 immutable. Controlled schema switch required before merge.
CREATE TABLE product_translation (
 product_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 locale VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 title VARCHAR(120) NULL, description TEXT NULL, spec_note TEXT NULL,
 version INT NOT NULL, updated_by INT NOT NULL,
 updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 PRIMARY KEY(product_id,locale), FOREIGN KEY(product_id) REFERENCES catalog_product(id),
 FOREIGN KEY(updated_by) REFERENCES user(id), CHECK(locale IN ('en','ja')), CHECK(version>0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE catalog_master_translation (
 master_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 locale VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 name VARCHAR(100) NULL, version INT NOT NULL, updated_by INT NOT NULL,
 updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 -- Existing master kinds have separate tables. These typed FKs enforce the polymorphic identity.
 brand_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 work_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 category_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 PRIMARY KEY(master_id,locale), FOREIGN KEY(updated_by) REFERENCES user(id),
 FOREIGN KEY(brand_id) REFERENCES catalog_brand(id), FOREIGN KEY(work_id) REFERENCES catalog_work(id),
 FOREIGN KEY(category_id) REFERENCES catalog_category(id),
 CHECK(locale IN ('en','ja')), CHECK(version>0),
 CHECK((brand_id IS NOT NULL)+(work_id IS NOT NULL)+(category_id IS NOT NULL)=1),
 CHECK(master_id=COALESCE(brand_id,work_id,category_id))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE catalog_translation_event (
 request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 actor_id INT NOT NULL, target_type VARCHAR(8) NOT NULL,
 target_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 locale VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 product_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 master_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 before_version INT NOT NULL, after_version INT NOT NULL,
 fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 result_json JSON NOT NULL, created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(actor_id) REFERENCES user(id),
 FOREIGN KEY(product_id,locale) REFERENCES product_translation(product_id,locale),
 FOREIGN KEY(master_id,locale) REFERENCES catalog_master_translation(master_id,locale),
 INDEX ix_translation_target(target_type,target_id,locale,created_at),
 CHECK(locale IN ('en','ja')), CHECK(target_type IN ('PRODUCT','MASTER')),
 CHECK(before_version>=0 AND after_version=before_version+1),
 CHECK((target_type='PRODUCT' AND product_id IS NOT NULL AND target_id=product_id AND master_id IS NULL)
    OR (target_type='MASTER' AND master_id IS NOT NULL AND target_id=master_id AND product_id IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE exchange_rate_guard (
 currency VARCHAR(3) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 CHECK(currency IN ('USD','JPY'))
) ENGINE=InnoDB;
INSERT INTO exchange_rate_guard(currency) VALUES('USD'),('JPY');
CREATE TABLE exchange_rate (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 currency VARCHAR(3) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 twd_per_unit DECIMAL(18,8) NOT NULL, effective_at DATETIME(6) NOT NULL,
 note VARCHAR(2000) NOT NULL, created_by INT NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,
 fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 previous_twd_per_unit DECIMAL(18,8) NULL, sequence_no BIGINT NOT NULL,
 FOREIGN KEY(currency) REFERENCES exchange_rate_guard(currency), FOREIGN KEY(created_by) REFERENCES user(id),
 INDEX ix_exchange_effective(currency,effective_at), UNIQUE(currency,sequence_no),
 CHECK(currency IN ('USD','JPY')), CHECK(twd_per_unit>0),
 CHECK(previous_twd_per_unit IS NULL OR previous_twd_per_unit>0), CHECK(sequence_no>0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
-- Codes are unique in permissions_backend, so master routes have explicit suffix grants.
INSERT INTO permissions_backend(id,name,description,parent_id,level,url,method,admin_router,code) VALUES
 (426,'商品譯文讀取','讀取商品譯文',NULL,1,'/api/admin/products/*/translations','GET',NULL,'i18n.read'),
 (427,'商品譯文寫入','寫入商品譯文',NULL,1,'/api/admin/products/*/translations/*','PUT',NULL,'i18n.write'),
 (428,'主檔譯文讀取','讀取主檔譯文',NULL,1,'/api/admin/masters/*/translations','GET',NULL,'i18n.read.masters'),
 (429,'主檔譯文寫入','寫入主檔譯文',NULL,1,'/api/admin/masters/*/translations/*','PUT',NULL,'i18n.write.masters'),
 (430,'參考匯率','讀取目前匯率與歷史',NULL,1,'/api/admin/exchange-rates','GET','/admin/exchange-rates','fx.read'),
 (431,'新增參考匯率','新增不可變匯率歷史',NULL,1,'/api/admin/exchange-rates','POST',NULL,'fx.write');
INSERT INTO role_permission(role_id,permission_id) SELECT 1,id FROM permissions_backend WHERE id BETWEEN 426 AND 431;
INSERT INTO role_permission(role_id,permission_id) SELECT 2,id FROM permissions_backend WHERE id IN (426,428,430);
