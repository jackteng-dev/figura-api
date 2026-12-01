# Commerce V3 資料庫變更

## V44：人工譯文與參考匯率（Phase 10，2026-12-01）

只新增 `V44__i18n_and_exchange_rates.sql`，V1–V43 不改。受保護 schema／權限變更，需作者受控切換；本輪沒有套用 migration 或連 DB。

| 表 | 約束／用途 |
|---|---|
| product_translation | PK(product_id,locale)，FK catalog_product／updated_by，en／ja CHECK、version>0，三欄 nullable |
| catalog_master_translation | PK(master_id,locale)，name nullable；typed brand／work／category FKs 恰一且等於 master_id，解決既有三張主檔表的多型 FK；version>0／en ja CHECK |
| catalog_translation_event | request_id 全域唯一（商品與主檔共用），actor FK、前後版本與 fingerprint、result_json 原結果快照；複合 FK 指向相同 locale 的譯文，target/type CHECK，目標／時間索引；與譯文同交易 |
| exchange_rate_guard | USD／JPY 各一列，currency CHECK，寫入時 FOR UPDATE |
| exchange_rate | 不可變歷史兼 audit：actor FK、前值／新值／原因、request UNIQUE／fingerprint；DECIMAL(18,8)>0、currency CHECK；INDEX(currency,effective_at)、UNIQUE(currency,sequence_no)，guard 內單調 sequence 決定最後新增 current |

權限 426–431：商品 i18n.read／write、主檔 i18n.read.masters／write.masters、fx.read／write。code UNIQUE 因而每個精確路徑使用獨立 code；role 1 全部、role 2 426／428／430。僅匯率有 admin_router `/admin/exchange-rates`。

沒有回填商品、匯率或譯文，僅新增 guard 與權限資料。譯文 expectedVersion=0 建立，後續遞增；清空存 NULL 不刪。鎖序 live actor/grant → master guard → product／master → 譯文。匯率 live actor/grant → currency guard；歷史與 audit 是同一 INSERT，不會更新／刪除舊列。兩公開旗標預設 false，不需改 application.yml；操作／精度與時間規則見 [I18N](COMMERCE_V3_I18N.md)。

## V43：商品 3D 模型（Phase 8，2026-12-01）

`feat/v3-3d`，疊在 P1–P7；契約 §9。**這個 PR 有 schema／權限變更，需作者在伺服器受控切換，先不要 merge。** 新增 `V43__product_3d_models.sql`，V1–V42 不改。本輪不連 DB／Redis，沒有套用 migration。

| 新表 | 約束與用途 |
|---|---|
| `product_model_asset` | immutable 隨機 object key／SHA／大小／複雜度、來源授權與 AI／AR、權利確認者／時間、建立者、樂觀版本；UNIQUE(product_id,version_no)；generated `active_product_id`＋UNIQUE 限單一 ACTIVE；DELETED 保留墓碑 |
| `product_model_event` | 全域 requestId、DB actor username、目標與 action／指紋／前後版本；啟用另記原 ACTIVE 被退役的 id 與前後版本；與資產狀態同交易 |
| `product_model_cleanup` | 與 V11 相同的 queue／十分鐘寬限／attempts；無 FK，REQUIRES_NEW reservation 在 PUT 前獨立提交；主交易鎖 queue，成功綁定才 unqueue；失敗與程序中斷保留孤兒清理 |

V42 最大權限 419，V43 使用 420–425：`models.read`、`models.write`、`models.write.patch`、`models.write.delete`、`models.activate`、`models.activate.retire`。後三種 write／retire alias 使每個 URL＋verb 精確且唯一匹配；服務另檢查對應 `models.write`／`models.activate` 基礎能力，PATCH 確認權利需 activate。role 1 全部，role 2 只有 420；admin_router 全為 NULL，不新增選單。`ModelContractTest` 比對 V42 編號與六個端點。

鎖序為 live actor/grant → master guard → product → models（id 排序）。product 鎖序列化十版本上限與 version_no 分配；DELETED 不計上限且不重用編號。冪等核對 actor／product／model／action／正規化 meta／原版本／來源 bytes SHA。同 UUID 改內容 409；重播原事件＋目前狀態。啟用／退役與 audit 同交易，audit 失敗全部回滾；SQL/S3 並非分散式原子交易。

物件為既有私有 S3 bucket 下 `models/{uuid}.glb`。cleanup 只刪無任何未刪除模型引用的 key，失敗延後五分鐘；每輪最多 25 筆短交易、SKIP LOCKED，由 models.write-enabled 控制。公開 model 只在 enabled＋PUBLISHED＋ACTIVE，無 object key／內部 note／actor；舊商品投影增加 nullable model，mobile 同投影。V43 不修改舊表或既有資料列，但新增權限資料，不能由一般 CD 自動套用。

單元／HTTP 測試見 PROGRESS；`ModelCommerceIntegrationTest`／`ModelDisabledIntegrationTest` 已編譯、未執行，需全新隔離 MySQL／Redis 驗證 SQL、generated UNIQUE、並發與回滾。物件使用記憶體 mock，無需 SeaweedFS。真 GLB／裝置 AR 待驗收。

## V42：本機 AI（Phase 7，2026-12-01）

`feat/v3-ai`；依 API 合約 §8。**新增 schema／權限位於受保護路徑，須作者伺服器受控切換，先不要 merge。** 本輪未套 migration、未連 DB／Redis、未 commit；V1–V41 不改。

| 新物件 | 保存內容 |
|---|---|
| `product_embedding` | product PK／FK、model、dim、公開內容 SHA、float32 little-endian MEDIUMBLOB、微秒 updated_at；條件核對內容後 upsert |
| `ai_knowledge_chunk` | UUID、政策 slug／published revision／ordinal 唯一、最多 600 字 text、SHA、model、LE vector；舊版本為可清理衍生資料 |
| `ai_product_draft` | UUID、全域 request_id 唯一、actor／選填 product FK、input SHA、驗證後 JSON output、model、created_at；沒有 notes 原文、不修改商品 |
| `product_image_signature` | image PK／FK、product FK、algo v1、signed BIGINT dHash 64 bit、256-byte LE normalized histogram、created_at；只檢索目前公開主圖 |
| `ai_ops_query` | UUID、request_id 全域唯一、actor FK、question SHA、nullable tool、JSON params、outcome、created_at；無問題原文／報表資料 |

