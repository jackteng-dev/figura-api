# Commerce V3 最終功能補齊與正式機啟用交接（2026-12-08，最終收尾 2026-12-09）

本輪的工作是把 V3 原本「預設關閉、尚未完整驗收」的免費功能補齊，讓 Server Claude 可以逐項在正式機啟用。這不是 Commerce V4。

起點（main）：figura-api `3cf0a57b`、figura-web `aeeeb991`、figura-app `86c71af0`。

> 狀態標示：✅ 已完成並驗證；⚠️ 已完成但有條件或限制；⏳ 進行中；❌ 未完成或需要作者本人處理。
> 只在本機隔離環境（`figura_shop_demo`）與合成資料上測試，沒有連正式 DB 或正式伺服器。

## 1. 分支、PR 與受保護路徑

| Repo | 分支 | 內容 | 受保護路徑 |
|---|---|---|---|
| figura-api | `feat/v3-final-activation` | AI Provider、匯率自動更新、譯文工具與資料、推播 Sender、安全修正、依賴升級、CI | 無：沒有新增 Flyway migration，`src/main/resources` 未修改 |
| figura-web | `feat/v3-final-activation` | 介面英日文補齊（+2,598 則）、匯率來源顯示、Web Push 接收端、App Links 備援頁、CI | 無：`package-lock.json`、`src/assets` 未修改 |
| figura-web | `chore/vue-i18n-11.4.22` | vue-i18n 修補版（GHSA-786j-gfwp-vhm5） | **⚠️ 修改 `package-lock.json`**：合併前需要作者在伺服器執行 contract switch |
| figura-app | `feat/v3-final-activation` | 介面英日文補齊（+416 key）、PR CI；已併入直接預購改走統一結帳、Google／LINE 登入（App Links）、FCM | `pubspec.lock`（App 不受 CD 保護） |

原 `feat/v3-app-auth-push`（App）與 `test/v3-business-e2e`（Web）已分別併入各自的 `feat/v3-final-activation`，不另開 PR。PR 編號、最新 commit 與 CI 見第 13 節。

## 2. 完成項目總覽

| 需求 | 狀態 | 文件 |
|---|---|---|
| 二、多語系：介面資源 | ✅ Web 模板中無法翻譯的文字 1,747 → 0；App +416 key；build 與測試通過 | Web／App HANDOFF |
| 二、多語系：95 件商品與 17 個主檔的英日譯文 | ✅ 固定句型＋名稱表，事實與高度直接取自原文，不經模型改寫 | `CATALOG_I18N_IMPORT.md` |
| 二、譯文匯入工具 | ✅ dry-run、錯誤報告、冪等、版本衝突、原文鎖定核對；本機整合測試 16/16 | 同上 |
| 二、政策、FAQ 譯文 | ⚠️ 依原契約，政策頁不提供譯文（en／ja 標示「以中文為準」）。正式政策譯文需人工確認，本輪不發布 | — |
| 三、免費匯率 | ✅ ExchangeRate-API 為主、currency-api（CC0）交叉核對；異常變動留給人工；不需 migration | `FX_AUTO_UPDATE.md` |
| 四、3D 生成 | ❌ 生成未做：本機沒有 3D 生成模型，Hunyuan3D 需要作者同意授權。✅ 已完成品質檢查與測試模型工具、流程文件，並修正公開模型 CORS 預檢（分類見第 14 節） | `MODEL_3D_PIPELINE.md` |
| 五、Google／LINE 登入 | ✅ Web（既有實作已核對安全性）；✅ App（App Links，PKCE，單元測試）；❌ 需要作者建立 OAuth 應用程式並提供 App 簽章 SHA-256，未做真機驗收 | `OAUTH_PUSH_SETUP.md` |
| 六、Web Push、FCM | ✅ 真實 Sender（RFC 8291 測試向量、FCM v1）與 Web 接收端；✅ App FCM（token 輪替、單元測試）；❌ 需要 Firebase 專案與真機驗收；**❌ 正式啟用 FCM 與 Web Push 的阻擋條件：登出不撤銷推播裝置（第 15 節）** | 同上 |
| 七、AI | ✅ OpenAI 相容 Provider（llama.cpp）；以本機 llama.cpp 直接載入正式機同款 GGUF，e2e 18/18 | `AI_PROVIDER_DEPLOYMENT.md` |
| 七、以圖搜圖 | ✅ 已評估：CLIP Top-1 99.6%，現有方法 32.6%。⚠️ 導入需要新增推論服務，待作者決定 | `IMAGE_SEARCH_EVALUATION.md` |
| 八、安全開關檢查 | ✅ 修正 2 個缺口（代理後 IP 限流、舊版購物車下單繞過運費）；✅ App 直接預購已改走統一結帳（App #25）。⚠️ legacy-direct=false 仍須等新版 App 發布、使用者更新後 | `SECURITY_ACTIVATION_CHECKS.md` |
| 九、業務操作 e2e | ✅ 16 個業務流程 70 PASS／0 FAIL／1 SKIP（2026-12-09 以最新程式重跑）；AI e2e 18/18、譯文工具 16/16 | 第 12 節 |
| 十、CI 與資安 | ✅ OSV-Scanner、Dependabot、App PR CI；API 依賴漏洞 148 → 32 組；35 個舊 Draft PR 已註記 | 第 11 節 |

