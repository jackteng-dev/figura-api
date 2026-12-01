# Commerce V3 安全檢視（P11）

本文件說明 P11 新增的防護、設計理由、驗證範圍與已知待處理風險。P11 分兩部分：Part A（帳號安全，V45）、Part B（個資、行銷同意、風險規則、掃描，V46）。契約見 `COMMERCE_V3_API_CONTRACT.md` §11。

## Part A：帳號安全（V45）

### 威脅與對應

| 威脅 | 對應 |
| --- | --- |
| 密碼外洩後被登入 | 選用 TOTP MFA（§11.1）；密碼正確也只拿到 5 分鐘一次性 challenge，不發 Cookie／token |
| 暴力猜密碼 | 依正規化識別值（Email／手機的 HMAC）計數，15 分鐘 10 次失敗鎖 15 分鐘，回 429 `LOGIN_LOCKED`；不存在的帳號同樣計數與鎖定，不洩漏帳號是否存在 |
| 暴力猜 TOTP | 每個 challenge 最多 5 次（Redis Lua 原子扣次）、每帳號 15 分鐘最多 10 次；TOTP ±1 時間窗，同一時間窗的碼不可重用（`last_step`） |
| MFA secret 外洩 | AES-GCM 加密，金鑰由 `MFA_ENCRYPTION_KEY` 以顧客專用前綴衍生，AAD 綁定顧客 ID（不同顧客的密文無法互換）；setup 期間 secret 只存 Redis 10 分鐘；回應物件 `toString()` 隱藏內容 |
| 備用碼外洩 | 只顯示一次；DB 存 HMAC；使用後標記 used；重送同一 requestId 只回 `alreadyIssued`，不重新揭露 |
| 被盜 session 持續存在 | 顧客可列出有效 session 並撤銷單一或其他全部（§11.3）；撤銷比對當下 jti，不誤撤之後的新登入；命令記錄 captured jti，重送可安全重放 |
| 不知道有人登入 | 新裝置登入寫安全事件並發 SECURITY 通知（§11.4，旗標預設 false）；SECURITY 收件匣不可關閉，舊版通知開關不影響 SECURITY |
| 隱私（裝置紀錄本身） | 不存原始 User-Agent 與 IP：只存粗略 client_summary（如「Chrome／Windows」）與遮罩 IP（IPv4 /24、IPv6 /48）；遮罩不做 DNS 查詢 |

### 鎖順序與交易

- 登入、MFA 完成、session 撤銷、MFA 設定變更都先鎖 `customer` 列（`SELECT … FOR UPDATE`），再寫裝置／事件／MFA 表，避免與重設密碼競爭。
- 登入時 session 寫入 Redis 後，若同一交易內的裝置紀錄或密碼核對失敗，立即撤回剛寫入的 session。

### 已知限制

- **反向代理後的 IP**：目前 `getRemoteAddr()` 在代理後是代理位址，所以裝置紀錄的遮罩 IP 與選用的 IP 限制都不可靠；IP 限制預設關閉。部署端確認 `X-Forwarded-For` 的信任設定後才能開啟（見 SERVER_HANDOFF）。
- **帳號鎖定可被他人觸發**（知道 Email／手機即可讓對方 15 分鐘無法用密碼登入），這是以識別值鎖定的取捨；被鎖期間仍可「忘記密碼」。
- 未在真實瀏覽器／App 與 authenticator App 端對端驗證 TOTP。

## Part B：個資、行銷同意、風險規則（V46）

| 威脅／需求 | 對應 |
| --- | --- |
| 他人冒用 session 匯出或刪除個資 | 匯出與刪除申請都要再輸入密碼；匯出 24 小時一次、7 天後內容清除；下載 `no-store`、`nosniff`、附件形式 |
| 匯出檔夾帶機密 | 依表白名單匯出本人資料；欄名含 password／secret／hash／token／cipher／fingerprint／request_id／subject／endpoint／actor_／key 的欄位一律排除；付款只有模擬紀錄 |
| 誤刪或惡意刪除 | 7 天冷靜期內本人可取消；員工需核准後、冷靜期結束、且沒有未結訂單／預購／退貨／待核對款項／風險審核時才可執行；執行需 `confirm:true` 且同一交易 |
| 法定保留 vs 刪除 | 顧客本體匿名化（Email／手機清除、名稱「已刪除會員」、密碼不可用、停用、撤銷 session、移除綁定／裝置／地址內容／收藏／MFA）；訂單、付款、發票、點數保留，`retention_until`（預設 5 年）到期後背景工作再匿名化收件人（預設關閉） |
| 未經同意的行銷訊息 | `shop.privacy.enabled=true` 時，PROMOTION 類 Email／推播必須有對應行銷同意；同意有不可變歷史（時間、來源、版本） |
| 黃牛與異常下單 | 限購（每單／每人期間）、下單頻率、新帳號高額、多帳號共用地址；BLOCK 直接拒絕（只顯示員工設定的公開訊息），REVIEW 建單但暫停付款，員工核准或駁回（駁回走既有取消流程釋放庫存／配額） |

### 鎖順序

- 下單：沿用既有 customer → 主檔 → 商品／批次鎖，風險規則只讀、在建立訂單前評估，不新增鎖。
- 員工審核：actor／live grant → customer → 刪除申請或風險事件 → 訂單（駁回時沿用既有取消的鎖順序）。

### 依賴與 secret 掃描（2026-12-02 結果）

- `scripts/security/scan-secrets.py`（只掃 git 追蹤檔、不印出秘密值）：API／Web／App **0 筆**。以植入的假私鑰、設定檔密碼、程式字串金鑰驗證過可以抓到。
- Web `npm audit`：P11 先做 `npm audit fix`（不含 breaking）後，**正式相依 0 筆**；開發工具剩 3 筆 moderate（minimatch，經 vue-tsc），需升級 vue-tsc 主版本，暫緩。
- App `flutter pub outdated`：無已知漏洞資料來源；13 個間接相依可升級（非安全性），未自動升級。
- API：Maven 漏洞比對需 OSV-Scanner 或 GitHub Dependabot alerts（免費，需作者手動啟用），列入 CLOUD_LOCAL_FOLLOWUP。

### Part B 已知限制

- 共用地址規則以正規化字串比對，不做地址語意比對。
- 刪除執行後，若顧客之前在其他服務（如 OIDC 提供者）有資料，不在本系統範圍。
- 退款中的金流（真實金流未接）不在 blocker 判斷內，目前只有模擬付款。
