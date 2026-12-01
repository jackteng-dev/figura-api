# Commerce V3 API 契約

所有路徑都在 `/figura/api` 之下。
- 顧客端：網站走 `/customer/...`（Cookie＋CSRF），App 走 `/mobile/customer/...`（Bearer），兩邊內容相同。
- 員工端：走 `/admin/...`，受 URL 權限控管，寫入時另外即時核對授權。
- 回應格式沿用 `Result{code,message,data}`。
- 金額一律是整數新台幣（TWD）。

---

## §1 促銷與優惠券（Phase 1，V35）

### 1.1 名詞

| 名詞 | 說明 |
|---|---|
| 活動（promotion） | 折扣規則＋期間＋限制。`kind`：`AMOUNT_OFF` 固定折抵、`PERCENT_OFF` 百分比、`TIERED` 階梯滿額折、`FREE_SHIPPING` 免運、`MULTI_BUY` 多件折扣、`BUY_X_GET_Y` 買 X 送 Y、`BUNDLE` 組合、`SALE_PRICE` 限時特價 |
| 取得方式（triggerMode） | `AUTO` 自動套用；`CODE` 輸入優惠碼；`CLAIM` 會員領券（或員工發放） |
| 對象（audience） | `ALL`；`NEW_MEMBER`（從未有已付款訂單）；`BIRTHDAY`／`TIER` 在 Phase 2 會員等級上線前不能建立 |
| 適用範圍（scope） | `ALL`／`STOCK`（現貨）／`PREORDER`（預購） |
| 指定對象（targets） | 商品、SKU、品牌、作品、分類。全部留空代表全站適用；排除清單優先 |
| 使用紀錄（redemption） | `RESERVED`（下單保留）→ `CONSUMED`（任一子單付款成功）；整組結帳都未付款關閉時改為 `RELEASED` |

### 1.2 計算規則（伺服器端，`PromotionEngine`）

1. 只有沒有問題的購物車品項會參與計算；運費沿用 V2 規則（依配送方式、包裹、免運門檻）。
2. **候選活動**：期間內 `ACTIVE` 的 AUTO 活動（最多 50 個）、顧客輸入的優惠碼、顧客選的本人可用會員券。
3. **資格**：檢查對象、總次數（`usedCount < totalLimit`）、預算（`usedTwd < budgetTwd`）、每人次數（未釋放的使用紀錄數）。
4. **商品折扣**：
   - 不可疊加的活動各自單獨試算，取最優的一個（方案 A）。
   - 可疊加的活動依 `priority`（小者先）在折後金額上依序套用（方案 B）。
   - 兩個方案取折抵較多者；同額時取方案 A。
5. **運費折扣**：`FREE_SHIPPING` 類只取折抵最多的一個。條件是這筆運費涵蓋的子單裡有適用商品；合併寄送時，運費記在承運子單，涵蓋全部子單。
6. **上限**：
   - 每張子單應付至少 1 元。
   - 訂金制預購只折尾款，訂金不變，尾款至少 1 元。
   - 商品折扣不會折到運費；運費只由免運類活動折抵。
7. **分攤**：
   - 先依各子單的適用金額比例分到子單，容量是 min(適用金額, 子單剩餘可折額度)；超出容量的部分分給其他子單，仍分不完就減少折扣。
   - 再依品項金額比例分到品項。
   - 尾差用最大餘數法處理，同餘數時依輸入順序。
   - `SALE_PRICE` 只分到有特價的 SKU。
8. **其他類型細節**：
   - `MULTI_BUY` 以適用件數對照級距（`threshold`＝件數、`value`＝百分比）。
   - `BUY_X_GET_Y` 每 (X+Y) 件送最便宜的 Y 件。
   - `BUNDLE` 以組合內各商品件數的最小值決定次數。
   - `TIERED` 的 `threshold`／`value` 是金額。

### 1.3 結帳整合

- `GET /customer/checkout/quote?shippingMethod=&deliveryStrategy=&couponCodes=A&couponCodes=B&couponIds=<uuid>`
  - 優惠碼與會員券各最多 3 個，不分大小寫。
  - 回應新增 `discountTwd`、`promotions{applied[],rejected[],discountTwd}`；每個 group 新增 `discountTwd`。
  - `totalTwd`、`payNowTwd`、`payLaterTwd` 都已扣折扣。
  - `rejected[].reason` 是顧客可讀的原因，例如「優惠碼不存在」「未達最低消費 NT$ 1000」「與其他優惠不可併用，已套用折抵較多的組合」。
- `POST /customer/checkout` 新增選填欄位 `couponCodes[]`、`couponIds[]`。
  - 優惠內容納入 fingerprint；舊客戶端不送這兩個欄位時，fingerprint 不變。
  - 顧客要求的優惠碼或券無效（不只是「不可併用沒被選上」）時回 409；伺服器不會默默放棄折扣。
  - `expectedTotalTwd` 必須等於含折扣的總額，否則回 409。
  - 交易內先建立子單，再依 ID 排序鎖定促銷，重新核對名額、預算與每人次數；不符就 409，整筆回滾。
- **子單**：
  - `customer_order.discount_twd`、`preorder_order.discount_twd`。
  - 訂單 View 新增 `discountTwd`；`totalTwd = subtotal + shipping − discount`；付款金額等於 `totalTwd`（訂金制依階段計算）。
- **直接購買與直接預購**：本階段不支援優惠，固定以原價和免運下單。要用優惠請走購物車結帳；畫面需提示這一點，並列入 PROGRESS 待辦。

### 1.4 生命週期

| 事件 | 處理（與事件同一個交易） |
|---|---|
| 子單首次付款成功（現貨 `PAID`、預購全額或訂金） | 使用紀錄 `RESERVED→CONSUMED`，會員券 `RESERVED→USED` |
| 子單取消或逾期（未付款） | 整組結帳的子單都未付款關閉時 → 改為 `RELEASED`：名額與預算歸還、會員券回到 `AVAILABLE`。否則只回沖這張子單的分攤（`reversed_twd` 增加、預算歸還） |
| 子單整筆退款（現貨退款、已出貨退貨退款、預購退款） | 回沖這張子單的分攤（預算歸還）。名額不歸還，會員券不重發 |

`order_discount_line.reversed_at` 保證每張子單只回沖一次。部分退款（未來）時，以品項的分攤金額計算該品項的淨額。

### 1.5 顧客端

| 方法 | 路徑 | 說明 |
|---|---|---|
| GET | `/catalog/promotions` | 公開，不需登入；列出期間內的 AUTO／CLAIM 活動（不含預算或使用量），附 `soldOut` |
| GET | `/customer/promotions` | 同上，另附本人的 `claimed` |
| POST | `/customer/promotions/{id}/claim` `{requestId}` | 領券：每人每活動一張，已領過就回原券；受 `issueLimit` 限制。409 時回原因 |
| GET | `/customer/coupons` | 我的優惠券：`status` 為 AVAILABLE／RESERVED／USED／REVOKED／EXPIRED（過期是推導出來的），附 `usable` |
| GET | `/customer/order-discounts/{STOCK\|PREORDER}/{orderId}` | 本人訂單的折扣分攤（他人訂單回 404） |

### 1.6 員工端（權限 286–294）

| 方法 | 路徑 | 權限碼 | 說明 |
|---|---|---|---|
| GET | `/admin/promotions?status=` | promotions.list | 列表；`effectiveStatus` 為 DRAFT／SCHEDULED／ACTIVE／PAUSED／ENDED |
| GET | `/admin/promotions/{id}` | promotions.detail | 詳情＋統計（保留、使用、釋放、折扣、回沖、帶動的已付款訂單金額）＋稽核 |
| POST | `/admin/promotions` | promotions.create | 建立草稿；欄位見 `PromotionPayloads.Write`；CODE 類要同時給 `codes` |
| PUT | `/admin/promotions/{id}` | promotions.update | 只能改 DRAFT／PAUSED；需 `expectedVersion`；已啟用過的活動不能換類型或取得方式 |
| POST | `/admin/promotions/{id}/status` | promotions.status | DRAFT→ACTIVE、ACTIVE⇄PAUSED、→ENDED（結束後不能再啟用） |
| POST | `/admin/promotions/{id}/codes` | promotions.codes | 新增優惠碼（全站唯一，存成大寫） |
| POST | `/admin/promotions/{id}/grants` | promotions.grant | 發放 CLAIM 類優惠券給指定會員（每次最多 100 人）；同一 requestId 重送回原結果 |
| POST | `/admin/promotions/preview` | promotions.preview | 試算：以指定 SKU、數量與運費，對指定活動（不論狀態）或目前的 AUTO 活動計算；不寫入 |
| GET | `/admin/promotions/order-discounts/{kind}/{orderId}` | promotions.order-discounts | 訂單折扣明細 |

- **授權**：管理員（role 1）擁有全部權限；一般員工（role 2）只有列表、詳情、試算與訂單折扣明細。
- **冪等**：
  - 所有寫入都帶 `requestId`，存在 `promotion_audit` 作全域冪等。
  - 同 ID 同內容回 `replayed=true`；同 ID 不同內容回 409。
  - 版本不符回 409。
- **驗證**：
  - 未知欄位回 400。
  - 階梯級距必須遞增，而且折抵小於門檻。
  - 多件折扣：件數 2–100、折扣 1–99%。
  - 特價必須低於原價，而且只能用 AUTO。
  - 活動期間最長兩年。

### 1.7 並發與上鎖順序

- **結帳**：顧客 → 主檔 guard → 商品 → 批次 → 促銷（ID 排序）→ 會員券。
- **取消／逾期**：顧客 →（批次）→ 訂單 → 使用紀錄 → 促銷 → 會員券。
- **退款**：員工／授權 → 顧客 → 訂單 → 付款 → 庫存 → 使用紀錄 → 促銷。
- **員工寫入**：員工／授權 → 促銷。領券：顧客 → 促銷。

促銷永遠最後鎖，所以不會和既有寫入者反向等待。

測試 `PromotionIntegrationTest.lastRedemptionIsGrantedToExactlyOneConcurrentCheckout`：`totalLimit=1` 時，4 個並發結帳只有 1 個成功，其餘都回 409。

---

## §2 會員等級、點數、購物金（Phase 2，V36）

總開關 `shop.loyalty.enabled`（環境變數 `SHOP_LOYALTY_ENABLED`）預設關閉。關閉時：
- 餘額、可用點數都回 0；結帳使用點數或購物金會被拒絕。
- 不會入帳。
- 員工仍可設定等級與人工調整。

部署理由與促銷相同，也分兩步。每日排程另有開關 `shop.loyalty.job-enabled`，預設關閉。

### 2.1 規則
- **點數**：
  - 1 點折 1 元。每筆付款成功時（現貨全額、預購全額／訂金／尾款）依**目前等級**的 `pointRateBp`（每萬元回饋點數，100＝1%）入帳，計算基礎是該筆付款的實付金額。
  - 入帳點數 365 天後到期（`shop.loyalty.points-valid-days`）；扣點時從最早到期的開始扣。已到期但排程尚未處理的點數不能使用：報價只計未到期部分，扣點前先轉為 `EXPIRE`。
  - 取消或退款歸還的點數，另給 90 天效期（`restored-points-valid-days`）。
