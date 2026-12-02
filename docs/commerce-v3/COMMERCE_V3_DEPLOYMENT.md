# Commerce V3 部署與回退方案（P15）

> 本文件是給作者與伺服器端操作者的計畫書。**撰寫者（本機 Claude／Codex）沒有、也不會合併 PR、部署或連線正式環境。** 每一步都需要作者確認後才執行。

## 1. 這次要上線的變更

| 類別 | 內容 | 受保護路徑？ |
| --- | --- | --- |
| API migration | V35–V46，共 12 個，**全部只新增**（新表、新欄位、新權限資料；V45 放寬通知相關 CHECK 並新增可為 NULL 的欄位） | **是**（`src/main/resources`）→ 需受控切換 |
| API 相依 | P12 `pom.xml` 新增 `spring-boot-starter-actuator`、`micrometer-registry-prometheus` | 否 |
| Web 相依 | P8 `@google/model-viewer`、`three`；P10 `vue-i18n`；P11 `npm audit fix`（只改 lockfile） | **是**（`package-lock.json`）→ 需受控切換 |
| Web 素材 | 未修改 `src/assets/`；新素材都在 `src/brand/` 或程式內 | 否 |
| App | `model_viewer_plus`、`intl` 等（`pubspec.yaml`／`pubspec.lock`）；Android minSdk 24 | App 另行發版，不走 Web／API CD |

### Migration 清單

| 版本 | 階段 | 內容 |
| --- | --- | --- |
| V35 | P1 | 促銷活動、優惠券 |
| V36 | P2 | 會員等級、點數、購物金 |
| V37 | P9 | 對帳、模擬發票、出貨批次 |
| V38 | P3 | 供應商、採購、多倉庫存 |
| V39 | P4 | 匯入匯出、報表 |
| V40 | P5 | 行事曆、評價、推薦 |
| V41 | P6 | 通知中心、推播裝置、第三方登入 |
| V42 | P7 | 本機 AI（索引、草稿、問答紀錄） |
| V43 | P8 | 3D 模型 |
| V44 | P10 | 商品／主檔譯文、參考匯率 |
| V45 | P11 | 顧客 MFA、登入裝置、安全事件 |
| V46 | P11 | 個資申請、行銷同意、風險規則 |

## 2. 合併策略（建議）

各 repo 的 PR 是一條「疊加」鏈（P1 → P2 → P9 → P3 → … → P14），每個 PR 的 base 是前一個分支。

**建議做法：每個 repo 建一個整合分支，一次受控切換。**
1. 作者在 GitHub 依序審閱各 PR（可只看 diff 摘要與測試結果）。
2. 從最後一個分支（API `feat/v3-sandbox` 之後的 `feat/v3-release`、Web `feat/v3-ux`、App `feat/v3-ux`）開一個指向 `main` 的整合 PR，標題註明「Commerce V3 整合（含 V35–V46）」。
3. 該 PR 的 `verify` CI 通過後，**先在伺服器做受控切換（§3），完成後才 merge**。merge 後 CD 會部署新映像。
4. 舊的分段 PR 以「已被整合 PR 包含」關閉，保留討論紀錄。

理由：Flyway 啟動時會一次套用所有待套用的 migration；分 12 次合併會需要 12 次受控切換，風險與工作量都更大。

## 3. 受控切換流程（伺服器端，需作者在場）

沿用 AGENTS.md 與先前 V40 等受控切換的既有程序，只是這次一次涵蓋 V35–V46 與 Web `package-lock.json`。**正式 migration 的套用與 CD 資料契約基準的更新，都使用作者既有的受控切換工具／程序**；不要讓新程式在一般 CD 中自行套用 migration。

1. **作者確認開始**，排定時段。
2. **暫停 CD**，並停止會寫入正式資料的背景工作（或維護模式），確認沒有新的寫入。
3. **備份**：在暫停寫入後做一致性完整備份（記錄檔名、大小、binlog 位置），確認備份可讀。
4. **建置演練映像**：PR 的 `verify` 不會發布映像（發布只在 main push 後），所以要從**作者核准的整合 PR 精確 commit SHA** 在伺服器或本機建置演練用映像，記錄 SHA 與映像 digest。
5. **隔離演練**（全部使用演練專用資源，不得連到任何正式服務）：
   - **資料庫**：使用作者既有的隔離還原程序；若沒有既定程序，使用**獨立的 MySQL instance／volume**。注意 `DemoMigrationGuard` 只允許 demo profile 對 `figura_shop_demo` 執行 migration，profile、庫名與 Flyway 設定必須先與作者確認，且確認連線目標不是正式庫。
   - **Redis**：使用**獨立的 Redis instance**（不可共用正式 Redis；顧客與員工 session、鎖定、一次性驗證都在 Redis，還原後的帳號 ID 與正式相同，共用會污染正式狀態）。
   - **物件儲存、Email、推播、OIDC 等可寫外部依賴**：使用演練專用設定或保持關閉。
   - 以演練映像、**全部新開關維持預設**啟動，確認 V35–V46 成功套用、`flyway_schema_history` 無失敗列。
   - 冒煙測試：首頁、商品列表／詳情、購物車、模擬結帳與付款、員工登入、訂單後台、管理埠 `/actuator/health`。
   - **回退演練**：以目前正式版映像對同一個已升級的隔離庫啟動，確認舊版可運作（此時尚未產生任何新功能資料）；再演練「還原備份」並計時。