V41 最大權限 415；V42 使用 416 `ai.status.read`（menu `/admin/ai`）、417 `ai.product-drafts.create`、418 `ai.product-drafts.read`、419 `ai.ops.ask`。精確 URL＋method，無廣泛 wildcard；role 1 全部、role 2 只 416／418。合約測試覆蓋相鄰版本與路由唯一匹配。

索引全部衍生自公開內容，模型呼叫在交易外；商品 master guard → product 鎖內核對 SHA，政策鎖內核對 published 內容與 revision。模型 tag 變更逐輪重建。啟用 worker 會寫入衍生表，須在部署之間由作者安排，不能聲稱正式 DB 指紋不變。草稿與營運稽核不應當作索引清理。部署鍵與流程見 [AI 部署](COMMERCE_V3_AI_DEPLOYMENT.md)。

## V41：通知中心與 OIDC（Phase 6，2026-12-01）

`feat/v3-notify`，權威契約 §7。**新增 schema／權限位於受保護路徑，需作者在伺服器執行受控切換後才可 merge；本輪未套 migration、未連 DB／Redis、未 commit。V1–V40 bytes 不變。**

| 新物件 | 契約與保存內容 |
|---|---|
| `customer_notification_channel` | customer＋category＋channel 主鍵，五類×三管道；CHECK 禁止關閉 ORDER／PREORDER INBOX。無列時 PROMOTION 全關、其他 INBOX／PUSH 開；EMAIL 繼承 V27 欄位 |
| `customer_push_device` | 全域 endpoint_hash 唯一；endpoint_ciphertext 是包含 endpoint/token、p256dh、auth 的完整 AES-GCM envelope，另存末六碼；customer/device 作 AAD，12-byte 隨機 nonce；最多十台啟用裝置 |
| `push_delivery` | outbox＋device 唯一；PENDING／SENT／FAILED／DEAD／SKIPPED，最多五次；固定 UUID 作 provider delivery key；無機密內容 |
| `mock_push_receipt` | 獨立已提交 mock 接受證據，無資源 FK，主交易回滾後仍可冪等核對；只存 delivery key／安全 payload SHA |
| `notification_command` | 顧客內 requestId 空間，READ_ALL 與 REGISTER 共用；保存 fingerprint＋原結果 JSON，不保存裝置機密；同 ID 改內容 409 |
| `customer_identity` | provider＋subject 唯一、customer＋provider 唯一；僅明確 LINK 新增，不依 Email 建帳號／合併；解除實際刪除關聯，audit 保留 |
| `customer_identity_audit` | LINK／UNLINK／LOGIN、customer／provider／IP SHA256／時間；無 code、token、subject 或 provider credentials |

沿用 V14／V27 outbox、recipient_ref、read_at。新增 nullable `notification_outbox.push_expanded_at` 與索引供短交易展開；不改 capture、不回填歷史資料。Worker 開啟後逐筆標記未展開 outbox，只使用通知建立前已存在的啟用裝置，避免新裝置補收舊通知。角色權限 414 `push.deliveries.list`（選單 `/admin/push-deliveries`）、415 `identities.read`；role 1／2 均只有這兩個 GET，staff projection 不含 subject／Email。

### 寫入與相容規則

- 偏好／裝置：customer FOR UPDATE → 對應列；read-all 用 customer FOR SHARE → unique command reservation → outbox，避免與既有 email dispatch 的 outbox → customer FK share lock 形成反向等待。相同 requestId 的並發 INSERT 等原交易提交後回原結果，不重做更新。expectedVersion 沿用 V27。GET 偏好回完整 15 格；PUT `channels:[{category,channel,enabled}]` 可局部更新；禁止混用 channels 與舊三個 Boolean。舊 body 仍支援，emailEnabled=false 關閉全部 Email，true 不默認開啟 PROMOTION；PROMOTION 只能明確 opt-in。新欄位為權威，舊 email_enabled 是任一 Email 開啟、order_updates 是 ORDER／PREORDER Email 的 OR、product_alerts 對應商品 Email。
- INBOX 偏好影響清單／未讀計數，原 outbox 列保留；交易 INBOX 永遠保留。既有 read API 與 inbox 的 PRODUCT／ORDER 顯示分類不變，管道偏好另用五類內部分類。read-all `{requestId,before}` 以 API 既有 local datetime（台北）為截止，created_at<=before，重送回原 updated／unread，不把新通知標掉。裝置重送亦回原安全投影；再 GET 可核對現在狀態。
- 裝置解除／revokeAll 採停用，保留 delivery 歷史；只計啟用裝置的十台上限。跨顧客使用相同 subscription 回 409，不能轉移裝置。私鑰未設或少於 32 字元，註冊回 404「推播尚未啟用」。清單僅回 `******`＋末六碼。
- Push expansion：outbox SKIP LOCKED → 插入 delivery；dispatch：delivery SKIP LOCKED → device。每筆短交易，送前重查偏好／顧客／裝置啟用；失效裝置或偏好關閉改 SKIPPED；失敗 5/10/20/40 秒退避，第五次 DEAD，GONE／UNREGISTERED 立即 DEAD 並停用裝置。MOCK 無網路 I/O；未來真 adapter 必須先增加 lease/fencing／有界 timeout／reconcile，不能直接把 HTTP 放在持鎖交易內。
- OIDC：設定的 exact redirect URI 白名單，不接受請求覆寫。Redis state（600 秒）Lua 原子 GET＋DEL；web 保存 verifier，App 只保存 challenge 並於 POST callback 送 verifier。PKCE、nonce、provider／realm 均須吻合。10 分鐘 reauth marker 綁目前 session（含 jti）與 password stamp；refresh、revoke／reset 均令舊 marker 無效。LINK callback 即使 Strict Cookie 未隨跨站 GET 送出，仍核對原 session 存活＋reauth；不放寬 Cookie。
- 身分寫入：customer → identity，與稽核同交易；登入在 identity 鎖內發原生 session，DB 回滾會比較 jti 撤回剛發的 session。未綁定回 `UNLINKED`＋「此帳號尚未綁定」，只有 verified Email 可預填；不建立 customer。解除須再驗證且至少留密碼或另一 provider。
- ID token：java-jwt RS256／ES256，手動 RSA／P-256 JWK 轉換；僅 LINE 可 HS256（channel secret）。核對 issuer、audience（多 aud 另核 azp）、exp、iat 距當下±120 秒、nbf、nonce、subject。JWKS／discovery 最多快取 5 分鐘；HTTP connect 3 秒、request 5 秒、128 KiB 硬上限、不跟 redirect。預設只允 HTTPS，測試才允明確的 127.0.0.1 HTTP。

