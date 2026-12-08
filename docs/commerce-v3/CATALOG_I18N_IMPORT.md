# 商品／主檔英文與日文譯文：資料與匯入操作

## 交付內容

| 檔案 | 用途 |
|---|---|
| `tools/catalog_i18n.py` | 匯出原文、匯入譯文（只走 Figura API，不連 DB；Python 3 標準函式庫，不需安裝套件） |
| `tools/i18n/demo-catalog-glossary.json` | 95 件展示商品、5 個品牌、8 個作品、4 個分類的英文與日文名稱 |
| `tools/i18n/build_demo_translations.py` | 依「固定句型＋名稱表」產生譯文；高度與名稱直接取自中文原文，不經模型改寫 |
| `tools/i18n/demo-catalog-translations.json` | 產生好的譯文檔（95 件商品＋17 個主檔，en／ja），`review` 標記為 `CLAUDE_DRAFT` |
| `tools/i18n/test_catalog_i18n_local.py` | 本機隔離環境整合測試（只接受 loopback API 與 `figura_shop_demo`） |

### 譯文如何產生、為何不會改變事實

展示商品的中文說明全部使用同一個句型（`AI 生成概念圖｜展示商品 … 展示設定約高 N 公分，附展示底座 …`）。`build_demo_translations.py` 用正規表示式逐字比對原文：只有完全符合句型時才產生譯文；高度 N、商品名、作品、品牌、分類一律由原文和名稱表帶入；英文、日文句型由人工審定。只要商品說明被人改過，不再符合句型，該商品就不產生譯文並列入報告，不會用舊句型覆蓋。

「AI 生成／展示用」聲明在兩種語言都保留。名稱為虛構角色名，英文採意譯，日文保留漢字並在適當處加假名。

這批譯文沒有使用 AI 自動翻譯：句型和名稱由 Claude 撰寫，原文中的數字和事實只做複製。正式發布前請作者抽查（例如 10 件），確認後可把 `review` 改為 `REVIEWED`，匯入時加上 `--require-reviewed`。

## 比對規則（與 DB ID 無關）

- 商品：以目前中文 `title`、`description`、`specNote` 計算 SHA-256（`sourceSha`）比對。沙盒、正式機、每天重置後 ID 都不同，同一份檔案都能用。
- 主檔：以「類型＋中文名稱」完全一致比對。
- 原文改過（匯入前就已不同）：目標商品顯示 `NO_TRANSLATION`，檔案中的那一筆回報 `UNMATCHED_INPUT`，結束碼為 1。只有確定可以略過時，才加 `--allow-unmatched`。
- 匯入過程中原文被修改：每次寫入都帶 `expectedSourceSha256`（主檔帶 `expectedSourceName`），API 在鎖定該列後再比對一次，不一致就回 409 `SOURCE_CHANGED`，不會寫入。

## 安全與冪等

- 非 loopback 一律要求 HTTPS；拒絕任何重新導向，標頭不會被帶到其他網址。
- 帳號從 `FIGURA_STAFF_USERNAME` 讀取；密碼從 `FIGURA_STAFF_PASSWORD` 或互動輸入；TOTP 從 `FIGURA_STAFF_TOTP` 或互動輸入。工具不會印出或寫入報告。帳號需要 `i18n.write`、`i18n.write.masters` 權限，且已綁定 MFA。
- 預設是 dry-run，加 `--apply` 才會寫入。
- `expectedVersion` 每次都即時讀取；遇到 409 只回報，不會自動改用新版本重試。
- `requestId` 是 UUIDv5（目標＋語系＋內容＋版本）。中途斷線後重跑，送出的是同一個命令，不會重複寫入。
- 只要已存在譯文紀錄（版本 > 0，包含員工刻意清空的情況），且內容與檔案不同，就回報 `SKIP_EXISTING`，不覆蓋；確定要覆蓋時才加 `--overwrite-existing`。
- 寫入時發生傳輸錯誤、無法確定結果時，回報 `UNKNOWN` 並附上 requestId。用同一個指令重跑，會重送同一個命令，不會寫兩次。報告在每處理一個目標後、以及中途失敗時都會存檔。
- 結束碼：`SOURCE_CHANGED`、`CONFLICT`、`WRITE_FAILED`、`UNKNOWN`、`INVALID`、`READ_FAILED`、`NOT_REVIEWED`、`UNMATCHED_INPUT` 任一出現，或執行沒有完成時，為 1。`--locales` 只接受 `en`、`ja`。

## Server Claude 操作步驟（沙盒 → 正式）

1. **先在沙盒做**：`SHOP_I18N_ENABLED=true`，並建立有翻譯權限、已綁 MFA 的員工帳號（不要用公開的共用展示帳號）。
2. 確認原文仍符合句型：
   ```bash
   python3 tools/catalog_i18n.py export --base https://<host> --out /tmp/source.json
   python3 tools/i18n/build_demo_translations.py --source /tmp/source.json \
     --glossary tools/i18n/demo-catalog-glossary.json --out /tmp/translations.json
   ```
   結果應為 `products 95 … skipped 0`。若有 skipped，代表原文改過，先停下回報。
3. 試跑：
   ```bash
   FIGURA_STAFF_USERNAME=<員工> python3 tools/catalog_i18n.py import --base https://<host> \
     --file /tmp/translations.json --report /tmp/i18n-dryrun.json
   ```
   應看到 `WOULD_WRITE` 約 190 筆商品（95×2）、34 筆主檔（17×2），且沒有任何錯誤狀態。
4. 正式寫入：同一個指令加上 `--apply --report /tmp/i18n-apply.json`。再跑一次應全部是 `SAME`。
5. 抽查：`GET /api/catalog/products/<id>?locale=en`、`?locale=ja` 的 `contentLocale` 與 `translatedFields`；頁面 `/shop/products/<id>?lang=en`；`/api/seo/sitemap.xml` 含 `?lang=en|ja` 的 URL 與 hreflang。
6. 正式機重複 1–5。資料變更只寫 `product_translation`、`catalog_master_translation`、`catalog_translation_event`（附稽核，沒有刪除 API）。寫入前照例先備份 DB。
7. 回退：關閉 `SHOP_I18N_ENABLED`，公開端點立即恢復只回繁中。譯文資料保留，不需要刪除。

## 本機驗證結果（2026-12-08）

`test_catalog_i18n_local.py`：16/16 通過（Codex 複查修正後）。涵蓋員工 MFA 綁定、dry-run 只規劃不寫入、apply 寫入 en／ja、重跑結果為 SAME、員工手動修改不被覆蓋（SKIP_EXISTING）、中文原文改過時回報 SOURCE_CHANGED 且結束碼為 1、舊版本寫入回 409、公開 API 的 en／ja 回傳譯文與 `translatedFields`，最後封存測試商品。