6. **作者合併整合 PR** → 由 main push 發布正式映像；**核對發布映像的來源 SHA 與演練的 SHA 一致**。
7. **受控發布**：以作者的受控切換程序把 V35–V46 套用到正式庫、更新 CD 的資料契約／指紋基準、部署新映像，並驗證（§7 清單）。
8. **恢復 CD** 與背景工作。
9. 部署後 30 分鐘內監看：5xx 比例、p95 延遲、DB 連線池、錯誤日誌；必要時依 §6 處理。

## 4. 上線順序

1. **API**（開關全部維持預設）→ 確認健康。
2. **Web**（需 package-lock 受控切換；可與 API 同一次）→ 確認商店與後台可用。
3. **App** 另行打包發版（不影響 Web／API）；App 需要的 API 端點在 API 上線後即存在，舊版 App 不受影響。

## 5. 開關與建議啟用順序

上線時**全部維持預設**（登入失敗鎖定 `shop.security.login-lockout.enabled` 與舊版直接下單 `shop.checkout.legacy-direct.enabled` 預設開啟）。之後依需要逐項開啟，每開一項觀察一段時間：

| 建議順序 | 開關 | 說明 |
| --- | --- | --- |
| 1 | `shop.promotions.enabled`、`shop.loyalty.enabled` | 優惠與點數；開啟後若要回到舊版需先結束活動（見 SERVER_HANDOFF） |
| 2 | `shop.stock.enabled`、`shop.finance.enabled`、`shop.imports.enabled` | 後台營運功能 |
| 3 | `shop.reviews.enabled`、`shop.recommendations.job-enabled` | 評價、推薦 |
| 4 | `shop.i18n.enabled`、`shop.fx.enabled` | 多語系內容、參考匯率（需先輸入譯文與匯率） |
| 5 | `shop.customer-mfa.enabled`（需 `MFA_ENCRYPTION_KEY`）、`shop.security.login-alerts.enabled` | 顧客 MFA、新裝置提醒 |
| 6 | `shop.privacy.enabled` | **開啟前先規劃既有會員的行銷同意**（預設不同意，促銷 Email／推播會停止） |
| 7 | `shop.risk.enabled` | 先建立規則再開啟 |
| 8 | `shop.models.enabled`、`shop.models.write-enabled` | 3D 模型 |
| 9 | `shop.ai.*` | 需先在伺服器部署 Ollama 與模型（見 AI_DEPLOYMENT） |
| 10 | `shop.checkout.legacy-direct.enabled=false` | Web 新版上線、確認沒有舊頁面殘留的未確認下單後關閉：舊版直接下單／直接預購（原價、免運、不套優惠）不再建立新訂單，只允許重送既有操作 |
| — | `shop.security.login-ip-limit.enabled` | **先完成反向代理真實 IP 設定**才可開啟 |
| — | 各 `*.mock-enabled`、`*.worker-enabled` | 模擬功能與背景工作，依既有文件 |

外部服務（金流、發票、物流、Email、推播、OIDC）目前都是 Mock 或預設關閉；接真實服務屬另案，需作者申請帳號與憑證。

## 6. 回退方案

**重要：開關是在程式啟動時讀取的**（多數以建構子的 `@Value` 保存）。修改環境變數後必須**以新設定重建／重啟服務**才會生效，並確認新設定已載入（例如檢查相關端點回應）。

| 情況 | 做法 | 資料影響 |
| --- | --- | --- |
| 新功能有問題 | 關閉該功能的開關並**重啟服務** | 無 |
| 新版程式有問題、**尚未開啟任何新開關、也尚未產生新功能資料** | 部署前一版映像（舊程式可在新 schema 上運作，已在 §3 演練） | 無 |
| 已產生新功能的持久資料 | **不可回到 V3 前的版本**，只能關開關、修正後部署 V3 的修正版。下列狀態一旦存在，舊版程式會造成錯誤或安全問題： | — |
| ‧ 已有使用優惠或點數的交易 | 舊版退款金額比對不符（見 SERVER_HANDOFF） | |
| ‧ 已初始化多倉庫存（`shop.stock.enabled` 後） | 舊版付款只更新 `sku_inventory`、不寫多倉 ledger，造成帳實不一致 | |
| ‧ 已有顧客啟用 MFA | 舊版登入只驗密碼，**會繞過第二因素** | |
| ‧ 已有 OPEN 的風險審核、個資刪除申請、模型或譯文等 | 舊版不認得這些狀態 | |
| migration 或資料嚴重錯誤 | 暫停服務 → 還原 §3 的備份 → 部署舊映像 | **備份之後的資料會遺失**，需作者決定 |

另外：關閉開關**不會**移除已存在的狀態。已啟用 MFA 的顧客即使關閉 `shop.customer-mfa.enabled` 仍需第二因素；OPEN 的風險審核仍會擋付款；多倉 ledger 仍持續維護。

migration 都只新增，因此**不需要、也不應該**撰寫刪表的「down migration」。

## 7. 部署後驗收清單

- [ ] `flyway_schema_history` 最新為 V46，全部 success。
- [ ] 管理埠 `/actuator/health` 回 200；公開埠沒有 `/actuator`。
- [ ] 商店：首頁、列表、詳情、購物車、模擬結帳、會員頁、帳號安全頁。
- [ ] 後台：員工 MFA 登入、側欄分組、訂單、商品、庫存。
- [ ] 沙盒（若有）：reset 後 v2 摘要仍是 95／95／64／8，`v3` 欄位另行記錄。
- [ ] 監控：5xx < 1%、p95 合理、無連線池等待。

伺服器端操作者可直接使用 `SERVER_CLAUDE_PROMPT.md` 的提示詞。