### 本輪驗證界線

Java 21，`mvn -q -o -Dmaven.repo.local=work/p4-maven-repository compile`；指定單元 `OidcTokensTest`（15）、`NotificationCenterTest`（8）、`NotificationOidcContractTest`（4）。整合 `NotificationOidcCommerceIntegrationTest`／`NotificationOidcDisabledIntegrationTest` 已加入並編譯，需 `SHOP_MYSQL_INTEGRATION=true` 與明確隔離 DB／Redis 才執行；本輪依要求不跑。沒有 migration 實套、正式 OIDC／推播、瀏覽器或 App 驗收證據。最終測試結果同步記錄於 PROGRESS／HANDOFF。

## V39 匯入匯出與報表（Phase 4，2026-11-30）

`feat/v3-imports` 疊在 P1／P2／P9／P3 上；新增 `V39__imports_exports_reports.sql`，V1–V38 bytes 不變。**這次有 schema 與權限資料變更，位於受保護路徑；作者須先完成伺服器端受控切換，不能一般 merge 後等待自動 CD。** 本輪不連 DB，未套 migration、未提交。

| 物件 | 用途與約束 |
|---|---|
| `import_job` | 四類工作；狀態、SHA-256、顯示用安全檔名、統計、建立／確認員工、版本、時間；type／SHA／完成時間索引查 30 天重複 |
| `import_row` | 每工作 1–5000 列；正規化 JSON、驗證／執行錯誤、結果、唯一決定性業務 requestId；不保存原始檔 |
| `import_command` | 上傳／確認／取消共用全域 UUID 空間；核對 actor／action／fingerprint，重播不可變結果快照；GET 另讀目前工作狀態 |
| `export_audit` | 每次成功的四類匯出與六種報表 CSV：actor／kind／條件／實際列數；不存 CSV 內容 |
| 權限 383–406 | 24 條獨立 URL／method；role 1 全部；role 2 僅匯入工作讀取／下載範本與錯誤、報表與不含 orders 的匯出；選單 `/admin/imports` 與 `/admin/business-reports` |

- 舊版不讀寫新增表；不變更既有業務表或 V1–V38 migration。POI 5.4.1 只本機解析 XLSX，保持 zip-bomb 預設，另限制單一項目解壓 16 MB／全部 32 MB／1000 項目；拒絕巨集及所有外部關聯。只讀第一張表與公式快取，沒有快取時拒絕，不計算公式。
- 上傳／確認／取消鎖序為 actor／grant → job。Worker 先用 `SKIP LOCKED` 短交易認領 job／row，提交後才呼叫業務服務；每次最多 100 列。`PENDING` 加 token／5 分鐘租期表達處理中，不新增與 §5 不符的列狀態。
- 每列執行先鎖確認者 actor → row，既有服務再即時核對業務 grant → 資源；**不持有 import_job 鎖呼叫業務服務**。業務 SQL 與 DONE 同交易提交，失敗全部回滾後另交易保存 FAILED／原錯誤。基礎設施異常保留 PENDING；程序中斷在租期後可重新認領。token 與列鎖防止過期執行者覆寫新認領。
- `CatalogService` 沒有單獨 SKU 改價 API／requestId；handler 讀目前商品及完整 SKU 集合，只改目標價格，再走 `update`。原 DRAFT 限制及錯誤照舊；業務改價、含 job／row／requestId 的結果稽核與 DONE 同一 SQL 交易，確保重啟不重複改價。規格傳 null 表示不修改。
- 供應品項新增 `PurchasingService.item` overload 支援 enabled／來源註記，沿用原授權／鎖／版本／stock_command；保留既有 supplierSku／moq，新品項預設 SKU code／moq 1；普通 API 既有指紋不變。優惠碼來源註記寫既有 promotion_audit；原普通 API 的重播指紋不變。
- 庫存 note 最多 420 字元，另保留「匯入工作 UUID 第 N 列」的稽核註記空間。預覽回傳讀取當下 currentValues／newValues，含庫存預計 quantity／available；確認之後按執行當下版本處理，期間人工修改可能被覆寫。取消不回滾 DONE，只跳過尚未執行的 VALID／PENDING，保留 INVALID 證據。
- 匯出上限 50,000 列，超過 409「請縮小日期範圍」；orders／promotion-redemptions 與所有報表期間起含迄不含、最長 366 天。CSV 全格 quote、BOM、`= + - @ Tab CR` 防護，沿用 `FinanceCsv`；訂單不輸出 customer ID、姓名、電話、地址或 Email，庫存不輸出成本。
- 報表均有 mock／test／real 欄；目前 ECPay 永遠為 test，real 為 0。預購／供應交期以期間建立批次／期間審核 PO 為母體，數量與收貨進度為目前快照；營收／退款取期間事件。供應交期與付款來源無關，營收欄為 0。轉換只計期間建立的結帳群組、觀察至 to，不含瀏覽；回購依 §5.5 計成功付款事件（包含訂金／尾款），另有跨來源去重顧客總計。活動使用只計 CONSUMED，折抵為扣回沖後金額，另列保留／釋放／回沖與原折抵；同活動同筆付款只計一次。
- 驗證：JDK 21、離線編譯與 20 項指定單元測試通過；10 項 opt-in 整合案例已編譯、未執行。未實測 MySQL DDL／SQL／鎖競爭、伺服器切換與回退，不能宣稱完成部署或資料庫驗收。

## 既有 migration 與受控切換規則

V1–V34 不修改。每個 migration 都放在受保護路徑 `src/main/resources/db/demo-migration`，需要作者受控切換：暫停 CD → 備份 → 隔離副本試套 → merge／發布 → 套用正式 → 恢復 CD。

## V38 供應商、採購與多倉進銷存（Phase 3）

分支 `feat/v3-inventory`，疊在 P1／P2／P9 上。新增 `V38__suppliers_purchasing_multi_warehouse.sql`，V1–V37 原檔未修改。**這個變更有 schema 與權限資料變更，位於受保護路徑；作者必須在伺服器安排受控 schema／contract switch 後才能 merge。** 已在本機隔離測試庫實際套用並跑完整合測試。

