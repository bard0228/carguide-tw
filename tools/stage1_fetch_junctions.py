#!/usr/bin/env python3
"""
CarGuide TW — Stage 1 Orthophoto Junction Capture Script (20 Commute Junctions)

功能：
1. 針對大里 ↔ 太平/東區/北區通勤路線的 20 個核心路口，直接向台灣內政部國土測繪中心 (NLSC)
   官方免費正射航拍圖磚 (PHOTO2, Zoom 19) 下載高清正射影像（若失敗自動切換 Esri World Imagery）。
2. 自動以「停止線前 25 公尺」為中心，並將影像旋轉為【車頭朝上 (Heading-Up)】，方便 AI 與人工判讀車道線與箭頭。
3. 產出 stage1_images/ 與 stage1_images.zip，直接上傳給 AI 即可完成免費 20 路口辨識測試！

使用方式（Windows / macOS / Linux 皆適用）：
    pip install pillow
    python stage1_fetch_junctions.py
"""

from __future__ import annotations

import io
import json
import math
import os
import sys
import time
import urllib.request
import zipfile
from pathlib import Path

try:
    from PIL import Image, ImageDraw
except ImportError:
    print("❌ 缺少 Pillow 套件，請先執行：")
    print("   pip install pillow")
    sys.exit(1)

OUTPUT_DIR = Path("stage1_images")
ZIP_PATH = Path("stage1_images.zip")
ZOOM = 19
CROP_SIZE = 640
BACK_OFFSET_METERS = 25.0  # 往回退 25 公尺，讓停止線前的地上車道箭頭剛好落在畫面中央

# 官方正射圖磚來源（優先台灣內政部國土測繪中心 PHOTO2，備援 Esri 高清航拍）
TILE_SOURCES = [
    ("NLSC_PHOTO2", "https://wmts.nlsc.gov.tw/wmts/PHOTO2/default/GoogleMapsCompatible/{z}/{y}/{x}"),
    ("ESRI_WORLD", "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"),
]