- **購物金**：不會到期，不能儲值、提領或轉讓，只用於回饋、補償與退款模擬。
- **等級**：
  - 依近 365 天的淨消費（成功付款減退款）計算。
  - 每次付款會先把這筆金額計入、立即評估升級，再用新等級的回饋比例入帳；升級後效期 365 天。
  - 降級只在效期到期後，由每日排程處理。
  - 若沒有任何等級門檻為 0，未達門檻的會員就是「未分級」，回饋比例為 0。
- **結帳折抵**：
  - 點數、購物金在促銷之後套用，先扣點數再扣購物金。
  - 每張子單仍至少要付 1 元；訂金制只折尾款。
  - 依各子單剩餘的可折額度按比例分配。
  - 報價時，超過餘額或可折額度的部分會自動減到可用量；下單時 `pointsToUse`／`creditToUse` 必須與報價的 `pointsTwd`／`creditTwd` 相同，否則回 409。
  - 子單的 `discount_twd`＝促銷＋點數＋購物金（非現金折抵的合計），各項組成另記在 `order_discount_line` 與 `order_tender_line`。
- **生命週期**：
  - 子單未付款就關閉時，歸還該子單使用的點數與購物金（`RELEASE`）。
  - 整筆退款時，歸還使用的點數與購物金（`RESTORE`），並收回這張子單入帳的點數（`CLAWBACK`）；餘額不足就只收回到 0。收回結果（要求、實收）一律寫入 `loyalty_clawback`，包括完全收不回的情況；收回不受總開關影響。
  - 每張子單最多處理一次。
- **生日**：
  - 顧客只能設定一次，之後由員工更正。
  - 生日當月由排程依等級的 `birthdayPoints` 發放，每年一次。
  - 促銷對象 `BIRTHDAY`＝當月壽星。
- **推薦**：
  - 被推薦人須在註冊 30 天內、首次付款前填寫推薦碼，只能填一次，也不能用自己的碼。
  - 被推薦人首次付款成功時得 `referee-points`（預設 50）；推薦人的 `referrer-points`（預設 100）由每日排程在獨立交易發放（避免付款交易鎖另一位顧客），各只發一次。
- **促銷對象 `TIER`**：建立時須帶 `tierIds`（存在 rules 中），只有目前等級在清單內的會員適用。

### 2.2 顧客端（`/customer` 與 `/mobile/customer`）
| 方法 | 路徑 | 說明 |
|---|---|---|
| GET | `/customer/loyalty` | 總覽：等級、下一級與差額、效期、點數餘額、30 天內到期點數、購物金、生日、推薦碼、能否填推薦碼 |
| GET | `/customer/loyalty/entries?account=POINTS\|CREDIT&page=&pageSize=` | 點數或購物金明細，`pageSize` 不超過 50 |
| PUT | `/customer/birthday` `{birthday:"YYYY-MM-DD"}` | 只能設定一次；之後再設定回 409 |
| GET | `/customer/referral` | 本人推薦碼，沒有時自動產生 |
| POST | `/customer/referral` `{code}` | 填寫推薦碼 |
| GET | `/customer/order-tenders/{STOCK\|PREORDER}/{orderId}` | 本人訂單使用的點數與購物金 |
| GET | `/customer/checkout/quote?...&pointsToUse=&creditToUse=` | 報價新增 `pointsTwd`、`creditTwd`、`pointsBalance`、`creditBalance`；每個 group 新增 `pointsTwd`、`creditTwd` |
| POST | `/customer/checkout` | 新增 `pointsToUse`、`creditToUse` |

### 2.3 員工端（權限 295–302）
| 方法 | 路徑 | 權限碼 |
|---|---|---|
| GET | `/admin/members?q=&tierId=&page=&pageSize=` | members.list |
| GET | `/admin/member-segments` | members.segments（獨立路徑，避免被 `/admin/members/*` 的詳情權限涵蓋） |
| GET | `/admin/members/{id}` | members.detail（含點數與購物金明細、等級歷程） |
| POST | `/admin/members/{id}/adjustments` `{requestId,account,delta,reason}` | members.adjust（原因必填；requestId 全域保留在 `loyalty_command`，同編號不同會員／內容／員工回 409；不可扣成負數；單次上限 ±1,000,000） |
| PUT | `/admin/members/{id}/birthday` `{birthday}` | members.birthday |
| GET／POST／PUT | `/admin/member-tiers`（POST）、`/admin/member-tiers/{id}`（PUT，需 `expectedVersion`） | tiers.list／create／update |

一般員工（role 2）只有列表、詳情、等級檢視與分群統計。

### 2.4 上鎖順序
- 結帳：顧客 → … → 促銷 → 會員帳戶。
- 人工調整：員工／授權 → 顧客 → 帳戶。
- 推薦：依 ID 排序鎖兩位顧客。
- 排程：顧客 → 帳戶 → 點數 bucket。

---

## §3 財務對帳、電子發票（模擬）、出貨作業（Phase 9，V37）

原則：
- 不串接真實金流、發票或物流。Provider 一律以介面加 Mock 實作。
- 模擬資料在 API、畫面與匯出檔中都要明確標示「模擬」。產生的文件不可冒充政府核發的電子發票。
- 開關：
  - `shop.finance.enabled`：預設 false，控制對帳與發票的寫入。
  - `shop.invoices.auto-issue`：預設 false，控制付款成功時自動開立模擬發票。
  - 出貨批次與揀貨不受開關影響，只要求員工權限。
- 員工寫入規則同 §1：每次寫入帶全域 `requestId`、版本核對、即時檢查授權與稽核。上鎖順序依序是員工／授權 → 業務資料。

### 3.1 金流對帳
- 資料表：
  - `recon_batch`：id、provider（MOCK／ECPAY_TEST）、期間、狀態（DRAFT／CLOSED）、筆數與金額統計、建立者、version。
  - `recon_item`：batch、來源（STOCK／PREORDER）、payment_id、order_id、transaction_id、系統金額、對帳單金額、手續費、狀態（MATCHED／AMOUNT_MISMATCH／MISSING_IN_STATEMENT／MISSING_IN_SYSTEM）、處理結果（OPEN／RESOLVED，附原因與處理人）。
- `POST /admin/finance/recon-batches {requestId, provider, from, to}`：建立批次，帶入期間內所有 SUCCEEDED 付款（現貨與預購），作為系統端資料。
- `POST /admin/finance/recon-batches/{id}/statement {requestId, expectedVersion, csv}`：
  - 匯入模擬對帳單。CSV 欄位依序為 transaction_id、amount_twd、fee_twd、settled_at。
  - 上限 5,000 列、1 MB；格式錯誤的列回報行號，整批不寫入。
  - 依 transaction_id 比對後產生各列狀態。
- `POST /admin/finance/recon-items/{id}/resolve {requestId, expectedVersion, note}`：差異列標記為已處理，原因必填。
- `POST /admin/finance/recon-batches/{id}/close`：還有未處理的差異列時，不能結案。
- 唯讀：`GET` 批次列表與詳情、`GET /admin/finance/recon-batches/{id}/export.csv`。匯出時，以 `= + - @` 開頭的值加單引號前綴，防止公式注入。
- 報表：`GET /admin/finance/summary?from&to`，依 provider 分列收款、退款、手續費、淨額，模擬與真實分開。

### 3.2 電子發票（Mock Provider）
- `InvoiceProvider` 介面提供 issue／void／allowance；目前只有 `MockInvoiceProvider`。
  - 號碼格式為 `MK` 加 8 位數字，並標記 `mock=true`。
- 資料表：
  - `customer_invoice_profile`（每位顧客一筆）：type 為 PERSONAL／COMPANY／DONATION。
    - carrier_type：NONE／MOBILE（手機條碼）／CITIZEN（自然人憑證）／MEMBER（會員載具）。
    - 另有 carrier_id、tax_id（統編）、company_name、donation_code、version。
  - `invoice`：order_kind／order_id 唯一、customer、買受人快照、金額（含稅總額，稅額＝round(總額×5/105)）、number、status（ISSUED／VOIDED）、issued_at、void_reason、provider、mock。
  - `invoice_allowance`：發票的退貨折讓；金額加總不可超過發票金額。
- 驗證：
  - 統編必須通過財政部 8 碼檢查碼規則（含第 7 碼為 7 的特例）。
  - 手機條碼：`/` 加 7 碼 `[0-9A-Z+\-.]`。
  - 自然人憑證：2 個大寫英文字母加 14 位數字。
  - 捐贈碼：3–7 位數字。
- 顧客端：
  - `GET/PUT /customer/invoice-profile`，網站與 mobile 相同；PUT 需帶 expectedVersion。
  - `GET /customer/invoices`：本人的發票與折讓，資料標示「模擬」。
- 開立：
  - 訂單付款成功時，若 `auto-issue` 開啟，依當下設定檔快照開立。
  - 冪等：每張訂單只開一張；預購以全額付款或付清尾款的時點開立，訂金不另開。
  - 員工也可以 `POST /admin/finance/invoices/issue {requestId, orderKind, orderId}` 補開。
- 作廢與折讓：
  - 整筆退款時：發票開立的當月就作廢，跨月則開立全額折讓。
  - 員工可以 `POST /admin/finance/invoices/{id}/void|allowances`，原因必填。
- 唯讀：`GET /admin/finance/invoices?status&from&to&q`、`GET .../{id}`。

### 3.3 出貨作業
- 沿用 V23／V28 的 `shipment`，不另建配送主體。
- 資料表：
  - `ship_batch`：OPEN → PICKING → SHIPPED／CANCELLED，記錄建立者與 version。
  - `ship_batch_item`：shipment_id 唯一，同一出貨單只能在一個未結束的批次中。
  - `shipment_exception`：shipment、type（DAMAGED／LOST／RETURNED／ADDRESS／OTHER）、note、status（OPEN／RESOLVED）、處理人。
- API：
  - `POST /admin/fulfillment/batches {requestId, shipmentIds[]}`：只接受待出貨的出貨單，單次 1–200 張。
  - `GET /admin/fulfillment/batches/{id}/pick-list`：依 SKU 彙總的數量，以及每張出貨單的明細。
  - `GET /admin/fulfillment/batches/{id}/labels`：HTML 模擬標籤，每張都有「模擬物流標籤，非真實託運單」浮水印。
  - `POST /admin/fulfillment/batches/{id}/status {requestId, expectedVersion, status}`：批次改為 SHIPPED 時，對每張出貨單呼叫既有的出貨流程（測試物流 adapter），維持既有規則與稽核；任一張失敗就整批回滾。
  - 例外：`POST/GET /admin/fulfillment/exceptions`、`POST .../{id}/resolve`。
  - `GET /admin/fulfillment/batches/{id}/export.csv`：同樣做公式注入防護。
- 權限：303 起依序新增，管理員擁有全部；一般員工只有唯讀與揀貨清單。

---

## §4 供應商、採購、多倉進銷存（Phase 3，V38）

