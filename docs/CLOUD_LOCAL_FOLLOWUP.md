# 雲端完成與本地待補

## 2026-12-01：Commerce V3 P10 人工譯文／參考匯率待驗收

- [ ] **V44 有 schema／權限變更，先不要 merge**：作者受控切換（暫停 CD → 備份 → 隔離副本試套／回退 → verify CI／受控 merge／發布／套用 → 恢復 CD）。本輪 V1–V43 未改；未 commit／push／連 DB／部署。
- [ ] 全新隔離 MySQL／Redis，`SHOP_MYSQL_INTEGRATION=true` 跑 I18nCommerceIntegrationTest（13）與 I18nDisabledIntegrationTest（1），實測 V44 CHECK／FK、角色唯讀、UUID／版本／並發／audit rollback、退回與 locale 搜尋、SEO、FX 20%與有效時間／不可變歷史。本輪只離線編譯與15新單元＋29相關回歸通過，DB整合均略過。
- [ ] 人工翻譯與母語審核 en／ja 的商品 title／description／specNote、品牌／作品／分類 name；核對授權名稱與規格事實，不使用機器翻譯。未翻欄位與政策頁固定繁中聲明；不影響訂單／付款／發票／通知快照。
- [ ] Web／App UI 字串與後台譯文編輯／匯率管理、逐欄退回提示、未設定幣別隱藏、HALF_UP（USD2／JPY0）、「約」與 notice 的有效時間替換；所有結帳寫入維持 TWD。
- [ ] 瀏覽器檢視 html lang（最外層）、SEO title／description／hreflang／x-default、未翻 title 的 canonical／noindex、sitemap xhtml 與 SSI／CDN query cache key。人工譯文修改後五分鐘 SEO cache 的實際行為尚未驗收。
- [ ] **真實匯率來源尚未連接**，目前僅員工人工填入參考值。確認來源、更新頻率與人工覆核流程後另做 adapter；沒有 API key 或付費服務。本版 current 為最後新增紀錄，future effectiveAt 不代表排程，操作前先看 [I18N 流程](commerce-v3/COMMERCE_V3_I18N.md)。
- [ ] 受控切換與隔離驗證完成才安排私有 `SHOP_I18N_ENABLED`／`SHOP_FX_ENABLED`，預設 false；回退先關閉、保留新表與稽核。正式資料寫入安排在部署之間並更新指紋基準。

## 2026-12-01：Commerce V3 P8 3D 模型待驗收

- [ ] **V43 有 schema／權限變更，先不要 merge**：作者伺服器受控切換（暫停 CD、備份、隔離副本試套／回退演練、verify CI、受控 merge／發布／套用、恢復 CD）。V1–V42 不改，不能一般 CD 自動套用。
- [ ] 全新隔離 MySQL／Redis，`SHOP_MYSQL_INTEGRATION=true` 執行 `ModelCommerceIntegrationTest` 13＋`ModelDisabledIntegrationTest` 1，確認 generated UNIQUE、鎖序／並發、版本／UUID、audit rollback、cleanup 與授權。本輪只編譯，不連 DB／Redis；物件用記憶體 mock。
- [ ] 授權完整的真實 GLB：Blender 準備／內嵌 PNG/JPEG／無 Draco 或 meshopt／公尺比例，驗證私有 SeaweedFS PUT／GET／DELETE、失敗重試與十分鐘孤兒清理；不要用正式 bucket 做可拋棄測試。
- [ ] Web 整合商品管理與 viewer、固定 notices、無 WebGL／載入失敗回圖片；真瀏覽器 Range／ETag／proxy cache／退役 404 與既有一天快取行為。前後台 UI 本輪未實作、未驗收。
- [ ] Android Scene Viewer／iOS Quick Look 的實際格式與裝置支援、原生啟動、真實尺寸／光照／材質／載入效能；不自動產生 USDZ，不宣稱 GLB 一定可用 Quick Look。App 預定保留圖片並加網站提示，UI 尚未實作／驗收，無 3D 套件。禁止把伺服器合成 GLB 測試當作 AR 驗收。
- [ ] 開啟前人工核對來源、授權、署名、AI 標示與真實比例；伺服器只做格式／尺寸／欄位／確認紀錄檢查，不驗證法律權利或幾何真實性。操作見 [3D workflow](commerce-v3/COMMERCE_V3_3D_WORKFLOW.md)。兩個 models flags 預設 false，沿用私有 image S3 設定；回退前停止寫入／worker，保留 audit／queue。

