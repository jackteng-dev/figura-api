# Google／LINE 登入與 Web Push／FCM 推播：免費設定與一次性操作清單

所有憑證都放在伺服器私有 env 或唯讀掛載檔，不進 Git、不印 log。沙盒與正式機各用一套，**不要共用**。沙盒每天 04:00 重置，訂閱與綁定也會一起清掉。

## 程式現況

| 項目 | 狀態 |
|---|---|
| Web OIDC（Google、LINE） | ✅ 已實作：<br>• State 存 Redis、只能用一次、10 分鐘到期。<br>• Nonce、PKCE S256、ID token 簽章／issuer／aud／exp 驗證；LINE web 用 HS256（channel secret），其餘用 JWKS。<br>• 未綁定時回 `UNLINKED`，不自動註冊，也**不以 Email 合併或接管帳號**；未驗證的 Email 一律忽略。<br>• 已啟用顧客 MFA 的帳號，第三方登入後仍回 `MFA_REQUIRED`。<br>• 綁定與解除都要先以密碼 reauth。<br>• 沒設定憑證的 provider 不會出現在列表，前端按鈕也不顯示 |
| App OIDC | ✅ 已實作（App #25）：以 HTTPS App Links 回到 App，走 `POST /mobile/customer/auth/oidc/{provider}/callback`，帶 `codeVerifier` |
| Apple 登入 | 暫緩（需付費 Apple Developer 資格） |
| Web Push 發送 | ✅ 本輪新增 `WebPushSender`：<br>• VAPID ES256＋RFC 8291 aes128gcm，已通過 RFC 測試向量。<br>• 只連 FCM、Mozilla、Microsoft、Apple 的推播主機。<br>• 404／410 時停用裝置 |
| FCM 發送 | ✅ 本輪新增 `FcmSender`：<br>• HTTP v1，service account 換 OAuth token 並快取。<br>• UNREGISTERED 時停用裝置。<br>• 401 換一次 token，429／5xx 照佇列退避重試 |
| 發送模式 | `SHOP_PUSH_PROVIDER=mock`（預設，完全不連網）或 `real` |
| Web 訂閱 UI／Service Worker | ⏳ 列入 Web PR |
| Android FCM（Flutter） | ⏳ 列入 App PR；需要你建立 Firebase 專案 |
| iOS APNs | 暫緩（需付費 Apple Developer） |

推播內容只有固定的標題、一句說明、站內連結和 tag，不含金額、姓名、地址或任何員工備註；細節要使用者登入後才看得到。沿用既有 outbox 的冪等、去重、重試、失敗佇列、通知偏好與行銷同意檢查（`PROMOTION` 類別需要同意）。同一筆投遞重試時使用相同的 tag 和 Topic，裝置上會覆蓋而不是重複顯示。

## OIDC 稽核與 callback 路徑（第 F 項，2026-12-17）

### 在 Google／LINE 後台填寫的 redirect URI（一定要是網站頁面，不是 API）

提供者會把**瀏覽器**導回 redirect URI。API 的 callback 回傳的是 JSON，所以 redirect URI 必須是網站或 App 的頁面：頁面收到 `state`、`code` 之後，再呼叫 API。

| 用途 | 在提供者後台填寫（= `SHOP_OIDC_<P>_REDIRECT_URI`／`_MOBILE_REDIRECT_URI`） | 頁面之後呼叫的 API |
| --- | --- | --- |
| 網站 | `https://<網域>/shop/oidc/{google\|line}/callback` | `GET /api/customer/auth/oidc/{provider}/callback?state=…&code=…`（同一瀏覽器，帶 flow cookie） |
| App | `https://<網域>/app/oidc/{google\|line}/callback`（Android App Links） | `POST /api/mobile/customer/auth/oidc/{provider}/callback`（body：`state`、`code`、`codeVerifier`） |