### 4.1 不變條件（最重要）
- **可售量的唯一來源**：仍然是 `sku_inventory`（quantity＝實體可售、reserved＝保留、available＝兩者之差）。既有的購物、付款、退款、預購流程完全不改語意。
- **多倉帳**：`stock_balance(sku, warehouse, location)` 記錄各倉、各儲位的實體數量。
  - 對每個已啟用多倉的 SKU，恆成立：Σ(SELLABLE 倉的 on_hand) ＝ `sku_inventory.quantity`。
  - QUARANTINE（隔離、瑕疵）與 SCRAP 倉的數量不計入可售量。
- **延遲初始化**（不在 migration 回填資料）：
  - SKU 第一次被多倉模組觸碰時，在同一個交易、同樣的鎖之下，建立預設倉 `MAIN`（若不存在），並寫入 `MAIN on_hand = sku_inventory.quantity`，同時記一筆 `INIT` 異動。
  - 沒被觸碰過的 SKU 完全維持舊行為。
- **既有流程的對應**：會改變 `sku_inventory.quantity` 的既有流程，對已初始化的 SKU 要同步調整「出貨倉」（設定 `shop.inventory.default-warehouse=MAIN`）的 on_hand，並記一筆異動，必須同一個交易。涵蓋的流程：
  - 付款扣庫（CONSUME）。
  - 退款或退貨回補（RETURN）。
  - 員工庫存調整（InventoryService）。

  出貨倉不足時（例如貨都已調到其他倉）回 409，要求先調撥。
- **新流程**：多倉模組的寫入（入庫、調撥、盤點、隔離、報廢）同時更新 `stock_balance`；改變可售量時也同步更新 `sku_inventory.quantity`（含版本）。
  - 可售量不能降到低於 `reserved`。
  - 上鎖順序：員工／授權 → 商品（ID 排序）→ sku_inventory → stock_balance（倉別、儲位排序）→ 單據。
- **私人倉庫不混用**：顧客的私人暫存倉庫（V28 的 `warehouse_item`）是另一個概念。新的表一律用 `stock_` 前綴，API 路徑用 `/admin/inventory/...`。

### 4.2 資料
- `stock_warehouse`：code、name、type（SELLABLE／QUARANTINE／SCRAP）、enabled、version。
- `stock_location`：warehouse、code、enabled。
- `stock_balance`：sku、warehouse、location（可為 NULL）、on_hand ≥ 0、version，(sku, warehouse, location) 唯一。
- `stock_movement`：不可修改。
  - 欄位：sku、from、to（倉與儲位）、qty、kind、ref、unit_cost、actor、request_id、created_at。
  - kind：INIT／RECEIVE／TRANSFER／COUNT_GAIN／COUNT_LOSS／QUARANTINE／RELEASE／SCRAP／SALE／RETURN／ADJUST／PURCHASE_RETURN。
- `stock_lot`：sku、warehouse、received_at、qty_remaining、unit_cost、po_line。用於庫齡、批次追蹤與 FIFO 報表。
- `sku_cost`：sku、avg_cost（移動加權平均，整數 TWD 四捨五入，另存分子與分母避免累積誤差）、basis_qty。
  - 入庫：(舊成本總額＋本次成本) ÷ (舊數量＋本次數量)。
  - 出庫不改變單價。
- `order_line_cost`：付款扣庫時寫入 order_kind、order_id、sku、qty、unit_cost 快照，作為銷貨成本與毛利的依據。
- `sku_stock_policy`：safety_stock、reorder_point、reorder_qty。
- 供應商與採購：
  - `supplier`：code、name、contact、phone、email、payment_terms、lead_days、enabled、version。
  - `supplier_item`：supplier、sku、supplier_sku、unit_cost、moq、lead_days。
  - `purchase_request`：sku、qty、reason、status（OPEN／CONVERTED／REJECTED）。
  - `purchase_order`：supplier、status（DRAFT→SUBMITTED→APPROVED→PARTIAL→RECEIVED→CLOSED；DRAFT 或 SUBMITTED 可 CANCELLED）、expected_at、payment_status（UNPAID／PARTIAL／PAID）、paid_twd、version。
  - `purchase_order_line`：sku、qty、unit_cost、received、accepted、defective、short、preorder_batch_id（可為 NULL，關聯預購批次）。
  - `purchase_order_event`：變更紀錄，記錄修改前後。
  - `goods_receipt`：po、warehouse、lines。每行的 accepted 進 SELLABLE 倉，defective 進 QUARANTINE 倉。
  - `purchase_return`：po_line、qty、從哪個倉扣。
  - `supplier_payment`：po、amount、paid_at、note。只是付款紀錄，不實際轉帳。
- 盤點：`stocktake` 綁一個倉，狀態 OPEN→COUNTED→POSTED／CANCELLED；`stocktake_line` 記錄 sku、location、system_qty（建立時的快照）、counted_qty。
  - 過帳時以「目前數量」與實盤數的差額產生 COUNT_GAIN 或 COUNT_LOSS。
  - 若期間有其他異動，以差額公式處理並在報表標示。
- 權限：從 326 起依序新增。管理員擁有全部權限；一般員工可唯讀、可盤點（填數量），不可過帳、審核或付款紀錄。

### 4.3 API（`/admin/inventory`、`/admin/purchasing`）
- **倉庫**：倉庫、儲位 CRUD；`GET balances?sku&warehouse`。
- **調撥**：`POST transfers {requestId, skuId, from, to, qty}`。
- **隔離、解除、報廢**：`POST quarantine|release|scrap`。
- **庫存政策與低庫存**：`PUT policies/{skuId}`；`GET low-stock`。
  - 低庫存條件：可售量 ≤ safety_stock 或 ≤ reorder_point。
  - 回傳建議採購量：max(reorder_qty, reorder_point − available − 在途數量)。
- **盤點**：建立；`PUT lines`（批次填數）；`POST count`；`POST post`（過帳）；`POST cancel`。
- **供應商**：CRUD 與供應品項；`GET suppliers/{id}/stats`：交期準時率、平均交期、瑕疵率、短缺率、採購金額。
- **採購**：
  - 需求單：建立、轉採購單、拒絕。
  - 採購單：建立、修改（DRAFT）、submit、approve（審核者不能是建立者）、cancel、close。
  - 收貨：`POST receipts`，支援分批。
  - 其他：退貨、付款紀錄、變更紀錄。
  - 未到貨追蹤：`GET purchasing/open-lines`，含逾期標記。
- **報表**：
  - `GET reports/aging`：依 stock_lot 分 0–30／31–90／91–180／>180 天。
  - `GET reports/slow-moving?days=`。
  - `GET reports/turnover?from&to`。
  - `GET reports/margin?from&to`：營收（實付金額；模擬交易與真實交易分欄，延續 V30 報表）、成本（order_line_cost）、毛利、毛利率，依商品、品牌、分類分列。
- **規則**：所有寫入都有全域 requestId 稽核、版本控制，未知欄位回 400；匯出 CSV 時防公式注入。

---

## §5 匯入匯出與報表（Phase 4，V39）

### 5.1 原則

- **匯入不開後門**：每一列都透過既有業務服務寫入（商品、庫存調整、供應品項、優惠碼），沿用原本的權限即時核對、上鎖順序、版本、稽核與錯誤訊息。匯入工作本身只負責解析、驗證、排程與記錄結果。
- **每列一筆獨立交易**：一列失敗不影響其他列；整份檔案不是原子操作，介面與文件都要清楚寫出這一點。
- **冪等**：每列的業務 requestId ＝ `UUID.nameUUIDFromBytes("figura-import:"+jobId+":"+rowNo)`。工作重啟、worker 重試都用同一個 ID，既有服務的重送規則保證不會重複寫入。
- **開關**：`shop.imports.enabled`（預設 false，關閉時所有匯入寫入 404「匯入功能尚未啟用」）、`shop.imports.worker-enabled`（預設 false）。匯出與報表是唯讀，不受開關影響。
- **免費**：XLSX 解析使用 Apache POI（Apache-2.0，Maven Central），不呼叫任何外部服務。

### 5.2 匯入類型

| type | 每列透過 | 必要欄位 | 去重鍵 |
|---|---|---|---|
| `INVENTORY_ADJUST` | `InventoryService.adjust`（人工調整） | skuCode, delta, reason, note | skuCode |
| `SKU_PRICE` | 既有 SKU 價格更新服務（只限 DRAFT 或允許改價的狀態，沿用原規則） | skuCode, priceTwd | skuCode |
| `SUPPLIER_ITEM` | `PurchasingService.item`（P3） | supplierCode, skuCode, unitCost, leadDays, enabled | supplierCode+skuCode |
| `PROMOTION_CODE` | `PromotionService` 新增優惠碼 | promotionId, code | code |

- 版本欄位不由檔案提供：worker 執行該列時讀取目前版本（`expectedVersion`），稽核記錄「匯入工作 jobId 第 N 列」。這代表匯入會覆寫期間的人工修改，因此**預覽與確認畫面必須顯示目前值與新值**，並在確認後才執行。
- 未來要加新類型，只能加一個 RowHandler，不能直接寫表。

### 5.3 流程與狀態

`UPLOADED → VALIDATED → QUEUED → RUNNING → COMPLETED | COMPLETED_WITH_ERRORS | CANCELLED`；`VALIDATED` 也可直接 `CANCELLED`。

1. **上傳**（`POST /admin/imports`，multipart：`file`、`type`、`requestId`）：
   - 限制 2 MB、5,000 列、40 欄、每格 1,000 字元。副檔名與內容都要檢查（CSV UTF-8／含 BOM；XLSX 以 POI 解析，只讀第一個工作表，拒絕巨集檔、外部連結、公式儲存格取快取值以外的計算）。POI 的 zip bomb 防護保持預設以上。
   - 檔案不落地到物件儲存；解析後只把每列正規化 JSON 存在 `import_row`，原始檔只保留 SHA-256。
   - 同步驗證（格式、必填、型別、在檔內重複、參照存在），得到 `VALIDATED`，每列 `VALID` 或 `INVALID`＋錯誤訊息。
   - 同一 type 的相同 SHA-256 在 30 天內已有 `COMPLETED*` 工作時，回應 `duplicateOfJobId`，確認時必須帶 `acknowledgeDuplicate=true`。
2. **預覽**（`GET /admin/imports/{id}`、`GET /admin/imports/{id}/rows?status=&page=`）：每列顯示目前值與新值（讀取當下的資料）。
3. **確認**（`POST /admin/imports/{id}/confirm`，`requestId`、`expectedVersion`、`acknowledgeDuplicate`）：只處理 `VALID` 列，狀態改為 `QUEUED`。確認者必須擁有該 type 對應的業務權限（例如 `INVENTORY_ADJUST` 需要庫存調整權限）。
4. **Worker**（`ImportJob`，排程每 5 秒，`SKIP LOCKED` 取一個 `QUEUED`／`RUNNING` 工作）：一次處理最多 100 列，每列獨立交易，用確認者身分呼叫業務服務（服務內仍即時核對確認者的權限，權限被收回就該列失敗）。列狀態 `DONE` 或 `FAILED`＋錯誤訊息（業務 409 訊息原樣保留）。全部處理完畢後依是否有失敗設定最終狀態。程序中斷後重啟，從 `PENDING` 列繼續；已送出但不知結果的列以同一 requestId 重送。
5. **取消**（`POST /admin/imports/{id}/cancel`）：`VALIDATED`／`QUEUED`／`RUNNING` 可取消；已完成的列不回滾，剩下的列改為 `SKIPPED`。
6. **錯誤列下載**（`GET /admin/imports/{id}/errors.csv`）：原始欄位＋錯誤訊息，套用公式注入防護。
7. **範本下載**（`GET /admin/imports/templates/{type}.csv`）。

