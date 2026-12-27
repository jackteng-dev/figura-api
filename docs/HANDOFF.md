# Figura（原 ELPSY Shop） 後端交接
## 2026-12-28 發票與配送隔離補強

profile 回傳 writable，停用環境拒收 invoice 並保持舊結帳可用。驗證移到重送判斷後，僅儲存預設要核對版本。補測合併、顧客與員工讀取、標籤、保留期滿清除、金額錯誤交易回滾。mvn package 337 通過、508 略過。未修改受保護路徑。待新版隔離驗證及審查。

## 2026-12-28 結帳發票快照

CheckoutPayloads、CheckoutService、InvoiceService 接受選填 invoice.profile 及 saveDefault。只有明確勾選才依版本更新預設，驗證、子單、會員設定同交易，重送先核對原始指令。原始出貨單 destination 的私有欄位保存本次開票資料，依不可變 checkout_group_order 查詢，不追蹤會被合併的 shipment_item。ShipmentReader、WarehouseService 採配送白名單，出貨與標籤不回傳買受人。隱私刪除會覆蓋整份 destination。舊訂單缺快照時相容舊行為。若回退程式，須保留配送欄位白名單，以免舊版直接輸出完整 JSON。

公開沙盒未指定 finance 時可儲存模擬發票偏好，明確停用仍優先，沒有開啟自動開票、對帳或真實金流。未動 schema 或受保護檔。JDK 21 mvn package 337 通過、508 略過。本機 Docker 無回應，新 FinanceInvoiceIntegrationTest 混合訂單、變更預設、重播、回滾與出貨資料隔離待分支隔離驗證與獨立審查。

## 2026-12-27 台灣超商門市資料與每週更新

PickupCatalog、CheckoutController 及 CheckoutService 由主機提供 OSM 門市快取。支援壓縮目錄與單店確認，以內容版本防止下單前換址，原訂單快照不變。無物流商建單或實際寄送。更新程式與排程見 tools/pickup/README.md。同步資料留在 Git 外。未改受保護路徑、資料庫及既有發布流程。

Geofabrik 2026-12-26T21:21:21Z 初次擷取 11,824 筆，22 縣市，缺漏店名、店號及詳細地址依來源處理。過期、缺品牌與筆數跌落測試拒絕替換。JDK 21 mvn package 337 項通過、507 項略過，另跑本機全新隔離 MySQL、Redis 的 14 項測試全數通過。待同版審查、驗證、主機排程及 Chrome 實測。

## 2026-12-27 超取下單結果核對

CheckoutController、CheckoutService、JwtAuthenticationFilter 增加 GET /customer/checkout/requests/{requestId}。僅以已登入顧客與操作編號讀取結帳結果，不回傳取貨人或電話，不建立新訂單。查無或其他顧客均 404，未提交交易可能稍後才查得到。沒有變更資料庫或受保護路徑。

JDK 21 mvn package 通過。首次隔離測試得到 403，加入顧客 GET 路由後重跑，隔離 MySQL、Redis 的 13 項測試通過，含跨帳號、查無及成功核對。待獨立審查、驗證、自動發布與前端核對。

## 2026-12-27 超商取貨聯絡人與門市座標

CheckoutPayloads、CheckoutService、OrderService 及 PreorderOrderService 讓超取獨立提供 pickupContact.recipientName、phone 和 pickupStoreId，伺服器驗證並建立當次群組與子單的門市快照，不寫會員地址。門市不參與共用住宅風控。宅配沿用本人地址及版本。沿用舊格式的超取客戶端與重送指紋相容。ShippingService 提供三品牌 15 個模擬地點，無真實物流。未改資料契約或受保護路徑。

JDK 21 mvn package 成功，336 通過、507 略過。另用全新隔離 MySQL 8.4、Redis 7 執行 ShippingIntegrationTest、SupportIntegrationTest、PickupSnapshotTest 共 13 項通過，包括空地址簿、混合訂單、直接購買、重送與錯誤輸入。待同版獨立審查、驗證與自動發布，前端再驗收選店。

## 2026-12-25 商店分類與導覽

SeoService 為四個分類與現貨入口提供三語固定標題，沿用篩選頁不索引策略，未知路徑仍查無頁面。未改商品、主檔或資料契約。SeoI18nTest 覆蓋分類、現貨、語系與網址參數。預設 Maven 指向 JDK 25 時既有 Lombok getter 編譯失敗，改用本機 JDK 21 執行 mvn package 成功，335 項通過、505 項因環境條件略過。待同版獨立審查、驗證與自動發布，和新版前台在本機 Chrome 核對頁面標題。

## 2026-12-25 預購情報與詳情頁

PreorderBatchController 和 PreorderBatchService 為公開列表新增 storefront=true 選項，保留原列表與詳情格式。新模式以原有公開條件核對商品與款式，加入主檔品牌、作品、公開圖庫主圖連結及概念圖標記。依台北時間做截止與到貨分類，先篩選及排序再分頁，舊有訂單、配額、付款不變。未改資料表與受保護路徑。

mvn package 通過，334 項通過、505 項因環境條件略過。另在全新 MySQL、Redis 和 SeaweedFS 執行 PreorderBatchIntegrationTest 及 SandboxSeederIntegrationTest，14 項全過，涵蓋原公開權限、分頁、品牌、價格、公開縮圖與欄位。待獨立審查與自動驗證，配合新版網頁驗收。
## 2026-12-25 公開行事曆商品縮圖

DiscoveryController 的公開 JSON 行事曆改由 CalendarService.publicCalendar 回傳原有事件欄位與選填 thumbnailUrl。每批最多 500 個不重複商品，一次查詢公開商品目前圖庫的主圖，優先使用現有 320px 版本，沒有縮圖則使用主圖。無圖商品不影響事件。保留原有公開、個人 ICS 及日期規則，不更動資料、resources 或受保護路徑。

mvn package 通過（334 通過、505 項需指定環境而略過）。本機全新隔離 MySQL、Redis、SeaweedFS 另執行 SandboxSeederIntegrationTest 2 項通過，檢查 JSON 既有欄位與縮圖連結。待分支驗證、獨立審查與自動部署，配合新版網頁檢查實際圖片與日期。
## 2026-12-25 展示站公開優惠活動

展示資料每日重建會移除手動新增的活動。SandboxSeeder 在原有訂單及 V3 基準完成後，透過 SandboxSeederV3 和 SandboxOffers 建立首購滿千折百、全館 95 折、兩件 9 折及滿兩千免運券。只在明確執行展示初始化且優惠已啟用時生效，沿用原權限、交易與稽核。新建活動至台北時間次年同日前一天 23:59，重跑不展延、不接手手動草稿、不重啟已暫停活動。保留原優惠碼和基準計數。未改資料表、受保護檔案或排程，一般啟動不補資料。

mvn package 通過，334 通過、505 項需特定環境而跳過。另以隔離 MySQL／Redis 跑 SandboxOffersIntegrationTest、SandboxSeederV3IntegrationTest、PromotionIntegrationTest，初次缺模擬退款設定，補齊測試環境後 12 項通過。另開全新 MySQL／Redis／SeaweedFS 並啟用優惠跑 SandboxSeederIntegrationTest，2 項通過，重跑後確認啟用的活動共 3 筆自動、1 筆領券、原優惠碼 1 筆。展示站現有資料已經由後台補齊，未執行線上重建。待審查、分支驗證與自動發布，之後可在下次每日重建後核對。

## 2026-12-24 通知中心分類與共用帳號隔離

DemoCustomerSeeder.sharedCustomer 沿用伺服器 demo 身分判定，CustomerAccountSecurityService 照常記錄安全事件，共用會員不再產生安全通知。NotificationCenterService 與 EngagementService 共用收件匣可見範圍，舊安全通知不進清單、計數、單筆及批次已讀。Web 與 mobile 查詢支援 group=ALL（預設）／ORDERS／PRODUCT／OFFERS／SECURITY，先篩選再計數分頁，未讀總數不隨分類改變。過往資料保留，未變更 migration、resources 或受保護檔案。

JDK 21 mvn package 成功，334 項執行、503 項略過。另用隔離 MySQL 8.4、Redis 7 執行 DemoCustomer、CustomerAccountSecurity、NotificationOidcCommerce、PrivacyRisk、Sandbox 五組整合測試，修正測試建帳與交易順序後共 59 項通過。測試環境已清除。待同版審查、驗證、主機自動部署與前台 Chrome 複測。未測實體手機。

## 2026-12-24 公用會員安全設定保護

CustomerAccountSecurityService 依 demo 設定及伺服器端會員身分判斷共用帳號。保留登入、本人登出及既有 MFA 挑戰，禁止公用會員變更 MFA、查看其他登入裝置與安全紀錄、撤銷其他工作階段、綁定第三方帳號、匯出或刪除帳號，並檢查既有刪除申請的核准與執行。CustomerPayloads.View 僅於共用會員回傳 sharedDemo，供網頁顯示。未動 migration、resources、資料庫與其他受保護路徑。

Windows Maven 預設 JDK 25 無法產生 Lombok 方法，切至與 CI 相同的 JDK 21 後 mvn package 通過，334 項執行、501 項略過。另用全新隔離 MySQL 8.4 和 Redis 7，補齊臨時帳密及模擬支付設定後，DemoCustomer、CustomerAccountSecurity、NotificationOidcCommerce、PrivacyRisk、Sandbox 五組整合測試 57 項通過，測試環境已清除。待審查、驗證與自動部署，配合網頁以本機 Chrome 測共用與個人會員。未測實體手機。

## 2026-12-23 共用開發流程

調整開發規則、交接及短分支驗證。推送 codex/ 分支觸發 devflow-verify.yml，審查與同版 verify 通過後才能快轉主線。沿用資料契約與部署保護。提交前核對變更範圍與 git diff --check，未在此工作目錄另跑本機建置。測試結果以同版 GitHub Actions 紀錄為準，後續核對發布狀態。

## 2026-12-18：沙盒示範 3D 模型（第 G 項後續，`feat/sandbox-demo-model`）

- **內容**：Seeder v3 收尾示範資料新增 `models`：把 #49 的自製 CC0 示範模型（`tools/models/figura-demo-figure.glb`，pom 打包到 `sandbox-models/`）經 `ProductModelService` 上傳、確認權利與比例、啟用，掛在 SKU 最小的已上架示範商品。操作編號由商品＋檔案 SHA 決定，重跑全部重播；員工退役後不重新啟用；已有他人模型不接手（`unsupported`）。
- **開關**：`shop.models.enabled` 與 `shop.models.write-enabled` 都開才執行，否則列入 `skipped`（會影響 `skipped == []` 驗收，見 `docs/SANDBOX.md`）。系統帳號角色新增 `models.write`、`models.write.patch`、`models.activate`。
- **不接手的競態**：啟用與所有權複查在同一交易，服務照原鎖序（員工→主檔 guard→商品）鎖住商品後再查一次；期間若出現他人模型，整筆啟用回滾並列入 `unsupported`（Codex 第一輪 P2）。
- **測試**：新增 `SandboxSeederDemoModelIntegrationTest` 4 項（打包檔案與 tools 檔相同；啟用、重跑不寫入、退役不復活；啟用前出現他人模型時回滾；不接手他人模型、找不到商品）。
- **部署**：無 migration、未動 `src/main/resources/`；`pom.xml` 新增 resources（不在資料契約）。

## 2026-12-17：App 最低支援版本（第 I 項，`feat/app-min-version`）

- **內容**：`AppVersionPolicy` 過濾 `/api/mobile/*`：`X-App-Version-Code` 低於 `shop.app.min-version-code` 時回 426 `APP_UPDATE_REQUIRED`（附 `minVersionCode`、`updateUrl`）。以下不檢查：`/api/mobile/app-config`、OPTIONS 預檢、viewer 下載的 3D 模型檔（GET／HEAD）。沒有標頭時，只有 `shop.app.require-version-header=true` 才拒絕。`GET /api/mobile/app-config` 公開，網站不受影響。
- **說明**：`docs/commerce-v3/APP_MIN_VERSION.md`（舊版 App 的行為與建議啟用順序）。
- **測試**：`AppVersionPolicyTest` 4 項、`AppVersionIntegrationTest`；`mvn package` 790 項、0 失敗、4 略過。Codex 兩輪：5 P2＋1 P3 修正；App 端見 figura-app `feat/production-flavor-min-version`。
- **部署**：預設關閉（min=0）；無 migration、未動 `src/main/resources/`。

## 2026-12-17：3D／AR 稽核與自製示範模型（第 G 項，`feat/demo-3d-model`）

- **稽核**：只接受 GLB，依內容驗證（拒絕外部 uri、Draco、meshopt、KTX2），上限 15 MiB；公開下載使用 `model/gltf-binary`＋`nosniff`；清理 worker 受 `shop.models.write-enabled` 控制（#44 後也受維護唯讀控制）；Web viewer 不從外部 CDN 載入，CSP 不需外部網域，但需 `'wasm-unsafe-eval'`（model-viewer 內建 WASM），有貼圖時需 `blob:`。不支援 USDZ 與 iOS AR（產品選擇，尚未驗收 iOS 實機）。詳見 `docs/commerce-v3/COMMERCE_V3_3D_WORKFLOW.md` 第 G 項。
- **示範模型**：`tools/models/figura-demo-figure.glb`（`make_demo_glb.py` 自製、CC0、38 KB、實際比例 0.18 m、每次產生的檔案相同），`DemoModelAssetTest` 驗證。
- **測試**：`DemoModelAssetTest` 2 項；`mvn package` 787 項、0 失敗、4 略過。Codex 兩輪：1 P2＋3 P3 修正後無發現。
- **待辦**：#43 合併後，再讓沙盒 seeder 自動附加此模型。

## 2026-12-17：自動匯率補強（第 D 項，`feat/fx-auto-hardening`）

- **稽核**：既有 `FxAutoUpdater` 已有：免費來源（ExchangeRate-API 公開存取＋CC0 currency-api 交叉核對）、只接受 HTTPS、資料過期／交叉核對不符／變動超過門檻／缺幣別或數值不合理就拒寫、不插在預排的手動匯率前。
- **補強**：
  - 手動匯率預設永遠優先（`shop.fx.auto.manual-hold=forever`，可設為一段時間）；偏差過大時，即使在保留中也會告警；
  - 公開匯率改以 CC0 的 currency-api 為預設來源，ExchangeRate-API 只作內部交叉核對（其條款禁止轉散布）；
  - 回應格式錯誤記為 `INVALID_DATA` 並告警，不重試；以 HTTP 連 loopback 需明確設定 `allow-loopback-http`（只給測試用）；
  - 異常結果以 WARN `FX_AUTO_ALERT` 記錄，供告警比對；
  - 新增 `shop.fx.auto.source-url`，舊的 `url` 仍可用。
  - 伺服器以 SNI egress 提供連線，不需 proxy 設定。
- **連線主機**：`cdn.jsdelivr.net`（主要）、`latest.currency-api.pages.dev`（主要來源連不上時的備援）、`open.er-api.com`（交叉核對）；2026-12-17 實測都沒有重新導向。
- **測試**：`FxAutoUpdaterIntegrationTest` 9 項（手動保留、永遠優先但大幅變動仍告警、核對來源格式錯誤、HTTP 需明確允許、JSON／過大／超出範圍／尾端多餘內容都視為資料錯誤、備援主機）、`I18nCommerceIntegrationTest` 15 項；`mvn package` 792 項、0 失敗、4 略過。Codex 五輪，第五輪無發現。
- **部署**：無 migration、未動 `src/main/resources/`；預設關閉。**注意**預設來源由 `er-api` 改為 `currency-api`；伺服器若已明確設定 `SHOP_FX_AUTO_SOURCE=er-api`，請改回預設。

## 2026-12-17：OIDC 稽核與 callback 路徑（第 F 項，`docs/oidc-audit`）

- **結論**：既有 OIDC 已符合要求，未修改主程式：state 只能用一次、nonce、PKCE S256、網站流程綁定發起的瀏覽器、只採用已驗證的 Email、只以 subject 對應帳號、綁定需重新驗證密碼、redirect URI 由設定提供、未設定時不顯示按鈕。詳見 `docs/commerce-v3/OAUTH_PUSH_SETUP.md`「OIDC 稽核與 callback 路徑」。
- **在提供者後台填寫的 redirect URI**：網站 `https://<網域>/shop/oidc/{google|line}/callback`、App `https://<網域>/app/oidc/{google|line}/callback`。**不是** API 路徑。
- **正式 App**：目前不支援 OIDC（App 只接受 443 埠，正式機在 8445 埠）；需要以 443 埠提供，並讓 `APP_LINK_HOST` 與 `figuraAppLinkHost` 一致，另外提供 `assetlinks.json`。
- **egress**：Google 需要 `accounts.google.com`、`oauth2.googleapis.com`、`www.googleapis.com`；LINE 需要 `access.line.me`、`api.line.me`。
- **測試**：新增 `unverifiedProviderEmailIsIgnored`；`mvn package` 786 項、0 失敗、4 略過。Codex 兩輪：2 P2＋2 P3 修正，第二輪 1 P2（Android host 設定），已補文件。

## 2026-12-17：推播隱私稽核與補強（第 E 項，`feat/push-privacy-audit`）

- **稽核**：推播內容只有固定標題、通用內文、站內連結與 tag（無個資）；端點 AES-GCM 加密；匯出含裝置清單（不含端點欄位）；FCM 金鑰只讀檔案路徑；沙盒 mock。詳見 `docs/commerce-v3/OAUTH_PUSH_SETUP.md`「推播隱私」。
- **補強**：
  - 停用即清除加密端點：解除註冊、撤銷全部登入、FCM／Web Push 回報失效、登出列出的裝置。舊資料由 `PrivacyService.expireExports` 每輪清 500 筆，不受開關影響。
  - 登出（web／mobile）可帶 `pushDeviceIds`：只有仍有效的 session 才能停用本人的裝置，而且先停用裝置再撤銷 session，失敗時可以重試。
  - 刪除帳號時清除 `notification_command` 的重送快照。
  - 行銷推播一律需要 `marketing_push=1`。
- **測試**：`NotificationOidcCommerceIntegrationTest` 新增 4 項、`PrivacyRiskIntegrationTest` 新增快照清除斷言；`mvn package` 789 項、0 失敗、4 略過。Codex 三輪：3 P2＋1 P3、2 P2 全部修正，第三輪無發現。
- **部署順序**：本 API 先部署，App（`feat/push-logout-device`）之後才發佈。Web 無此限制。無 migration、未動 `src/main/resources/`。