- 正式（tailnet）網站：`https://swaggyserver.tail5b604b.ts.net:8445/shop/oidc/google/callback`（LINE 同理，把 `google` 換成 `line`）。
- 正式 App：**目前不支援**。App 只接受 `APP_LINK_HOST`（建置時設定，預設 `figura.jackteng.dev`）的 443 埠（`lib/core/oidc.dart`），但正式機走 8445 埠。要讓正式 App 使用 Google／LINE 登入，需要以 443 埠提供 `/app/oidc/...`，並以正式網域建置 App：Dart 的 `--dart-define=APP_LINK_HOST=<網域>` 與 Android manifest 的 `figuraAppLinkHost`（`android/app/build.gradle.kts`，例如 `-PfiguraAppLinkHost=<網域>`）兩者必須相同，另外網站要提供 `/.well-known/assetlinks.json`；在那之前，正式 App 只能用帳號密碼登入。
- 沙盒：`https://figura.jackteng.dev/shop/oidc/google/callback`、`…/app/oidc/google/callback`。
- **請勿**填 `/api/customer/auth/oidc/google/callback`：提供者會把使用者導到一頁 JSON，而且網站頁面沒有參與流程，登入無法完成。伺服器端的 OWNER_GUIDES 若寫的是這個路徑，要更正。
- App Links 自動開啟 App，需要網站提供 `/.well-known/assetlinks.json`（含正式簽章 SHA-256，屬第 I 項）。尚未提供前，`/app/oidc/...` 會顯示網站上的 `AppLinkFallback` 頁。

### 稽核結果（既有程式，未修改）

| 要求 | 實作位置 |
| --- | --- |
| state | 32 bytes 隨機，Redis 10 分鐘，callback 以原子 GET+DEL 只能用一次；提供者與 web／app 必須和發起時一致（`OidcService.callback`） |
| 綁定發起的瀏覽器 | 網站流程另發 HttpOnly flow cookie，callback 比對雜湊（防 login CSRF）；App 以 App 自持的 PKCE verifier 綁定 |
| nonce | 發起時產生、存在 flow；`OidcTokens.verify` 核對 ID token 的 nonce、簽章、issuer、aud、exp |
| PKCE | 一律 S256：網站由伺服器產生 verifier；App 必須送 43 字元 challenge，callback 送 verifier |
| 只採用已驗證 Email | `email_verified` 為 true 才讀 `email`：登入未綁定時回傳給網站回填註冊表單；綁定時存入 `customer_identity.email`（未驗證時存 NULL、`email_verified=false`）。**從不**以 Email 查找或合併帳號 |
| 不以 Email 自動合併 | 登入只用 `(provider, subject)` 對應；沒有綁定就回 `UNLINKED`，由使用者自行登入後綁定 |
| 綁定需要已登入確認 | LINK 必須先以密碼重新驗證（`/customer/auth/reauth`，綁定當前 session，10 分鐘），callback 時再核對同一 session 與密碼戳記 |
| 解除綁定 | 需要重新驗證；沒有密碼時至少保留一種登入方式；寫 `customer_identity_audit`（IP 只存雜湊） |
| callback URL 由設定提供 | 只送出設定好的 `redirect-uri`／`mobile-redirect-uri`（`OidcSettings.redirect`），正式與沙盒各自設定 |
| 沒有憑證就不顯示按鈕 | `GET /customer/auth/oidc/providers` 只列出 issuer、client-id、redirect URI 都設定齊全的提供者；網站 `SocialLogin`／`LinkedAccounts` 與 App `oidc_buttons` 都依此顯示。沙盒沒有真實憑證時就不會出現按鈕，不是顯示後才報錯 |
| 限流 | 每個 IP 10 分鐘內最多 30 次 start（真實 IP 見 figura-web `docs/REAL_CLIENT_IP.md`）；重新驗證每位會員 10 分鐘最多 10 次 |
| 對外連線 | 正式後端沒有外網，伺服器端需以 egress 白名單提供 API 自己要連的主機：<br>• Google：`accounts.google.com`（discovery）、`oauth2.googleapis.com`（token）、`www.googleapis.com`（簽章金鑰 `jwks_uri`）；<br>• LINE：`access.line.me`（discovery）、`api.line.me`（token 與金鑰）。<br>授權頁是由使用者的瀏覽器直接開啟，不經過後端 |

