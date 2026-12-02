#!/usr/bin/env python3
"""
CarGuide TW — Stage 2 Multi-Threaded Orthophoto Capture Script (Taichung 438~1321 Junctions)

用法：
  1. 只抓大台中全部國道/台74線/交流道匝道 (438 張，約 1~2 分鐘)：
     py stage2_fetch_junctions.py --tier expressway

  2. 抓大台中高架/交流道 + 省道主幹道全部 (1,321 張，約 4~5 分鐘)：
     py stage2_fetch_junctions.py --tier all

支援斷點續傳（已抓過的圖片會自動跳過），並自動每 150 張切分成 stage2_batch_01.zip, 02.zip... 方便上傳或本地辨識。
"""

from __future__ import annotations

import argparse
import concurrent.futures
import io
import json
import math
import sys
import urllib.request
import zipfile
from pathlib import Path

try:
    from PIL import Image, ImageDraw
except ImportError:
    print("❌ 缺少 Pillow 套件，請先執行：py -m pip install pillow")
    sys.exit(1)

MANIFEST_URL = "https://raw.githubusercontent.com/bard0228/carguide-tw/main/tools/stage2_junctions.json"
MANIFEST_PATH = Path("stage2_junctions.json")
OUTPUT_DIR = Path("stage2_images")
ZOOM = 19
CROP_SIZE = 640
BACK_OFFSET_METERS = 25.0
BATCH_SIZE = 150

TILE_SOURCES = [
    ("NLSC_PHOTO2", "https://wmts.nlsc.gov.tw/wmts/PHOTO2/default/GoogleMapsCompatible/{z}/{y}/{x}"),
    ("ESRI_WORLD", "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"),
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
    headers = {"User-Agent": "CarGuideTW-Stage2-Batch/1.0"}
    last_err = None
    for src_name, url_tpl in TILE_SOURCES:
        url = url_tpl.format(z=z, x=x, y=y)
        try:
            req = urllib.request.Request(url, headers=headers)
            with urllib.request.urlopen(req, timeout=12) as resp:
                data = resp.read()
                return Image.open(io.BytesIO(data)).convert("RGB"), src_name
        except Exception as e:
            last_err = e
    raise RuntimeError(f"All tile sources failed for {z}/{x}/{y}: {last_err}")


def capture_one(item: dict) -> tuple[str, str]:
    safe_name = "".join(ch if ch.isalnum() or ch in ("_", "-") else "_" for ch in item["name"])
    filename = f"{item['id']}_way{item['way_id']}_{'fwd' if item['is_forward'] else 'rev'}_{safe_name}.jpg"
    out_path = OUTPUT_DIR / filename
    if out_path.exists() and out_path.stat().st_size > 5000:
        return filename, "cached"

    center_lat, center_lng = offset_latlng(
        item["lat"], item["lng"], (item["heading"] + 180.0) % 360.0, BACK_OFFSET_METERS
    )
    tx_f, ty_f = latlng_to_tile_float(center_lat, center_lng, ZOOM)
    tx_c, ty_c = int(math.floor(tx_f)), int(math.floor(ty_f))

    radius = 2
    grid_n = radius * 2 + 1
    mosaic = Image.new("RGB", (grid_n * 256, grid_n * 256))
    used_source = "UNKNOWN"
    for dy in range(-radius, radius + 1):
        for dx in range(-radius, radius + 1):
            tile_img, src = fetch_tile(ZOOM, tx_c + dx, ty_c + dy)
            used_source = src
            mosaic.paste(tile_img, ((dx + radius) * 256, (dy + radius) * 256))

    px = (tx_f - (tx_c - radius)) * 256.0
    py = (ty_f - (ty_c - radius)) * 256.0
    pre_half = 480
    sub = mosaic.crop((int(round(px - pre_half)), int(round(py - pre_half)),
                       int(round(px + pre_half)), int(round(py + pre_half))))
    rotated = sub.rotate(item["heading"], resample=Image.BICUBIC, expand=False)
    margin = (pre_half * 2 - CROP_SIZE) // 2
    final_img = rotated.crop((margin, margin, margin + CROP_SIZE, margin + CROP_SIZE))

    draw = ImageDraw.Draw(final_img)
    cx = CROP_SIZE // 2
    draw.polygon([(cx, CROP_SIZE - 42), (cx - 12, CROP_SIZE - 18), (cx + 12, CROP_SIZE - 18)], fill=(0, 229, 255))
    draw.rectangle([8, 8, 250, 30], fill=(15, 23, 42))
    draw.text((14, 13), f"#{item['id']} way:{item['way_id']} HDG:{item['heading']}", fill=(255, 255, 255))

    final_img.save(out_path, quality=90)
    return filename, used_source


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--tier", choices=["expressway", "all"], default="expressway",
                        help="expressway=高架/交流道 (438張), all=高架+省道主幹道 (1321張)")
    parser.add_argument("--workers", type=int, default=8)
    args = parser.parse_args()

    if not MANIFEST_PATH.exists():
        print(f"⬇️ 下載階段二路口清單 {MANIFEST_PATH}...")
        urllib.request.urlretrieve(MANIFEST_URL, MANIFEST_PATH)

    items = json.loads(MANIFEST_PATH.read_text(encoding="utf-8"))
    if args.tier == "expressway":
        items = [x for x in items if x["tier"] == "expressway"]

    OUTPUT_DIR.mkdir(parents=True, exist_ok=True)
    print(f"🚀 階段二抓取開始：共 {len(items)} 個路口 (tier={args.tier}, {args.workers} 執行緒)...")

    results = []
    done = 0
    with concurrent.futures.ThreadPoolExecutor(max_workers=args.workers) as pool:
        future_map = {pool.submit(capture_one, item): item for item in items}
        for fut in concurrent.futures.as_completed(future_map):
            item = future_map[fut]
            done += 1
            try:
                fname, src = fut.result()
                results.append({**item, "file": fname, "status": "ok", "source": src})
                if done % 25 == 0 or done == len(items):
                    print(f"  進度 [{done}/{len(items)}] ✅ {fname} ({src})")
            except Exception as e:
                results.append({**item, "file": "", "status": f"error: {e}", "source": None})
                print(f"  進度 [{done}/{len(items)}] ❌ #{item['id']} -> {e}")

    results.sort(key=lambda x: x["id"])
    (OUTPUT_DIR / "manifest.json").write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")

    ok_files = [OUTPUT_DIR / r["file"] for r in results if r["status"] == "ok"]
    batch_count = (len(ok_files) + BATCH_SIZE - 1) // BATCH_SIZE
    for b in range(batch_count):
        chunk = ok_files[b * BATCH_SIZE : (b + 1) * BATCH_SIZE]
        zip_name = Path(f"stage2_batch_{b + 1:02d}.zip")
        with zipfile.ZipFile(zip_name, "w", zipfile.ZIP_DEFLATED) as zf:
            if b == 0:
                zf.write(OUTPUT_DIR / "manifest.json", arcname="manifest.json")
            for p in chunk:
                zf.write(p, arcname=p.name)
        print(f"📦 已打包：{zip_name} ({len(chunk)} 張)")

    print(f"\n🎉 完成！成功 {len(ok_files)}/{len(items)} 張，共 {batch_count} 個壓縮檔。")


if __name__ == "__main__":
    main()
