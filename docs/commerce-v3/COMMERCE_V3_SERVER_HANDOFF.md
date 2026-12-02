# Commerce V3 伺服器部署交接（持續更新）

## Phase 10：人工譯文與參考匯率（V44，未 commit／push／部署）

**這個變更有 schema／權限變更，先不要 merge。** `V44__i18n_and_exchange_rates.sql` 位於受保護路徑，需作者暫停 CD → 備份 → 隔離副本試套／整合與舊版回退演練 → verify CI 通過的 PR → 受控 merge／發布／套用 → 恢復 CD。V1–V43 不改，本輪不連 DB／Redis、不套 migration。

- `SHOP_I18N_ENABLED` → `shop.i18n.enabled`，預設 false：關閉忽略 locale、不增語系欄位，SEO 不增本地化標記；sitemap 無論旗標均保留全部可索引商品並可分頁。管理譯文仍可用。
- `SHOP_FX_ENABLED` → `shop.fx.enabled`，預設 false：公開 rates=[]，管理匯率仍可用。USD／JPY 尚無值時不顯示幣別；TWD 結帳不受影響。
- V44 只新增五表、兩幣別 guard 與 426–431 權限，沒有預填譯文／匯率。按 [人工操作流程](COMMERCE_V3_I18N.md) 準備、人工審核、開旗標、核對公開與 mobile；沒有機器翻譯／外部 FX API。
- 先讓作者執行 I18nCommerceIntegrationTest／I18nDisabledIntegrationTest（SHOP_MYSQL_INTEGRATION=true）；涵蓋 SQL 稽核／重送／版本／角色／並發／語系退回／SEO／FX。未跑前不能宣稱 DB 驗收成功。
- SEO 仍五分鐘 public cache，需確認代理 query／X-Seo-Uri 的 cache key；Web 套用 meta.htmlLang 到最外層 html。所有參考外幣處替換 notice 的生效時間並顯示 TWD 結帳聲明。
- sitemap 主檔 `/api/seo/sitemap.xml`：≤45,000 URLs 回 urlset，超過回 sitemapindex；子檔 `/api/seo/sitemap-{n}.xml`（1 起算）每頁 ≤45,000 個 `<url>`，不存在頁 404。nginx／CDN 的 API location 必須涵蓋主檔和所有分頁，不可只設主檔 exact location，分頁不可回 SPA HTML；若對外另設 `/sitemap.xml` 別名，仍須讓 index 內的 `/api/seo/sitemap-{n}.xml` URL 可公開讀取。快取 key 含實際檔名，robots 允許主檔及分頁；Search Console 繼續提交主檔。靜態／政策／所有上架且有啟用 SKU 的商品都保留，商品依 id、按實際 URL 數切頁，不因缺譯文截斷。公開 GET 已在 SecurityConfig 與 JWT filter 放行。
- 匯率 effectiveAt 是真正生效時間：公開／後台 current 取 DB 現在以前的最新 effective_at（同時間按 sequence_no／id），未來歷史 `scheduled=true`，到點讀取自動生效，無新增 scheduler。新增不可早於最新 existing effective_at（含 scheduled），上限 DB 現在＋30 天；>20% 比較亦取最新列（含 scheduled）。V44 現有索引可用，本次修正不改 migration。
- 回退先關兩旗標、排空寫入；保留 V44 表、譯文與歷史，不 DROP／重設 Flyway。譯文／匯率新增安排在部署之間，納入新的資料指紋基準。

## Phase 8：3D 模型（V43，未 commit／未部署）

**新增 V43 schema／權限位於受保護路徑，先不要 merge。** 作者須暫停 CD → 備份 → 隔離副本試套／整合測試／舊版回退演練 → 正常 PR 與 verify CI → 受控 merge／發布／套用 → 恢復 CD。V1–V42 不改；本輪沒有連 DB／Redis、跑 Docker、套 migration 或部署。

