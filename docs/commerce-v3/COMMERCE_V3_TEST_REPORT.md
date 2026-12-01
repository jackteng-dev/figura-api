# Commerce V3 測試報告

更新：2026-12-02（P14 完成時）。只記錄實際執行過的結果；沒有執行的項目明列在「未驗證」。

## 1. 測試環境

- API：Java 21、Spring Boot 3.2、Maven 離線建置；整合測試使用本機隔離的 MySQL 8／Redis／SeaweedFS 容器（`figura-prodtest-*`，資料庫 `figura_shop_demo`），以 `SHOP_MYSQL_INTEGRATION=true`、`SHOP_REDIS_INTEGRATION=true` 啟用。**不連正式資料庫**。
- Web：Vue 3＋TypeScript；`npm test`（Node 內建 test runner，只測純函式）＋`npm run build`（含型別檢查）。
- App：Flutter；`dart format`、`flutter analyze --no-pub`、`flutter test --no-pub`。
- 審查：每個階段完成後由 Codex CLI 唯讀審查一次，發現的 P1／P2 都已修正並補回歸測試（各階段 PR 說明有明細）。

## 2. 最新結果

| 項目 | 結果 |
| --- | --- |
| API 完整 `mvn -o package`（`feat/v3-sandbox`，含 P1–P14，並啟用圖片／SeaweedFS 整合測試） | 737 項：通過 733、略過 2、**錯誤 2**（既有，見 §3） |
| Web `npm test` | 90 項全部通過（`feat/v3-ux`） |
| Web `npm run build` | 通過 |
| App `flutter analyze` | 無問題 |
| App `flutter test` | 266 通過、2 略過（`feat/v3-ux`） |
| Secret 掃描（`scripts/security/scan-secrets.py`） | API／Web／App 皆 0 筆；以植入的假私鑰、設定檔密碼、字串金鑰、Base64 金鑰驗證過可偵測 |
| Web 正式相依 `npm audit --omit=dev` | 0 筆 |
| 本機負載測試（P12） | 20 並發 40 秒、0 錯誤；數字見 `COMMERCE_V3_PERFORMANCE.md` |

## 3. 已知失敗與不穩定測試

- `StaffAccessIntegrationTest`（2 項錯誤）：**V3 開始前就存在**，與 V3 變更無關（測試依賴的員工資料在共用測試庫中被其他測試狀態影響，`NoSuchElement`）。V3 各階段的完整測試都只剩這 2 項。
- `InventoryIntegrationTest.globalRequestIdCollisionRollsBackOtherSkuAndCannotCrossActor`：P12 完整測試中一次失敗（員工登入回 500），**單獨重跑通過，P14 完整測試也通過**。研判為完整測試期間員工 MFA 驗證碼時間窗重複使用造成的不穩定，與 P12 改動無關；列為待追蹤的不穩定測試。

## 4. 本機瀏覽器實際操作（P13）

以本機 API＋隔離測試資料庫＋Web 正式 build 的預覽，新註冊一個測試會員後實際操作：註冊、登入、會員頁（新的分區版面，桌機與 375px 手機寬度皆無水平捲動）、帳號安全頁（顯示功能未開放、登入裝置清單與 IP 遮罩正確）。其他頁面仍未在瀏覽器實測。

## 5. 未驗證（需要真實環境或人工）

- 瀏覽器實際操作（除 §4 外，各階段 Web 頁面只做到型別檢查與純函式測試；員工後台因需 MFA 未實測）。
- Android／iOS 真機、AR、推播、authenticator App。
- 真實金流、電子發票、物流、Email、OIDC 供應商（目前都是 Mock 或預設關閉）。
- 本機 AI 模型（Ollama）實際模型品質。
- 正式環境的效能與容量（P12 數字只代表開發機）。
- 所有新 migration（V35–V46）在正式資料庫的受控切換與回退演練。

詳細清單與續作方式見 `docs/CLOUD_LOCAL_FOLLOWUP.md`。