## 2026-12-01：Commerce V3 P7 本機 AI 待驗收

- [ ] **V42 schema／權限受控切換，先不要 merge**：暫停 CD、備份、隔離副本試套與舊版回退演練；verify CI 通過後由作者受控 merge／發布／套正式／恢復 CD。V1–V41 不改。本輪沒有連 DB／Redis 或套 migration。
- [ ] 在全新隔離 MySQL／Redis 跑 `AiCommerceIntegrationTest`／`AiDisabledIntegrationTest`（環境 `SHOP_MYSQL_INTEGRATION=true`，內建 fake Ollama；圖片物件 mock、無需真模型）。本輪僅編譯，需驗證 SQL、並發、FK／JSON、交易與 rate limit；不得用正式資料庫。
- [ ] 作者自己安裝 Ollama，程序設 `OLLAMA_NO_CLOUD=1`，下載免費多語 embed／chat 本機權重（候選、資源估算、env 見 [AI 部署](commerce-v3/COMMERCE_V3_AI_DEPLOYMENT.md)）。核對最終模型 license／tag，實測 GPU／CPU、冷載入、5s embed／25s chat 與記憶體；這些都未驗證。
- [ ] 真模型中文品質：合成查詢量測語意搜尋召回與 0.35 門檻、政策 RAG 0.45／引用／拒答、惡意問題與片段指令、不得捏造政策承諾或商品事實；fake 通過不代表模型安全或正確。驗收前 support／模型功能維持關閉。
- [ ] 驗證 index SHA 競態、換模型 tag 重建、政策新發布／舊片清除、目前主圖簽章重建；真實公仔圖片排名與不同視角／背景、20,000 cache 記憶體／延遲／負載仍待量測。索引更新需在部署之間安排，納入 DB 指紋基準。
- [ ] P7 Web／App 已實作（API #28／Web #34／App #18），尚未瀏覽器／裝置驗收：所有模型文字只以純文字呈現，草稿人工確認、政策 disclaimer／拒答連結、keyword fallback、429／503；公開 mobile POST 也需要 CSRF。營運 UI 保留 data 為準、未知結果以原 UUID 重試；不得自動改商品。
- [ ] 作者反向代理／模型服務關閉 request-body、模型 I/O 與 SQL 綁定值 debug 日誌；驗證公開圖片只記憶體、問題不落 DB／日誌；Ollama 只私網可達。API 沒有任何雲端 AI 呼叫或付款服務。

## 2026-12-01：Commerce V3 P6 待隔離／正式啟用

- [ ] V41 schema／權限受控切換：暫停 CD、備份、隔離副本試套、舊版回退演練；verify CI 通過後作者受控 merge／發布／套正式，再恢復 CD。V1–V40 不改。本輪不 commit、不連 DB／Redis，不能視為 migration 驗收。
- [ ] 在全新隔離 MySQL／Redis 執行 `NotificationOidcCommerceIntegrationTest` 與 `NotificationOidcDisabledIntegrationTest`；測試內建 JDK HttpServer／自產 RSA issuer，只綁 127.0.0.1 隨機埠，不需要真 provider。新增單元通過不能替代整合驗收。
- [ ] 產生並離線保管 `SHOP_PUSH_DEVICE_KEY`（高熵至少 32 字元）；先演練遺失／輪替與裝置重新註冊；不得打印 token、endpoint 或私鑰。
- [ ] OIDC：作者申請 Google／LINE／Apple client，確認當時供應商政策／免費或付費條件，設定 issuer、client id／secret 或 Apple 私鑰、exact web／App callback 白名單。依 `commerce-v3/COMMERCE_V3_FREE_SERVICES.md` 逐一隔離驗證；目前只測本機 issuer，Apple response_mode／平台簽章與真實 callback 未驗收。
- [ ] Web Push：設定私有 VAPID key pair，另實作真實 WebPushProvider 加密／sender 與有界 timeout／lease／fencing／reconcile；隔離瀏覽器測訂閱、撤回、410 與未知回應。當前 enabled config 只供訂閱 UI，派送仍是 MOCK。
- [ ] FCM：作者建立 project／私有服務帳號掛載，另實作 HTTP v1 adapter，核對免費配額與可能費用；隔離 App 真機驗證 token 輪替／UNREGISTERED。現階段沒有 FCM 網路呼叫。
- [ ] Web／App 串接 callback JSON、UNLINKED 提示（同 Email 不合併）、密碼 reauth／unlink、read-all cutoff／版本衝突／裝置遮罩；Strict Cookie 保留。代理排除 callback query／請求 body 的機密日誌，保留 no-store／no-referrer。
- [ ] P11 再核定 PROMOTION 明確同意／退訂政策；此前預設所有管道關閉。初次部署 push worker／web／OIDC 均維持 false，真服務驗收後再逐項啟用。

