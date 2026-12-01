# Commerce V3 效能、監控與測試（P12）

## 1. 效能改善

### 1.1 商品列表 N+1 查詢（API）

**問題**：公開商品列表／搜尋（含 `/mobile` 別名、收藏、提醒用的 `publicViews`）每個商品各自查詢：商品本體、款式與庫存、開放中的預購批次、封面圖，以及品牌／分類／作品名稱各一次。一頁 24 件約需 170–220 個 SQL。

**改法**（`CatalogService.Prefetch`）：一頁只用固定數量的查詢。
- `CatalogMapper.findAll`：一次讀取該頁所有商品（依原排序重組）。
- `CatalogMapper.skusFor`：一次讀取所有款式與可售量。
- `CatalogMapper.openBatches`：以 `ROW_NUMBER() OVER (PARTITION BY product_id …)` 一次選出每個商品的代表預購批次，規則與單筆 `openBatch` 相同（有剩餘配額優先、再依截止時間）。
- `ImageMapper.covers`：一次讀取封面。
- 品牌／分類／作品名稱在同一次請求內快取（同頁商品常共用主檔）。
- 商品詳情頁維持單筆查詢（只有一件商品，沒有 N+1）。

### 1.2 實測數據（本機，非正式環境）

- **環境**：Windows 11 本機；API 以 `java -Xmx1g -jar` 執行、Hikari 連線池 20；隔離測試 MySQL 8／Redis（Docker `figura-prodtest-*`，資料庫 `figura_shop_demo`）。暫時把 240 件測試商品設為上架，測完已改回 ARCHIVED（`scripts/perf/perf-fixture.sh`）。
- **工具**：`scripts/perf/load-catalog.mjs`（本機無 k6，使用相同情境的 Node 版本；k6 腳本另附 `scripts/perf/k6-catalog.js`）。
- **負載**：20 個並發使用者、40 秒，隨機請求列表、排序列表、關鍵字搜尋、facet、行事曆、首頁區塊，並穿插商品詳情。只有公開唯讀端點。

| 路由 | P12 前 p50／p95／p99（ms） | P12 後 p50／p95／p99（ms） |
| --- | --- | --- |
| 商品列表（24 件） | 148.2 ／ 258.3 ／ 342.3 | **14.6 ／ 35.4 ／ 52.8** |
| 排序列表（24 件） | 149.3 ／ 268.7 ／ 354.9 | **16.0 ／ 36.8 ／ 54.3** |
| 關鍵字搜尋 | 7.8 ／ 14.9 ／ 19.8 | 7.7 ／ 21.3 ／ 33.9 |
| facet | 22.4 ／ 33.5 ／ 44.1 | 23.1 ／ 45.1 ／ 61.0 |
| 行事曆 | 8.7 ／ 15.4 ／ 21.0 | 8.5 ／ 23.7 ／ 33.7 |
| 首頁區塊 | 35.6 ／ 43.1 ／ 48.4 | 39.0 ／ 50.4 ／ 59.0 |
| 商品詳情 | 11.3 ／ 21.7 ／ 30.2 | 10.8 ／ 29.4 ／ 40.9 |
| **整體吞吐量** | **483.7 req/s**（19,402 次） | **1,161 req/s**（46,466 次） |
| 錯誤 | 0 | 0 |

**解讀**：
- 商品列表延遲降到約 1/10，所以同樣 20 個並發使用者在 40 秒內完成的請求多了 2.4 倍。
- 其他路由的 p95 稍微上升，是因為吞吐量變大、資料庫與 CPU 同時處理更多請求，不是那些路由變慢。這些數字是同一台開發機的單次量測，有一定誤差。
- 「關鍵字搜尋」的測試字詞在測試資料中命中很少，所以它比列表還快，不代表真實搜尋負載。
- **這不是正式環境容量評估**：正式機的 CPU、資料庫、網路與反向代理都不同，需在正式部署後另外量測（列在 CLOUD_LOCAL_FOLLOWUP）。

