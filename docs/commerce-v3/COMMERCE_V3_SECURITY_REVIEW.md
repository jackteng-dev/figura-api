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

## Part B

（V46 完成後補上：個資匯出／刪除、行銷同意、限購與風險規則、依賴與 secret 掃描結果。）