測試：
- `NotificationOidcCommerceIntegrationTest`：使用本機 `LocalOidcIssuer`，涵蓋 state 重放、跨瀏覽器、PKCE、nonce、簽章／issuer／aud／exp、綁定與解除。本 PR 新增 `unverifiedProviderEmailIsIgnored`：未驗證的 Email 不回填，綁定時也不保存。
- `NotificationOidcDisabledIntegrationTest`：未設定時 providers 為空。

## 推播隱私（第 E 項稽核，2026-12-17）

| 要求 | 實作 |
| --- | --- |
| 推播內容不含個資 | `PushMessage` 只有固定標題、通用內文、站內連結（訂單／商品 ID）與 tag；FCM 與 Web Push 實際只送這些。姓名、Email、電話、地址、金額都不出現，App 取得後經登入 API 讀內容 |
| 裝置 token 保護 | 端點以 AES-GCM 加密（`SHOP_PUSH_DEVICE_KEY`，AAD 綁 owner 與裝置 ID）；回應只顯示末 6 碼；匯出排除 `endpoint*`、`*hash`、`*cipher*` 欄位 |
| 停用即清除 | 解除註冊、撤銷全部登入（密碼重設）、登出時列出的本機裝置、FCM／Web Push 回報失效（GONE／UNREGISTERED）時，都同時清空加密端點，只保留端點雜湊，所以同一裝置可以重新註冊。舊版本停用、但仍留有密文的裝置，由每小時的個資工作（`PrivacyService.expireExports`，不受推播與個資開關影響）每輪清除 500 筆 |
| 刪除帳號 | 清空端點、標籤與末碼，把端點雜湊換成 `SHA2('deleted:'+id)`（之後不能再用同一端點對應回這個帳號）；註冊等指令的重送快照（`notification_command.result_json`）一併清除 |
| 登出 | `POST /api/customer/auth/logout` 可帶 `{"pushDeviceIds":[…]}`；`POST /api/mobile/customer/auth/logout` 可在 body 加 `pushDeviceIds`。只有仍有效的 session（refresh token 為目前的 jti）才會停用，而且先停用裝置、再撤銷 session；停用失敗時 session 與 Cookie 都保留，可以直接重試登出，而且只停用本人的裝置（最多 10 個），其他會員的 ID 一律忽略；舊版客戶端不帶時行為不變。**App 必須在此 API 部署之後才發佈**：舊版 API 的行動版登出會拒絕未知欄位 |
| 行銷與交易分開 | 每個類別（ORDER／PREORDER／PRODUCT_ALERT／PROMOTION／LOYALTY）各自有 PUSH 開關；PROMOTION 預設關閉 |
| 行銷只發給同意者 | PROMOTION 推播必須有 `customer_marketing_consent.marketing_push=1`（不論 `shop.privacy.enabled`）；展開與送出時各檢查一次，送出前撤回同意就略過 |
| 保留期限 | 刪除後裝置只剩不含個資的墓碑（供推播歷史外鍵）；保留期限到期的匿名化另清除訂單、出貨、發票等快照中的聯絡資料 |
| 隱私匯出 | 包含 `customer_push_device`（不含端點欄位） |
| FCM 金鑰 | 只讀檔案路徑 `shop.push.fcm.service-account-path`，不讀環境變數明文 |
| 沙盒 | `shop.push.provider=mock`：不連 FCM／Web Push，後台 `/admin/push-deliveries` 可看模擬送出紀錄 |

## A. 你需要親自做的一次性操作