| 設定 | 預設／作用 |
|---|---|
| `shop.models.enabled`／`SHOP_MODELS_ENABLED` | false；公開 model 投影為 null、下載 404 |
| `shop.models.write-enabled`／`SHOP_MODELS_WRITE_ENABLED` | false；上傳／PATCH／啟用／退役／刪除 404，cleanup worker 停止；列表仍可授權讀取 |
| `shop.models.max-bytes`／`SHOP_MODELS_MAX_BYTES` | 15728640（15 MiB）；GLB 驗證與有界讀取上限 |
| `shop.models.cleanup-delay-ms` | 60000；首次延遲與每輪間隔，每輪最多 25 筆 |

沿用 `shop.images.enabled=true` 與既有私有 S3／SeaweedFS endpoint、bucket、憑證才能實際 PUT／GET／DELETE；只開 models 不會初始化儲存。不要輸出或提交金鑰。GLB key 為 `models/{uuid}.glb`，bucket 不可公開。Multipart 只將最低 file／request size 提升至 15／16 MiB，保留較大既有設定與其他行為，memory threshold ≥ request size；其他圖片仍在服務檢查 5 MiB。若提高 models.max-bytes，需一併配置足夠的 multipart file／request size、記憶體與 proxy body 限制。

先保持兩開關 false；隔離驗證 schema／六項授權／十版本上限、權利與比例核對、單一 ACTIVE、稽核回滾與 orphan cleanup 後才安排寫入。回退前關閉兩開關並等執行中交易結束；保留新表／稽核／queue／私有物件，舊程式不會清模型 queue，新版恢復後再續作，不 DROP 或重設 migration history。模型寫入／cleanup 必須在部署之間安排，納入資料指紋基準。

代理須保留 GLB Content-Type、inline、nosniff、ETag、Range／If-Range、206／304／416；成功下載 public max-age=86400，退役後新請求 404，既有快取可能留一天。模型下載不可被代理改成 SPA HTML。真實模型、browser WebGL、Android Scene Viewer／iOS Quick Look（含所需格式與系統支援）未驗證；沒有 USDZ 轉換／追蹤功能。操作見 [3D workflow](COMMERCE_V3_3D_WORKFLOW.md)。

## Phase 7：本機 AI（V42，未部署／未 commit）

**這個 PR 有 schema／權限變更，先不要 merge。** `V42__local_ai.sql` 為受保護路徑，作者需依 AGENTS 受控切換；V1–V41 不改。沒有執行 Docker、DB、Redis 或 migration。整合案例只編譯，不能據此啟用正式服務。

設定／安裝／模型 RAM 與 VRAM 估算／索引操作完整見 [COMMERCE_V3_AI_DEPLOYMENT.md](COMMERCE_V3_AI_DEPLOYMENT.md)。私有 env：`SHOP_AI_ENABLED=false`、`SHOP_AI_SUPPORT_ENABLED=false`、`SHOP_AI_IMAGE_SEARCH_ENABLED=false`、`SHOP_AI_INDEX_WORKER_ENABLED=false`；`SHOP_AI_BASE_URL` 預設 loopback 11434，`SHOP_AI_EMBED_MODEL`／`SHOP_AI_CHAT_MODEL` 空白，`SHOP_AI_CHAT_TIMEOUT=25s`、`SHOP_AI_SEMANTIC_MIN_SCORE=0.35`、`SHOP_AI_INDEX_DELAY_MS=60000`。Ollama 程序另設 `OLLAMA_NO_CLOUD=1`，本機權重且不使用雲端 tag。正式機指定 chat＝qwen3 8b（Q4）、embedding＝bge-m3（Q8），API 一律送 `think:false`；Ollama 另設 `OLLAMA_KEEP_ALIVE=-1` 並先暖機，步驟見 DEPLOYMENT §8。