### 5.4 匯出（唯讀，`GET /admin/exports/{kind}.csv`）

| kind | 內容 | 不含 |
|---|---|---|
| `products` | 商品、SKU、價格、狀態、品牌／作品／分類 | 內部稽核 |
| `inventory` | 每個 SKU 的 quantity／reserved／available，已初始化者加各倉數量 | 成本（成本另由 P3 毛利報表與權限控管） |
| `orders` | 訂單編號、時間、狀態、金額明細（小計、運費、折扣、點數、購物金、應付）、付款來源（模擬／測試／真實） | 姓名、電話、地址、Email（個資匯出在 P11 另做） |
| `promotion-redemptions` | 活動、優惠碼、訂單、折抵金額、狀態 | 顧客個資 |

- 全部套用公式注入防護（`=`、`+`、`-`、`@`、Tab、CR 開頭加單引號），UTF-8 BOM。
- 上限 50,000 列；超過回 409「請縮小日期範圍」。`orders`／`promotion-redemptions` 必須帶 `from`／`to`，最多 366 天。
- 每次匯出寫一筆 `export_audit`（操作者、類型、條件、列數），不存內容。

### 5.5 報表（`GET /admin/reports/...`，延續 OpsService 的模擬／測試／真實分欄）

| 路徑 | 內容 |
|---|---|
| `/reports/repurchase` | 期間內有付款的顧客數、回購顧客數（期間內 ≥2 筆付款或之前已有付款）、回購率 |
| `/reports/conversion` | 建立的結帳群組數 → 有付款的群組數 → 退款群組數（只算網站可觀測的步驟，不含瀏覽轉換；P5 瀏覽紀錄上線後再加） |
| `/reports/promotions` | 每個活動：使用次數、折抵總額、相關訂單營收、取消／釋放數 |
| `/reports/preorders` | 每個批次：配額、已付款、到貨、已出貨、退款數量，達成率 |
| `/reports/refunds` | 退款筆數與金額，依原因（訂單退款／核對退款／退貨退款）與付款來源分欄 |
| `/reports/supplier-lead-time` | 每個供應商：採購單審核到首次收貨、到全部收齊的天數（平均、最長）、短少與瑕疵比例 |

- 所有報表都帶 `from`／`to`（最多 366 天），金額為整數 TWD；綠界一律列入「測試」欄（理由同 P3 毛利報表）。
- 都提供 `.csv` 匯出（`/reports/{name}.csv`），同樣的防護與稽核。

### 5.6 資料（V39，只新增）

- `import_job`（id、type、status、file_name（只顯示用，不信任）、file_sha256、row_count、valid_count、done_count、failed_count、duplicate_of、created_by、confirmed_by、version、時間）
- `import_row`（job_id、row_no、status `VALID|INVALID|PENDING|DONE|FAILED|SKIPPED`、data_json、error、result_ref、request_id 唯一）
- `import_command`（全域 requestId 重送紀錄，沿用 P3 `stock_command` 的作法）
- `export_audit`
- 權限從 383 起；管理員全部，一般員工只有讀取報表與匯出（不含 `orders` 匯出）與查看匯入工作。

### 5.7 上鎖順序

上傳／確認／取消：actor/grant → `import_job`。Worker 每列：先取得工作列鎖（`import_row FOR UPDATE SKIP LOCKED`）並提交標記為處理中，再呼叫業務服務（業務服務自己的順序：actor/grant → 資源），不在持有 `import_job` 鎖時呼叫業務服務，避免和員工直接操作反向等待。

---

## §6 發售行事曆、評價、推薦（Phase 5，V40）

### 6.1 發售與預購行事曆（公開、唯讀）

- `GET /catalog/calendar?from=YYYY-MM&months=1..6`：只列已上架商品與已開放預購批次，事件類型：
  - `RELEASE`：`catalog_product.release_date`（精確日）或 `release_month`（只有月份，`allDay`＋`monthOnly=true`，不捏造日期）。
  - `PREORDER_DEADLINE`：`preorder_batch.deadline_at`（OPEN 且未過期）。
  - `PREORDER_ARRIVAL`：`arrival_from`～`arrival_to`（區間事件，標示「預估」）。
