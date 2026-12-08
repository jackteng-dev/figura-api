# Commerce V3 最終功能補齊與正式機啟用交接（2026-12-08）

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
| figura-app | `feat/v3-final-activation` | 介面英日文補齊（+416 key）、PR CI | — |
| figura-app | `feat/v3-app-auth-push` | 直接預購改走統一結帳、Google／LINE 登入（App Links）、FCM（⏳ Codex 進行中） | `pubspec.lock`（App 不受 CD 保護） |
| figura-web | `test/v3-business-e2e` | 業務流程端到端腳本（⏳ Codex 進行中） | — |

PR 編號與 CI 結果見第 13 節（開 PR 後填入）。

## 2. 完成項目總覽

| 需求 | 狀態 | 文件 |
|---|---|---|
| 二、多語系：介面資源 | ✅ Web 模板中無法翻譯的文字 1,747 → 0；App +416 key；build 與測試通過 | Web／App HANDOFF |
| 二、多語系：95 件商品與 17 個主檔的英日譯文 | ✅ 固定句型＋名稱表，事實與高度直接取自原文，不經模型改寫 | `CATALOG_I18N_IMPORT.md` |
| 二、譯文匯入工具 | ✅ dry-run、錯誤報告、冪等、版本衝突、原文鎖定核對；本機整合測試 16/16 | 同上 |
| 二、政策、FAQ 譯文 | ⚠️ 依原契約，政策頁不提供譯文（en／ja 標示「以中文為準」）。正式政策譯文需人工確認，本輪不發布 | — |
| 三、免費匯率 | ✅ ExchangeRate-API 為主、currency-api（CC0）交叉核對；異常變動留給人工；不需 migration | `FX_AUTO_UPDATE.md` |
| 四、3D 生成 | ❌ 本機沒有 3D 生成模型；Hunyuan3D 需要作者同意授權。已完成品質檢查與測試模型工具、流程文件，並修正公開模型 CORS 預檢 | `MODEL_3D_PIPELINE.md` |
| 五、Google／LINE 登入 | ✅ Web（既有實作已核對安全性）；⏳ App（App Links）；❌ 需要作者建立 OAuth 應用程式 | `OAUTH_PUSH_SETUP.md` |
| 六、Web Push、FCM | ✅ 真實 Sender（RFC 8291 測試向量、FCM v1）與 Web 接收端；⏳ App FCM；❌ 需要 Firebase 專案與真機驗收 | 同上 |
| 七、AI | ✅ OpenAI 相容 Provider（llama.cpp）；以本機 llama.cpp 直接載入正式機同款 GGUF，e2e 18/18 | `AI_PROVIDER_DEPLOYMENT.md` |
| 七、以圖搜圖 | ✅ 已評估：CLIP Top-1 99.6%，現有方法 32.6%。⚠️ 導入需要新增推論服務，待作者決定 | `IMAGE_SEARCH_EVALUATION.md` |
| 八、安全開關檢查 | ✅ 修正 2 個缺口（代理後 IP 限流、舊版購物車下單繞過運費）；❌ App 直接預購是關閉 legacy-direct 的阻擋項（App PR 修正中） | `SECURITY_ACTIVATION_CHECKS.md` |
| 九、業務操作 e2e | ⏳ 腳本撰寫中；AI e2e 18/18、譯文工具 16/16、匯率與推播整合測試已完成 | — |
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
2. **Android SDK**：本機建置或使用模擬器需要安裝 Android SDK，並接受 Android SDK License（下載約 3–10 GB）。不安裝的話，APK 由 GitHub Actions 建置。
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
- **本機 OSV 掃描結果**：
  - App 0 組。
  - Web：vue-i18n 由獨立 PR 修補；minimatch 只在開發工具使用，不升大版本。
  - API 由 148 組降到 32 組。剩下的都在 Spring Framework 6.1、Spring Security 6.2、Boot 3.2 本身，需要升到 Boot 3.5 系列，應另外規劃並完整回歸測試。Logback 1.5 與 Boot 3.2 不相容，維持 1.4.14（剩餘漏洞最高 CVSS 5.9）。
- **35 個舊階段 Draft PR**（API #22–#34、Web #28–#39、App #14–#23）：已確認全部提交都包含在 main，並在各 PR 留言註記整合 PR 編號與建議關閉原因。**沒有關閉任何 PR，也沒有刪除分支**；關閉清單即上述 35 個 PR，由作者決定。