## 2026-12-17：遠端文字生成防護＋CLIP 契約草案（第 C 項，`feat/ai-chat-remote-guard`）

- **內容**：
  - 斷路器加半開（只放 1 個試探）與世代（過期回應不影響狀態）；
  - `AiChatGate`：並行 2、排隊 4、等候 10 秒，超過回 429；
  - 開路時在排隊前直接失敗（< 0.1 秒）；
  - 新設定 `shop.ai.connect-timeout`、`chat-max-tokens`、`chat-max-concurrency`、`chat-max-queue`、`chat-queue-timeout`、`staff-generations-per-minute`（6）；
  - `/admin/ai/status` 新增 `chat`、`clip`。
- **CLIP**：只交 `docs/commerce-v3/CLIP_CONTRACT_DRAFT.md`（自訂 `POST /clip/image-embeddings` 契約、V47 `product_image_clip` 提案）。待作者確認契約、migration 與模型後另開 PR。
- **測試**：`AiChatGateTest`（含過期回應）、`AiAdminGenerationGuardTest`、`OpenAiCompatibleAiProviderTest` 新增項；AI 整合 25/25；`mvn package` 0 失敗。Codex 兩輪：4 P2 修正，第二輪只剩 1 P3（文件）已修。
- **部署**：無 migration、未動 `src/main/resources/`；預設值保持現有行為。

## 2026-12-17：維護唯讀模式（第 B 項，`feat/maintenance-read-only`）

- **內容**：`MaintenanceMode`（記憶體狀態，不寫 DB、不重啟）＋`MaintenanceFilter`（Spring Security 之前，寫入請求 503 `MAINTENANCE_READ_ONLY`＋`Retry-After`）＋`SchedulingConfig` 包裝所有 `@Scheduled`（17 個工作，唯讀時略過）＋管理埠 actuator `maintenance`（`GET /actuator/maintenance/status`、`POST /actuator/maintenance/read-only`）。
- **開關**：`shop.maintenance.read-only.enabled`（無時限）、`SHOP_MAINTENANCE_READ_ONLY_AT_START`（預設 45 分鐘後自動解除）、`max-ttl-minutes` 240。
- **啟動**：唯讀啟動時 Flyway 只 validate、不 migrate（有待套用或驗證失敗就拒絕啟動）；`DemoAccountInitializer` 略過、`--sandbox.seed.dir` 拒絕；兩者與排程一樣計入 workers。
- **會寫入的 GET** 一併擋下：OIDC callback、CSV 匯出／報表、推薦碼。
- **說明**：`docs/commerce-v3/MAINTENANCE_READ_ONLY.md`（CD 使用順序、工作清單、限制）。
- **測試**：`MaintenanceModeTest`（含 classpath 掃描 JOBS 完全相同）、`ManagementDefaultsTest`、`DemoMigrationGuardTest`、`MaintenanceIntegrationTest`、`MaintenanceManagementPortIntegrationTest`（實際 HTTP）；`mvn package` 799 項、0 失敗、4 略過。Codex 三輪：2 P1／4 P2／2 P3 全部修正，第三輪無發現。
- **部署**：無 migration、未動 `src/main/resources/`；預設關閉，部署後行為不變。Web／App 橫幅另開 PR。

## 2026-12-17：沙盒 V3 收尾示範資料（第 H 項，`feat/sandbox-seeder-v3-demo-data`）

- **內容**：Seeder v3 新增 `SandboxSeederV3Demo`，全部經既有 service、以 `sandbox-seeder` 系統帳號寫入，各自受功能開關控制（關閉時列入 `skipped`）。
  - `translations`：`tools/i18n/demo-catalog-translations.json` 以 pom resources 打包到 `sandbox-i18n/`；以標題＋sourceSha 配對商品、以名稱配對主檔，只寫缺少的譯文。已補 Figura（品牌）、公仔（分類）。
  - `riskRules`：R1–R3 全部 REVIEW，並以統一結帳建立一筆 ≥ NT$20,000 的示範訂單，由 R2 產生 OPEN 事件。
  - `stock`：可售倉 `SANDBOX-B`，3 個 seed SKU 各調撥 2 件。
  - `imports`：一筆 `INVENTORY_ADJUST` 匯入，seeder 在系統帳號停用前同步執行 worker，未完成就失敗（可重跑）。
  - `privacy`：虛構帳號 1 筆待審刪除申請（註冊與申請同一交易）；示範會員同意維持 false。
  - 評價：`ReviewService` 拒絕 AI_CONCEPT 商品，不建立，列在新 key `unsupported`（不影響 `skipped == []`）。
- **原有 v3 五個 key 不變**；新增 key 只在開關開啟時出現。說明見 `docs/SANDBOX.md`。
- **測試**：`SandboxSeederV3DemoIntegrationTest` 2/2（含 `legacy-direct=false`、重跑無新寫入）、`SandboxDemoTranslationsResourceTest`、`SandboxSeederV3IntegrationTest`；`mvn package` 788 項、0 失敗、4 略過。Codex 唯讀審查 6 個 P2，5 個已修、複審無發現。
- **R1 預設停用**（作者 2026-12-17 決定）：共用內建示範會員的訪客在尖峰時段會被 R1 送審，所以沙盒建立 R1 但 `enabled=false`；R2、R3 啟用，摘要 `riskRules.disabledTypes` 回報 `ORDER_VELOCITY`。
- **部署**：無 migration、未動 `src/main/resources/`；`pom.xml` 新增 resources 設定（伺服器已確認 pom.xml 不在資料契約，不需要 contract switch）。部署後伺服器才加新 key 的驗收檢查。

## 2026-12-15：可信任代理支援 CIDR（`fix/client-ip-cidr`）

- **修改**：`shop.security.client-ip.trusted-proxies` 除了精確 IP，也接受 CIDR（IPv4／IPv6，例如 `172.16.0.0/12`），因為 gateway 每次被 CD 重建都可能換 IP。
  - IPv4-mapped 對端以 IPv4 比對。
  - 設定錯誤時啟動失敗：非 IP、前綴超出範圍、`/0`、主機位元不為 0。
  - 其餘行為不變：只接受單一值的 IP literal；拒絕把 XFF 設為 header；預設 loopback。
- **測試**：
  - `ClientIpTest` 9/9；
  - `mvn package` 785 項、0 失敗、24 略過。第一輪 `I18nCommerceIntegrationTest` 一項關鍵字搜尋因 MySQL 剛重啟偶發失敗，單獨重跑及完整重跑都通過，和本修改無關。
  - 和 Web `fix/gateway-real-client-ip` 的本機端到端 15/15：登入限流、登入紀錄、OIDC 限流、AI 限流，涵蓋 IPv4 與 IPv6。
- **部署**：一般程式變更，不需要 contract switch。設定沒有改之前行為不變。啟用順序見 figura-web `docs/REAL_CLIENT_IP.md`：Caddy 改完之後，才設定 `shop.security.client-ip.header`。

## 2026-12-08：V3 最終功能補齊（`feat/v3-final-activation`）

- **完整交接**：`docs/commerce-v3/COMMERCE_V3_FINAL_ACTIVATION_HANDOFF.md`；Server Claude 提示詞：`SERVER_CLAUDE_FINAL_ACTIVATION_PROMPT.md`。
- **AI**：新增 OpenAI 相容 Provider（llama.cpp `/v1`）與依角色的 Router，保留 Ollama；embed-index-key 加 BINARY 比對、涵蓋率門檻；斷路器依角色分開。以本機 llama.cpp b13054 直接載入 qwen3-8b、bge-m3 GGUF，瀏覽器 AI e2e 18/18（含英日查詢）。以圖搜圖評估：CLIP Top-1 99.6%，現行 32.6%（`IMAGE_SEARCH_EVALUATION.md`，導入待作者決定）。
- **譯文**：`tools/catalog_i18n.py`（只走 API、dry-run、sourceSha 比對、UUIDv5 冪等、原文在鎖內核對）與 95 件商品＋17 個主檔的 en／ja 譯文；本機整合測試 16/16。
- **匯率**：`FxAutoUpdater`（ExchangeRate-API＋CC0 currency-api 交叉核對，變動超過 5% 留給人工，沒有 migration）。
- **推播**：`WebPushSender`（RFC 8291 測試向量）、`FcmSender`（HTTP v1）、`PushRouter`（mock 或 real）。
- **安全**：`ClientIp`（只信任代理送來的單一值 header）；`legacy-direct` 擋住舊版購物車下單；JWT filter 對 null 使用者回 401；公開模型 OPTIONS 預檢放行。
- **依賴**：Boot 3.2.12，並以同一系列修補版覆寫 Tomcat、Netty、Spring、Jackson；OSV 148 → 32 組，剩餘需升到 Boot 3.5（另行規劃）。
- **CI**：OSV-Scanner、Dependabot。
- **測試**：見交接文件第 12–13 節。Codex 唯讀審查兩輪（第一輪 1 P1／5 P2／2 P3，第二輪 9 P2／4 P3），全部修正。
- **未完成**：
  - 3D 生成：需要作者同意模型授權。
  - App 端（直接預購、OIDC、FCM）與業務 e2e：Codex 進行中。
  - 所有真機驗收。

## 2026-12-02：AI 固定不思考、正式機模型與伺服器交付文件（`feat/v3-integration`）

- **變更**：`OllamaAiProvider` 的 chat 請求一律帶 `think:false`（作者決定不做開關）。依 API 實際提示詞比較：qwen3 8b 關閉思考準確度相當、快 5–10 倍；4b 關閉後明顯變差。`OllamaAiProviderTest` 斷言送出布林 false。
- **正式機模型（作者指定）**：chat＝qwen3 8b（Q4）、embedding＝bge-m3（Q8）；不使用 qwen3 4b 與 bge-reranker（API 無 rerank）。本機以官方 qwen3:8b Q4_K_M＋bge-m3 F16 瀏覽器測試最後 4 輪全過。
- **文件**：`COMMERCE_V3_DEPLOYMENT.md`（整合 PR #35／#40／#24、本次行為變更、發布時以 `git diff` 核對內容而非 SHA、§8 AI 啟用含索引寫入與 CD 基準協調）、`SERVER_CLAUDE_PROMPT.md`（第 4、6、8、12 步）、`COMMERCE_V3_AI_DEPLOYMENT.md`、`COMMERCE_V3_SERVER_HANDOFF.md`。
- **測試**：完整 `mvn -o test`（含圖片／Redis 整合）742 項 0 失敗 0 錯誤 2 略過。Codex 唯讀審查 0 P1、3 P2、2 P3，全部修正。
- **未完成**：伺服器上 GGUF 的實際服務方式（需是 Ollama 相容 API）與硬體延遲需由伺服器端確認。

## 2026-12-02：本機真模型 AI 驗收（`feat/v3-integration`）

- **模型**：作者電腦既有 qwen3:14b／qwen2.5:7b（F 槽），另下載 qwen3-embedding:0.6b；以獨立 Ollama（127.0.0.1:11435、`OLLAMA_NO_CLOUD=1`）執行，未動作者原本的 Ollama。
- **修正（真 bug）**：`@EnableScheduling` 只掛在帶條件的 Job 上，旗標全關時 AI 索引、點數、清理等排程完全不跑（jstack 無 scheduling 執行緒）。新增無條件 `config/SchedulingConfig`。demo／`orders.expiry-enabled=true` 的環境原本就有排程，行為不變。
- **修正**：營運問答選工具時提供台北今天日期；原本「最近 30 天」被換算成 2023 年。新增 `AiCommerceIntegrationTest.opsToolSelectionReceivesTodayInTaipeiForRelativeDates`。
- **瀏覽器驗收**：Web `scripts/e2e/v3_ai_e2e.mjs`。qwen3:14b：索引、智慧搜尋 3/3、政策問答 3/3、以圖搜圖、草稿皆通過；營運問答 3 輪中 2 輪通過，1 輪因模型呼叫超過 25 秒回 503；草稿 21 秒～逾時。qwen2.5:7b 快（1–2 秒）但混簡體、草稿誤列缺漏、營運問答無法對應。詳見 `COMMERCE_V3_AI_DEPLOYMENT.md`「本機真模型驗收」。
- **測試**：完整 `mvn -o test`（含圖片／Redis 整合）742 項 0 失敗 0 錯誤 2 略過。Codex 唯讀審查 0 P1、3 P2、1 P3（皆為 e2e 腳本強化與註解），已修正。
- **未完成**：正式主機硬體上的模型選擇與延遲（候選 qwen3:8b／4b，或為 qwen3 關閉思考模式需另做 API 設定）；未受控切換前不能啟用。

## 2026-12-02：V3 整合驗收（`feat/v3-integration`，基於 `feat/v3-release`）

- **整合分支**：三個 repo 各建 `feat/v3-integration`（含全部 V3 階段），作為一次受控切換用的整合 PR；未合併、未部署。
- **新增：直接購買／直接預購走統一結帳**：`POST /api/customer/checkout` 與 `GET /checkout/quote` 接受 `direct`（現貨 productId＋skuId 或預購 batchId），與購物車結帳同一套運費、優惠、點數、購物金計算，不讀不清購物車；冪等 fingerprint 含品項。原本直接購買「原價、免運、不套優惠」，可用來規避運費。
- **新開關** `shop.checkout.legacy-direct.enabled`（預設 true）：舊端點 `/customer/orders/direct`、`/customer/preorders` 關閉後只允許重送既有 requestId，新下單回 410。見 DEPLOYMENT §5、SERVER_HANDOFF。
- **修正**：`StaffAccessIntegrationTest` 長期 2 項錯誤是測試問題（共用測試庫的角色超過第一頁），改為逐頁查找。
- **測試**：完整 `mvn -o test`（含圖片／SeaweedFS 整合）**741 項：0 失敗、0 錯誤、2 略過**（V3 期間第一次全綠）。新增 direct 整合測試 3 項與 legacy 關閉測試 1 項。
- **瀏覽器驗收**：Claude 的 Playwright（Web repo `scripts/e2e/v3_browser_e2e.mjs`）84/84；GPT（Codex）獨立撰寫的 Playwright 105/106，唯一失敗是商品頁文案與新規則矛盾，已修正。兩者皆 0 個 JS 例外、0 個 5xx。
- **審查**：Codex 唯讀審查整合變更 0 P1、4 P2、1 P3，全部修正。
- **受保護路徑**：與各階段相同（V35–V46 migration）；本輪沒有新增 migration 或 resources 變更。
- **未完成**：真機／模擬器（本機無 Android SDK）、Ollama 模型（已安裝但沒有模型，下載需作者同意）、3D 真 GLB 互動、外部服務。

## 2026-12-02：Phase 15 部署交付文件（`feat/v3-release`，基於 `feat/v3-sandbox`）

- **完成**：`COMMERCE_V3_DEPLOYMENT.md`（合併策略、受控切換、上線順序、開關順序、回退）、`SERVER_CLAUDE_PROMPT.md`（伺服器端 Claude 提示詞，含安全邊界與確認關卡）、`COMMERCE_V3_ARCHITECTURE.md`、`COMMERCE_V3_FINAL_REPORT.md`；更新 TEST_REPORT 與 PROGRESS。
- **狀態**：Commerce V3 P1–P15 全部以 draft PR 存在，**未合併、未部署**。下一步由作者審閱並依 DEPLOYMENT.md 受控切換。

## 2026-12-02：Phase 14 Seeder v3（`feat/v3-sandbox`，基於 `feat/v3-perf`）

- **完成**：`SandboxSeederV3` 在 v2 核對完成後新增示範優惠碼、示範點數、示範參考匯率；摘要 `v3` 欄位另列基準，v2 數字不變。開關關閉的項目略過並說明。
- **測試**：`SandboxSeederV3IntegrationTest`（首次建立、重跑不重複、人工結束不復活）連跑兩次通過；`Sandbox*` 既有 30 項（含 v2 Seeder 95／64／8 驗收、需 SeaweedFS）通過。
- **未完成**：沙盒伺服器實際 reset 驗收（需作者在伺服器執行）。

## 2026-12-02：Phase 12 效能、監控與測試（`feat/v3-perf`，基於 `feat/v3-security`）

- **完成**：公開商品列表批次載入（消除 N+1）、Actuator＋Prometheus 於 loopback 管理埠、負載測試與測試資料腳本、效能與測試報告。
- **實測**：列表 p50 148→15ms、p95 258→35ms，整體 484→1,161 req/s，0 錯誤（本機、隔離 DB，數字見 COMMERCE_V3_PERFORMANCE.md）。
- **測試**：完整 `mvn -o package` 736 項，僅既有 2 項 StaffAccess 錯誤＋1 項單獨重跑通過的不穩定測試（InventoryIntegrationTest）。
- **注意**：pom.xml 新增相依；無 migration、未改 `src/main/resources`。

## 2026-12-02：Phase 11 Part B 個資、行銷同意、風險規則（`feat/v3-security`）

- **完成**：個資匯出（密碼再驗證、24h 一次、7 天到期、排除機密欄位）、刪除申請（7 天冷靜期、員工核准、blocker 檢查、匿名化與法定保留、保留到期匿名化工作）、行銷同意與歷史（PROMOTION Email／推播閘門）、限購與風險規則（BLOCK／REVIEW、付款暫停、核准／駁回取消）、secret 掃描與依賴報告腳本、SECURITY_REVIEW Part B。
- **實作者**：Claude（Codex 額度用完）。中途發現已停止的 Codex runner 仍在背景重試並把 Part B 檔案移到 `work/p11-resume-part-b`（未刪除），已終止 runner 並還原，Part A commit 內容確認未受影響。
- **重要檔案**：V46、`PrivacyService`、`RiskService`、`PrivacyRiskController`、`OrderService`／`PreorderOrderService`（評估與 hold）、`PaymentService`／`PreorderMoneyService`（付款暫停）、`NotificationEmailer`／`PushDispatcher`（同意閘門）、`scripts/security/*`。
- **測試**：`PrivacyRiskIntegrationTest`（5）、`PrivacyRiskDisabledIntegrationTest`（1）於隔離 DB／Redis 通過；完整 package 結果見 PR。
- **未完成**：Web／App 介面；OSV-Scanner／Dependabot 需作者啟用；隱私權政策文字與保留年限需作者確認。

## 2026-12-02：Phase 11 Part A 顧客帳號安全（`feat/v3-security`，基於 `feat/v3-i18n`）