worker 預設不讀寫；啟用後每輪最多 64 商品／64 政策片、embed 批 16 件，圖片子工作最多 64 張。商品 SHA 鎖內核對、政策只已發布版；圖片無模型需求，仍需 worker＋image-search 旗標。完成單次索引後可關 worker 並重啟。索引更新會改 DB 指紋，須作者在部署之間安排。

`GET /api/admin/ai/status` 只回模型名、各開關、斷路器／覆蓋數、loopback 布林。權限 416–419，role 2 只 status／draft-read。營運問答仍須直接報表端點權限。公開語意與圖片路徑在 `/catalog` 與 `/mobile/catalog`，客服在 `/support/ai/ask` 與 `/mobile/support/ai/ask`；所有這些公開 POST **含 mobile 仍需 CSRF**。已登入客服可取 Cookie／mobile Bearer 主體以加算 customer 限流。沒有新增 CSRF 豁免。

不記錄 request body、模型 I/O、圖片或 SQL 綁定值。Redis AI key TTL 60 秒；沒有雲端 AI sender、SQL 生成或商品自動寫入。P7 Web／App／真模型品質與硬體驗收待辦見 `CLOUD_LOCAL_FOLLOWUP.md`。

## Phase 6：通知中心與 OIDC（V41，未部署）

**有 schema／權限變更，不能一般 CD 自動套用。** `V41__notification_center_and_oidc.sql` 位於受保護 `src/main/resources`；作者須暫停 CD → 備份 → 隔離副本試套 V41／整合驗證／舊版回退演練 → verify CI 通過的 PR 受控 merge／發布／套正式 → 恢復 CD。V1–V40 不改。此次依要求未 commit／push／PR、未啟動 Docker、未碰任何 DB／Redis。

| 設定（私有 env） | 預設／用途 |
|---|---|
| `SHOP_PUSH_WORKER_ENABLED` → `shop.push.worker-enabled` | false；只使用 MockPushProvider，true 仍是模擬送達，無外部網路 |
| `SHOP_PUSH_DEVICE_KEY` | 未設定；至少 32 字元高熵私有 secret，domain-separated SHA256 衍生 AES-256-GCM key；未設註冊 404。需離線保存，不能直接換 key，換前必須規劃重新加密／重新註冊與隔離回復測試 |
| `SHOP_PUSH_WEB_ENABLED` → `shop.push.web.enabled` | false；且須同時有裝置 key／VAPID 公私鑰，config 才回 enabled:true＋publicKey；此旗標只開訂閱設定，沒有真實 sender |
| `SHOP_PUSH_WEB_PUBLIC_KEY`／`SHOP_PUSH_WEB_PRIVATE_KEY`／`SHOP_PUSH_WEB_SUBJECT` | VAPID 設定鍵，subject 是未來聯絡 URI；私鑰留私有 env；只有 public key 可回前端 |
| `SHOP_PUSH_FCM_ENABLED`／`SHOP_PUSH_FCM_PROJECT_ID`／`SHOP_PUSH_FCM_SERVICE_ACCOUNT_PATH` | 預留 FCM adapter 設定鍵（enabled 預設 false）；服務帳號檔唯讀私有掛載，不入 Git；目前設定不會啟用 HTTP sender |
| `SHOP_OIDC_ENABLED` → `shop.oidc.enabled` | false；providers 回空，其餘 OIDC／reauth／identity API 404 |
| `SHOP_OIDC_{GOOGLE,LINE,APPLE}_ISSUER` | 固定 issuer；只允 HTTPS，discovery issuer 必須逐字一致 |
| `SHOP_OIDC_{GOOGLE,LINE,APPLE}_CLIENT_ID` | 伺服器 private config |
| `SHOP_OIDC_{GOOGLE,LINE}_CLIENT_SECRET` | Google secret／LINE channel secret；LINE HS256 驗證亦使用此值 |
| `SHOP_OIDC_APPLE_PRIVATE_KEY`／`SHOP_OIDC_APPLE_TEAM_ID`／`SHOP_OIDC_APPLE_KEY_ID` | PKCS8 P-256 PEM，可用字面 `\n`；以 ES256 動態產生 5 分鐘 Apple client_secret；不能進 repo 或日誌 |
| `SHOP_OIDC_{GOOGLE,LINE,APPLE}_REDIRECT_URI` | 各 provider 事先註冊的 exact web callback URI；不由 request 決定 |
| `SHOP_OIDC_{GOOGLE,LINE,APPLE}_MOBILE_REDIRECT_URI` | 各 provider／App 白名單的 exact custom scheme／Universal Link；未設就不列於 mobile providers |