| 新物件 | 約束與用途 |
|---|---|
| `stock_warehouse_guard`、`stock_warehouse`、`stock_location` | guard 只序列化系統倉的延遲建立；代碼／倉庫類型不可改，刪除以停用保存歷史；有庫存不可停用，MAIN／QUARANTINE／SCRAP 不可停用 |
| `stock_balance` | SKU／倉／儲位數量與版本；generated `location_key` 把 NULL 儲位轉空字串，唯一鍵確保每倉只有一筆無儲位餘額；複合 FK 確保儲位屬於該倉 |
| `stock_movement`、`stock_lot` | 不提供改刪異動 API；保留來源、目標、actor／request、PO lineage；調撥保留 lot 收貨日期與 PO；出庫在來源儲位內依 FIFO 減 lot，估價採移動平均 |
| `sku_cost` | 存在即代表已初始化；成本總額的精確有理數分子／分母（DECIMAL(65,0)）、實體成本數量、已知成本旗標；avg 由服務在讀取時計算，HALF_UP |
| `order_line_cost` | STOCK／PREORDER／order／SKU 唯一；數量、整數單位成本、缺成本旗標；現貨另存精確單位成本分數供退款恢復，避免反覆買退累積四捨五入誤差 |
| `sku_stock_policy` | 安全量、補貨點、建議訂購量及版本；讀低庫存以 quantity−reserved 計算，在途只算 APPROVED／PARTIAL 的未收未短缺量 |
| `supplier`、`supplier_item` | 供應商與品項版本、報價／MOQ／交期；停用保留 ID 與版本，重新啟用沿用遞增版本，避免刪除重建讓舊請求復活 |
| `purchase_request` | OPEN → CONVERTED／REJECTED；轉單與新 PO、event、command 同交易 |
| `purchase_order`、`purchase_order_line`、`purchase_order_event` | 狀態、不同員工審核、累計 received＝accepted＋defective，received＋short≤qty；單品同 PO 唯一；修改／收貨／退貨／付款的前後快照不可透過 API 改刪 |
| `goods_receipt`、`goods_receipt_line`、`purchase_return` | 可分批；良品進指定 SELLABLE 儲位，瑕疵進系統 QUARANTINE；short 結束該部分在途，不製造實體；退貨只扣指定來源仍在手的原 PO lot |
| `supplier_payment` | 僅記錄金額／日期／原因／actor；不轉帳、不呼叫 provider；不得超過應付額（qty−short−returned）×unit_cost；若收短／退貨前已付款，保留原付款並顯示 overpaidTwd，不自動退款 |
| `stocktake`、`stocktake_line` | 建立時數量快照；OPEN 批次填數→COUNTED→POSTED／CANCELLED；過帳另存當下數量、實盤−當下差額與期間異動旗標；同 SKU 多儲位合計差額才檢查 reserved |
| `stock_command` | P3 庫存與採購共用全域 requestId；即時 actor／grant、action／target／原 body fingerprint、完整輸入與原回應快照；同內容回原快照、replayed=true，異內容／員工 409 |
| `permissions_backend` 326–382、`role_permission` | 57 個固定 URL／method 權限。role 1 全部；role 2 唯讀與填盤點數／完成盤點，不能建立、過帳、審核、付款；會新增正式 DB 權限資料 |

### 庫存不變條件、鎖與成本

- 唯一可售來源仍是 `sku_inventory`。每個初始化 SKU，每個交易完成前檢查 Σ SELLABLE on_hand＝quantity，且非 SCRAP 實體合計＝成本池 basis_qty；原 quantity 上限 1,000,000、quantity≥reserved 仍由 SQL 條件與原 CHECK 保護。
- migration 不回填庫存或建立倉庫。第一次多倉庫存寫入（含收貨／政策／盤點）在 actor／grant → ID 排序商品 → 全部 SKU inventory 鎖下，把原 quantity 記入 MAIN，寫 INIT 與未知成本 lot。`POST /admin/inventory/initializations` 可明確啟用；需要 skuId、requestId、庫存 expectedVersion、note。GET 不暗中寫入；未啟用時 balances 的 initialized=false，原購物行為不變。
- 再依 SKU、倉、儲位排序鎖 balances，最後鎖單據與寫 command。首次系統倉建立另用 inventory 鎖之後的 warehouse guard，避免不同 SKU 的 MAIN／QUARANTINE 建立順序反轉；拿 guard 後不再取得其他 SKU 鎖。倉庫／儲位 metadata 變更與庫存寫入以倉／儲位共享／排他鎖互斥。
- `InventoryService`、`PaymentService`、`RefundService` 只同步已初始化 SKU，與原 quantity／版本／audit 同交易。`ReturnService` 的 RESTOCK 在原退款入口才回補，驗收不動庫存；NO_RESTOCK 不回補。reserve／release 不改 quantity，沒有新增 warehouse movement。原驗證與錯誤保留；出貨倉不足另回 409，整筆原操作回滾。
- 出貨倉設定 `shop.inventory.default-warehouse`，環境變數 `SHOP_INVENTORY_DEFAULT_WAREHOUSE`，預設 MAIN。消耗該倉所有啟用儲位的庫存，無儲位優先、其後儲位 ID 排序；其他倉的庫存不能直接支付，須先調撥。RETURN／人工正調整回出貨倉的無儲位餘額。
- 成本池涵蓋 SELLABLE＋QUARANTINE 的實體；隔離／解除／調撥不改估價，SALE／SCRAP／PURCHASE_RETURN／盤虧按原精確單價減少數量與成本總額。入庫加成本總額，除數使用當下剩餘數量；只在讀取／整數快照時 HALF_UP。以 BigInteger 分數約分，不使用浮點；超過 65 位數容量回 409、整筆回滾。
- 既有庫存、沒有來源成本的人工入庫／盤盈不編造成本：avgCost／unit_cost=null，cost_missing=true；含未知成本的池在清空前保持未知。現貨付款即使未初始化也寫 null 成本快照，不會因此啟用多倉。現貨退款依付款快照的精確分數回補成本。
- **預購沒有 sku_inventory**：FULL 成功或 BALANCE 付清時，使用該 batch 連結的已審核、未取消 PO lines，按未短缺／未退貨數量加權單價，寫 PREORDER 成本快照；沒有來源則 null 並標記缺漏。訂金不提前認列整筆 COGS；之後補 PO 不改既有快照。預購付款完全不改現貨／多倉數量，也不取用 V28 `warehouse_item`。

### 路徑與報表選擇