- **完成**：顧客選用 TOTP MFA（setup／enable／disable／備用碼；密碼與 OIDC 登入都走 challenge）、依識別值的登入失敗鎖定（預設開啟）、登入裝置與 session 列表／撤銷、安全事件與新裝置登入 SECURITY 通知。V45 只新增表並放寬通知 CHECK。
- **實作**：Codex 實作大部分後兩個帳號額度用完，由 Claude 接手補齊：通知偏好 DTO 加入 SECURITY、5 個既有整合測試的 cleanup 補刪新安全表、舊版通知開關測試排除 SECURITY（舊開關刻意不影響安全通知），以及 SECURITY_REVIEW／DATABASE／SERVER_HANDOFF 文件。
- **重要檔案**：`CustomerMfaService`、`CustomerMfaCrypto`、`CustomerLoginLockoutService`、`CustomerAccountSecurityService`、`CustomerSecurityMetadata`、`CustomerSecurityController`、`CustomerSessionService`（passwordLogin／issue／loginMfa）、`OidcService`（MFA_REQUIRED）、`NotificationCenterService`（SECURITY）、V45。
- **測試**：隔離 MySQL／Redis 執行 Customer*／Notification*／Oidc*／SecurityChain*／DemoCustomer*／MobileIdentity*／Shopping* 全部通過；完整 `mvn -o package` 結果見 PR。
- **未完成**：Part B（§11.5–11.7，V46）；Web／App 介面；authenticator App 與真機端對端驗證；代理後真實 IP 設定。

## 2026-12-01：Phase 10 review 修正（`feat/v3-i18n`／HEAD `cf148a7`，未 commit／push）

- 接續中斷工作的既有 diff，讀取 `codex-api-p10-review-answer.md` 並核對實作；沒有重置工作樹。fetch 因 `.git/FETCH_HEAD` 唯讀失敗，改用 GitHub 讀 main／HANDOFF，遠端 main `f74480db00bc0cda73f7e21ebc07d698f86b4bba`／tree `ca380b43eb39e16fc997d01d9582fa8f86637da6` 與本地 origin/main 相同；依作者指定保留目前分支，不改 refs。
- **Sitemap**：一次商品查詢 LEFT JOIN en／ja title，row mapping 與 URL／alternates 組裝不再查 DB。依實際輸出 URL 數（含固定頁、已發布政策與各語系商品）分頁，每頁最多 45,000 個 `<url>`；不超限維持單一 urlset，超限主檔回 sitemapindex，指向 `/api/seo/sitemap-{n}.xml`（1 起算）。固定頁在前、政策依 slug、商品依 id，兩種旗標均保留所有可索引商品；頁碼不存在回 404。
- **公開與代理**：新增 SeoController 分頁 GET 及 SecurityConfig 放行；JwtAuthenticationFilter 原本已允許 `/api/seo/` GET，無須修改。robots 允許分頁路徑；I18N／SERVER_HANDOFF／契約補充 nginx／CDN 不可讓子檔落入 SPA fallback，以及實際檔名快取 key。
- **匯率（取代下方原 P10 的立即生效決策）**：公開與管理 current 以同一次 DB 時鐘取 `effective_at <= now` 的最大值，同時間依 sequence_no／id；未來歷史回 `scheduled=true`，到點下次讀取自動生效。尚無已生效值則該幣別不回 current。新 effectiveAt 不可早於最新既有 effective_at（含 scheduled）、不可晚於 DB 現在＋30 天；>20% 與 previousTwdPerUnit 均比較新列前的最新匯率（含 scheduled）。更新 API CONTRACT §10.4 與 I18N 說明，無 scheduler 或 schema 變更。
- **重要檔案**：`SeoService`、`SeoController`、`SecurityConfig`、`ExchangeRateService`；`SeoI18nTest`、新 `SeoSecurityChainTest`／`I18nExchangeRateTest`、`I18nCommerceIntegrationTest`；`docs/commerce-v3/COMMERCE_V3_API_CONTRACT.md`／`COMMERCE_V3_I18N.md`／`COMMERCE_V3_SERVER_HANDOFF.md` 及本文件。
- **測試／build**：Java 21.0.13.9。原指定 `mvn -q -o test -Dtest='Seo*,I18n*'` 因預設離線 cache 缺 Spring parent 失敗；改用既有 `-Dmaven.repo.local=work/p4-maven-repository` 後 test 通過，最終同範圍 `mvn -q -o -Dmaven.repo.local=work/p4-maven-repository package -Dtest='Seo*,I18n*'` 通過（含 production repackage、未 skipTests、無下載）。**23 項通過、0 failures／errors、17 項整合略過**：SeoI18n 6、SeoSecurityChain 2、I18nExchangeRate 4、I18nRules 8、I18nContract 3；略過 I18nCommerceIntegration 14／I18nDisabledIntegration 1／SeoIntegration 2。`git diff --check` 通過。
- **未執行／下一步**：作者於隔離 DB／Redis 執行上述整合測試；新案例以可回滾 transaction 的 MySQL session clock 驗證未來值、到點生效、scheduled、同時間 tie、只有未來值時 current 缺席、拒絕早於最新時間及 >20% 比較基準，finally 還原 session clock。未連 DB／Redis、未試套 migration、未驗收 nginx／瀏覽器／部署。資料變更後分頁邊界可能移動，沒有跨請求快照。
- **保存狀態**：本輪對 HEAD 未修改 `src/main/resources/` 或 `scripts/demo-identity-schema.sql`，V44 完全保留。分支既有 V44 仍未合併且需受控切換；本輪依作者要求不 commit／push／開 PR／merge，工作樹保留修改與新測試檔。

## 2026-12-01：Commerce V3 Phase 10（`feat/v3-i18n`，未 commit／push）

- 依作者要求在已 checkout、基於 `feat/v3-3d` 的分支實作；HEAD `4dcf604`。保留作者既有未提交的 API CONTRACT §10，沒有改寫它。讀 AGENTS／完整 §1–§10 與遠端 HANDOFF；fetch 因 `.git/FETCH_HEAD` 無寫入權限失敗，改用 GitHub 核對遠端 main `f74480db00bc0cda73f7e21ebc07d698f86b4bba`／tree `ca380b43eb39e16fc997d01d9582fa8f86637da6`，與本地 origin/main 一致；未改 refs。
- **完成**：新增 V44 五表、約束／FK／索引與 426–431 權限；商品／主檔人工譯文 GET／PUT、UTF-16 上限、空白 NULL、全域 UUID／actor／目標／版本／內容指紋、原結果快照重播、409 與同交易 audit。鎖序 live actor/grant → master guard → product／master → translation。
- 公開商品 list/search/detail/facets、calendar JSON／ICS、recommendation/home、最近瀏覽／本人商品詳情與 mobile 接 locale；逐欄退回，僅開啟時增 contentLocale／translatedFields。關鍵字同時比對繁中與請求語系 title；不影響 AI 索引／搜尋或交易快照。CatalogIntegrationTest 原公開欄位集合斷言沒有更改。
- SEO 接 lang（含 X-Seo-Uri），商品本地化、htmlLang／head html lang、hreflang／x-default、未翻 title 的 noindex＋繁中 canonical、sitemap xhtml alternates。政策沒有譯文。兩公開旗標 `shop.i18n.enabled`／`shop.fx.enabled` 預設 false，關閉時原 Catalog／SEO 輸出保留。
- 參考匯率公開 web／mobile、後台 current＋分頁歷史／POST：BigDecimal，最多六位有效小數且原 scale≤8，DB 時間／30天上限、相對變化>20%確認、currency guard、全域 requestId、不可變歷史兼 audit。依契約「新增並成為生效值」用 guard 內遞增 sequence 決定 current；effectiveAt 為標示（可未來30天），非排程。更正不得倒退時間。這項決策、notice 時間占位替換與 operator 步驟詳見 [I18N](commerce-v3/COMMERCE_V3_I18N.md)。
- 權限 code 有 UNIQUE，因此主檔使用 i18n.read.masters／write.masters；role 1 六項全部、role 2 僅 426／428／430。翻譯不新增選單，FX `/admin/exchange-rates`。沒有新帳號、機器翻譯、真實匯率來源、新 Maven 依賴或外幣交易。
- **重要檔案**：新增 `I18nPayloads`、`I18nController`、`CatalogTranslationService`、`ExchangeRateService`、`V44__i18n_and_exchange_rates.sql`；修改 `CatalogPayloads`／`CatalogService`／`CatalogController`、`CalendarService`／`RecommendationService`／`DiscoveryController`、`SeoService`／`SeoController`、`SecurityConfig`／`JwtAuthenticationFilter`。新增 `I18nRulesTest`／`I18nContractTest`／`SeoI18nTest`、`I18nCommerceIntegrationTest`／`I18nDisabledIntegrationTest`。文件新增 COMMERCE_V3_I18N，更新 DATABASE／PROGRESS（P8 三個 draft PR、P10）／SERVER_HANDOFF／本文件／CLOUD_LOCAL_FOLLOWUP。
- **驗證**：JDK 21.0.13；原指定預設離線 cache 缺 Spring parent，改用既有忽略的 `work/p4-maven-repository`，沒有下載。離線 compile 通過；指定單元／相關回歸 production package 通過：**44 項通過，0 failure/error，另 14 項 DB opt-in 明確略過**。其中新增單元15（I18nRules 8、I18nContract 3、SeoI18n 4）；回歸 CalendarIcs 3、RecommendationRules 2、ReviewContract 3、ReviewDisabled 2、JwtAuthenticationFilter 7、AiPublicService 4、AiSecurityChain 4、ModelContract 4。不是全套回歸。
- 指令（PowerShell 的 `-D...` 整組引號；子程序 SHOP_MYSQL_INTEGRATION=false）：`mvn -q -o -Dmaven.repo.local=work/p4-maven-repository package -Dtest=I18nRulesTest,I18nContractTest,SeoI18nTest,CalendarIcsTest,RecommendationRulesTest,ReviewContractTest,ReviewDisabledTest,JwtAuthenticationFilterTest,AiPublicServiceTest,AiSecurityChainTest,ModelContractTest,I18nCommerceIntegrationTest,I18nDisabledIntegrationTest`。原要求的離線 test 亦通過；package 含 production repackage，無 skipTests。
- **未執行**：13 個 I18nCommerceIntegrationTest＋1 個 I18nDisabledIntegrationTest 僅編譯／opt-in 略過，留作者用全新隔離 MySQL／Redis 執行；包含譯文／FX 重播與並發、409、角色／live grant、audit rollback、退回／搜尋／facet／calendar／recommendation／SEO、歷史不變與 flags off。測試只建自己的商品／品牌／分類，保留稽核；不預先編碼 MockMvc query。沒有 Docker／DB／Redis／migration／Web／App／瀏覽器／正式部署驗收。
- **受保護路徑**：本輪僅新增 V44，V1–V43 與 pom.xml 未改（與 HEAD 比較）；對 origin/main 的 stat 另含堆疊分支既有 V35–V43。**這個變更有 schema 變更，作者需在伺服器受控切換後才能 merge**。本輪依要求不 commit／push／開 PR／merge，工作目錄保留修改及新增檔，並非乾淨狀態。
- **下一步／已知限制**：作者隔離試套 V44、執行整合測試；人工審核英／日譯文；Web／App 翻譯 UI 與 reference price 顯示；外層 html lang／SSI query cache 驗收；真實 FX source 尚未連接。先保持兩旗標 false，詳見 CLOUD_LOCAL_FOLLOWUP。

## 2026-12-01：Phase 8 四項 P2 review 修正（`feat/v3-3d`／HEAD `2457f3c`，未 commit／push）

- 公開模型改用 `ImageObjectStore.getRange` → S3 GetObject Range 串流，以固定 8 KiB buffer 複製；ETag 使用 DB 已保存 SHA-256，不再完整讀取或重新雜湊。保留 304／206／416，新增公開 HEAD 且不讀物件；Web／mobile 共用四個下載名額，忙碌回 503「服務忙碌，請稍後再試」與 Retry-After: 1，例外／斷線亦釋放名額並關閉串流。
- 新增最高優先 `MultipartRequestLimitFilter`，在 Security／multipart 解析前要求 Content-Length，chunked／未知長度回 411；精確模型 POST request 上限 16 MiB，其餘一律 6 MiB，超過回 413。YAML 仍為 file 5 MB／request 6 MB；容器 ceiling 最低 15／16 MiB，保留較大有界設定，threshold 永遠 ≥ request（無法表示的設定直接啟動失敗，避免落地）。既有各服務檔案限制保留。
- `GlbValidator` 在任何 sparse 索引掃描前預檢：全檔 sparse 元素累計 ≤2,000,000；所有 accessor 的 decoded bytes 單筆 ≤32 MiB、合計 ≤64 MiB，含未使用、共用 BIN、無 bufferView、morph／動畫／skin。Morph 屬性 count 必須等於基礎 POSITION，另核對 animation sampler／channel 與 inverseBindMatrices 參照、類型、數量。
- 回歸涵蓋一 byte Range、HEAD／304／416 不讀 storage、第五個下載拒絕與失敗後恢復、S3 Range 與串流關閉、圖片搜尋 7 MiB 在 controller／限流前 413、模型 15 MiB 通過 filter、缺長度／chunked 拒絕、4000 accessor 重用百萬 sparse 索引、decoded 邊界、100M-count sparse morph target。記憶體物件 stub 改支援 Range；既有 multipart 測試補 Content-Length，以保留原本權限／CSRF／業務斷言。
- 驗證：JDK 21，預設 Maven offline cache 缺 Spring parent，改用既有 `work/p4-maven-repository`，沒有下載依賴。`mvn -q -o -Dmaven.repo.local=work/p4-maven-repository test -Dtest='Glb*,Model*,ProductModelServiceTest,Ai*'` 通過：**95 項，61 成功、34 opt-in DB 整合略過，0 failure/error**；同參數 `package` 亦通過（未跳測試，非全套測試）。`SHOP_MYSQL_INTEGRATION=false`，未啟動／連線 DB、Redis、S3。首輪新增測試 URI／servletPath 不一致，已修正後完整重跑通過。
- `git diff --check` 通過；V1–V43 migrations 與 `application.yml` 均和本輪 HEAD 零差異。本輪沒有受保護路徑修改；與 origin/main 的既有 P1–P8 stack 仍含 V35–V43，後續 merge 仍需受控切換。`git fetch` 因 `.git/FETCH_HEAD` 唯讀失敗；GitHub 工具確認 main 仍為 `f74480db00bc0cda73f7e21ebc07d698f86b4bba`，與本地 origin/main 相同，已讀遠端 HANDOFF，保留指定 HEAD。
- 下一步：作者執行隔離 DB 整合與真 SeaweedFS／瀏覽器下載驗收；本輪沒有 commit、push、PR 或部署，成果留工作目錄。

本輪變更檔案（26 個；以下 Java 相對於 `src/main/java/dev/jackteng/figura`，測試相對於 `src/test/java/dev/jackteng/figura`）：

- 程式（8）：`config/ImageStorageConfig.java`、`config/MultipartMemoryConfig.java`、`config/MultipartRequestLimitFilter.java`（新增）、`controller/ProductModelController.java`、`service/ImageObjectStore.java`、`service/ProductModelService.java`、`service/GlbValidator.java`、`utils/JwtAuthenticationFilter.java`。
- 測試（15）：`ModelHttpTest.java`、`ModelMultipartLimitTest.java`（新增）、`config/ModelObjectStoreTest.java`（新增）、`service/GlbValidatorTest.java`、`service/ModelContractTest.java`、`service/ProductModelServiceTest.java`、`ModelCommerceIntegrationTest.java`、`ModelDisabledIntegrationTest.java`、`AiSecurityChainTest.java`、`AiCommerceIntegrationTest.java`、`AiDisabledIntegrationTest.java`、`ImageIntegrationTest.java`、`ImportCommerceIntegrationTest.java`、`ImportDisabledIntegrationTest.java`、`ReviewCommerceIntegrationTest.java`。
- 文件（3）：`docs/HANDOFF.md`、`docs/commerce-v3/COMMERCE_V3_API_CONTRACT.md` §9、`docs/commerce-v3/COMMERCE_V3_3D_WORKFLOW.md`。

## 2026-12-01：Commerce V3 Phase 8 3D 模型（V43，未 commit／未部署）