更新：2026-10-07（Asia/Taipei）。最終在使用者本機部署，雲端只作開發／隔離演練；不要求現在下載到個人電腦。

## 2026-11-18 購物體驗 Phase 2–5 需實際環境驗收（目前全部為模擬／測試）

- **金流**：預購訂金／尾款、現貨與預購付款都只有模擬（stock 另有綠界測試環境）。正式上線需接真實金流（含訂金、尾款兩段付款與退款），並以真實通知驗收冪等、晚到通知與核對流程。
- **尾款逾期政策**：目前只顯示期限，不會自動取消或沒收訂金；正式政策（逾期處理、可否延長、退款規則）需作者核定後再實作。
- **物流**：出貨單 carrier=TEST、貨件號 `MOCK-…`，不會實際寄送。需接真實宅配與超商物流 API（建立託運單、貨態回寫），以真實貨件驗收合併與分開寄。
- **超商門市**：目前是 5 間測試門市（`TEST-…`）。需改接超商官方門市選擇（電子地圖），並驗收門市關轉與取件逾期退回。
- **運費**：預設費率為測試值（宅配 120／滿 3000 免運、超商 60／滿 1500 免運），上線前需作者核定並在後台設定；退貨寄回運費、部分出貨尚未實作。
- **通知**：延期、尾款、到貨、出貨等通知只進 outbox 並由本機 MOCK 處理，不會寄給真人；需接真實 Email／簡訊／App 推播並驗收。
- **員工後台頁面**：預購付款條件／延期／尾款通知、出貨單、運費規則頁面未在瀏覽器以員工帳號實際操作（本機權限設定阻擋員工登入），需在可登入員工帳號的環境走一次。
- **App 真機**：Phase 3–5 App 只有 widget 測試與本機 live socket（Phase 3），需在真機走過購物車結帳、訂金／尾款與配送選擇。

## 本輪雲端範圍

A 版啟動／正式 build／員工與顧客 Cookie 身分、本人資料隔離與真實 MySQL／Redis 聯測，商品／SKU 權限與公開瀏覽，SKU庫存與異動稽核，顧客購物車／本人地址，demo Flyway V1／V2／V3／V4／V5；詳細證據見 HANDOFF。使用免費工具和合成帳號，未連原 DB、物件儲存、真實金流、郵件或 LINE。

## 到可用本地環境再補

| 項目 | 需要資料／環境 | 驗收方式 |
| --- | --- | --- |
| 新機啟動 | Node、完整 JDK、Maven、Docker、私有設定 | NEW_MACHINE_SETUP；重新初始化空 demo 並重跑測試，確認本地 proxy／CA |
| 原 DB 移轉 | 使用者原 SQL schema／版本、備份副本，不能提供公開帳密 | 先隔離還原，盤點 permissions_backend 等差異；制定 migration／回退，不直接跑 demo SQL |
| 歷史私有資訊 | 原版本曾有寫死連線／JWT 金鑰 | 由帳號管理者檢查、輪替實際仍使用的舊憑證；本輪沒有連原服務或更改原帳號 |
| 檔案與品牌素材 | 自有／授權圖片、SeaweedFS bucket 與私有憑證 | 雲端隔離SeaweedFS主圖已完成；自有素材移轉、正式bucket維護與備份隔離還原待本地 |
| HTTPS 與多作品部署 | 本機反向代理、網域／TLS、啟動管理、資料 volume | Secure Cookie、同源 proxy、瀏覽器完整流程；現在的 Vite preview 不是正式部署 |
| 顧客 App | Shop_app Flutter 第一版；Android／iOS 裝置、macOS／Xcode與簽名 | Android APK compile已驗，真機 secure storage／背景／斷網／訂單與 iOS build待驗；推播／商店上架另階段 |
| 金流／配送 | 商家資格、sandbox／正式憑證、退款政策 | 先 sandbox，再少量實際驗收；mock 訂單與 callback 不算收款 |
| 通知 | SMTP／推播／LINE 的私人設定與免費方案配額 | outbox／重試、實際送達與超額處理；沒有寄訊或購買服務 |
| 正式資料保存 | 商品、訂單、檔案與服務清單 | 備份及隔離還原演練、權限、監控與回復程序 |

