# Commerce V3 Phase 10：人工譯文與外幣參考價

權威契約：[API CONTRACT §10](COMMERCE_V3_API_CONTRACT.md)。分支 `feat/v3-i18n`，基於 P8 `4dcf604`；本輪不 commit／push／部署。V44 需作者受控切換。

## 內容與退回規則

- 權威內容是 `zh-Hant`。僅接受精確 `en`、`ja`；公開 locale 未給、未知、大小寫或格式不符都視為 zh-Hant。不讀 Cookie／Accept-Language。
- 人工輸入商品 title（120）、description（8000）、specNote（2000），品牌／作品／分類 name（100）；上限以 UTF-16 長度計。純文字、trim；null／空字串／全空白存 NULL。沒有機器或 AI 翻譯。
- 每欄獨立退回。translatedFields 使用商品欄位名 title／description／specNote／brand／category／work；specNote 仍在既有 specs.specNote。所有原本有內容的可翻譯欄位都使用譯文時 contentLocale 才為 en／ja；原本缺少的選填欄位不阻擋完整度。
- facet 的品牌／作品／分類值各附 contentLocale 與 translatedFields:["name"]；推薦卡片、行事曆各以其 title 判定。其他 facet 代碼與 UI 字串不翻譯。前端在退回時顯示「此內容尚未提供{語言}版本，以下為繁體中文」。
- 範圍：公開商品列表／關鍵字搜尋／詳情／facets、公開行事曆 JSON／ICS、推薦／首頁區塊與 mobile 別名；本人商品詳情與最近瀏覽也接受 locale。ICS 公開事件名稱可翻譯，個人訂單事件沿用原訂單快照。
- 關鍵字同時比對既有繁中 search_text 與**請求語系** title（LIKE，跳脫萬用字元）。不跨語系；既有價格／可售篩選與排序維持。AI 語意／圖片搜尋、索引、政策助手、草稿維持繁中。
- 不翻譯：POLICY／PAGE、交易、訂單、付款、退款、發票、通知及快照；不接受外幣價格寫入。前後台 UI 字串由 Web／App 資源檔管理。

## 操作者步驟

1. GET `/admin/products/{id}/translations` 或 `/admin/masters/{id}/translations` 先讀 en／ja；未建立回 null 欄位、version=0。
2. 人工翻譯並審核事實；PUT 到 `.../translations/en` 或 ja，帶新 UUID requestId、讀到的 expectedVersion 及譯文欄位。商品不用下架；不改原商品／主檔版本。
3. 回 `{translation,replayed}`。未知結果保留相同 UUID／內容重試；相同操作回**原結果快照**，即使後來再修改，也不回寫舊內容。改語系／目標／版本／內容或 actor 回 409。衝突後先重讀，明確編輯再送新 UUID。
4. 清空欄位以回復繁中，不提供刪除譯文／稽核 API。寫入鎖序：live actor/grant → master guard → product／master → translation；版本與 event 同交易，audit 失敗回滾。
5. 先在隔離環境開旗標核對列表、搜尋、facet、商品、推薦、行事曆與 SEO；人工審核完成後才安排正式啟用。

權限 426–431（精確 path／verb，無譯文新選單）：426 i18n.read、427 i18n.write（商品）；428 i18n.read.masters、429 i18n.write.masters（主檔）；430 fx.read（選單 `/admin/exchange-rates`）、431 fx.write。因權限 code 有 UNIQUE，兩組譯文路徑使用明確後綴。role 1 全部，role 2 僅 426／428／430；寫入重新核對 DB 授權，包括重播。

## SEO 與快取

- `/seo/head|body|meta` 接受 lang；也解析 X-Seo-Uri／path 裡的 `?lang=`，顯式 lang 優先。只有旗標開啟才啟用。
- 商品 title／description、正文與結構化資料使用相同本地化投影。head 附 `<html lang="...">`，meta 附 htmlLang、alternates 供 Web 導覽時套到 documentElement；Web SSI／SPA 須確保最外層 html 的 lang 同步。
- en／ja 商品僅在 **title 有譯文**時可索引，canonical 為 `?lang=en|ja`。其餘繁中退回頁 canonical 為繁中且 noindex,follow；政策正文額外標示「本頁僅提供繁體中文版本，以中文為準」。沒有翻譯的靜態頁只列繁中替代網址。
- hreflang 只列可索引的 zh-Hant／en／ja 與指向繁中的 x-default。sitemap 在開啟 i18n 時宣告 xmlns:xhtml，每個 URL 輸出相同 alternates；一次 JOIN 讀取商品與 en／ja title，在記憶體建立網址及替代語系，JDBC row callback 內不再查 DB。
- `/seo/sitemap.xml` 總 URL 數 ≤45,000 時維持單一 urlset，超過回 sitemapindex，連至 `/api/seo/sitemap-{n}.xml`（1 起算）。每頁最多 45,000 個 `<url>`，依實際輸出 URL 切頁，包含靜態頁／已發布政策頁／商品繁中及已翻 title 的 en／ja。固定頁在前、政策依 slug、商品依 id，商品不同語系可跨頁；不存在頁回 404。無論 i18n 是否開啟都不截斷商品數。清單在請求時讀取，商品發布／翻譯變更可能移動分頁邊界。
- nginx／CDN 須同時代理主檔及 `/api/seo/sitemap-*.xml` 至 API，不落入 SPA fallback；robots 維持提交主檔並允許分頁路徑。SecurityConfig 明確允許分頁 GET，JWT filter 已允許 `/api/seo/` GET。部署細節見 [SERVER_HANDOFF](COMMERCE_V3_SERVER_HANDOFF.md)。
- SEO 仍 public cache 五分鐘；代理快取 key 必須包含 path／lang 查詢與 SSI 原 URI。公開 API 不以隱含瀏覽器語言切換。