`shop.push.fixed-delay-ms` 預設 30000，MOCK 每輪最多 20 筆。`SHOP_OIDC_ALLOW_LOOPBACK_HTTP` 預設 false，**只供測試本機 issuer，正式不得設 true**。無任何正式 provider credentials 已申請／已驗證的聲明。provider 列表只依必填設定完整性顯示，不在 GET 時發 discovery 請求；錯誤金鑰會在交換／驗證時拒絕，不降級。

前端 API 補充（省略 `/api`，顧客除 web GET callback 外均有 `/mobile/customer` 別名）：

- `GET /customer/notifications/unread-count` → `{unread}`；`POST /customer/notifications/read-all {requestId,before}` → 原 `{updated,unread}` 重播。
- `GET/PUT /customer/notification-preferences`：PUT `{expectedVersion,channels:[{category,channel,enabled}]}`，或完整舊三 Boolean body；不可混用。五類×三管道，交易 INBOX 不可關，PROMOTION 預設全關。
- `GET/POST /customer/push-devices`、`DELETE /customer/push-devices/{id}`；POST `{requestId,kind,endpoint|token,p256dh?,auth?,label}`，WEB_PUSH 需三個訂閱欄位，FCM 只收 token；回 `endpoint` 遮罩，無任何機密。`GET /customer/push/config` 只回 enabled／公鑰。
- `GET /customer/auth/oidc/providers` → provider 名稱陣列。POST `.../{provider}/start {intent,returnTo?,deviceId?,rememberMe?,codeChallenge?}` → `{authorizationUrl,state}`。web GET callback 回 JSON `{status,returnTo,email?,session?,message?}`；LOGIN 成功發原 Cookie，未綁定回 UNLINKED，不能自動註冊。前端需明確處理 callback JSON 再導向經驗證的 returnTo，並維持 no-store／no-referrer。
- App 自產 verifier（43–128 字元）／S256 challenge，start 只送 codeChallenge。provider 導回 App 後，POST `/mobile/customer/auth/oidc/{provider}/callback {code,state,codeVerifier}`；成功的 `session` 為原 `{accessToken,refreshToken,expiresIn,customer}`，原 refresh／logout 照舊。不能把 Bearer 寫 Cookie 或 URL。
- LINK 前 POST `/customer/auth/reauth {password}`，marker 有效 600 秒、每顧客 10 分鐘最多 10 次；與目前 session／密碼綁定，refresh 後須重驗。GET `/customer/identities`、DELETE `/customer/identities/{provider}`；解除亦需 reauth。Cookie 寫入仍 CSRF，無新增豁免；App Bearer 只走原 mobile 安全鏈。
- 員工 GET `/admin/push-deliveries?page&pageSize`（≤50）、GET `/admin/customers/{id}/identities`；live actor/grant 核對，無 subject／Email。權限 414／415，role 1／2 唯讀。

部署前待辦見 `CLOUD_LOCAL_FOLLOWUP.md` 與 `COMMERCE_V3_FREE_SERVICES.md`。反向代理應避免記錄 callback query（code/state）與 POST body，保留 no-store／no-referrer；勿把包含 credentials 的 HTTP／SQL debug 開在正式環境。新的 OIDC 應用程式失敗日誌只有固定流程階段／例外類別，audit 無 token。真 Web Push／FCM 需另作 provider adapter、lease/fencing／reconcile 與隔離裝置驗收，現有 worker 不能宣稱真實送達。