### 1.3 索引檢查

以 `EXPLAIN` 檢查熱門查詢，皆使用既有索引：
- 上架商品列表：`ix_catalog_status_created`（Backward index scan，不需排序）。
- 顧客待付款訂單、風險事件查詢（`ix_risk_event_order`，covering index）、通知未讀數（`recipient_ref`）。
- **待追蹤**：風險規則「共用收件地址」以建立時間區間掃描 `customer_order`／`preorder_order`，目前資料量下可接受；若啟用該規則且訂單量大，可在之後的 migration 加上 `created_at` 索引（本階段不新增 migration，避免再增加受控切換）。

### 1.4 Web 與 App

- **Web 入口 bundle**：員工後台頁面（登入、工作首頁、員工／角色／權限管理、個人資料）與員工 API client 原本被路由靜態載入，商店訪客也要下載（連帶 Element Plus 的部分程式）。改為延遲載入後，入口檔 850,229 → 596,181 bytes（gzip 295,579 → 202,474，**約 −31%**）。員工 API client 變成 108 KB 的獨立 chunk，只在進入後台時載入。
- **App**：商品卡片圖片以顯示尺寸解碼（`cacheWidth`），避免把最大 4096px 的原圖完整解碼到記憶體，長列表捲動更省記憶體。

## 2. 監控（Actuator＋Prometheus）

- 新增 `spring-boot-starter-actuator` 與 `micrometer-registry-prometheus`（版本由 Spring Boot 管理）。
- 預設值寫在程式（`ManagementDefaults`，因為 `src/main/resources` 是受保護路徑），環境變數可覆寫：
  - 管理埠 `MANAGEMENT_SERVER_PORT` 預設 **9091**，綁定 `MANAGEMENT_SERVER_ADDRESS` 預設 **127.0.0.1**。
  - 只公開 `health`（不顯示細節）與 `prometheus`；`env`、`beans` 等一律不公開。
  - 公開埠（8080）上沒有 actuator。若把管理埠設成與應用程式埠相同，Spring Boot 會因管理位址設定而拒絕啟動（不會在公開埠上暴露 actuator）；程式中的 `ManagementDefaults.isManagementRequest` 也不會放行同埠請求。
- 本機實測：`127.0.0.1:19091/actuator/health` 200、`/actuator/prometheus` 有 `http_server_requests` 等指標；公開埠的 `/actuator/prometheus` 回 404／401；`/actuator/env` 回 401。
- **Prometheus／Grafana（選用，不強制部署）**：
  - Prometheus 容器放在同一個內部 Docker 網路，API 設 `MANAGEMENT_SERVER_ADDRESS=0.0.0.0`，**不要 publish 9091**；scrape `http://api:9091/actuator/prometheus`，間隔 30s。
  - Grafana 匯入官方「Spring Boot 3.x Statistics」或「JVM (Micrometer)」儀表板，資料來源指向上述 Prometheus。
  - 建議告警：`http_server_requests_seconds` p95 > 1s 持續 5 分鐘、5xx 比例 > 1%、`hikaricp_connections_pending` > 0 持續 5 分鐘、JVM heap 使用 > 85%。

## 3. 測試與工具

- `scripts/perf/load-catalog.mjs`：無相依套件的負載測試；拒絕非 localhost／127.0.0.1 目標，且不跟隨轉址（`redirect: 'error'`）。
- `scripts/perf/k6-catalog.js`：同情境 k6 腳本（含 p95 < 800ms、錯誤率 < 1% 門檻）；同樣拒絕非本機目標，`maxRedirects: 0`。
- `scripts/perf/perf-fixture.sh`：只對隔離測試容器暫時上架／還原測試商品，記錄 id 以精確還原。
- 測試結果與已知不穩定測試見 `COMMERCE_V3_TEST_REPORT.md`。
