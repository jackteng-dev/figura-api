-- Additive only; V1-V37 immutable. Requires the author's controlled schema/contract switch.
-- No inventory backfill, warehouse seeds, or changes to V28 customer private storage.
-- Serialize lazy creation of shared system warehouses; never lock another SKU after this guard.
CREATE TABLE stock_warehouse_guard (id TINYINT PRIMARY KEY, CHECK(id=1)) ENGINE=InnoDB;
INSERT INTO stock_warehouse_guard VALUES(1);
CREATE TABLE stock_warehouse (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 code VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,
 name VARCHAR(120) NOT NULL, type VARCHAR(12) NOT NULL, enabled BOOLEAN NOT NULL DEFAULT TRUE,
 version INT NOT NULL DEFAULT 1, CHECK(type IN ('SELLABLE','QUARANTINE','SCRAP') AND version>=1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE stock_location (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 warehouse_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 code VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 enabled BOOLEAN NOT NULL DEFAULT TRUE, version INT NOT NULL DEFAULT 1,
 FOREIGN KEY(warehouse_id) REFERENCES stock_warehouse(id), UNIQUE(warehouse_id,code), UNIQUE(id,warehouse_id), CHECK(version>=1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
-- Presence is the lazy-initialization marker, serialized by the existing sku_inventory lock.
CREATE TABLE sku_cost (
 sku_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 total_cost_numerator DECIMAL(65,0) NOT NULL DEFAULT 0,
 total_cost_denominator DECIMAL(65,0) NOT NULL DEFAULT 1,
 basis_qty BIGINT NOT NULL DEFAULT 0, cost_known BOOLEAN NOT NULL DEFAULT TRUE,
 FOREIGN KEY(sku_id) REFERENCES catalog_sku(id),
 CHECK(total_cost_numerator>=0 AND total_cost_denominator>0 AND basis_qty>=0)
) ENGINE=InnoDB;
CREATE TABLE stock_balance (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 sku_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 warehouse_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 location_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 location_key VARCHAR(36) CHARACTER SET ascii COLLATE ascii_bin GENERATED ALWAYS AS (COALESCE(location_id,'')) STORED,
 on_hand INT NOT NULL DEFAULT 0, version INT NOT NULL DEFAULT 1,
 FOREIGN KEY(sku_id) REFERENCES catalog_sku(id), FOREIGN KEY(warehouse_id) REFERENCES stock_warehouse(id),
 FOREIGN KEY(location_id,warehouse_id) REFERENCES stock_location(id,warehouse_id),
 UNIQUE(sku_id,warehouse_id,location_key), CHECK(on_hand BETWEEN 0 AND 1000000 AND version>=1)
) ENGINE=InnoDB;
CREATE TABLE stock_movement (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 sku_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 from_warehouse_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 from_location_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 to_warehouse_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 to_location_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 qty INT NOT NULL, kind VARCHAR(20) NOT NULL, ref VARCHAR(80) NULL, unit_cost BIGINT NULL,
 actor_id INT NULL, request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(sku_id) REFERENCES catalog_sku(id), FOREIGN KEY(actor_id) REFERENCES user(id),
 FOREIGN KEY(from_warehouse_id) REFERENCES stock_warehouse(id), FOREIGN KEY(to_warehouse_id) REFERENCES stock_warehouse(id),
 FOREIGN KEY(from_location_id,from_warehouse_id) REFERENCES stock_location(id,warehouse_id),
 FOREIGN KEY(to_location_id,to_warehouse_id) REFERENCES stock_location(id,warehouse_id),
 CHECK(qty>=0 AND (unit_cost IS NULL OR unit_cost>=0)),
 CHECK(kind IN ('INIT','RECEIVE','TRANSFER','COUNT_GAIN','COUNT_LOSS','QUARANTINE','RELEASE','SCRAP','SALE','RETURN','ADJUST','PURCHASE_RETURN')),
 INDEX ix_stock_movement(sku_id,created_at,id), INDEX ix_stock_request(request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE order_line_cost (
 order_kind VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 order_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 sku_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 qty INT NOT NULL, unit_cost BIGINT NULL, cost_missing BOOLEAN NOT NULL,
 unit_cost_numerator DECIMAL(65,0) NULL, unit_cost_denominator DECIMAL(65,0) NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 PRIMARY KEY(order_kind,order_id,sku_id), -- no SKU FK: preorder callbacks hold batch locks and must not S-lock catalog_sku

 CHECK(order_kind IN ('STOCK','PREORDER') AND qty>0 AND (unit_cost IS NULL OR unit_cost>=0)),
 CHECK(cost_missing=(unit_cost IS NULL)),
 CHECK((unit_cost_numerator IS NULL AND unit_cost_denominator IS NULL) OR (unit_cost_numerator>=0 AND unit_cost_denominator>0))
) ENGINE=InnoDB;
CREATE TABLE sku_stock_policy (
 sku_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 safety_stock INT NOT NULL, reorder_point INT NOT NULL, reorder_qty INT NOT NULL, version INT NOT NULL DEFAULT 1,
 FOREIGN KEY(sku_id) REFERENCES catalog_sku(id), CHECK(safety_stock BETWEEN 0 AND 1000000 AND reorder_point BETWEEN 0 AND 1000000 AND reorder_qty BETWEEN 0 AND 1000000 AND version>=1)
) ENGINE=InnoDB;
CREATE TABLE supplier (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 code VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE, name VARCHAR(120) NOT NULL,
 contact VARCHAR(120) NULL, phone VARCHAR(40) NULL, email VARCHAR(254) NULL, payment_terms VARCHAR(200) NULL,
 lead_days INT NOT NULL, enabled BOOLEAN NOT NULL DEFAULT TRUE, version INT NOT NULL DEFAULT 1,
 CHECK(lead_days BETWEEN 0 AND 3650 AND version>=1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE supplier_item (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 supplier_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 sku_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 supplier_sku VARCHAR(80) NOT NULL, unit_cost BIGINT NOT NULL, moq INT NOT NULL, lead_days INT NOT NULL, enabled BOOLEAN NOT NULL DEFAULT TRUE, version INT NOT NULL DEFAULT 1,
 FOREIGN KEY(supplier_id) REFERENCES supplier(id), FOREIGN KEY(sku_id) REFERENCES catalog_sku(id), UNIQUE(supplier_id,sku_id),
 CHECK(unit_cost BETWEEN 0 AND 100000000 AND moq BETWEEN 1 AND 1000000 AND lead_days BETWEEN 0 AND 3650 AND version>=1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE purchase_request (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 sku_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, qty INT NOT NULL, reason VARCHAR(500) NOT NULL,
 status VARCHAR(10) NOT NULL DEFAULT 'OPEN', po_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 created_by INT NOT NULL, created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), version INT NOT NULL DEFAULT 1,
 FOREIGN KEY(sku_id) REFERENCES catalog_sku(id), FOREIGN KEY(created_by) REFERENCES user(id),
 CHECK(qty BETWEEN 1 AND 1000000 AND status IN ('OPEN','CONVERTED','REJECTED') AND version>=1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE purchase_order (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 supplier_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 status VARCHAR(10) NOT NULL DEFAULT 'DRAFT', expected_at DATE NOT NULL,
 payment_status VARCHAR(8) NOT NULL DEFAULT 'UNPAID', paid_twd BIGINT NOT NULL DEFAULT 0,
 created_by INT NOT NULL, approved_by INT NULL, approved_at DATETIME(6) NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), version INT NOT NULL DEFAULT 1,
 FOREIGN KEY(supplier_id) REFERENCES supplier(id), FOREIGN KEY(created_by) REFERENCES user(id), FOREIGN KEY(approved_by) REFERENCES user(id),
 CHECK(status IN ('DRAFT','SUBMITTED','APPROVED','PARTIAL','RECEIVED','CLOSED','CANCELLED') AND payment_status IN ('UNPAID','PARTIAL','PAID') AND paid_twd>=0 AND version>=1),
 CHECK(approved_by IS NULL OR approved_by<>created_by), INDEX ix_purchase_open(status,expected_at)
) ENGINE=InnoDB;
ALTER TABLE purchase_request ADD FOREIGN KEY(po_id) REFERENCES purchase_order(id);
CREATE TABLE purchase_order_line (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 po_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 sku_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, qty INT NOT NULL, unit_cost BIGINT NOT NULL,
 received INT NOT NULL DEFAULT 0, accepted INT NOT NULL DEFAULT 0, defective INT NOT NULL DEFAULT 0, short INT NOT NULL DEFAULT 0, returned INT NOT NULL DEFAULT 0,
 preorder_batch_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 FOREIGN KEY(po_id) REFERENCES purchase_order(id), FOREIGN KEY(sku_id) REFERENCES catalog_sku(id), FOREIGN KEY(preorder_batch_id) REFERENCES preorder_batch(id),
 UNIQUE(po_id,sku_id),
 CHECK(qty BETWEEN 1 AND 1000000 AND unit_cost BETWEEN 0 AND 100000000 AND received=accepted+defective AND accepted>=0 AND defective>=0 AND short>=0 AND received+short<=qty AND returned BETWEEN 0 AND received)
) ENGINE=InnoDB;
CREATE TABLE purchase_order_event (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 po_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE, actor_id INT NOT NULL,
 action VARCHAR(32) NOT NULL, before_snapshot JSON NULL, after_snapshot JSON NOT NULL, note VARCHAR(500) NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(po_id) REFERENCES purchase_order(id), FOREIGN KEY(actor_id) REFERENCES user(id), INDEX ix_po_event(po_id,created_at,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE goods_receipt (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 po_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 warehouse_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE, actor_id INT NOT NULL,
 note VARCHAR(500) NOT NULL, created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(po_id) REFERENCES purchase_order(id), FOREIGN KEY(warehouse_id) REFERENCES stock_warehouse(id), FOREIGN KEY(actor_id) REFERENCES user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE goods_receipt_line (
 receipt_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 po_line_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 location_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 accepted INT NOT NULL, defective INT NOT NULL, short INT NOT NULL,
 PRIMARY KEY(receipt_id,po_line_id), FOREIGN KEY(receipt_id) REFERENCES goods_receipt(id), FOREIGN KEY(po_line_id) REFERENCES purchase_order_line(id),
 FOREIGN KEY(location_id) REFERENCES stock_location(id), CHECK(accepted>=0 AND defective>=0 AND short>=0 AND accepted+defective+short>0)
) ENGINE=InnoDB;
CREATE TABLE stock_lot (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 sku_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 warehouse_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, location_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 received_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), qty_remaining INT NOT NULL,
 unit_cost BIGINT NULL, po_line_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 FOREIGN KEY(sku_id) REFERENCES catalog_sku(id), FOREIGN KEY(warehouse_id) REFERENCES stock_warehouse(id),
 FOREIGN KEY(location_id,warehouse_id) REFERENCES stock_location(id,warehouse_id), FOREIGN KEY(po_line_id) REFERENCES purchase_order_line(id),
 CHECK(qty_remaining>=0 AND (unit_cost IS NULL OR unit_cost>=0)), INDEX ix_stock_lot(sku_id,warehouse_id,received_at,id)
) ENGINE=InnoDB;
CREATE TABLE purchase_return (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 po_line_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 warehouse_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, location_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 qty INT NOT NULL, request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,
 actor_id INT NOT NULL, note VARCHAR(500) NOT NULL, created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(po_line_id) REFERENCES purchase_order_line(id), FOREIGN KEY(warehouse_id) REFERENCES stock_warehouse(id),
 FOREIGN KEY(location_id,warehouse_id) REFERENCES stock_location(id,warehouse_id), FOREIGN KEY(actor_id) REFERENCES user(id), CHECK(qty>0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE supplier_payment (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 po_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 amount BIGINT NOT NULL, paid_at DATETIME(6) NOT NULL, note VARCHAR(500) NOT NULL,
 request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE, actor_id INT NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 FOREIGN KEY(po_id) REFERENCES purchase_order(id), FOREIGN KEY(actor_id) REFERENCES user(id), CHECK(amount>0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE stocktake (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 warehouse_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, status VARCHAR(10) NOT NULL DEFAULT 'OPEN',
 created_by INT NOT NULL, created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), version INT NOT NULL DEFAULT 1,
 FOREIGN KEY(warehouse_id) REFERENCES stock_warehouse(id), FOREIGN KEY(created_by) REFERENCES user(id),
 CHECK(status IN ('OPEN','COUNTED','POSTED','CANCELLED') AND version>=1)
) ENGINE=InnoDB;
CREATE TABLE stocktake_line (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 stocktake_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 sku_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, location_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
 location_key VARCHAR(36) CHARACTER SET ascii COLLATE ascii_bin GENERATED ALWAYS AS (COALESCE(location_id,'')) STORED,
 system_qty INT NOT NULL, counted_qty INT NULL, posting_qty INT NULL, posted_delta INT NULL, intervening_movement BOOLEAN NOT NULL DEFAULT FALSE,
 FOREIGN KEY(stocktake_id) REFERENCES stocktake(id), FOREIGN KEY(sku_id) REFERENCES catalog_sku(id), FOREIGN KEY(location_id) REFERENCES stock_location(id),
 UNIQUE(stocktake_id,sku_id,location_key), CHECK(system_qty>=0 AND (counted_qty IS NULL OR counted_qty>=0))
) ENGINE=InnoDB;
-- Single global P3 command namespace across ALL inventory and purchasing writes; immutable result snapshots.
CREATE TABLE stock_command (
 request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 actor_id INT NOT NULL, action VARCHAR(64) NOT NULL, fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 target_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, input_json JSON NOT NULL, result_json JSON NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6), FOREIGN KEY(actor_id) REFERENCES user(id), INDEX ix_stock_command(target_id,created_at)
) ENGINE=InnoDB;

-- Single-segment detail routes never overlap another permission's static endpoint.
INSERT INTO permissions_backend(id,name,description,parent_id,level,url,method,admin_router,code) VALUES
 (326,'倉庫列表','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/warehouses','GET',NULL,'stock.warehouses.list'),
 (327,'新增倉庫','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/warehouses','POST',NULL,'stock.warehouses.create'),
 (328,'編輯倉庫','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/warehouses/*','PUT',NULL,'stock.warehouses.update'),
 (329,'停用倉庫','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/warehouses/*','DELETE',NULL,'stock.warehouses.delete'),
 (330,'儲位列表','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/locations','GET',NULL,'stock.locations.list'),
 (331,'新增儲位','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/locations','POST',NULL,'stock.locations.create'),
 (332,'編輯儲位','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/locations/*','PUT',NULL,'stock.locations.update'),
 (333,'停用儲位','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/locations/*','DELETE',NULL,'stock.locations.delete'),
 (334,'多倉庫存','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/balances','GET','/admin/stock','stock.balances'),
 (335,'多倉異動','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/movements','GET',NULL,'stock.movements'),
 (336,'啟用款式多倉','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/initializations','POST',NULL,'stock.initialize'),
 (337,'庫存調撥','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/transfers','POST',NULL,'stock.transfers'),
 (338,'隔離庫存','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/quarantine','POST',NULL,'stock.quarantine'),
 (339,'解除隔離','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/release','POST',NULL,'stock.release'),
 (340,'報廢庫存','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/scrap','POST',NULL,'stock.scrap'),
 (341,'庫存政策管理','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/policies/*','PUT',NULL,'stock.policies.update'),
 (342,'低庫存採購建議','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/low-stock','GET',NULL,'stock.low-stock'),
 (343,'盤點單列表','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/stocktakes','GET','/admin/stocktakes','stock.stocktakes.list'),
 (344,'盤點單詳情','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/stocktakes/*','GET',NULL,'stock.stocktakes.detail'),
 (345,'建立盤點單','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/stocktakes','POST',NULL,'stock.stocktakes.create'),
 (346,'填寫盤點數','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/stocktakes/*/lines','PUT',NULL,'stock.stocktakes.lines'),
 (347,'完成盤點','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/stocktakes/*/count','POST',NULL,'stock.stocktakes.count'),
 (348,'盤點過帳','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/stocktakes/*/post','POST',NULL,'stock.stocktakes.post'),
 (349,'取消盤點','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/stocktakes/*/cancel','POST',NULL,'stock.stocktakes.cancel'),
 (350,'庫齡報表','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/reports/aging','GET','/admin/stock-reports','stock.reports.aging'),
 (351,'滯銷品報表','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/reports/slow-moving','GET',NULL,'stock.reports.slow-moving'),
 (352,'庫存週轉報表','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/reports/turnover','GET',NULL,'stock.reports.turnover'),
 (353,'商品毛利報表','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/reports/margin','GET',NULL,'stock.reports.margin'),
 (354,'供應商列表','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/suppliers','GET','/admin/suppliers','purchasing.suppliers.list'),
 (355,'供應商詳情','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/suppliers/*','GET',NULL,'purchasing.suppliers.detail'),
 (356,'新增供應商','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/suppliers','POST',NULL,'purchasing.suppliers.create'),
 (357,'編輯供應商','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/suppliers/*','PUT',NULL,'purchasing.suppliers.update'),
 (358,'停用供應商','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/suppliers/*','DELETE',NULL,'purchasing.suppliers.delete'),
 (359,'供應商統計','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/suppliers/*/stats','GET',NULL,'purchasing.suppliers.stats'),
 (360,'供應品項列表','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/supplier-items/*','GET',NULL,'purchasing.items.list'),
 (361,'編輯供應品項','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/supplier-items/*','PUT',NULL,'purchasing.items.update'),
 (362,'停用供應品項','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/supplier-items/*/*','DELETE',NULL,'purchasing.items.delete'),
 (363,'採購單列表','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/orders','GET','/admin/purchasing','purchasing.orders.list'),
 (364,'採購單詳情','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/orders/*','GET',NULL,'purchasing.orders.detail'),
 (365,'建立採購單','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/orders','POST',NULL,'purchasing.orders.create'),
 (366,'編輯採購單','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/orders/*','PUT',NULL,'purchasing.orders.update'),
 (367,'送審採購單','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/orders/*/submit','POST',NULL,'purchasing.orders.submit'),
 (368,'審核採購單','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/orders/*/approve','POST',NULL,'purchasing.orders.approve'),
 (369,'取消採購單','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/orders/*/cancel','POST',NULL,'purchasing.orders.cancel'),
 (370,'採購結案','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/orders/*/close','POST',NULL,'purchasing.orders.close'),
 (371,'採購變更歷程','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/order-history/*','GET',NULL,'purchasing.orders.history'),
 (372,'未到貨追蹤','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/open-lines','GET',NULL,'purchasing.open-lines'),
 (373,'收貨單列表','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/receipts','GET',NULL,'purchasing.receipts.list'),
 (374,'收貨單詳情','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/receipts/*','GET',NULL,'purchasing.receipts.detail'),
 (375,'分批收貨','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/receipts','POST',NULL,'purchasing.receipts.create'),
 (376,'採購退貨','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/returns','POST',NULL,'purchasing.returns.create'),
 (377,'供應商付款紀錄','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/payments','POST',NULL,'purchasing.payments.create'),
 (378,'採購需求列表','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/requests','GET',NULL,'purchasing.requests.list'),
 (379,'建立採購需求','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/requests','POST',NULL,'purchasing.requests.create'),
 (380,'拒絕採購需求','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/requests/*/reject','POST',NULL,'purchasing.requests.reject'),
 (381,'需求轉採購單','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/purchasing/requests/*/convert','POST',NULL,'purchasing.requests.convert'),
 (382,'庫存報表匯出','Commerce V3 供應商／採購／多倉',NULL,1,'/api/admin/inventory/report-exports/*','GET',NULL,'stock.reports.export');
INSERT INTO role_permission(role_id,permission_id) SELECT 1,id FROM permissions_backend WHERE id BETWEEN 326 AND 382;
INSERT INTO role_permission(role_id,permission_id) SELECT 2,id FROM permissions_backend WHERE id IN (326,330,334,335,342,343,344,346,347,350,351,352,353,354,355,359,360,363,364,371,372,373,374,378,382);
 
