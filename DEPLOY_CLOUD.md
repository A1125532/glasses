# 雲端部署指南（做法 A）

本專案是 **瀏覽器 + 後端 API**，手機出門只需 **網路 + 瀏覽器**，不必開筆電。

雲端容器內 **不包含 Whisper 與本機麥克風套件**，`/transcribe` 會回傳提示；請用網頁 **文字輸入** 導航（HTTPS 下也可再試錄音，但需自行加大記憶體並安裝 Whisper）。

---

## 一、事前準備

1. 程式碼已上傳到 **GitHub**（公開或私有皆可）。
2. 準備好以下 **機密**（勿提交到 Git）：
   - **OpenAI API Key**（`chat_utils` 用）
   - **Google Maps API Key**（導航／路線用）

---

## 二、Railway（建議，步驟簡單）

1. 開啟 **https://railway.app** → 用 GitHub 登入。
2. **New Project** → **Deploy from GitHub repo** → 選你的 `Pi` 專案。
3. Railway 偵測到 `Dockerfile` 會自動用 Docker 建置。
4. 進入專案 → **Variables** → 新增環境變數（見下方「環境變數列表」）。
5. **Settings** → **Networking** → **Generate Domain**，得到 `https://xxxxx.up.railway.app`。
6. 手機瀏覽器開：`https://你的網址/app`  
   （**必須加 `/app`**）

---

## 三、Render（免費額度較慢，可試）

1. **https://render.com** → 註冊 → **New** → **Web Service**。
2. **Connect repository** → 選 GitHub 專案。
3. **Runtime**：Docker  
   **Instance type**：Free（或付費較穩）
4. **Environment** 填入下方變數。
5. 部署完成後，網址類似 `https://xxx.onrender.com`，手機開：`https://xxx.onrender.com/app`

---

## 四、環境變數（在 Railway / Render 後台設定）

| 變數名稱 | 說明 |
|----------|------|
| `OPENAI_API_KEY` | OpenAI API Key（必填，覆蓋本機寫死的 key） |
| `GOOGLE_MAPS_API_KEY` | Google Maps / Directions / Geocoding 用 |
| `LOCATION_MODE` | 建議設 **`wifi`** 或讓伺服器用 IP 定位；雲端 Linux 預設 `gps` 無硬體會 fallback 到 IP |

程式已改為：**優先讀環境變數**，未再寫入文件。

---

## 五、本機用 Docker 測試

```bash
cd Pi
docker build -t pi-ai .
docker run -p 8000:8000 -e OPENAI_API_KEY=你的key -e GOOGLE_MAPS_API_KEY=你的key pi-ai
```

瀏覽器開：`http://127.0.0.1:8000/app`

---

## 六、注意事項

| 項目 | 說明 |
|------|------|
| 免費額度 | 冷啟動可能慢、可能休眠，簡報前可先點一次喚醒 |
| 費用 | OpenAI / Google Maps 依呼叫量計費，請設 API 上限 |
| 金鑰 | 絕對不要將金鑰提交到 GitHub 公開庫 |
| 語音 | 雲端預設 **不裝 Whisper**；要語音辨識需加大記憶體並改用完整 `requirements.txt` 自建映像 |

---

## 七、部署後檢查

- 開：`https://你的網址/` → 應看到 JSON `{"status":"ok",...}`
- 開：`https://你的網址/app` → 看到語音導航頁面
- 用 **文字輸入** 測一句「帶我去台北車站」

---

若你使用 **Railway** 遇到建置錯誤，把 **Build Logs** 最後幾行貼出來，可再對應修改 `Dockerfile` 或依賴。
