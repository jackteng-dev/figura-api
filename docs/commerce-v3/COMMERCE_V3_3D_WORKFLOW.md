# Commerce V3：商品 GLB 準備與審核

契約以 `COMMERCE_V3_API_CONTRACT.md` §9 為準。API 不製作模型、不提供掃描或 AI 生成功能。五張商品圖庫仍是圖片，不能標示為 3D 或「360 度實拍」。

## 免費本機製作與匯出

可用 Blender 編輯與匯出，先保留原始專案，再建立網頁用副本。[Blender glTF 匯出手冊](https://docs.blender.org/manual/en/5.2/addons/scene_gltf2.html) 說明 GLB 與 Draco 選項；各版本面板位置可能不同。

1. 本機核對模型正反面、法線、UV、材質與透明效果，移除不需要的物件、燈光、攝影機及動畫。
2. 場景用 Metric、Unit Scale 1，以公尺建模。例如 20 公分高的商品高度為 0.20 m。套用適當物件縮放後，重新匯入 GLB 核對尺寸、原點與朝向，不能只看畫面縮放。
3. 使用 glTF 可匯出的材質，必要時先烘焙紋理。匯出格式選 glTF Binary（`.glb`），將 PNG／JPEG 圖片嵌入同一檔案；不要使用外部 `.bin`／圖片或 data URI。
4. 關閉 Draco／mesh compression；其他最佳化工具也不得加入 meshopt、BasisU／KTX2。API 拒絕 `KHR_draco_mesh_compression`、`EXT_meshopt_compression`、`KHR_texture_basisu`。
5. 匯出後重新匯入本機檢查，保留匯出版本與授權證據。上傳只建立 DRAFT，不會自動公開。

只接受 `GlbValidator` 列出的官方 `KHR_materials_*`、`KHR_materials_variants`、`KHR_texture_transform`、`KHR_mesh_quantization`；未知擴充拒絕。不是名稱以 `KHR_materials_` 開頭就一定接受。

## 大小與複雜度預算

| 項目 | API 硬上限 |
|---|---|
| GLB／JSON chunk | 預設 15 MiB（15,728,640 bytes）／1 MiB |
| nodes／meshes／materials | 2,000／500／200 |
| images／animations | 16／50 |
| 每 accessor／全檔 decoded bytes | 32 MiB／64 MiB，所有 accessor 均計入 |
| sparse 元素 | 全檔合計 ≤2,000,000，先檢查預算再掃描 |
| 三角形／頂點 | 500,000／1,000,000，依 primitive accessor 計數 |
| 內嵌圖片 | PNG／JPEG，每邊 ≤4,096，總像素 ≤16,000,000 |

Morph target 的每個屬性 count 須與 primitive 基礎 POSITION 相同；動畫與 skin accessor 同受 decoded 預算限制。

所有 multipart 上傳需 Content-Length，chunked／未知長度回 411；模型 POST request ≤16 MiB，其他 endpoint ≤6 MiB，超過在 Security／解析前回 413。全域 YAML 的 5 MB file／6 MB request 保持原值，容器為模型使用 15／16 MiB ceiling 並保證 threshold ≥ request；其他服務仍保留原檔案限制。

這些是接受上限，不是裝置效能保證。先減少重複幾何、無用動畫與紋理尺寸，預留行動裝置記憶體；不要啟用禁用壓縮來塞入。服務端只讀圖片表頭檢查尺寸，不完整重新編碼 GLB 或紋理。

## 來源與公開權利清單

- `SELF_MADE`：核對網格、材質與紋理是否全為自製，衍生素材是否准許商業公開展示。
- `OFFICIAL`／`LICENSED`：必填 `licenseName`、`attribution`，保存廠商或授權方同意公開的證據。購買實體商品不等於取得模型公開權。
- `AI_GENERATED`：必填 `licenseName`，`aiGenerated=true`；人工核對工具條款及輸入／輸出素材使用權。其他來源包含 AI 生成模型內容時也應據實勾選 AI 標示。
- `licenseUrl` 選填 HTTP(S) 公開授權頁，不含憑證或私有分享 token；授權欄位與 attribution 會公開。
- 核對作者署名、修改與商業公開條件後，由具 `models.activate` 的員工在 PATCH 勾選 `rightsConfirmed=true`，記錄確認者與時間；上傳本身不代表完成審核。
- 只有與商品規格核對過公尺比例才可設 `realScale=true`，並且只有此時才能設 `arEnabled=true`。伺服器不自動量測或證明真實比例。

## 管理流程與重試

GET `/admin/products/{productId}/models` 列版本；POST multipart `file`＋`meta` JSON 建立 DRAFT。每商品最多十個未刪除版本。PATCH 只改 DRAFT；未勾權利確認時清除原確認記錄。啟用只接受已確認且授權欄位完整的 DRAFT／RETIRED，同交易將原 ACTIVE 退役。RETIRE 接受 ACTIVE／DRAFT；DELETE 只接受 DRAFT／RETIRED，保留墓碑與稽核，檔案延後清理。

每次新操作使用新 UUID `requestId`；PATCH／狀態操作帶目前 `expectedVersion`。未知回應以同 UUID、同檔案、同內容重送；ACK 後只讀核對。409 先重讀，不自動換 UUID 覆寫。重播回原事件及目前狀態，不復活墓碑。

普通員工只有 `models.read`。寫入路由使用 `models.write` 與 verb 專屬 grant；啟用／退役使用 `models.activate` 與專屬退役 grant；PATCH 確認權利另查 `models.activate`。管理員角色取得 V43 六項權限，沒有新增獨立選單。列表保留 DELETED 墓碑，版本號不重用。

## 公開標示與驗收界線

API 固定回「3D 模型僅供參考，實際商品以實物為準」；AI 模型另回「此 3D 模型由 AI 生成，為示意用途，不代表實際商品結構或細節」。只有公開開關開啟、商品 PUBLISHED 且模型 ACTIVE 才提供投影與下載。Web 應在缺模型、WebGL 不支援或載入失敗時保留既有圖片。App 預定只用圖片及「此商品提供 3D 模型，可在網站查看」，本輪未修改或驗收 App UI。

下載為 `model/gltf-binary`、inline／nosniff、SHA-256 ETag、單一 byte Range 與一天 public cache。ETag 使用上傳時儲存的 SHA-256；GET 只串流 S3 指定 Range，以 8 KiB buffer 複製，不重新讀取／雜湊完整物件。HEAD、304、416 不讀取物件。每應用程式全域最多四個公開下載（Web／mobile 共用），忙碌回 503「服務忙碌，請稍後再試」與 Retry-After: 1；連線失敗也釋放名額。退役後新請求 404，既有快取最長仍可保留一天。AR 由瀏覽器／系統處理；API 不追蹤、不產生 USDZ，不保證 Quick Look 或 Scene Viewer 相容。

本輪只有合成 GLB、離線單元／HTTP 測試；沒有真實模型、WebGL、實機 AR、真實尺寸／外觀／授權法律效力驗證。驗證器檢查有界 GLB 結構、存取範圍與圖片表頭，不代替完整 glTF schema、紋理像素或 GPU 渲染安全驗證。MySQL／Redis opt-in 整合只編譯、未執行。待辦見 [CLOUD_LOCAL_FOLLOWUP](../CLOUD_LOCAL_FOLLOWUP.md)。

## 第 G 項稽核與沙盒示範模型（2026-12-17）

| 要求 | 實作 |
| --- | --- |
| 格式白名單 | 只接受 **GLB**（glTF 2.0 二進位），不接受 USDZ 上傳。網站在 iPhone／iPad 上目前不提供 AR，也不讓 model-viewer 自動產生 USDZ，這是**產品選擇**（iOS 尚未驗收），不是技術限制：Safari 的網頁 Quick Look 不需要付費 Apple 帳號，model-viewer 也能自動產生 USDZ。之後要開放時，再驗收 iOS 實機 |
| 依內容檢查，不信檔名或 MIME | `GlbValidator`：檔頭 magic 與版本、chunk 結構、UTF-8 JSON（拒絕重複鍵）、單一內嵌 buffer（拒絕外部 `uri`）、accessor 與 bufferView 範圍、節點／網格／材質／貼圖／動畫數量上限、解碼後大小上限；內嵌貼圖以 `ImageDecoder` 驗證；擴充只允許材質類白名單（**拒絕 Draco、meshopt、KTX2**） |
| 大小上限 | `shop.models.max-bytes`，預設 15 MiB；每件商品最多 10 個版本 |
| 公開下載 | 只提供啟用中的模型；`Content-Type: model/gltf-binary`、`X-Content-Type-Options: nosniff`、`Content-Disposition: inline`、ETag／Range；下載並行有上限，忙碌時回 503 |
| 清理 worker 可暫停 | `ModelCleanupService.run` 受 `shop.models.write-enabled` 控制；figura-api#44 合併後，也受維護唯讀模式統一暫停 |
| Web viewer 與 CSP | `@google/model-viewer` 以 npm 打包，按下「3D 檢視」才動態載入，不從 CDN 載入程式。因為拒絕 Draco、meshopt、KTX2，viewer 永遠不會向 gstatic 等外部主機下載解碼器。伺服器若設定 CSP，**不需要任何外部網域**，但需要：<br>• `script-src 'self' 'wasm-unsafe-eval'`：model-viewer 4.4 載入時，會初始化它內建的 meshopt WebAssembly 解碼器（即使模型沒用到）；<br>• 有貼圖的模型需要 `img-src`／`connect-src` 允許 `blob:`（model-viewer 以 blob URL 處理內嵌貼圖）；沒有貼圖的示範模型不需要。<br>Android 的 Scene Viewer AR 由裝置上的 Google 應用程式讀取模型網址 |

### 沙盒示範模型

- `tools/models/figura-demo-figure.glb`：由 `tools/models/make_demo_glb.py` 以幾何基本形狀**自製**，以 **CC0-1.0** 授權（寫在 `asset.copyright`）。
  - 沒有貼圖、沒有外部資源、沒有擴充；
  - 約 38 KB、1504 個三角形；
  - 實際比例約高 0.18 m（公尺），可以用於 AR；
  - 所有三角形都朝外（逆時針），單面材質從外面看都正確；
  - 腳本每次產生的檔案都完全相同，可用 `python tools/models/make_demo_glb.py out.glb && cmp out.glb tools/models/figura-demo-figure.glb` 確認。CI 不執行 Python，所以 `DemoModelAssetTest` 只驗證已提交的檔案，也就是它能通過上傳驗證、宣告 CC0、沒有擴充。
- 上傳時的模型來源請選 `SELF_MADE`，授權填 `CC0-1.0`，`aiGenerated=false`。
- `DemoModelAssetTest` 確認它通過與員工上傳相同的驗證。
- **seeder 自動附加**：沙盒 seeder 的 V3 示範資料在 figura-api#43（第 H 項）。該 PR 合併後，再在 seeder 加入「為幾件示範商品上傳並啟用此模型」，並受 `shop.models.write-enabled` 與模型公開開關控制。在那之前，可由後台手動上傳。

