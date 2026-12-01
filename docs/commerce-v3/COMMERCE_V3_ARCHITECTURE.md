# Commerce V3 架構總覽

## 1. 系統組成

| 元件 | 技術 | 說明 |
| --- | --- | --- |
| API（figura-api） | Java 21、Spring Boot 3.2、MyBatis＋JdbcTemplate、Flyway | 商店、顧客、員工後台的唯一後端；context path `/figura`，API 在 `/api/...`，App 用 `/api/mobile/...` |
| Web（figura-web） | Vue 3、TypeScript、Vite、Pinia、vue-i18n | 同一個 SPA 內含商店（`/shop`）與員工後台（`/admin`）；後台頁面延遲載入 |
| App（figura-app） | Flutter、Riverpod、go_router、Dio | 顧客 App；Bearer token，與網站 Cookie 分開 |
| 資料庫 | MySQL 8 | 正式庫與 demo／沙盒庫完全分開；schema 只以新增 migration 演進 |
| 快取／限流／session | Redis | 員工與顧客 session、一次性驗證、限流計數 |
| 物件儲存 | SeaweedFS（S3 相容） | 商品圖、評價圖、3D 模型；私有 bucket，經 API 讀取 |
| 本機 AI（選用） | Ollama 相容服務 | 語意搜尋、政策問答、上架草稿；預設關閉，失敗時退回關鍵字 |
| 監控（選用） | Actuator＋Prometheus（＋Grafana） | 管理埠只綁 loopback／內網 |

## 2. 身分與權限

- **員工**：Cookie＋CSRF；強制 TOTP MFA；權限以 `permissions_backend`（URL＋method＋code）授與角色，寫入時在交易內「即時」重新核對授權（live grant），撤銷立即生效。
- **顧客**：網站 Cookie＋CSRF、App Bearer，Redis 各自的 session namespace；本人資料的 owner 一律取自已驗證的 Principal。V3 新增選用 TOTP MFA、登入鎖定、裝置管理。
- **公開端點**：逐一列在 `SecurityConfig`／`JwtAuthenticationFilter`，其他預設需登入。

## 3. 共通設計

| 模式 | 用法 |
| --- | --- |
| **requestId 冪等** | 所有寫入帶 UUID；同編號同內容重送回原結果，同編號不同內容回 409。前端在「結果未知」時凍結原編號與內容重試（Web `CommandLatch`、App `CommandLatch`／pending write）。 |
| **版本號（樂觀鎖）** | 可編輯的資料都有 `version`；`expectedVersion` 不符回 409，前端重讀後由使用者明確再操作。 |
| **固定鎖順序** | 員工寫入：actor／授權 → 主檔 guard → 商品 → 庫存／批次；顧客下單：customer → 主檔 → 商品／批次 → 訂單。新功能沿用，避免死鎖。 |
| **同交易稽核** | 狀態變更、版本、稽核紀錄在同一交易；稽核失敗整筆回滾。歷史不提供刪改 API。 |
| **功能開關** | 每個新功能都有開關，預設關閉（唯一例外：登入失敗鎖定預設開啟）。關閉時舊流程與回應不變。 |
| **Mock provider** | 金流、發票、物流、Email、推播、OIDC 都是介面＋Mock；接真實服務只需實作 provider 並由作者提供憑證。 |
| **只新增 migration** | 已套用的 migration 不改；新需求一律新版本；`src/main/resources` 是 CD 受保護路徑，需受控切換。 |

## 4. V3 各階段模組

| 階段 | 主要 API 類別 | Migration |
| --- | --- | --- |
| P1 促銷 | `PromotionService`、`PromotionEngine` | V35 |
| P2 會員 | `LoyaltyService`、`LoyaltyJob` | V36 |
| P9 財務 | `ReconciliationService`、`InvoiceService`、`FulfillmentBatchService` | V37 |
| P3 庫存採購 | `StockInventoryService`、`PurchasingService`、`WarehouseService` | V38 |
| P4 匯入匯出 | `ImportService`、`ImportWorker`、`CommerceExportService`、`CommerceReportService` | V39 |
| P5 探索 | `CalendarService`、`ReviewService`、`RecommendationService` | V40 |
| P6 通知 | `NotificationCenterService`、`PushDispatcher`、`OidcService` | V41 |
| P7 AI | `AiPublicService`、`AiAdminService`、`AiIndexJob`、`OllamaAiProvider` | V42 |
| P8 3D | `ProductModelService`、`GlbValidator` | V43 |
| P10 多語系 | `CatalogTranslationService`、`ExchangeRateService`、`SeoService` | V44 |
| P11 安全 | `CustomerMfaService`、`CustomerLoginLockoutService`、`CustomerAccountSecurityService`、`PrivacyService`、`RiskService` | V45、V46 |
| P12 效能 | `CatalogService.Prefetch`、`ManagementDefaults` | — |
| P14 沙盒 | `SandboxSeeder`（v2）、`SandboxSeederV3` | — |

## 5. 主要資料流

- **下單**：購物車／直接購買 → 價格與庫存在交易內重新計算 → 優惠計算（P1）→ 風險規則評估（P11，選用）→ 建立訂單與保留庫存 → 待付款 30 分鐘 → 模擬付款回呼（HMAC）→ 扣庫存、點數、發票（模擬）→ 出貨批次 → 送達／退貨。
- **商品讀取**：列表一次批次載入該頁資料（P12）→ 依語系逐欄位退回繁中（P10）→ 參考外幣只在前端換算顯示，交易一律 TWD。
- **通知**：業務事件在同交易寫 outbox（安全快照，不含個資）→ 背景工作派送到收件匣／Email（模擬）／推播（模擬），依通知偏好與行銷同意（P11）過濾。

## 6. 相關文件

`COMMERCE_V3_PLAN.md`（計畫）、`COMMERCE_V3_PROGRESS.md`（進度）、`COMMERCE_V3_API_CONTRACT.md`（API 契約）、`COMMERCE_V3_DATABASE.md`（資料表）、`COMMERCE_V3_SECURITY_REVIEW.md`、`COMMERCE_V3_PERFORMANCE.md`、`COMMERCE_V3_TEST_REPORT.md`、`COMMERCE_V3_DEPLOYMENT.md`、`SERVER_CLAUDE_PROMPT.md`、`../SANDBOX.md`。