# 20 個通勤核心路口（對應 taiwan_roads.sqlite 真實節點與行車方向）
JUNCTIONS = [
    # === 去程：大里 → 北/東區 (10 個) ===
    {"id": "01", "route": "outbound", "node_id": 2241339341, "lat": 24.07803, "lng": 120.69160, "heading": 285, "name": "東南路x西湖路_西行"},
    {"id": "02", "route": "outbound", "node_id": 1647308179, "lat": 24.07699, "lng": 120.68333, "heading": 270, "name": "西湖路x環中東路七段_西行"},
    {"id": "03", "route": "outbound", "node_id": 9435636332, "lat": 24.08029, "lng": 120.68240, "heading": 10,  "name": "草湖交流道北上匝道口"},
    {"id": "04", "route": "outbound", "node_id": 2154808081, "lat": 24.11096, "lng": 120.69680, "heading": 28,  "name": "台74北上大里一出口分流"},
    {"id": "05", "route": "outbound", "node_id": 2154808109, "lat": 24.13226, "lng": 120.70748, "heading": 25,  "name": "台74北上太平振興出口"},
    {"id": "06", "route": "outbound", "node_id": 2156016215, "lat": 24.12422, "lng": 120.70151, "heading": 22,  "name": "大里一匝道下環中東路五段"},
    {"id": "07", "route": "outbound", "node_id": 5075349554, "lat": 24.12975, "lng": 120.70611, "heading": 25,  "name": "環中東路五段x振興路_北行"},
    {"id": "08", "route": "outbound", "node_id": 3426698313, "lat": 24.14278, "lng": 120.69705, "heading": 270, "name": "自由路四段x東光路_西行"},
    {"id": "09", "route": "outbound", "node_id": 1245798065, "lat": 24.14276, "lng": 120.69446, "heading": 270, "name": "自由路三段x進化路_西行"},
    {"id": "10", "route": "outbound", "node_id": 369673990,  "lat": 24.14791, "lng": 120.69446, "heading": 0,   "name": "進化路x精武路_北行"},
    # === 回程：北/東區 → 大里 (10 個) ===
    {"id": "11", "route": "return",   "node_id": 2217884303, "lat": 24.14831, "lng": 120.69436, "heading": 180, "name": "進化路南行_近力行路"},
    {"id": "12", "route": "return",   "node_id": 1245798091, "lat": 24.14790, "lng": 120.69435, "heading": 180, "name": "進化路x精武路_南行"},
    {"id": "13", "route": "return",   "node_id": 3022483285, "lat": 24.14791, "lng": 120.69801, "heading": 7,   "name": "東光路x精武路_北行"},
    {"id": "14", "route": "return",   "node_id": 369672233,  "lat": 24.14962, "lng": 120.71050, "heading": 90,  "name": "中山路四段x樹德路_東行"},
    {"id": "15", "route": "return",   "node_id": 2154790863, "lat": 24.15747, "lng": 120.71739, "heading": 200, "name": "台74南下太原交流道"},
    {"id": "16", "route": "return",   "node_id": 2154790862, "lat": 24.15488, "lng": 120.71697, "heading": 202, "name": "台74南下太平交流道"},
    {"id": "17", "route": "return",   "node_id": 5075349554, "lat": 24.12975, "lng": 120.70611, "heading": 205, "name": "環中東路四段x振興路_南行"},
    {"id": "18", "route": "return",   "node_id": 11302113119,"lat": 24.08556, "lng": 120.68306, "heading": 192, "name": "台74南下34草湖下匝道分流"},
    {"id": "19", "route": "return",   "node_id": 9435636333, "lat": 24.08033, "lng": 120.68209, "heading": 188, "name": "草湖交流道下平面出口"},
    {"id": "20", "route": "return",   "node_id": 1608966229, "lat": 24.07312, "lng": 120.69315, "heading": 115, "name": "草湖路x大峰橋_東行"},
]


def offset_latlng(lat: float, lng: float, bearing_deg: float, meters: float) -> tuple[float, float]:
    rad = math.radians(bearing_deg)
    dlat = (math.cos(rad) * meters) / 111320.0
    dlng = (math.sin(rad) * meters) / (111320.0 * math.cos(math.radians(lat)))
    return lat + dlat, lng + dlng


def latlng_to_tile_float(lat: float, lng: float, zoom: int) -> tuple[float, float]:
    n = 2.0 ** zoom
    x = (lng + 180.0) / 360.0 * n
    lat_rad = math.radians(lat)
    y = (1.0 - math.asinh(math.tan(lat_rad)) / math.pi) / 2.0 * n
    return x, y


def fetch_tile(z: int, x: int, y: int) -> tuple[Image.Image, str]:
    headers = {"User-Agent": "CarGuideTW-Stage1-Pilot/1.0"}
    last_err = None
    for src_name, url_tpl in TILE_SOURCES:
        url = url_tpl.format(z=z, x=x, y=y)
        try:
            req = urllib.request.Request(url, headers=headers)
            with urllib.request.urlopen(req, timeout=12) as resp:
                data = resp.read()
                img = Image.open(io.BytesIO(data)).convert("RGB")
                return img, src_name
        except Exception as e:
            last_err = e
    raise RuntimeError(f"All tile sources failed for {z}/{x}/{y}: {last_err}")