顧客註冊／商品／訂單等後續程式仍可在 Codex Cloud 分階段完成，並非都需要等本地。真正外部服務、裝置與原資料驗收留在此清單；目前13個demo表（不含history）仍非完整交易schema；庫存調整已完成，訂單保留與交易另階段。

## 本輪新增本地待補

原 DB／既有無 Flyway history 的 M0 demo 不自動接管；需備份／隔離還原後規劃 migration 或明確 baseline。顧客舊資料遷移、信箱驗證、密碼重設、登入／註冊限流、隱私資料與稽核需後續驗收；本輪只使用合成會員（手機＋Email）。正式部署前另排依賴維護：Flyway 9.22 對 MySQL 8.4 有支援版本提示，本輪實測 migration 通過但未升級整個工具鏈。

## 商品階段本地待補

自有或授權商品圖片、品牌／作品／系列分類資料與原 SKU 清理待本地驗收。品牌／作品／分類主檔與商品固定ID關聯、私有SeaweedFS主圖、庫存與購物車／地址、訂單價格快照／保留庫存以及mock付款／履約／退款／退貨已在雲端隔離環境實作；正式素材、原資料清理／移轉與真金流物流仍待本地。訂單使用SKU ID、伺服器快照與庫存交易，不信任頁面價格。

## 庫存階段本地待補

需實際SKU／盤點資料、員工職責及庫存調整簽核政策。雲端已用合成資料驗證增減／版本競爭／重送／稽核回滾；沒有套用真實盤點或從原資料推測數量。正式上線再補最小DB授權、稽核保存／匯出、備份還原與壓測；ledger無API刪改但不等於DB管理者不能改。訂單庫存保留／扣減／取消釋放仍可在雲端繼續開發。

## 購物車／地址與 SeaweedFS 待補

雲端只用合成收件資料，沒有真實個資／配送。現有地址限定台灣欄位、最多10，尚未檢核郵遞區號／行政區對應、預設地址或訂單收件快照。正式上線需核定隱私保存／刪除策略及運費／配送區域；地址刪除已清空內容並留UUID墓碑防止復活。購物車不保留庫存，真正下單／價格快照／庫存保留仍可先在雲端開發。

使用者決定後續採免費自架 SeaweedFS＋S3 API，單機開始，各專案獨立bucket／憑證。雲端可先做圖片程式與隔離S3實測；本地再驗資料volume持久化、實際素材、網域／TLS、預簽名網址可達性、備份與隔離還原。當前沒有啟動SeaweedFS、移轉圖片或替換舊MinIO helper／SDK，不要把選型決定當部署完成。

## 里程碑2B：訂單與保留庫存

雲端已實作及驗證本人快照／冪等下單、30分鐘保留、取消／逾時釋放。原資料庫先備份與隔離還原再規劃 V6；既有 quantity仍實體，reserved初值0，不能猜測真實未付款訂單。本機確認MySQL／JDBC台北timezone、排程expiry-enabled與重啟補做、持久volume／備份／告警；不要把localhost preview視為正式HTTPS。實際配送費、收件個資保存／清除、付款adapter／商家sandbox、實體扣庫、履約／退款與裝置驗收仍未做。SeaweedFS圖片依原待補順序，不宣稱已切換。


## 里程碑2C：免費模擬付款

雲端隔離MySQL／Redis已驗證付款意圖、signed callback、重送／衝突、付款對取消與到期競爭、一次CONSUME與PAID、ledger／多品項故障回滾。demo schema已V7；以上舊段落為各階段當時狀態。沒有連任何實際金流／商家帳戶、信用卡、真實個資或外部通知。

