# 維護唯讀模式（第 B 項，CD hold 自動化前提）

目的：正式 Shop CD 部署時，資料指紋必須在部署前後相同。唯讀模式讓 API 在**不重啟、不寫 DB** 的情況下停止所有寫入：

- HTTP 寫入一律回 503；
- 所有排程工作都略過執行。

## 1. 開關

| 設定 | 預設 | 行為 |
| --- | --- | --- |
| `shop.maintenance.read-only.enabled` | `false` | `true`：啟動即唯讀，**沒有時限**，直到經管理埠關閉 |
| `SHOP_MAINTENANCE_READ_ONLY_AT_START` | `false` | `true`：新容器啟動即唯讀，`shop.maintenance.read-only.start-ttl-minutes`（預設 45）分鐘後自動解除；CD 驗證完成後經管理埠關閉 |
| `shop.maintenance.read-only.max-ttl-minutes` | `240` | 管理埠 `on` 可設定的最長 TTL |

- 狀態只在記憶體中：切換不重啟、不寫 DB；容器重建後依上表重新決定。
- 有時限的唯讀到期會自動解除並寫 WARN 日誌：`維護唯讀模式已逾時自動解除`。CD 中斷也不會讓網站一直唯讀。
- 每次開、關都寫 WARN 日誌（含來源 `CONFIG`／`STARTUP`／`MANAGEMENT`）。

## 2. 管理 API（只在管理埠）

管理埠沿用 P12 的保護方式：預設 `127.0.0.1:9091`，不經公開代理，以「請求到達的本機埠＝管理埠」判斷。公開埠上的同名路徑一律不存在（401／404）。

```bash
# 狀態（CD 輪詢）
curl -s http://127.0.0.1:9091/actuator/maintenance/status
# 開啟唯讀（TTL 必填，1–240 分鐘）
curl -s -X POST -H 'Content-Type: application/json' -d '{"mode":"on","ttlMinutes":45}' http://127.0.0.1:9091/actuator/maintenance/read-only
# 關閉
curl -s -X POST -H 'Content-Type: application/json' -d '{"mode":"off"}' http://127.0.0.1:9091/actuator/maintenance/read-only
```

- 不需要 CSRF；`mode` 錯誤或缺 TTL 時回 400。
- API 映像沒有 curl 時，可以：
  - 從同一個內部網路的容器呼叫，此時 API 要設 `MANAGEMENT_SERVER_ADDRESS=0.0.0.0`，而且**不 publish 9091**，與 Prometheus 相同；
  - 或用 JDK 內建工具。
- 若伺服器以環境變數覆寫了 `MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE`，必須加入 `maintenance`。

`status` 回應範例：

```json
{"readOnly":true,"source":"MANAGEMENT","since":"…","until":"…","remainingSeconds":2690,
 "activeWriteRequests":0,"runningJobs":0,"idle":true,
 "workers":{"OrderExpiryJob.run":{"running":false,"runningCount":0,"lastStartedAt":"…","lastFinishedAt":"…","lastSkippedAt":"…"}, …}}
```

- `idle`：沒有執行中的排程工作，也沒有進行中的寫入請求。開啟唯讀前就已開始的請求或工作會先跑完，CD 應等 `idle:true`，再取指紋。
- `workers`：列出全部 17 個排程工作，包括尚未執行過的。

## 3. 被擋下的 HTTP 請求

回應 `503`，帶 `Retry-After`（剩餘秒數，介於 30–3600；沒有時限時為 300）與 `Cache-Control: no-store`。內容：

```json
{"code":1,"errorCode":"MAINTENANCE_READ_ONLY","message":"系統維護中，暫停資料異動，請稍後再試","data":{"retryAfterSeconds":300}}
```

- 所有非 GET／HEAD／OPTIONS 請求都會被擋：登入、重新整理 token、登出、註冊、付款 callback、所有員工與顧客寫入、App `/api/mobile/*`。
- 會寫入的 GET 也會被擋：
  - `/api/customer/auth/oidc/{provider}/callback`（會寫登入、session 與登入紀錄）；
  - `/api/admin/exports/*.csv`、`/api/admin/reports/*.csv`（會寫 `export_audit`）；
  - `/api/customer/referral`、`/api/mobile/customer/referral`（第一次讀取時建立推薦碼）。
- 一般 GET（商品、訂單、後台列表）、`/api/auth/csrf` 和健康檢查都照常。
- 過濾器排在 Spring Security 之前，所以不會產生任何登入失敗計數或稽核。
- 判斷「唯讀」和「計入進行中請求」在同一把鎖內完成，與開啟唯讀互斥：`on` 回傳之後，不會再有請求或排程工作被放行；而開啟前已放行的，都會計入 `status`。
- 影響：access token 過期後，因為 refresh 被擋，使用者要等維護結束才能續用。

## 4. 排程工作（全部受同一開關控制）

