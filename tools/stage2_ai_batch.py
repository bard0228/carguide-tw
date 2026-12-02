#!/usr/bin/env python3
"""
CarGuide TW — Stage 2 Gemini Vision Batch Annotator (Option A: Local Auto-Labeling)

用法（若選擇在自己電腦用 Gemini API Key 全自動判讀）：
    set GEMINI_API_KEY=你的API_KEY
    py stage2_ai_batch.py

會讀取 stage2_images/manifest.json 與圖片，產出 stage2_predictions.json，
之後可直接用 stage2_review.html 做極速人工抽檢並匯出 verified_lanes.json。
"""

from __future__ import annotations

import base64
import json
import os
import sys
import time
import urllib.request
from pathlib import Path

API_KEY = os.environ.get("GEMINI_API_KEY", "").strip()
IMAGES_DIR = Path("stage2_images")
OUT_PATH = Path("stage2_predictions.json")
MODEL = "gemini-2.5-flash"

PROMPT = """你是台灣交通標線判讀專家。這是一張「車頭朝上（底部青色箭頭代表行車前進方向 ↑）」的正射航拍圖。
請只看「靠近畫面中央下方、順著青色箭頭前進方向」的該側車道地面標線（停止線前），回傳嚴格 JSON：
{
  "lanes": 整數(1~6，若被高架橋頂/樹蔭/建物完全遮擋無法判斷則填 0),
  "turn_lanes": "OSM格式字串，由左至右以 | 分隔，每線道可組合 ; 例如 left|through|through;right 或 through|through|through;slight_right，無法判斷填 null",
  "confidence": "high" | "medium" | "low",
  "occluded": true 或 false,
  "notes": "簡短繁中備註"
}"""


def call_gemini(img_path: Path) -> dict:
    url = f"https://generativelanguage.googleapis.com/v1beta/models/{MODEL}:generateContent?key={API_KEY}"
    b64 = base64.b64encode(img_path.read_bytes()).decode("ascii")
    payload = {
        "contents": [{
            "parts": [
                {"text": PROMPT},
                {"inline_data": {"mime_type": "image/jpeg", "data": b64}}
            ]
        }],
        "generationConfig": {"responseMimeType": "application/json", "temperature": 0.1}
    }
    req = urllib.request.Request(
        url,
        data=json.dumps(payload).encode("utf-8"),
        headers={"Content-Type": "application/json"},
    )
    with urllib.request.urlopen(req, timeout=30) as resp:
        body = json.loads(resp.read().decode("utf-8"))
    text = body["candidates"][0]["content"]["parts"][0]["text"]
    return json.loads(text)


def main() -> None:
    if not API_KEY:
        print("❌ 請先設定環境變數 GEMINI_API_KEY，例如：set GEMINI_API_KEY=AIza...")
        sys.exit(1)
    manifest_path = IMAGES_DIR / "manifest.json"
    if not manifest_path.exists():
        print("❌ 找不到 stage2_images/manifest.json，請先執行 stage2_fetch_junctions.py")
        sys.exit(1)

    manifest = [m for m in json.loads(manifest_path.read_text(encoding="utf-8")) if m.get("status") == "ok"]
    existing = {}
    if OUT_PATH.exists():
        for r in json.loads(OUT_PATH.read_text(encoding="utf-8")):
            existing[r["id"]] = r

    results = list(existing.values())
    for idx, item in enumerate(manifest, 1):
        if item["id"] in existing:
            continue
        img_path = IMAGES_DIR / item["file"]
        try:
            pred = call_gemini(img_path)
            rec = {**item, **pred, "verified": False}
            print(f"[{idx}/{len(manifest)}] #{item['id']} {item['name']} -> {pred.get('turn_lanes')} ({pred.get('confidence')})")
        except Exception as e:
            rec = {**item, "lanes": 0, "turn_lanes": None, "confidence": "low", "occluded": True, "notes": str(e), "verified": False}
            print(f"[{idx}/{len(manifest)}] ❌ #{item['id']} -> {e}")
        results.append(rec)
        if idx % 10 == 0:
            OUT_PATH.write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")
        time.sleep(0.2)

    results.sort(key=lambda x: x["id"])
    OUT_PATH.write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\n✅ 已儲存 {len(results)} 筆辨識結果至 {OUT_PATH}")


if __name__ == "__main__":
    main()