**狀態**：尚未部署。這份文件隨每個階段增補，最終版會附完整的 Server Claude 提示詞。

## 待部署項目

| 順序 | Repo／分支 | 內容 | 受保護路徑 | 部署前需要 |
|---|---|---|---|---|
| 1 | figura-api `feat/v3-promotions` | V35 促銷優惠券、權限 286–294 | `src/main/resources`（V35） | 受控切換：暫停 CD → 備份 → 隔離副本試套 V35 → merge／發布 → 套用正式 → 恢復 CD |
| 1 | figura-web `feat/v3-promotions` | 結帳優惠、優惠券中心、後台行銷活動 | 若 `package-lock.json` 未變動就不涉及 | 與 API 成對部署 |
| — | figura-app `feat/v3-promotions` | App 優惠券 | 無 | 合併到 main 後會自動建置 sandbox APK |

## 開關與環境變數

- `SHOP_IMPORTS_ENABLED`（`shop.imports.enabled`）：預設 false。上傳／確認／取消一律 404「匯入功能尚未啟用」，Worker 亦不寫入。匯入工作讀取、錯誤／範本下載、匯出與報表不受此開關影響。
- `SHOP_IMPORTS_WORKER_ENABLED`（`shop.imports.worker-enabled`）：預設 false。true 才建立 `ImportJob` 排程，每 5 秒取一個工作、最多執行 100 列；另需 imports.enabled=true。供應品項匯入還需 `SHOP_STOCK_ENABLED=true`；各業務開關、權限與狀態規則照舊。
  - V39 必須受控切換：暫停 CD → 備份 → 隔離副本試套／10 項新增整合測試 → merge／發布 → 套正式 → 恢復 CD。本輪 V39 未套用，沒有部署／資料庫驗收證據。
  - 初次部署兩個 imports 開關維持 false。確認 schema、權限及唯讀功能後再按需要啟用；不接受真實付款或繞過業務服務。
  - 停止排程不會取消工作；已認領的一批可繼續執行。取消工作只跳過未執行列，已完成列不回滾。中斷重啟後等 5 分鐘租期，以相同決定性業務 UUID 接續。
  - 回退前關閉兩個開關並等待執行中交易結束；匯入產生的業務資料不會自動回滾，仍須遵守 P1／P3 等原有回退基準。不要刪除工作／業務稽核。
  - XLSX 使用免費 Apache POI 5.4.1；無外部服務與檔案儲存設定。CSV 下載含 BOM／公式防護；訂單與報表不含收件個資，ECPay 一律列測試。

- `SHOP_CHECKOUT_LEGACY_DIRECT_ENABLED`（`shop.checkout.legacy-direct.enabled`）：預設 true。
  - 新版 Web 的「立即購買」與「直接預購」改走統一結帳 `POST /api/customer/checkout` 的 `direct`，與購物車結帳同一套運費、優惠、點數與購物金計算，且不動購物車。
  - 舊端點 `POST /api/customer/orders/direct` 與 `POST /api/customer/preorders` 仍是原價、免運、不套優惠；Web 新版上線一段時間後設為 false，只允許重送既有 requestId，新下單回 410。
- `SHOP_PROMOTIONS_ENABLED`：預設 false。
  - 第 1 步部署時維持 false。
  - 確認穩定後才設為 true（理由見 `COMMERCE_V3_DATABASE.md`「回退風險與部署順序」）。
  - 沙盒可以直接設為 true。

- `SHOP_STOCK_ENABLED`（`shop.stock.enabled`）：預設 false，P3 多倉／採購／盤點寫入的總開關。
  - 第 1 步部署時維持 false；確認穩定後才設 true（理由見 `COMMERCE_V3_DATABASE.md` V38 節）。
  - 開過 true 之後，只能回退到含 P3 hooks 的版本。