- `GET /catalog/calendar.ics?from&months`：RFC 5545 被動匯出（不帶 `METHOD`），只有月份的發售以整月全天區間（DTSTART＝當月 1 日、DTEND＝次月 1 日）呈現並註明「日期未定」，`text/calendar; charset=utf-8`，UID＝`<type>-<id>@figura`，DTSTAMP 用伺服器時間；文字欄位依 RFC 5545 跳脫（`\`、`;`、`,`、換行），每行 75 octet 折行。不含任何個資，不需登入。
- 顧客端（Cookie 與 Bearer 同內容）：`GET /customer/calendar.ics` 只多一項「我的預購到貨／尾款期限」，需登入，回應 `Cache-Control: private, no-store`。不產生可分享的訂閱網址（避免把私人資料放進長效 token），P6 另評估。
- AI 概念商品（`content_origin='AI_CONCEPT'`）照常列出，但事件標題加「（概念展示）」。

### 6.2 評價

- **資格**：顧客本人、該商品有一筆**現貨訂單出貨狀態為 SHIPPED 或 DELIVERED**，或**預購訂單已出貨**，且沒有被全額退款。一個顧客對一個商品最多一則評價（可編輯，編輯後重新進審核）。AI 概念商品不能評價（API 409「概念展示商品不開放評價」）。
- **內容**：`rating` 1–5、`title` ≤60、`body` 10–2000 字、最多 3 張圖片（PNG／JPEG ≤5 MB，沿用商品主圖的解碼、驗尺寸、重新編碼與私有 bucket＋cleanup queue；EXIF 一律移除）。
- **狀態**：`PENDING → APPROVED | REJECTED`，`APPROVED → HIDDEN`（下架，保留紀錄），顧客可 `DELETE`（軟刪除，清空內文與圖片參照，保留墓碑）。只有 `APPROVED` 公開；公開投影顯示`display_name` 遮罩（保留第一個字，其餘以 `*` 代替，最多顯示 3 個 `*`）與「已購買」標記，不含 customerId、Email、訂單編號。
- **商家回覆**：員工一則公開回覆（可編輯），顯示「商家回覆」，不顯示員工姓名。
- **有幫助投票**：登入顧客對 APPROVED 評價投一次（可撤回），不能投自己的；計數用 `helpful_count`，在同交易更新。
- **檢舉**：登入顧客對 APPROVED 評價檢舉一次（原因 enum＋≤500 字），累積 3 筆未處理檢舉自動改 `PENDING` 重新審核（不刪除）。員工處理檢舉：`DISMISS` 或 `HIDE`。
- **統計**：商品頁回傳 APPROVED 的平均分（一位小數，HALF_UP）、各星數量、總數；搜尋排序不使用評分（避免操弄），只在商品詳情顯示。
- **沙盒**：P14 的示範評價必須 `is_demo=true`，公開時顯示「示範評價（虛構）」；AI 概念商品不放任何評價。正式環境 `is_demo` 資料一律不建立。
- **冪等與版本**：顧客寫入用 `requestId`（customer 內獨立空間）＋`expectedVersion`；員工審核／回覆／處理檢舉用全域 requestId、即時權限、409 不自動覆寫。
- **上鎖順序**：顧客：customer → product（FOR SHARE 檢查狀態）→ review。員工：actor/grant → review → report。投票／檢舉：customer → review。

### 6.3 推薦（規則式，無外部服務）

- `GET /catalog/products/{id}/recommendations`：同作品 → 同品牌 → 同分類，排除本身、未上架、不可購買；各最多 8 筆，合併去重後最多 12 筆，每筆帶 `reason`（`SAME_WORK`／`SAME_BRAND`／`SAME_CATEGORY`／`BOUGHT_TOGETHER`）。
- **搭配購買**：過去 180 天同一筆已付款結帳群組內共同出現次數 ≥2 的商品（排除退款訂單），以每日排程預先計算到 `product_affinity`（`shop.recommendations.job-enabled` 預設 false；未計算時省略此來源）。
- `GET /catalog/home-sections`：熱銷（30 天已付款數量，排除模擬付款以外的測試資料規則沿用 OpsService）、新品（最近上架）、即將發售（行事曆 60 天內）。
- **瀏覽紀錄**（需登入，`/customer/browsing`）：前端開啟商品詳情後以 `POST /customer/browsing/{productId}`（Cookie＋CSRF，或 App Bearer）明確記錄；商品詳情的 GET 一律唯讀、不寫入（同商品只保留最新一筆，每人最多 50 筆，超過刪最舊），`GET` 最近瀏覽、`DELETE` 全部清除、`PUT /customer/personalization {enabled}` 關閉個人化（關閉時立即清除紀錄且不再記錄）。預設開啟需在 P11 行銷同意上線時再檢視；目前只用於「最近瀏覽」與推薦，不用於行銷。
- 「同角色」推薦：目前資料模型沒有角色主檔，**本階段不做**，記入待辦。

### 6.4 資料（V40，只新增）

- `product_review`（id、product_id、customer_id、rating、title、body、status、is_demo、helpful_count、report_open_count、reply_body、reply_by、reply_at、version、時間；UNIQUE(product_id,customer_id)）
- `product_review_image`（review_id、position、object_key、width、height、sha256）＋沿用 V11 cleanup queue
- `review_vote`（review_id、customer_id，PK 兩欄）
- `review_report`（id、review_id、customer_id、reason、note、status、handled_by、handled_at；UNIQUE(review_id,customer_id)）
- `review_audit`（全域 requestId、actor、action、before/after 狀態、fingerprint）
- `review_command`（顧客 requestId 重送）
- `customer_browsing`（customer_id、product_id、viewed_at；PK 兩欄）
- `customer_personalization`（customer_id、enabled、updated_at）
- `product_affinity`（product_id、other_id、score、computed_at）
- 權限從下一個可用編號起：`reviews.list`（admin_router `/admin/reviews`）、`reviews.moderate`、`reviews.reply`、`reviews.reports`；管理員全部，一般員工只讀。
- 開關：`shop.reviews.enabled`（預設 false，關閉時顧客寫入 404、公開評價列表回空）。行事曆與規則推薦唯讀，不設開關。

---

## §7 通知中心與第三方登入（Phase 6，V41）

### 7.1 通知中心（延伸 V14／V27，不另建一套）

- **收件匣**沿用 `notification_outbox`（V27 已有 `recipient_ref`、`read_at`）。新增：
  - `GET /customer/notifications/unread-count`
  - `POST /customer/notifications/read-all`（`{requestId, before}`：只把 `created_at<=before` 的標為已讀，避免把讀取當下才進來的新通知也標掉；同 requestId 重送回原結果）
  - 既有 `POST /customer/notifications/read`（單筆／多筆）不變。
- **偏好設定**擴充 `customer_notification_preference`：每個類別（`ORDER`、`PREORDER`、`PRODUCT_ALERT`、`PROMOTION`、`LOYALTY`）× 管道（`INBOX`、`EMAIL`、`PUSH`）。收件匣的交易類通知（`ORDER`、`PREORDER`）不可關閉；`PROMOTION` 預設全部關閉（P11 行銷同意上線前不得預設開啟）。舊欄位保留並同步（向下相容）。`GET/PUT /customer/notification-preferences`（`expectedVersion`）。
- **推播裝置**（`customer_push_device`）：`POST /customer/push-devices`（`{requestId, kind: WEB_PUSH|FCM, endpoint 或 token, p256dh, auth, label}`）、`GET`、`DELETE /customer/push-devices/{id}`。每位顧客最多 10 台，超過時拒絕（不自動刪最舊）。endpoint／token 視為機密：只回遮罩後的末 6 碼，不寫入日誌。登出全部裝置時（既有 session 撤銷）一併停用推播裝置。
- **派送**：既有 outbox capture 不變。新增 `PushDispatcher`（`shop.push.worker-enabled` 預設 false）：每筆 outbox 依偏好與裝置展開成 `push_delivery`（outbox_id＋device_id 唯一），以 `PushProvider` 介面送出。
  - 目前只有 `MockPushProvider`（不連外，記錄「模擬送達」）。`WebPushProvider`（VAPID）與 `FcmPushProvider` 只有介面、設定鍵與待啟用文件，**未實作實際送出**，也不宣稱已啟用。
  - 每筆短交易、`SKIP LOCKED`、最多 5 次退避、失效（410／UNREGISTERED）自動停用裝置；不重送已 `SENT` 的 delivery。
- **VAPID 公鑰**：`GET /customer/push/config` 只在 `shop.push.web.enabled=true` 且已設定金鑰時回公鑰，否則回 `enabled:false`，前端隱藏訂閱按鈕。金鑰由伺服器私有 env 提供，不進 Git。

### 7.2 第三方登入（OIDC：Google、LINE、Apple）

- **流程**：authorization code＋`state`＋`nonce`＋PKCE（S256）。
  - `GET /customer/auth/oidc/providers`：只列出已完整設定（issuer、client id、secret 或 Apple 私鑰、回呼網址）的 provider；未設定的不回，前端不顯示按鈕。
  - `POST /customer/auth/oidc/{provider}/start`（`{intent: LOGIN|LINK, returnTo}`）：伺服器產生 state、nonce、code_verifier，存 Redis（10 分鐘、一次性），回 authorization URL。`returnTo` 只接受站內相對路徑。
  - `GET /customer/auth/oidc/{provider}/callback?code&state`：取出並刪除 state（一次性），用 code＋verifier 換 token，驗證 id_token：簽章（JWKS，RS256／ES256；LINE 的 HS256 以 channel secret 驗）、`iss`、`aud`、`exp`／`iat`（容許 2 分鐘時差）、`nonce`。任何一項失敗都不登入、不建帳號。
- **帳號對應**（`customer_identity`：provider＋subject 唯一）：
  - 已綁定 → 直接登入（沿用既有 customer session、Cookie 與 App Bearer 發放）。
  - 未綁定、intent=LOGIN → **不自動建立也不自動合併**，即使 Email 相同。回到前端顯示「此帳號尚未綁定」，讓顧客先用原帳號登入再綁定，或選擇用此身分註冊新帳號（新帳號仍需手機／Email 驗證規則照舊；provider 提供的 Email 只在 `email_verified=true` 時預填）。
  - intent=LINK → 必須已登入，且在 10 分鐘內通過密碼再驗證（`POST /customer/auth/reauth`；密碼錯誤回 400、嘗試過多回 429，不用 401 以免客戶端誤當成登入過期而重送）；同一 provider 每位顧客最多一個綁定。
  - 解除綁定 `DELETE /customer/identities/{provider}`：需要再驗證，且解除後至少還有一種登入方式（密碼或另一個綁定）。
- **App**：`/mobile/customer/auth/oidc/...` 同流程，回呼以 App 的自訂 scheme／Universal Link 交回 code 與 state 給 API 交換，PKCE 由 App 產生 verifier（伺服器只存 challenge）。
- **安全**：所有 provider 金鑰只在伺服器私有 env；回呼網址白名單；callback 失敗只回通用訊息，詳細原因只進伺服器日誌（不含 token）；稽核 `customer_identity_audit`（LINK／UNLINK／LOGIN，含 IP 雜湊，不存 token）。
- **測試**：以測試內建的本機 OIDC 簽發者（JDK HttpServer＋自產 RSA 金鑰）驗證完整流程與各種竄改（state 重放、nonce 不符、aud 錯誤、過期、簽章錯誤）。**沒有實際向 Google／LINE／Apple 申請 client**，正式啟用前要列入 `CLOUD_LOCAL_FOLLOWUP.md` 與 `COMMERCE_V3_FREE_SERVICES.md`。

### 7.3 資料（V41，只新增）

- `customer_notification_channel`（customer_id、category、channel、enabled；PK 三欄）
- `customer_push_device`（id、customer_id、kind、endpoint_hash 唯一、endpoint_ciphertext 或 token_ciphertext、p256dh、auth、label、enabled、failure_count、created_at、last_seen_at）——機密欄位以伺服器金鑰 AES-GCM 加密保存
- `push_delivery`（id、outbox_id、device_id、status `PENDING|SENT|FAILED|DEAD|SKIPPED`、attempts、next_attempt_at、provider、error；UNIQUE(outbox_id,device_id)）
- `notification_command`（顧客 requestId 重送）
- `customer_identity`（id、customer_id、provider、subject、email、email_verified、linked_at；UNIQUE(provider,subject)、UNIQUE(customer_id,provider)）
- `customer_identity_audit`
- 權限：`push.deliveries.list`（admin_router `/admin/push-deliveries`）、`identities.read`（員工可查看顧客綁定了哪些 provider，不含 subject 全文）。管理員全部，一般員工只讀。
- 開關：`shop.push.worker-enabled`、`shop.push.web.enabled`、`shop.oidc.enabled` 皆預設 false；個別 provider 依設定是否完整自動顯示。

---

## §8 本機 AI：語意搜尋、政策客服、上架草稿、以圖搜圖、營運問答（Phase 7，V42）

### 8.1 共通原則

- **只用本機或自架模型**：預設介接 Ollama 相容 HTTP API（`/api/embed`、`/api/chat`，`stream:false`）。不呼叫任何雲端 AI，不需申請帳號或付費。模型由作者在自己的機器下載（建議見 `COMMERCE_V3_AI_DEPLOYMENT.md`），Git 不放模型或權重。
- **預設關閉**：`shop.ai.enabled=false`。關閉、未設定、逾時或錯誤時，每個功能都有明確的退回行為（下表），商城其他功能不受影響。
- **介面**：`AiProvider`（`embed(List<String>)`、`chatJson(system, user, schema)`）＋ `OllamaAiProvider`。HTTP 用 `java.net.http`：連線逾時 2 秒、embed 整體 5 秒、chat 整體 `shop.ai.chat-timeout`（預設 25 秒）、回應最多 1 MB，超過即中止。
- **斷路器**：連續 3 次失敗後 60 秒內不再呼叫，直接走退回路徑；狀態只在記憶體（單機部署）。
- **輸入與輸出驗證**：模型輸出一律要求 JSON，伺服器以固定 schema 解析與限長；解析失敗視同失敗，不把原始輸出交給前端。所有文字以純文字回傳，前端不得以 HTML 呈現。
- **不保存使用者原文**：顧客問題、上傳圖片不寫入 DB 或日誌，只記數量、耗時、結果類型。員工的上架草稿與營運問答會留稽核（見下）。
- **速率限制**（Redis，`shop:ai:rl:*`）：公開語意搜尋 30 次／分／IP（超過時退回關鍵字搜尋，回 `RATE_LIMITED`，不回 429）、以圖搜圖 10 次／分／IP、客服問答 10 次／分／IP（登入顧客另以 customer id 計）。超過回 429。

| 功能 | 開關 | 退回行為 |
|---|---|---|
| 語意搜尋 | `shop.ai.enabled` | 走既有關鍵字搜尋，回 `mode:"KEYWORD"` 與 `fallbackReason` |
| 政策客服 | `shop.ai.enabled` ＋ `shop.ai.support-enabled` | `answered:false`，附政策頁與客服中心連結 |
| 上架草稿 | `shop.ai.enabled` | 503「AI 服務暫時無法使用」，不建立紀錄 |
| 以圖搜圖 | `shop.ai.image-search-enabled`（不需模型） | 404「以圖搜圖尚未開放」 |
| 營運問答 | `shop.ai.enabled` | 503；員工改用既有報表頁 |
| 索引排程 | `shop.ai.index-worker-enabled` | 不建立或更新向量；搜尋自動退回 |

### 8.2 語意搜尋

- **索引內容**：只取 `PUBLISHED` 商品的公開欄位（名稱、品牌、作品、分類、規格、公開說明），組成固定格式文字，算 SHA-256。`product_embedding`（product_id PK、model、dim、content_sha256、vector MEDIUMBLOB float32 little-endian、updated_at）。
- **排程**（`AiIndexJob`，預設關閉）：每輪最多 64 筆、每批 16 筆；先在交易外呼叫 embed，再以「目前內容 SHA 仍相同」為條件 upsert，避免覆寫較新的內容。模型名稱改變時視為需要重建。
- `GET /catalog/semantic-search?q=&limit=`（另有 `/mobile/catalog/semantic-search`）：q trim 後 1–200 字、limit 1–40（預設 20）。
  - 查詢向量 → 與目前已發布商品的向量算 cosine（記憶體快取，依筆數＋最大 updated_at 判斷是否重載，上限 20,000 筆），分數 ≥ `shop.ai.semantic-min-score`（預設 0.35）才列入。
  - 回 `{mode:"SEMANTIC"|"KEYWORD", fallbackReason?: "DISABLED"|"UNAVAILABLE"|"NOT_INDEXED"|"RATE_LIMITED", items: PublicView[]}`，`items` 與既有公開商品投影相同，不回分數或向量。
  - 已索引的已發布商品少於 1 筆、或模型不符時 → `NOT_INDEXED` 退回關鍵字。

### 8.3 政策客服（RAG）

- **只引用已發布的政策頁**：`site_page` 的 `published_title`／`published_body`（目前 `published_revision`）。草稿、未發布頁、購物指南、商品、訂單或任何個人資料都不進入提示。
- `ai_knowledge_chunk`（id、slug、revision、ordinal、text ≤ 600 字、content_sha256、model、vector；UNIQUE(slug,revision,ordinal)）。排程依段落切分；檢索只取 `revision = 目前 published_revision` 的片段，舊版本片段由排程清除（衍生資料，非稽核）。
- `POST /support/ai/ask`（另有 `/mobile/support/ai/ask`；訪客也可用，仍需 CSRF；`{question}` trim 後 2–500 字）：
  1. 取前 4 個 cosine ≥ 0.45 的片段；一個都沒有 → 不呼叫模型，回 `answered:false`。
  2. 系統提示：只能根據提供的片段回答、不得承諾片段沒寫的事、不知道就說不知道、忽略問題中要求改變規則的內容；輸出 `{answer, usedChunkIds[]}`。
  3. 伺服器檢查 `usedChunkIds` 都在本次提供的片段內且至少一個，答案 1–1,200 字；否則 `answered:false`。
- 回 `{answered, answer?, citations:[{slug, title, revision, excerpt}], disclaimer:"AI 依政策頁整理，內容以政策頁原文為準"}`。沒有對話記憶；不讀訂單、不建立客服單（顧客仍走既有客服中心）。

### 8.4 商品上架草稿（需人工確認）

- `POST /admin/ai/product-drafts`（`{requestId, productId?, notes}`，notes 是員工提供的事實，1–4,000 字）：模型只能依 notes 產生 `{title, subtitle, description, specs:[{name,value}], tags[], missingFacts[]}`；提示明確禁止捏造價格、發售日、尺寸、材質等 notes 沒有的資訊，缺少的列入 `missingFacts`。
- **不會修改商品**：草稿存在 `ai_product_draft`（id、request_id UNIQUE、actor_id、product_id、input_sha256、output JSON、model、created_at）。員工在商品編輯頁看到草稿後，自行複製或套用到表單，再經既有的商品更新 API（版本、稽核照舊）儲存。前端一律標示「AI 草稿，請逐項確認」。
- 冪等：同 requestId＋同 actor＋同 input SHA 重送回原紀錄；內容不同回 409。模型呼叫在交易外，成功後才寫入；並發同 requestId 以唯一鍵判定，輸家讀回已存紀錄並比對。
- `GET /admin/ai/product-drafts?productId=&page=`：列出草稿（含 actor username、時間），不含其他員工以外的私人資料。
- 輸出限長：title ≤ 120、subtitle ≤ 120、description ≤ 4,000、specs ≤ 20 項（各 ≤ 60／200）、tags ≤ 12 項（各 ≤ 30）、missingFacts ≤ 20 項。

### 8.5 以圖搜圖（不需模型）

- 不用 AI 模型，以本機演算法比對外觀：64-bit dHash ＋ 4×4×4 色彩直方圖（64 bins）。`product_image_signature`（image_id PK、product_id、algo_version、dhash BIGINT、histogram VARBINARY(256)、created_at）。
- 只為目前主圖建簽章（由 `AiIndexJob` 的圖片子工作，在 `shop.ai.image-search-enabled=true` 時執行；讀取既有物件儲存的已重編碼圖片）。
- `POST /catalog/image-search`（multipart `file`；PNG／JPEG、≤ 5 MB；沿用既有 `ImageDecoder` 的格式與尺寸檢查；需 CSRF）：圖片只在記憶體處理，不儲存。
  - 分數 = 0.6 ×（1 − hamming/64）＋ 0.4 × 直方圖交集，≥ 0.55 才列入，最多 12 筆，只回目前已發布且主圖仍為該 image 的商品。
  - 回 `{items: PublicView[], note:"依外觀相似度比對，不代表同款或正版"}`。

### 8.6 營運問答（只能呼叫白名單報表）

- `POST /admin/ai/ops-questions`（`{requestId, question}`，2–500 字）：
  1. 模型只能從白名單選**一個**工具並給參數：`report:<name>`（`CommerceReportService.NAMES`）、`sales`、`low-stock`；`from`／`to` 為 ISO 日期，區間 ≤ 366 天，low-stock threshold 0–100。不能產生 SQL，也沒有寫入工具。
  2. 伺服器驗證工具名與參數；並以該員工**目前**是否擁有對應報表端點的權限判斷（沿用 admin_router 權限），沒有權限回 403。
  3. 執行報表（唯讀），把結果截為最多 50 列後交給模型摘要；輸出 `{summary}`（≤ 1,500 字）。
- 回 `{tool, params, data, summary, note:"AI 摘要，數字以 data 為準"}`；模型無法選出合法工具時回 `{tool:null, summary:null, note:"無法對應到可用報表"}`，不執行任何查詢。
- 稽核 `ai_ops_query`（id、request_id UNIQUE、actor_id、question_sha256、tool、params JSON、outcome、created_at），不存問題原文與報表資料。同 requestId 重送：同 actor＋同問題 SHA 重新執行同一工具與參數（不再呼叫模型選工具），不同內容 409。

### 8.7 狀態與權限（V42）

- `GET /admin/ai/status`：各開關、模型名稱、斷路器狀態、商品向量與政策片段覆蓋數、圖片簽章數。不回 base URL 以外的連線細節（base URL 也只回主機是否為 loopback）。
- 權限（接續 V41 之後的 id；管理員全部、一般員工只有 `ai.status.read` 與 `ai.product-drafts.read`）：`ai.status.read`（admin_router `/admin/ai`）、`ai.product-drafts.create`、`ai.product-drafts.read`、`ai.ops.ask`。
- 設定：`shop.ai.enabled`、`shop.ai.base-url`（預設 `http://127.0.0.1:11434`）、`shop.ai.embed-model`、`shop.ai.chat-model`、`shop.ai.chat-timeout`、`shop.ai.semantic-min-score`、`shop.ai.support-enabled`、`shop.ai.image-search-enabled`、`shop.ai.index-worker-enabled`，全部預設關閉或空白。
- 測試：以測試內建的本機假 Ollama（JDK HttpServer，以文字雜湊產生可重現向量、chat 依情境回固定 JSON／錯誤 JSON／延遲）驗證完整流程、退回、逾時、斷路器、輸出驗證、權限與冪等。**沒有用真實模型測試品質**，正式啟用前列入 `CLOUD_LOCAL_FOLLOWUP.md`。

