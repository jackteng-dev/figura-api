# CLIP 圖片向量：契約草案（第 C 項，待作者確認後實作）

狀態：**草案**。本 PR 只實作文字生成端的防護；CLIP 需要新資料表（V47），依提示詞第 1 節「新 migration 盡量避免、需列完整 SQL 與舊映像相容性」，先提出契約，確認後另開 PR。

## 1. 為什麼需要新表

- `product_embedding` 以 `product_id` 為主鍵，每件商品只能存一個向量，現在存的是 BGE-M3 文字向量。
- `product_image_signature` 以 `image_id` 為主鍵，存的是 dHash＋色彩直方圖，不是向量。
- 因此 CLIP 向量不能和兩者並存而不覆蓋，需要新表。

## 2. HTTP 契約（GPU 主機，經 figura-egress）

採**自訂的小型 HTTP 契約**，由 GPU 主機上的轉接服務實作，例如以 open_clip／transformers 寫的小型 Python 服務。理由：

- OpenAI `/v1/embeddings` 的 `input` 字串代表文字。
- llama.cpp 等伺服器的多模態嵌入格式各家不同，也要看模型與 mmproj 是否支援。
- 若把 data URL 當字串送出，可能被當成文字嵌入。

為了避免靠猜，API 只依賴下面這個明確的契約：

```http
POST {shop.ai.clip-base-url}/clip/image-embeddings      # 例：http://figura-egress:8082/clip/image-embeddings
Content-Type: application/json
（Authorization 由 egress 注入；API 不持有金鑰）

{"model":"clip-vit-base-patch32","images":[{"id":"0","mime":"image/jpeg","base64":"/9j/…"}]}
```

```json
{"model":"clip-vit-base-patch32","dim":512,"embeddings":[{"id":"0","vector":[0.0123,-0.0456,…]}]}
```

| 項目 | 規則 |
| --- | --- |
| 輸入 | 一次 1–8 張。API 先以現有 `ImageDecoder` 驗證並重新編碼為 JPEG，長邊 ≤ 512 px，單張 ≤ 256 KiB，不送原始上傳 bytes。`id` 只用來對應，不含商品資訊 |
| 輸出 | 每個 `id` 恰好一列；`dim` 與每列長度相同（ViT-B/32 為 512）；全部是有限浮點數。API 端再做 L2 正規化 |
| `model` | 回應的 `model` 必須等於設定的 `shop.ai.clip-model`，否則視為不可用，避免換了模型卻寫進舊的 index key |
| 逾時 | 連線 1 秒（`shop.ai.connect-timeout`），整筆 `shop.ai.clip-timeout`（預設 5 秒） |
| 錯誤 | 非 200、格式不符、維度不一致都視為不可用，不保留回應內容；計入 CLIP 角色自己的斷路器（3 次失敗開路 60 秒，半開只放 1 個試探；過期的回應不影響狀態） |
| 文字查詢 | 不在本次範圍。之後要「以文字搜圖」時，另加 `POST /clip/text-embeddings`，回傳同一向量空間 |

GPU 端轉接服務的驗收：

- 同一張圖連續兩次的向量 cosine ≥ 0.999；
- 不同類別的圖明顯低於同類；
- `dim` 固定；
- 錯誤的 Bearer 回 401。

這些可用本機 Claude 之後提供的 `tools/clip_contract_check.py` 檢查（待實作）。

## 3. 設定（全部預設關閉）

```properties
shop.ai.clip-enabled=false
shop.ai.clip-base-url=http://figura-egress:8082
shop.ai.clip-model=clip-vit-base-patch32
shop.ai.clip-index-key=clip-vitb32-v1     # 換模型或量化時改 key，全部重建
shop.ai.clip-timeout=5s
```

## 4. 資料表（V47，提案）

```sql
CREATE TABLE product_image_clip (
 image_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 index_key VARCHAR(120) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 product_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 dim INT NOT NULL,
 vector MEDIUMBLOB NOT NULL,
 image_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 PRIMARY KEY(image_id,index_key),
 INDEX ix_clip_product(product_id,index_key),
 FOREIGN KEY(image_id) REFERENCES product_image_asset(id),
 FOREIGN KEY(product_id) REFERENCES catalog_product(id),
 CHECK(dim BETWEEN 1 AND 4096)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

- **舊映像相容**：只新增一張表，沒有修改既有表；舊映像不讀也不寫它，可以在新 schema 上正常執行，退版不受影響。
- 主鍵含 `index_key`，換模型時新舊向量可以並存，重建完成前仍可用舊 key 查詢。
- 只存衍生向量，不含個資；商品下架時查詢以 `catalog_product.status` 過濾，不刪資料。

## 5. 寫入與降級

- **索引 worker**：沿用 `AiIndexJob`，受 `shop.ai.index-worker-enabled` 與維護唯讀模式控制（第 B 項已自動涵蓋所有 `@Scheduled`）。
  - 單執行緒，每輪最多 32 張主圖；
  - 斷路器開路或 GPU 離線時整輪略過，不報錯，下次上線時補做；
  - 寫入時在交易內重新核對「商品仍上架、該圖仍是主圖」，與現有 `saveCover` 相同的鎖序。
- **以圖搜圖**：同時符合下列條件時才用 CLIP，否則退回現有 signature。
  - `clip-enabled`；
  - CLIP 斷路器關閉；
  - 已上架商品的 CLIP 覆蓋率為 100%（以 `clip-index-key` 計）。

  使用 CLIP 時，若查詢圖片本身的 CLIP 呼叫失敗，該次請求也退回 signature；回應格式不變。
- **狀態**：`GET /admin/ai/status` 的 `clip` 欄位回報 `{state: available|unavailable, reason: DISABLED|NOT_CONFIGURED|CIRCUIT_OPEN|INDEXING}` 與覆蓋率。目前固定為 `NOT_CONFIGURED`。

## 6. 待作者確認

1. 同意第 2 節的自訂契約。GPU 端需要一個小型轉接服務；若想直接使用 llama.cpp 等現成伺服器，需先在 GPU 主機實測它的多模態嵌入格式，再改契約。
2. 是否同意新增 V47 `product_image_clip`。依規則由伺服器以 figura-schema-premigrate 預先套用。
3. CLIP 模型：`clip-vit-base-patch32` 或 `siglip-base`；兩者的 `clip-index-key` 不同。