所有 `@Scheduled` 方法都由 `SchedulingConfig` 包裝，唯讀時在執行前就略過，不需要逐一修改工作程式。新增的排程工作會自動受控；`MaintenanceModeTest` 掃描整個 classpath，要求 `MaintenanceMode.JOBS` 與實際的 `@Scheduled` 方法完全相同。

| 工作 | 寫入內容 |
| --- | --- |
| `AiIndexJob.runOnce` | AI 向量索引 |
| `DemoCustomerSeeder.heal` | 示範會員自我修復 |
| `FxAutoUpdater.scheduled` | 自動匯率 |
| `ImageCleanupService.run` | 圖片清理佇列（S3＋DB） |
| `ImportJob.run` | 匯入 worker |
| `LoyaltyJob.run` | 點數到期、會員等級 |
| `ModelCleanupService.run` | 3D 模型清理佇列 |
| `NotificationJob.run` | 通知 outbox |
| `OrderExpiryJob.run` | 現貨訂單逾時 |
| `PreorderExpiryJob.run` | 預購訂單逾時 |
| `PrivacyService.expireExports` | 個資匯出到期清除 |
| `PrivacyService.retentionJob` | 保存期限匿名化 |
| `ProductAlertJob.run` | 到貨／降價提醒 |
| `PushJob.run` | 推播 |
| `RecommendationService.run` | 推薦計算 |
| `SandboxDemoService.scheduledCleanup` | 沙盒 MFA 示範帳號清理 |
| `WarehouseReminderJob.run` | 寄倉到期提醒 |

啟動時的寫入：
- Flyway：唯讀啟動時**不執行 migrate**。改為只做 `validate`（核對 checksum、失敗或缺少的 migration），驗證失敗或還有待套用的 migration 時拒絕啟動（fail closed）。正式 migration 由伺服器以 figura-schema-premigrate 事先套用。
- `DemoAccountInitializer`：唯讀啟動時略過示範帳號建立，之後由 `DemoCustomerSeeder.heal` 補做。
- `--sandbox.seed.dir`：唯讀時拒絕執行（exit 3）。
- 這兩個啟動寫入和排程工作一樣登記在 `workers`（`DemoAccountInitializer.run`、`SandboxSeeder.execute`）：進入時與開啟唯讀互斥，並且計入執行中，直到交易完成才結束。所以啟動中途開啟唯讀時，`idle` 會等到它們結束。

關閉唯讀後，各工作在下一個排程週期照常執行，補做期間累積的工作（例如逾時訂單、通知）。

## 5. CD 使用順序（伺服器端）

1. 發現新 release → `POST read-only {"mode":"on","ttlMinutes":45}`；
2. 輪詢 `status` 直到 `idle:true`，而且連續兩次（間隔 30 秒）的表 CHECKSUM 相同；
3. 備份、取指紋；新容器以 `SHOP_MAINTENANCE_READ_ONLY_AT_START=true` 啟動，在唯讀狀態下比對指紋與健康檢查；
4. 通過後 `POST read-only {"mode":"off"}`；失敗時走既有 fallback（舊映像也以唯讀啟動）；
5. 安全網：TTL 到期自動解除；`homelab-alert` 偵測唯讀超過 50 分鐘就告警。

## 6. 測試

- `MaintenanceModeTest`（無 DB）：
  - TTL 到期、TTL 邊界、啟動模式；
  - 工作略過與執行中計數；
  - 寫入請求分類；
  - `JOBS` 與 classpath 掃描結果完全相同。
- `ManagementDefaultsTest`：只有管理埠的 `maintenance/status`、`maintenance/read-only` 不需登入。
- `MaintenanceIntegrationTest`（MySQL）：
  - 實際排程器執行的工作有經過唯讀保護；
  - 每個排程工作都在清單中，唯讀時只記錄略過、沒有開始；
  - 登入、註冊、購物車、付款 callback、OIDC callback、CSV 匯出、推薦碼都回 503，讀取 200；
  - 這些請求會寫入的資料表筆數不變。共用測試 DB 中，其他測試 context 的排程會寫入，所以不比對整個 schema 的 CHECKSUM；正式環境由 CD 比對；
  - 關閉後工作與寫入恢復。
- `DemoMigrationGuardTest`：唯讀啟動時不執行 migrate；有待套用 migration 就拒絕啟動。
- `MaintenanceManagementPortIntegrationTest`（實際 HTTP、隨機埠）：
  - 管理埠可以開、關、查狀態，TTL 驗證；
  - 公開埠沒有這個端點，也無法關閉唯讀；
  - 切換立即生效，不重啟。

## 7. 尚未包含

- Web／App 的「維護中」橫幅與停用送出：另開 Web、App PR。
- CD adapter 自動開關、Telegram 告警、`/var/lib/homelab-cd-audit` 紀錄：伺服器端。
- 狀態檔持久化（提示詞中的「可選」）：未實作。容器重建時改以 `SHOP_MAINTENANCE_READ_ONLY_AT_START` 決定。
