# Skydive Mobile (Android)

> **OpenAI Skydive-inspired real-time screen-use & voice-to-action assistant for Android**, powered by **DeepSeek (`deepseek-flash` V4.1 Flash Vision)** and multi-provider LLMs.
>
> 專為 Android 手機打造的 **OpenAI Skydive 風格即時螢幕操控與語音 AI 助理**，預設支援 **DeepSeek V4.1 Flash 原生視覺模型**，並可一鍵切換 OpenRouter、OpenAI、Anthropic Claude、Google Gemini、SiliconFlow 或本地 Ollama / vLLM。

---

## ✨ Key Features / 核心功能

| OpenAI Skydive Concept | Skydive Mobile (Android) Implementation |
|---|---|
| **Floating Skydive Bar** | 可拖曳的頂部懸浮膠囊列（`SYSTEM_ALERT_WINDOW`），顯示即時狀態燈、`ACT/GUIDE` 切換、語音倒數、文字展開欄、Token/費用即時條與紅色 **STOP** 急停鍵 |
| **Live Screen Seeing** | **雙重感知引擎**：Android 11+ `AccessibilityService.takeScreenshot()`（僅存於記憶體、不落地）＋ 結構化無障礙 **UI Tree 索引清單（0..1000 正規化座標）**，同時支援純 UI Tree 省流量極速模式 |
| **Direct Device Control** | 透過原生無障礙手勢執行 `tap`、`double_tap`、`long_press`、`type`（完整支援中文與 Enter）、`swipe`、`scroll`、`back`/`home`/`recents`/`notifications` 與模糊比對啟動 App（`open_app`） |
| **Act vs. Guide Mode** | **Act（自動操作）** 顯示滑動青色游標與點擊波紋代你操作；**Guide（畫面引導）** 在任何 App 上疊加圓圈、方框、箭頭與浮動教學字卡，只標示不代點 |
| **Continuous Voice + Text** | 支援廣東話（`zh-HK`）、繁中（`zh-TW`）、普通話（`zh-CN`）、English。開啟 🎤 後**持續待機不自動關**，執行期間暫停倒數並可中途語音改向或喊停；執行完成後依設定秒數（預設 15 秒，可調 5–120 秒或手動關閉）無輸入才自動關閉，並內建 TTS 防回音機制 |
| **Token & Cost Tracker** | 即時解析各家 API 回傳 Token 數（含 Cache Hit 與 OpenRouter 實報費用），內建 **DeepSeek 高峰／離峰半價自動判斷**與多模型費率表（可自訂 `$/1M` 單價），同步以 **USD + HKD** 呈現今次任務、今日、歷史累計與各模型明細 |
| **Safety Guard & Takeover** | 偵測到傳送訊息、刪除、付款、授權、密碼等高風險操作時自動暫停並高亮目標彈出 **Approve / Cancel** 確認卡；隨時按 **STOP** 或手機**音量減鍵**立即接管 |

---

## 🤖 Supported AI Providers / 支援的 AI 模型供應商

| Provider | Protocol | Default Model | Notes |
|---|---|---|---|
| **DeepSeek** *(Default)* | OpenAI-Compatible | `deepseek-flash` | DeepSeek-V4.1-Flash-1214 原生多模態視覺，內建高峰/離峰半價與 Cache Hit 精準計費 |
| **OpenRouter** | OpenAI-Compatible | `deepseek/deepseek-v4.1-flash` | 支援 DeepSeek、Gemini、Claude、GPT、Qwen-VL，自動讀取實報 `usage.cost` |
| **OpenAI** | OpenAI-Compatible | `gpt-5.4` | 亦支援 `gpt-4o`、`gpt-4.1-mini` |
| **Anthropic Claude** | Anthropic Messages API | `claude-sonnet-4-6` | 原生 `/v1/messages` 與 base64 圖片輸入、Cache 讀取統計 |
| **Google Gemini** | OpenAI-Compatible | `gemini-2.5-flash` | 亦支援 `gemini-2.5-pro` |
| **SiliconFlow** | OpenAI-Compatible | `Qwen/Qwen2.5-VL-72B-Instruct` | 支援 Qwen-VL 與 DeepSeek 系列 |
| **Custom / Local** | OpenAI-Compatible | `qwen2.5vl:7b` | 支援區域網路 Ollama / vLLM / 自建代理，預設費率 `$0`（可自訂） |

---

## 📦 Download & Install / 下載與安裝

- **最新預編譯 Release APK（已 R8 最佳化並通過 APK v2 簽章驗證，2.4 MB）**：
  - [`dist/SkydiveMobile-v1.3.0.apk`](dist/SkydiveMobile-v1.3.0.apk)
- **系統需求**：Android 11+（API 30 以上）

### 1. 設定 API Key
1. 安裝並開啟 **Skydive Mobile**。
2. 切到 **Provider** 分頁，選擇 **DeepSeek**（或其他 Provider），貼上 API Key。
3. 點擊 **「測試 API 連線 (Test Connection)」** 確認延遲與 Token 回應正常。

