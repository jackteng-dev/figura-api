# Figura 超商圖資

使用 [Geofabrik Taiwan](https://download.geofabrik.de/asia/taiwan.html) 的 OSM 擷取檔。門市資料 © OpenStreetMap contributors，依 [ODbL 1.0](https://www.openstreetmap.org/copyright) 提供。地圖內可下載使用中的完整衍生門市清單。僅為模擬物流展示，非超商官方取貨資格名冊。

## 快取

Linux 主機的 figura-pickup-refresh.timer 每週日台灣時間 04:20 起十分鐘內更新，服務失敗後間隔一小時重試，最多三次啟動。以一般帳號執行，使用獨立 Python 3.14 環境及 osmium 4.4.0、shapely 2.2.0。以 TLS 下載當週 PBF 和檔案檢查碼，只從標有 shop=convenience 的四個品牌擷取位置，以行政區邊界補齊縣市鄉鎮。店名、官方店號與詳細地址缺漏則留空。只保留同品牌相同五位小數座標中較完整的一筆。同一來源編號若地址或座標等內容改變，須重新選店。

時間、涵蓋範圍、筆數、缺漏檢查通過後才原子替換 /var/lib/figura-pickup/catalog.json。figura-pickup-deliver.timer 每分鐘比對並於容器更新或快取變更時複製該公開資料到 /tmp/figura-pickup-v1.json。沒有容器網路變更。服務與指令檔由 root 持有，分別位於 /etc/systemd/system/ 和 /usr/local/lib/figura-pickup/。以 systemctl list-timers 'figura-pickup-*'、journalctl -u figura-pickup-refresh -u figura-pickup-deliver 查看狀態。若上游資料量意外下跌，先核對來源，不要清除最後可用的快取。新容器啟動後可能需要約一分鐘取得快取。

## 本機

可在獨立環境執行 python tools/pickup/extract.py taiwan.osm.pbf <本機忽略目錄>/catalog.json，再以 figura.pickup.path 指向該檔。未載入快取時目錄為空，宅配仍可使用。單元及整合測試使用 src/test/resources/pickup.json 的合成資料。圖資不進 Git。
