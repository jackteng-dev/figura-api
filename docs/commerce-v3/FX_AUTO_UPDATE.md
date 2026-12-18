# 參考匯率：免費自動更新（選用）

付款、退款、財務記帳一律以 TWD 計算。USD／JPY 只用來在前台顯示參考價格，不收外幣。

## 來源評估（2026-12-08）

| 來源 | 費用／金鑰 | 授權 | 是否含 TWD | 結論 |
|---|---|---|---|---|
| 臺灣銀行牌告匯率 CSV | 免費 | 公開資訊 | 有 | 網站有機器人驗證頁（Challenge Validation）。伺服器自動抓取會被擋，也不應繞過，**不採用** |
| ExchangeRate-API Open Access（`open.er-api.com/v6/latest/TWD`） | 免費、免金鑰、不需信用卡 | 須標示來源；**條款禁止轉散布匯率**；每日更新 | 有 | **只作內部交叉核對**（第 D 項起） |
| fawazahmed0 exchange-api（jsDelivr） | 免費、免金鑰 | CC0 | 有 | **主要來源（公開顯示的匯率）**（第 D 項起） |

條款（第 D 項重新核對）：
- fawazahmed0 exchange-api：<https://github.com/fawazahmed0/exchange-api>（CC0-1.0，公眾領域），經 jsDelivr CDN 提供。可以自由轉載，所以**公開顯示的匯率一律以它為來源**（`shop.fx.auto.source` 預設 `currency-api`）。
- ExchangeRate-API Open Access：條款 <https://www.exchangerate-api.com/terms>、標示要求 <https://www.exchangerate-api.com/docs/free>。條款禁止轉散布匯率、禁止提供匯率的程式化存取，而本站公開 API 會顯示匯率。因此預設只把它當作**內部交叉核對**，數值不寫入、不公開。除非另行確認授權，不要把 `shop.fx.auto.source` 設為 `er-api`。
| ECB／Frankfurter | 免費 | ECB 公開 | 沒有 TWD | 不適用 |

兩個來源同日的實測差異約 0.06%（USD 32.988 對 33.008，JPY 0.20557 對 0.20541）。

## 連線主機（egress 白名單用）

預設設定下，API 只會以 HTTPS（443）連下列主機：

| 用途 | 主機 | 完整網址 |
| --- | --- | --- |
| 主要來源 currency-api | `cdn.jsdelivr.net` | `https://cdn.jsdelivr.net/npm/@fawazahmed0/currency-api@latest/v1/currencies/twd.json` |
| 主要來源的備援（jsDelivr 連不上時） | `latest.currency-api.pages.dev` | `https://latest.currency-api.pages.dev/v1/currencies/twd.json` |
| 交叉核對 ExchangeRate-API | `open.er-api.com` | `https://open.er-api.com/v6/latest/TWD` |

- 只有在**連不上**（逾時、連線錯誤、非 200）時才改用備援網址；回應了但格式錯誤時記為 `INVALID_DATA`，不改用備援網址。
- 2026-12-17 實測：三個預設網址都直接回 200，沒有重新導向。HTTP 客戶端會跟隨重新導向，但不會從 HTTPS 降級到 HTTP。若來源把請求導到清單外的主機，egress 會擋下，結果視為連不上，主要來源會再改試備援網址。
- 若以 `SHOP_FX_AUTO_SOURCE_URL`／`SHOP_FX_AUTO_CROSS_CHECK_URL`／`…_FALLBACK_URL` 改了網址，白名單也要跟著調整。

## 運作方式