## 12. 測試證據

（下方數字為本輪實際執行結果；未執行的項目會標明。）

- API 全套（Boot 3.2.12＋修補版覆寫，本機隔離 DB）：`mvn test` **779 項，0 失敗、0 錯誤、24 略過**（含 `push/config.fcmEnabled` 測試；之後新增的搜尋回歸測試與相關 4 個測試類別 25 項另行通過）（略過的是需要額外環境的 opt-in 測試：ImageIntegration 17、SandboxSeeder 2、Redis 2、各 1 的 fixture 類，不是本輪新增）。
- AI：單元與整合測試共 64 項通過；llama.cpp 真模型 smoke 通過；瀏覽器 AI e2e 18/18（llama.cpp 後端）。
- 業務 e2e（figura-web `scripts/e2e/v3_business_e2e.mjs`，16 個業務流程，本機隔離環境）：**70 PASS／0 FAIL／1 SKIP**。SKIP 的是個資實際匿名化（7 天冷靜期，已驗證提早執行回 409）。
  - 實跑時修正的 API 問題：關鍵字搜尋的查詢含標點後 1 字片段（如 `Ver.2`、`-0`）時整個查不到 → 只要求 2 字以上的片段（新增 `keywordSearchIgnoresOneCharacterSegmentsThatNgramCannotIndex`）。
  - 部署文件漏列 `shop.imports.worker-enabled` → 已補進 DEPLOYMENT §5 與 Server 提示詞。
- **Codex 最終唯讀審查**（三個 repo）：0 P0、2 P1、9 P2、3 P3，全部已處理或記錄。
  - P1：App OIDC 成功狀態應為 `LOGGED_IN`，已修正；e2e 改為先核對 `/api` 代理目標是 loopback。
  - P2：
    - 搜尋先做 NFC 正規化並保留附加符號，分解的假名不再被切開。
    - App 的 LINK 流程不在冷啟動時續作。
    - FCM token 更新只重新註冊仍啟用的裝置、先停用舊列，遇到未確認寫入時保存最新 token。
    - e2e 的下載等待、QR 遮罩、付款未結清訂單清理。
  - P3：直接預購未確認操作的數量還原、Web 推播頁的 REAL 說明、匯出逐列斷言。
  - 記錄未改：離線登出時無法補做推播裝置撤銷（登出後沒有身分可用）。
  - 之後 Codex 對修正做了 4 輪唯讀複核：8 → 4 → 2 → 1 項。剩下的項目都已修正：
    - App FCM token 輪替：序列化、先記錄 token、退役標記、避免重試迴圈。
    - e2e 代理檢查最後改用 Vite 自己的 `loadEnv` 解析每個 mode。
  - 最後一輪修正沒有再送 Codex 複核；最終狀態為三個 PR 的 CI 全過，業務 e2e 70／0／1。
- 譯文工具本機整合：16/16。
- 匯率：`FxAutoUpdaterTest` 3 項、`FxAutoUpdaterIntegrationTest` 2 項。
- 推播：`push/config` 新增 `fcmEnabled`（`enabled` 仍只代表 Web Push，App 依 `fcmEnabled` 判斷）；`PushSendersTest` 9 項（含 RFC 8291 測試向量）、`NotificationOidcCommerceIntegrationTest` 19 項。
- 安全：`ClientIpTest` 4 項、`LegacyDirectOrderDisabledIntegrationTest` 2 項。
- Web：build（vue-tsc）通過、`npm test` 94/94、i18n audit 模板 0。
- App（合併 i18n、直接預購、OIDC、FCM 後）：analyze 無問題、test 291 通過、2 項略過（既有 opt-in）、Web build 通過。

## 13. PR 與 CI（開 PR 後更新）

| Repo | PR | CI |
|---|---|---|
| figura-api | #36 | 第一次 verify 失敗（推播設定測試沒跟著更新），已修正後重跑；OSV 通過 |
| figura-web | #41 | verify、OSV 通過 |
| figura-web（package-lock） | #42 | verify 通過；合併前需要 contract switch |
| figura-app | #25 | verify、OSV 通過（Codex 審查修正後重跑） |