本機先備份／隔離還原與規劃原DB V7；確認timezone、原未付款資料及庫存保留，不自行推定已收款。私人MOCK_PAYMENT_WEBHOOK_SECRET不進Git或VITE_*，外部服務需金鑰管理／輪替、HTTPS、限流、request body限制與重試監控。非demo預設關閉mock，不把模擬endpoint公開作正式支付。金流sandbox／實際資格、人工核對／退款政策與流程、履約物流、備份／監控／壓測仍待實作及本機驗收。待核對目前只記錄／凍結付款，沒有核對／退費管理入口。


## 里程碑3A：員工訂單與模擬履約

雲端新增V8与orders.*真實權限、PAID保留／配送獨立狀態、員工出貨／送達ledger、顧客安全投影与UI。新空專用demo以V7正式JAR先建已付款訂單，再驗證V8升級保留原金額／收件／paidAt／庫存；沒有操作原DB、真實物流或寄送任何訊息。

本機先備份、隔離還原與規劃V8，核定可查收件資料與可履約的員工職責；demo STAFF可讀、ADMIN可操作只作演練政策，正式RBAC編輯器尚未完成。MOCK_FULFILLMENT_ENABLED非demo預設關閉，不把server產生MOCK-UUID視為物流追蹤碼。實際物流adapter／回報驗簽、配送費與區域、退貨與退款／待核對政策、通知outbox、個資与audit保存／匯出、backup／HTTPS／告警／大資料量分頁與壓測仍需後續實作或本機驗收。


3B更新：已在隔離雲端完成未出貨全額模擬退款／庫存一次回補及異常付款核對演練。真實退款金流憑證、退款期限／手續費／部分退款、已出貨退貨驗收／重新入庫、收件與內部note保存清除政策、原DB V9隔離升級、HTTPS／監控與備份仍須本地或商家環境驗收；mock不表示實際退費。


3C更新：已出貨整筆退貨申請／模擬驗收／全額mock退款與依處置一次回補已在隔離雲端完成，保留原shipping與payment；不表示收到實體商品或真實退款。正式退貨資格／期限／拒絕後再申請、部分退貨／手續費／配送費、實體驗收與回庫簽核、物流逆向adapter／金流refund憑證、個資與內部note保存政策需核定。原DB先備份與隔離還原再規劃V10，guard與既有退款／shipping資料不得推定或自動repair。HTTPS、持久化／備份／監控與壓測另验；SeaweedFS圖片仍未實作，不啟動舊MinIO作新方案。


商品主圖更新：已在隔離雲端接真實SeaweedFS＋S3 SDK，私有bucket及後端同源內容、上傳／替換／移除、持久失敗清理；舊MinIO helper／依賴已移除。沒有移轉原圖或接員工頭像。正式先核定素材授權／圖檔配額、SeaweedFS版本維護／最小憑證／HTTPS、原DB V11備份與隔離升級、filer metadata與volume共同備份／隔離還原、清理佇列監控／失敗告警、quota／壓測／多機故障與災難恢復；單機container restart不等於完整backup還原或容錯。多圖／SKU圖／縮圖／CDN／presign直傳與舊avatar存取另階段。以上較早段落保留當時狀態，最新以HANDOFF為準。

## 員工治理本地待補（2026-10-07）

原員工／role/grant資料先備份與隔離升級V12，核對至少一位啟用完整管理員；升級前員工JWT需重新登入，顧客不變。演練SQL＋Seaweedmetadata/volume備份與還原。正式staff密碼重設／MFA／安全私下交付、session金鑰輪替／audit指紋兼容、稽核保留與防竄改、治理鎖高頻負載／等待監控、搜尋與大名單選擇另補；此輪單店少量員工，未做真實人員上線或寄送邀請。


## V13主檔正式移轉（待本地環境）

- 先備份原資料／私有S3、在獨立DB與bucket還原；不要把demo migration直接套原庫。
- 列出brand/category空白、前後空白、大小寫／重音異名、重複或人工合併對照。確定保留或合併策略；作品由人工核對，不以商品名稱猜。
- 以獨立新migration規劃原DB導入；核對product/SKU/inventory/歷史訂單與圖片SHA、FK與版本。驗收失敗以已驗證備份隔離回復，不repair／清history繞過。
- 本輪雲端只驗合成V12→V13。階層分類／多品牌作品關係／大量搜尋選項是後續產品範圍，不是已完成項。