- `SHOP_INVENTORY_DEFAULT_WAREHOUSE`：出貨倉代碼，預設 `MAIN`。

## 回退

- **開關為 false 期間**：可以回退到 main。
- **開過 true 之後**：
  - 只回退到 V3 第 1 步的版本，因為它會正確處理折扣。
  - 若一定要回到 main，必須先把活動全部 ENDED，並讓含折扣的待付款訂單逾期。
  - 已付款的含折扣訂單在 main 上無法退款（金額比對會不符），所以不建議回到 main。

## Phase 5：行事曆、評價、推薦（V40，未部署）

- `SHOP_REVIEWS_ENABLED`（`shop.reviews.enabled`）：程式預設 false；false 時顧客評價寫入 404、公開列表空、摘要為零、圖片 404。審核／回覆／檢舉寫入同樣關閉。行事曆、規則推薦與瀏覽偏好不受此開關影響。
- `SHOP_RECOMMENDATIONS_JOB_ENABLED`（`shop.recommendations.job-enabled`）：預設 false。true 後每日台北 03:15 計算 180 天 PAID 共購；可用 `shop.recommendations.cron` 覆寫時間。每商品一個短交易，退款後下次重算移除不再達門檻的 affinity；未計算時不回 BOUGHT_TOGETHER。
- 評價圖片使用既有 `shop.images.enabled`、私有 S3／SeaweedFS bucket、cleanup worker 與設定；不新增公開 bucket 或分享 token。只開 reviews 不會自動開啟圖片基礎設施，未設定儲存時上傳 503。沿用原私有憑證，勿打印或提交。
- `V40__calendar_reviews_recommendations.sql` 新增九張表與權限 407–413（V39 最大 406），role 1 全部、role 2 四項唯讀；**有 schema 變更，需受控切換後才 merge**：暫停 CD → 備份 → 隔離副本試套／整合測試／舊版回退演練 → 正常 PR、verify CI → 受控 merge／發布／套正式 → 恢復 CD。V1–V39 不改 checksum；不得讓一般 CD 自動套 V40。
- 先維持兩個新 flag=false，驗證 schema／權限／唯讀行事曆後再按需求啟用。關閉 job 不撤回正在執行的短交易；不刪 command／audit／檢舉歷史。V40 不改舊表、不改交易金額與庫存。
- 私人 ICS 必須保留 `private, no-store`，反向代理不可覆寫或快取；沒有長效訂閱 URL。只有月份的發售事件為無日期 VEVENT＋月份 extension，部分客戶端可能略過，不能假造日期來補齊。
- 正式資料不建立 is_demo 評價；P14 日後示範評價才設 is_demo=true 並顯示虛構標記，AI 概念商品拒絕評價。同角色推薦本階段不做；P11 再檢視個人化預設開啟的同意政策。
- 本輪僅離線 compile／指定單元測試；ReviewCommerceIntegrationTest 12 項＋ReviewDisabledIntegrationTest 1 項已編譯、未跑。執行前明確設定隔離 DB／Redis；圖片另需 SHOP_IMAGES_INTEGRATION=true 與名稱含 test／integration 的隔離 bucket。未啟動 Docker、未連任何 DB、未套 V40、未 commit／push／PR。


## Phase 11 Part A：顧客帳號安全（V45，未部署）