## 3. 新增與修改的程式碼（API）

- **AI**：`AiHttpClient`、`OpenAiCompatibleAiProvider`、`RoutingAiProvider`。`AiSettings` 新增分角色的 provider、base-url、api-key、embed-index-key、no-think、response-format。`AiIndexStore` 改用 BINARY 比對鍵值，涵蓋率以 SQL 計算。斷路器依角色分開。
- **匯率**：`FxAutoUpdater`；`ExchangeRateService.autoAppend`。公開與管理端回應新增 `source`、`sourceUrl`、`auto` 欄位，員工輸入的原因不能偽裝成自動來源。
- **譯文**：`ProductWrite.expectedSourceSha256`、`MasterWrite.expectedSourceName` 為選填欄位，在鎖定該列後再核對原文。
- **推播**：`PushRouter`、`WebPushSender`、`FcmSender`、`PushMessage`。`push/config` 回傳 `delivery`（MOCK 或 REAL）。
- **安全**：
  - `ClientIp`：只有來自受信任代理時才採用單一值 header，絕不使用 X-Forwarded-For。
  - `legacy-direct` 開關也涵蓋舊版購物車下單 `POST /customer/orders`。
  - JWT filter 對 null 使用者回 401。
  - 公開模型路由放行 OPTIONS 預檢。
- **依賴**：
  - Spring Boot 3.2.1 → 3.2.12。
  - 同一系列內的修補版覆寫：Tomcat 10.1.62、Netty 4.1.141、Spring Framework 6.1.21、Jackson 2.18.12。
  - commons-lang3 3.18.0。
- **工具**：`tools/catalog_i18n.py`、`tools/i18n/*`、`tools/push/GenerateVapidKeys.java`、`tools/models/glb_report.py`、`tools/models/make_test_glb.py`。

## 4. 功能開關與相依關係（本輪新增或改變行為者）

