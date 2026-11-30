# Commerce V3 伺服器部署交接（持續更新）

**狀態**：尚未部署。這份文件隨每個階段增補，最終版會附完整的 Server Claude 提示詞。

## 待部署項目

| 順序 | Repo／分支 | 內容 | 受保護路徑 | 部署前需要 |
|---|---|---|---|---|
| 1 | figura-api `feat/v3-promotions` | V35 促銷優惠券、權限 286–294 | `src/main/resources`（V35） | 受控切換：暫停 CD → 備份 → 隔離副本試套 V35 → merge／發布 → 套用正式 → 恢復 CD |
| 1 | figura-web `feat/v3-promotions` | 結帳優惠、優惠券中心、後台行銷活動 | 若 `package-lock.json` 未變動就不涉及 | 與 API 成對部署 |
| — | figura-app `feat/v3-promotions` | App 優惠券 | 無 | 合併到 main 後會自動建置 sandbox APK |

## 開關與環境變數

- `SHOP_IMPORTS_ENABLED`（`shop.imports.enabled`）：預設 false。上傳／確認／取消一律 404「匯入功能尚未啟用」，Worker 亦不寫入。匯入工作讀取、錯誤／範本下載、匯出與報表不受此開關影響。
- `SHOP_IMPORTS_WORKER_ENABLED`（`shop.imports.worker-enabled`）：預設 false。true 才建立 `ImportJob` 排程，每 5 秒取一個工作、最多執行 100 列；另需 imports.enabled=true。供應品項匯入還需 `SHOP_STOCK_ENABLED=true`；各業務開關、權限與狀態規則照舊。
  - V39 必須受控切換：暫停 CD → 備份 → 隔離副本試套／10 項新增整合測試 → merge／發布 → 套正式 → 恢復 CD。本輪 V39 未套用，沒有部署／資料庫驗收證據。
  - 初次部署兩個 imports 開關維持 false。確認 schema、權限及唯讀功能後再按需要啟用；不接受真實付款或繞過業務服務。
  - 停止排程不會取消工作；已認領的一批可繼續執行。取消工作只跳過未執行列，已完成列不回滾。中斷重啟後等 5 分鐘租期，以相同決定性業務 UUID 接續。
  - 回退前關閉兩個開關並等待執行中交易結束；匯入產生的業務資料不會自動回滾，仍須遵守 P1／P3 等原有回退基準。不要刪除工作／業務稽核。
  - XLSX 使用免費 Apache POI 5.4.1；無外部服務與檔案儲存設定。CSV 下載含 BOM／公式防護；訂單與報表不含收件個資，ECPay 一律列測試。

- `SHOP_PROMOTIONS_ENABLED`：預設 false。
  - 第 1 步部署時維持 false。
  - 確認穩定後才設為 true（理由見 `COMMERCE_V3_DATABASE.md`「回退風險與部署順序」）。
  - 沙盒可以直接設為 true。

- `SHOP_STOCK_ENABLED`（`shop.stock.enabled`）：預設 false，P3 多倉／採購／盤點寫入的總開關。
  - 第 1 步部署時維持 false；確認穩定後才設 true（理由見 `COMMERCE_V3_DATABASE.md` V38 節）。
  - 開過 true 之後，只能回退到含 P3 hooks 的版本。
- `SHOP_INVENTORY_DEFAULT_WAREHOUSE`：出貨倉代碼，預設 `MAIN`。

## 回退

- **開關為 false 期間**：可以回退到 main。
- **開過 true 之後**：
  - 只回退到 V3 第 1 步的版本，因為它會正確處理折扣。
  - 若一定要回到 main，必須先把活動全部 ENDED，並讓含折扣的待付款訂單逾期。
  - 已付款的含折扣訂單在 main 上無法退款（金額比對會不符），所以不建議回到 main。