- `FxAutoUpdater` 依 `shop.fx.auto.cron` 排程（預設台北時間每天 09:40）。`shop.fx.enabled` 與 `shop.fx.auto.enabled` **都為 true** 才會執行。
- 抓取：整體逾時 10 秒、最多重試 3 次（2 秒、4 秒退避）、回應上限 512 KiB。只接受 HTTPS（測試用的 loopback 例外）。
- 換算：來源給的是「每 1 TWD 等於多少外幣」，取倒數後四捨五入到 6 位小數，符合既有匯率合約。數值另有合理範圍檢查（USD 10–100、JPY 0.05–1），避免基準幣別弄反造成錯誤。
- **以下情況不寫入，原匯率繼續有效**：
  - 抓取失敗（`FETCH_FAILED`）。
  - 資料時間超過 `max-age`，預設 48 小時（`STALE`）。
  - 與交叉核對來源差異超過 2%（`CROSS_CHECK_MISMATCH`）。
  - 與目前匯率差異超過 `max-change`，預設 5%（`LARGE_CHANGE_REVIEW`）。這種情況留給員工在 `/admin/exchange-rates` 以既有的「大幅變動確認」手動設定。
  - 已有員工預排、尚未生效的匯率：自動更新不會插在它前面。
  - **手動匯率優先**（第 D 項）：目前生效的是員工輸入的匯率時，自動更新不會取代它（`MANUAL_HOLD`）。`manual-hold` 預設 `forever`（永遠）；設為一段時間（例如 `7d`）時，手動匯率生效超過該時間後，自動更新才會恢復。
  - 偏差檢查在保留判斷之前，所以即使是保留中的幣別，與目前匯率差異超過 `max-change` 仍會回報 `LARGE_CHANGE_REVIEW` 並告警。
  - 來源或交叉核對來源**回應了但格式錯誤**（JSON 解析失敗、回應超過 512 KiB、缺幣別、基準幣別不對、數值或時間超出範圍、沒有資料時間）時，記為 `INVALID_DATA` 並告警，不重試、不寫入；只有**連不上**交叉核對來源時，才依 `cross-check-required` 決定是否略過。
- **告警**：`FETCH_FAILED`、`STALE`、`CROSS_CHECK_MISMATCH`、`LARGE_CHANGE_REVIEW`、`INVALID_DATA`、`NO_ACTOR` 會以 WARN 記錄固定標記 `FX_AUTO_ALERT outcome=…`，供伺服器的 `homelab-alert` 比對（例如連續 24 小時 `FETCH_FAILED` 就告警）。`APPLIED`、`UNCHANGED`、`MANUAL_HOLD` 只記 INFO。
- **連線**：正式後端沒有外網。伺服器以 SNI 白名單 egress 提供來源主機（`open.er-api.com`、`cdn.jsdelivr.net`），API 照常以 HTTPS 連原網址，不需要 proxy 設定；只需要來源網址可以設定（`source-url`）。
- 寫入走既有的 `exchange_rate`（不可修改，本身就是稽核）：
  - 同一個 guard row 鎖。
  - `requestId` 是 UUIDv3（來源＋幣別＋資料時間＋數值）。重啟或多台同時執行，也只會寫入一次。
  - `created_by` 是 `shop.fx.auto.actor-username` 指定的員工紀錄。
  - `note` 格式為 `自動更新｜來源 ExchangeRate-API (https://www.exchangerate-api.com)｜資料時間 …｜交叉核對 … 差異 …`。
- 員工手動輸入的原因不能以「自動更新｜來源」開頭（回 400），避免冒充來源。

## 對外顯示

- `GET /api/catalog/exchange-rates`：每筆多了 `source` 與 `sourceUrl`。自動更新的資料是來源名稱與網址；人工設定的是 `MANUAL`，`sourceUrl` 為 null。員工輸入的原因（note）不會公開。
- `GET /api/admin/exchange-rates`：多了 `auto` 區塊，包含是否啟用、來源、交叉核對來源、變動門檻、排程，以及這個執行個體最近一次的結果。不含網址或帳號。
- 前台已顯示「外幣金額僅供參考，依 {生效時間} 匯率換算，實際以新台幣結帳」。Web 與 App 顯示「來源」欄位的介面調整列在交接待辦。

## 設定