| 開關 | 預設 | 相依 | 回退 |
|---|---|---|---|
| `SHOP_AI_PROVIDER`／`SHOP_AI_CHAT_PROVIDER`／`SHOP_AI_EMBED_PROVIDER` | `ollama` | 依現有推論服務的 API 選擇（見 AI 文件 §3 探測） | 改回 `ollama`，或 `SHOP_AI_ENABLED=false` |
| `SHOP_AI_EMBED_INDEX_KEY` | 等於模型名稱 | 換模型或後端時設定新值，會自動重建索引 | 改回舊值（舊向量會被逐筆覆寫，需要重建） |
| `SHOP_AI_SEMANTIC_MIN_COVERAGE` | 0.9 | — | — |
| `SHOP_FX_AUTO_ENABLED` | false | `SHOP_FX_ENABLED=true`、`SHOP_FX_AUTO_ACTOR_USERNAME`、先人工設定基準匯率 | 設為 false；已寫入的匯率保留 |
| `SHOP_PUSH_PROVIDER` | `mock` | `real` 需要 VAPID（Web）或 FCM 服務帳號、`SHOP_PUSH_DEVICE_KEY`、`SHOP_PUSH_WORKER_ENABLED=true` | 改回 `mock` |
| `SHOP_PUSH_FCM_ENABLED`、`SHOP_PUSH_FCM_SERVICE_ACCOUNT_PATH` | false | Firebase 專案（作者本人建立） | 設為 false |
| `SHOP_SECURITY_CLIENT_IP_HEADER`、`SHOP_SECURITY_CLIENT_IP_TRUSTED_PROXIES` | 空、loopback | 反向代理必須以自己看到的對端位址覆寫該 header | 清空 |
| `SHOP_SECURITY_LOGIN_IP_LIMIT_ENABLED` | false | **必須先設定 client-ip header 並驗證**，否則全站共用一個代理 IP | 設為 false |
| `SHOP_CHECKOUT_LEGACY_DIRECT_ENABLED` | true | **新版 App 發布且使用者更新後**才可設為 false；現在也會擋舊版購物車下單 | 設為 true |
| `SHOP_I18N_ENABLED` | false | 先匯入譯文（`CATALOG_I18N_IMPORT.md`） | 設為 false |

其他開關（promotions、loyalty、stock、finance、imports、reviews、recommendations、privacy、risk、customer-mfa、login-alerts、models、oidc）的行為沒有改變，照 `COMMERCE_V3_DEPLOYMENT.md` §5 的順序啟用。

## 5. Server Claude 部署與啟用順序

1. 等三個 repo 的 PR 都通過 `verify` CI 後才合併；`package-lock` PR 先執行 contract switch。合併後 CD 會照常部署。啟用任何新開關前，先執行第 6 節的備份。
2. **AI**：
   - 先探測現有推論服務的契約（AI 文件 §3）：Ollama 原生介面或 OpenAI 相容。
   - 設定 provider、模型 alias、`SHOP_AI_EMBED_INDEX_KEY`。
   - 依 DEPLOYMENT §8 暫停 CD、建立索引、暖機。
   - 從 `/admin/ai` 確認涵蓋率，再開啟 support 與 image-search。
   - 不要重新下載模型，也不要重啟其他專案的服務。
3. **譯文**：照 `CATALOG_I18N_IMPORT.md` 先在沙盒試跑再正式寫入，然後開啟 `SHOP_I18N_ENABLED`。
4. **匯率**：照 `FX_AUTO_UPDATE.md`：先人工設定基準 → 建立 `fx_auto` 員工紀錄 → 開啟自動更新 → 觀察 `auto.lastRun`。
5. **安全**：
   - 先設定 `SHOP_SECURITY_CLIENT_IP_HEADER` 並驗證，之後才開啟 login-ip-limit。
   - privacy、risk、customer-mfa 照 §5 原順序。
   - legacy-direct=false **最後才做**，且要等新版 App 發布後。
6. **第三方登入與推播**：作者完成 `OAUTH_PUSH_SETUP.md` A1–A4 之後，先在沙盒、再到正式機。只用作者本人的帳號與裝置驗收。
   - 第三方登入可依此步驟啟用。
   - **正式機推播維持 `SHOP_PUSH_PROVIDER=mock`、`SHOP_PUSH_FCM_ENABLED=false`、不設定 VAPID**，直到第 15 節的登出撤銷問題修正並驗收；沙盒可以只用作者本人的裝置與瀏覽器測試。
7. 每一步啟用後，跑既有的唯讀 smoke 並監看 30 分鐘；有異常就照第 7 節回退。

## 6. 資料變更與備份

- 本輪**沒有 schema 變更**。新資料只寫入既有資料表：
  - `product_translation`、`catalog_master_translation`、`catalog_translation_event`：譯文匯入。
  - `exchange_rate`：自動匯率，本身即為稽核，不可修改。
  - `product_embedding`、`ai_knowledge_chunk`：換索引鍵後重建。
  - `push_delivery`、`customer_push_device`：實際推播。