### A1. Google（免費）

1. 前往 https://console.cloud.google.com ，建立專案，建議沙盒與正式各一個，例如 `figura-sandbox`、`figura-prod`。
2. 「API 和服務 → OAuth 同意畫面」：
   - User type 選**外部**。
   - 應用程式名稱 `Figura`，填寫支援 Email、開發人員聯絡 Email。
   - 範圍只加 `openid`、`email`、`profile`。
   - 測試期間在「測試使用者」加入自己的帳號；正式公開前再按「發布應用程式」。這三個基本範圍不需要 Google 審查。
3. 「憑證 → 建立憑證 → OAuth 用戶端 ID」，類型選**網頁應用程式**：
   - 已授權的重新導向 URI（每個網域兩條）：
     - `https://figura.jackteng.dev/shop/oidc/google/callback`（沙盒 Web）
     - `https://figura.jackteng.dev/app/oidc/google/callback`（沙盒 App）
     - 正式機改用 `https://<正式網域>/…`，相同的兩條路徑
   - 已授權的 JavaScript 來源：不需要。
4. 把 **Client ID** 與 **Client secret** 交給 Server Claude，寫入私有 env：
   ```
   SHOP_OIDC_ENABLED=true
   SHOP_OIDC_GOOGLE_ISSUER=https://accounts.google.com
   SHOP_OIDC_GOOGLE_CLIENT_ID=<client id>
   SHOP_OIDC_GOOGLE_CLIENT_SECRET=<client secret>
   SHOP_OIDC_GOOGLE_REDIRECT_URI=https://<網域>/shop/oidc/google/callback
   SHOP_OIDC_GOOGLE_MOBILE_REDIRECT_URI=https://<網域>/app/oidc/google/callback
   ```

### A2. LINE Login（免費）

1. 前往 https://developers.line.biz/console/ ，建立 Provider（例如 `Figura`），再建立 **LINE Login** channel；沙盒與正式各一個。
2. Channel 設定：
   - App types 勾選 **Web app**。
   - 「LINE Login → Callback URL」填入：
     - `https://<網域>/shop/oidc/line/callback`
     - `https://<網域>/app/oidc/line/callback`
3. 「OpenID Connect → Email address permission」可以不申請。系統不依賴 Email，未提供時照常運作。
4. Channel 的狀態要從 Developing 改為 **Published**，否則只有 channel 管理員能登入。
5. 把 **Channel ID** 與 **Channel secret** 交給 Server Claude：
   ```
   SHOP_OIDC_LINE_ISSUER=https://access.line.me
   SHOP_OIDC_LINE_CLIENT_ID=<channel id>
   SHOP_OIDC_LINE_CLIENT_SECRET=<channel secret>
   SHOP_OIDC_LINE_REDIRECT_URI=https://<網域>/shop/oidc/line/callback
   SHOP_OIDC_LINE_MOBILE_REDIRECT_URI=https://<網域>/app/oidc/line/callback
   ```

### A3. Firebase（Android 推播，Spark 免費方案）

1. 前往 https://console.firebase.google.com ，建立專案（可沿用 A1 的 Google Cloud 專案）。Analytics 可不啟用。方案維持 **Spark（免費）**，FCM 不收費；不要升級 Blaze。
2. 新增 Android 應用程式：
   - 套件名稱：`dev.jackteng.figura`（以 App 的 `applicationId` 為準）。
   - 下載 `google-services.json` 交給我放進 App 的私有建置設定。此檔不含伺服器密鑰，但仍不要公開到 repo；App PR 會以 `.gitignore` 排除，並提供範本。
3. 「專案設定 → 服務帳戶 → 產生新的私密金鑰」，下載 JSON。**這是伺服器密鑰**，只交給 Server Claude 以唯讀檔掛載：
   ```
   SHOP_PUSH_FCM_ENABLED=true
   SHOP_PUSH_FCM_SERVICE_ACCOUNT_PATH=/run/secrets/figura-fcm.json
   # SHOP_PUSH_FCM_PROJECT_ID 可省略（預設讀 JSON 的 project_id）
   ```
