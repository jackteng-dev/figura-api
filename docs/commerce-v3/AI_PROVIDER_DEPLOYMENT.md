# AI Provider 部署與設定（Ollama／OpenAI 相容本機服務）

Figura 不另建一套模型服務，直接沿用伺服器上已有的本機推論服務。不使用任何付費雲端 API。

## 1. 架構

| 元件 | 說明 |
|---|---|
| `OllamaAiProvider` | 原有實作，呼叫 Ollama 原生 `/api/embed`、`/api/chat`（`think:false`、`format`=JSON Schema）。 |
| `OpenAiCompatibleAiProvider` | 新增。呼叫 `{base}/chat/completions`、`{base}/embeddings`，base 以 `/v1` 結尾。適用 llama.cpp `llama-server`、vLLM、LM Studio，也適用 Ollama 的 `/v1`。 |
| `RoutingAiProvider`（`@Primary`） | 依設定分別替 Chat 與 Embedding 選 Provider；設定值錯誤時視同服務中斷（關閉 AI 功能、退回關鍵字搜尋），不會改用其他服務。 |

兩個 Provider 共用：HTTP 整體逾時（含回應本文）、1 MiB 回應上限、不跟隨轉址；斷路器**依角色分開**（Chat 與 Embedding 各自連續 3 次失敗才開啟 60 秒，互不影響）；回應清理只用線性字串處理（不對模型輸出跑會回溯的正規表示式）；錯誤訊息不含輸入／輸出／網址／金鑰。模型輸出一律再經伺服器端固定 Schema 驗證（`AiModelOutput.validate`），不合格就當作無效輸出，不會顯示給使用者。

## 2. 設定（環境變數）

| 變數 | 預設 | 說明 |
|---|---|---|
| `SHOP_AI_ENABLED` | false | 總開關 |
| `SHOP_AI_PROVIDER` | `ollama` | `ollama` 或 `openai-compatible`，兩個角色的預設值 |
| `SHOP_AI_CHAT_PROVIDER`／`SHOP_AI_EMBED_PROVIDER` | 沿用上一項 | 個別覆寫 |
| `SHOP_AI_BASE_URL` | `http://127.0.0.1:11434` | 兩個角色的預設位址。OpenAI 相容服務要包含 `/v1` |
| `SHOP_AI_CHAT_BASE_URL`／`SHOP_AI_EMBED_BASE_URL` | 沿用上一項 | Chat 與 Embedding 分屬不同服務或連接埠時使用 |
| `SHOP_AI_API_KEY`、`SHOP_AI_CHAT_API_KEY`、`SHOP_AI_EMBED_API_KEY` | 空 | 選填。只有本機閘道需要 Bearer 認證時才設定；放私有 env，不進 Git，狀態 API 不會回傳 |
| `SHOP_AI_CHAT_MODEL` | 空 | 送出的 `model` 欄位。llama-server 是 `--alias` 的名稱，Ollama 是 tag（例如 `qwen3:8b`） |
| `SHOP_AI_EMBED_MODEL` | 空 | 例如 `bge-m3` |
| `SHOP_AI_EMBED_INDEX_KEY` | 等於 `EMBED_MODEL` | 向量索引的分組鍵，見第 4 節 |
| `SHOP_AI_CHAT_TIMEOUT` | 25s | Chat 整體逾時 |
| `SHOP_AI_EMBED_TIMEOUT` | 5s | Embedding 整體逾時；CPU 推論可調到 10–15s |
| `SHOP_AI_OPENAI_RESPONSE_FORMAT` | `json_schema` | `json_schema`（llama.cpp／vLLM／LM Studio／Ollama /v1 都支援）、`json_object`、`none`。後兩種會把 Schema 放進 system prompt |
| `SHOP_AI_OPENAI_NO_THINK` | `both` | `template-kwargs`（送出 `chat_template_kwargs.enable_thinking=false`，需要 llama-server 加 `--jinja`）、`prompt`（Qwen3 `/no_think` 軟開關）、`both`、`none` |
| `SHOP_AI_SEMANTIC_MIN_COVERAGE` | 0.9 | 目前索引鍵下「已上架且有向量」的商品數（SQL COUNT，快取 30 秒）低於「已上架商品數 × 此值」時，智慧搜尋退回關鍵字搜尋（`NOT_INDEXED`） |
| `SHOP_AI_SUPPORT_ENABLED`、`SHOP_AI_IMAGE_SEARCH_ENABLED`、`SHOP_AI_INDEX_WORKER_ENABLED` | false | 與之前相同 |