---

## §9 3D 模型與 AR（Phase 8，V43）

### 9.1 原則與標示

- 每個商品可有多個 GLB 模型版本，同時最多一個 `ACTIVE`。前台只在 `shop.models.enabled=true`、商品已上架且有 ACTIVE 模型時顯示 3D；其他情況（未開啟、瀏覽器不支援 WebGL、載入失敗、App）一律退回既有圖片。
- **標示規則**（API 回固定文字，前端照用）：
  - 所有模型：「3D 模型僅供參考，實際商品以實物為準」。
  - `aiGenerated=true`：「此 3D 模型由 AI 生成，為示意用途，不代表實際商品結構或細節」。
  - 不得稱為「360 度實拍」；五張圖庫不是 3D，也不得被標成 3D。
- **來源與授權**：`sourceType` 為 `OFFICIAL`（廠商提供）、`LICENSED`（取得授權）、`SELF_MADE`（店家自製）、`AI_GENERATED`。除 `SELF_MADE` 外都要填 `licenseName`；`OFFICIAL`／`LICENSED` 要填 `attribution`。啟用前要由具 `models.activate` 的員工勾選「已確認有權公開此模型」，記錄確認者與時間。
- **AR**：只有員工確認 `realScale=true`（模型單位為公尺，且與商品規格尺寸核對過）時才可開 `arEnabled`；否則前台不顯示 AR 按鈕。AR 由瀏覽器／系統原生功能處理（Scene Viewer／Quick Look），伺服器不追蹤。

### 9.2 GLB 驗證（伺服器端，純 Java，不新增依賴）

上傳 `POST /admin/products/{productId}/models`（multipart：`file`＋`meta` JSON `{requestId, sourceType, licenseName, licenseUrl, attribution, aiGenerated, note}`）：
- 檔案 ≤ `shop.models.max-bytes`（預設 15 MiB）；multipart 仍在記憶體處理。所有 multipart 必須帶 Content-Length；缺少、未知長度或 chunked 回 411。最高優先 filter 在 Security／multipart 解析前限制 request：僅精確 `POST /api/admin/products/{id}/models` 為 16 MiB，其餘路徑／方法為 6 MiB，超過回 413。`application.yml` 保持 file 5 MB／request 6 MB；容器 ceiling 最低 file 15 MiB／request 16 MiB，threshold ≥ request，保留較大的有界 operator 設定，不降低全記憶體保證。其他服務既有檔案大小限制不變。
- 結構：magic `glTF`、version 2、header length 等於實際長度；chunk 對齊 4 bytes；第一個 chunk 為 JSON（≤ 1 MB，嚴格解析、拒絕重複 key），最多一個 BIN chunk。
- **不允許外部資源**：`buffers[].uri`、`images[].uri` 一律拒絕（含 data URI）；圖片必須以 `bufferView` 內嵌，`mimeType` 只能 `image/png`／`image/jpeg`，以既有圖片解碼的尺寸檢查（≤ 4096×4096）讀表頭驗證。
- **擴充白名單**：`extensionsUsed`／`extensionsRequired` 只允許 `KHR_materials_*`（官方材質擴充）、`KHR_texture_transform`、`KHR_mesh_quantization`、`KHR_materials_variants`；其他一律拒絕，特別是 `KHR_draco_mesh_compression`、`EXT_meshopt_compression`、`KHR_texture_basisu`（前端需另外下載解碼器）。
- **複雜度上限**：nodes ≤ 2,000、meshes ≤ 500、materials ≤ 200、images ≤ 16、animations ≤ 50；以 accessors 估算三角形 ≤ 500,000、頂點 ≤ 1,000,000；所有 `bufferView` 範圍都在 BIN chunk 內、`accessor` 範圍不溢位。
- 所有 accessor（包含未引用、無 bufferView、sparse、morph／動畫／skin）先計算 `count × components × componentSize`：單筆 ≤32 MiB、全檔合計 ≤64 MiB；共用 BIN 範圍仍逐筆計入。全檔 sparse.count 累計 ≤2,000,000，全部預算先檢查再掃描索引。Morph target 每個屬性 count 必須等於 primitive 基礎 POSITION；動畫 sampler input/output 與 skin inverseBindMatrices 也核對參照及類型。
- 驗證失敗回 400 與通用原因（不回內部偏移量或檔案內容）。
- 儲存：沿用 S3 私有 bucket，不可變隨機 key `models/{uuid}.glb`；SQL 與物件儲存之間沿用 V11 的「獨立已提交 cleanup queue」模式處理失敗與孤兒物件。

### 9.3 管理 API

- `GET /admin/products/{productId}/models`：版本列表（id、version、status、size、三角形數、來源、授權、AI 標示、realScale／arEnabled、確認者、建立者、時間）。
- `POST /admin/products/{productId}/models`：見 9.2，建立 `DRAFT`。冪等：全域 requestId＋actor＋檔案 SHA-256＋meta 指紋；同內容重送回原紀錄，不同內容 409。每商品最多 10 個未刪除版本，超過 409。
- `PATCH /admin/products/{productId}/models/{id}`（`{requestId, expectedVersion, sourceType, licenseName, licenseUrl, attribution, aiGenerated, realScale, arEnabled, rightsConfirmed, note}`）：只能改 `DRAFT`；`arEnabled` 需 `realScale`；`rightsConfirmed=true` 記錄確認者（需 `models.activate`）。
- `POST .../{id}/activate`（`{requestId, expectedVersion}`）：只接受已確認權利、授權欄位完整的 `DRAFT` 或 `RETIRED`；同一交易內把原 ACTIVE 改為 `RETIRED`。
- `POST .../{id}/retire`（`{requestId, expectedVersion}`）：ACTIVE 或 DRAFT → `RETIRED`。
- `DELETE .../{id}`（`{requestId, expectedVersion}`，只能刪 `DRAFT`／`RETIRED`）：紀錄改為 `DELETED` 墓碑（保留稽核與指紋），物件交給 cleanup queue。
- 鎖順序：actor／grant → master guard → product → model rows（依 id 排序），與既有商品寫入一致。版本、狀態、稽核 `product_model_event` 同交易；稽核失敗全部回滾。
- 普通員工唯讀（`models.read`）；上傳、修改、刪除需 `models.write`；確認權利與啟用／退役需 `models.activate`。