- 啟用任何新開關、匯入譯文或建立索引之前，照既有程序備份 DB，並在隔離副本上演練還原。

## 7. 安全回退

所有新功能都能以開關即時關閉，不需要回退映像：

- `SHOP_AI_ENABLED=false`，或把 provider 改回 `ollama`。
- `SHOP_FX_AUTO_ENABLED=false`。
- `SHOP_PUSH_PROVIDER=mock`。
- `SHOP_I18N_ENABLED=false`。
- `SHOP_OIDC_ENABLED=false`。
- `SHOP_SECURITY_LOGIN_IP_LIMIT_ENABLED=false`。
- `SHOP_CHECKOUT_LEGACY_DIRECT_ENABLED=true`。

需要回退映像時，依 `COMMERCE_V3_DEPLOYMENT.md` 的回退基準處理。本輪沒有 migration，因此回退本輪映像不會留下 schema 不相容；但新寫入的譯文、匯率、推播紀錄會保留在資料表中。

## 8. 仍需作者本人提供的憑證或操作

1. **3D 模型授權**：同意 Tencent Hunyuan 3D 社群授權（或改選 MIT 的 TRELLIS，可能需要 16 GB 以上 VRAM）後，才能下載並生成模型。
2. **Android SDK**（選擇性）：只有要在本機建置或使用模擬器時才需要，並需接受 Android SDK License（下載約 3–10 GB）。release APK 已改由 GitHub Actions 建置並驗證（第 12 節）。
9. **App 正式發布**：以商家正式簽章（不是沙盒示範金鑰）建置、發布新版 App，是關閉 legacy-direct 與開啟 App 第三方登入的前提。
3. **Google OAuth、LINE Login channel、Firebase 專案**：照 `OAUTH_PUSH_SETUP.md` A1–A3 建立，並提供憑證。
4. **App 簽章憑證的 SHA-256 指紋**，用於 `/.well-known/assetlinks.json`（App Links）。
5. **以圖搜圖是否新增 CLIP 推論服務**（評估文件第 4 節的選項 1、2、3）。
6. **Dependabot security updates**（repo 設定，目前關閉）是否開啟。
7. **`shop_admin` 綁定 MFA**（正式後台），以及 12/08 到期的 CD token（前一輪待辦）。
8. **正式政策、退貨條款、隱私權政策的英日譯文**：需要人工撰寫與確認。

## 9. 尚未完成的真機驗收

- [ ] Android App：FCM 前景、背景、未開啟三種狀態；deep link；登出後解除註冊；Google／LINE 登入。
- [ ] 瀏覽器 Web Push：Chrome、Edge、Firefox、Android Chrome；iOS Safari PWA。
- [ ] 3D：手機觸控、AR（ARCore 裝置；iOS Quick Look 目前沒有 USDZ）。
- [ ] 以上都沒有在真機上執行過，不可視為通過。

## 10. 無法免費完成的項目

- Apple 登入、iOS APNs 推播、iOS 原生 App 上架：都需要付費的 Apple Developer 資格（暫緩）。
- 真實金流、電子發票、物流：本輪範圍外，維持 mock。

## 11. CI 與資安

- **OSV-Scanner**（google/osv-scanner-action v2.7.1，以 commit SHA 釘選）：
  - 三個 repo 都在 PR 上執行，只在 PR 新增漏洞時失敗；另有每週排程掃描。
