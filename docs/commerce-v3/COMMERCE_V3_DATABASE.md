# Commerce V3 資料庫變更

V1–V34 不修改。每個 migration 都放在受保護路徑 `src/main/resources/db/demo-migration`，需要作者受控切換：暫停 CD → 備份 → 隔離副本試套 → merge／發布 → 套用正式 → 恢復 CD。

## V35 促銷與優惠券

```mermaid
erDiagram
  promotion ||--o{ promotion_code : has
  promotion ||--o{ customer_coupon : issues
  promotion ||--o{ promotion_redemption : used_by
  promotion ||--o{ promotion_audit : audited
  customer ||--o{ customer_coupon : holds
  checkout_group ||--o{ promotion_redemption : applies
  customer_coupon |o--o| promotion_redemption : spent_in
  promotion_redemption ||--o{ order_discount_line : allocates
  order_discount_line }o--|| customer_order : "order_kind=STOCK"
  order_discount_line }o--|| preorder_order : "order_kind=PREORDER"
```

| 物件 | 類型 | 相容性 |
|---|---|---|
| `promotion`、`promotion_code`、`customer_coupon`、`promotion_redemption`、`order_discount_line`、`promotion_audit` | 新表 | 舊版程式不讀 |
| `checkout_group.discount_twd` | 新欄位 BIGINT NOT NULL DEFAULT 0 | 舊版寫入預設為 0 |
| `customer_order.discount_twd`＋`ck_order_discount` | 新欄位＋CHECK（0，或 1 到小計＋運費−1） | 舊版寫入 0，合法 |
| `preorder_order.discount_twd`＋`ck_preorder_order_discount` | 同上 | 同上 |
| `preorder_order`：刪除 `ck_preorder_order_terms`，新增 `ck_preorder_order_terms_v35` | CHECK 改寫：deposit＋balance＝小計＋運費−折扣 | discount=0 時與 V22 規則相同，舊資料與舊版寫入都合法 |
| `permissions_backend` 286–294、`role_permission` | 權限資料（INSERT） | 舊版不使用；**會寫入正式 DB 的權限表**，與 V30 的作法相同，PR 會註明 |

### 回退風險與部署順序

舊版程式（main）不認得折扣：付款與退款金額都用「小計＋運費」計算，也沒有使用紀錄的生命週期處理。只要正式環境出現含折扣的訂單，回退到舊版就不安全。這個風險由 Codex 審查指出。

因此新增促銷總開關 `shop.promotions.enabled`（環境變數 `SHOP_PROMOTIONS_ENABLED`），**預設關閉**。關閉時：
- 不計算折扣，也不能領券。
- 帶優惠碼的下單會回 409。
- 公開活動列表是空的。

結果是關閉期間不會產生任何含折扣的訂單（測試：`PromotionDisabledIntegrationTest`）。

部署分兩步：
1. 受控切換 V35，部署新版，**開關維持關閉**。這一版會正確處理折扣，成為之後的回退基準；回退到 main 只在這一步內安全。
2. 確認穩定後再設 `SHOP_PROMOTIONS_ENABLED=true`。之後只回退到第 1 步的版本，不再回到 main。

### 驗證

- **空 DB**：測試環境的 Flyway 套用 V1–V35，`PromotionIntegrationTest` 通過。
- **測試 DB 的事故（已處理）**：
  - V35 第一次在隔離測試 DB（figura-prodtest，本機）失敗：`customer_coupon.status` 欄位長度不足以放預設值 `AVAILABLE`。
  - MySQL 的 DDL 無法回滾，殘留了兩張表。
  - 已在該測試 DB 刪除殘留表與失敗的 history 列，修正 migration 後重新套用成功。
  - 正式與沙盒環境從未套用過失敗版本。

## V37 財務對帳、模擬發票、出貨批次（Phase 9）

分支 `feat/v3-finance` 疊在 P1／P2 上。新增 `V37__finance_invoices_fulfillment_batches.sql`，V1–V36 不修改。**受保護路徑，有 schema 與權限資料變更；需作者在伺服器完成受控切換後才能合併，不走一般自動 CD。** 本輪未連資料庫、未套 migration、未提交或推送。

| 物件 | 用途與約束 | 舊版相容性 |
|---|---|---|
| `recon_batch`、`recon_item` | 期間起含迄不含；SUCCEEDED 付款快照；每批交易編號唯一；一次對帳單匯入；批次及差異列各有版本 | 僅新增表，舊版不讀寫 |
| `recon_audit` | 域內全域 requestId，actor／action／fingerprint 與前後版本 | 同上 |
| `customer_invoice_profile` | 每位顧客一筆；PERSONAL／COMPANY／DONATION；版本從 1 起，尚未儲存的 GET 為 0 | 同上 |
| `invoice`、`invoice_allowance` | 每張 STOCK／PREORDER 訂單最多一張；買受人快照；整數 TWD；ISSUED／VOIDED；累計折讓受交易內發票鎖及金額 CHECK 保護 | 同上 |
| `mock_invoice_sequence` | 交易內鎖定序號產生 `MK`＋8 位數；與發票一同提交／回滾 | 同上；不是政府字軌或號碼 |
| `invoice_audit` | 員工與 SYSTEM 生命週期共用全域 requestId；不可經 API 修改歷史 | 同上 |
| `ship_batch`、`ship_batch_item` | OPEN → PICKING → SHIPPED／CANCELLED；generated column 唯一索引限制一張 shipment 只能屬於一個未結束批次；結束只清 active，保留歷史 | 同上；不修改 shipment 結構 |
| `shipment_exception`、`ship_batch_audit` | 物流例外的原因、版本、處理人；批次與例外共用全域 requestId | 同上 |
| `permissions_backend` 303–325、`role_permission` | 23 個獨立 URL／method 權限，role 1 全部，role 2 唯讀與揀貨；批次 SHIPPED 同時需要既有 `shipments.ship.mock` | 新增權限資料會寫入正式 DB，必須受控處理 |