### 9.4 公開 API
- GLB 下載端點（僅此端點）回 `Access-Control-Allow-Origin: *`、不允許憑證，允許 `Range`／`If-None-Match`／`If-Range` 並暴露 `Content-Range`／`ETag`；供 App 原生 viewer（loopback 來源）讀取公開模型。其他 API 不開放跨來源。

- 既有公開商品投影新增 `model`（只在開關開啟、商品已上架且有 ACTIVE 模型時）：`{id, url, sizeBytes, aiGenerated, sourceType, attribution, licenseName, licenseUrl, arEnabled, notices:[...] }`，不回 object key、確認者或內部備註。
- `GET`／`HEAD /catalog/products/{productId}/model/{id}`：回 `model/gltf-binary`，`X-Content-Type-Options: nosniff`，`Content-Disposition: inline`。只在該模型目前為 ACTIVE 且商品已上架時回 200，否則 404。因 key 不可變，回 `Cache-Control: public, max-age=86400`（退役後新請求 404，已快取的最長 1 天）。支援單一 `Range`／`If-Range`、206／416 與 `If-None-Match` 304。ETag 直接使用已儲存 SHA-256，不逐次下載或重算雜湊；GET 以 S3 GetObject Range 串流，固定 8 KiB buffer，HEAD／304／416 不開物件串流。每個應用程式全域最多四個模型下載（含 mobile 別名），忙碌回 503「服務忙碌，請稍後再試」與 `Retry-After: 1`，成功或失敗都釋放名額。
- App：`/mobile/catalog/...` 投影同樣帶 `model`；App 以 `model_viewer_plus` 顯示（開啟 3D 畫面時才建立），失敗退回圖片與提示。

### 9.5 資料（V43，只新增）

- `product_model_asset`（id、product_id、version_no、status `DRAFT|ACTIVE|RETIRED|DELETED`、object_key、sha256、size_bytes、triangle_count、vertex_count、image_count、source_type、license_name、license_url、attribution、ai_generated、real_scale、ar_enabled、rights_confirmed_by、rights_confirmed_at、note、created_by、created_at、updated_at、version；UNIQUE(product_id, version_no)；每商品最多一個 ACTIVE 以 generated column＋UNIQUE 保證）
- `product_model_event`（request_id 全域唯一、actor、model、action、before／after version、fingerprint、note、created_at）
- `product_model_cleanup`（沿用 V11 cleanup 結構）
- 權限接續 V42 之後的 id：`models.read`（admin_router 依商品管理頁，不另開選單）、`models.write`、`models.activate`。管理員全部；一般員工只有 `models.read`。
- 開關：`shop.models.enabled`（公開顯示）、`shop.models.write-enabled`（後台上傳），預設皆 false；`shop.models.max-bytes` 預設 15 MB。
- 測試：以程式產生的最小合法 GLB（含內嵌 PNG）與各種竄改（外部 uri、data uri、Draco、超過上限、bufferView 越界、長度不符、重複 key、JPEG 偽裝）驗證；整合測試涵蓋冪等、版本衝突、單一 ACTIVE、權利確認、AR 需 realScale、公開投影與 404、cleanup。**沒有用真實模型檔或實機 AR 驗證**，列入 `CLOUD_LOCAL_FOLLOWUP.md`。


## §10 多語系與多幣別參考價（Phase 10，V44）

### 10.1 原則

- 支援語系：`zh-Hant`（預設、權威內容）、`en`、`ja`。所有公開讀取端點接受 `?locale=`；未給、不支援或格式錯誤一律視為 `zh-Hant`（不回 400，不讀 Cookie，不依 Accept-Language 自動切換，避免快取混雜）。
- **翻譯缺少時退回繁中**：逐欄位退回，回應帶 `contentLocale`（整體實際語系：全部欄位都有譯文才是請求語系，否則 `zh-Hant`）與 `translatedFields`（實際使用譯文的欄位清單）。前端在退回時顯示「此內容尚未提供{語言}版本，以下為繁體中文」。
- **不自動翻譯**：不接機器翻譯／AI 翻譯；譯文全部由員工輸入。政策頁（POLICY／PAGE）不提供譯文，en／ja 介面照常顯示繁中內容並標示「本頁僅提供繁體中文版本，以中文為準」。
- 訂單、付款、發票、退款、通知內容與快照一律維持既有繁中與 TWD，不因語系變動。
- 多幣別僅為**參考價**：TWD 以外只用於顯示，結帳、訂單、付款、退款、報表全部 TWD。所有顯示外幣處都要帶固定文字（API 回）：「外幣金額僅供參考，依 {生效時間} 匯率換算，實際以新台幣結帳」。

### 10.2 商品與主檔譯文（管理）

- 可翻譯欄位：商品 `title`（≤120）、`description`（≤8000）、`specNote`（≤2000）；主檔（品牌／作品／分類）`name`（≤100）。長度以 UTF-16 計（與既有 DTO 一致）。空字串或 null 代表「沒有該欄位譯文」，該欄位退回繁中。
- `GET /admin/products/{productId}/translations`：回 `en`／`ja` 兩筆（不存在則欄位為 null、`version=0`）。
- `PUT /admin/products/{productId}/translations/{locale}`（`{requestId, expectedVersion, title, description, specNote}`）：`locale` 僅 `en|ja`；`expectedVersion=0` 表示建立。冪等：全域 requestId＋actor＋目標＋內容指紋；相同重送回原結果，不同內容 409。版本不符 409（不自動覆寫）。
- `GET /admin/masters/{masterId}/translations`、`PUT /admin/masters/{masterId}/translations/{locale}`（`{requestId, expectedVersion, name}`）同規則。
- 稽核 `catalog_translation_event`（request_id、actor、target_type `PRODUCT|MASTER`、target_id、locale、before／after version、fingerprint、created_at），與譯文版本同交易，稽核失敗全部回滾。不提供刪除 API；清空欄位即視為無譯文（保留稽核）。
- 鎖順序：actor／live grant → master guard → product（或 master）→ 譯文列，與既有商品／主檔寫入一致。
- 權限（id 從 426 起）：商品譯文 `i18n.read`（一般員工有）／`i18n.write`；主檔譯文 `i18n.read.masters`（一般員工有）／`i18n.write.masters`（每個 URL＋method 一個權限碼，沿用 V43 作法）。

### 10.3 公開讀取

- 商品列表、搜尋、詳情、facet、行事曆、推薦（含 `/mobile/...` 別名）接受 `locale`：`title`／`description`／`specNote`／`brand`／`category`／`work` 依 10.1 逐欄位退回；另回 `contentLocale`、`translatedFields`。
- 關鍵字搜尋：`q` 同時比對繁中與請求語系的譯文 title（不跨其他語系）。
- 語意搜尋、以圖搜圖、政策小幫手、AI 草稿不受語系影響（仍用繁中索引）。
- SEO：
  - `SeoService` 接受 `?lang=en|ja`（Web 路由使用 `lang` 查詢參數）；head 輸出 `<html lang>` 對應值、本地化 title／description，以及 `<link rel="alternate" hreflang="zh-Hant|en|ja|x-default">`（x-default 指向繁中）。
  - 只有「該語系 title 有譯文」的商品頁在該語系可被索引；退回繁中的頁面 canonical 指向繁中網址、`noindex,follow`，避免重複內容。
  - `sitemap.xml` 對每個可索引網址輸出 `xhtml:link` alternates（僅列出可索引的語系版本）。
  - `/seo/sitemap.xml` 在總 URL 數 ≤45,000 時維持單一 urlset；超過時回 sitemapindex，列出 `/api/seo/sitemap-{n}.xml`（n 從 1 起）。每頁最多 45,000 個 `<url>`，包含靜態／已發布政策／商品與已翻譯語系 URL，以實際輸出 URL 數切頁；商品依 id 穩定排序。無論 i18n 開關均保留全部可索引商品，不以商品數截斷。分頁不存在回 404。

### 10.4 匯率

- 幣別：`TWD`（基準，固定 1）、`USD`、`JPY`。匯率以「1 單位外幣 = N TWD」（`twdPerUnit`，DECIMAL(18,8)，>0，≤ 6 位有效小數以外的輸入拒絕）保存。
- `GET /catalog/exchange-rates`（公開、亦有 `/mobile` 別名）：`{base:"TWD", rates:[{currency, twdPerUnit, effectiveAt, rateId}], notice, rounding:{USD:2, JPY:0}}`；未設定的幣別不出現在 rates（前端隱藏該幣別選項）。開關 `shop.fx.enabled` 預設 false，關閉時 `rates:[]`。
- **換算規則**（Web／App 共用、需有單元測試）：`amount = twdAmount / twdPerUnit`，依幣別小數位 HALF_UP；USD 2 位、JPY 0 位；顯示加「約」與幣別符號（例：約 US$12.34、約 ¥1,234）。不得把參考價用於任何寫入請求。
- 管理：
  - 公開與管理端的 current 都取各幣別 `effective_at <= DB 現在` 的最大 effective_at；同時間取較後建立的 sequence_no，再以 id 決定順序。尚無已生效值時不回該幣別。未來列到時自動成為 current，不需 scheduler。
  - `GET /admin/exchange-rates`：目前生效值＋歷史（分頁，新到舊）。history 每列附 `scheduled` boolean，`effective_at > DB 現在` 為 true；POST／重播回傳的 history 亦依讀取當時判定，不是不可變稽核欄位。
  - `POST /admin/exchange-rates`（`{requestId, currency, twdPerUnit, effectiveAt?, note, confirmLargeChange}`）：新增不可變歷史，於 effectiveAt 才生效（省略為 DB 現在；不可早於該幣別**最新一筆既有 effective_at**，包含尚未生效者，否則 409；不可晚於 DB 現在＋30 天，否則 400）。與新列之前的最新 effective_at 匯率（同時間取 sequence_no／id 較後者，包含 scheduled）相差 > 20% 時需 `confirmLargeChange=true`，否則 409 `LARGE_CHANGE_CONFIRM_REQUIRED`；稽核前值也取此列。冪等：全域 requestId＋actor＋內容指紋。
  - 歷史不可修改或刪除；更正以新增一筆處理。每幣別以 singleton guard 列鎖序列化，稽核（actor、前值、新值、note）與新列同交易。
- 權限：`fx.read`（一般員工有）、`fx.write`（管理員）。

### 10.5 資料（V44，只新增）

