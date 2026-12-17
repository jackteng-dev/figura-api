# App 最低支援版本（第 I 項）

## 機制

- App 每個請求都帶 `X-App-Version-Code: <build number>`，也就是 `pubspec.yaml` 的 `+N`。
- `shop.app.min-version-code`（預設 0，關閉）大於 0 時，build number 低於此值的 App 呼叫任何 `/api/mobile/*`，都會得到：

```http
HTTP/1.1 426 Upgrade Required
Cache-Control: no-store

{"code":1,"errorCode":"APP_UPDATE_REQUIRED","message":"請更新 App 後再使用","data":{"minVersionCode":5,"updateUrl":"https://…"}}
```

- 支援此機制的 App 收到後，顯示全畫面「請更新 App 後再使用」，並列出 `updateUrl`（可選取複製）。這不算未確認的寫入，也不會登出。
- `GET /api/mobile/app-config`（公開）永遠回 `{minVersionCode, updateUrl}`，不受版本限制。
- 網站（`/api/*` 非 mobile）不受影響。

| 設定 | 預設 | 說明 |
| --- | --- | --- |
| `shop.app.min-version-code` | 0 | 0 為關閉；設為 N 時，build number 小於 N 的 App 會被要求更新 |
| `shop.app.update-url` | 空 | 只接受 https，例如 APK 下載頁；設定錯誤時 API 拒絕啟動 |
| `shop.app.require-version-header` | false | true 時，沒有帶版本標頭的請求（此機制之前的 App）也回 426 |

## 舊版 App（此機制之前的 build ≤ 4）

- 不會帶版本標頭，也無法顯示更新畫面；已安裝的舊版無法再修改。
- `shop.checkout.legacy-direct.enabled=false` 後，舊版的直接下單會得到 410，畫面顯示一般錯誤「連線失敗，請稍後重試」。不會閃退，但不會提示更新。
- 若設定 `require-version-header=true`，舊版所有 mobile 請求都會得到 426，同樣只顯示一般錯誤。請先確認使用者都已更新，或另外通知。
- 建議順序：
  1. 發佈新版 App（build ≥ 5，含此機制）；
  2. 等使用者更新；
  3. 再設定 `min-version-code`；
  4. 最後才考慮 `require-version-header`。