def capture_heading_up(lat: float, lng: float, heading_deg: float, label: str) -> tuple[Image.Image, str]:
    # 往車行反方向退 25 公尺，讓停止線前方的車道標線位於中央
    center_lat, center_lng = offset_latlng(lat, lng, (heading_deg + 180.0) % 360.0, BACK_OFFSET_METERS)
    tx_f, ty_f = latlng_to_tile_float(center_lat, center_lng, ZOOM)
    tx_c, ty_c = int(math.floor(tx_f)), int(math.floor(ty_f))

    # 拼接 5x5 圖磚 (1280x1280) 確保旋轉 45 度後四邊都不留黑邊
    radius = 2
    grid_n = radius * 2 + 1
    mosaic = Image.new("RGB", (grid_n * 256, grid_n * 256))
    used_source = "UNKNOWN"

    for dy in range(-radius, radius + 1):
        for dx in range(-radius, radius + 1):
            tile_img, src = fetch_tile(ZOOM, tx_c + dx, ty_c + dy)
            used_source = src
            mosaic.paste(tile_img, ((dx + radius) * 256, (dy + radius) * 256))

    # 計算中心點在 mosaic 上的精確像素座標
    px = (tx_f - (tx_c - radius)) * 256.0
    py = (ty_f - (ty_c - radius)) * 256.0

    # 先以目標點為中心裁出 960x960，再逆時針旋轉 (+heading_deg) 讓車頭朝正上方 (12 點鐘)
    pre_half = 480
    left = int(round(px - pre_half))
    top = int(round(py - pre_half))
    sub = mosaic.crop((left, top, left + pre_half * 2, top + pre_half * 2))
    rotated = sub.rotate(heading_deg, resample=Image.BICUBIC, expand=False)

    # 裁切最終 640x640 正方形
    margin = (pre_half * 2 - CROP_SIZE) // 2
    final_img = rotated.crop((margin, margin, margin + CROP_SIZE, margin + CROP_SIZE))

    # 在底部加上不遮擋車道的小型方向箭頭指示 (行車方向 ↑) 與左上角編號
    draw = ImageDraw.Draw(final_img)
    cx = CROP_SIZE // 2
    draw.polygon([(cx, CROP_SIZE - 42), (cx - 12, CROP_SIZE - 18), (cx + 12, CROP_SIZE - 18)], fill=(0, 229, 255))
    draw.rectangle([8, 8, 220, 30], fill=(15, 23, 42))
    draw.text((14, 13), f"{label}  HDG:{heading_deg}deg", fill=(255, 255, 255))

    return final_img, used_source


def main() -> None:
    OUTPUT_DIR.mkdir(parents=True, exist_ok=True)
    manifest = []

    print(f"🚀 開始抓取階段一 {len(JUNCTIONS)} 個通勤路口正射航拍圖 (Zoom {ZOOM}, 車頭朝上)...")
    for idx, item in enumerate(JUNCTIONS, 1):
        filename = f"{item['id']}_node{item['node_id']}_{item['name']}.jpg"
        out_path = OUTPUT_DIR / filename
        try:
            img, src = capture_heading_up(
                lat=item["lat"],
                lng=item["lng"],
                heading_deg=item["heading"],
                label=f"#{item['id']} node:{item['node_id']}",
            )
            img.save(out_path, quality=92)
            manifest.append({**item, "file": filename, "source": src, "status": "ok"})
            print(f"  [{idx:02d}/{len(JUNCTIONS)}] ✅ {filename} ({src})")
        except Exception as e:
            manifest.append({**item, "file": filename, "source": None, "status": f"error: {e}"})
            print(f"  [{idx:02d}/{len(JUNCTIONS)}] ❌ {filename} -> {e}")
        time.sleep(0.15)

    manifest_path = OUTPUT_DIR / "manifest.json"
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")

    with zipfile.ZipFile(ZIP_PATH, "w", zipfile.ZIP_DEFLATED) as zf:
        for p in sorted(OUTPUT_DIR.iterdir()):
            zf.write(p, arcname=p.name)

    ok_cnt = sum(1 for m in manifest if m["status"] == "ok")
    print(f"\n🎉 完成！成功 {ok_cnt}/{len(JUNCTIONS)} 張")
    print(f"📦 請將壓縮檔「{ZIP_PATH.resolve()}」上傳到對話給我，我馬上為您做 AI 車道標線判讀！")


if __name__ == "__main__":
    main()