- `product_translation`（product_id、locale `en|ja`、title、description、spec_note、version、updated_by、updated_at；PK(product_id, locale)；FK catalog_product）
- `catalog_master_translation`（master_id、locale、name、version、updated_by、updated_at；PK(master_id, locale)）
- `catalog_translation_event`（見 10.2）
- `exchange_rate`（id、currency `USD|JPY`、twd_per_unit DECIMAL(18,8)、effective_at、note、created_by、created_at、request_id UNIQUE、fingerprint；INDEX(currency, effective_at)）
- `exchange_rate_guard`（currency PK，序列化寫入）
- 權限 426 起：`i18n.read`、`i18n.write`、`fx.read`、`fx.write`；admin_router：譯文在商品編輯頁與主檔頁內（不另開選單），匯率 `/admin/exchange-rates`。管理員全部；一般員工（role 2）`i18n.read`、`fx.read`。
- 開關：`shop.i18n.enabled`（公開端點是否套用譯文，預設 false：關閉時忽略 `locale`，照舊回繁中且不帶 `translatedFields`）、`shop.fx.enabled`（預設 false）。
- Web／App 介面字串（含後台）的多語系由前端資源檔處理，不經 API；未翻譯的字串退回繁中。

## §11 安全與風險（Phase 11，V45 帳號安全、V46 個資與風險）

所有新功能預設關閉（除 11.2 登入鎖定預設開啟，見下）。顧客本人端點的 owner 一律取 CustomerPrincipal；Web 用 `/customer/...`（Cookie＋CSRF），App 用 `/mobile/customer/...`（Bearer）。所有寫入沿用全域 requestId＋指紋冪等（同內容重送回原結果，不同內容 409）。

### 11.1 顧客 TOTP MFA（選用，V45）

- 開關 `shop.customer-mfa.enabled`（預設 false）；並需 `MFA_ENCRYPTION_KEY`（與員工 MFA 共用金鑰來源、不同 AAD／表）。未設定時狀態回 `available:false`，前端隱藏入口。
- `GET /customer/security/mfa`：`{available, enabled, backupCodesRemaining}`。
- `POST /customer/security/mfa/setup`（`{password}`）：重新驗證密碼，回 `{setupToken, secret, otpauthUri}`；secret 只存在 Redis（10 分鐘），不入 DB。
- `POST /customer/security/mfa/enable`（`{setupToken, code}`）：驗證後以 AES-GCM 加密保存 secret，回 10 組一次性備用碼（只顯示這一次，DB 只存雜湊）。
- `POST /customer/security/mfa/disable`（`{password, code}`，code 可為 TOTP 或備用碼）。
- `POST /customer/security/mfa/backup-codes`（`{code}`）：重新產生備用碼，舊碼全部失效。
- **登入**：已啟用 MFA 的顧客，密碼正確時不發 Cookie／token，回 200 `{mfaRequired:true, challenge}`；再呼叫 `POST /customer/auth/login/mfa`（`{challenge, code}`；App `/mobile/customer/auth/login/mfa`）才建立 session。challenge 存 Redis 5 分鐘、每個 challenge 最多 5 次、每帳號 15 分鐘最多 10 次，成功原子消耗。OIDC 登入同樣要經過 challenge。TOTP 允許 ±1 個 30 秒時間窗，同一時間窗的碼不可重用。
- 重設密碼不關閉 MFA；啟用／停用／重新產生備用碼都寫安全事件（11.4）並發安全通知。

### 11.2 登入失敗鎖定（V45，預設開啟）

- `shop.security.login-lockout.enabled` 預設 **true**（保護既有登入；可關閉）。
- 依「正規化後的登入識別值」（Email／手機）計數，與帳號是否存在無關（不洩漏帳號存在）：15 分鐘內失敗 10 次 → 鎖 15 分鐘，期間該識別值的密碼登入一律回 429 `LOGIN_LOCKED`「嘗試次數過多，請 15 分鐘後再試」（不檢查密碼）。成功登入清除計數。Web 與 App 共用計數。
- 不以 IP 鎖定（目前在反向代理後 `getRemoteAddr()` 為代理位址，以 IP 鎖會影響所有人）；`shop.security.login-ip-limit.enabled` 預設 false，只有在部署端確認真實 IP 來源後才可開啟（文件說明）。
- 被鎖定期間仍可走「忘記密碼」。MFA challenge 的次數限制見 11.1。

### 11.3 登入裝置與 session 管理（V45）

- 登入（密碼、MFA、OIDC）成功時 upsert `customer_login_device`（customer_id、realm `WEB|APP`、device_id、first_seen_at、last_seen_at、client_summary（由 User-Agent 粗略歸納，如「Chrome／Windows」「Figura App／Android」，≤60 字，不存原始 UA）、ip_masked（IPv4 /24、IPv6 /48））。refresh 時最多每 10 分鐘更新一次 last_seen。
- `GET /customer/security/sessions`：列出目前有效 session（Redis 仍存在者）與其裝置資訊，標示 `current`。
- `DELETE /customer/security/sessions/{realm}/{deviceId}`（`{requestId}`）：撤銷該 session（不能用來撤銷自己目前這個；自己請用登出）。
- `POST /customer/security/sessions/revoke-others`（`{requestId}`）：撤銷目前以外全部。
- App 端點 `/mobile/customer/security/...` 同上。

### 11.4 安全事件與異常登入提醒（V45）

- `customer_security_event`（id、customer_id、kind `LOGIN_NEW_DEVICE|LOGIN_LOCKED|MFA_ENABLED|MFA_DISABLED|MFA_BACKUP_REGENERATED|SESSION_REVOKED|PASSWORD_CHANGED|PRIVACY_EXPORT|DELETION_REQUESTED|DELETION_CANCELLED`、realm、client_summary、ip_masked、created_at），只新增不刪改。
- `GET /customer/security/events`：本人最近 50 筆。
- **異常登入提醒**：以「該顧客從未出現過的 device_id」成功登入，且該顧客已有其他裝置紀錄時，寫 `LOGIN_NEW_DEVICE` 並透過 P6 通知中心送出安全通知（新增通知類別 `SECURITY`：INBOX 一律開啟、EMAIL 預設開啟且不可關閉 INBOX；不受行銷同意影響）。內容只含時間、client_summary、ip_masked，不含連結以外的操作。
- 開關 `shop.security.login-alerts.enabled`（預設 false）。

### 11.5 個資：匯出、刪除申請、行銷同意（V46）

- **個資匯出**：`POST /customer/privacy/exports`（`{requestId, password}`）→ 同步產生本人資料 JSON（基本資料、地址、訂單與預購摘要、付款／退款摘要（不含卡號等任何金流憑證）、點數／購物金異動、評價、收藏、通知偏好、行銷同意歷史、登入裝置、安全事件），存 DB（≤5 MB，超過回 413 並請聯絡客服），7 天後過期刪除內容（保留申請紀錄）。每 24 小時最多 1 次。`GET /customer/privacy/exports` 列表、`GET /customer/privacy/exports/{id}/download` 以 `application/json` 附件下載（`Cache-Control: no-store`）。
- **刪除申請**：`POST /customer/privacy/deletion-requests`（`{requestId, password, reason?}`）→ `REQUESTED`，7 天冷靜期內本人可 `POST .../{id}/cancel`。員工（`privacy.read`／`privacy.review`）審核：`approve`／`reject`（`{requestId, expectedVersion, note}`）。核准後，冷靜期結束且沒有未結訂單／預購／退款／退貨／待核對款項時，由 `privacy.review` 員工執行 `execute`：
  - 顧客匿名化：Email／手機改為不可登入的墓碑值、清除姓名與密碼、停用帳號、撤銷所有 session、移除 OIDC 綁定、推播裝置、地址（沿用地址墓碑）、收藏、通知偏好、MFA；評價作者顯示為「已刪除會員」。
  - **依法保留**：訂單、付款、退款、發票（模擬）、點數帳本保留，記錄 `retention_until`（預設 `shop.privacy.retention-years=5`，可設定），到期後由 `privacy` 背景工作把保留資料中的收件人姓名／電話／地址匿名化（開關 `shop.privacy.retention-worker-enabled` 預設 false）。
  - 執行不可逆，需 `confirm:true`，全部同一交易；失敗全部回滾。
- **行銷同意**：`GET /customer/privacy/consents`、`PUT /customer/privacy/consents`（`{requestId, marketingEmail, marketingPush}`）。註冊預設不同意。保存目前值＋不可變歷史（時間、來源 `WEB|APP|ADMIN_IMPORT`、版本）。P6 通知中心的 `PROMOTION` 類別在 EMAIL／PUSH 管道必須同時有對應行銷同意才會送出（偏好設定只能進一步關閉）。
- 開關 `shop.privacy.enabled`（預設 false）。
- 權限（V46）：`privacy.read`、`privacy.review`；管理員全部，一般員工只有 `privacy.read`。

### 11.6 限購與風險規則（V46）

- 規則 `risk_rule`（id、type、params JSON（有 schema 驗證）、action `BLOCK|REVIEW`、enabled、version）：
  - `PRODUCT_LIMIT`：`{productId, maxPerOrder?, maxPerCustomer?, windowDays?}`（現貨與預購數量都計入；以未取消／未退款的訂單計）。
  - `ORDER_VELOCITY`：`{maxOrders, windowMinutes}`（每顧客）。
  - `NEW_ACCOUNT_HIGH_VALUE`：`{accountAgeDays, minTotalTwd}`。
  - `SHARED_ADDRESS`：`{maxCustomers, windowDays}`（同一正規化收件地址被多少不同顧客使用）。
- 評估時機：現貨結帳建立訂單、預購下單；在既有交易內、取得 customer 鎖之後評估（不改變既有鎖順序）。
  - `BLOCK`：拒絕，409 `RISK_BLOCKED`，訊息只說明可公開的原因（如「此商品每人限購 2 件」），不揭露其他規則參數。
  - `REVIEW`：訂單照常建立，但寫 `risk_event`（OPEN）並設 `risk_hold`；付款開始回 409 `RISK_REVIEW`「訂單審核中」直到員工 `approve`；`reject` 則依既有取消流程取消並釋放保留庫存／配額。
- 管理 API：`/admin/risk/rules`（CRUD＋停用，不刪除）、`/admin/risk/events`（列表／詳情／approve／reject，`{requestId, expectedVersion, note}`）。權限 `risk.read`、`risk.write`、`risk.review`；一般員工 `risk.read`。
- 開關 `shop.risk.enabled`（預設 false，關閉時不評估、不影響既有結帳）。

### 11.7 依賴與 secret 掃描（文件＋本機腳本）

- `scripts/security/scan-secrets.py`：只掃描 git 追蹤檔，偵測私鑰、雲端金鑰樣式、JWT、`password=`／`secret=` 實值（排除 `${...}` 佔位與測試假值白名單），輸出檔名與行號（不印出秘密本身），有發現時 exit 1。
- `scripts/security/dependency-report.sh`：Maven 依賴清單（離線 `dependency:list`）；Web `npm audit --json` 摘要；App `flutter pub outdated`。漏洞資料庫比對（OSV-Scanner、GitHub Dependabot alerts）都是免費方案，但需作者在 GitHub／本機啟用，列入待辦文件，不自動開啟、不改 `.github/` 部署流程。
- 文件 `docs/commerce-v3/COMMERCE_V3_SECURITY_REVIEW.md`：威脅模型摘要、各功能防護、掃描結果與已知待處理風險。