- 控制器的路徑皆相對 `/api`。供應商統計 `GET /admin/purchasing/suppliers/{id}/stats`，品項 `/supplier-items/{supplierId}`，採購歷程 `/order-history/{poId}`、未到貨 `/open-lines`；避免讓單段詳情 wildcard 涵蓋不同權限的靜態入口。完整 request DTO 在 `StockPayloads`，所有層級拒絕未知欄位；建立 expectedVersion=0，後續使用資源目前版本。異動的 expectedVersion 指 SKU inventory，採購收貨／付款／退貨指 PO；採購退貨另帶 inventoryVersion。
- balance／movement、倉庫／儲位與列表有數量上限（200 或 500）；詳細 PO 回 lines／receipts／returns／payments。單據 ID 和版本取服務端回應；未知結果只能重試相同 UUID／body。重播是原回應快照，之後以 GET 重讀目前狀態。
- aging 以未報廢 lot 剩餘量分 0–30／31–90／91–180／>180 天；slow-moving 需存在至少 days 天的在手 lot，且期間無 SALE。turnover 使用期間出庫件數÷期初期末平均可售量，由 immutable movements 重建；初始化之前沒有完整歷史時標 incompleteHistory。
- margin 依商品／品牌／分類與合計回 mock／test／real 三組收入、成本、毛利、毛利率。與 OpsService 相同依 MOCK、ECPAY 與 live 設定分欄；預購目前只有 MOCK。按實付含運金額分攤到明細，BigInteger 最大餘數法確保加總一致；退款以退款期間扣收入、RESTOCK 才反轉現貨 COGS。成本缺漏或預購尚有尾款時，毛利與完整成本回 null，附缺漏量／pending 旗標。
- 期間起含迄不含，需 from<to，最多 366 天。CSV 使用 `/admin/inventory/report-exports/{aging|slow-moving|turnover|margin}`，沿用 `FinanceCsv` 每格 quote、前導空白後的 `= + - @` 及 tab／CR／LF 前綴單引號。

### 本輪驗證與部署限制

- JDK 21.0.13：預設 Maven cache 缺 Spring Boot parent，原 `mvn -q -o compile` 因此失敗；改用既有 `-Dmaven.repo.local=work/maven-repository` 後，offline compile 與指定單元測試通過，不下載依賴。
- `StockCostTest` 7 項、`PurchasingRulesTest` 4 項、`StockContractTest` 4 項，共 15 項：精確加權／HALF_UP／買退無誤差、未知成本、成本容量、PO／stocktake 邊界、所有 DTO 未知欄位、57 條 permission route 無重疊、分攤與 CSV 注入防護。
- `StockCommerceIntegrationTest` 13 項已編譯，僅 `SHOP_MYSQL_INTEGRATION=true` 時啟動。包括每次成功操作後檢查 SELLABLE sum、reserve／cancel、付款與成本、退款／已出貨 RESTOCK 和 NO_RESTOCK、良瑕短分批收貨、調撥與出貨倉不足回滾、隔離／解除／報廢保留量、盤點 gain／loss／跨儲位淨額、相同建立者審核拒絕、cancel／close、權限／版本／全域冪等、採購退貨、政策／在途、第二行故障回滾、並發初始化、預購成本有／無來源與報表。
- **已驗證**：本機隔離 MySQL 套用 V38，P3 整合 15 項與全套回歸通過（見 PROGRESS）。**尚未驗證**：瀏覽器、伺服器受控切換／回退。
- `order_line_cost` 不對 `catalog_sku` 建外鍵（避免預購付款回呼持有批次鎖時再共享鎖 SKU 造成死結）。
- **回退與部署順序**：舊版不認得多倉 ledger。新增開關 `shop.stock.enabled`（預設 false）：
  1. 第 1 步部署時維持 false。此時沒有任何款式會被初始化，hooks 對未初始化款式完全不動作，可回退到前一版。
  2. 確認穩定後再設為 true。一旦有款式初始化，就只能回退到含 hooks 的版本（第 1 步那一版），不能回到不含 hooks 的舊版。
  3. 開關關閉時，已初始化款式的 hooks 仍會維護多倉帳；P3 不增加會自動修改正式資料的排程。

## V35 促銷與優惠券

```mermaid
erDiagram
  promotion ||--o{ promotion_code : has
  promotion ||--o{ customer_coupon : issues
  promotion ||--o{ promotion_redemption : used_by
  promotion ||--o{ promotion_audit : audited
  customer ||--o{ customer_coupon : holds
  checkout_group ||--o{ promotion_redemption : applies
  customer_coupon |o--o| promotion_redemption : spent_in
  promotion_redemption ||--o{ order_discount_line : allocates
  order_discount_line }o--|| customer_order : "order_kind=STOCK"
  order_discount_line }o--|| preorder_order : "order_kind=PREORDER"
```

| 物件 | 類型 | 相容性 |
|---|---|---|
| `promotion`、`promotion_code`、`customer_coupon`、`promotion_redemption`、`order_discount_line`、`promotion_audit` | 新表 | 舊版程式不讀 |
| `checkout_group.discount_twd` | 新欄位 BIGINT NOT NULL DEFAULT 0 | 舊版寫入預設為 0 |
| `customer_order.discount_twd`＋`ck_order_discount` | 新欄位＋CHECK（0，或 1 到小計＋運費−1） | 舊版寫入 0，合法 |
| `preorder_order.discount_twd`＋`ck_preorder_order_discount` | 同上 | 同上 |
| `preorder_order`：刪除 `ck_preorder_order_terms`，新增 `ck_preorder_order_terms_v35` | CHECK 改寫：deposit＋balance＝小計＋運費−折扣 | discount=0 時與 V22 規則相同，舊資料與舊版寫入都合法 |
| `permissions_backend` 286–294、`role_permission` | 權限資料（INSERT） | 舊版不使用；**會寫入正式 DB 的權限表**，與 V30 的作法相同，PR 會註明 |

### 回退風險與部署順序

舊版程式（main）不認得折扣：付款與退款金額都用「小計＋運費」計算，也沒有使用紀錄的生命週期處理。只要正式環境出現含折扣的訂單，回退到舊版就不安全。這個風險由 Codex 審查指出。

因此新增促銷總開關 `shop.promotions.enabled`（環境變數 `SHOP_PROMOTIONS_ENABLED`），**預設關閉**。關閉時：
- 不計算折扣，也不能領券。
- 帶優惠碼的下單會回 409。
- 公開活動列表是空的。

結果是關閉期間不會產生任何含折扣的訂單（測試：`PromotionDisabledIntegrationTest`）。

部署分兩步：
1. 受控切換 V35，部署新版，**開關維持關閉**。這一版會正確處理折扣，成為之後的回退基準；回退到 main 只在這一步內安全。
2. 確認穩定後再設 `SHOP_PROMOTIONS_ENABLED=true`。之後只回退到第 1 步的版本，不再回到 main。