### 2. 授權 Android 權限
回到 **Skydive** 首頁依序開啟：
1. **無障礙服務（Accessibility）** → 開啟 **Skydive Mobile Agent**
2. **懸浮視窗權限（Draw over other apps）** → 允許顯示在其他應用程式上層
3. **麥克風權限（可選）** → 用於語音操控

> **Android 13+ / Samsung One UI「受限制設定 (Restricted Settings)」解鎖教學**
> 由於直接安裝 APK（非 Google Play），系統預設會把無障礙裡的 *Skydive Mobile Agent* 鎖成灰色：
> 1. 先在無障礙列表點一次 *Skydive Mobile Agent*（讓系統記錄嘗試）。
> 2. 回到 Skydive Mobile 首頁點擊黃色提示列 **「前往 App 資訊」**（或長按桌面圖示 → `ⓘ` 應用程式資訊）。
> 3. 點右上角 **`⋮`** → 選 **「允許受限制的設定」**（部分 Android 15+ 機型在頁面底部開關）並通過指紋／密碼驗證。
> 4. 再回到無障礙設定即可順利開啟 **Skydive Mobile Agent**。

### 3. 開始使用
點擊 **「啟動 Skydive 懸浮列」** 後切到任何 App：
- 點擊 **🎤** 說話（講完指令後會保持待機，執行完畢後顯示剩餘秒數倒數如 `● 14s`，無新輸入才自動關閉）。
- 點擊 **⌨** 輸入文字指令，或點擊 **`ACT` / `GUIDE`** 徽章即時切換自動操作與畫面教學模式。
- 隨時按 **STOP** 或手機**音量減鍵**立即停止接管。

---

## 🏗️ Project Architecture / 專案架構

```text
app/src/main/java/com/skydive/mobile/
├── MainActivity.kt                        # 主介面導覽 (Skydive / Provider / 用量與控制) 與權限引導
├── SkydiveApp.kt                          # Application 單例容器 (SettingsStore / UsageTracker / AgentEngine)
├── accessibility/
│   └── SkydiveAccessibilityService.kt     # Android 11+ takeScreenshot、UI Tree 擷取、手勢派發與音量鍵急停
├── agent/
│   ├── AgentModels.kt                     # 螢幕快照、正規化動作、標註與狀態機資料模型
│   ├── SafetyGuard.kt                     # 中英文高風險動作偵測與審核攔截
│   └── SkydiveAgentEngine.kt              # Observe → Think → Safeguard → Act/Guide 迴圈與中途轉向
├── data/
│   ├── SkydiveConfig.kt                   # 多 Provider 預設集、速度/安全/麥克風待機秒數等設定儲存
│   └── UsageTracker.kt                    # Token & 費用累計、DeepSeek 高峰/離峰與 Cache 計價、HKD 換算
├── llm/
│   ├── ActionJsonParser.kt                # 容錯 JSON / Markdown Fence 動作與標註解析器
│   └── LlmClient.kt                       # OpenAI-Compat 與 Anthropic Messages API 客戶端與 Usage 解析
├── overlay/
│   ├── AnnotationOverlayView.kt           # 全螢幕穿透畫布：動畫青色游標、波紋與 Guide 標註圖形
│   ├── SkydiveOverlayService.kt           # 懸浮控制列前景服務、即時用量列與高風險確認卡
│   └── VoiceController.kt                 # 持續語音待機、執行後自動倒數關閉與 TTS 防回音
└── ui/
    ├── SkydiveScreens.kt                  # Jetpack Compose Material 3 首頁、Provider 設定與用量控制頁
    └── SkydiveTheme.kt                    # 深色太空藍主題配色
```

---

## 🛠️ Build & Test From Source / 從原始碼編譯與測試

### Requirements
- JDK 17+ (tested on JDK 21)
- Android SDK (`compileSdk 35`, `minSdk 30`)
- Gradle 8.8+

### Commands

```bash
# Run unit tests (action parser, safety guard, DeepSeek pricing, mic idle timer)
gradle testDebugUnitTest

# Build compact R8-minified release APK
gradle assembleRelease

# Output APK:
# app/build/outputs/apk/release/app-release.apk
```

---

## 📋 Changelog / 版本紀錄

- **v1.3.0** — 支援滑走系統通知列即自動停止 Skydive、清除標註並關閉懸浮列；懸浮列新增一鍵切換 **TTS 語音回覆圖示（`🔊` / `🔇`）**，關閉時立即靜音。
- **v1.2.0** — 麥克風升級為持續待機模式，任務執行期間暫停倒數、完成後依可設定秒數（5–120 秒或手動關閉）無語音輸入自動關閉，懸浮列顯示即時倒數（`● 14s`）與 TTS 防回音。
- **v1.1.0** — 新增 AI Model Token 用量與費用追蹤（支援 DeepSeek 高峰/離峰半價與 Cache Hit 優惠、USD + HKD 雙幣顯示、各模型明細、懸浮列即時用量條與自訂費率），以及首頁一鍵跳轉 App 資訊解鎖受限制設定。
- **v1.0.0** — 初版發布：OpenAI Skydive 風格懸浮列、Android 11+ 螢幕截圖與 UI Tree 雙感知、Act / Guide 雙模式、游標動畫與畫面標註、安全審核與多 Provider（預設 DeepSeek V4.1 Flash Vision）。