## 參考匯率

GET `/catalog/exchange-rates`／`/mobile/catalog/exchange-rates`：

```json
{"base":"TWD","rates":[{"currency":"USD","twdPerUnit":32.00000000,"effectiveAt":"2026-12-01T12:00:00+08:00","rateId":"uuid"}],"notice":"外幣金額僅供參考，依 {生效時間} 匯率換算，實際以新台幣結帳","rounding":{"USD":2,"JPY":0}}
```

TWD 固定 1，不需寫入；未設定幣別不回。前端依各 rate 的 effectiveAt 填入 notice 的 `{生效時間}`，隱藏缺匯率的選項。`amount=twdAmount/twdPerUnit`，HALF_UP，USD 2 位／JPY 0 位；顯示「約 US$12.34」「約 ¥1,234」。Java reference helper 只是可測的共用規則參考，沒有結帳／寫入流程使用它。

GET `/admin/exchange-rates?page=1&pageSize=20` 回 `{current,history:{items,page,pageSize,total}}`。歷史新到舊；每列記錄原值、新值、原因、actor、建立／生效時間與 `scheduled` boolean（生效時間晚於 DB 現在為 true）。POST／重播的 history 也含當時的 scheduled；它是動態投影，不改寫歷史。沒有修改／刪除 API。

POST `/admin/exchange-rates {requestId,currency,twdPerUnit,effectiveAt?,note,confirmLargeChange}`：

- USD／JPY；BigDecimal／DECIMAL(18,8)，正數且整數最多十位。依 §10.4 最多**六位有效小數**（尾零不算），另原輸入 scale 不可超過 8，不靜默四捨五入。
- 原因必填；effectiveAt 省略＝DB 現在，正規化台北時間、精度最多 microsecond，不接受 DB 年份範圍以外的時間。
- 公開與管理端 current 均選 **effective_at ≤ DB 現在的最大值**；同時間依 guard 內遞增 sequence_no（建立順序）、id 較後者優先。若只有未來列，該幣別暫不回 current；時間到後下一次讀取自動生效，不需 scheduler。服務每次操作取同一個 DB 現在作 current／scheduled／寫入界限判定，不混用 JVM 時鐘。
- 每幣別永久 guard FOR UPDATE 序列化。新 effectiveAt 不可早於**最新既有 effective_at**（包含 scheduled），否則 409；不可晚於 DB 現在＋30 天，否則 400。已有未來列時省略 effectiveAt 也會因時間倒退而被拒絕；更正須同時或較後，不能修改歷史。
- 相對新列之前的**最新 effective_at 匯率**（同時間按 sequence_no／id，包含 scheduled）絕對變化 **>20%** 需 confirmLargeChange=true，否則 409 LARGE_CHANGE_CONFIRM_REQUIRED；精確 20% 不需確認。稽核 previousTwdPerUnit 使用同一前值。
- 相同 UUID／actor／正規化內容回原 history，省略 effectiveAt 的重試不會重新計時；同 UUID 不同內容 409。不可變 exchange_rate 本身保存完整匯率稽核，不額外建立 audit 表。

## 開關、驗證與未完成

`shop.i18n.enabled`／`SHOP_I18N_ENABLED` 與 `shop.fx.enabled`／`SHOP_FX_ENABLED` 預設 false。前者關閉忽略 locale，既有公開回應不新增 contentLocale／translatedFields，SEO head／meta 維持原輸出，sitemap 不含本地化標記但仍支援完整分頁；後者關閉公開 rates=[]。管理員仍可維護內容／匯率，不受公開開關影響。不改 application.yml，預設值在 Java 注入點。

離線測試：I18nRulesTest、I18nContractTest、I18nExchangeRateTest、SeoI18nTest（含 45,000 邊界、三語跨頁、全部未翻譯商品、無逐商品查詢）。隔離 opt-in：I18nCommerceIntegrationTest、I18nDisabledIntegrationTest；SHOP_MYSQL_INTEGRATION=true，沿用 FinanceIntegrationSupport／ShopIntegrationSupport。匯率時間切換案例於可回滾 transaction 內設定 MySQL session timestamp，驗證未來值不提早成為 current、到點自動生效、scheduled 變化、相同時間取後建值與不可早於最新 scheduled；finally 還原 session 時鐘。MockMvc 查詢直接傳原文，不預先編碼。

本輪只離線編譯／單元與相關回歸；實際結果見 [HANDOFF](../HANDOFF.md)。DB／Redis 整合、V44 實際試套、人工翻譯品質、Web／App、真實匯率來源、瀏覽器 SEO／快取仍待作者驗收；沒有連接真匯率服務、外幣交易或部署。