- `V45__customer_account_security.sql`：新增五張表，並放寬 `customer_notification_channel`／`notification_outbox` 的 CHECK 與新增 `security_event_id` 欄位。**有 schema 變更，需受控切換後才 merge**（暫停 CD → 備份 → 隔離副本試套與整合測試 → 回退演練 → PR／verify CI → 受控 merge → 恢復 CD）。V1–V44 不改 checksum。
- 開關：
  - `shop.customer-mfa.enabled`（預設 false）：另需 `MFA_ENCRYPTION_KEY`（與員工 MFA 共用同一個私有值，顧客使用不同衍生金鑰與 AAD）。未設定金鑰時顧客 MFA 顯示不可用；**已啟用 MFA 的顧客若之後拿掉金鑰，登入會失敗關閉（fail closed）**，不可隨意移除。
  - `shop.security.login-lockout.enabled`（預設 **true**）：以識別值鎖定，Redis key `shop:customer:login:*`。
  - `shop.security.login-ip-limit.enabled`（預設 false）：**目前在反向代理後 `getRemoteAddr()` 是代理位址，開啟會讓所有人共用一個計數**；需先設定 Tomcat `RemoteIpValve`／`server.forward-headers-strategy` 並只信任自家代理，確認取得真實 IP 後才能開。
  - `shop.security.login-alerts.enabled`（預設 false）：新裝置登入通知（P6 通知中心 SECURITY 類別）。
- 回退：V45 只新增與放寬約束；回退到舊版程式時新表閒置即可。若已有 SECURITY 通知列，舊版程式讀到未知 event_kind 會歸入 ORDER 類顯示（CATEGORY_SQL 舊版預設），內容只含時間／裝置摘要，不影響交易。

## Phase 11 Part B：個資與風險（V46，未部署）

- `V46__privacy_and_risk.sql`：只新增九張表與權限 432–439。**需受控切換後才 merge**（步驟同 V45）。
- 開關（皆預設 false）：
  - `shop.privacy.enabled`：個資匯出、刪除申請、行銷同意；開啟後 PROMOTION 類 Email／推播必須有行銷同意。**開啟前請先確認行銷訊息的同意取得流程**，否則所有既有顧客都會停止收到促銷 Email／推播（預設不同意）。
  - `shop.privacy.retention-worker-enabled`：法定保留到期後匿名化訂單收件人；`shop.privacy.retention-years` 預設 5（依會計／稅務法規由作者確認）。
  - `shop.risk.enabled`：限購與風險規則。關閉時不評估；但已建立的 OPEN 風險事件仍會擋付款，直到員工處理。
- 刪除執行不可復原。正式執行前請確認保留年限與對外的隱私權政策文字一致。
- 掃描：`python3 scripts/security/scan-secrets.py <repo>`、`scripts/security/dependency-report.sh`（唯讀，不改 lock 檔）。

## Phase 12：效能與監控（無 migration）

- `pom.xml` 新增 `spring-boot-starter-actuator`、`micrometer-registry-prometheus`（Spring Boot 管理版本；CI／映像建置需能下載）。
- 管理埠預設 `127.0.0.1:9091`，只公開 `health`／`prometheus`。**不要對外 publish 管理埠**。若要讓同一 Docker 內網的 Prometheus 抓取：`MANAGEMENT_SERVER_ADDRESS=0.0.0.0`，且 compose 不加 `ports:`。
- 容器健康檢查可改用 `http://127.0.0.1:9091/actuator/health`（需在容器內執行）。
- 列表批次查詢使用 MySQL 8 視窗函式（`ROW_NUMBER()`），正式資料庫需為 MySQL 8.0 以上（目前即是）。

## Phase 14：Seeder v3（無 migration）

- 沙盒 reset 流程不變（`--sandbox.seed.dir=/seed`），摘要 JSON 多一個 `v3` 欄位；**既有 v2 驗收比對（95／95／64／8、圖片）不需修改**，若 reset 腳本嚴格比對整份 JSON，請改為只比對 v2 欄位，`v3` 另行記錄。
- 想在沙盒展示優惠碼與點數，沙盒 env 需 `SHOP_PROMOTIONS_ENABLED=true`、`SHOP_LOYALTY_ENABLED=true`；未開啟時 v3 會在 `skipped` 說明並略過。