## V14 通知正式驗收（待可用本地環境）
- 雲端完成免費本地MOCK与交易佇列，沒有真人收件服務。確認接收者同意／偏好、最小資料、保留期限、失敗告警與人工核對。
- 在原DB先備份、隔離還原、核對V1–V13歷史再規劃正式V14；雲端合成升級不替代原資料移轉。通知queue與provider receipt及audit需一起備份／還原，不能還原後自動補發。
- 真Email／LINE／推播adapter先選免費方案與quota，另加有界timeout、claim／lease／fencing、provider idempotency及unknown reconcile；SMTP無通用exactly-once。不要在SQL row lock交易內直接socket寄送。
- 真sandbox收件／DNS驗證、TLS／credentials、費率与限流、退信／送達回報、duplicate及重啟恢復待實際服務測試。未接付費服務；免費替代不可行再告知。
- 顧客通知中心／App推播、會員Email驗證／密碼重設另阶段，不把mock SENT作真人送達。


## 預購批次 V15 的本地／正式後續
批次管理／匿名查詢已實作；預購訂單、配額保留、整筆mock付款退款、到貨分配及出貨前核對待後續開發。正式供應商配額／真素材、預估到貨／延期／取消退款政策需實際商家資料；不把配額當現貨或保證交期。V15只新增批次／稽核／專用授權，舊DB需備份與隔離升級；本輪合成V14→V15驗證不取代正式還原演練。顧客App與真金流／物流／通知另階段。


## V16 預購訂單後續
隔離合成V15→V16升級只驗既有商品／現貨訂單／庫存／通知與批次保留，不替代原資料preflight／備份與隔離restore。原庫不baseline／clean／repair。實際商家仍需核定預購資格、報價、截止／到貨政策、取消退款及運費；本版零運費展示，保留30分鐘／截止較早且付款尚未開放。真金流、真通知、到貨及可履約量、HTTPS正式部署、App真機驗收另階段。


## V17 預購模擬付款／退款後續
隔離合成V16→V17保留既有現貨／預購快照與quota，不能替代原資料preflight／備份及隔離restore。HMAC私密不進VITE或Git，mock及refund預設false。正式商家金流／退款政策、取消期限／費用、到貨分配與可履約量、延期、部分退款、供應商配額、HTTPS及備份監控需後續驗收；目前arrival／fulfillment guard不代表到貨或物流已完成。不實際收款、轉帳或寄送訊息，顧客App另階段。


## V18 預購到貨與履約後續
本版完成到貨資料登記／整筆分配與mock配送，不代表商家實體驗收或真物流。供應數量與現貨分開，正式商家須核對到貨／短缺與預購庫存盤點政策；分配後退款與預購退貨另設計，不能直接使用現貨退款。原DB先preflight、備份與隔離restore，再规划V18，不baseline/clean/repair。四項整筆預購MVP完成後主線App；訂金尾款、延期、部分退款可依商家需求擴充。真provider／政策、HTTPS、會員安全及備份監控另正式驗收。

## 顧客 App 更新（2026-10-07）

Shop_app 已獨立建立並實作第一版購物／現貨與預購訂單流程，重用原後端与 V18 schema；mobile JSON Bearer realm/session與網站Cookie/CSRF分離。Android debug／unsigned release compile、Flutter測試與隔離後端流程見各倉庫HANDOFF；還沒有真機、iOS build、正式簽名與商店上架。下一步以裝置驗收為主，原整筆預購MVP完成範圍不增加。


## P11 顧客帳號安全後續
- 以真實 authenticator App（Google Authenticator、1Password 等）驗證顧客 MFA 設定、登入與備用碼；Web 與 App 各一次。
- 正式環境設定反向代理真實 IP（RemoteIpValve／forward-headers-strategy，只信任自家代理）後，才可評估開啟 `shop.security.login-ip-limit.enabled`，並確認裝置紀錄的遮罩 IP 正確。
- 啟用 `shop.security.login-alerts.enabled` 前，確認 Email 寄送（目前為 mock）與通知文案。

## P11 個資與風險後續
- 確認法定保留年限（`shop.privacy.retention-years`）與隱私權政策、會員條款文字；正式開啟 `shop.privacy.enabled` 前規劃既有會員的行銷同意取得。
- 啟用 OSV-Scanner 或 GitHub Dependabot alerts（免費）比對 Maven／npm／pub 漏洞資料庫。
- Web 開發工具 vue-tsc 主版本升級（解決 minimatch moderate advisory）。