### 驗證

- **空 DB**：測試環境的 Flyway 套用 V1–V35，`PromotionIntegrationTest` 通過。
- **測試 DB 的事故（已處理）**：
  - V35 第一次在隔離測試 DB（figura-prodtest，本機）失敗：`customer_coupon.status` 欄位長度不足以放預設值 `AVAILABLE`。
  - MySQL 的 DDL 無法回滾，殘留了兩張表。
  - 已在該測試 DB 刪除殘留表與失敗的 history 列，修正 migration 後重新套用成功。
  - 正式與沙盒環境從未套用過失敗版本。

## V37 財務對帳、模擬發票、出貨批次（Phase 9）

分支 `feat/v3-finance` 疊在 P1／P2 上。新增 `V37__finance_invoices_fulfillment_batches.sql`，V1–V36 不修改。**受保護路徑，有 schema 與權限資料變更；需作者在伺服器完成受控切換後才能合併，不走一般自動 CD。** 本輪未連資料庫、未套 migration、未提交或推送。

| 物件 | 用途與約束 | 舊版相容性 |
|---|---|---|
| `recon_batch`、`recon_item` | 期間起含迄不含；SUCCEEDED 付款快照；每批交易編號唯一；一次對帳單匯入；批次及差異列各有版本 | 僅新增表，舊版不讀寫 |
| `recon_audit` | 域內全域 requestId，actor／action／fingerprint 與前後版本 | 同上 |
| `customer_invoice_profile` | 每位顧客一筆；PERSONAL／COMPANY／DONATION；版本從 1 起，尚未儲存的 GET 為 0 | 同上 |
| `invoice`、`invoice_allowance` | 每張 STOCK／PREORDER 訂單最多一張；買受人快照；整數 TWD；ISSUED／VOIDED；累計折讓受交易內發票鎖及金額 CHECK 保護 | 同上 |
| `mock_invoice_sequence` | 交易內鎖定序號產生 `MK`＋8 位數；與發票一同提交／回滾 | 同上；不是政府字軌或號碼 |
| `invoice_audit` | 員工與 SYSTEM 生命週期共用全域 requestId；不可經 API 修改歷史 | 同上 |
| `ship_batch`、`ship_batch_item` | OPEN → PICKING → SHIPPED／CANCELLED；generated column 唯一索引限制一張 shipment 只能屬於一個未結束批次；結束只清 active，保留歷史 | 同上；不修改 shipment 結構 |
| `shipment_exception`、`ship_batch_audit` | 物流例外的原因、版本、處理人；批次與例外共用全域 requestId | 同上 |
| `permissions_backend` 303–325、`role_permission` | 23 個獨立 URL／method 權限，role 1 全部，role 2 唯讀與揀貨；批次 SHIPPED 同時需要既有 `shipments.ship.mock` | 新增權限資料會寫入正式 DB，必須受控處理 |

### 開關、鎖序與模擬界線

- `shop.finance.enabled` 與 `shop.invoices.auto-issue` 都在程式中預設 false；對應環境變數為 `SHOP_FINANCE_ENABLED`、`SHOP_INVOICES_AUTO_ISSUE`。finance 控制對帳、設定檔及發票寫入，auto-issue 另控制自動開立。批次、揀貨不依賴 finance；SHIPPED 仍受既有 `shop.fulfillment.mock-enabled` 控制。
- 所有員工寫入：即時 `FulfillmentMapper.lockActor`／`lockPermission` → 業務鎖 → audit，同交易；同 UUID、內容、actor 重播，內容變更或版本衝突 409。新增操作初次建立無既有版本；close／void／allowance／resolve／status 都必帶 `expectedVersion`。建立物流例外的 `expectedVersion` 指 shipment 版本，解決例外則指 exception 版本。
- 發票人工操作：員工／授權 → customer →（預購 batch）→ order → invoice。設定檔寫入先鎖本人 customer。付款／退款 hook 在原交易已有 customer／order 等鎖後進入，provider 只有本地 Mock，無外部 I/O。
- 現貨付款成功與預購 FULL／BALANCE 成功後開立；DEPOSIT 不開。金額取 `subtotal_twd + shipping_twd - discount_twd`，不從顧客請求取金額。稅額整數 HALF_UP：總額×5／105。
- 整筆退款於開立當月作廢、跨月折讓。若員工已作部分折讓，退款僅補剩餘可折讓額，累計不超過發票總額；已作廢或全額折讓不重複處理。退款 hook 記 `refund_processed`，不刪原發票或付款證據。
- 批次先鎖整批 ID 排序的 customer → 現貨 order → 預購 batch → 預購 order → shipment → ship_batch，再逐張呼叫既有 `ShipmentService.command(SHIP)`，保持 hold、review、退貨、尾款、到貨及運費檢查與原稽核／通知；任一失敗整批回滾。未付款或暫存中的 shipment 不可建立批次。
- 所有模擬財務資料帶 `mock=true` 與「模擬」標籤。HTML 每張標籤均有「模擬物流標籤，非真實託運單」標題及浮水印、收件文字 HTML escape、no-store／CSP。發票號碼不使用真實政府格式，不提供政府憑證或條碼。

### 輸入與對帳規則

