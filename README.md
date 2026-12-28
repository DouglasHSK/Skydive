# SkyDive Mobile & Typless (Android)

> **OpenAI Skydive & Typless-inspired real-time Android screen-use agent, glass annotation tutor, and AI voice dictation engine**, aligned with the SkyDive & Typless User Requirements Specification (UR) and powered by **DeepSeek (`deepseek-flash` V4.1 Flash Vision)** plus 11 other AI providers.
>
> 專為 Android 手機打造的 **SkyDive 即時螢幕操控 ＋ Typless 智能語音打字 ＋ 雙色動畫音波懸浮圓球** 一體化原生 App，香港繁中／廣東話優先。

---

## ✨ Key Features / 核心功能 (`v2.0.0`)

| Module / 模組 | Android Native Implementation / 實作亮點 |
|---|---|
| **Floating Animated Orb & Toast Bubble** | **5 態雙色高對比動畫音波圓球**（`IDLE` 深岩灰暗底、`SKYDIVE_LISTEN` 電光藍 / 說話轉珊瑚紅、`TYPLESS_LISTEN` 翠綠、`WORKING` 琥珀金旋轉光環、`SPEAKING` 皇室紫）＋ 即時麥克風 RMS 音波跳動 ＋ 非阻擋側邊提示氣泡。<br>手勢：**點一下＝SkyDive 語音 · 長按＝✍ Typless 語音打字 · 雙擊＝展開控制列 · 拖曳＝自由移動**；支援執行時自動縮細與閒置自動縮細 |
| **SkyDive Three Modes (`Act` / `Guide` / `Ask`)** | **`Act`（自動操作）**：多動作批次執行（單回合最多連續點＋打字＋送出）、`open_app` 多步續行防護（避免剛打開 App 就提前結束）、青色動畫游標與波紋；<br>**`Guide`（玻璃標註教學）**：零觸碰於螢幕上繪製帶步驟編號（`1.`, `2.`）的圓圈、高亮框、箭頭與浮動字卡；<br>**`Ask`（畫面問答）**：分析目前畫面並直接透過氣泡與粵語語音回答 |
| **Typless 智能語音打字** | 在 WhatsApp、Gmail、備忘錄或任何 App 游標下長按圓球（或點 ✍ / 通知欄快捷鍵）直接講廣東話或中英混合；支援可開關之 **AI 潤飾**（去除「呃、嗯、即係」贅字、自動修正口誤）、**4 種輸出風格**（自動語氣／繁體書面語／自然港式粵語／地道英文）、**個人詞庫**、可選自動按 Enter、以及**無損備份／還原原有剪貼簿**貼入游標 |
| **12 AI Providers & Fast Inference** | 內建 **12 組供應商預設**（DeepSeek、OpenAI、Google Gemini、OpenRouter、Qwen 國內／國際、Zhipu GLM、SiliconFlow、Groq、Anthropic Claude、本地 Ollama、Custom）；提供 **DeepSeek 極速去思考開關 (`disable_thinking`)**、截斷自動倍增 `max_tokens` 重試、**視覺失敗自動降級純 UI Tree**、`max_steps=0`（無限步數）、以及 `<think>` / DeepSeek DSML / `<tool_call>` 容錯解析 |
| **Continuous Voice & Cantonese TTS** | 廣東話 (`zh-HK`)／繁中 (`zh-TW`)／普通話 (`zh-CN`)／English 持續待機收音，任務執行中暫停倒數並支援廣東話急停詞（`停手`、`唔好郁`、`咪郁`、`收手`、`stop`）與中途插話改向（`↪ 插話`）；執行完後依設定秒數（5–120 秒或手動關閉）自動關麥。內建 **TTS Markdown／網址清理**、語速調整（`-25%..+40%`）、粵語聲線選擇、獨立 SkyDive／Typless 開關、懸浮列 `🔊/🔇` 一鍵靜音與 TTS 防回音 |
| **Token & Cost Tracker + Redacted Logs** | 即時解析各家 API 回傳 Token（含 DeepSeek Cache Hit、高峰／離峰半價自動判斷與 OpenRouter 實報 `cost`；無回傳時自動 `~估算`），以 **USD + HKD** 統計今次／今日／累計與各模型明細（涵蓋 SkyDive 與 Typless）。內建自動遮罩 `Bearer` / `sk-...` 的診斷日誌 |
| **Safety Guard & Quick Close** | 傳送訊息、刪除、付款、密碼、授權等高風險動作自動展開並彈出 **Approve / Cancel** 確認卡；**滑走系統通知列**即可一鍵停止 Skydive、靜音並關閉懸浮球／列；執行時按**音量減鍵**立即接管 |

---

## 📦 Download & Install / 下載與安裝

- **最新預編譯 Release APK（已 R8 最佳化並通過 APK v2 簽章驗證，2.5 MB）**：
  - [`dist/SkydiveMobile-v2.0.1.apk`](dist/SkydiveMobile-v2.0.1.apk)
- **系統需求**：Android 11+（API 30 以上）