- 在 `feat/v3-3d`／HEAD `ac14704` 保留中斷工作的 §9 與核心草稿，完成模型管理、GLB 驗證、公開投影與下載、測試及交接。`git fetch origin main` 因 `.git/FETCH_HEAD` 無寫入權限被拒；改用已連線 GitHub 讀遠端 HANDOFF 與 main `f74480db00bc0cda73f7e21ebc07d698f86b4bba`，和本地 origin/main 一致（tree `ca380b43eb39e16fc997d01d9582fa8f86637da6`）。保留 P1–P7 stack，未更新 refs、未 commit／push／PR／merge。
- **V43 有 schema／權限變更，先不要 merge**：新增三表、generated column＋UNIQUE 限每商品一個 ACTIVE、420–425 六個精確 path／verb 權限；admin role 1 全部、staff role 2 僅 read、無新選單。V1–V42 的 42 個 migration 已逐一和 HEAD blob hash 比對，零變更。`git diff --stat origin/main` 含前階段堆疊的受保護 resources；本輪只新增 V43，未套用。後續須作者伺服器受控切換與 verify CI。
- `ProductModelService`：live actor/grant → master guard → product → id 排序 models；全域 requestId＋actor／target／檔案 SHA／正規化 meta／原版本核對；十個未刪版本、DRAFT PATCH、權利確認與時間、AR 需 realScale、啟用時原 ACTIVE 同交易退役、版本與 audit 同交易、DELETED 墓碑。寫入需基礎 models.write／activate 與各 verb grant；普通員工唯讀，重播仍即時查授權。
- `GlbValidator`：純 Java、無新依賴；有界讀取預設 15 MiB，GLB2 header／chunk／嚴格 UTF-8 JSON 與重複 key、所有外部／data URI 拒絕、PNG／JPEG 表頭共享 ImageDecoder 尺寸限制、官方擴充白名單、bufferView／accessor（含 sparse／矩陣 padding）範圍與複雜度計數。Multipart 最低 file／request 15／16 MiB、threshold ≥ request，保留其他設定，圖片自身 5 MiB 限制不變。
- S3 沿用既有 ImageObjectStore／私有 bucket，隨機不可變 `models/{uuid}.glb`。獨立 REQUIRES_NEW cleanup reservation 在 PUT 前提交，主交易鎖 queue，綁定成功才 unqueue；回滾／PUT 未知結果保留孤兒。worker 隨 models.write-enabled、十分鐘寬限、SKIP LOCKED、每輪最多 25 筆、有效引用不刪、失敗五分鐘後重試。不是 SQL/S3 分散式原子交易。
- Catalog PublicView 與 `/mobile/catalog/products`／詳情同 nullable model，僅公開 flag＋PUBLISHED＋ACTIVE；不回 key／actor／內部 note，固定一般／AI notices。GLB 下載含 mobile 別名，MIME／inline／nosniff／Range／If-Range／ETag／304／416、成功一天 public cache；退役／下架／關閉新請求 404，既有快取可能留一天。公開只允精確 GET，寫入仍 Cookie＋CSRF。模型 flags 預設 false，max-bytes 預設 15728640；真正儲存另需既有 shop.images.enabled 與私有 S3 設定。
- 驗證：JDK 21，預設 offline cache 缺 parent，依指示改用既有 `work/p4-maven-repository`，未下載依賴。離線 compile 通過；最終 **60 項通過，0 failure/error**：GlbValidatorTest 13、ModelContractTest 4、ProductModelServiceTest 6、ModelHttpTest 5（新增共 28）；回歸 ImageDecoderTest 4、JwtAuthenticationFilterTest 7、AiAlgorithmsTest 8、AiContractTest 3、AiPublicServiceTest 4、AiSecurityChainTest 3、ReviewContractTest 3。另 14 個 opt-in 整合案例在執行前明確以 SHOP_MYSQL_INTEGRATION=false 略過，沒有啟動 DB／Redis 整合 context。含真 Spring MVC／Security 鏈、multipart JSON form／file part、staff 寫入／缺 CSRF；GLB 僅程式生成。曾在合併重複 UTF-8 測試時 testCompile 遇到重複變數，已修正並重跑通過。
- 最終命令：先 `mvn -q -o -Dmaven.repo.local=work/p4-maven-repository compile`，再 `mvn -q -o -Dmaven.repo.local=work/p4-maven-repository test -Dtest=GlbValidatorTest,ModelContractTest,ProductModelServiceTest,ModelHttpTest,ImageDecoderTest,JwtAuthenticationFilterTest,AiAlgorithmsTest,AiContractTest,AiPublicServiceTest,AiSecurityChainTest,ReviewContractTest,ModelCommerceIntegrationTest,ModelDisabledIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false`；PowerShell 各 `-D...` 整組引號，子程序 JAVA_HOME 指向 JDK 21、SHOP_MYSQL_INTEGRATION=false。正式 pom.xml 未改。較早的共享 target 重跑曾出現 JUnit discovery／class 缺失；隔離 `work/p8-verification.pom.xml`／`work/p8-final-target` 的八類 45 項驗證已通過，之後上述原 POM／target 的完整指定測試亦通過。原始日誌／reports 僅在忽略目錄。
- `ModelCommerceIntegrationTest` **13**＋`ModelDisabledIntegrationTest` **1** 已編譯，**未執行**。環境需 SHOP_MYSQL_INTEGRATION=true 與明確隔離 MySQL／Redis；S3 用記憶體 mock。涵蓋 UUID／內容 409／原版本、權利／授權與比例、十版本、單一 ACTIVE／generated UNIQUE／並發、公開與 mobile／下載、audit 回滾、PUT ACK 遺失／孤兒、墓碑重播／清理重試／有效引用、staff 唯讀／live grant、gates off。worker 測試只挑自己 keys，保留業務歷史。
- 文件：新增 Blender／GLB 製作與權利清單，更新 V43 資料庫／旗標／進度／本地待辦。P7 row 按作者指定標為 API #28／Web #34／App #18 實作完成，真模型／瀏覽器／裝置未驗證；下方 P7 為初次實作歷史。
- 未完成／下一步：全新隔離環境套 V43、上述 14 整合案例與完整 mvn package；真 GLB／SeaweedFS／WebGL／proxy cache／Android Scene Viewer／iOS Quick Look／真實比例與效能。Web／App P8 UI 未做，API 不產生 USDZ 或追蹤 AR。這些已列 CLOUD_LOCAL_FOLLOWUP；本輪不跑 Docker、不接 DB／Redis、不做部署。本地保留預期未提交成果，不宣稱乾淨。

本輪完整變更檔案（28 個，含中斷草稿；非 P1–P7 stack 清單）：

- 文件（7）：`docs/HANDOFF.md`、`docs/CLOUD_LOCAL_FOLLOWUP.md`、`docs/commerce-v3/COMMERCE_V3_API_CONTRACT.md`、`COMMERCE_V3_DATABASE.md`、`COMMERCE_V3_PROGRESS.md`、`COMMERCE_V3_SERVER_HANDOFF.md`、`COMMERCE_V3_3D_WORKFLOW.md`（後五個均在 docs/commerce-v3）。
- 主程式（13，以下均在 src/main/java/dev/jackteng/figura）：`config/MultipartMemoryConfig.java`、`controller/CatalogController.java`、`controller/ProductModelController.java`、`dto/CatalogPayloads.java`、`dto/ModelPayloads.java`、`service/CatalogService.java`、`service/ImageDecoder.java`、`service/GlbValidator.java`、`service/ProductModelService.java`、`service/ProductModelStore.java`、`service/ModelCleanupService.java`、`utils/JwtAuthenticationFilter.java`、`utils/SecurityConfig.java`。
- Migration（1）：`src/main/resources/db/demo-migration/V43__product_3d_models.sql`。
- 測試（7，以下均在 src/test/java/dev/jackteng/figura）：`GlbFixtures.java`、`ModelHttpTest.java`、`ModelCommerceIntegrationTest.java`、`ModelDisabledIntegrationTest.java`、`service/GlbValidatorTest.java`、`service/ModelContractTest.java`、`service/ProductModelServiceTest.java`。

## 2026-12-01：Commerce V3 Phase 7 本機 AI（V42，未 commit／未部署）