Qwen3 的非思考模式：程式不信任單一機制。`both` 同時送出兩種開關；回應開頭若仍有 `<think>…</think>`，會先移除再解析；思考內容未結束或內容為空，一律視為無效輸出。

## 3. 部署前先確認現有服務的 API 契約（Server Claude 執行）

不要重新下載模型，不要停掉或重啟其他專案正在用的服務。先唯讀探測：

```bash
curl -s http://127.0.0.1:<port>/api/tags      # 有回應 → Ollama 原生介面，用 SHOP_AI_PROVIDER=ollama
curl -s http://127.0.0.1:<port>/v1/models     # 有回應 → OpenAI 相容，用 openai-compatible
curl -s http://127.0.0.1:<port>/health        # llama-server 會回 {"status":"ok"}
```

接著確認 Chat 支援 JSON Schema 和關閉思考（只送合成文字）：

```bash
curl -s http://127.0.0.1:<chat-port>/v1/chat/completions -H 'Content-Type: application/json' -d '{
 "model":"<alias>","messages":[{"role":"user","content":"1+1=? 只回答數字"}],
 "chat_template_kwargs":{"enable_thinking":false},"max_tokens":50}'
```

`reasoning_content` 是空的、`content` 直接是答案，代表非思考模式有效。若 `content` 是空的、推理都在 `reasoning_content`，代表 llama-server 沒加 `--jinja`。這時改用 `SHOP_AI_OPENAI_NO_THINK=prompt`，或請管理那個服務的人確認後再加參數。不要擅自重啟別人的服務。

Embedding 要確認維度，以及池化方式是 BGE-M3 用的 CLS：

```bash
curl -s http://127.0.0.1:<embed-port>/v1/embeddings -H 'Content-Type: application/json' \
  -d '{"model":"bge-m3","input":["測試"],"encoding_format":"float"}' | python -c 'import json,sys;print(len(json.load(sys.stdin)["data"][0]["embedding"]))'
```

BGE-M3 應為 1024 維。llama-server 跑 Embedding 需要 `--embeddings --pooling cls`。若同一個 llama-server 程序同時提供 Chat 與 Embedding，Chat 與 Embedding 的 base URL 會相同。

## 4. 更換 Embedding 模型或維度時安全重建索引

- 向量依 `SHOP_AI_EMBED_INDEX_KEY` 分組儲存（預設等於模型名稱），所有查詢都以 `BINARY` 精確比對鍵值（大小寫不同即視為不同鍵）。查詢只讀取目前分組鍵的向量，所以不同維度的向量不會混在一起比對；維度不一致時直接回 `NOT_INDEXED`。
- 換模型、換量化格式，或同一個模型名稱改由另一個後端提供時，都要設定新的 `SHOP_AI_EMBED_INDEX_KEY`（例如 `bge-m3-llamacpp-q8`）。背景工作會逐批重建；涵蓋率達到 `SEMANTIC_MIN_COVERAGE` 之前，智慧搜尋自動退回關鍵字搜尋，政策客服則只使用新分組鍵的片段。
- 重建期間舊分組鍵的資料會逐筆被覆寫（`product_embedding` 以 product_id 為主鍵），不需要手動刪除，也不需要改 DB schema。
- 依 DEPLOYMENT §8：建立索引期間暫停 CD。重建後，在 `/admin/ai` 確認 `coverage.productEmbeddings` 與 `publishedProducts` 接近，`policyChunks` 大於 0。

## 5. 建議設定（正式機已有 GGUF，透過 llama-server 提供）