### 開關、鎖序與模擬界線

- `shop.finance.enabled` 與 `shop.invoices.auto-issue` 都在程式中預設 false；對應環境變數為 `SHOP_FINANCE_ENABLED`、`SHOP_INVOICES_AUTO_ISSUE`。finance 控制對帳、設定檔及發票寫入，auto-issue 另控制自動開立。批次、揀貨不依賴 finance；SHIPPED 仍受既有 `shop.fulfillment.mock-enabled` 控制。
- 所有員工寫入：即時 `FulfillmentMapper.lockActor`／`lockPermission` → 業務鎖 → audit，同交易；同 UUID、內容、actor 重播，內容變更或版本衝突 409。新增操作初次建立無既有版本；close／void／allowance／resolve／status 都必帶 `expectedVersion`。建立物流例外的 `expectedVersion` 指 shipment 版本，解決例外則指 exception 版本。
- 發票人工操作：員工／授權 → customer →（預購 batch）→ order → invoice。設定檔寫入先鎖本人 customer。付款／退款 hook 在原交易已有 customer／order 等鎖後進入，provider 只有本地 Mock，無外部 I/O。
- 現貨付款成功與預購 FULL／BALANCE 成功後開立；DEPOSIT 不開。金額取 `subtotal_twd + shipping_twd - discount_twd`，不從顧客請求取金額。稅額整數 HALF_UP：總額×5／105。
- 整筆退款於開立當月作廢、跨月折讓。若員工已作部分折讓，退款僅補剩餘可折讓額，累計不超過發票總額；已作廢或全額折讓不重複處理。退款 hook 記 `refund_processed`，不刪原發票或付款證據。
- 批次先鎖整批 ID 排序的 customer → 現貨 order → 預購 batch → 預購 order → shipment → ship_batch，再逐張呼叫既有 `ShipmentService.command(SHIP)`，保持 hold、review、退貨、尾款、到貨及運費檢查與原稽核／通知；任一失敗整批回滾。未付款或暫存中的 shipment 不可建立批次。
- 所有模擬財務資料帶 `mock=true` 與「模擬」標籤。HTML 每張標籤均有「模擬物流標籤，非真實託運單」標題及浮水印、收件文字 HTML escape、no-store／CSP。發票號碼不使用真實政府格式，不提供政府憑證或條碼。

### 輸入與對帳規則

- CSV 固定 header `transaction_id,amount_twd,fee_twd,settled_at`；最多 5,000 筆資料列、1,048,576 UTF-8 bytes，支援帶引號的單行欄位，不接受重複交易、額外欄位、非整數、負數、手續費大於金額或無時區時間。格式錯誤附行號，全部回滾；settled_at 必須位於批次期間。
- 一個批次只匯入一次；重試原 UUID／原 CSV 可重播。需要替換對帳單時新建批次，保留原快照與處理證據。未匯入不能解決差異或 close；未處理差異阻擋 close。resolve 也遞增父批次版本，close 前須重讀。
- MATCHED 比較總額，不把手續費先扣除。匯出每格 CSV quote，`= + - @`（含前導空白）及控制字元起頭加單引號。
- summary 分 MOCK、ECPAY_TEST、REAL；既有 ECPAY 僅 stage，因此歸 ECPAY_TEST，REAL 固定 0。手續費取 CLOSED 批次，重疊期間每 provider／transaction 只算一次（MAX），不因重複批次放大。
- 統編依財政部自 2023-04-01 啟用的新版檢查碼（整除 5，含第 7 碼為 7 的特例），不是企業存在性查詢：[財政資訊中心公告](https://www.fia.gov.tw/singlehtml/3?cntId=c4d9cff38c8642ef8872774ee9987283)。手機條碼、自然人憑證、捐贈碼依 §3 格式；MEMBER 僅可用本人顧客 ID；公司／捐贈不可混填個人載具。

### 本輪驗證與待驗

- JDK 21.0.13，使用 repo 內既有離線快取 `-Dmaven.repo.local=work/maven-repository`：`mvn -q -o compile` 通過；指定 `*Invoice*Test,*Recon*Test` 單元測試通過（14 項）。預設使用者 Maven 快取缺 Spring Boot parent，第一次指令失敗，未下載新依賴。
- 新增 `ReconciliationIntegrationTest`（2）、`FinanceInvoiceIntegrationTest`（5）、`FinanceInvoiceManualIntegrationTest`（1）、`FulfillmentBatchIntegrationTest`（3），共 11 項整合測試已編譯，沒有 `SHOP_MYSQL_INTEGRATION` 時略過。涵蓋比對四狀態、resolve／close、auto／manual issue、設定檔驗證、付款及退款 provider 故障回滾、當月作廢／跨月折讓、預購尾款、版本／冪等／權限、批次揀貨／標籤／原流程出貨／整批回滾／例外解決。
- **未實測**：隔離 MySQL 套 V37、以上 11 項整合案例、瀏覽器及列印、伺服器受控切換／回退。依本輪要求不跑 Docker、不連任何 DB、不 commit。審查者須在隔離空 DB 跑整合測試後再判定 P9 驗收。