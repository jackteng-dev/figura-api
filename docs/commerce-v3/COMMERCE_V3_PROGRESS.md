# Commerce V3 進度

規則：標記完成的項目都要附證據，包括測試名稱、CI run 或截圖。沒有證據就不寫「完成」。

## 分支與 PR

分支依序堆疊：`feat/v3-promotions`（P1）→ `feat/v3-loyalty`（P2）→ `feat/v3-finance`（P9）→ `feat/v3-inventory`（P3）→ `feat/v3-imports`（P4）。每個 PR 的 base 是前一個分支，全部是 draft，不 merge。

| Repo | P1 | P2 | P9 | P3 | P4 |
|---|---|---|---|---|---|
| figura-api（基準 main `f74480d`） | #21 | #22 | #23 | #24 | #25 |

P5：API 分支 `feat/v3-reviews`（疊在 P4 上）。
| figura-web（基準 main `9dfd1bf`） | #27 | #28 | #29 | #30 | #31 |
| figura-app（基準 main `8029a7d`） | #13 | #14 | #15 | 不適用 | 不適用 |

API 的 V35–V39 都是受保護路徑（schema／權限資料），需作者在伺服器安排受控切換後才能 merge。

## 階段狀態

| 階段 | API | Web | App | 後台 | 備註 |
|---|---|---|---|---|---|
| P1 促銷優惠券 | ✅ V35、引擎、結帳／付款／取消／退款整合 | ✅（尚未瀏覽器實測） | ✅（尚未真機測試） | ✅（Web） | 直接購買與直接預購尚未支援優惠（見待辦） |
| P2 會員等級／點數／購物金 | ✅ V36、ledger、等級、生日、推薦、結帳折抵、排程（`LoyaltyIntegrationTest` 4 項；Codex 審查 1 個 P1、8 個 P2 已修正） | ✅ PR #28（尚未瀏覽器實測） | ✅ PR #14（尚未真機測試） | ✅（Web） | 到期提醒通知併入 P6 |
| P3 供應商／採購／多倉 | ✅ V38、多倉 ledger、採購、盤點、報表（單元 15、整合 15 通過；Codex 審查 2 P1／3 P2 已修正）PR #24 | ✅ PR #30（Codex 審查 3 P2 已修正；尚未瀏覽器實測） | 不適用（純員工後台） | ✅（Web） | 需受控切換；`shop.stock.enabled` 預設關閉 |
| P4 匯入匯出與報表 | ✅ V39、四類匯入、四類匯出、六種報表（單元 21、整合 12 通過；Codex 審查 1 P1／3 P2 已修正） | 進行中 | 不適用（純員工後台） | 進行中 | `feat/v3-imports`；需受控切換；匯入開關預設關閉 |
| P5 行事曆／評價／推薦 | ✅ V40、行事曆＋ICS、評價（審核／回覆／投票／檢舉／圖片）、規則推薦、瀏覽紀錄（單元 13、整合 14 通過；Codex 審查 4 個 P2 已修正） | 進行中 | 進行中 | 進行中 | `feat/v3-reviews`；需受控切換；`shop.reviews.enabled` 預設關閉 |
| P6 通知中心／第三方登入 | ✅ V41，[PR #27](https://github.com/jackteng-dev/figura-api/pull/27) | ✅ [PR #33](https://github.com/jackteng-dev/figura-web/pull/33)；尚未瀏覽器驗收 | ✅ [PR #17](https://github.com/jackteng-dev/figura-app/pull/17)；尚未真機驗收 | ✅ Web／API 唯讀查詢 | 三個 PR 均 open（2026-12-01 透過 GitHub 核對）；需受控切換，真 OIDC／推播未驗收；真 sender 未實作 |
| P7 AI | ✅ V42，API [#28](https://github.com/jackteng-dev/figura-api/pull/28) | ✅ [#34](https://github.com/jackteng-dev/figura-web/pull/34)，未瀏覽器驗收 | ✅ [#18](https://github.com/jackteng-dev/figura-app/pull/18)，未裝置驗收 | ✅ API／Web | 實作完成；真模型／瀏覽器／裝置未驗證，V42 仍需受控切換；下方 P7 為初次實作證據 |
| P8 3D／AR | ✅ V43，draft [PR #29](https://github.com/jackteng-dev/figura-api/pull/29) | ✅ draft [PR #35](https://github.com/jackteng-dev/figura-web/pull/35) | ✅ draft [PR #19](https://github.com/jackteng-dev/figura-app/pull/19) | ✅ API／Web | API／Web／App PR 實作完成（2026-12-01 核對連結；draft 狀態依作者）；未合併／未部署；V43 受控切換，真 GLB／瀏覽器／裝置 AR 未驗收；下方 P8 為初次實作證據 |
| P9 對帳／發票／物流 | ✅ V37、對帳、Mock 發票、出貨批次（14 項單元測試、11 項整合測試通過；Codex 審查 2 個 P2 已修正）PR #23 | ✅ PR #29（尚未瀏覽器實測） | ✅ PR #15（尚未真機測試） | ✅（Web） | 需受控切換；開關預設關閉 |
| P10 多語系多幣別 | ✅ V44，draft [API #30](https://github.com/jackteng-dev/figura-api/pull/30) | ✅ draft [Web #36](https://github.com/jackteng-dev/figura-web/pull/36) | ✅ draft [App #20](https://github.com/jackteng-dev/figura-app/pull/20) | ✅ API／Web | 三個 PR 於 2026-12-02 GitHub 核對 open／draft；實作完成、未合併／未部署，Web／真機未驗收；V44 須受控切換 |
| P11 安全與風險 | ✅ V45／V46，draft [API #31](https://github.com/jackteng-dev/figura-api/pull/31)（Codex 審查 1 P1／10 P2／1 P3 已修正） | ✅ draft [Web #37](https://github.com/jackteng-dev/figura-web/pull/37) | ✅ draft [App #21](https://github.com/jackteng-dev/figura-app/pull/21) | ✅ API／Web／App | V45／V46 須受控切換；旗標除登入鎖定外皆預設 false；未以真實 authenticator／瀏覽器／真機驗證 |
| P12 效能監控測試 | ✅ 列表批次載入（p50 148→15ms、吞吐 484→1161 req/s）、Actuator／Prometheus（loopback 管理埠）、負載測試腳本 | ✅ 入口 bundle gzip −31% | ✅ 列表圖片依顯示尺寸解碼 | ✅ | 見 COMMERCE_V3_PERFORMANCE.md、COMMERCE_V3_TEST_REPORT.md；無新 migration；pom.xml 新增 actuator／prometheus |
| P13 體驗升級 | 不適用（無 API 變更） | ✅ 後台選單依任務分組、會員頁分區，draft [Web #39](https://github.com/jackteng-dev/figura-web/pull/39) | ✅ 會員頁分組（含螢幕閱讀器標題），draft [App #23](https://github.com/jackteng-dev/figura-app/pull/23) | ✅ Web／App | 會員頁已在本機瀏覽器（隔離 DB）桌機與手機寬度實看；後台選單未實測（員工需 MFA） |
| P14 沙盒展示資料 | ✅ Seeder v3：示範優惠碼、示範點數、示範匯率；v2 驗收數字不變，v3 另列基準 | 不適用 | 不適用 | ✅ | 見 SANDBOX.md「Seeder v3」；無 migration |
| P15 部署交付 | ✅ 部署與回退方案、Server Claude 提示詞、架構總覽、最終報告（文件） | 不適用 | 不適用 | — | 見 COMMERCE_V3_DEPLOYMENT.md、SERVER_CLAUDE_PROMPT.md、COMMERCE_V3_FINAL_REPORT.md；**未合併、未部署** |

## P8 證據（2026-12-01，只離線驗證）

- 保留中斷工作的 §9 與核心草稿，於 `feat/v3-3d`／HEAD `ac14704` 接續；遠端 main `f74480d` 與本地 origin/main 一致，GitHub 讀取遠端 HANDOFF；fetch 因 `.git/FETCH_HEAD` 寫入權限被拒，未改 refs。未 commit／push／PR／merge。
- V43 三表與 420–425 六個精確 path／verb grant，role 1 全部、role 2 只有 read、無新選單。actor/grant → master guard → product → sorted models；全域 UUID 指紋與版本、十個未刪版本、權利確認／AR 比例、單一 ACTIVE／舊版退役、audit 同交易、墓碑與獨立 durable cleanup reservation。
- 純 Java GLB 驗 header／chunk／嚴格 UTF-8 JSON／重複 key／內嵌 PNG/JPEG 表頭／擴充白名單／全部 bufferView／accessor（含 sparse／matrix padding）範圍／複雜度，無新依賴；保留 V11 圖片 5 MiB 檢查，multipart 最低 15／16 MiB 且全部記憶體。
- 公開 Catalog／mobile 同安全 nullable model 投影，只有 enabled＋PUBLISHED＋ACTIVE；固定 notice、GLB MIME、inline／nosniff、SHA ETag／If-None-Match、Range／If-Range／416、一天 cache；關閉或退役 404。
- JDK 21；預設離線 parent cache 缺失，改用既有 `work/p4-maven-repository`。離線 compile 通過；最終 **60 項通過，0 failure/error**：`GlbValidatorTest` 13、`ModelContractTest` 4、`ProductModelServiceTest` 6、`ModelHttpTest` 5（新增共 28）；回歸 `ImageDecoderTest` 4、`JwtAuthenticationFilterTest` 7、`AiAlgorithmsTest` 8、`AiContractTest` 3、`AiPublicServiceTest` 4、`AiSecurityChainTest` 3、`ReviewContractTest` 3。另 14 個 opt-in 整合案例明確略過，沒有連 DB／Redis。
- 命令：`mvn -q -o -Dmaven.repo.local=work/p4-maven-repository test -Dtest=GlbValidatorTest,ModelContractTest,ProductModelServiceTest,ModelHttpTest,ImageDecoderTest,JwtAuthenticationFilterTest,AiAlgorithmsTest,AiContractTest,AiPublicServiceTest,AiSecurityChainTest,ReviewContractTest,ModelCommerceIntegrationTest,ModelDisabledIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false`（PowerShell 各 `-D...` 整組引號；子程序 SHOP_MYSQL_INTEGRATION=false）。全部測試來源含 opt-in 整合皆編譯。
- 較早曾因共享 target 的 class 缺失使 JUnit discovery 失敗，已使用忽略的 `work/p8-verification.pom.xml`／獨立 `work/p8-final-target` 驗證八類 45 項通過；最終亦以正式原 POM／target 完成上述 60 項。合併 UTF-8 測試時的重複變數編譯錯誤已修正並重測。正式 pom.xml 未改；完整命令與變更清單見 HANDOFF。
- `ModelCommerceIntegrationTest` 13＋`ModelDisabledIntegrationTest` 1 已加入，**未執行**；需 `SHOP_MYSQL_INTEGRATION=true` 與全新隔離 MySQL／Redis，S3 僅記憶體 mock。涵蓋 UUID 重送／409／版本、權利與授權／比例、十版本、並發上傳／啟用、投影／下載、audit／PUT 失敗回滾、墓碑／cleanup／重試與有效引用保護、staff 唯讀與 live grant、gates off。worker 測試只處理本案例 keys，不刪共用稽核。
- 文件：新增 `COMMERCE_V3_3D_WORKFLOW.md`，更新 DATABASE／SERVER_HANDOFF／HANDOFF／CLOUD_LOCAL_FOLLOWUP；P7 row 依作者指定 PR 更新為實作完成，仍保留真模型／瀏覽器／裝置未驗收界線。沒有執行 package／Docker／DB／Redis／migration／真 GLB／AR。

## P7 證據（初次實作歷史，2026-12-01；PR／UI 最新狀態見上表）

- 延續 `feat/v3-ai` 的未提交 §8 合約與六個 AI 基礎類別，保留原修改。遠端 main commit `f74480d`、tree `ca380b43eb39e16fc997d01d9582fa8f86637da6` 透過 GitHub 核對與本地一致；`.git` 寫入禁止使 fetch 失敗，沒有改 refs。HEAD `272d519` 即 P6 API PR #27 的 head。
- V42 五張表與 416–419 權限；語意回原公開商品投影與三種 keyword fallback；≤20,000 向量 cache；index 每輪商品／政策各 ≤64、embed 批 ≤16、交易外 HTTP、商品 SHA 條件寫入／模型 tag 重建、只讀目前發布政策、圖片 dHash＋histogram。不寫商品、問題原文或上傳圖。
- 公開 Cookie／mobile 端點與精確 verbs，公開 POST 含 mobile 仍有 CSRF；Redis IP／customer 限流；草稿 UUID／actor／input SHA 重播與並發唯一鍵；營運工具白名單／參數驗證、對應 report live 權限、最多 50 列摘要、audit 與固定工具重播。模型輸出固定 JSON schema、1 MiB cap、2s connect／5s embed／25s chat、三次失敗開路 60 秒。
- JDK 21；預設離線 cache 缺 Spring parent，改用已存在 `work/p4-maven-repository`，沒有下載依賴。離線 compile 通過。測試命令：`mvn -q -o -Dmaven.repo.local=work/p4-maven-repository test -Dtest=AiAlgorithmsTest,OllamaAiProviderTest,AiContractTest,AiPublicServiceTest,AiSecurityChainTest,ImageDecoderTest,JwtAuthenticationFilterTest,ReviewContractTest,NotificationOidcContractTest -Dsurefire.failIfNoSpecifiedTests=false`（PowerShell 的各 `-D...` 需整組引號）。最終結果記在 HANDOFF。
- 最終指定九類共 **42 項全部通過，0 failure/error/skip**（新增 AI 24，既有圖片／安全／合約 18）。新單元／合約包括向量 LE／cosine／無效值、生成圖／PNG bytes 的 dHash／histogram、600 字 Unicode 切段、注入片段 id／錯誤 JSON／重複 key／長度與額外欄位、工具白名單／日期／threshold、斷路器／預設關閉、退回及 no-retrieval no-chat、真 HttpServer 的 embed／chat format／整體 timeout／1 MiB cap。安全鏈測試使用真 filters／controller、mock services，完全無 DB／Redis，覆蓋公開 CSRF、Cookie／Bearer customer 限流主體與後台權限。
- `AiCommerceIntegrationTest`／`AiDisabledIntegrationTest` 皆有 `SHOP_MYSQL_INTEGRATION=true` opt-in；已編譯、**本輪未執行**。假 Ollama 只綁 127.0.0.1 隨機埠、雜湊生成向量、scripted chat／invalid JSON／timeout，prompt 捕獲只留測試記憶體。案例涵蓋 published-only、條件 upsert、RAG 版本／草稿排除、拒答、草稿冪等與並發／409、不改商品、圖片排序與主圖／下架排除、營運 whitelist／403／replay／50列、Redis 429、權限與預設關閉。AfterEach 清本測試 AI keys／衍生 fixture，保留業務稽核。
- 未執行 `mvn package`／整合測試／Docker／DB／Redis／真模型；未 commit／push／PR。V42 位於受保護路徑，V1–V41 不改；作者須先做受控切換。部署與硬體估算見 `COMMERCE_V3_AI_DEPLOYMENT.md`，品質／硬體／Web／App 驗收仍在 `CLOUD_LOCAL_FOLLOWUP.md`。

## P6 證據（初次實作紀錄；2026-12-01 已開 PR）

- 最新狀態：API [#27](https://github.com/jackteng-dev/figura-api/pull/27)、Web [#33](https://github.com/jackteng-dev/figura-web/pull/33)、App [#17](https://github.com/jackteng-dev/figura-app/pull/17) 已提交／開 PR，均未合併；不表示瀏覽器／真機或真 provider 已驗收。以下測試數字是初次實作當時紀錄。V41 為受保護 schema 變更，待作者受控切換；V1–V40 未改。
- JDK 21.0.13；預設離線 Maven cache 缺 Spring parent，改用 repo 已有 `work/p4-maven-repository`，沒有下載新依賴。離線 compile 通過。
- 單元命令：`mvn -q -o -Dmaven.repo.local=work/p4-maven-repository test -Dtest=OidcTokensTest,NotificationCenterTest,NotificationOidcContractTest -Dsurefire.failIfNoSpecifiedTests=false`。PowerShell 需將各 `-D...` 參數整組引號括住；首次未括住 surefire 參數被 shell 拆分，已修正重跑。
- `OidcTokensTest` **15 項**：RSA／P-256 JWK 轉換與非法點、弱 key、RS256／ES256／LINE HS256、錯誤簽章／aud／iss／nonce／exp／iat／algorithm／azp、RFC 7636 S256 向量、returnTo、完整本機 discovery／JWKS／code token exchange、完整 provider 設定／HTTPS 限制。無外部 OIDC HTTP。
- `NotificationCenterTest` **8 項**：AES-GCM nonce／AAD／篡改、末六碼遮罩、交易 INBOX／PROMOTION 預設、缺 key 404／config 不洩漏私鑰、disabled worker／OIDC 無 DB／Redis 呼叫、機密 request toString 不洩漏。
- `NotificationOidcContractTest` **4 項**：寬鬆 Jackson 下仍拒絕 forged owner／未知欄位、V40 最大 413 → V41 414–415、兩個 staff 路由各唯一匹配／GET 授權、Cookie／Bearer allowlist／精確公開 auth verbs。
- 最終追加既有 `JwtAuthenticationFilterTest` **7 項**與 `ReviewContractTest` **3 項**回歸，最終指定五類共 **37 項全部通過，0 failure/error/skip**。最後命令的 `-Dtest` 為 `OidcTokensTest,NotificationCenterTest,NotificationOidcContractTest,JwtAuthenticationFilterTest,ReviewContractTest`；未選任何 DB／Redis 整合測試。V1–V40 共 40 個 migration 逐一比對 HEAD blob hash，零差異；diff whitespace 檢查通過。
- `NotificationOidcCommerceIntegrationTest` **17 項**＋`NotificationOidcDisabledIntegrationTest` **1 項**已加入並編譯，**未執行**。涵蓋 provider 隱藏、綁定登入正常 Cookie／refresh／logout、相同 Email 不建帳／合併、state 重放、token 竄改、LINK reauth／防搶綁／revoke、unlink 最後登入方式、App challenge／Bearer／refresh／logout、read-all cutoff／原結果重播／owner 隔離、偏好／舊欄位版本、FCM cap／WEB_PUSH 機密加密與遮罩、mock SENT 不重送／GONE 停用／五次退避／偏好 SKIPPED／provider 接受後 caller rollback 重試同 key、權限即時撤回與 disabled gates。所有 DB fixture 限本測試顧客與資源；last-method 案例用明確 synthetic 無密碼資料與 marker 觸達 guard，非正式免密碼再驗證入口。
- 尚未完成：隔離 MySQL 套 V41／執行上述 18 個整合案例、真實 OIDC credentials／callback／Apple response mode、Web／App 串接驗收、真 Web Push／FCM（僅 interface／config／待辦，無 HTTP sender）。本輪不跑 `mvn package`、不啟動 Docker、不連任何 DB／Redis，不能聲稱部署／真實登入／推播完成。

## P1 證據（2026-11-30）

- **`PromotionEngineTest`**（7 項，純計算）：
  - 各種折扣類型、門檻、範圍、指定對象與排除。
  - 疊加與互斥擇優、上限與預算。
  - 子單 1 元下限、溢出分給其他子單、訂金只折尾款。
  - 合併寄送的免運、分攤隨機性質測試（2000 組）。
- **`PromotionIntegrationTest`**（5 項，隔離 MySQL／Redis）：
  - 優惠碼報價、下單、分攤總和、付款金額等於折後金額、整筆退款回沖預算。
  - 無效優惠碼 409；不能查看他人的訂單折扣。
  - 領券、保留、取消後歸還。
  - 訂金只折尾款；商品折扣不折運費。
  - `totalLimit=1` 時，4 個並發結帳只有 1 個成功。
  - 員工流程：冪等、版本、驗證、狀態流轉、試算、權限。
- **測試中發現並修正的問題**：
  - 作品為 null 時指定對象比對會 NPE。
  - V35 的狀態欄位長度不足。
  - 預購訂單折扣原本在 INSERT 之後才更新，違反訂金 CHECK；改為建立時就寫入。
- **全套回歸**：見下方「最近一次全套測試」。

## 待辦（P1）

- [ ] 直接購買、直接預購支援優惠：需要讓直接下單也建立 checkout_group，或讓 redemption 可以直接參照訂單。
- [ ] 生日與等級對象：P2 上線後開放。
- [ ] Web／App 介面驗收（瀏覽器與模擬器）。
- [x] Codex 唯讀審查 API：沒有 P0，有 3 個 P1、6 個 P2，全部已修正。
  - **P1-1** 綠界付款金額沒有扣折扣。
  - **P1-2** 結帳子單依序關閉時，如果最後關閉的子單沒有分到折扣，會員券和名額會被永久卡住；生命週期改成依結帳群組處理（新測試 `stockOnlyCouponIsReleasedWhenZeroDiscountSiblingClosesLast`）。
  - **P1-3** 回退相容：新增促銷總開關，預設關閉，部署分兩步（見 DATABASE.md）。
  - **P2** 員工發券改成先鎖顧客再鎖促銷，避免死結。
  - **P2** 下單時核對活動版本，避免沿用期間已修改的舊規則。
  - **P2** 出貨單運費記實收金額，合併出貨不會退還沒收到的運費。
  - **P2** 訂單中心總額改為扣除折扣。
  - **P2** 商品銷售排行改用折後金額。
  - **P2** 新增優惠碼時，稽核備註改成摘要，完整清單放在 snapshot，避免超過欄位長度。

## P3 證據（2026-11-30）

- API 由 Codex 實作、Claude 審查與整合；分支 `feat/v3-inventory`。
- 單元測試：`StockCostTest` 7、`PurchasingRulesTest` 4、`StockContractTest` 4，共 15 項通過（加權平均精確計算、PO／盤點狀態機、DTO 未知欄位、57 條權限路徑互不覆蓋、CSV 公式注入）。
- 整合測試（隔離 MySQL／Redis，V38 實際套用）：`StockCommerceIntegrationTest` 14 項、`StockDisabledIntegrationTest` 1 項通過。每次操作後都檢查「可售倉總量＝sku_inventory.quantity」與成本數量。
- 測試中修正：測試夾具的倉庫／供應商代碼含小寫，不符合 `[A-Z0-9_-]` 驗證。
- **Codex 唯讀審查**（2 個 P1、3 個 P2，全部修正）：
  - **P1-1** `order_line_cost` 對 `catalog_sku` 的外鍵：預購付款回呼持有批次鎖時寫入成本快照會共享鎖 SKU，與混合結帳（先鎖 SKU 再鎖批次）形成死結。移除該外鍵（快照表不需要）。
  - **P1-2** 沒有預設關閉的開關：初始化後若回退到舊版，舊版付款只改 `sku_inventory`，多倉帳就失準。新增 `shop.stock.enabled`（預設 false），關閉時所有 P3 寫入回 404，不會新初始化任何款式；已初始化款式的 hooks 仍照常維護（`StockDisabledIntegrationTest`）。
  - **P2-3** 停用一個已清空的儲位後，付款／退款／調整會因鎖定已停用儲位而 409。改為只處理啟用中或仍有庫存的儲位；入庫只需目標位置（新測試 `disabledEmptyLocationDoesNotBlockLegacyFlows`）。
  - **P2-4** 毛利報表：兩個不同款式的「成本未知」數量正負相抵後被當成成本已知。改為未知數量一律取絕對值累加。
  - **P2-5** 設定 `shop.payments.ecpay.live=true` 會把歷史綠界測試交易改列為真實營收。目前綠界一律列為測試欄；真實欄要等每筆交易記錄環境後才啟用。
- 另補：V38 為 5 個列表權限設定後台選單路由（`/admin/stock`、`/admin/stocktakes`、`/admin/stock-reports`、`/admin/suppliers`、`/admin/purchasing`）。
- 已知限制：已初始化款式在出貨倉（預設 MAIN）庫存不足時，付款回呼會整筆 409 回滾，需先調撥再讓金流重送。預購 COGS 使用連結的已審核 PO 單價，沒有連結時為 null 並標記。

## P4 證據（2026-11-30）

- 依 `COMMERCE_V3_API_CONTRACT.md` §5；分支 `feat/v3-imports` 疊在 P1／P2／P9／P3 上。
- `ImportFilesTest` 8 項：UTF-8／BOM、RFC 4180（跨行、逗號、雙引號）、2 MB／5,000 列／40 欄／1,000 字元、第一張工作表、只讀公式快取、缺快取拒絕、巨集改副檔名、外部關聯、解壓硬上限。
- `ImportRowHandlersTest` 5 項：四類欄位驗證、去重鍵、參照存在、決定性 UUID、只改目標 SKU 並保留 CatalogService 的草稿限制及原錯誤。
- `ImportContractTest` 3 項：JSON 未知欄位、24 條權限互不覆蓋／選單／員工唯讀範圍、CSV 公式防護／BOM／列數與日期限制／個資欄位排除。
- `ImportServiceTest` 4 項：全域命令重播與 actor／action／fingerprint、版本衝突、確認前業務權限、關閉開關在 DB 存取前回 404。
- JDK 21 離線 compile 及帶上述 20 項指定測試的 package 通過，使用忽略的 `work/p4-maven-repository` 快取；沒有跑全套回歸或連線 DB。
- `ImportCommerceIntegrationTest` 9 項及 `ImportDisabledIntegrationTest` 1 項已編譯。案例含庫存與供應品項完整流程、預覽、錯誤 CSV、30 天重複確認、Worker 重跑／過期認領重啟、權限撤銷、取消剩餘列、100 列分批上限、商品草稿規則、優惠碼業務稽核、個資排除／CSV 防護、六種報表來源分欄、版本／未知欄位與關閉開關。
- **已驗證**（本機隔離 MySQL／Redis，V39 實際套用）：`ImportCommerceIntegrationTest` 11、`ImportDisabledIntegrationTest` 1 通過；單元 `ImportFilesTest` 9、`ImportRowHandlersTest` 5、`ImportContractTest` 3、`ImportServiceTest` 4。
- **Claude 審查修正**：Worker 只攔業務 409／403，其他例外會讓該列永遠停在 PENDING、整個工作卡住。改為死結／鎖逾時留待重試，其餘標 FAILED。測試的時間參數 `+` 被 MockMvc 重複編碼，改用 UTC。
- **Codex 唯讀審查**（1 個 P1、2 個 P2，加上我追加 1 項，全部修正）：
  - **P1** 匯入供應品項可帶 `enabled=false` 停用品項，卻只核對 `purchasing.items.update`，繞過停用權限。確認時與業務服務內都改為另外核對 `purchasing.items.delete`（測試 `disablingSupplierItemByImportNeedsTheDisablePermission`）。
  - **P2** XLSX 用 `XSSFWorkbook` 會先載入所有工作表再檢查限制。改為 SAX 串流只讀第一個工作表，列／欄／字元限制在讀取中即中止；數字輸出不帶千分位；沒有快取值的公式仍拒絕（`xlsxReadsOnlyFirstSheetWithPlainNumbersAndRowLimit`）。
  - **P2** 去重鍵只在整列驗證成功後才計數，無效的重複列不會讓有效的那列失效。改為先由原始欄位（trim＋大寫）取鍵計數（`invalidTwinStillInvalidatesItsValidDuplicate`）。
- 沒有 commit、push、PR 或部署；原始檔不存物件儲存或 DB，只存 SHA-256／正規化列；每列獨立交易，取消不回滾已完成列。

## P5 證據（2026-11-30）

- 本機隔離 MySQL／Redis／SeaweedFS（`SHOP_IMAGES_INTEGRATION=true`），V40 實際套用：`ReviewCommerceIntegrationTest` 13、`ReviewDisabledIntegrationTest` 1；單元 `CalendarIcsTest` 3、`ReviewMathTest` 3、`RecommendationRulesTest` 2、`ReviewContractTest` 3、`ReviewDisabledTest` 2。
- **Claude 審查修正**：公開商品頁在登入服務故障時會回 503，改為退回匿名；「一起買」SQL 用了 MySQL 8 保留字 `lines`（首頁推薦 500）；`CatalogIntegrationTest` 的公開欄位白名單加入 `ratingSummary`；測試時間截到秒、圖片測試改為檢查本機隔離端點。
- **Codex 唯讀審查**（4 個 P2，全部修正）：
  - 商品詳情 GET 會寫入瀏覽紀錄且無 CSRF，同站頁面可塞入紀錄。改為 `POST /customer/browsing/{id}` 明確記錄，詳情 GET 全部唯讀，也移除了公開商品頁的 Cookie 驗證。
  - App（Bearer）取得的本人評價圖片網址落在 Cookie 路徑會 401。改為依呼叫者路徑產生（`ownerImageUrlsStayInTheCallersRealm`）。
  - ICS 宣告 `METHOD:PUBLISH` 卻缺 `ORGANIZER`，只有月份的事件沒有 `DTSTART`。改為被動匯出，月份事件以整月全天區間呈現並註明日期未定。
  - 顧客刪除評價後，原本未處理的檢舉無法再處理。改為允許處理已刪除評價的檢舉，其他操作仍拒絕（`reportsOnADeletedReviewRemainHandleable`）。
- 已知限制：「同角色」推薦因沒有角色主檔不做；可分享的行事曆訂閱網址延到 P6 評估。

## 最近一次全套測試

2026-11-30（P5 後，含圖片整合），`mvn package`：512 項，失敗 0、錯誤 2（既有角色分頁環境問題）、略過 2。

2026-11-30（P4 後），`mvn package`：485 項，失敗 0、錯誤 2（既有角色分頁環境問題）、略過 21。

2026-11-30（P3 後），`mvn package`：452 項，失敗 0、錯誤 2（既有角色分頁環境問題，同下）、略過 21。

2026-11-30，本機隔離 MySQL／Redis／SeaweedFS，`mvn package`：391 項，失敗 1、錯誤 2、略過 21。
- 失敗 1 項是本次造成，已修正：V35 新增 9 個權限後全部權限共 101 個，但角色 API 的 `permissionIds` 上限是 100，管理員無法建立含全部權限的角色。已把 `AccessPayloads` 的上限改為 500；重跑 `StaffAccessIntegrationTest` 後這項通過。
- 錯誤 2 項是既有的測試環境問題：測試 DB 累積了 131 個角色，測試只查第 1 頁（50 筆），找不到新建的角色。與本次修改無關，交接文件已記錄過同一情況。


## 工具狀態（2026-11-30 更新）

- Codex 帳號已恢復可用，P3 API 由 Codex 實作。

## 下一個工作項目

P5 Web／App（行事曆、評價、推薦、瀏覽紀錄與評價審核後台），接著 P6 通知中心／第三方登入，以及 P7、P8、P10–P15。
