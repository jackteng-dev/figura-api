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

依 AGENTS.md 既有流程，只是這次一次涵蓋 V35–V46：

1. **暫停 CD**（避免切換期間自動部署）。
2. **備份**正式資料庫（完整 dump＋binlog 位置），並確認備份可讀。
3. **隔離演練**：
   - 把備份還原到隔離資料庫（不可是正式庫）。
   - 以新映像、**所有新開關維持預設**（見 §5）啟動，確認 Flyway 成功套用 V35–V46、`flyway_schema_history` 無失敗列。
   - 跑冒煙測試：首頁、商品列表／詳情、加入購物車、模擬結帳與付款、員工登入、訂單後台、`/actuator/health`（管理埠）。
   - **回退演練**：以舊映像對同一個已升級的隔離庫啟動，確認舊版仍可運作（migration 只新增，應可運作）；再演練「還原備份」流程並計時。
4. 演練全部通過後：合併整合 PR → 恢復 CD → 觀察新映像部署。
5. 部署後 30 分鐘內監看：5xx 比例、p95 延遲、DB 連線池、錯誤日誌；必要時依 §6 回退。

## 4. 上線順序

1. **API**（開關全部維持預設）→ 確認健康。
2. **Web**（需 package-lock 受控切換；可與 API 同一次）→ 確認商店與後台可用。
3. **App** 另行打包發版（不影響 Web／API）；App 需要的 API 端點在 API 上線後即存在，舊版 App 不受影響。

## 5. 開關與建議啟用順序

上線時**全部維持預設**（只有登入失敗鎖定 `shop.security.login-lockout.enabled` 預設開啟）。之後依需要逐項開啟，每開一項觀察一段時間：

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
| — | `shop.security.login-ip-limit.enabled` | **先完成反向代理真實 IP 設定**才可開啟 |
| — | 各 `*.mock-enabled`、`*.worker-enabled` | 模擬功能與背景工作，依既有文件 |

外部服務（金流、發票、物流、Email、推播、OIDC）目前都是 Mock 或預設關閉；接真實服務屬另案，需作者申請帳號與憑證。

## 6. 回退方案

| 情況 | 做法 | 資料影響 |
| --- | --- | --- |
| 新功能有問題 | **關閉該功能的開關**（不需重新部署） | 無 |
| 新版程式有問題、尚未開啟任何新開關 | 部署前一版映像（舊程式可在新 schema 上運作，已演練） | 無 |
| 已開啟促銷／點數等且有交易使用 | **不建議回到舊版**；改為關閉開關、修正後再部署。若必須回退，先結束活動、讓含折扣的待付款訂單逾期（見 SERVER_HANDOFF） | 已發生的交易保留 |
| migration 或資料嚴重錯誤 | 暫停服務 → 還原 §3 的備份 → 部署舊映像 | **備份之後的資料會遺失**，需作者決定 |

migration 都只新增，因此**不需要、也不應該**撰寫刪表的「down migration」。

## 7. 部署後驗收清單

- [ ] `flyway_schema_history` 最新為 V46，全部 success。
- [ ] 管理埠 `/actuator/health` 回 200；公開埠沒有 `/actuator`。
- [ ] 商店：首頁、列表、詳情、購物車、模擬結帳、會員頁、帳號安全頁。
- [ ] 後台：員工 MFA 登入、側欄分組、訂單、商品、庫存。
- [ ] 沙盒（若有）：reset 後 v2 摘要仍是 95／95／64／8，`v3` 欄位另行記錄。
- [ ] 監控：5xx < 1%、p95 合理、無連線池等待。

伺服器端操作者可直接使用 `SERVER_CLAUDE_PROMPT.md` 的提示詞。
