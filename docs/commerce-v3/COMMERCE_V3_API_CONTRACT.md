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