### 快速上手
1. 安裝並開啟 **SkyDive Mobile** → 到 **Provider** 分頁選擇 **DeepSeek**（或其他 11 種 Provider）並貼上 API Key → 點 **測試 API 連線**。
2. 回到 **Skydive** 首頁授權 **無障礙服務**、**懸浮視窗** 與 **麥克風**。
   - *Android 13+ / Samsung One UI 若無障礙顯示「受限制設定」灰色無法開啟，請先在無障礙頁點一次 `Skydive Mobile Agent`，再回 App 首頁點黃色提示列進 **App 資訊 → 右上角 `⋮` → 允許受限制的設定** 即可解鎖。*
3. 點 **「啟動 Skydive 懸浮球」**，切到任何 App 即可使用：
   - **點一下圓球**：開始／停止 SkyDive 語音操控
   - **長按圓球**：開始／停止 ✍ Typless 語音打字（直接貼入目前輸入框）
   - **雙擊圓球**：展開完整控制列（切換 `ACT/GUIDE/ASK`、打字、開關 `🔊/🔇`、檢視即時 Token/費用）
   - **滑走系統通知**：立刻停止 Skydive 並關閉懸浮球

---

## 🏗️ Project Architecture / 專案架構

```text
app/src/main/java/com/skydive/mobile/
├── MainActivity.kt                        # 4 分頁主介面 (Skydive / Typless / Provider / 設定與用量)
├── SkydiveApp.kt                          # Application 單例容器
├── accessibility/
│   └── SkydiveAccessibilityService.kt     # 截圖、UI Tree、手勢派發、無損剪貼簿游標貼上、音量鍵急停
├── agent/
│   ├── AgentModels.kt                     # 動作批次計畫、步驟標註與狀態模型
│   ├── SafetyGuard.kt                     # 中英文高風險動作攔截
│   └── SkydiveAgentEngine.kt              # Act/Guide/Ask 引擎、多動作批次、open_app 續行防護、粵語急停
├── typless/
│   └── TyplessEngine.kt                   # 全局 AI 語音打字與 4 風格改寫引擎
├── data/
│   ├── SkydiveConfig.kt                   # 12 組 Provider、Typless、TTS、Orb 與麥克風設定儲存
│   ├── UsageTracker.kt                    # Token/費用累計、DeepSeek 高峰/離峰與 Cache 計價、Fallback 估算
│   └── RedactingLogger.kt                 # 敏感憑證自動遮罩診斷日誌
├── llm/
│   ├── ActionJsonParser.kt                # JSON 批次、<think>、DeepSeek DSML 與 <tool_call> 解析器
│   └── LlmClient.kt                       # OpenAI-Compat / Anthropic 客戶端、去思考、視覺降級與 Typless 潤飾
├── overlay/
│   ├── FloatingOrbView.kt                 # 5 態雙色動畫音波圓球
│   ├── AnnotationOverlayView.kt           # 全螢幕穿透畫布：青色游標、波紋與帶步驟號 Guide 標註
│   ├── SkydiveOverlayService.kt           # 懸浮圓球/展開列切換、提示氣泡、自動縮細與通知滑除關閉
│   └── VoiceController.kt                 # 持續收音、RMS 振幅、粵語 TTS 清理與聲線/語速控制
└── ui/
    ├── SkydiveScreens.kt                  # Jetpack Compose Material 3 四分頁設定與試用介面
    └── SkydiveTheme.kt                    # 深色太空藍主題配色
```

---

## 🛠️ Build & Test From Source / 從原始碼編譯與測試

```bash
# Run full unit test suite (12 providers, DSML/batch parser, Cantonese stop words, TTS sanitizer, pricing, secret redaction)
gradle testDebugUnitTest

# Build compact R8-minified release APK
gradle assembleRelease
```

---

## 📋 Changelog / 版本紀錄

- **v2.0.1** — 任務完成或停止後 1 秒自動清除畫面上所有標註（圓圈、方框、箭頭、字卡）與動畫游標，不再殘留阻擋畫面。
- **v2.0.0** — 全面對齊 SkyDive & Typless UR：新增 **5 態雙色動畫音波懸浮圓球 + 提示氣泡 + 自動縮細**、完整 **Typless 智能語音打字**（4 種風格／詞庫／無損剪貼簿貼上）、**12 組 AI Provider + DeepSeek 極速去思考**、**`Ask` 畫面問答模式**、多動作批次、DSML/`<tool_call>`/`<think>` 解析、`open_app` 續行防護、`max_steps=0` 無限步數、視覺自動降級、廣東話 TTS 清理／語速／聲線試聽，以及自動遮罩密鑰診斷日誌。
- **v1.3.0** — 滑走系統通知自動停止 Skydive 並關閉懸浮列；懸浮列新增 `🔊/🔇` TTS 開關圖示。
- **v1.2.0** — 麥克風升級為持續待機模式，執行完成後依可設定秒數（5–120 秒或手動關閉）自動關麥。
- **v1.1.0** — 新增即時 AI Token 與 USD/HKD 費用追蹤（含 DeepSeek 高峰／離峰半價與 Cache Hit 優惠）。
- **v1.0.0** — 初版發布：OpenAI Skydive 風格懸浮列、截圖＋UI Tree 雙感知、Act/Guide 雙模式與多 Provider 支援。
