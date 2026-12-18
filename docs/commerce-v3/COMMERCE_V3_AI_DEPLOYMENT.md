# Commerce V3 Phase 7：作者自架 AI 部署

權威契約：[API §8](COMMERCE_V3_API_CONTRACT.md#8-本機-ai語意搜尋政策客服上架草稿以圖搜圖營運問答phase-7v42)。實作分支 `feat/v3-ai`，V42 **尚未套用／尚未部署**。本輪只編譯與跑單元測試；沒有安裝 Ollama、下載權重、使用真模型、連 DB／Redis 或執行整合測試。以下命令供作者之後在自己的機器操作，並非本輪執行紀錄。

## 安裝與免費模型

從 [Ollama 官方 Windows 安裝說明](https://docs.ollama.com/windows) 下載安裝程式；Linux／macOS 從 [官方下載頁](https://ollama.com/download) 選平台。Windows 安裝後會在背景服務 `http://127.0.0.1:11434`，可用 PowerShell 執行 `ollama --version`。不需要雲端帳號或 API key。模型與程式留在 repo 以外；下載依現有 proxy 政策進行。

先在 **Ollama 程序的環境** 設定 `OLLAMA_NO_CLOUD=1` 並重新啟動 Ollama，確保只用本機權重；這是 [官方 local-only 設定](https://docs.ollama.com/faq#how-do-i-disable-ollamas-cloud-features)。不要使用 `:cloud` 模型或把 API base URL 指向公共雲端。此環境變數不屬於 Figura API。

| 用途 | 免費多語模型候選 | 下載大小 | 約略資源預算（估算，非實測） |
|---|---|---|---|
| 中文／多語 embedding | [qwen3-embedding:0.6b](https://ollama.com/library/qwen3-embedding:0.6b) | 約 639 MB（官方 Q8_0 標籤） | GPU VRAM 約 1–2 GB；CPU 路徑可先預留 RAM 2–4 GB |
| JSON 政策回答／商品草稿／摘要 | [qwen3:4b](https://ollama.com/library/qwen3:4b) | 約 2.5 GB（官方 Q4_K_M 標籤） | GPU VRAM 約 4–6 GB；CPU 路徑可先預留 RAM 8–12 GB，可能超過逾時 |

記憶體估算包含一些執行餘裕，實際需求依 context、批次、GPU offload 與同時載入模型而變；不是官方最低需求。若與 API／MySQL／Redis 同機，整機先預留 16–24 GB RAM 再量測，不能把這個估算當作保證。用 `ollama ps` 檢查實際 GPU／CPU 載入。模型名稱加版本／quantization，避免浮動 latest；同名稱換權重時，請換一個明確模型 tag 以觸發索引重建。

```powershell
ollama pull qwen3-embedding:0.6b
ollama pull qwen3:4b
ollama list
```

Ollama 未在背景運作時才執行 `ollama serve`。API 與 Ollama 同主機可保留 loopback；若 API 在作者的容器／另一台私有主機，`127.0.0.1` 指的是 API 自己，需改成可達的私有服務位址。不要公開 11434 或繞過現有網路政策。自架遠端可用私有 HTTPS；目前 adapter 不攜帶 API key／自訂認證 header，不追蹤 redirect。

## Figura 設定

所有開關預設 false、模型名稱空白；base URL／timeout／score 有下列固定預設。Spring 直接讀程序環境，私有 `.env` 不會自動載入。不要把模型、權重、連線細節或 `.env` 放進 Git。

| 私有 env | Spring key | 預設 |
|---|---|---|
| `SHOP_AI_ENABLED` | `shop.ai.enabled` | false |
| `SHOP_AI_BASE_URL` | `shop.ai.base-url` | `http://127.0.0.1:11434` |
| `SHOP_AI_EMBED_MODEL` | `shop.ai.embed-model` | 空白，例如 `qwen3-embedding:0.6b` |
| `SHOP_AI_CHAT_MODEL` | `shop.ai.chat-model` | 空白，例如 `qwen3:4b` |
| `SHOP_AI_CHAT_TIMEOUT` | `shop.ai.chat-timeout` | `25s` |
| `SHOP_AI_SEMANTIC_MIN_SCORE` | `shop.ai.semantic-min-score` | `0.35` |
| `SHOP_AI_SUPPORT_ENABLED` | `shop.ai.support-enabled` | false |
| `SHOP_AI_IMAGE_SEARCH_ENABLED` | `shop.ai.image-search-enabled` | false；不需要模型／AI enabled |
| `SHOP_AI_INDEX_WORKER_ENABLED` | `shop.ai.index-worker-enabled` | false |
| `SHOP_AI_INDEX_DELAY_MS` | `shop.ai.index-delay-ms` | `60000`；首次延遲及每輪間隔 |

HTTP 連線 2 秒、embed 完整回應 5 秒、chat 完整回應預設 25 秒、最多 1 MiB。JSON 必須符合伺服器固定 schema。連續三次 provider 失敗開路 60 秒，程序重啟會清掉斷路器狀態。慢 CPU 或冷載入可能觸發退回；先用合成內容暖機、測延遲，不直接放寬正式逾時。

## 遠端文字生成防護（第 C 項，2026-12-17）

文字生成可以指向遠端 GPU 主機（經 figura-egress），而且主機隨時可能離線。以下設定與 embed 完全分開（`shop.ai.chat-*`），預設值保持現有行為：

| 設定 | 預設 | 說明 |
| --- | --- | --- |
| `shop.ai.chat-base-url`／`chat-model`／`chat-provider`／`chat-api-key` | 沿用 `shop.ai.*` | 與 embed 分開設定，例如 `http://figura-egress:8081/v1`、`qwen3-8b`、`openai-compatible` |
| `shop.ai.connect-timeout` | `2s` | 所有 AI 端點的 TCP 連線逾時；遠端 GPU 建議 `1s` |
| `shop.ai.chat-timeout` | `25s` | 單次生成的整筆逾時；遠端 GPU 建議 `90s` |
| `shop.ai.chat-max-tokens` | `1024` | 送出 `max_tokens`（Ollama：`num_predict`），16–32768 |
| `shop.ai.chat-max-concurrency` | `2` | 同時進行的生成數 |
| `shop.ai.chat-max-queue` | `4` | 等候中的生成數；超過立即回 **429**「AI 生成忙碌中，請稍後再試」 |
| `shop.ai.chat-queue-timeout` | `10s` | 單筆最多等候多久，逾時回 429 |
| `shop.ai.staff-generations-per-minute` | `6` | 每位員工每分鐘可發起的商品草稿與營運問答；重送同一 `requestId` 只回傳已存結果時不計次，營運問答重送需要重新產生摘要時計次 |

- **斷路器**（每個角色各一個）：
  - 連續 3 次失敗就開路 60 秒。開路期間在發出請求、排隊之前就直接失敗：後台回 503「AI 服務暫時無法使用」，實測遠低於 0.1 秒；公開客服回「無法回答」。
  - 60 秒後進入半開，只放 1 個請求試探：成功就恢復，失敗就再開路 60 秒。
  - 每次放行都帶著「世代」。開路或開始試探時世代前進，所以開路前就送出、很晚才完成的請求，不會把斷路器提早關閉，也不會干擾試探。
- **員工額度**：先檢查斷路器，開路時直接 503，不扣額度、也不等 Redis。營運問答重送同一 `requestId` 時，如果需要重新產生摘要，該次生成也計入額度。
- **請求執行緒仍會同步等待**：最長是排隊等候加上生成逾時；營運問答有「選工具」與「摘要」兩次生成，最長約兩倍。例如設定 `chat-timeout=90s`、`chat-queue-timeout=10s` 時，營運問答最長約 200 秒。並行與排隊上限確保同時被占用的執行緒最多 6 個（2 個執行中加 4 個排隊）。
- **`GET /admin/ai/status`** 新增欄位：
  - `chat`：`{state: available|unavailable, reason: DISABLED|NOT_CONFIGURED|CIRCUIT_OPEN}`；
  - `clip`：目前固定為 `{state: unavailable, reason: NOT_CONFIGURED}`。CLIP 契約見 `CLIP_CONTRACT_DRAFT.md`。
- 生成結果只存成草稿或回傳給員工，不會自動寫入商品；營運問答只選唯讀報表工具。

## V42 與索引啟用

V42 增加五張表與權限 416–419，位於受保護路徑。**這個 PR 有 schema 變更，先不要 merge。** 作者須暫停 CD → 備份 → 隔離副本試套 V42／整合測試／舊版回退演練 → verify CI 通過的 PR 受控 merge／發布／套正式 → 恢復 CD。不能用一般 CD 自動套 migration；V1–V41 不改 checksum。索引會改衍生資料，也會影響資料庫指紋，必須由作者安排在部署之間執行並納入 CD 基準。

1. 先保持全部 AI 開關 false，確認 V42 與角色權限。role 1 四項全有，role 2 只有 status 與草稿列表。`GET /api/admin/ai/status` 不發健康探測，只回開關、模型、loopback 布林、斷路器與目前公開索引覆蓋數，不揭露主機位址或物件 key。
2. 作者自己的隔離環境設定 base URL、兩個 model、`SHOP_AI_ENABLED=true`、`SHOP_AI_INDEX_WORKER_ENABLED=true`，重啟 API。第一次預設等待 60 秒；每輪最多 64 件商品、每 embed 批最多 16 件。政策另有每輪 64 片、每批 16 片的預算。變更模型 tag 會逐輪重建。
3. 索引只取 PUBLISHED 且可公開投影的商品；HTTP 在交易外，回應後鎖 master guard → product，內容 SHA 仍相同才寫入。政策只讀 POLICY 的 published 欄位，段落最多 600 Unicode 字元，保留目前 published_revision，清除舊版衍生片段。草稿從不送入模型。
4. 圖片還需 `SHOP_AI_IMAGE_SEARCH_ENABLED=true`；worker 透過既有私有 ImageObjectStore 讀目前主圖，以 dHash／64-bin RGB histogram 建簽章。這個子工作即使 `SHOP_AI_ENABLED=false` 仍能運作，但仍需 index-worker-enabled。沒有新增圖片儲存方案。
5. 查看 status 覆蓋數後，再驗收搜尋、政策回答、圖片排名與員工端點。僅需一次建索引時，完成後關閉 index-worker 並重啟 API；後續更新需再開。沒有公開重建端點。Java 層 `AiIndexJob.runOnce()` 可供受控程式呼叫，仍受旗標限制。

商品向量記憶體快取最多 20,000 件，依目前 model／公開商品數＋max(updated_at) 重載。超過規模需另評估；不是向量資料庫。`NOT_INDEXED`、`DISABLED`、`UNAVAILABLE` 都用既有關鍵字引擎，完整保留最長 200 字的 AI 查詢。圖片比對最多 12 件，分數不公開。

## 隱私與驗收界線

顧客問題、原始模型輸出、上傳圖片都不記日誌或 DB；上傳圖片以明確 MemoryCacheImageInputStream 解碼，不使用 ImageIO 磁碟 cache。沒有對話記憶。Redis `shop:ai:rl:*` 只放計數與 IP SHA／customer id，60 秒 TTL：語意 30／分鐘／IP、圖片與客服各 10／分鐘／IP，已登入客服另有 customer 預算。不要開啟反向代理 request-body logging、HTTP wire logging 或含綁定值的 SQL debug。

模型只收到公開商品、已發布政策、員工 notes 或白名單報表的最多 50 列。RAG usedChunkIds 必須來自當次四個片段；發布版在 chat 中變動亦拒答。無命中不呼叫 chat。拒答附政策／客服中心連結。營運選工具輸入在記憶體，稽核只存問題 SHA、工具、參數與結果類型；報表重新核對 live actor／grant 與直接端點 GET permission。相同 UUID 重送不重選工具，仍重新查目前資料、重新摘要。

商品草稿不修改商品；輸出保存供員工人工確認，僅存 notes 的 SHA。員工不要把真人個資放進 notes。畫面需以純文字呈現所有結果，標示「AI 草稿，請逐項確認」與契約 disclaimer；本次只實作 API，沒有做 P7 Web／App 介面。

## 本機真模型驗收（2026-12-02，整合分支）

在作者的開發機（RTX 3080 Ti 12 GB）以獨立的 Ollama 程序（`OLLAMA_NO_CLOUD=1`、只聽 127.0.0.1）與隔離 `figura_shop_demo` 實測；Web repo `scripts/e2e/v3_ai_e2e.mjs` 以 Playwright 從瀏覽器操作。

| 項目 | qwen3-embedding:0.6b ＋ qwen3:14b | qwen3-embedding:0.6b ＋ qwen2.5:7b |
|---|---|---|
| 背景索引（商品向量／政策片段／主圖簽章） | 通過 | 通過 |
| 智慧搜尋 3 題（第一名為預期商品） | 3/3，embed 暖機後約 0.1 秒 | 3/3 |
| 政策小幫手（引用已發布政策、無關問題拒答） | 3/3，答案正確，每題 7–15 秒 | 3/3，約 1 秒，但會混入簡體字 |
| 以圖搜圖（近似圖片第一名） | 通過 | 通過 |
| 商品草稿 | 結構與事實正確，但 21 秒～逾時（25 秒），名稱品質偏弱 | 約 2 秒；把已提供的出貨日列為缺漏 |
| 營運問答（最近 30 天銷售） | 3 輪中 2 輪通過（19–41 秒）；1 輪單次呼叫超過 25 秒回 503 | 對應不到報表 |

結論：功能鏈路全部可用。qwen3 預設「思考」模式使長輸出接近 25 秒上限；12 GB 顯示卡同時載入 14b＋embedding 約佔 11.5 GB，模型冷載入 40–90 秒，必須先暖機並設定 `OLLAMA_KEEP_ALIVE`。正式主機的模型選擇需依其硬體再測，候選為 qwen3:8b／4b（品質與延遲折衷）；不要只為通過而放寬正式逾時。

### 正式機預定模型（qwen3 4b／8b Q4、bge-m3）

正式主機預定使用 `qwen3-4b-q4.gguf`、`qwen3-8b-q4.gguf`、`bge-m3-q8.gguf`、`bge-reranker-v2-m3-q8.gguf`。本機以 Ollama 官方 `qwen3:4b`／`qwen3:8b`（Q4_K_M）與 `bge-m3`（官方只有 F16，與 Q8 精度略有差異）各跑兩輪：

| 項目 | bge-m3 ＋ qwen3:8b | bge-m3 ＋ qwen3:4b |
|---|---|---|
| 顯存（同時常駐） | 約 6 GB | 約 3.7 GB |
| 索引、智慧搜尋 3 題、政策問答 3 題、以圖搜圖 | 暖機後全過；第一輪冷啟動時暫時退回關鍵字搜尋（見下） | 兩輪全過 |
| 政策答案 | 完整句子並附出處 | 正確但很簡短（「7天」） |
| 商品草稿 | 5–13 秒，名稱與說明品質好 | 兩輪都因思考超過 25 秒回 503 |
| 營運問答（最近 30 天） | 兩輪通過，約 18–20 秒；摘要偶有錯字 | 1 輪通過（48 秒）、1 輪對應不到報表 |

建議（作者已指定）：**chat 用 qwen3 8b、embedding 用 bge-m3，不思考**。正式機啟用步驟見 [DEPLOYMENT §8](COMMERCE_V3_DEPLOYMENT.md#8-本機-ai-啟用上線穩定後作者指示才做)。注意事項：
- **冷啟動**：bge-m3 剛載入的 1–2 分鐘內，每次 embedding 需 3.5–5 秒，超過 API 的 5 秒上限，連續 3 次失敗會開路 60 秒，期間智慧搜尋退回關鍵字、政策問答拒答（設計上的安全退回）。暖機後每次 15–30 毫秒。正式機需設定 `OLLAMA_KEEP_ALIVE=-1`（或足夠長），並在 API 啟動前先各呼叫一次模型暖機；Ollama 預設閒置 5 分鐘即卸載，之後第一個請求又會冷啟動。
- **思考模式（已處理）**：qwen3 預設先思考再回答，是草稿／營運問答變慢的主因（4b 反而比 8b 慢）。以 API 實際提示詞與 schema 比較 19 題：8b 關閉思考後準確度相當（政策 5/6 vs 5/6、草稿 2/3 vs 3/3、選報表 10/10 vs 9/10），速度快 5–10 倍；4b 關閉後明顯變差（會把問題原文當答案）。因此 `OllamaAiProvider` 的 chat 請求**一律帶 `think:false`**（非思考模型會忽略）。之後以 bge-m3＋qwen3:8b 不思考跑瀏覽器測試 4 輪：一輪因前端競態（勾選智慧搜尋時被取消的舊請求覆蓋結果）失敗，修正 `ProductList.vue` 後連續全數通過，政策回答約 1 秒、草稿約 2–3 秒、營運問答約 8–10 秒。
- **reranker**：`bge-reranker-v2-m3` 目前 API 沒有使用（只呼叫 `/api/embed` 與 `/api/chat`）。
- **服務方式**：API 只支援 Ollama 相容 API。若正式機以 Ollama 匯入這些 GGUF（Modelfile），`SHOP_AI_EMBED_MODEL`／`SHOP_AI_CHAT_MODEL` 要填匯入時取的名稱；若是以 llama.cpp `llama-server`（OpenAI 相容 API）直接提供，現有 adapter 無法連線。

本輪修正：
- **排程未啟用**：`@EnableScheduling` 原本只掛在帶條件的 Job 上，旗標全關時 AI 索引、點數、清理等排程完全不跑。新增無條件 `config/SchedulingConfig`；各 Job 仍各自檢查開關。
- **營運問答相對日期**：選工具時把台北時區的今天日期提供給模型，原本「最近 30 天」會被換算成 2023 年。

尚未驗證：真模型中文品質／幻覺與 prompt injection 抵抗、25 秒／5 秒在作者硬體上的延遲、GPU 相容、模型授權最終核定、圖片真實商品排序、20,000 件記憶體／負載、瀏覽器／真機／代理路徑，以及 V42 的 MySQL 實際套用與整合案例。Fake Ollama 只驗證程式契約，不能作為這些項目的證據。逐項見 [本地待補](../CLOUD_LOCAL_FOLLOWUP.md)。
