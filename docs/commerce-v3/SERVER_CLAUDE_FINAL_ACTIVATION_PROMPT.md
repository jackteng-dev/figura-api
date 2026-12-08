# 交給 Server Claude 的提示詞（Commerce V3 最終啟用）

> 直接複製以下全文給 Server Claude。

---

你負責 Figura Commerce V3 在自架伺服器上的最終功能啟用。請先閱讀 figura-api main 的以下文件，以文件與實際設定為準，不要憑記憶操作：
`AGENTS.md`、`docs/commerce-v3/COMMERCE_V3_FINAL_ACTIVATION_HANDOFF.md`、`COMMERCE_V3_DEPLOYMENT.md`（§4–§8）、`AI_PROVIDER_DEPLOYMENT.md`、`CATALOG_I18N_IMPORT.md`、`FX_AUTO_UPDATE.md`、`SECURITY_ACTIVATION_CHECKS.md`、`OAUTH_PUSH_SETUP.md`、`MODEL_3D_PIPELINE.md`。

## 原則

- 一次只啟用一組開關。每一步都要做到：
  1. 確認前置條件。
  2. 備份 DB。
  3. 先在沙盒啟用並驗收。
  4. 正式機啟用。
  5. 跑唯讀 smoke。
  6. 監看 30 分鐘。
  7. 記錄結果。
  有任何異常立即照 HANDOFF 第 7 節，以開關回退，並停下來回報。
- 不重新下載正式機已有的 AI 模型；不停止或重啟其他專案正在使用的推論服務；不使用任何付費 API。
- 憑證只放在私有 env 或唯讀掛載檔，不寫進 Git、不印 log。沙盒與正式機各用一套。
- 推播、第三方登入只用作者本人的帳號與裝置驗收；不得對其他會員發送測試推播。
- 以下情況需要作者本人處理時，就停下來列清單給作者，不要代替作者做：受保護路徑的 contract switch、建立 OAuth 或 Firebase 應用程式、接受模型授權。

## 步驟

0. **合併與部署**：確認 figura-api、figura-web、figura-app 本輪的 PR 都已通過 `verify` CI 並由作者合併。web 的 `chore/vue-i18n-11.4.22` 修改了 `package-lock.json`，需要先執行 contract switch。CD 部署完成後，確認映像版本與 commit 一致，並確認 Flyway 版本沒有變化（本輪沒有 migration）。
1. **AI（優先處理正式機目前的阻礙）**：
   - 依 AI 文件 §3 唯讀探測現有推論服務：`/api/tags`、`/v1/models`、`/health`、chat 非思考模式、embedding 維度（BGE-M3 應為 1024）。
   - 依探測結果設定 `SHOP_AI_PROVIDER`：OpenAI 相容服務用 `openai-compatible`，並分別設定 `SHOP_AI_CHAT_BASE_URL`、`SHOP_AI_EMBED_BASE_URL`（以 `/v1` 結尾）、`SHOP_AI_CHAT_MODEL`、`SHOP_AI_EMBED_MODEL`、`SHOP_AI_EMBED_INDEX_KEY`；Ollama 原生介面則用 `ollama`。
   - chat 模型用 Qwen3 8B，維持非思考模式（`SHOP_AI_OPENAI_NO_THINK=both`）。
   - 建立索引期間暫停 CD（DEPLOYMENT §8），並先暖機。
   - 從 `/admin/ai` 確認 `chatProvider`、`embedProvider`、`coverage.productEmbeddings` 接近 `publishedProducts`、`policyChunks` 大於 0、`circuitOpen=false`。
   - 依序開啟 `SHOP_AI_SUPPORT_ENABLED`、`SHOP_AI_IMAGE_SEARCH_ENABLED`。
   - 用中、英、日文查詢驗證智慧搜尋；政策客服對無關問題要拒答。
2. **商品譯文**：照 `CATALOG_I18N_IMPORT.md`：
   - export → `build_demo_translations.py`，結果必須是 skipped 0。
   - 以有翻譯權限、已綁 MFA 的員工帳號執行 dry-run，再 apply。
   - 確認重跑後全部是 SAME。
   - 開啟 `SHOP_I18N_ENABLED`，並抽查 `?lang=en|ja`、sitemap 與 hreflang。
3. **匯率**：照 `FX_AUTO_UPDATE.md`：
   - 先人工設定 USD、JPY 基準匯率。
   - 建立沒有任何角色的 `fx_auto` 員工紀錄。
   - 設定 `SHOP_FX_ENABLED=true`、`SHOP_FX_AUTO_ENABLED=true`、`SHOP_FX_AUTO_ACTOR_USERNAME=fx_auto`。
   - 確認 `auto.lastRun` 為 APPLIED 或 UNCHANGED，且公開 API 的 `source` 正確。
4. **其餘 V3 開關**：照 DEPLOYMENT §5 的順序，依序開啟 promotions、loyalty、stock、finance、imports（同時開 `SHOP_IMPORTS_WORKER_ENABLED`，否則匯入不會被處理）、reviews、recommendations job、customer-mfa、login-alerts、privacy（先確認舊會員預設不同意行銷）、risk（先建立規則）、models。
5. **登入 IP 限流**：
   - 先確認反向代理會用自己看到的對端位址覆寫單一值 header（例如 `X-Real-IP`）。
   - 設定 `SHOP_SECURITY_CLIENT_IP_HEADER`，從外部登入一次，確認登入裝置頁顯示的是外部 IP 的遮罩。
   - 確認無誤後，才開啟 `SHOP_SECURITY_LOGIN_IP_LIMIT_ENABLED`。
6. **第三方登入與推播**：作者完成 `OAUTH_PUSH_SETUP.md` A1–A4 後，先在沙盒、再到正式機，依 B 節啟用並驗收。
   - Web Push：用 `java tools/push/GenerateVapidKeys.java` 為每個環境各產生一組 VAPID 金鑰。
   - FCM：掛載服務帳號 JSON 檔。
   - App Links：依作者提供的 App 簽章 SHA-256，在網站根目錄提供 `/.well-known/assetlinks.json`。
7. **關閉舊版直接下單**（`SHOP_CHECKOUT_LEGACY_DIRECT_ENABLED=false`）：**最後才做**。前提是新版 App（直接預購改走統一結帳）已發布，且舊版 App 使用者已更新。關閉後要確認新版 Web 和 App 的立即購買、直接預購都正常，舊的 requestId 也仍能重送。
8. **3D**：作者同意模型授權之前不做。之後照 `MODEL_3D_PIPELINE.md` 先做 3–5 款，用 `glb_report.py` 檢查並人工比對；品質不足的商品維持圖片展示。

## 回報格式

每一步回報以下內容：
- 開關與設定（不含任何秘密）。
- 備份檔與時間。
- 沙盒與正式機的驗收結果（實際的 HTTP 狀態與數字）。
- 監看結果。
- 遇到的問題與處理方式。
- 尚待作者處理的項目。

未執行或失敗的項目，不能寫成完成。