- **Dependabot**：每月一次、限制同時開啟的 PR 數、修補版合併成一支 PR；Spring Boot 的大、小版本升級改由人工規劃。Web 的 npm PR 會修改 `package-lock`，需要 contract switch。
- **Secret Scanning 與 Push Protection**：三個 repo 都已啟用（GitHub 設定）。
- **App PR CI**（`app-pr-verify.yml`）：format、analyze、test、debug APK，不簽章也不發布。
- **App release APK**（`android-sandbox-apk.yml`）：在 PR 分支手動執行時只建置沙盒示範金鑰簽章的 release APK 並保留為 workflow artifact；只有 main 才會發布 `sandbox-latest` release。
- **本機 OSV 掃描結果**：
  - App 0 組。
  - Web：vue-i18n 由獨立 PR 修補；minimatch 只在開發工具使用，不升大版本。
  - API 由 148 組降到 32 組。剩下的都在 Spring Framework 6.1、Spring Security 6.2、Boot 3.2 本身，需要升到 Boot 3.5 系列，應另外規劃並完整回歸測試。Logback 1.5 與 Boot 3.2 不相容，維持 1.4.14（剩餘漏洞最高 CVSS 5.9）。
- **35 個舊階段 Draft PR**（API #22–#34、Web #28–#39、App #14–#23）：已確認全部提交都包含在 main，並在各 PR 留言註記整合 PR 編號與建議關閉原因。**沒有關閉任何 PR，也沒有刪除分支**；關閉清單即上述 35 個 PR，由作者決定。

## 12. 測試證據

（下方數字為本輪實際執行結果；未執行的項目會標明。）

- API 全套（Boot 3.2.12＋修補版覆寫，本機隔離 DB）：`mvn test` **779 項，0 失敗、0 錯誤、24 略過**（含 `push/config.fcmEnabled` 測試；之後新增的搜尋回歸測試與相關 4 個測試類別 25 項另行通過）（略過的是需要額外環境的 opt-in 測試：ImageIntegration 17、SandboxSeeder 2、Redis 2、各 1 的 fixture 類，不是本輪新增）。
- AI：單元與整合測試共 64 項通過；llama.cpp 真模型 smoke 通過；瀏覽器 AI e2e 18/18（llama.cpp 後端）。
- 業務 e2e（figura-web `scripts/e2e/v3_business_e2e.mjs`，16 個業務流程，本機隔離環境）：2026-12-09 以 Web `de67d75` 重跑 **70 PASS／0 FAIL／1 SKIP**，107 秒結束。SKIP 的是個資實際匿名化（7 天冷靜期，已驗證提早執行回 409）。
  - Vite 關閉驗證（三種結束方式，結束後 `vite.js` 程序數皆為 0）：正常完成 exit 0；中途致命錯誤（故意給錯誤的管理員密碼）exit 1、67 秒；API 未啟動 exit 1、63 秒。
  - 實跑時修正的 API 問題：關鍵字搜尋的查詢含標點後 1 字片段（如 `Ver.2`、`-0`）時整個查不到 → 只要求 2 字以上的片段（新增 `keywordSearchIgnoresOneCharacterSegmentsThatNgramCannotIndex`）。
  - 部署文件漏列 `shop.imports.worker-enabled` → 已補進 DEPLOYMENT §5 與 Server 提示詞。
- **Codex 最終唯讀審查**（三個 repo）：0 P0、2 P1、9 P2、3 P3，全部已處理；離線登出問題列為 FCM 阻擋條件（第 15 節）。
  - P1：App OIDC 成功狀態應為 `LOGGED_IN`，已修正；e2e 改為先核對 `/api` 代理目標是 loopback。
  - P2：
    - 搜尋先做 NFC 正規化並保留附加符號，分解的假名不再被切開。
    - App 的 LINK 流程不在冷啟動時續作。
    - FCM token 更新只重新註冊仍啟用的裝置、先停用舊列，遇到未確認寫入時保存最新 token。
    - e2e 的下載等待、QR 遮罩、付款未結清訂單清理。
  - P3：直接預購未確認操作的數量還原、Web 推播頁的 REAL 說明、匯出逐列斷言。
  - 未修正、改列阻擋條件：離線登出時無法補做推播裝置撤銷（第 15 節）。
  - 之後 Codex 對修正做了 4 輪唯讀複核：8 → 4 → 2 → 1 項，全部修正。
  - 2026-12-08～09 最終複核：1 P1（e2e 只檢查設定檔，沒有確認實際使用的前端）＋3 P2（FCM 輪替與使用者移除裝置的競爭、推播中途不可用時丟失 token、結果未知時停止自動補做）→ 修正；再複核 1 P2（移除在輪替失敗後才完成）→ 修正；最後一輪 **No findings**。
    - e2e 現在一律自行啟動 Vite（本 repo `vite.config.ts`、隨機 loopback port、以環境變數強制代理到本機 API），拒絕 `SHOP_FRONTEND_URL`，結束時關閉 Vite。
