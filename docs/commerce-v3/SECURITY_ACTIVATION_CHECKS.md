# 安全相關開關：啟用前程式檢查結果（2026-12-08）

| 項目 | 結論 | 處理 |
|---|---|---|
| 舊會員行銷同意 | ✅ `PrivacyService.marketingAllowed`：沒有同意紀錄時，個資功能開啟即視為「不同意」；已記錄的選擇在開關關閉後仍有效 | 無須修改；開啟 `SHOP_PRIVACY_ENABLED` 後，舊會員的促銷 Email／推播會停止，直到會員自行同意 |
| 行銷與交易／安全通知分離 | ✅ 只有 `PROMOTION` 類別受同意限制（Email 與推播兩條路徑都有）；`ORDER`、`PREORDER`、`SECURITY` 等照常寄送 | 無 |
| 個資功能關閉 | ✅ 端點回 404。刪除申請不會改變登入狀態；已記錄的同意選擇照樣遵守；匯出檔清理只在開啟時執行 | 無 |
| **登入 IP 限流** | ⚠️ **原本有缺口**：用 TCP 對端位址。在反向代理後面，所有訪客都是同一個代理 IP，開啟後一定時間內第 100 次登入，就會讓全站顧客一起被鎖。好處是沒有信任 `X-Forwarded-For` | 新增 `ClientIp`：只有 TCP 對端屬於 `shop.security.client-ip.trusted-proxies`（預設 loopback）時，才採用 `shop.security.client-ip.header` 指定的**單一值** header（例如 `X-Real-IP`）；值必須是 IP 字面值，否則沿用對端位址。拒絕把 `X-Forwarded-For` 設為來源。登入限流、AI 限流、OIDC、登入紀錄都改用它。開啟限流但沒設 header 時，啟動會記一筆警告 |
| 關閉舊版直接下單 | ✅ 舊端點先比對 requestId 重送，再檢查開關：開關切換前送出的操作仍可重送與核對 | 無 |
| **舊版購物車下單** `POST /customer/orders` | ⚠️ **原本有缺口**：不受 `legacy-direct` 開關控制，且不計運費、不套優惠，關閉後仍可直接呼叫繞過運費 | 已納入同一個開關：關閉後新下單回 410，重送照常。新版 Web 只會用它重送舊版留下的未確認操作；App 不使用 |
| **App 直接預購** | ❌ **阻擋項**：App 的直接預購仍呼叫舊端點 `POST /mobile/customer/preorders`；設定 `legacy-direct=false` 後，App 直接預購會回 410 | App 需改走統一結帳 `POST checkout`，並帶 `direct.batchId`。此修改列在 App 的 PR；**合併並發布新版 App 之前，不要關閉 legacy-direct** |
| 購物車、現貨、預購、優惠、運費、點數、退款 | 已由既有整合測試覆蓋；全套結果見最終交接 | — |

## 登入 IP 限流的正確啟用方式

1. 確認實際的反向代理會用「自己看到的對端位址」覆寫一個單一值 header。nginx 例如 `proxy_set_header X-Real-IP $remote_addr;`；若前面還有 Cloudflare，要以 `real_ip_header CF-Connecting-IP` 搭配 Cloudflare IP 範圍還原，或只接受來自 Cloudflare 的連線後轉送 `CF-Connecting-IP`。
2. 設定 `SHOP_SECURITY_CLIENT_IP_HEADER=X-Real-IP`；代理不在本機時，再設定 `SHOP_SECURITY_CLIENT_IP_TRUSTED_PROXIES`。可以寫精確 IP，也可以寫 CIDR（IPv4／IPv6，例如 `172.16.0.0/12`），因為 gateway 每次被 CD 重建都可能換 IP。設定錯誤會讓啟動失敗，而不是悄悄信任所有人或沒有人：非 IP、前綴超出範圍、`/0`、主機位元不為 0（例如 `172.16.0.1/12`）都會擋下。
3. 從外部連線登入一次，在顧客「登入裝置」頁確認顯示的是外部 IP 的遮罩，而不是 127.0.0.x。
4. 確認無誤後，才開啟 `SHOP_SECURITY_LOGIN_IP_LIMIT_ENABLED=true`。

測試：`ClientIpTest`（9 項，含 CIDR 內外邊界、IPv6 範圍、IPv4-mapped、多個同名標頭、非法值、IPv6 寫法正規化成同一個 key、非法設定）、`LegacyDirectOrderDisabledIntegrationTest`（2 項，含切換前操作的重送）。

## 正式機的實際代理路徑（2026-12-15）

正式機的路徑是 tailscaled serve → 私人 Caddy → gateway nginx → api，所以要三層各自只信任上一層：

- Caddy 覆寫 `X-Real-IP {client_ip}`；
- gateway 只接受 172.16.0.0/12 對端的 `X-Real-IP`，並以 `$remote_addr` 覆寫後送給 API；
- API 設定 `shop.security.client-ip.header=X-Real-IP`、`trusted-proxies=172.16.0.0/12`。

部署順序、受保護路徑與 contract switch，見 figura-web `docs/REAL_CLIENT_IP.md`。重點：Caddy 改完之後，才能設定 API 的 header。