- CSV 固定 header `transaction_id,amount_twd,fee_twd,settled_at`；最多 5,000 筆資料列、1,048,576 UTF-8 bytes，支援帶引號的單行欄位，不接受重複交易、額外欄位、非整數、負數、手續費大於金額或無時區時間。格式錯誤附行號，全部回滾；settled_at 必須位於批次期間。
- 一個批次只匯入一次；重試原 UUID／原 CSV 可重播。需要替換對帳單時新建批次，保留原快照與處理證據。未匯入不能解決差異或 close；未處理差異阻擋 close。resolve 也遞增父批次版本，close 前須重讀。
- MATCHED 比較總額，不把手續費先扣除。匯出每格 CSV quote，`= + - @`（含前導空白）及控制字元起頭加單引號。
- summary 分 MOCK、ECPAY_TEST、REAL；既有 ECPAY 僅 stage，因此歸 ECPAY_TEST，REAL 固定 0。手續費取 CLOSED 批次，重疊期間每 provider／transaction 只算一次（MAX），不因重複批次放大。
- 統編依財政部自 2023-04-01 啟用的新版檢查碼（整除 5，含第 7 碼為 7 的特例），不是企業存在性查詢：[財政資訊中心公告](https://www.fia.gov.tw/singlehtml/3?cntId=c4d9cff38c8642ef8872774ee9987283)。手機條碼、自然人憑證、捐贈碼依 §3 格式；MEMBER 僅可用本人顧客 ID；公司／捐贈不可混填個人載具。

### 本輪驗證與待驗

- JDK 21.0.13，使用 repo 內既有離線快取 `-Dmaven.repo.local=work/maven-repository`：`mvn -q -o compile` 通過；指定 `*Invoice*Test,*Recon*Test` 單元測試通過（14 項）。預設使用者 Maven 快取缺 Spring Boot parent，第一次指令失敗，未下載新依賴。
- 新增 `ReconciliationIntegrationTest`（2）、`FinanceInvoiceIntegrationTest`（5）、`FinanceInvoiceManualIntegrationTest`（1）、`FulfillmentBatchIntegrationTest`（3），共 11 項整合測試已編譯，沒有 `SHOP_MYSQL_INTEGRATION` 時略過。涵蓋比對四狀態、resolve／close、auto／manual issue、設定檔驗證、付款及退款 provider 故障回滾、當月作廢／跨月折讓、預購尾款、版本／冪等／權限、批次揀貨／標籤／原流程出貨／整批回滾／例外解決。
- **未實測**：隔離 MySQL 套 V37、以上 11 項整合案例、瀏覽器及列印、伺服器受控切換／回退。依本輪要求不跑 Docker、不連任何 DB、不 commit。審查者須在隔離空 DB 跑整合測試後再判定 P9 驗收。

## V40：行事曆、評價、推薦（Phase 5，2026-11-30）

分支 `feat/v3-reviews`，疊在 P1／P2／P9／P3／P4 上。權威規則為 `COMMERCE_V3_API_CONTRACT.md` §6。**新增 migration 位於受保護路徑，有 schema／權限變更，需作者受控切換後才能 merge；本輪未連任何資料庫、未套 migration、未 commit／push。V1–V39 未修改。**

| 新物件 | 用途與約束 |
|---|---|
| `product_review` | UNIQUE(product_id,customer_id)；PENDING／APPROVED／REJECTED／HIDDEN／DELETED；評分 1–5；version；is_demo 預設 false；墓碑清空 title／body／reply，不允許重建 |
| `product_review_image` | 每則 position 0–2；私有、不可變隨機 object_key；解碼後 width／height／SHA／content_type／size；同交易沿用 V11 cleanup queue |
| `review_vote` | PK(review_id,customer_id)；同交易維護 helpful_count；不能投自己；可撤回 |
| `review_report` | UNIQUE(review_id,customer_id)；原因 SPAM／ABUSE／INAPPROPRIATE／OTHER；OPEN／DISMISS／HIDE；處理人僅內部保存 |
| `review_command` | PK(customer_id,request_id)，跨評價寫入共用顧客內空間；指紋核對 action／target／原版本／正規化內容；重播目前狀態，不復活墓碑 |
| `review_audit` | 評價域全域 requestId；actor／action／fingerprint／前後狀態與版本；員工改動與稽核同交易 |
| `customer_browsing` | PK(customer_id,product_id)，同商品更新最新時間；顧客鎖序列化後刪超出 50 筆的最舊紀錄 |
| `customer_personalization` | 每人一筆；未設定視為 true；關閉立即清除且停止記錄。用途僅最近瀏覽／推薦，P11 再檢視預設同意政策 |
| `product_affinity` | PK(product_id,other_id)，非自己且 score≥2；每日每商品一個短交易，原子替換該商品的來源 |

### 權限與安全

V39 最大權限為 406，V40 使用 407–413：reviews.list（GET /admin/reviews，admin_router `/admin/reviews`）、reviews.moderate、reviews.reply、reviews.reports.list、reviews.reports、reviews.detail、reviews.images.read。role 1 全部；role 2 只有 407、410、412、413 四個 GET。獨立 path／verb；詳情 UUID pattern 不會吃到其他路徑，合約測試逐一驗證 AntPathMatcher 唯一匹配。

顧客寫入：customer → product FOR SHARE → review；投票／檢舉：customer → review；員工：live actor/grant → review → report。`expectedVersion` 不符回 409。商品身分不可改，圖片／刪除先非鎖定讀 product hint，再依上述順序取得鎖。review_command／audit 唯一鍵衝突回 409 並回滾。所有 JSON command 在全域寬鬆 Jackson 下仍拒絕未知欄位；owner 只取 CustomerPrincipal。Cookie、CSRF 與 `/mobile/customer` Bearer 共用 allowlist，不新增 CSRF 豁免。

圖片沿用 ImageDecoder（PNG/JPEG、5 MB、4096 邊長、1600 萬像素、重新編碼去 metadata）、ImageObjectStore 私有 bucket、ImageCleanupService 獨立已提交 reservation。主交易鎖 queue 後 put，成功綁定才 unqueue；失敗保留 orphan。ImageMapper.referenced 增加 review image，避免刪掉有效引用。不是 SQL/S3 分散式原子交易。本人與員工可讀待審圖，公開圖僅 APPROVED＋上架非 AI 商品，全部 no-store，不公開 object key。

### 行事曆與推薦決策

- 日期區間以開始日含、結束日不含呈現；批次 arrival_to 轉 ICS DTEND 時加一日。期限從台北時間轉 UTC；DTSTAMP 為伺服器 UTC。UTF-8 75 octet 折行包含續行空白；CRLF；反斜線、逗號、分號、換行跳脫。
- RFC 5545 的 DATE 不支援只有月份。月份事件保留 JSON `month`＋`monthOnly=true`、start/end=null；ICS 使用 METHOD:PUBLISH 的無日期 VEVENT＋`X-FIGURA-RELEASE-MONTH` 與日期未定說明，不假造月初。部分行事曆客戶端可能略過無日期事件；精確日期確認後同一 UID 才帶 DTSTART。
- 私人 ICS 只附本人有效預購的預估到貨與 DUE 尾款期限，不含收件資料；`Cache-Control: private, no-store`；不發訂閱 token。
- 推薦優先 SAME_WORK → SAME_BRAND → SAME_CATEGORY → BOUGHT_TOGETHER，每來源最多 8，合併最多 12 且排自己／不可買。沿用 CatalogService 現貨可售量與可下單預購判斷；沒有 affinity 時省略。
- affinity 用 180 天 PAID 的 checkout_group_order，現貨／預購 UNION 去重，每群組每商品只算一次，排除已退款訂單；共購至少兩組。排程預設關閉，分頁讀商品；180 天彙總在不持有資源鎖時完成，再以每商品短交易替換最多八個關聯。來源與關聯商品的 FK 鎖按 ID 排序（來源 FOR UPDATE，其餘 FOR SHARE），避免多個 job 的反向等待。
- 熱銷用 OpsService 相同的 PAID 現貨／預購件數來源，30 天、排除退款，含模擬／綠界測試並附說明；新品依上架後 updated_at 排序；即將發售保留 60 天內月份精度資訊。
- 登入顧客開公開商品詳情會記錄；App 透過本人詳情入口取得相同公開商品資訊並記錄。關閉個人化後不記錄。**同角色推薦不做**，缺角色主檔，留待後續選擇性擴充。

### API 補充（路徑省略 /api）

公開：`GET /catalog/calendar|calendar.ics?from=YYYY-MM&months=1..6`、`GET /catalog/products/{id}/reviews?page=1`、`GET /catalog/products/{id}/recommendations`、`GET /catalog/home-sections`。商品詳情新增 `ratingSummary {average,stars,total}`；列表／搜尋不計分，欄位為 null。公開 review 有 displayName 遮罩、purchased、isDemo／demoLabel、商家回覆標籤，不回 owner／Email／訂單／員工姓名。

顧客以下路徑同時有 `/mobile/customer/...` Bearer 別名（圖片 URL 的 /customer 前綴亦可替換）：

- `GET /customer/reviews`、`PUT /customer/reviews/products/{productId}`：`{requestId,expectedVersion,rating,title,body}`；新增版本 0，編輯帶目前版本；回 `{id,status,version,replayed}`。
- `DELETE /customer/reviews/{id}`：`{requestId,expectedVersion}`；DELETE 圖片 `/images/{position}` 同 body。
- `POST /customer/reviews/{id}/images`：multipart `command` JSON `{requestId,expectedVersion}`、`file`；最多三張，成功重新審核。`GET` 本人圖片 `/images/{position}` 可在待審時預覽。
- `PUT /customer/reviews/{id}/vote`：`{requestId,expectedVersion,helpful}`；false 撤回。
- `POST /customer/reviews/{id}/reports`：`{requestId,expectedVersion,reason,note}`；第三筆 OPEN 同交易改 PENDING。
- `GET /customer/calendar.ics`（同公開篩選）；`GET|DELETE /customer/browsing`；`GET|PUT /customer/personalization`（PUT `{enabled}`）；`GET /customer/catalog/products/{id}`。

員工：`GET /admin/reviews?status=`、`GET /admin/reviews/{id}`（含圖與唯讀 audit）、`GET /admin/reviews/{id}/images/{position}`、`GET /admin/review-reports`；`POST /admin/reviews/{id}/moderation {requestId,expectedVersion,status}`；`PUT .../reply {requestId,expectedVersion,body}`；`POST .../reports/{reportId}/handle {requestId,expectedVersion,action}`（DISMISS／HIDE）。審核 APPROVED 前需將 OPEN 數處理到三筆以下。

### 驗證界線

新增純單元／合約測試 12 項：CalendarIcsTest（3）、ReviewMathTest（2）、RecommendationRulesTest（2）、ReviewContractTest（3）、ReviewDisabledTest（2）。整合 ReviewCommerceIntegrationTest（12，其中圖片另需 SHOP_IMAGES_INTEGRATION=true）與 ReviewDisabledIntegrationTest（1）已編譯，**本輪不執行**；需在明確隔離的全新 MySQL／Redis／圖片 bucket 驗證 V40、交易與權限。圖片測試生成 in-memory PNG，拒絕未標示 test／integration 的 bucket，僅刪除自己的 object keys。沒有部署、正式收款、App 真機或瀏覽器驗收證據。


## V45：顧客帳號安全（P11 Part A，未部署）

| 表 | 說明 |
| --- | --- |
| `customer_mfa` | 每顧客一列；`secret_enc`（AES-GCM，AAD 綁顧客）、`generation`（每次啟用換新，舊 challenge 失效）、`last_step`（防 TOTP 重用） |
| `customer_mfa_backup_code` | 備用碼 HMAC，`used_at` 標記一次性使用 |
| `customer_login_device` | PK(customer_id, realm `WEB|APP`, device_id)；first/last_seen、粗略 client_summary、遮罩 ip_masked；不存原始 UA／IP |
| `customer_security_event` | 只新增；kind 見契約 §11.4（含 Part B 會用到的 PRIVACY_EXPORT、DELETION_*） |
| `customer_security_command` | 顧客安全命令的 requestId 冪等（指紋為 HMAC，不含密碼或驗證碼原文）；session 撤銷記錄當下 jti 供重放 |

既有表調整（只放寬，不刪資料）：
- `customer_notification_channel`：類別 CHECK 加入 `SECURITY`；收件匣不可關閉的 CHECK 加入 `SECURITY`（以 V41 自動產生的約束名稱 drop 後重建）。
- `notification_outbox`：新增 `security_event_id`（FK）；「恰好一個 parent」CHECK 改為四選一。

## V46：個資與風險（P11 Part B，未部署）

| 表 | 說明 |
| --- | --- |
| `customer_marketing_consent` | 目前行銷同意（Email／推播），預設不同意 |
| `customer_marketing_consent_history` | 不可變歷史；request_id 為冪等鍵；來源 WEB／APP／ADMIN_IMPORT |
| `customer_privacy_export` | 匯出內容（≤5 MB）與到期時間；到期後內容清除、保留紀錄 |
| `customer_deletion_request` | 刪除申請；generated column 保證每顧客最多一筆進行中（REQUESTED／APPROVED） |
| `privacy_event` | 取消／核准／駁回／執行的稽核與 requestId 冪等 |
| `customer_retention` | 已執行刪除的顧客與法定保留到期日、保留資料匿名化時間 |
| `risk_rule`／`risk_rule_guard` | 規則（type、params JSON、BLOCK／REVIEW、公開訊息、版本）；guard 序列化員工寫入 |
| `risk_event` | REVIEW 命中紀錄；OPEN 時該訂單不能開始付款 |
| `risk_command` | 員工規則與審核命令的 requestId 冪等與稽核 |

權限 432–439：`privacy.read`、`privacy.read.detail`、`privacy.review`、`risk.read`、`risk.write`、`risk.write.update`、`risk.read.events`、`risk.review`；一般員工只有讀取。
