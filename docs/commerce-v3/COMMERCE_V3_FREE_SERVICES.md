# Commerce V3 免費服務啟用待辦

## P6 OIDC／推播（尚未啟用）

本 repo 原本沒有此檔；依 API 契約 §7 補上。程式測試只使用內建 127.0.0.1 OIDC issuer 與 MockPushProvider，不需要購買服務或提供真實帳號。V41 需先完成受控切換與隔離整合驗證，私有 env keys 見 SERVER_HANDOFF。

- [ ] Google：由作者建立 OAuth client、確認最新免費方案／審核要求，註冊 exact HTTPS web callback 與 App redirect，私下提供 issuer／client id／secret；不得用正式顧客做首次驗收。
- [ ] LINE：由作者申請 Login channel、確認 PKCE／discovery／RS256 或 HS256 政策、callback 白名單與 channel secret，隔離帳號驗證 LINK、LOGIN、解除、撤銷。
- [ ] Apple：由作者確認平台帳號／可能費用後再啟用；沒有必須付費的默認授權。準備 Services ID／Team ID／Key ID／PKCS8 私鑰及 web／App redirect；核對供應商的 response mode（若要求 form_post，須另做有界且精確的 callback 適配，不可廣泛豁免 CSRF）。目前契約 callback 是 GET，不能宣稱 Apple 實測可用。現行實作對 Apple 只送 `scope=openid`＋`response_mode=query`（Apple 要求有 name／email scope 時必須 form_post），因此 Apple 登入不會預填 Email；若要取得 Email，需另做 form_post callback（跨站 POST，需另設 SameSite=None 的綁定 Cookie）。
- [ ] Web Push：自架 VAPID key pair，不進 Git；另實作 WebPushProvider（RFC Web Push payload encryption／VAPID），加入有界 timeout／lease／fencing／未知回應核對，隔離瀏覽器與 iOS／Android 訂閱、410 停用測試。現階段只有 interface 與 config，未加真實 sender。
- [ ] FCM：作者建立 Firebase project、確認免費配額與最新條款；服務帳號檔放私有唯讀掛載。另實作 FcmPushProvider HTTP v1／OAuth、重試與 UNREGISTERED，再用隔離 App 裝置驗收。不得把 service account JSON 或 token 放 repo。
- [ ] P11 行銷同意與退訂政策上線前，PROMOTION 保持預設全關；任何真服務啟用先檢視隱私、配額、費用與資料外送範圍。

以上都為待辦，未申請 client、未連 Google／LINE／Apple／FCM，沒有真推播或商店驗收證據。
