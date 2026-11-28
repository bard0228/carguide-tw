# CarGuide TW（台灣車道與高架輔助導航系統）

原生 Android（Kotlin + Jetpack Compose）台灣複雜路口、車道與高架／平面輔助導航系統。

## 架構與核心原則
- **ADR-001**：被動監聽 Google Maps 導航通知（`NotificationListenerService`）＋ 離線台灣 OSM SQLite 空間索引（R*Tree）＋ 可編輯 `hotfix_interchanges.json`，免 Root、無 AccessibilityService、零雲端延遲。
- **ADR-002**：Android Auto 事件驅動 Coolwalk 媒體副卡 ＋ 單一主導導航 TTS（`USAGE_ASSISTANCE_NAVIGATION_GUIDANCE` + `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`）。
- **ADR-003**：嚴格降級（Strict Fallback）——完全不使用消費級 GPS 海拔或氣壓計判別高架／平面；缺真實車道或速限資料時強制隱藏，絕不捏造假資料。
- **明確不做（Out of Scope）**：絕不實作測速照相、區間測速、科技執法通報、紅綠燈倒數推算、重複顯示總剩餘時間/距離（ETA）、陀螺儀自動切換 HUD。
- **視覺系統**：支援深淺切換之 Liquid Glass UI（Pixel 10 Pro 行動版最佳化，零 Emoji、扁平粗線條向量圖示與彈簧動效）；車機副卡與前檔鏡像 HUD 維持純黑極高對比。

## 模組結構（Ticket #1）
- `:core-model` — 不可變領域模型（`GuidanceEvent`, `LaneSlot`, `JunctionBranch`, `RoadElevationIntent`, `DisplayMode`, `ManeuverType`）
- `:core-parser` — `GoogleMapsNotificationListener`、繁體中文通知解析器（含連環轉向與否定詞優先判別）、`LARGE_ICON` 幾何分類器、5 秒異常降級狀態機
- `:feature-overlay` — Liquid Glass 雙主題系統、單視窗可點擊 Jetpack Compose 懸浮服務與扁平向量轉向箭頭
- `:app` — 主控台、權限引導、深淺主題切換與內建模擬導航通知驗證器

## 編譯與測試指令
```bash
./gradlew test testDebugUnitTest assembleDebug
```