```env
SHOP_AI_ENABLED=true
SHOP_AI_PROVIDER=openai-compatible
SHOP_AI_CHAT_BASE_URL=http://127.0.0.1:<chat-port>/v1
SHOP_AI_EMBED_BASE_URL=http://127.0.0.1:<embed-port>/v1
SHOP_AI_CHAT_MODEL=<qwen3-8b 的 alias>
SHOP_AI_EMBED_MODEL=<bge-m3 的 alias>
SHOP_AI_EMBED_INDEX_KEY=bge-m3-<後端>-<量化>
SHOP_AI_OPENAI_RESPONSE_FORMAT=json_schema
SHOP_AI_OPENAI_NO_THINK=both
SHOP_AI_CHAT_TIMEOUT=25s
SHOP_AI_EMBED_TIMEOUT=10s
SHOP_AI_INDEX_WORKER_ENABLED=true
SHOP_AI_SUPPORT_ENABLED=true
# SHOP_AI_IMAGE_SEARCH_ENABLED=true   # 以圖搜圖不依賴模型，可獨立開啟
```

若現有服務是 Ollama 原生介面，維持 `SHOP_AI_PROVIDER=ollama`，`SHOP_AI_BASE_URL` 指向該服務即可，不需要新增任何東西。

BGE reranker：目前程式不使用。檢索只取前 4 段政策片段、商品數百件以內，用餘弦相似度已足夠。不要為了 Figura 另外啟動 reranker。

## 6. 硬體與效能（本機實測，RTX 3080 Ti 12 GB，llama.cpp b13054 Vulkan）

| 項目 | 結果 |
|---|---|
| qwen3:8b Q4_K_M GGUF（5.2 GB，與 Ollama 相同的 blob） | `-ngl 99 -c 8192 --jinja --parallel 2`。熱機後 RAG 約 0.5–1.7 s；商品草稿約 1.5–2.7 s；營運問答（兩次呼叫）約 9 s |
| bge-m3 F16 GGUF（1.16 GB） | `--embeddings --pooling cls -c 8192 -ub 8192`。3 句約 0.3 s。中英、中日相似度與 Ollama 結果一致（0.568／0.630 對 0.567／0.629） |
| 冷啟動 | 第一次呼叫要先載入模型，可能超過 25 s 逾時；請照 DEPLOYMENT §8 先暖機（llama-server 啟動後模型就常駐，等於 KEEP_ALIVE=-1） |
| 只有 CPU | 8B 模型的 Chat 可能超過 25 s；建議 Chat 改用 qwen3 4B，或只開智慧搜尋（只用 Embedding）、不開政策客服 |

## 7. 驗證證據

- 單元測試：`OpenAiCompatibleAiProviderTest`（15 項）涵蓋 3×4 種格式與非思考開關組合、惡意輸出的線性時間清理、非整數或重複的 embedding index、斷路器依角色分開、think 區塊移除、思考未結束、Schema 不符、斷路器、Embedding 依 index 排序、分角色位址與 Bearer、回應過大、停用時不發請求、Router 分角色選擇與未知 Provider 失敗關閉。原有 `OllamaAiProviderTest` 全數維持通過。
- 真模型（選用）：`RealOpenAiCompatibleSmoke`（類別名稱沒有 Test 結尾，預設測試與 CI 不會執行），需設定 `FIGURA_REAL_AI_URL` 並以 `mvn test -Dtest=RealOpenAiCompatibleSmoke -Dsurefire.failIfNoSpecifiedTests=false` 手動執行；Chat 與 Embedding 兩個網址都必須是 loopback。llama-server 與 Ollama `/v1` 都已通過。
- 瀏覽器端到端：`figura-web/scripts/e2e/v3_ai_e2e.mjs`，API 設為 `openai-compatible`、接 llama-server，18/18 通過。涵蓋員工 MFA、狀態頁、背景索引、中英日智慧搜尋、政策客服（含無關問題拒答）、以圖搜圖、商品草稿、營運問答。