4. 沙盒與正式使用不同的 Firebase 專案，或至少不同的 App。否則沙盒的 token 和正式的 token 會屬於同一個專案；即使資料庫分開，也會增加誤送風險。

### A4. Web Push（VAPID，不需要任何帳號）

Server Claude 在伺服器上產生；每個環境各一組，**不要重複使用**：
```
java tools/push/GenerateVapidKeys.java
```
輸出兩行寫入私有 env，並加上：
```
SHOP_PUSH_WEB_ENABLED=true
SHOP_PUSH_WEB_SUBJECT=mailto:<你的聯絡信箱>      # 或 https://<網域>
SHOP_PUSH_PROVIDER=real
SHOP_PUSH_WORKER_ENABLED=true
SHOP_PUSH_DEVICE_KEY=<至少 32 字元的隨機值，已存在就沿用，不可更換>
```
換 VAPID 金鑰會讓所有瀏覽器訂閱失效，使用者需要重新開啟通知。

## B. Server Claude 啟用順序

1. 先在**沙盒**設定 A1–A4，重啟。
2. OIDC：
   - `GET /api/customer/auth/oidc/providers` 應列出 google、line。
   - 用作者自己的測試帳號，完成以下流程：首次登入得到 UNLINKED → 以密碼登入後在帳號頁綁定 → 登出 → 用 Google／LINE 登入 → 解除綁定。
   - 對已開啟顧客 MFA 的帳號，確認第三方登入後仍要求驗證碼。
   - 確認取消授權、逾時（等超過 10 分鐘）、重放同一個 callback URL 都會失敗。
3. 推播：
   - 先維持 `SHOP_PUSH_PROVIDER=mock`，確認裝置註冊與佇列正常。
   - 改為 `real` 後，只用**作者自己的瀏覽器與手機**訂閱，再觸發一筆自己的測試訂單狀態變更，確認能收到通知，點擊後開啟正確頁面。
   - 從 `/admin/push-deliveries` 確認 SENT，以及 GONE 會讓裝置停用。
   - 不要對其他會員發送測試推播。
4. 正式機重複一次，並只在作者自己的帳號上驗收。
5. 回退：
   - `SHOP_PUSH_PROVIDER=mock` 或 `SHOP_PUSH_WORKER_ENABLED=false` 會立即停止對外發送；佇列資料保留。
   - `SHOP_OIDC_ENABLED=false` 會隱藏所有第三方登入，已綁定的資料保留。

## C. 驗收清單（真機與真實帳號，需要作者本人）

- [ ] Chrome（桌機、Android）、Edge、Firefox：允許通知 → 收到 → 點擊導向正確頁面；拒絕通知時頁面照常運作、不再詢問。
- [ ] iOS Safari（需加入主畫面的 PWA，iOS 16.4 以上）：Web Push 可用，但不需要 Apple 付費帳號（它走 Apple 的 Web Push 服務）。若要驗收，需要實機。
- [ ] Android App：
  - 前景、背景、App 未開啟三種狀態都收得到。
  - 點擊後以 deep link 開啟訂單。
  - 登出後解除註冊。
  - App 移除後，伺服器收到 UNREGISTERED，並停用該裝置。
- [ ] Google、LINE 在 Web 與 Android App 的登入、綁定、解除綁定。
- [ ] 以上皆只使用作者本人的帳號與裝置。

自動化測試涵蓋（不能取代真機）：`PushSendersTest`（RFC 8291 測試向量、瀏覽器端解密、VAPID 簽章、主機白名單、FCM token 快取與錯誤對應）、`NotificationOidcCommerceIntegrationTest`（19 項，OIDC state／nonce／PKCE／MFA／綁定／解除、推播佇列）。
