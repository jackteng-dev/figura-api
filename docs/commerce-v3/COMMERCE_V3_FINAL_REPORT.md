# Commerce V3 最終報告

日期：2026-12-02。範圍：計畫 P1–P15 全部階段，涵蓋 API、Web、App 與文件。

## 1. 結論

- 15 個階段全部完成並開成 **draft PR**（API 13 個、Web 13 個、App 11 個，各自依階段疊加）。
- **沒有合併、沒有部署、沒有連線正式資料庫或伺服器。** 上線需作者依 `COMMERCE_V3_DEPLOYMENT.md` 做一次受控切換（V35–V46 與 Web `package-lock.json`）。
- 所有新功能都有開關，預設關閉（唯一例外：顧客登入失敗鎖定預設開啟）；上線時行為與目前正式版相同，再由作者逐項開啟。
- 每個階段都由 Codex CLI 做唯讀審查，提出的 P1／P2 全部修正並補回歸測試。

## 2. 各階段成果

| 階段 | 內容 | Migration |
| --- | --- | --- |
| P1 促銷 | 優惠活動、優惠碼、領券、結帳／退款整合 | V35 |
| P2 會員 | 等級、點數、購物金、生日／推薦、結帳折抵 | V36 |
| P3 庫存採購 | 供應商、採購、多倉庫存、盤點、庫齡報表 | V38 |
| P4 匯入匯出 | 4 類匯入、4 類匯出、6 種營運報表 | V39 |
| P5 探索 | 發售行事曆＋ICS、評價（審核、圖片、檢舉）、規則推薦、瀏覽紀錄 | V40 |
| P6 通知 | 通知中心、推播裝置（模擬）、第三方登入（OIDC，模擬供應商測試） | V41 |
| P7 本機 AI | 語意搜尋、政策問答、上架草稿、以圖搜圖、營運問答（皆可退回、預設關閉） | V42 |
| P8 3D／AR | GLB 模型上傳驗證、版本、權利確認、Web／App 3D 檢視與 AR | V43 |
| P9 財務 | 對帳、模擬電子發票、出貨批次 | V37 |
| P10 多語系 | 繁中／英文／日文介面、商品譯文退回、SEO hreflang、參考匯率 | V44 |
| P11 安全 | 顧客 MFA、登入鎖定、裝置管理、個資匯出／刪除、行銷同意、限購與風險審核、secret 掃描 | V45、V46 |
| P12 效能 | 列表批次載入（p50 148→15ms、吞吐 2.4 倍）、Actuator＋Prometheus、負載測試工具、Web 入口 −31% | — |
| P13 體驗 | 後台選單依任務分組、會員頁分區（Web／App） | — |
| P14 沙盒 | Seeder v3（示範優惠碼、點數、匯率），v2 驗收數字不變 | — |
| P15 交付 | 部署／回退方案、Server Claude 提示詞、架構、測試、安全、效能報告 | — |

## 3. 測試與審查

- API 完整測試 737 項：只剩 V3 前就存在的 2 項 `StaffAccessIntegrationTest` 錯誤。
- Web 90 項單元測試＋型別檢查與正式 build；App analyze 無問題、266 項測試通過。
- Secret 掃描三個 repo 皆 0 筆；Web 正式相依漏洞 0 筆。
- 本機負載測試：20 並發 40 秒、0 錯誤。
- 本機瀏覽器只實際看過會員頁與帳號安全頁；其餘未實測（見 TEST_REPORT §5）。
- P14／P15 的 Codex 審查（2 P1、6 P2）已修正：Seeder 只接手自己建立的示範活動；部署文件補上以作者既有程序套用正式 migration 與更新 CD 契約、從 PR SHA 建置演練映像、演練隔離 Redis、開關需重啟、產生新功能資料後不可退回 V3 前版本。

## 4. 需要作者處理

1. **審閱並合併**：建議以整合 PR 一次合併（`COMMERCE_V3_DEPLOYMENT.md` §2）。
2. **受控切換**：V35–V46（API `src/main/resources`）、Web `package-lock.json`；可交給伺服器端 Claude，提示詞在 `SERVER_CLAUDE_PROMPT.md`。
3. **開關**：依部署文件 §5 的順序逐項開啟；`shop.privacy.enabled` 與 `shop.security.login-ip-limit.enabled` 開啟前各有前置作業。
4. **人工驗收**：瀏覽器、Android／iOS 真機、AR、authenticator App；譯文需人工校對。
5. **外部服務**：金流、發票、物流、Email、推播、OIDC、AI 模型目前皆為 Mock 或關閉，接真實服務需作者申請帳號與憑證（不會產生費用前都不會啟用）。
6. **待追蹤**：vue-tsc 主版本升級（開發工具的 moderate 漏洞）、OSV-Scanner／Dependabot 啟用、共用地址風險規則的索引、`StaffAccessIntegrationTest` 既有錯誤。

## 5. 過程中的重要事件

- Codex 額度用完時改由 Claude 直接實作（P11 Part B 之後大多由 Claude 完成，Codex 恢復後做唯讀審查）。
- 曾發生已停止的 Codex runner 在背景自動重試、把進行中的檔案移到 `work/` 的情況；已終止並完整還原，未遺失任何程式，之後改為以程序層級確認 runner 已停止。

## 6. 文件索引

`COMMERCE_V3_PLAN.md`、`COMMERCE_V3_PROGRESS.md`、`COMMERCE_V3_ARCHITECTURE.md`、`COMMERCE_V3_API_CONTRACT.md`、`COMMERCE_V3_DATABASE.md`、`COMMERCE_V3_SECURITY_REVIEW.md`、`COMMERCE_V3_PERFORMANCE.md`、`COMMERCE_V3_TEST_REPORT.md`、`COMMERCE_V3_DEPLOYMENT.md`、`SERVER_CLAUDE_PROMPT.md`、`COMMERCE_V3_SERVER_HANDOFF.md`、`../SANDBOX.md`、`../CLOUD_LOCAL_FOLLOWUP.md`。
