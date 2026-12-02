-- Commerce V3 P4. Additive only; V1-V38 remain immutable. Requires controlled contract switch.
CREATE TABLE import_job (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 type VARCHAR(24) NOT NULL, status VARCHAR(24) NOT NULL,
 file_name VARCHAR(200) NOT NULL, file_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 row_count INT NOT NULL, valid_count INT NOT NULL, done_count INT NOT NULL DEFAULT 0, failed_count INT NOT NULL DEFAULT 0,
 duplicate_of CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 created_by INT NOT NULL, confirmed_by INT NULL, version INT NOT NULL DEFAULT 1,
 lease_token CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL, lease_until DATETIME(6) NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), confirmed_at DATETIME(6) NULL,
 updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), completed_at DATETIME(6) NULL,
 FOREIGN KEY(created_by) REFERENCES user(id), FOREIGN KEY(confirmed_by) REFERENCES user(id),
 FOREIGN KEY(duplicate_of) REFERENCES import_job(id),
 CHECK(type IN ('INVENTORY_ADJUST','SKU_PRICE','SUPPLIER_ITEM','PROMOTION_CODE')),
 CHECK(status IN ('UPLOADED','VALIDATED','QUEUED','RUNNING','COMPLETED','COMPLETED_WITH_ERRORS','CANCELLED')),
 CHECK(row_count BETWEEN 1 AND 5000 AND valid_count BETWEEN 0 AND row_count AND done_count>=0 AND failed_count>=0 AND version>=1),
 INDEX ix_import_duplicate(type,file_sha256,completed_at), INDEX ix_import_work(status,lease_until,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE import_row (
 job_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, row_no INT NOT NULL,
 status VARCHAR(8) NOT NULL, data_json JSON NOT NULL, error VARCHAR(1000) NULL,
 result_ref JSON NULL, request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,
 claim_token CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 claimed_until DATETIME(6) NULL, updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 PRIMARY KEY(job_id,row_no), FOREIGN KEY(job_id) REFERENCES import_job(id),
 CHECK(row_no BETWEEN 1 AND 5000 AND status IN ('VALID','INVALID','PENDING','DONE','FAILED','SKIPPED')),
 INDEX ix_import_row_work(job_id,status,row_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE import_command (
 request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 actor_id INT NOT NULL, action VARCHAR(32) NOT NULL, fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 target_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, result_json JSON NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), FOREIGN KEY(actor_id) REFERENCES user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE export_audit (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 actor_id INT NOT NULL, kind VARCHAR(64) NOT NULL, conditions_json JSON NOT NULL, row_count INT NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), FOREIGN KEY(actor_id) REFERENCES user(id),
 CHECK(row_count BETWEEN 0 AND 50000), INDEX ix_export_audit(actor_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Use separate segment counts/suffixes and explicit export/report routes. No ** permissions.
INSERT INTO permissions_backend(id,name,description,parent_id,level,url,method,admin_router,code) VALUES
 (383,'匯入工作列表','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/imports','GET','/admin/imports','imports.list'),
 (384,'上傳匯入','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/imports','POST',NULL,'imports.upload'),
 (385,'匯入工作詳情','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/imports/{id:[0-9a-f-]+}','GET',NULL,'imports.detail'),
 (386,'匯入工作列','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/imports/{id:[0-9a-f-]+}/rows','GET',NULL,'imports.rows'),
 (387,'確認匯入','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/imports/{id:[0-9a-f-]+}/confirm','POST',NULL,'imports.confirm'),
 (388,'取消匯入','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/imports/{id:[0-9a-f-]+}/cancel','POST',NULL,'imports.cancel'),
 (389,'匯入錯誤下載','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/imports/{id:[0-9a-f-]+}/errors.csv','GET',NULL,'imports.errors'),
 (390,'匯入範本下載','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/imports/templates/*.csv','GET',NULL,'imports.templates'),
 (391,'商品匯出','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/exports/products.csv','GET',NULL,'exports.products'),
 (392,'庫存匯出','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/exports/inventory.csv','GET',NULL,'exports.inventory'),
 (393,'訂單匯出','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/exports/orders.csv','GET',NULL,'exports.orders'),
 (394,'促銷使用匯出','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/exports/promotion-redemptions.csv','GET',NULL,'exports.promotion-redemptions'),
 (395,'回購報表','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/reports/repurchase','GET','/admin/business-reports','reports.repurchase'),
 (396,'結帳轉換報表','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/reports/conversion','GET',NULL,'reports.conversion'),
 (397,'促銷報表','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/reports/promotions','GET',NULL,'reports.promotions'),
 (398,'預購報表','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/reports/preorders','GET',NULL,'reports.preorders'),
 (399,'退款報表','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/reports/refunds','GET',NULL,'reports.refunds'),
 (400,'供應交期報表','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/reports/supplier-lead-time','GET',NULL,'reports.supplier-lead-time'),
 (401,'回購報表匯出','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/reports/repurchase.csv','GET',NULL,'reports.repurchase.export'),
 (402,'結帳轉換報表匯出','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/reports/conversion.csv','GET',NULL,'reports.conversion.export'),
 (403,'促銷報表匯出','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/reports/promotions.csv','GET',NULL,'reports.promotions.export'),
 (404,'預購報表匯出','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/reports/preorders.csv','GET',NULL,'reports.preorders.export'),
 (405,'退款報表匯出','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/reports/refunds.csv','GET',NULL,'reports.refunds.export'),
 (406,'供應交期報表匯出','Commerce V3 匯入匯出報表',NULL,1,'/api/admin/reports/supplier-lead-time.csv','GET',NULL,'reports.supplier-lead-time.export');
INSERT INTO role_permission(role_id,permission_id) SELECT 1,id FROM permissions_backend WHERE id BETWEEN 383 AND 406;
INSERT INTO role_permission(role_id,permission_id) SELECT 2,id FROM permissions_backend WHERE id IN (383,385,386,389,390,391,392,394,395,396,397,398,399,400,401,402,403,404,405,406);