- 延續 `feat/v3-ai`，HEAD `272d519`（P6 API PR #27 head）；開始時保留已修改的 API 合約 §8 與六個未追蹤 AI 基礎類別，沒有重置／覆寫已有工作。`git fetch origin main` 因 `.git/FETCH_HEAD` 唯讀被拒，改以連線 GitHub 讀遠端 HANDOFF、main commit `f74480db00bc0cda73f7e21ebc07d698f86b4bba`、tree `ca380b43eb39e16fc997d01d9582fa8f86637da6`，與本地 origin/main／tree 一致；保留 stack，沒有更新 refs。
- 完成 API：Ollama JSON adapter（2s connect／5s embed／25s chat，完整 body deadline、1 MiB cap、不追蹤 redirect）、三次失敗開路 60 秒；float32 LE 向量、最多 20,000 件 cache、原 Catalog 公開投影／完整 200 字 keyword fallback。`AiIndexJob` 預設 off，商品與政策各每輪最多 64、embed 每批 16，HTTP 在交易外、SHA／已發布政策版本條件寫入與模型 tag 重建，舊政策衍生片段清理；圖片簽章用 dHash 64-bit／64-bin normalized RGB histogram，無新依賴。
- 公開 RAG 只取目前已發布 POLICY（不含 HELP／草稿），最多四片、無命中不呼叫 chat；固定 schema／usedChunkIds 子集合與長度檢查，chat 中更新政策亦拒答。回答／拒答附政策與客服連結。圖片 PNG／JPEG、5 MB／尺寸沿用 ImageDecoder；明確記憶體 stream，不落磁碟；只回目前公開且主圖 id 相同的商品。
- 員工草稿保存驗證後 JSON／輸入 SHA，不改任何商品；UUID＋actor＋內容冪等、並發唯一鍵輸家讀原紀錄。營運問題只允六報表／sales／low-stock，日期／門檻白名單，live actor／grant 與對應 GET URL 權限核對；模型摘要最多 50 列，完整數字在 data，audit 不含問題原文／報表資料。UUID 重播固定工具與參數、重查目前資料，內容不同 409。
- Redis `shop:ai:rl:*` 原子計數 60 秒 TTL：semantic 30／IP，image/support 各 10／IP，support 另算已驗證 customer。公開 `/catalog`／`/support/ai/ask` 含 `/mobile` 別名；所有公開 POST 含 mobile 均留在一般 CSRF 鏈，沒有新增豁免。status 只回開關／模型／loopback 布林／斷路器／目前覆蓋數，不探測模型、不回 URL／key。
- **V42 有 schema／權限變更，先不要 merge**：五張新表與 416–419 權限，role 1 全部、role 2 只 status／draft-read，menu `/admin/ai`。只新增 `src/main/resources/db/demo-migration/V42__local_ai.sql`；V1–V41 共 41 個 migration 逐一比對 HEAD blob hash，零差異。一般 CD 不會套用，作者需伺服器受控切換；之後索引寫入亦須在部署之間安排，納入 DB 指紋基準。
- 驗證：JDK 21.0.13，預設離線 Maven cache 缺 Spring parent，使用既有 `work/p4-maven-repository`，沒有下載依賴。離線 compile 通過。指定九類單元／回歸測試的最終結果見下；沒有執行 `mvn package`（避免全套整合／DB）。`git diff --check` 通過。途中 testCompile 抓到兩個 `var` 多重宣告，已修正；新增真 PNG bytes 測試抓到 ImageIO convenience read 導致 stream 重複關閉，已改用 reader 明確管理生命週期並重測。
- 新整合 `AiCommerceIntegrationTest` **18 項**＋`AiDisabledIntegrationTest` **1 項**已編譯、**未執行**：fake Ollama JDK HttpServer／127.0.0.1 隨機埠、雜湊向量、scripted JSON／非法輸出／逾時，捕獲 prompt 僅留測試記憶體。包含已發布隔離／RAG 草稿排除／索引競態、草稿並發／actor／409／不改商品、圖片排序、工具權限／重播／50 列、429 與預設關閉。AfterEach 清本測試 AI Redis keys、政策／衍生索引 fixture；不刪業務稽核。圖片物件只用 mock，不需 SeaweedFS。
- 文件：新增 AI 部署手冊（作者自己安裝 Ollama、local-only 模式、免費多語模型候選與非實測資源估算、env、索引啟停／隱私／未驗證）；更新 DATABASE／PROGRESS／SERVER_HANDOFF／CLOUD_LOCAL_FOLLOWUP。P6 stale row 已修正：API [#27](https://github.com/jackteng-dev/figura-api/pull/27)、Web [#33](https://github.com/jackteng-dev/figura-web/pull/33)、App [#17](https://github.com/jackteng-dev/figura-app/pull/17) 都已開且仍 open；不代表瀏覽器／真機／真 provider 已驗收。
- 未完成／下一步：作者在全新隔離 MySQL／Redis 套 V42 並跑 19 個 opt-in 整合案例／production package；真模型中文品質、延遲／GPU／RAM／20,000 cache 負載、真圖片排名；P7 Web／App UI 另做並驗收。沒有安裝模型、啟動 Docker、連 DB／Redis、commit／push／PR／merge。本地有預期的未提交／未追蹤成果，不宣稱乾淨或已部署。

P7 完整變更清單（35 個檔案；Java 名稱均含 `.java`）：

- 新增 controller：`AiController`。
- 新增 service：`AiAdminService`、`AiChunks`、`AiCircuitBreaker`、`AiImageSignature`、`AiIndexJob`、`AiIndexStore`、`AiModelOutput`、`AiProvider`、`AiPublicService`、`AiRateLimiter`、`AiSettings`、`AiTools`、`AiVectors`、`OllamaAiProvider`。
- 修改 service／utils：`CatalogService`（共用搜尋引擎，AI fallback 接受完整 200 字）、`ImageDecoder`（記憶體 stream）、`JwtAuthenticationFilter`、`SecurityConfig`。
- Migration：`V42__local_ai.sql`（新增；唯一新增受保護路徑）。
- 新增 tests：`AiCommerceIntegrationTest`、`AiDisabledIntegrationTest`、`AiSecurityChainTest`；service 目錄 `AiAlgorithmsTest`、`AiContractTest`、`AiPublicServiceTest`、`LocalOllama`、`OllamaAiProviderTest`。
- Docs：`docs/HANDOFF.md`、`docs/CLOUD_LOCAL_FOLLOWUP.md`、`docs/commerce-v3/COMMERCE_V3_API_CONTRACT.md`（保留中斷前新增 §8）、`COMMERCE_V3_AI_DEPLOYMENT.md`（新增）、`COMMERCE_V3_DATABASE.md`、`COMMERCE_V3_PROGRESS.md`、`COMMERCE_V3_SERVER_HANDOFF.md`。

P7 指定單元命令（PowerShell 各 `-D...` 整組引號；不選任何 DB／Redis 整合測試）：

```text
mvn -q -o -Dmaven.repo.local=work/p4-maven-repository compile
mvn -q -o -Dmaven.repo.local=work/p4-maven-repository test -Dtest=AiAlgorithmsTest,OllamaAiProviderTest,AiContractTest,AiPublicServiceTest,AiSecurityChainTest,ImageDecoderTest,JwtAuthenticationFilterTest,ReviewContractTest,NotificationOidcContractTest -Dsurefire.failIfNoSpecifiedTests=false
```

測試分組：`AiAlgorithmsTest` 8、`OllamaAiProviderTest` 6、`AiContractTest` 3、`AiPublicServiceTest` 4、`AiSecurityChainTest` 3（新項目共 24），既有 `ImageDecoderTest` 4、`JwtAuthenticationFilterTest` 7、`ReviewContractTest` 3、`NotificationOidcContractTest` 4，共 42 項。安全鏈測試以真實 filters／controller＋mock services 執行，完全沒有啟動資料庫或 Redis client 連線。

**最終結果：離線 compile 成功；上述 42 項全部通過，0 failures／errors／skips。** 19 個 MySQL／Redis 整合案例仍未執行。最後亦補齊營運 selector 的 transport／timeout → 503（無效工具／參數才 UNMAPPED），以及圖片簽章 product → cover → FK 的短交易鎖序，避免與既有圖片異動反向等待；這些原始碼與整合案例已重新編譯，單元／安全回歸已重跑通過。

## 2026-12-01：Commerce V3 Phase 6（V41，未 commit／未部署）

- 分支 `feat/v3-notify`（疊在 P1／P2／P9／P3／P4／P5），依 API 契約 §7 實作。`git fetch origin main` 被 `.git/FETCH_HEAD` 寫入權限拒絕；改以已連線 GitHub 工具讀 main HANDOFF／commit，核對實際 main SHA `f74480db00bc0cda73f7e21ebc07d698f86b4bba` 與本地 origin/main／merge-base 一致，保留 stack。
- 通知：延伸原 outbox／偏好，未讀計數、cutoff read-all 原結果重播、五類×三管道、舊欄位同步；ORDER／PREORDER INBOX 不可關，PROMOTION 預設全關。裝置 cap 10、所有 subscription 機密 AES-GCM envelope、末六碼遮罩、session revokeAll 停用裝置。
- 推播：PushProvider／MockPushProvider、獨立耐久 mock receipt、PushDispatcher 短交易 SKIP LOCKED／最多五次退避／GONE 或 UNREGISTERED 停用；per-outbox/device 唯一。WebPushProvider／FcmPushProvider 只有 interface／設定契約，沒有真實送出。
- OIDC：預設 false；完整設定才列 provider；Redis 600 秒一次性 state＋nonce＋PKCE，網站 verifier／App challenge 分離；java.net.http 有界 discovery／JWKS cache，手動 RSA／P-256 JWK＋java-jwt RS256／ES256、LINE HS256；驗簽與 claims。LINK／unlink 須 session 綁定密碼 reauth，身分＋audit 同交易；無 Email 自動建帳／合併。成功沿用 Cookie／Bearer session，state replay 拒絕，回滾撤回剛發 session。
- 重要檔案：`NotificationCenterService`／`NotificationCenterController`／`PushDeviceCipher`／`PushDispatcher`／`PushJob`／`MockPushProvider`、`OidcSettings`／`OidcTokens`／`OidcService`／`OidcController`、原 CustomerSessionService／EngagementService／NotificationEmailer／安全鏈；V41 權限 414／415（role 1／2 均唯讀，選單 `/admin/push-deliveries`）。
- 驗證：JDK 21，預設 Maven cache 缺 parent；使用既有 `work/p4-maven-repository` 離線 compile 成功。`OidcTokensTest` 15、`NotificationCenterTest` 8、`NotificationOidcContractTest` 4，加上既有 `JwtAuthenticationFilterTest` 7／`ReviewContractTest` 3，最終 **37 項全部通過（0 failure/error/skip）**；詳細命令與覆蓋見 COMMERCE_V3_PROGRESS。本輪 `mvn package` 未跑，18 項整合測試僅編譯，未連 DB／Redis。
- 整合來源：`NotificationOidcCommerceIntegrationTest`／`NotificationOidcDisabledIntegrationTest`，以環境 opt-in 與 properties gates；內建 `LocalOidcIssuer`（JDK HttpServer、127.0.0.1、隨機 RSA／discovery／JWKS／token），無真實 provider。需隔離 DB／Redis 實跑後再判定交易／migration／安全鏈驗收。
- **受保護路徑／schema 變更**：新增 `src/main/resources/db/demo-migration/V41__notification_center_and_oidc.sql`，V1–V40 未改。不可一般自動 CD 套 migration，需作者先受控切換才 merge。本輪依明確要求不啟動 Docker、不碰任何 DB／Redis、不 commit／push／PR；工作留於本地未提交。
- 待辦：隔離整合與 V41 實套／回退、前端與 App 串接、真 Google／LINE／Apple 與 callback／平台規則驗收、真 Web Push／FCM adapters 另作。flags／私有 keys 見 `commerce-v3/COMMERCE_V3_SERVER_HANDOFF.md`；啟用步驟列 `CLOUD_LOCAL_FOLLOWUP.md` 與新 `COMMERCE_V3_FREE_SERVICES.md`。

本輪檔案清單（35 個，以下 Java 名稱均含 `.java`）：

- `src/main/java/dev/jackteng/figura/controller/`：NotificationCenterController、OidcController。
- `src/main/java/dev/jackteng/figura/dto/`：EngagementPayloads、NotificationCenterPayloads、OidcPayloads。
- `src/main/java/dev/jackteng/figura/service/`：CustomerSessionService、EngagementService、NotificationEmailer、NotificationCenterService、PushDeviceCipher、PushProvider、MockPushProvider、WebPushProvider、FcmPushProvider、PushDispatcher、PushJob、OidcSettings、OidcTokens、OidcService。
- `src/main/java/dev/jackteng/figura/utils/`：JwtAuthenticationFilter、MobileAuthenticationFilter、SecurityConfig。
- `src/main/resources/db/demo-migration/V41__notification_center_and_oidc.sql`（新增；40 個既有 migration 逐一 git blob hash 核對零差異）。
- `src/test/java/dev/jackteng/figura/`：NotificationOidcCommerceIntegrationTest、NotificationOidcDisabledIntegrationTest。
- `src/test/java/dev/jackteng/figura/service/`：LocalOidcIssuer、OidcTokensTest、NotificationCenterTest、NotificationOidcContractTest。
- `docs/`：HANDOFF.md、CLOUD_LOCAL_FOLLOWUP.md；`docs/commerce-v3/`：COMMERCE_V3_DATABASE.md、COMMERCE_V3_PROGRESS.md、COMMERCE_V3_SERVER_HANDOFF.md、COMMERCE_V3_FREE_SERVICES.md。

最終工作目錄有以上預期未提交修改／新增，staged 為空，分支仍為 feat/v3-notify；diff whitespace 檢查通過。沒有 commit／push 或修改 Git refs。與 origin/main 的 stat 包含前置 stack V35–V40；本輪新增受保護檔案僅 V41（untracked，`git diff --stat` 不會計入，已另核對 status）。

## 2026-11-30：Commerce V3 Phase 5（V40，draft PR，需受控切換）

- 整合驗證與審查修正見 `docs/commerce-v3/COMMERCE_V3_PROGRESS.md`「P5 證據」：隔離 DB／圖片儲存套用 V40，整合 14、單元 13 通過；Codex 審查 4 個 P2 已修正（瀏覽紀錄改 POST、App 圖片網址、ICS、已刪評價的檢舉）。以下為實作當時的紀錄。

- 分支 `feat/v3-reviews`，疊在 P1／P2／P9／P3／P4；權威合約 `docs/commerce-v3/COMMERCE_V3_API_CONTRACT.md` §6。
- 完成：公開 JSON／RFC 5545 ICS 與本人私人 ICS；月份資訊不假造日期；概念展示標記。本人評價資格、唯一評價／墓碑、審核／編輯重新審核、商家回覆、投票、檢舉三筆重新審核、評分摘要與示範標記。PNG／JPEG 解碼、去 metadata、私有物件與 V11 cleanup queue；本人／員工讀待審圖，公開只 APPROVED。
- 推薦：同作品／品牌／分類／共購來源與去重，首頁熱銷／新品／即將發售；每日共購短交易預計算。Cookie／Bearer 本人瀏覽記錄、50 筆上限、清除／關閉個人化。角色推薦因無主檔不做。
- 重要新增：`ReviewService`／`RecommendationService`／`CalendarService`、`ReviewController`／`DiscoveryController`、`ReviewPayloads`、`V40__calendar_reviews_recommendations.sql`。既有改動：`CatalogService`／`CatalogController`／`CatalogPayloads` 詳情摘要與登入瀏覽、兩個安全 allowlist、`ImageMapper.referenced`。未修改 Import*、Commerce*Export／Report 檔案；V1–V39 不動。
- `shop.reviews.enabled`、`shop.recommendations.job-enabled` 都預設 false；圖片沿用既有 images 基礎設施。V39 權限最大 406，V40 用 407–413；role 1 全部、role 2 只有讀取。本人所有評價 command 共用 customer 內 UUID；員工 audit 全域 UUID；鎖序按 §6.2，版本衝突 409。
- 驗證：JDK 21，預設 Maven 快取缺 parent，改用 `-Dmaven.repo.local=work/p4-maven-repository` 離線 compile 成功；新單元／合約 12 項與既有 JwtAuthenticationFilterTest／ImageDecoderTest 通過。MySQL 整合 13 項已編譯、依要求未執行；沒有 Docker、DB／bucket 連線或 migration 套用，未宣稱部署／瀏覽器／App 驗收。
- 遠端：git fetch 因 `.git/FETCH_HEAD` 權限失敗；GitHub 連線已核對 main commit `f74480db00bc0cda73f7e21ebc07d698f86b4bba`、tree `ca380b43eb39e16fc997d01d9582fa8f86637da6` 與遠端 HANDOFF；本地 origin/main 同 SHA。保留堆疊分支，未更動 Git refs。
- **部署限制／下一步**：V40 位於受保護 `src/main/resources`，有 schema 與權限資料變更，作者需伺服器受控切換後才能 merge。先於隔離空 DB／Redis／test bucket 執行 ReviewCommerceIntegrationTest、ReviewDisabledIntegrationTest，驗證交易／競爭／回退與 migration；再做 Web／App／瀏覽器整合。私人 ICS 月份 extension 在部分客戶端可能不顯示，此為不捏造日期的已知相容性限制。P11 再檢視個人化同意預設。
- 依本輪要求不 commit／push／開 PR；工作樹保留本機修改與新增檔案，不是乾淨狀態。具體路徑／payload、schema／測試界線見 `COMMERCE_V3_DATABASE.md` V40 節，開關見 `COMMERCE_V3_SERVER_HANDOFF.md`。

## 2026-11-30：Commerce V3 P4 匯入匯出與報表（`feat/v3-imports`，draft PR，需受控切換）

- 整合驗證與審查修正見 `docs/commerce-v3/COMMERCE_V3_PROGRESS.md`「P4 證據」：隔離 DB 套用 V39，整合 12 項、單元 21 項通過；Codex 審查 1 P1／2 P2 已修正。以下為實作當時的紀錄。

- 依 `docs/commerce-v3/COMMERCE_V3_API_CONTRACT.md` §5 實作 V39（新增四表、權限 383–406）、四類 CSV／XLSX 匯入、預覽／確認／取消／錯誤 CSV／範本、每列獨立交易 Worker、四類安全匯出與六種來源分欄報表／CSV／export_audit。
- 重要檔案：`ImportFiles`、`ImportRowHandler(s)`、`ImportService`、`ImportWorker`／`ImportJob`、`CommerceExportService`、`CommerceReportService`、`ImportCommerceController`、`ImportPayloads`；`PurchasingService.item`／`PromotionService.addCodes` 加匯入 overload，保留普通 API 的指紋；`FinanceSupport.lockActor` 供 Worker 先鎖 actor，原服務即時核對 grant 及錯誤訊息。
- 預覽讀取當下 currentValues／newValues；執行讀目前版本，可能覆寫預覽後人工修改。Worker 先短交易認領，業務寫入與 DONE 原子提交，沒有持有 import_job 鎖呼叫業務服務；每批最多 100 列、5 分鐘租期、決定性 UUID、取消不回滾已完成列。商品改價走完整 `CatalogService.update`、只改目標 SKU、保留 DRAFT 規則。
- 開關 `shop.imports.enabled`、`shop.imports.worker-enabled` 皆預設 false；停用時匯入寫入 404「匯入功能尚未啟用」，唯讀匯出／報表可用。來源分模擬／測試／真實，ECPay 永遠為測試。新增 POI 5.4.1，不存原始檔，只存 SHA-256 與正規化列。
- 驗證：JDK 21、離線 compile 與指定 `ImportFilesTest`（8）／`ImportRowHandlersTest`（5）／`ImportContractTest`（3）／`ImportServiceTest`（4），共 20 項通過。10 項 opt-in 整合案例已編譯，**未執行**；依作者本輪限制不跑 Docker、不連任何 DB、不 commit。
- Maven 預設離線快取缺 Spring Boot parent；指定使用者快取後 JDK 關閉 JAR 時遇到 AccessDenied。把已有依賴複製到忽略的 `work/p4-maven-repository` 後，使用 `-Dmaven.repo.local=work/p4-maven-repository` 驗證；未下載依賴，未改使用者快取。
- 最終建置：`mvn -q -o -Dmaven.repo.local=work/p4-maven-repository compile` 通過；`package -Dtest=ImportFilesTest,ImportRowHandlersTest,ImportContractTest,ImportServiceTest -Dsurefire.failIfNoSpecifiedTests=false` 通過（20 項，0 failure／error／skip）。這是指定單元測試的 package，不是全套回歸；10 項整合案例只編譯。`git diff --check` 通過，25 個檔案變更保留在未提交工作樹，staged 空白。
- 遠端核對：Git fetch 因 `.git/FETCH_HEAD` 禁止寫入而失敗；已由 GitHub 工具核對 main=`f74480db00bc0cda73f7e21ebc07d698f86b4bba` 與遠端 HANDOFF，和本地 origin/main 一致。保留本次指定疊加分支，不改寫 Git。
- **未完成／下一步**：在全新明確隔離 MySQL／Redis 套用 V39、執行 `ImportCommerceIntegrationTest`（9）／`ImportDisabledIntegrationTest`（1），驗證 DDL／SQL 與並發鎖；再走 PR／verify。權限撤銷測試用 spy 模擬 live grant 查無資料，不移除共用展示帳號授權。Web／App UI、真實服務與部署未驗收。
- **部署限制**：V39 位於受保護路徑、有 schema 與權限資料變更；必須由作者先做伺服器端受控切換，不能直接 merge 自動 CD。V1–V38 不改。詳 `COMMERCE_V3_DATABASE.md` V39、`COMMERCE_V3_PROGRESS.md` P4、`COMMERCE_V3_SERVER_HANDOFF.md` 新開關。

## 2026-11-30：Commerce V3 P3 供應商／採購／多倉（draft PR，需受控切換）

- 分支 `feat/v3-inventory`，疊在 P1／P2／P9 上；Codex 實作、Claude 審查整合後 commit／push、開 draft PR，不 merge。
- 實作：`StockCommerceController`、`StockPayloads`、`StockSupport`（P3 全域 UUID／原輸入／回應 audit）、`StockLedger`／`StockCost`、`StockInventoryService`、`PurchasingService`／`PurchasingRules`、`StockReportService`。供應商／品項、需求轉單、不同建立者審核、分批良瑕短收貨、採購退貨／付款紀錄／歷程、倉儲調撥／隔離／解除／報廢、盤點、庫齡／滯銷／週轉／毛利與安全 CSV。
- `InventoryService`／`PaymentService`／`RefundService` 於原交易同步已啟用 SKU；INIT 在原 quantity 鎖下建立 MAIN 餘額，SELLABLE sum＝quantity、quantity≥reserved。reserve／release 語意不變。出貨倉預設 MAIN（可設 `SHOP_INVENTORY_DEFAULT_WAREHOUSE`），不足回 409，需先調撥；消耗該倉的儲位，退款／人工補量回無儲位餘額。已出貨 RESTOCK 經原 RefundService 回補，NO_RESTOCK 不動庫存。
- 成本以精確有理數 total cost／basis qty 保存，讀時 HALF_UP；付款成本快照保留精確分數供退款。未知期初成本不編造，回 null／missing。`PreorderMoneyService` 僅在 FULL／BALANCE 付清時取連結的已審核 PO 加權單價快照，缺來源則 null 並標記；完全不啟用或修改預購現貨庫存。
- V38 僅 additive，新空表＋guard／權限資料，沒有庫存回填或自動排程，V1–V37 未改；不混用 V28 私人暫存倉庫。**受保護 schema／權限變更（326–382），作者在伺服器安排受控切換後才可 merge。** 多倉初始化後，回退 binary 必須有 hooks，或先停止庫存相關寫入。
- 總開關 `shop.stock.enabled`（`SHOP_STOCK_ENABLED`）預設 false：關閉時 P3 寫入一律 404、不初始化任何款式；已初始化款式的 hooks 照常。部署分兩步，見 DATABASE V38 節。
- 驗證（本機隔離 MySQL／Redis）：單元 15 項、`StockCommerceIntegrationTest` 14 項、`StockDisabledIntegrationTest` 1 項通過；全套 `mvn package` 只剩既有 2 個 `StaffAccessIntegrationTest` 角色分頁環境錯誤。Codex 唯讀審查 2 個 P1、3 個 P2 已修正（細節見 PROGRESS）。
- 下一步：P3 Web 後台與 App；伺服器受控切換由作者安排。

## 2026-11-30：Commerce V3 P9 財務與出貨批次（本機未提交）

- 分支 `feat/v3-finance`，保留原本未提交的 API_CONTRACT §3。本輪未 commit／push／開 PR，依作者本輪明確要求；未碰任何 DB、未跑 Docker。
- `git fetch origin main` 被 `.git/FETCH_HEAD` 寫入限制拒絕；改用已連線 GitHub 讀遠端 HANDOFF 與 main commit，核對 `f74480db00bc0cda73f7e21ebc07d698f86b4bba` 與本機 origin/main 一致。保留疊在 P1／P2 上的分支，沒有重設或丟棄修改。
- 重要檔案：`FinancePayloads`、`FinanceController`／`FulfillmentBatchController`、`ReconciliationService`、`InvoiceService`／`InvoiceProvider`／`MockInvoiceProvider`、`InvoiceRules`／`FinanceCsv`／`FinanceSupport`、`FulfillmentBatchService`、V37。付款及退款在原交易接入發票；顧客 allowlist 增加設定檔與本人發票，mobile 共用。
- 員工寫入即時 actor／grant、全域 UUID fingerprint audit、版本衝突 409。batch SHIPPED 呼叫原 `ShipmentService.command`，任一失敗全回滾。Mock 發票與標籤明確「模擬」，沒有政府發票或真物流。
- V37 是受保護 schema／權限資料變更（303–325），V1–V36 未修改；合併前作者需伺服器受控切換。finance 與 auto-issue 兩開關預設 false；批次與揀貨不依賴 finance。
- 驗證：JDK 21，repo 內既有 `work/maven-repository` 離線 compile 成功；14 項純邏輯測試通過。11 項整合測試已編譯且略過，未冒稱 DB 成功；未跑完整 package。第一次使用預設 Maven cache 時缺 Spring Boot parent，改用現有快取後可離線建置。
- 已知限制／下一步：審查者在隔離空 MySQL／Redis 套 V37 並跑整合測試（含 provider 故障及 batch 整批回滾），再驗 UI／列印。未做真金流／發票／物流、部署或回退演練。實作選擇與 checksum 官方來源見 `COMMERCE_V3_DATABASE.md` 的 V37 節；P9 尚未驗收。


## 2026-11-30：Commerce V3 開工（P1 促銷優惠券、P2 會員等級點數購物金）

- **計畫、進度、契約**：都在 `docs/commerce-v3/`。PLAN 是總計畫，PROGRESS 是證據與待辦，API_CONTRACT §1–§2，DATABASE，SERVER_HANDOFF。
- **分支**：
  - `feat/v3-promotions`：P1，draft PR #21，未 merge。
  - `feat/v3-loyalty`：P2，疊在 P1 上。
- **受保護路徑**：V35、V36 都在 `src/main/resources`，需要受控切換。兩者都會寫入權限資料（286–302）。
- **兩個總開關**：`SHOP_PROMOTIONS_ENABLED`、`SHOP_LOYALTY_ENABLED`，預設都關閉。部署分兩步：先以關閉狀態上線，作為回退基準，確認後再開啟。
- **測試**：
  - P1：`PromotionEngineTest` 7 項、`PromotionIntegrationTest` 6 項、`PromotionDisabledIntegrationTest` 1 項。
  - P2：`LoyaltyIntegrationTest` 4 項。
  - P1 全套 391 項：本次造成的權限上限回歸已修正，剩 2 項既有測試環境問題（StaffAccess 角色分頁）。
- **本機測試環境**：必須用 JDK 21（`work/test-env.sh` 已設定 JAVA_HOME）。系統預設的 JDK 25 會讓 Lombok 失效，造成大量「找不到 getter」的假錯誤。
- **下一步**：P2 的 Codex 審查與 Web／App 介面，接著依 PLAN 進行 P9、P3、P4 等。

## 2026-11-27：公開沙盒初始化入口（spec 2.4，分支 `feat/sandbox-seeder`，PR #20；#19 已由作者合併，本 PR 未合併）

- **完成**：
  - `SandboxSeedCatalog`：spec 第 3 節 v2 格式的完整驗證，在任何寫入前失敗。
  - `SandboxSeeder`：命令列 `--sandbox.seed.dir` 觸發的一次性程序，沒有 HTTP。
    - 需要沙盒模式、demo profile、隔離 DB，並以 MySQL 具名鎖獨占。
    - 由權限受限、執行完即停用的系統帳號 `sandbox-seeder` 呼叫既有 service。
    - 涵蓋：主檔、商品、5 張圖、上架、庫存、預購、會員（隨機密碼）、8 種狀態的示範訂單。
    - 以決定性操作編號與目前狀態冪等；摘要只含數量。
  - 細節見 `docs/SANDBOX.md` §4。
- **格式來源**：作者提供的 `figura-sandbox-seed-format-20261127.zip`（伺服器現行 catalog.json、v2 建議格式、schema）。
- **測試**：
  - `SandboxSeedCatalogTest`（9）：缺檔、SHA 不符、類型與內容不符、路徑跳出、結構規則、建立順序、讀取上限與重新核對、訂單編號不受順序影響、Spring 前預檢。
  - `SandboxSeederIntegrationTest`（2，需 SeaweedFS）：
    - 驗證失敗 exit 4 且無寫入。
    - 95 件 × 5 張圖的類型、排序、主圖正確；AI 標示保留；30 件現貨、64 個預購、8 筆訂單；系統帳號停用。
    - 重跑沒有任何重複建立。
  - `SandboxDisabledIntegrationTest`：正式設定 exit 3 且不寫入；一般啟動不動作。
- **伺服器端待辦**：
  - 把 seed 資源放到 `/usr/local/share/sandbox/figura/seed/`（catalog.json v2＋images/），唯讀掛載。
  - reset 改用 `docker compose run --rm ... api --sandbox.seed.dir=/seed`，依 exit code 判斷成功；失敗時還原 last-good。
  - 沙盒 env 需開啟 `MOCK_PAYMENTS／FULFILLMENT／RETURNS_ENABLED`，與現行 seed 相同。
- **未改**：`src/main/resources`（沒有新 migration）。
- **Codex 唯讀審查（2026-11-28）後的修正**：
  - P1 地址已提交、下單前中斷 → 重跑永久 409：改為每位會員一個固定地址，重跑沿用目前版本；整合測試模擬此中斷。
  - P1 驗證太晚：新增 `SandboxSeedLauncher`，在 Spring 啟動前預檢沙盒開關與 seed 資源，不通過不連 DB；初始化程序 HTTP 只綁 127.0.0.1 隨機埠；`DemoAccountInitializer` 明確排在 Seeder 之前。
  - P2 讀取無硬上限／TOCTOU：所有讀取最多上限＋1 byte、不跟隨連結；上傳前重新核對路徑；驗證後才被換檔回報 exit 1（不再說「未寫入」）。
  - P2 資料歸屬：寫入前核對同 code 商品為同類 seed 建立、新會員手機未被使用，否則 exit 3；訂單編號改綁內容（順序變動不重複下單）；摘要加 `seedSha256`。
  - P2 系統帳號：啟用時遞增 `auth_version`；同名非系統帳號拒絕接手；鎖序改 guard→員工→角色。SIGKILL 時帳號可能維持啟用（密碼未知、舊 session 已撤銷），已記錄於 SANDBOX.md。
  - P2 摘要誤報：逐筆核對訂單是否到達目標狀態；終態訂單不復活，exit 1。
  - P2 預檢不足：到貨早於截止、手機重複、批次名稱超過 120 字都在寫入前拒絕。
  - P2 測試清理：只處理本次 run 建立的商品。
  - Codex 第二次核對（修正後）再提出 6 個 P2，已修正：HTTP 強制參數先移除既有 address／port；下單前清除購物車殘留並核對內容；待付款須未過期限；申請退貨須仍為 REQUESTED；系統角色被指派給他人時拒絕改寫授權；批次名稱長度只檢查預購商品。
  - 測試：Sandbox 相關 5 個測試類別 30 個測試全數通過（本機隔離 MySQL／Redis／SeaweedFS），含購物車殘留、角色被指派他人、狀態必須是目前狀態。

## 2026-11-26：公開沙盒 MFA 展示與快速展示帳號（V34，分支 `feat/sandbox-mfa-demo`，未合併）

依作者 spec《Figura 公開沙盒：MFA 展示、快速展示帳號、商品多圖與受控重置 v2》第 2.1–2.3、2.5–2.6 節。

- **完成**：
  - `SandboxMode`：環境變數、預設關閉、啟動檢查。
  - 快速展示：共用帳號逐字比對免 MFA，不能改安全設定。
  - MFA 展示：臨時帳號走正式 MFA 路徑、專用唯讀角色、上限與 429、到期拒絕、排程清理。
  - `/api/sandbox/config`；`accountKind`／`sandboxExpiresAt`；ops status 三個欄位；文件 `docs/SANDBOX.md` 與 `OPS_SECURITY.md`。
- **重要檔案**：
  - `config/SandboxMode.java`、`service/SandboxDemoService.java`、`controller/SandboxController.java`。
  - `AdminSessionService`（`mfa` claim 允許 `SANDBOX_SHARED`，每次請求重新核對目前設定）。
  - `StaffMfaService`（拒絕共用帳號；展示帳號強制保存備援碼）。
  - `JwtAuthenticationFilter`（共用帳號、展示帳號的寫入限制）。
  - `V34__sandbox_mfa_demo_accounts.sql`（只新增空表）。
- **測試**：`SandboxModeTest`（6）、`SandboxIntegrationTest`（7，沙盒設定）、`SandboxDisabledIntegrationTest`（5，正式設定）。
  - 本機全套 365 項：只有 2 項 `StaffAccessIntegrationTest` 錯誤，是既有的本機環境問題，與先前相同；其餘全過。
- **Codex 唯讀審查**找到 2 項 P2，都已修正並加測試：
  - 關閉沙盒後，既有臨時帳號不再受到期限制 → 生命週期改為與設定無關，關閉後一律拒絕。
  - 外鍵參照（客服指派）讓清理永久失敗 → 改為停用墓碑。
- **未完成**：spec 2.4 不需登入的沙盒初始化入口（`--sandbox.seed.dir`）與第 3 節資源格式 → 下一個 PR。過渡期伺服器 HTTP seed 改用共用帳號登入。
- **部署**：
  - V34 位於受保護路徑（`src/main/resources`），需受控切換；它只新增一張空表，正式環境不寫入。
  - 正式 env 不得有任何沙盒變數。

## 2026-11-25：MFA 備援碼下載與保存確認（V32–V33，併入 PR #18，未合併）

- 綁定與重新產生的回應附帳號與產生時間；Web 在瀏覽器端產生 `Figura-MFA-Recovery-Codes.txt` 下載（不經伺服器、不放 URL、不存 storage），取消「複製全部」。
- 具 `access.mfa.reset` 的員工（系統管理員／店長）必須下載並勾選確認：伺服器以 `staff_mfa.backup_ack_pending` 擋住業務 API（403 `MFA_BACKUP_ACK_REQUIRED`），直到 `POST /admin/mfa/backup-codes/ack`；其他員工可略過（`BACKUP_SKIP` 稽核）。重新產生需 TOTP（不接受備援碼）、舊碼立即失效，管理員需再次確認。
- 伺服器只能確認「已觸發下載並勾選」，不能確認檔案確實保存；文件與介面依此表述。
- Codex 審查找到 3 項並已修正（V33）：確認必須帶目前批次 ID（舊批次 409）；待確認依目前權限即時判斷，員工升權後必須保存；V33 之前沒有批次的舊資料視為未確認。
- 測試：MFA 整合測試 6 項（管理員確認阻擋、員工略過、重新產生需 TOTP、舊碼失效、舊批次不能確認、升權後要求保存）；全套結果見 PR。`StaffLogin` 測試 helper 會替管理員完成確認。

## 2026-11-25：員工後台強制雙因素（V31，併入 PR #18，未合併）

- **政策**：系統管理員、店長、所有員工都必須綁定 TOTP；顧客不受影響。密碼登入**一律不發 session**：已綁定 → challenge（TOTP 或一次性備援碼）；未綁定 → 綁定 token → `/admin/login/mfa/setup`、`/enroll` 完成後才發 session，並回傳 10 組只顯示一次的備援碼。
- **防繞過**：JWT 新增 `mfa=TOTP` 標記，`authenticate`／`refresh` 都要求；部署前的舊 session 全部失效。綁定 token 與 challenge 綁定簽發時的 `auth_version`，重設、停用或權限變更後舊流程失效；發 session 前再核對版本與綁定狀態。自行停用 MFA 的端點已移除。
- **金鑰未設定**：員工登入回 503 並寫 ERROR 日誌，不降級；`/admin/ops/status` 顯示 `mfaAvailable`、`staffActive`、`staffMfaEnrolled`。
- **復原**：備援碼（HMAC 保存、以 TOTP 重新產生）；管理員重設他人 MFA（權限 `access.mfa.reset`，不可重設自己，撤銷對方 session，稽核 actor／原因，requestId 冪等）；最後一位管理員遺失時的 DB 程序見 `docs/OPS_SECURITY.md`。
- **防暴力與稽核**：token／challenge 各 5 次、帳號 15 分鐘 10 次（含重新產生備援碼端點），Redis Lua 原子扣次；失敗稽核獨立交易保存。
- **其他**：不存在的 API 路徑改回 404，不再被記成伺服器錯誤。
- **測試**：新增 `StaffLogin` 測試 helper，讓所有既有整合測試走真實綁定流程（測試前在隔離 DB 清除該員工 MFA，正式程式無任何略過路徑）；MFA 整合測試 5 項（強制綁定、每個 session 驗證、備援碼一次性、併發與帳號上限、舊 session 失效、重設撤銷 session 與舊 token、顧客不受影響）＋單元測試 3 項（未設定金鑰不降級、缺 MFA 標記拒絕）。全套結果見 PR。Codex 唯讀審查找到 3 項（重設競態、舊 token、備援碼端點猜碼）已修正並加測試。
- **部署注意**：部署前必設 `MFA_ENCRYPTION_KEY` 並離線保存；部署後所有員工需重新登入並綁定，先讓兩位管理員完成綁定。首次登入綁定的風險（密碼外洩者可能搶先綁定）已寫入文件，部署後應儘快完成全員綁定。

## 2026-11-25：Commerce V2 Phase 1–7（V25–V30，未合併，需受控切換）

分支 `feat/commerce-v2-specs`（Web／App 同名）。計畫、完成狀態與待啟用清單：`docs/COMMERCE_V2_PLAN.md` §6–7。契約：`CATALOG_SEARCH_API`、`ENGAGEMENT_API`、`WAREHOUSE_API`、`SUPPORT_API`、`OPS_SECURITY`，Web `docs/SEO_DEPLOYMENT.md`。**V25–V30 位於受保護路徑，需作者受控切換；不 merge、不部署、未碰正式 DB。** V1–V24 bytes 不變。

- **P1 規格（V25）／P2 搜尋（V26）**：規格欄位與白名單；既有 99 款不填規格；AI 概念材質公開不出現在 materials。ngram 搜尋、facets、排序白名單（含 STOCK_FIRST）；可下單批次規則（開放、未截止、有配額、款式啟用）由搜尋、商品摘要、提醒掃描共用；主檔改名同交易重建 search_text。
- **P3（V27）**：收藏（含訪客合併）、商品提醒（`ProductAlertScanner` 狀態轉換才通知、首次只建基準、source_id 防重）、通知偏好、站內通知匣（outbox 增 product parent 與 read_at）；`EmailSender`＋`MockEmailSender`。
- **P4 SEO**：`/api/seo/head|body|meta|sitemap.xml|robots.txt|guides`、`GuideCatalog`（只寫系統實際規則與一般知識）；無評價、offers 預設關閉、AI 概念商品不輸出 Product；已發布政策頁才索引。
- **P5（V28）**：出貨單合併（只搬 shipment_item，運費只減不增，差額 `shipping_adjustment` 待審）、私人倉庫暫存（暫存中不可出貨，單筆端點也擋）、到期提醒、員工解除／延長、運費調整審核（CREDIT_MOCK 只改狀態）。
- **P6（V29）**：政策頁草稿→送審→**發布者不可是最後編輯者**；8 個空白草稿，未發布公開端點不回草稿（標題用固定名稱）。客服單（內部備註不外露、關聯訂單須本人）、測試物流追蹤與到店／異常通知、`CarrierAdapter` 接入點。
- **P7（V30）**：員工 TOTP（自願、AES-GCM 加密、challenge 原子扣次數與一次性消耗、帳號層級節流、失敗稽核）、銷售報表（模擬／綠界測試／真實分開，真實營收 0）、低庫存、營運狀態、未處理例外錯誤代碼與 ERROR 日誌（原本 500 不記錄）。
- **測試**：新增 ProductSpecs 4、CatalogSearch 2、Engagement 3、Seo 2、Warehouse 2、Support 3、Ops 2。全套 **342 項：0 failures、2 errors（`StaffAccessIntegrationTest`，本機 DB 角色數既有問題）**。本機測試環境需 `MOCK_NOTIFICATIONS_ENABLED=true` ，否則通知測試 404。測試連線池上限（每個快取 context 4 條）與 MFA 測試金鑰放在 `src/test/resources/application.properties`；CI 曾因多個 context 耗盡 MySQL 連線而失敗，已修正，GitHub `verify` 通過。測試 DB 先前失敗殘留的 34 筆 1990 年 outbox 合成資料已延後到 2099，才讓 worker 測試通過。
- **Codex 唯讀審查**：P1–2 六項、P3–7 六項（MFA 併發繞過 P1、MFA setup 競態、提醒與客服回覆死鎖、草稿標題外洩、失敗稽核回滾）全部修正並加測試；覆審再指出帳號層級節流可被併發繞過，已改為 Redis 原子先保留額度再核對並加測試。
- **本機 demo**：DB 已到 V30，API 以新 jar 執行於 19092；經 Web 代理驗證收藏／提醒／通知、報表（真實營收 0）、低庫存、營運狀態、政策頁未發布、員工登入（未啟用 MFA）不變。本機未設 `MFA_ENCRYPTION_KEY`，MFA 顯示不可用屬預期。
- **未完成／限制**：正式金流、Email、物流 API、Search Console、nginx SSI（部署契約）、政策內容、倉庫與運費政策、備份排程皆列待啟用；新後台頁未以員工帳號在瀏覽器實際點過；App 未做真機；`StaffAccessIntegrationTest` 2 項為本機 DB 角色數既有問題。
- **下一步**：作者審核 PR → 隔離環境演練 V25–V30 → 受控切換 → 合併 API，再合併 Web／App；審核 gateway SSI。

## 2026-11-19：商品多圖與 V24（未合併／受控切換前不可 merge）

分支 `codex/product-gallery`，基於遠端 main `6121c3a`；配對 Web `codex/comfyui-product-gallery`。**V24 位於 CD 受保護路徑 `src/main/resources/`，需要作者在伺服器執行受控 schema／contract switch；本輪不 merge、不部署、不操作正式 DB。** V1–V23 bytes 不變。

- 新 `ProductGalleryService`／`GalleryMapper`／`GalleryPayloads` 與 V24 四張 additive 表（gallery、variant、command、gallery_event）。最多六張，用途、完整排序、獨立主圖、替換／移除；舊 cover lazy materialize，Catalog／App 的 image 五欄與單主圖 API 保持相容。新舊 audit 都可讀，沒有刪改歷史 API。
- 寫入 actor live grant → product → 全域 UUID reservation → cleanup queue；商品版本、主圖、圖組、衍生 metadata 與 audit 同 SQL transaction。新請求必帶 `expectedActorId`，只作 Principal 的交易內身分前置核對，audit actor 仍只取 Principal。PNG／JPEG 來源 bytes 重編碼；S3 PUT 前持久 orphan reservation、清理包含所有 active gallery／variant 引用，故障／回滾不會刪 active 圖。
- JDK ImageIO 衍生 320／640／1024 寬圖片，不拉伸、不放大；私有 SeaweedFS、不可變 key、來源與衍生 bytes／hash 核對、nosniff／no-store。舊單圖沒有 variants 時仍讀原圖；移除主圖（含 legacy API）遞補排序第一張。
- 公開 GET `/catalog/products/{id}/image` 只有已上架有效商品圖組；原 `.../image/{imageId}` 增 width 選項。員工沿用固定權限路徑／Cookie／CSRF，不新增任意 URL 授權。JSON REMOVE 用 DELETE 保持獨立 remove grant。完整合約及回退限制見 `docs/PRODUCT_GALLERY_API.md`。
- **測試／build**：全新 `figura-gallery-20261119` Docker project＋空 figura_shop_demo／獨立 Redis／SeaweedFS，Java 21 完整 `mvn package` **324 項：322 通過、2 舊 migration fixture opt-in skip、0 failures／errors**。保留原單圖測試，新增五項 gallery 測試涵蓋 publication／舊版相容／尺寸／上限／排序／主圖／替換／全球 request ID／併發／CSRF／即時 grant／actor precondition／稽核回滾／active cleanup。V24 實際套用，未更動既有 DB。
- 本機多個 Spring test contexts 曾耗盡預設 MySQL 連線，僅測試私有環境設 Hikari max=5／minIdle=0 後重跑成功。兩個缺省略過的是 `SHOP_MIGRATION_FIXTURE_SKU` 與 `SHOP_V5_FIXTURE_CUSTOMER` 的既有升級 fixture；Redis 兩項已啟用並通過。
- Maven 預設 target JAR 被原本本機 API 鎖住，首輪 repackage 失敗；後改 ignored `work-gallery.pom.xml`（只改 build.directory，來源／依賴／測試不變）輸出到 `work/gallery-target`，完整 package 成功。已由 origin/main 的隔離建置還原原 `target` 可執行 JAR，暫用 worktree 已移除，既有 API HTTP 200。沒有重啟或升級原有 demo API／DB。
- **Web／App**：Web production build、46 項真瀏覽器本機整合通過；兩款各四張主圖裁切候選經實際 API 儲存與顧客詳情展示；新側面／情境有漂移全部退回，作者尚未 signoff。App 未改，遠端 main analyze／27 tests＋2 skip／Web release build 通過，原 image 路徑相容；不宣稱 Android／iOS 裝置完成。
- **Codex 唯讀 review**：提供完整 diff／新增程式作靜態審查，修正 actor 競爭、legacy 主圖遞補與 Web pipeline 兩項中斷恢復，共四項 P2；覆審無 P0／P1／P2。CLI 原 inspection tool 無法啟動的限制已如實記錄，審查不冒充測試。
- 證據：`docs/verification/product-gallery-2026-11-19.json`。Raw logs／密碼／測試產物在忽略的 work。本輪 WebP／AVIF 只在 ComfyUI 本機匯出／比較頁，API 仍 PNG／JPEG；沒有加入伺服器外部編碼器。正式 CWV、真機、正式圖片採用及 schema switch 未做。
- 下一步：作者簽核圖組；安排受控切換與回退演練，先暫停圖片寫入／舊 cleanup（舊程式不知道 gallery／variant 引用）。PR 保留未合併狀態；不得自動 merge 或以一般 CD 直接套 V24。



## 2026-11-18：Phase 5 配送：運費、宅配／超商、合併／分開出貨、出貨單（V23，含 schema 變更）

分支 `feat/shipping`（疊在 `feat/preorder-deposit` 上）。**新增 `V23__shipping_methods_and_shipments.sql`（受保護路徑），合併前需作者受控切換**；需先完成 V21、V22。V1–V22 未改。

- **V23**：放寬 `customer_order.ck_order_totals`／`preorder_order.ck_preorder_order_amount` 的 `shipping_twd=0` 為 0–100000（新 migration 改 CHECK，不改舊檔）；`shipping_method`（HOME 宅配到府、CVS 超商取貨；基本運費、免運門檻、開放與否、版本）＋`shipping_method_event` 稽核；`shipment`（目的地快照、運費、商品金額、測試物流 carrier=TEST、`MOCK-` 貨件號）、`shipment_item`（每張訂單只屬一張出貨單）、`shipment_event`（整張出貨／送達稽核）；`checkout_group` 記錄配送方式／策略／運費；權限 258–263（出貨單讀取／詳情／出貨／送達、運費讀取／修改；一般員工只有讀取）。**預設費率是測試值（宅配 120／滿 3000 免運、超商 60／滿 1500 免運），上線前需作者核定**。
- **結帳**：`GET /customer/checkout/quote?shippingMethod=HOME|CVS&deliveryStrategy=SPLIT|COMBINED`；`GET /customer/checkout/pickup-stores`（5 間**測試門市**，不是真實超商資料）；`POST /customer/checkout` 新增 `shippingMethod`、`deliveryStrategy`、`pickupStoreId`（省略＝宅配分開寄；舊客戶端未含運費的金額會 409 要求重新核對，不會默默多收）。SPLIT 每組一張出貨單、各自計運費；COMBINED 全部一張出貨單、只算一次運費（記在現貨單，沒有現貨時記在第一張預購單）。運費依每個包裹的商品金額判斷免運，記在承運訂單的 `shipping_twd`，所以付款、退款金額自動含運費；訂金預購的運費加在尾款。直接購買、直接預購維持原行為（免運、沒有出貨單）。
- **出貨單**：狀態由組成訂單推導（WAITING 付款／尾款／到貨／待核對、READY、SHIPPED、DELIVERED、CANCELLED），`/admin/shipments`、`/admin/shipments/{id}`、`POST .../ship`、`.../deliver`（需 `MOCK_FULFILLMENT_ENABLED`）整張出貨或送達，同時寫入每張訂單既有的履約紀錄、版本、批次出貨數與通知；同 requestId 重送回原結果、內容不同 409。合併出貨單內的訂單不能用舊的單筆出貨端點（避免一半寄出）；單一訂單的出貨單兩種端點都可用。訂單詳情（現貨、預購）附上 `shipment`。
- **運費規則**：`GET/PUT /admin/shipping-methods/{code}`（版本、原因、稽核、同 requestId 重送）；停用的配送方式報價 `ready=false`、下單 409。
- 鎖序：出貨單操作 actor/grant → 顧客 → 現貨訂單 → 預購批次（排序）→ 預購訂單（排序）→ 出貨單，與付款、單筆履約、時程／尾款通知一致。
- 測試：`ShippingIntegrationTest` 4 項（各方式／策略運費與免運門檻、超商合併出貨等預購到貨後整張出貨與送達、分開寄各訂單運費與訂金尾款含運費、單筆出貨相容、舊客戶端金額、運費規則稽核／版本／權限／停用）。`UnifiedCheckoutIntegrationTest` 金額改為含預設運費。全套 `mvn test`：313 項，只剩既有 8 項本機通知失敗（測試 context 屬性順序與 Phase 4 測試一致以共用連線）。本機瀏覽器（隔離 DB）：結帳切換宅配／超商、分開／一起寄，運費 240／120／0 正確；超商合併下單 → 兩張付款 → 等預購到貨 → 到貨分配 → 整張出貨 → 訂單頁顯示測試貨件號、訂單中心兩張皆已出貨。
- 未完成／待確認：真實物流／超商 API、真實門市選擇、運費正式費率、部分出貨與退貨寄回運費，都需實際服務與作者核定（見 CLOUD_LOCAL_FOLLOWUP）。員工後台頁面未在瀏覽器實際操作（員工登入被本機權限設定擋下），以 API 測試與型別檢查涵蓋。

## 2026-11-18：Phase 4 預購訂金／尾款、延期與通知（V22，含 schema 變更）

分支 `feat/preorder-deposit`（疊在 `feat/unified-cart` 上）。**新增 `V22__preorder_deposits_and_schedule.sql`（受保護路徑），合併前需作者受控切換**；需先完成 V21。V1–V21 未改。

- **V22**：`preorder_batch` 加 `payment_mode`（FULL／DEPOSIT）、`deposit_twd`（每件訂金，需小於單價）、`balance_days`（1–60）、`balance_called_at`；`preorder_order` 加付款條件快照（`deposit_twd`、`balance_twd`、`balance_status` NONE／NOT_DUE／DUE／PAID、`balance_due_at`、`balance_paid_at`），CHECK 保證訂金＋尾款＝總額；`preorder_mock_payment.stage`（FULL／DEPOSIT／BALANCE）；新表 `preorder_schedule_event`（延期／調整／尾款通知的不可變稽核，`public_reason` 給顧客、`note` 只給員工）；權限 256 `preorders.schedule`、257 `preorders.balance.call`（只給管理員角色）。既有資料經預設值成為 FULL，原付款／退款紀錄不動。
- **付款**：訂單 `status=PAID` 對訂金訂單代表「訂金已付、名額已確保」（held→paid 只發生一次）；尾款另由 `balance_status` 追蹤，尾款付款不動名額。付款金額一律由伺服器決定（`payNowTwd`）。晚到／重複通知：尾款付款遇到已退款或非待付尾款 → REVIEW_REQUIRED（保留證據、不復活）。
- **尾款通知**：`POST /admin/preorders/{id}/balance-call`（需先登記到貨）把已付訂金、未通知的訂單改為 DUE，期限＝現在＋`balance_days`，並排入 `PREORDER_BALANCE_DUE` 通知；之後才付訂金的訂單自動進入 DUE。逾期不自動沒收或取消（正式政策待作者核定），訂單中心把待付尾款列在「待付款」。
- **延期／調整**：`POST /admin/preorders/{id}/schedule` 更新批次與尚未到貨、未結束訂單的預計到貨區間，記錄前後日期與顧客說明，通知 `PREORDER_DELAYED`（延後）或 `PREORDER_RESCHEDULED`（提前／調整）。顧客訂單 `schedule` 只列下單後的異動、只含對外說明。
- **鎖序**：時程／尾款通知為 actor/grant → 受影響顧客（依 ID）→ batch → 訂單（依 ID），不取 master guard；與下單（customer → master → product → batch）、付款／取消／退款（customer → batch → order）一致，避免 outbox 外鍵造成的 customer 鎖反向等待。名單在鎖批次後若出現未鎖的顧客，回 409 要求重讀。
- **分配與退款**：訂金訂單需尾款已付才可分配到貨；整筆退款（未到貨）會對每一筆成功付款各寫一筆退款稽核（訂金、尾款），訂單版本依筆數遞增，顧客看到退款合計。
- **相容**：批次寫入未送付款條件時 fingerprint 與 V22 前相同（升級前未確認的原操作仍可原 requestId 核對）。統一結帳報價依批次條件回 `payNowTwd`／`payLaterTwd`。
- 測試：`PreorderDepositIntegrationTest` 5 項（訂金→到貨→尾款通知→尾款→分配、後付訂金自動待付尾款、延期／調整紀錄與通知且不洩漏內部說明、只付訂金退款與訂金＋尾款兩筆退款、條件驗證與全額不變、統一結帳報價、尾款通知與付款並發無死鎖）。全套 `mvn test`：308＋1 項，只剩既有 8 項本機通知失敗。本機瀏覽器實測（隔離 DB）：商品頁顯示付款方式、結帳顯示先付訂金／之後尾款、付訂金、延期紀錄、尾款通知後訂單中心顯示待付尾款、付尾款。
- 未完成／待確認：尾款逾期處理政策（目前只顯示期限）、部分到貨或部分退款仍不支援；員工後台頁面未在瀏覽器實際操作（登入員工帳號被本機權限設定擋下），以 API 測試與型別檢查涵蓋。

## 2026-11-18：Phase 3 統一購物車與結帳（V21，含 schema 變更）

分支 `feat/unified-cart`（疊在 `feat/order-center` 上）。**新增 `V21__unified_cart_and_checkout_groups.sql`，屬受保護路徑 `src/main/resources/`：合併前需作者在伺服器端做受控切換（contract switch）**；V1–V20 未改。

- **V21**：`customer_cart_preorder`（本人購物車的預購項目，以批次為鍵、1–100 件，FK 到購物車與批次）；`checkout_group`（一次結帳，`UNIQUE(customer_id,request_id)`＋內容 fingerprint）；`checkout_group_order`（每張子單一列，現貨／預購恰一，訂單 ID 唯一）。只新增表，不改既有欄位。
- **購物車**：`PUT/DELETE /customer/cart/preorders/{batchId}`（及 `/mobile/...`），核對整車版本；批次需 OPEN、未截止、商品上架且 SKU 啟用、數量 ≤ 可用配額；**不保留配額**。現貨＋預購合計最多 50 個品項。`CartView` 新增 `preorders`、`preorderSubtotalTwd`、`totalTwd`、`checkoutReady`（原 `items`／`subtotalTwd`／`ready` 只計現貨，舊客戶端相容）。
- **結帳**：`GET /customer/checkout/quote` 回伺服器分組（現貨一組；每個預購批次一組，含到貨區間／月份、截單、payNow／payLater）；`POST /customer/checkout`（`requestId`、`cartVersion`、`addressId`、`addressVersion`、`expectedTotalTwd`）**單一交易**：customer 鎖 → master guard → 依 ID 排序鎖商品 → 重讀購物車核對總額 → 建立現貨子單（重用 `OrderService.createForCheckout`，MANDATORY）→ 依批次 ID 排序建立預購子單（重用 `PreorderOrderService.place`）→ 清空購物車（現貨與預購）→ 版本＋1。任何一張失敗（配額不足、價格變動、版本不符）**全部回滾**，購物車保留。子單 requestId 由主 requestId 決定性衍生；同 requestId 同內容重送回目前狀態（`replayed=true`）且不再保留，不同內容 409。
- **相容**：舊 `POST /customer/orders`（購物車只結現貨）照舊運作，且不動預購項目；`/orders/direct`（直接購買）、`/preorders`（直接預購）不變。
- 測試：`UnifiedCheckoutIntegrationTest` 6 項（混合拆單與冪等、任一預購失敗連現貨一起回滾、價格／版本／欄位／他人地址／未登入、批次狀態與配額與版本、舊端點相容、並發搶最後配額只有一方成功與純預購購物車）。各 Flyway 筆數斷言改為比對 classpath 上的 migration 檔數（之後新增 migration 不必再改測試）。隔離 DB 全套 `mvn test`：304 項，失敗只剩既有 8 項通知相關（本機 `MOCK_NOTIFICATIONS_ENABLED` 與非空 DB；CI 用全新 DB）。本機 demo 啟動自動套用 V21；網站與 App 實機下單（混合 3 張、純預購 1 張）通過。
- 待辦（非阻斷）：舊會員清理包（`work/cleanup-20261118/`）如需再執行，要納入 `checkout_group*` 與 `customer_cart_preorder`。

## 2026-11-18：Phase 2 統一訂單中心（唯讀 API）

分支 `feat/order-center`（疊在 `feat/buy-now` 上）。**無 schema、未改受保護路徑**。

- `GET /customer/order-center`、`/mobile/customer/order-center`（網站 Cookie 與 App Bearer 共用路由允許清單），參數 `kind=ALL|STOCK|PREORDER`、`stage=ALL|PENDING_PAYMENT|WAITING_ARRIVAL|TO_SHIP|SHIPPED|COMPLETED|RETURNING|CANCELLED|REFUNDED|REVIEW`、`sort=NEWEST|OLDEST|AMOUNT_DESC|AMOUNT_ASC`、`page`、`pageSize≤50`；回傳摘要列表、`total`、各階段 `counts`。詳情與操作仍用原本 `/customer/orders/{id}`、`/customer/preorders/{id}`。
- `OrderCenterService`：一個 `UNION ALL` 合併本人現貨與預購，在 DB 內篩選、排序、`LIMIT/OFFSET`，所以分頁與總數是跨兩種訂單的全域結果；現貨明細以本人範圍的彙總 join 取得。stage 由原始狀態推導、不改任何資料；**未處理的付款核對最優先**（取消／逾時後晚到的成功通知會出現在「付款待核對」）。owner 只取 Principal，參數用 enum 白名單。
- 測試：新增共用 `ShopIntegrationSupport`（之後各階段共用）與 `OrderCenterIntegrationTest`（3 項：真實付款／出貨／取消／預購付款產生六種狀態，驗證 stage、篩選、金額與時間排序、跨類型分頁、counts、本人隔離、401／400、App Bearer 與 Cookie 隔離、取消後晚到付款進入核對）。
- 待辦（非阻斷）：大量訂單時的 `EXPLAIN` 效能驗證；核對退款後回到原階段的整合測試。

## 2026-11-18：會員架構定案（正式電商方向）

同分支 `feat/contact-only-login`，無 schema 變更、未改 `src/main/resources/`。作者決定不再保留練習版的暱稱、帳號名稱登入與舊註冊格式。

- **本人資料 `View`** 只回傳 `{id, createdAt, email, phone, emailVerified}`；不再回傳內部 `username`／`displayName`（Web／App 同步移除）。`customer.username`／`display_name` 欄位保留（NOT NULL，維持 schema 相容），由系統產生內部值，不能登入、不對外。
- **刪除無用程式**：舊會員 API `UserController`（`/api/user/*`，filter 早已回 410、不可達）；`CustomerPayloads.USERNAME`、`CustomerMapper.byUsername`、`CustomerSessionService.normalize`。`/api/user/*` 仍由 filter 回 410。員工端 `user` 表、`AdminUser*`、認證、Token、稽核未動。
- **沙盒示範會員**：`DemoCustomerSeeder`（demo profile，由 `DemoAccountInitializer` 啟動時呼叫）在提供私有 `DEMO_CUSTOMER_PASSWORD` 時建立 Email `demo-customer@example.com`、手機 `0900000000`、Email 已驗證的會員。已存在只核對手機／啟用／驗證（不符停止啟動）與密碼（不符只記錄 ERROR：AGENTS 不能重設既有用戶，也避免整個沙盒起不來；但這代表公開帳密失效，重置後登入驗收必須失敗）；不修改資料；未設定就不建立。建立與核對在獨立連線上用 MySQL 具名鎖序列化，並行時不會誤判。沙盒（demo profile 且有示範密碼）下：此 Email 的忘記密碼不發連結、既有重設連結無效（公開員工示範帳號能讀模擬信件，否則訪客可改掉公開密碼）；訪客不能註冊此 Email 或手機。正式環境（非 demo profile）即使有這個變數也不受影響。選用 `DEMO_CUSTOMER_SELF_HEAL=true` 每分鐘補建，只是安全網。新增 `DemoCustomerIntegrationTest`（9 項）。
- **伺服器端每日重置（不在任何 repo，需作者修改，尚未完成）**：
  1. 沙盒私有環境加 `DEMO_CUSTOMER_PASSWORD=figura-demo-customer`（與 README／App Release 說明一致）。
  2. 重置資料移除舊 `demo_customer`（只有帳號名稱）列；**不要**在重置資料裡放新版示範會員（交給 API 建立，密碼才會和環境變數一致）。
  3. 重置流程必須是「停 API → 重置資料庫 → 啟動 API」。示範會員與員工示範帳號 `shop_admin`／`shop_staff` 都只在 API 啟動時建立（員工帳號只在 `user` 表為空時建立），不重啟就不會補回。`DEMO_CUSTOMER_SELF_HEAL` 不能取代重啟：它不知道還原何時進行、不補員工帳號。
  4. 重置後驗收：API log 沒有「示範會員」ERROR；用 `demo-customer@example.com` 與 `0900000000` 各登入一次、用 `shop_admin` 登入一次；任何一項失敗都算重置失敗。
- **測試**：整合測試改驗 View 不含內部欄位，並以資料庫中的真實內部 username 驗證不能登入（401）。隔離 DB `mvn package`：284 項，失敗只有既有 8 項（NotificationIntegrationTest×7、PreorderOrderIntegrationTest×1；開 `MOCK_NOTIFICATIONS_ENABLED=true` 後剩 1 項，原因是測試 DB 不是空的，CI 用全新 DB 不受影響）。本機 demo 重啟後示範會員自動建立，用 Email（大小寫不同）與手機（含連字號）登入成功；HTTP smoke：customer 23、mobile 19、shopping 28、orders 24、payments 23 通過；App live 2 項、網站登入與會員頁實測通過。
- **舊會員清理**：`work/cleanup-20261118/` 改為檢查「新版示範會員存在」（Email＋手機），舊 `demo_customer` 隨其他舊帳號刪除；隔離 DB 再演練一次清理＋單一交易回復，結果相同。
## 2026-11-18：直接購買（單一款式下單，不經購物車）

分支 `feat/buy-now`（疊在 `feat/contact-only-login` 上；無 schema 變更、未改 `src/main/resources/`）。

- `POST /customer/orders/direct`（Cookie＋CSRF）：`requestId`、`productId`、`skuId`、`quantity`(1–99)、`addressId`、`addressVersion`、`expectedSubtotalTwd`。與購物車結帳共用同一建立流程（customer 鎖 → 依 product ID 排序鎖商品與 SKU → 保留庫存 → 30 分鐘期限 → 通知 outbox，同交易），但**不讀取也不清空購物車**。
- 直接購買訂單以 `cart_version=0` 標記（購物車有品項時版本必 ≥1）。同 requestId 重送需同款式／數量／地址／金額，否則 409；購物車與直接購買的 requestId 互不可沿用。
- 測試：`DirectOrderIntegrationTest` 2 項（只保留該款、購物車版本與品項不變、重送冪等、跨用途 requestId 409、庫存不足／金額不符／SKU 不屬於商品／他人地址／下架／數量越界／多餘欄位／CSRF／未登入）。訂單、購物車、付款相關測試全過。

## 2026-11-17：關閉帳號名稱登入與暱稱（只剩手機＋Email）

分支 `feat/contact-only-login`（無 schema 變更、未改 `src/main/resources/`）。作者要求：開發階段，舊帳號與相關訂單可刪。

- 註冊只接受 `phone`＋`email`＋`password`；送 `username`／`displayName` 回 400（舊格式與 Flutter App 舊註冊格式都停用）。
- 登入識別只認 Email 或台灣手機；系統產生的內部 `username`（`m_…`）與舊帳號名稱都不能登入。
- 移除暱稱修改：`PATCH /customer/me`、`/mobile/customer/me` 與 `Profile` DTO、`updateOwnDisplayName`。`username`／`display_name` 欄位仍是資料庫必填，由系統產生、不對外使用；（2026-11-18 起 `View` 不再回傳這兩欄，見最上方）。
- 測試全面改為手機＋Email 註冊（`TestPhones`），身分測試改成驗證「舊格式被拒、帳號名稱不能登入」。完整測試僅剩既有 8 個失敗。
- **HTTP smoke 腳本（2026-11-18 補）**：`scripts/smoke_*.py` 共 13 支原本仍用帳號名稱＋暱稱註冊、帳號名稱登入，在本分支會全部失敗（CI 只跑 Maven 測試，沒有跑這些腳本，所以 CI 綠燈沒有發現）。已改成手機＋Email 註冊、Email 登入；`smoke_customer.py` 改驗「舊格式註冊 400、帳號名稱登入 401、修改暱稱 403、本人資料含 Email／手機」；`smoke_mobile.py` 產生的 App fixture `APP_TEST_USERNAME` 改為 Email。本機隔離 demo（feat/buy-now 建置）實跑：customer 23、mobile 19、shopping 28、orders 24、payments 23、preorders 30 項通過；`smoke_preorder_orders` 在「MOCK 通知派送」失敗，因本機 demo 設定未開 `MOCK_NOTIFICATIONS_ENABLED`（與既有 NotificationIntegrationTest 失敗同源），註冊／登入步驟已通過。
- **沙盒示範帳號（上線前必做，伺服器端）**：每日重置建立的 `demo_customer` 沒有 Email／手機，本分支上線後**無法登入**，而且會被舊帳號清理腳本視為舊帳號刪除。（2026-11-18 更新：改由 `DemoAccountInitializer` 建立新版示範會員，見最上方；舊 `demo_customer` 種子移除即可。）員工示範帳號 `shop_admin`／`shop_staff` 不受影響。
- **Flutter App 相容**：App 需同時更新（figura-app `feat/contact-only-login`）：註冊改手機＋Email、登入接受 Email、移除修改暱稱。舊版 App 在本分支上線後：登入用手機可以（舊版欄位驗證擋 Email）、註冊與修改暱稱會失敗。
- **舊帳號刪除**：本機 demo DB 已刪 3 個舊帳號（無訂單）。正式環境需由伺服器端在部署之後、維護時段內，依 `work/cleanup-20261118/README.md` 執行（不進 Git；`backup.sh` 整庫＋逐列備份與只讀預演 → `02-cleanup.sql` 單一交易清理 → `03-verify.sql` 核對 → 清 Redis；回復用 `restore-rows.sh` 單一交易逐列回復或整庫還原）。**舊的 `work/cleanup-legacy-customers.sql` 已停用**（改名 `.SUPERSEDED.sql.txt`：沒有示範帳號保護、逐表核對與回復程序，且已出貨預購會把到貨數錯誤釋出）。2026-11-18 新版在隔離測試 DB 演練：清理→逐列回復後 24 張表 CHECKSUM 與計數和清理前完全相同。已在隔離測試 DB 以 ROLLBACK 演練 273 個舊帳號／215 訂單／67 預購，約束與庫存／配額計數全部一致。執行後另刪 Redis `shop:customer:session:<id>:*`、`shop:customer:mobile:session:<id>:*`。

## 2026-11-17：綠界（ECPay）測試環境信用卡付款（V20，含 schema 變更）

分支 `feat/ecpay`（基於 `feat/customer-email-phone`，需與前端 `feat/ecpay` 一起上線）。**只接綠界測試環境，不會實際收款**；現貨訂單限定，預購仍只有付款模擬。

- **V20**：`mock_payment` 新增 `provider`（預設 `MOCK`，可為 `ECPAY`）與 `gateway_trade_no`（綠界 TradeNo，僅 ECPAY）。純新增欄位，舊程式插入仍得到 MOCK。**需作者受控切換後才能 merge。**
- **設定（私有環境變數，預設停用，不在 yml）**：`ECPAY_ENABLED`、`ECPAY_MERCHANT_ID`、`ECPAY_HASH_KEY`、`ECPAY_HASH_IV`、`ECPAY_RETURN_URL`（綠界伺服器回呼，公開 https）、`ECPAY_CLIENT_BACK_URL`（如 `https://<站>/shop/orders`，自動加 `?ecpay=<訂單ID>`）、`ECPAY_ACCEPT_SIMULATED_PAID`（預設 false）。`ECPAY_CHECKOUT_URL` 只允許綠界測試 AIO 網址，啟動時檢查；http 只允許 localhost。
- **建立**：`POST /customer/orders/{id}/ecpay-payments`（Cookie＋CSRF，`requestId`／`expectedOrderVersion`，冪等同 mock）。金額、MerchantTradeNo（`FG`＋18 碼）取伺服器快照，回傳表單欄位與 CheckMacValue，前端以表單 POST 到綠界。未完成的綠界付款在同一訂單重新付款時改為 FAILED（留 event），若之後才收到成功通知 → REVIEW_REQUIRED，不扣庫、不復活。
- **回呼**：`POST /payments/ecpay/callback`（免 Cookie／CSRF，只收 form、拒 query string 與重複欄位）。常數時間核對 CheckMacValue → MerchantID → 交易編號 → 金額，交給既有 `PaymentService.process` 核心（同交易扣庫、PAID、通知 outbox）。eventId = name-based UUID(MerchantTradeNo|TradeNo|RtnCode)，重送不重複扣庫。成功回 `1|OK`；驗證失敗回 `0|…`（綠界會重送）。`SimulatePaid=1` 預設只回 `1|OK` 不變更。ClientBackURL 只是前端頁面，**不改任何狀態**（避免 camp 專案未驗簽 return 被當成付款成功的漏洞）。
- 退款仍為模擬，不會呼叫綠界退刷；ATM／超商等非同步付款未做。
- **測試**：`EcpayGatewayTest`（官方文件 CheckMacValue 範例比對、設定檢查）、`EcpayIntegrationTest` 5 項（表單／重送、簽章成功只扣一次、偽造／竄改／金額不符／錯商店／未知編號／query／SimulatePaid 都不變更、mock 回呼不能結算綠界付款、重新付款與晚到成功待核對）。Flyway 計數 19→20。
- **上線待辦**：公開沙盒必須讓綠界伺服器能 POST 到 ReturnURL；Cloudflare 若擋（如先前擋 Python UA），需為 `/figura/api/payments/ecpay/callback` 加例外。本機無法收到綠界回呼，只能用簽章測試驗證。

## 2026-11-17：顧客手機＋Email＋密碼註冊、Email 驗證、忘記密碼（V19，含 schema 變更）

> 歷史紀錄：本段提到的舊帳號名稱註冊／登入與 `demo_customer` 帳號名稱登入，已被上方「會員架構定案」取代（只剩手機＋Email）。

分支 `feat/customer-email-phone`。**有 schema 變更（`src/main/resources/db/demo-migration/V19__…`，CD 受保護路徑），PR 不可直接 merge，需作者在伺服器端受控切換。** V1–V18 未改；V19 只新增可 NULL 欄位與新表，舊版程式可在新 schema 上運作。

- **V19**：`customer` 新增 `email`（ASCII、小寫正規化、UNIQUE）、`phone`（09xxxxxxxx、UNIQUE）、`email_verified_at`；新表 `customer_email_token`（一次性連結，只存 SHA-256、用途 VERIFY／RESET、到期與使用時間）、`customer_mock_email`（模擬寄信）。不寫入任何資料列，不改權限資料。
- **註冊** `POST /api/customer/auth/register`：新版 `{phone,email,password}`（不需暱稱；內部自動產生 `m_…` username，暱稱預設「會員＋手機末四碼」）。舊版 `{username,password,displayName}` 仍可用（Flutter App 相容），兩種不可混用。Email／手機各自重複回 409「此 Email 已被註冊」／「此手機號碼已被註冊」（大小寫、+886／空白／連字號寫法視為同一個；並發由唯一鍵保證只有一筆）。
- **登入**：`username` 欄位可填 Email、手機或舊帳號名稱；失敗一律 401「帳號或密碼不正確」，不揭露帳號是否存在。網站與 App 登入相同。
- **Email 驗證**：新版註冊後寄驗證信（24 小時）；`POST /api/customer/auth/email/verify {token}`（公開）；`POST /api/customer/email/verification`（本人重寄，60 秒一次；新連結使舊連結失效）。手機不驗證（展示用途）。目前不因未驗證阻擋下單。
- **忘記密碼**：`POST /api/customer/auth/password/forgot {email}` 一律 200（不揭露信箱是否註冊；同一信箱每小時最多 3 封）；`POST /api/customer/auth/password/reset {token,password}`（30 分鐘、一次性），成功後撤銷該顧客所有網站與 App 登入。
- **模擬寄信**：`MOCK_EMAIL_ENABLED=true` 時寫入 `customer_mock_email`，不實際寄出；預設 false（不寫入，連結不外流）。員工以 `GET /api/admin/notifications/mock-emails` 讀取，沿用既有「通知詳情」權限（`/api/admin/notifications/*` GET），未新增權限資料。接真實寄信服務時只需替換 `CustomerEmailService.deliver()`。
- **回應欄位**：`CustomerPayloads.View` 新增 `email`、`phone`、`emailVerified`（舊帳號為 null／false）。
- **測試**：新增 `CustomerEmailPhoneIntegrationTest`（7 項：正規化與重複、並發同 Email、Email／手機登入與一致失敗訊息、驗證一次性與重寄節流、忘記／重設與撤銷登入、忘記密碼節流、模擬信件僅員工可讀）。`CustomerIdentityIntegrationTest` 回應欄位斷言更新；7 個測試的 Flyway 版本數 18→19。
- **驗證結果**：隔離全新 DB（獨立 compose project、不同 port，測後刪除）`SHOP_MYSQL_INTEGRATION=true mvn package`：271 項，新增與顧客相關全部通過；**8 項失敗為既有問題**（`NotificationIntegrationTest` 7 項、`PreorderOrderIntegrationTest.notificationSafeSnapshots…` 1 項，mock 派送回 404），已在未修改的 main 上以同一環境重現相同 8 項，與本次無關，未修。本機 V19 套用成功，瀏覽器端到端：註冊、重複 Email／手機、手機登入、模擬驗證信與連結一次性、忘記密碼（不存在信箱不寫信）、重設後舊登入失效與新密碼登入。
- **伺服器端需要**：受控切換套用 V19；沙盒／正式站若要展示驗證信與重設密碼，需在私有環境設 `MOCK_EMAIL_ENABLED=true`；沙盒每日重置的 `demo_customer` 可維持帳號名稱登入（**2026-11-18 更正**：contact-only-login 上線後帳號名稱不能登入，每日重置種子必須替 `demo_customer` 設定 Email `demo-customer@example.com`，見最上方段落）。
- **未完成**：Facebook／LINE 登入（前端按鈕先顯示、無動作，待作者申請金鑰）；真實寄信服務；`NotificationIntegrationTest` 既有失敗。
- **Codex 審查後修正（同日）**：
  - 登入與重設密碼競爭：網站／App 登入寫入 session 後重讀密碼雜湊，已變更即撤回該 session 並 401。
  - 純數字舊帳號：手機查不到時退回帳號名稱登入；舊版註冊拒絕手機格式帳號（400）。
  - 註冊與驗證信同一交易（`CustomerRegistrationService`，網站與 App 共用），寄信資料寫入失敗整筆回滾。
  - 驗證／重設連結改為 `#token=`（片段不送伺服器、不進 Referer）。
  - 新增測試 4 項：連結過期、重設後 App access／refresh 與網站 refresh 皆失效、純數字舊帳號、寄信失敗回滾。隔離 DB 全套 275 項：新增 11 項全過，失敗僅既有 8 項。
  - **第二輪（Codex 複查）**：重設密碼在交易提交後再撤銷一次所有登入（關閉「登入重讀時重設尚未提交」的競爭）；新註冊手機若等於既有純數字帳號名稱也視為已使用；新增測試：手機與舊帳號名稱衝突、同一連結並發只能成功一次、三個公開 POST 缺 CSRF 回 403。全套 277 項，新增 13 項全過，失敗僅既有 8 項。
  - **未處理（接受風險）**：註冊分別回「Email／手機已被註冊」可被用來查詢是否為會員，這是作者要求的行為；目前沒有可靠的來源 IP（經 Cloudflare／Caddy）可做註冊節流，未加。

---

## 2026-11-08：自動更新端到端驗證（ELPSY Shop（API））

本次只增加此交接段落；不變更應用邏輯、資料庫、帳號、映像 recipe、CI 或部署契約。

- 目的：驗證 Atlas／Encore CD 恢復與主機讀取憑證換新後，正常 PR → 原完整 CI → merge → 私人 GHCR 發布 → Ubuntu 主機自然排程部署的完整鏈仍可用。
- 無可見內容變更；以主機實際部署來源 SHA 等於本次 main 作為判定。
- 主機私人部署完成後，再確認 Funnel 公開唯讀版自動跟隨新部署版本重建。
- 未完成上述實測前，不以本段文件或映像發布宣稱自動更新 PASS；結果保存於 server-management 私人交接。

---

## 2026-10-20：Shop 首次主機 CD PASS／配對自然更新驗證

- 測試標記：SHOP-CD-VERIFY-20261020-A。本次只新增交接段落，保留完整歷史，不修改業務、schema、帳號、資料、前後端 API 或發布 recipe。
- 已完成：主機 root shop-first-1792508954444032339／SHA256 02b32c967de74fcf2368fc3e48c0b67d43ca884b4db15a4654bc4d9e8828a3fd FIRST_CD_COMPLETE/PASS；原 Web6f2bc38c／API3ba73a1a 已成對部署，actual OCI／來源與兩個固定 digest 一致。
- 資料保護：fresh 加密備份/check/NAS copy、MySQL45表完整隔離還原、Redis/Seaweed bytes、真 Web/API old→new 與故障回舊全 PASS；正式 DB/Volume 不回灌、不 clean/seed。其他四站252探測0失敗，實際版本與掛載保留，正式資料未初始化。
- 本輪實測：主機匿名瀏覽器手機/桌面8項 PASS；主機 CD 工具114項離線及回歸 PASS。原來源 Hosted CI/Private 發布已成功，沒有重新執行。這些不冒充下一個來源的自然更新結果或完整商務E2E。
- 重要範圍：首次 CD 不等於 AUTO-CD；這次 Web/API 兩repo各走正常 docs PR、原完整 CI 與 Private GHCR，合併後須等兩者新main發布都就緒，才由既有 Ubuntu timer 配對更新。尚未通過的此 head/main CI、私有新digest、自然交易與actual OCI不得先標 PASS。
- 下一步：兩個 PR 原 CI 全 PASS 後再相鄰正常合併，不 force 或跳檢查；驗 main→CI→GHCR→自然 CD→新root metadata＋完成journal/資料指紋/其他四不變。完整 Shop AUTO PASS 後接續Encore。
- 保留：MySQL/Redis/Seaweed、網站Cookie/CSRF、App /ELPSY/api 別名及原資料契約，Flutter App不在本次；沒有真金流/物流/通知、Funnel、網路/SSH/UFW/Tailscale/NAS修改或新Token。完整主機證據見 server-management，不將舊來源歷史改成目前版本。


更新：2026-10-08。顧客App完成Android模擬器原生核心驗收與可安裝測試APK，準備iOS與商家簽章；仍共用本Spring/MyBatis後端與V18資料庫，不複製業務服務。現貨／整筆預購網站MVP及原生Bearer第一版已實作，付款／配送／退款／通知仍mock，尚未正式部署或商店上架。

起始本輪main：92213e2ca8332ebfe7bbe50774b4ce5bcaa2badb；App a0418a1ed31b3614808ee87f0841003a144f3d21；Vue 1e282a8a713657e684523cec4ab09d23ed4df9c5。先fetch／讀遠端HANDOFF與AGENTS／status/log/diff／ff-only。本輪只涉及ELPSY三專案。

## 已有後端與重要檔案

/api/mobile/customer JSON Bearer realm/session 與網站Cookie/CSRF、員工realm隔離；owner只CustomerPrincipal，15分鐘access／7天refresh原子輪替、DB即時啟用核對、Redis2秒timeout，native aliases共用原cart/address/現貨／預購服務。無新增migration，V1–V18不可改。重要檔案 CustomerSessionService、MobileAuthController／MobileAuthenticationFilter、SecurityConfig、MobileIdentityIntegrationTest、scripts/smoke_mobile.py、docs/MOBILE_API.md。

第一版詳細實作與回歸見[2026-10-07歷史交接](verification/customer-app-handoff-2026-10-07.md)；V18詳細見[預購履約歷史交接](verification/preorder-fulfillment-handoff-2026-10-07.md)。

## 本輪驗證與限制

Android29 模擬器使用真 NativeStore／AndroidKeyStore 與本後端，核心4階段通過（冷啟動與輪替、已提交回覆遺失的原 UUID/body 重試同一單、ACK後GET503、版本寫入只讀核對與owner隔離）。最終產品入口 debug APK 0.1.1+2 的手動 UI／生命週期8項通過。完整 UI 自動化被 System UI ANR／UiAutomator45秒逾時阻擋；Skia 背景返回黑畫面未通過，預設renderer短暫黑畫面後恢復。實體手機、硬體儲存及效能仍未驗收。

本輪後端完整 mvn package **262項：260通過、2既有fixture skip、0failure/error**，原生真HTTP **19通過**，DB **39項invariant全0**、history18，V1–V18 bytes不變；Vue production build（vue-tsc／Vite）成功。後端及Vue本輪沒有產品程式變更。前輪 Dart live1、browser11、網站HTTP153及API故障10屬歷史證據，本輪未重跑，不能寫成裝置測試結果。

安全證據：[customer-app-device-2026-10-08.json](verification/customer-app-device-2026-10-08.json)。詳[App本輪交接](https://github.com/jackteng-dev/Shop_app/blob/main/docs/HANDOFF.md)、[USB安裝與iOS／正式簽章步驟](https://github.com/jackteng-dev/Shop_app/blob/main/docs/DEVICE_ACCEPTANCE.md)。

## 下一步與保存

Android 測試APK在私人 Shop_app 草稿版本 tag v0.1.1-device-test；只連 localhost9090，需使用者電腦自己的 demo 與 USB adb reverse，不是正式部署。正式Android商家簽章條件設定及iOS own-app Keychain entitlement已準備；完整設定以拋棄式開發key驗過，不是商家正式簽章。iOS只有靜態plist／設定檢查，Linux未做Xcode建置。

下一步實體Android預設renderer／Keystore／背景／斷網／更新驗收，以及Mac/Xcode、Apple Team、HTTPS API下的iOS／Keychain驗證。正式部署、簽章／平台帳號、真provider、會員安全及營運另列待驗；整筆預購MVP已完成，訂金尾款／延期／部分退款仍選擇性擴充。

只用全新自有 elpsy-app-device-20261008 scope；封存自己1商品／關閉1批次，停止自有API／controller／模擬器，移除3容器／2 volumes／network，核對23306／27379／28333／29092／29102關閉。未改原DB、其他作品或寄真人訊息。私人fixture／SDK／日誌／截圖不進Git。三倉庫各自main提交／推送，不force，核對實際遠端與乾淨status。

交付補充：原雲端APK上傳端點401，改以手動GitHub Actions建置成功並附到私人草稿。[下載](https://github.com/jackteng-dev/Shop_app/releases/tag/untagged-2e7d99bc1f7c451ca04d)／[建置](https://github.com/jackteng-dev/Shop_app/actions/runs/37712548885)；實際交付SHA256 `4ac11c22115f0c073b91247f8fe1e42e26aef18fa1a07b0bc447f320899f06d1`，180297725 bytes，下載雜湊／開發簽章／code2／3 ABIs已核對。原生核心及手动UI證據屬原雲端APK；CI重新建置檔尚未跑裝置驗收，簽章亦不同，不能合併宣稱同檔驗證。
