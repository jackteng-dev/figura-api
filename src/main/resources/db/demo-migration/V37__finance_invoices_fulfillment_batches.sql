-- Additive only. V1-V36 immutable. Requires server-side controlled schema/contract switch.
-- All finance artifacts and shipping labels in this milestone are explicitly simulated.
CREATE TABLE recon_batch (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 provider VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 from_at DATETIME(6) NOT NULL, to_at DATETIME(6) NOT NULL,
 status VARCHAR(8) NOT NULL DEFAULT 'DRAFT', statement_imported BOOLEAN NOT NULL DEFAULT FALSE,
 system_count INT NOT NULL DEFAULT 0, system_twd BIGINT NOT NULL DEFAULT 0,
 statement_count INT NOT NULL DEFAULT 0, statement_twd BIGINT NOT NULL DEFAULT 0, fee_twd BIGINT NOT NULL DEFAULT 0,
 created_by INT NOT NULL, version INT NOT NULL DEFAULT 1,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), closed_at DATETIME(6) NULL,
 FOREIGN KEY(created_by) REFERENCES user(id),
 CHECK(provider IN ('MOCK','ECPAY_TEST') AND status IN ('DRAFT','CLOSED') AND from_at<to_at AND version>=1),
 INDEX ix_recon_recent(created_at,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE recon_item (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 batch_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 source VARCHAR(8) NULL, payment_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 order_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 transaction_id VARCHAR(48) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 system_twd BIGINT NULL, statement_twd BIGINT NULL, fee_twd BIGINT NOT NULL DEFAULT 0, settled_at DATETIME(6) NULL,
 status VARCHAR(24) NOT NULL DEFAULT 'MISSING_IN_STATEMENT', resolution VARCHAR(8) NOT NULL DEFAULT 'OPEN',
 note VARCHAR(500) NULL, resolved_by INT NULL, resolved_at DATETIME(6) NULL, version INT NOT NULL DEFAULT 1,
 FOREIGN KEY(batch_id) REFERENCES recon_batch(id), FOREIGN KEY(resolved_by) REFERENCES user(id),
 UNIQUE KEY uq_recon_transaction(batch_id,transaction_id),
 CHECK((source IS NULL OR source IN ('STOCK','PREORDER')) AND status IN ('MATCHED','AMOUNT_MISMATCH','MISSING_IN_STATEMENT','MISSING_IN_SYSTEM') AND resolution IN ('OPEN','RESOLVED') AND version>=1),
 CHECK((system_twd IS NULL OR system_twd>=0) AND (statement_twd IS NULL OR statement_twd>=0) AND fee_twd>=0),
 INDEX ix_recon_item(batch_id,resolution,status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE recon_audit (
 request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 target_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 actor_id INT NULL, actor_username VARCHAR(64) NOT NULL, action VARCHAR(24) NOT NULL,
 fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 before_version INT NULL, after_version INT NOT NULL, note VARCHAR(500) NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(actor_id) REFERENCES user(id), INDEX ix_recon_audit(target_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE customer_invoice_profile (
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 type VARCHAR(8) NOT NULL, carrier_type VARCHAR(8) NOT NULL,
 carrier_id VARCHAR(64) NULL, tax_id VARCHAR(8) NULL, company_name VARCHAR(120) NULL, donation_code VARCHAR(7) NULL,
 version INT NOT NULL DEFAULT 1, updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(customer_id) REFERENCES customer(id),
 CHECK(type IN ('PERSONAL','COMPANY','DONATION') AND carrier_type IN ('NONE','MOBILE','CITIZEN','MEMBER') AND version>=1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE invoice (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 order_kind VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 order_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 customer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 buyer_snapshot JSON NOT NULL, amount_twd BIGINT NOT NULL, tax_twd BIGINT NOT NULL,
 number CHAR(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 status VARCHAR(8) NOT NULL DEFAULT 'ISSUED', issued_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 void_reason VARCHAR(500) NULL, voided_at DATETIME(6) NULL,
 provider VARCHAR(8) NOT NULL DEFAULT 'MOCK', mock BOOLEAN NOT NULL DEFAULT TRUE,
 allowance_twd BIGINT NOT NULL DEFAULT 0, refund_processed BOOLEAN NOT NULL DEFAULT FALSE, version INT NOT NULL DEFAULT 1,
 FOREIGN KEY(customer_id) REFERENCES customer(id),
 UNIQUE KEY uq_invoice_order(order_kind,order_id), UNIQUE KEY uq_invoice_number(number),
 CHECK(order_kind IN ('STOCK','PREORDER') AND status IN ('ISSUED','VOIDED') AND amount_twd>0 AND tax_twd>=0 AND tax_twd<=amount_twd AND allowance_twd BETWEEN 0 AND amount_twd AND provider='MOCK' AND mock=TRUE AND version>=1),
 INDEX ix_invoice_owner(customer_id,issued_at,id), INDEX ix_invoice_recent(issued_at,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
-- Transactional serial reservation; rolls back with the invoice, no external side effect.
CREATE TABLE mock_invoice_sequence (id TINYINT PRIMARY KEY, next_value BIGINT NOT NULL);
INSERT INTO mock_invoice_sequence VALUES(1,1);
CREATE TABLE invoice_allowance (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 invoice_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 amount_twd BIGINT NOT NULL, note VARCHAR(500) NOT NULL, actor_id INT NULL,
 provider VARCHAR(8) NOT NULL DEFAULT 'MOCK', mock BOOLEAN NOT NULL DEFAULT TRUE,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(invoice_id) REFERENCES invoice(id), FOREIGN KEY(actor_id) REFERENCES user(id),
 CHECK(amount_twd>0 AND provider='MOCK' AND mock=TRUE), INDEX ix_allowance_invoice(invoice_id,created_at,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE invoice_audit LIKE recon_audit;
ALTER TABLE invoice_audit ADD FOREIGN KEY(actor_id) REFERENCES user(id);

CREATE TABLE ship_batch (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 status VARCHAR(10) NOT NULL DEFAULT 'OPEN', created_by INT NOT NULL, version INT NOT NULL DEFAULT 1,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(created_by) REFERENCES user(id), CHECK(status IN ('OPEN','PICKING','SHIPPED','CANCELLED') AND version>=1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE ship_batch_item (
 batch_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 shipment_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 active BOOLEAN NOT NULL DEFAULT TRUE,
 -- Preserve immutable history while enforcing one unfinished batch per shipment.
 active_shipment_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin GENERATED ALWAYS AS (CASE WHEN active THEN shipment_id ELSE NULL END) STORED,
 PRIMARY KEY(batch_id,shipment_id), UNIQUE KEY uq_active_batch_shipment(active_shipment_id),
 FOREIGN KEY(batch_id) REFERENCES ship_batch(id), FOREIGN KEY(shipment_id) REFERENCES shipment(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE shipment_exception (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 shipment_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 type VARCHAR(8) NOT NULL, note VARCHAR(500) NOT NULL, status VARCHAR(8) NOT NULL DEFAULT 'OPEN',
 created_by INT NOT NULL, resolved_by INT NULL, resolution_note VARCHAR(500) NULL,
 resolved_at DATETIME(6) NULL, version INT NOT NULL DEFAULT 1,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(shipment_id) REFERENCES shipment(id), FOREIGN KEY(created_by) REFERENCES user(id), FOREIGN KEY(resolved_by) REFERENCES user(id),
 CHECK(type IN ('DAMAGED','LOST','RETURNED','ADDRESS','OTHER') AND status IN ('OPEN','RESOLVED') AND version>=1),
 INDEX ix_shipment_exception(status,created_at,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE ship_batch_audit LIKE recon_audit;
ALTER TABLE ship_batch_audit ADD FOREIGN KEY(actor_id) REFERENCES user(id);

INSERT INTO permissions_backend(id,name,description,parent_id,level,url,method,admin_router,code) VALUES
 (303,'模擬對帳列表','模擬對帳',NULL,1,'/api/admin/finance/recon-batches','GET','/admin/finance','finance.recon.list'),
 (304,'模擬對帳詳情','模擬對帳',NULL,1,'/api/admin/finance/recon-batches/*','GET',NULL,'finance.recon.detail'),
 (305,'建立模擬對帳','模擬對帳',NULL,1,'/api/admin/finance/recon-batches','POST',NULL,'finance.recon.create'),
 (306,'匯入模擬對帳單','模擬對帳',NULL,1,'/api/admin/finance/recon-batches/*/statement','POST',NULL,'finance.recon.import'),
 (307,'處理模擬對帳差異','模擬對帳',NULL,1,'/api/admin/finance/recon-items/*/resolve','POST',NULL,'finance.recon.resolve'),
 (308,'模擬對帳結案','模擬對帳',NULL,1,'/api/admin/finance/recon-batches/*/close','POST',NULL,'finance.recon.close'),
 (309,'模擬對帳匯出','模擬對帳',NULL,1,'/api/admin/finance/recon-batches/*/export.csv','GET',NULL,'finance.recon.export'),
 (310,'模擬財務摘要','模擬財務',NULL,1,'/api/admin/finance/summary','GET',NULL,'finance.summary'),
 (311,'模擬發票列表','非政府發票',NULL,1,'/api/admin/finance/invoices','GET','/admin/finance/invoices','finance.invoices.list'),
 (312,'模擬發票詳情','非政府發票',NULL,1,'/api/admin/finance/invoices/*','GET',NULL,'finance.invoices.detail'),
 (313,'補開模擬發票','非政府發票',NULL,1,'/api/admin/finance/invoices/issue','POST',NULL,'finance.invoices.issue'),
 (314,'作廢模擬發票','非政府發票',NULL,1,'/api/admin/finance/invoices/*/void','POST',NULL,'finance.invoices.void'),
 (315,'模擬發票折讓','非政府發票',NULL,1,'/api/admin/finance/invoices/*/allowances','POST',NULL,'finance.invoices.allowance'),
 (316,'出貨批次列表','模擬物流',NULL,1,'/api/admin/fulfillment/batches','GET','/admin/fulfillment','fulfillment.batches.list'),
 (317,'出貨批次詳情','模擬物流',NULL,1,'/api/admin/fulfillment/batches/*','GET',NULL,'fulfillment.batches.detail'),
 (318,'建立出貨批次','模擬物流',NULL,1,'/api/admin/fulfillment/batches','POST',NULL,'fulfillment.batches.create'),
 (319,'揀貨清單','模擬物流',NULL,1,'/api/admin/fulfillment/batches/*/pick-list','GET',NULL,'fulfillment.batches.pick'),
 (320,'模擬物流標籤','非真實託運單',NULL,1,'/api/admin/fulfillment/batches/*/labels','GET',NULL,'fulfillment.batches.labels'),
 (321,'出貨批次狀態','模擬物流',NULL,1,'/api/admin/fulfillment/batches/*/status','POST',NULL,'fulfillment.batches.status'),
 (322,'出貨批次匯出','模擬物流',NULL,1,'/api/admin/fulfillment/batches/*/export.csv','GET',NULL,'fulfillment.batches.export'),
 (323,'物流例外列表','模擬物流',NULL,1,'/api/admin/fulfillment/exceptions','GET',NULL,'fulfillment.exceptions.list'),
 (324,'建立物流例外','模擬物流',NULL,1,'/api/admin/fulfillment/exceptions','POST',NULL,'fulfillment.exceptions.create'),
 (325,'處理物流例外','模擬物流',NULL,1,'/api/admin/fulfillment/exceptions/*/resolve','POST',NULL,'fulfillment.exceptions.resolve');
INSERT INTO role_permission(role_id,permission_id) SELECT 1,id FROM permissions_backend WHERE id BETWEEN 303 AND 325;
INSERT INTO role_permission(role_id,permission_id) SELECT 2,id FROM permissions_backend WHERE id IN (303,304,309,310,311,312,316,317,319,320,322,323);