| 變數 | 預設 | 說明 |
|---|---|---|
| `SHOP_FX_AUTO_ENABLED` | false | 需同時開啟 `SHOP_FX_ENABLED` |
| `SHOP_FX_AUTO_SOURCE` | `currency-api` | `currency-api`（CC0，預設）或 `er-api`（條款限制轉散布，見上） |
| `SHOP_FX_AUTO_SOURCE_URL` | 依來源的預設網址 | 只接受 HTTPS；舊名稱 `SHOP_FX_AUTO_URL` 仍可用，兩者都設時以 `SOURCE_URL` 為準 |
| `SHOP_FX_AUTO_MANUAL_HOLD` | `forever` | 目前的手動匯率不會被自動更新取代；設為一段時間（例如 `7d`）時，超過後才恢復自動更新；`0s` 代表不保留 |
| `SHOP_FX_AUTO_FALLBACK_URL` | currency-api：`https://latest.currency-api.pages.dev/v1/currencies/twd.json`；er-api：無 | 主要來源連不上時改用；設為空字串關閉 |
| `SHOP_FX_AUTO_CROSS_CHECK_FALLBACK_URL` | 同上規則（依交叉核對來源） | 交叉核對來源連不上時改用；設為空字串關閉 |
| `SHOP_FX_AUTO_ALLOW_LOOPBACK_HTTP` | false | 只給測試使用：允許以 HTTP 連 `127.0.0.1`／`localhost` 的假來源。正式機不要設定 |
| `SHOP_FX_AUTO_CROSS_CHECK_SOURCE` | 另一個來源 | 設為空字串可關閉交叉核對 |
| `SHOP_FX_AUTO_CROSS_CHECK_REQUIRED` | false | true 時交叉核對來源抓不到也不寫入 |
| `SHOP_FX_AUTO_CROSS_CHECK_TOLERANCE` | 0.02 | 兩個來源的容許差異 |
| `SHOP_FX_AUTO_MAX_CHANGE` | 0.05 | 單次自動變動上限 |
| `SHOP_FX_AUTO_MAX_AGE` | 48h | 來源資料最久可接受多舊 |
| `SHOP_FX_AUTO_CRON` | `0 40 9 * * *`（台北時間） | 設為 `-` 停用排程 |
| `SHOP_FX_AUTO_ACTOR_USERNAME` | 空 | **必填**。建議建立一個沒有任何角色的員工紀錄（例如 `fx_auto`），它無法登入，只用來在稽核中代表自動更新 |
| `SHOP_FX_AUTO_TIMEOUT`、`SHOP_FX_AUTO_ATTEMPTS` | 10s、3 | 逾時與重試次數 |

沒有新增 Flyway migration，也沒有新增 API 路徑或權限碼。

## 啟用步驟（Server Claude）

1. 決定基準：
   - **不要**先以人工設定基準匯率：手動匯率預設永遠優先，自動更新會一直回報 `MANUAL_HOLD`。第一次自動寫入沒有前值可比，但仍有兩個來源的交叉核對（預設 2%）與合理範圍檢查。
   - 若已經有人工匯率，又想交給自動更新，把 `SHOP_FX_AUTO_MANUAL_HOLD` 設為一段時間（例如 `1d`）；之後員工再輸入的匯率，也只會在這段時間內優先。
2. 建立 `fx_auto` 員工紀錄：不指派角色，密碼設為隨機值且不保存。
3. 先在沙盒設定 `SHOP_FX_AUTO_ENABLED=true`、`SHOP_FX_AUTO_ACTOR_USERNAME=fx_auto`，重啟後到 `/admin/exchange-rates` 看 `auto.lastRun`。預設排程每天執行一次；要立即驗證，可暫時把 `SHOP_FX_AUTO_CRON` 設為幾分鐘後的時間，觀察後再改回來。
4. 確認寫入的是 `APPLIED` 或 `UNCHANGED`、公開 API 的 `source` 欄位正確，再到正式機重複。
5. 回退：把 `SHOP_FX_AUTO_ENABLED` 設回 false。已寫入的匯率保留；需要時由員工輸入新的匯率。

## 測試

- `FxAutoUpdaterTest`：兩種來源的解析與換算精度、錯誤或基準弄反的資料、資料時間在未來、來源標籤只從自動前綴解析。
- `FxAutoUpdaterIntegrationTest`（隔離 DB，兩個來源都是 loopback 假服務）：
  - 在容許範圍內會寫入，且重跑不重複寫入。
  - `created_by`、`note`、公開 `source` 正確，員工的原因文字不會公開。
  - 管理端的 `auto` 狀態不含網址。
  - 大幅變動時只寫入正常的幣別。
  - 兩個來源不一致、資料過舊、服務 503（確認有重試）、數值不合理時都不寫入。