- 譯文工具本機整合：16/16。
- 匯率：`FxAutoUpdaterTest` 3 項、`FxAutoUpdaterIntegrationTest` 2 項。
- 推播：`push/config` 新增 `fcmEnabled`（`enabled` 仍只代表 Web Push，App 依 `fcmEnabled` 判斷）；`PushSendersTest` 9 項（含 RFC 8291 測試向量）、`NotificationOidcCommerceIntegrationTest` 19 項。
- 安全：`ClientIpTest` 4 項、`LegacyDirectOrderDisabledIntegrationTest` 2 項。
- Web：build（vue-tsc）通過、`npm test` 95/95、i18n audit 模板 0。
- App（`42cd264`，合併 i18n、直接預購、OIDC、FCM 與最終複核修正後）：analyze 無問題、test **298 通過**、2 項略過（既有 opt-in）、Web build 通過。
- App release APK：[workflow run 48198759916](https://github.com/jackteng-dev/figura-app/actions/runs/48198759916)，在 `feat/v3-final-activation`（`42cd264`）手動執行：verify、`flutter build apk --release`（以沙盒示範金鑰簽章、69.0 MB）成功，artifact `Figura-sandbox-apk`（68,999 KB，保留至 2026-12-23）；**發布步驟 skipped，沒有建立 release**。未在真機安裝。

## 13. PR 與 CI（2026-12-09 確認）

| Repo | PR | 最新 commit | CI | 合併條件 |
|---|---|---|---|---|
| figura-api | [#36](https://github.com/jackteng-dev/figura-api/pull/36) | `7097010` | verify、OSV 通過 | 一般合併 |
| figura-web | [#41](https://github.com/jackteng-dev/figura-web/pull/41) | `de67d75` | verify、OSV 通過 | 一般合併 |
| figura-web（package-lock） | [#42](https://github.com/jackteng-dev/figura-web/pull/42) | `6ff8a5b` | verify 通過 | **先在伺服器執行 contract switch** |
| figura-app | [#25](https://github.com/jackteng-dev/figura-app/pull/25) | `42cd264` | verify、OSV 通過；release APK 建置通過 | 一般合併；合併到 main 會自動發布沙盒 APK（`sandbox-latest`） |

四個 PR 都是 OPEN、可合併，沒有任何 PR 被合併，也沒有部署。

收尾後的 PR head（2026-12-09）：Web #41 `6955432`、App #25 `85fda9e`；API #36 是包含本文件的最後一個文件 commit（以 GitHub 為準）。這些收尾 commit 都只改文件。表中「最新 commit」是收尾前的 head（API `7097010` 本身也只改文件，最後一個程式變更是 `030cf21`）。

## 14. CLIP、3D、第三方登入、推播的狀態分類

| 功能 | 已實作並測試 | 只有評估 | 仍需外部條件 |
|---|---|---|---|
| 以圖搜圖（CLIP） | 無：正式程式仍用 v1 簽章（dHash＋色彩直方圖），行為未改 | CLIP ViT-H-14 離線評估 Top-1 99.6%（v1 為 32.6%）；三個導入選項與建議（`IMAGE_SEARCH_EVALUATION.md` §4） | 作者決定伺服器資源與選項；選定後才開發推論服務、`image_embedding` 表與開關 |
| 3D 模型 | GLB 上傳驗證、草稿／啟用與版本、公開讀取（Range、ETag、CORS 預檢修正）、Web／App 展示與載入失敗退回圖片、AI 生成強制標示；`glb_report.py`、`make_test_glb.py` | 免費生成方案比較（Hunyuan3D、TRELLIS 等）與建議流程 | 作者同意 Hunyuan3D（或 TRELLIS）授權；本機無生成模型與 Blender；真機 AR 驗收；iOS 無 USDZ |
| 第三方登入（Google／LINE） | Web：既有實作已核對；App：App Links＋PKCE、`LOGGED_IN`／`LINKED` 狀態、LINK 冷啟動不續作，有單元測試 | — | 作者建立 Google OAuth 與 LINE Login channel（A1、A2）；App 正式簽章 SHA-256 與 `assetlinks.json`；新版 App 發布；作者本人帳號真機驗收。Apple 登入需付費資格（暫緩） |
| 推播 | Web Push Sender（RFC 8291）與 Web 接收端；FCM v1 Sender；App FCM 註冊與 token 輪替；`push/config.fcmEnabled` | — | Firebase 專案與服務帳號（A3）；VAPID 金鑰（A4，免帳號）；Chrome／Edge／Firefox／Android／iOS PWA 與 Android 真機驗收。**FCM 與 Web Push 都有阻擋條件（第 15 節）**。iOS APNs 需付費資格（暫緩） |

## 15. 正式啟用推播的阻擋條件：登出不撤銷推播裝置

**未修正。** 正式機必須維持 `SHOP_PUSH_PROVIDER=mock`、`SHOP_PUSH_FCM_ENABLED=false`、不設定 VAPID，直到下列問題修正並以作者本人的裝置與瀏覽器驗收。

- **App（FCM）離線登出**：App 登出時會嘗試 `DELETE push-devices/{id}` 並刪除 Firebase token，離線或伺服器無法連線時兩者都可能失敗；App 仍會清除本機登入與裝置紀錄。伺服器上的裝置仍是啟用、Firebase token 仍有效，舊帳號的通知會繼續送到這支手機（可能被下一位使用者看到）。登出後 App 已沒有身分可以補做。
- **Web Push 登出（連線正常也一樣）**：2026-12-09 收尾時確認，Web 的登出只呼叫 `POST /auth/logout` 並清除前端狀態，**不會**刪除推播裝置，也不會取消瀏覽器訂閱。在「推播裝置」頁按移除只會停用伺服器上的裝置，同樣不會取消瀏覽器訂閱（`unsubscribe()` 只在註冊衝突時呼叫）。共用電腦或瀏覽器時，登出後仍會收到舊帳號的通知。
- 根因：`customer_push_device` 沒有綁定登入 session 或 login device；伺服器端登出與 refresh token 撤銷都不會停用推播裝置。
- 修正方向（需新里程碑，含新 Flyway migration，不在本輪）：推播裝置綁定登入 session／login device，登出、session 撤銷、refresh 失效時由伺服器在同一交易停用；送出前核對 session 仍有效；Web 登出時取消瀏覽器訂閱；App 另保存待撤銷紀錄供下次啟動補做。修正後兩種推播都要重新驗收。

## 16. 最終 Server 部署交接

1. **合併**（作者）：API #36、Web #41、App #25 可一般合併；Web #42 先 contract switch。合併後 CD 自動部署 API／Web；App 合併到 main 會自動建置並發布沙盒 APK。
2. **部署後確認**：映像版本與 commit 一致；Flyway 版本不變（本輪沒有 migration）；唯讀 smoke 通過。
3. **啟用順序**：照第 5 節與 `SERVER_CLAUDE_FINAL_ACTIVATION_PROMPT.md`：AI → 譯文 → 匯率 → 其餘 V3 開關（imports 同時開 worker）→ 登入 IP 限流 → 第三方登入（等作者 A1、A2）→ legacy-direct=false（最後，等新版 App 發布）。
4. **不要啟用**：正式機推播（FCM 與 Web Push，第 15 節）；3D 生成（等授權）；CLIP（等作者決定）。
5. **每一步**：備份 DB → 沙盒 → 正式 → smoke → 監看 30 分鐘 → 記錄；異常依第 7 節以開關回退。
6. 不連線或下載正式 DB 到本機；本機開發在本輪結束後停止。
