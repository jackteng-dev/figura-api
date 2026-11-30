# Commerce V3 資料庫變更

V1–V34 不修改。每個 migration 都放在受保護路徑 `src/main/resources/db/demo-migration`，需要作者受控切換：暫停 CD → 備份 → 隔離副本試套 → merge／發布 → 套用正式 → 恢復 CD。

## V35 促銷與優惠券

```mermaid
erDiagram
  promotion ||--o{ promotion_code : has
  promotion ||--o{ customer_coupon : issues
  promotion ||--o{ promotion_redemption : used_by
  promotion ||--o{ promotion_audit : audited
  customer ||--o{ customer_coupon : holds
  checkout_group ||--o{ promotion_redemption : applies
  customer_coupon |o--o| promotion_redemption : spent_in
  promotion_redemption ||--o{ order_discount_line : allocates
  order_discount_line }o--|| customer_order : "order_kind=STOCK"
  order_discount_line }o--|| preorder_order : "order_kind=PREORDER"
```

| 物件 | 類型 | 相容性 |
|---|---|---|
| `promotion`、`promotion_code`、`customer_coupon`、`promotion_redemption`、`order_discount_line`、`promotion_audit` | 新表 | 舊版程式不讀 |
| `checkout_group.discount_twd` | 新欄位 BIGINT NOT NULL DEFAULT 0 | 舊版寫入預設為 0 |
| `customer_order.discount_twd`＋`ck_order_discount` | 新欄位＋CHECK（0，或 1 到小計＋運費−1） | 舊版寫入 0，合法 |
| `preorder_order.discount_twd`＋`ck_preorder_order_discount` | 同上 | 同上 |
| `preorder_order`：刪除 `ck_preorder_order_terms`，新增 `ck_preorder_order_terms_v35` | CHECK 改寫：deposit＋balance＝小計＋運費−折扣 | discount=0 時與 V22 規則相同，舊資料與舊版寫入都合法 |
| `permissions_backend` 286–294、`role_permission` | 權限資料（INSERT） | 舊版不使用；**會寫入正式 DB 的權限表**，與 V30 的作法相同，PR 會註明 |

### 回退風險與部署順序

舊版程式（main）不認得折扣：付款與退款金額都用「小計＋運費」計算，也沒有使用紀錄的生命週期處理。只要正式環境出現含折扣的訂單，回退到舊版就不安全。這個風險由 Codex 審查指出。

因此新增促銷總開關 `shop.promotions.enabled`（環境變數 `SHOP_PROMOTIONS_ENABLED`），**預設關閉**。關閉時：
- 不計算折扣，也不能領券。
- 帶優惠碼的下單會回 409。
- 公開活動列表是空的。

結果是關閉期間不會產生任何含折扣的訂單（測試：`PromotionDisabledIntegrationTest`）。

部署分兩步：
1. 受控切換 V35，部署新版，**開關維持關閉**。這一版會正確處理折扣，成為之後的回退基準；回退到 main 只在這一步內安全。
2. 確認穩定後再設 `SHOP_PROMOTIONS_ENABLED=true`。之後只回退到第 1 步的版本，不再回到 main。

### 驗證

- **空 DB**：測試環境的 Flyway 套用 V1–V35，`PromotionIntegrationTest` 通過。
- **測試 DB 的事故（已處理）**：
  - V35 第一次在隔離測試 DB（figura-prodtest，本機）失敗：`customer_coupon.status` 欄位長度不足以放預設值 `AVAILABLE`。
  - MySQL 的 DDL 無法回滾，殘留了兩張表。
  - 已在該測試 DB 刪除殘留表與失敗的 history 列，修正 migration 後重新套用成功。
  - 正式與沙盒環境從未套用過失敗版本。
