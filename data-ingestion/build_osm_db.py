#!/usr/bin/env python3
"""
Offline Taiwan OpenStreetMap (.osm.pbf / .osm) -> SQLite (R*Tree) ingestion pipeline.

Extracts drivable road ways, directional lane tags (`lanes`, `turn:lanes`,
`turn:lanes:forward`, `turn:lanes:backward`), elevation topology (`bridge`, `layer`,
`highway` including `*_link`), pure OSM `maxspeed`, road segments indexed in SQLite
R*Tree, and precomputed junction branch bearings at multi-way intersections.

Strict Fallback Compliance (ADR-003):
- Never fabricates `lanes`, `turn:lanes`, or `maxspeed` when absent in OSM.
- Stores NULL for missing tags so Android `:core-spatial` strictly hides them.
"""

from __future__ import annotations

import argparse
import math
import os
import re
import sqlite3
from collections import defaultdict
from datetime import datetime
from pathlib import Path
from typing import Dict, List, Optional, Tuple
from zoneinfo import ZoneInfo

import osmium

DRIVABLE_HIGHWAYS = frozenset(
    {
        "motorway",
        "motorway_link",
        "trunk",
        "trunk_link",
        "primary",
        "primary_link",
        "secondary",
        "secondary_link",
        "tertiary",
        "tertiary_link",
        "unclassified",
        "residential",
        "living_street",
        "service",
    }
)

MAXSPEED_NUMBER_RE = re.compile(r"^\s*(\d{2,3})(?:\s*km/?h)?\s*$", re.IGNORECASE)
INT_RE = re.compile(r"^\s*(-?\d+)\s*$")


def compute_bearing_deg(lat1: float, lng1: float, lat2: float, lng2: float) -> float:
    """Initial compass bearing in degrees [0, 360) from point 1 to point 2."""
    phi1 = math.radians(lat1)
    phi2 = math.radians(lat2)
    dlng = math.radians(lng2 - lng1)
    y = math.sin(dlng) * math.cos(phi2)
    x = math.cos(phi1) * math.sin(phi2) - math.sin(phi1) * math.cos(phi2) * math.cos(dlng)
    return (math.degrees(math.atan2(y, x)) + 360.0) % 360.0


def parse_optional_int(raw: Optional[str]) -> Optional[int]:
    if not raw:
        return None
    m = INT_RE.match(raw)
    return int(m.group(1)) if m else None


def parse_maxspeed_kmh(raw: Optional[str]) -> Optional[int]:
    """Parses pure numeric OSM maxspeed in km/h; returns None for signals/unknown/missing."""
    if not raw:
        return None
    m = MAXSPEED_NUMBER_RE.match(raw)
    if not m:
        return None
    val = int(m.group(1))
    return val if 15 <= val <= 130 else None


def parse_oneway(tags: Dict[str, str], highway: str) -> int:
    oneway = tags.get("oneway", "").strip().lower()
    if oneway in ("yes", "true", "1"):
        return 1
    if oneway == "-1":
        return -1
    if oneway in ("no", "false", "0"):
        return 0
    if highway in ("motorway", "motorway_link", "trunk_link"):
        return 1
    if tags.get("junction", "").strip().lower() == "roundabout":
        return 1
    return 0


def parse_is_bridge(tags: Dict[str, str]) -> int:
    bridge = tags.get("bridge", "").strip().lower()
    return 1 if bridge and bridge not in ("no", "false", "0") else 0


ARTERIAL_HIGHWAYS = frozenset(
    {
        "motorway",
        "motorway_link",
        "trunk",
        "trunk_link",
        "primary",
        "primary_link",
        "secondary",
        "secondary_link",
        "tertiary",
        "tertiary_link",
    }
)


class OsmRoadExtractor(osmium.SimpleHandler):
    """Single-pass extractor using pyosmium location cache (flex_mem)."""

    def __init__(self, skip_untagged_minor: bool = False) -> None:
        super().__init__()
        self.skip_untagged_minor = skip_untagged_minor
        self.ways: List[dict] = []
        self.node_coords: Dict[int, Tuple[float, float]] = {}
        # node_id -> list of (way_id, outgoing_bearing_deg, is_elevated, road_class, road_name)
        self.node_branches: Dict[int, List[Tuple[int, float, int, str, str]]] = defaultdict(list)

    def way(self, w: osmium.osm.Way) -> None:
        tags = {t.k: t.v for t in w.tags}
        highway = tags.get("highway", "").strip().lower()
        if highway not in DRIVABLE_HIGHWAYS:
            return
        if self.skip_untagged_minor and highway not in ARTERIAL_HIGHWAYS:
            has_useful_tag = any(
                k in tags
                for k in (
                    "lanes",
                    "lanes:forward",
                    "lanes:backward",
                    "turn:lanes",
                    "turn:lanes:forward",
                    "turn:lanes:backward",
                    "maxspeed",
                    "bridge",
                )
            )
            if not has_useful_tag:
                return

        coords: List[Tuple[int, float, float]] = []
        for n in w.nodes:
            if n.location.valid():
                lat = n.location.lat
                lng = n.location.lon
                coords.append((n.ref, lat, lng))
                self.node_coords[n.ref] = (lat, lng)

        if len(coords) < 2:
            return

        name = tags.get("name", "").strip()
        ref = tags.get("ref", "").strip()
        display_name = name or ref
        is_bridge = parse_is_bridge(tags)
        layer = parse_optional_int(tags.get("layer")) or 0
        is_elevated = 1 if (is_bridge == 1 or layer > 0) else 0
        is_link = 1 if highway.endswith("_link") else 0

        way_record = {
            "way_id": int(w.id),
            "name": name,
            "ref": ref,
            "highway": highway,
            "oneway": parse_oneway(tags, highway),
            "lanes": parse_optional_int(tags.get("lanes")),
            "lanes_forward": parse_optional_int(tags.get("lanes:forward")),
            "lanes_backward": parse_optional_int(tags.get("lanes:backward")),
            "turn_lanes": tags.get("turn:lanes") or None,
            "turn_lanes_forward": tags.get("turn:lanes:forward") or None,
            "turn_lanes_backward": tags.get("turn:lanes:backward") or None,
            "maxspeed": parse_maxspeed_kmh(tags.get("maxspeed")),
            "is_bridge": is_bridge,
            "layer": layer,
            "is_link": is_link,
            "coords": coords,
        }
        self.ways.append(way_record)

        # Record outgoing bearings from every vertex so intersections (degree >= 3) have branch geometry
        for idx in range(len(coords) - 1):
            n1, lat1, lng1 = coords[idx]
            n2, lat2, lng2 = coords[idx + 1]
            fwd_bearing = compute_bearing_deg(lat1, lng1, lat2, lng2)
            rev_bearing = (fwd_bearing + 180.0) % 360.0
            self.node_branches[n1].append((int(w.id), fwd_bearing, is_elevated, highway, display_name))
            self.node_branches[n2].append((int(w.id), rev_bearing, is_elevated, highway, display_name))


GRID_SCALE = 200.0  # ~550m spatial grid cells for Android native B-Tree spatial index


def compute_grid_key(lat: float, lng: float) -> int:
    lat_cell = int(math.floor(lat * GRID_SCALE))
    lng_cell = int(math.floor(lng * GRID_SCALE))
    return (lat_cell << 20) | (lng_cell & 0xFFFFF)


def init_schema(conn: sqlite3.Connection) -> None:
    conn.executescript(
        """
        PRAGMA journal_mode = OFF;
        PRAGMA synchronous = OFF;
        PRAGMA temp_store = MEMORY;

        DROP TABLE IF EXISTS db_metadata;
        DROP TABLE IF EXISTS junction_branches;
        DROP TABLE IF EXISTS road_segments_rtree;
        DROP TABLE IF EXISTS road_segments;
        DROP TABLE IF EXISTS road_ways;

        CREATE TABLE db_metadata (
            key TEXT PRIMARY KEY,
            value TEXT NOT NULL
        );

        CREATE TABLE road_ways (
            way_id INTEGER PRIMARY KEY,
            name TEXT NOT NULL,
            ref TEXT NOT NULL,
            highway TEXT NOT NULL,
            oneway INTEGER NOT NULL,
            lanes INTEGER,
            lanes_forward INTEGER,
            lanes_backward INTEGER,
            turn_lanes TEXT,
            turn_lanes_forward TEXT,
            turn_lanes_backward TEXT,
            maxspeed INTEGER,
            is_bridge INTEGER NOT NULL,
            layer INTEGER NOT NULL,
            is_link INTEGER NOT NULL
        );

        CREATE TABLE road_segments (
            seg_id INTEGER PRIMARY KEY AUTOINCREMENT,
            way_id INTEGER NOT NULL,
            seq INTEGER NOT NULL,
            start_node_id INTEGER NOT NULL,
            end_node_id INTEGER NOT NULL,
            start_lat REAL NOT NULL,
            start_lng REAL NOT NULL,
            end_lat REAL NOT NULL,
            end_lng REAL NOT NULL,
            min_lat REAL NOT NULL,
            max_lat REAL NOT NULL,
            min_lng REAL NOT NULL,
            max_lng REAL NOT NULL,
            grid_key INTEGER NOT NULL,
            bearing_deg REAL NOT NULL,
            FOREIGN KEY (way_id) REFERENCES road_ways(way_id)
        );

        CREATE INDEX idx_road_segments_way_id ON road_segments(way_id);
        CREATE INDEX idx_road_segments_grid_key ON road_segments(grid_key);

        CREATE VIRTUAL TABLE road_segments_rtree USING rtree(
            id,
            min_lat, max_lat,
            min_lng, max_lng
        );

        CREATE TABLE junction_branches (
            node_id INTEGER NOT NULL,
            lat REAL NOT NULL,
            lng REAL NOT NULL,
            branch_way_id INTEGER NOT NULL,
            bearing_deg REAL NOT NULL,
            is_elevated INTEGER NOT NULL,
            road_class TEXT NOT NULL,
            road_name TEXT NOT NULL
        );

        CREATE INDEX idx_junction_branches_node_id ON junction_branches(node_id);
        """
    )


def build_sqlite(
    input_path: Path,
    output_path: Path,
    skip_untagged_minor: bool = False,
) -> dict:
    if not input_path.exists():
        raise FileNotFoundError(f"OSM input file not found: {input_path}")

    extractor = OsmRoadExtractor(skip_untagged_minor=skip_untagged_minor)
    extractor.apply_file(str(input_path), locations=True, idx="flex_mem")

    output_path.parent.mkdir(parents=True, exist_ok=True)
    if output_path.exists():
        output_path.unlink()

    conn = sqlite3.connect(str(output_path))
    try:
        init_schema(conn)
        cur = conn.cursor()

        segment_count = 0
        for way in extractor.ways:
            cur.execute(
                """
                INSERT INTO road_ways (
                    way_id, name, ref, highway, oneway,
                    lanes, lanes_forward, lanes_backward,
                    turn_lanes, turn_lanes_forward, turn_lanes_backward,
                    maxspeed, is_bridge, layer, is_link
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    way["way_id"],
                    way["name"],
                    way["ref"],
                    way["highway"],
                    way["oneway"],
                    way["lanes"],
                    way["lanes_forward"],
                    way["lanes_backward"],
                    way["turn_lanes"],
                    way["turn_lanes_forward"],
                    way["turn_lanes_backward"],
                    way["maxspeed"],
                    way["is_bridge"],
                    way["layer"],
                    way["is_link"],
                ),
            )

            coords = way["coords"]
            for seq in range(len(coords) - 1):
                n1, lat1, lng1 = coords[seq]
                n2, lat2, lng2 = coords[seq + 1]
                bearing = compute_bearing_deg(lat1, lng1, lat2, lng2)
                min_lat, max_lat = min(lat1, lat2), max(lat1, lat2)
                min_lng, max_lng = min(lng1, lng2), max(lng1, lng2)
                mid_lat = (lat1 + lat2) * 0.5
                mid_lng = (lng1 + lng2) * 0.5
                grid_key = compute_grid_key(mid_lat, mid_lng)
                cur.execute(
                    """
                    INSERT INTO road_segments (
                        way_id, seq, start_node_id, end_node_id,
                        start_lat, start_lng, end_lat, end_lng,
                        min_lat, max_lat, min_lng, max_lng,
                        grid_key, bearing_deg
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (
                        way["way_id"],
                        seq,
                        n1,
                        n2,
                        lat1,
                        lng1,
                        lat2,
                        lng2,
                        min_lat,
                        max_lat,
                        min_lng,
                        max_lng,
                        grid_key,
                        bearing,
                    ),
                )
                seg_id = cur.lastrowid
                cur.execute(
                    """
                    INSERT INTO road_segments_rtree (id, min_lat, max_lat, min_lng, max_lng)
                    VALUES (?, ?, ?, ?, ?)
                    """,
                    (seg_id, min_lat, max_lat, min_lng, max_lng),
                )
                segment_count += 1

        junction_branch_count = 0
        for node_id, branches in extractor.node_branches.items():
            # Keep nodes where >= 2 distinct ways meet OR degree >= 3 (forks/intersections)
            distinct_ways = {b[0] for b in branches}
            if len(branches) >= 3 or len(distinct_ways) >= 2:
                lat, lng = extractor.node_coords[node_id]
                for way_id, bearing_deg, is_elevated, road_class, road_name in branches:
                    cur.execute(
                        """
                        INSERT INTO junction_branches (
                            node_id, lat, lng, branch_way_id,
                            bearing_deg, is_elevated, road_class, road_name
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                        (node_id, lat, lng, way_id, bearing_deg, is_elevated, road_class, road_name),
                    )
                    junction_branch_count += 1

        built_at = datetime.now(ZoneInfo("Asia/Taipei")).isoformat()
        metadata = [
            ("schema_version", "2"),
            ("source_file", input_path.name),
            ("built_at_taipei", built_at),
            ("way_count", str(len(extractor.ways))),
            ("segment_count", str(segment_count)),
            ("junction_branch_count", str(junction_branch_count)),
        ]
        cur.executemany("INSERT INTO db_metadata (key, value) VALUES (?, ?)", metadata)
        conn.commit()
        conn.execute("VACUUM")
    finally:
        conn.close()

    return {
        "ways": len(extractor.ways),
        "segments": segment_count,
        "junction_branches": junction_branch_count,
        "output_bytes": os.path.getsize(output_path),
    }


def main() -> None:
    parser = argparse.ArgumentParser(
        description="Build offline Taiwan OSM SQLite (R*Tree) database for CarGuide TW."
    )
    parser.add_argument("--input", required=True, help="Path to .osm.pbf or .osm XML file")
    parser.add_argument(
        "--output",
        default="taiwan_roads.sqlite",
        help="Output SQLite file path (default: taiwan_roads.sqlite)",
    )
    parser.add_argument(
        "--skip-untagged-minor",
        action="store_true",
        help="Keep all highways/arterials plus minor streets with lane/speed/bridge tags; skip untagged alleys",
    )
    args = parser.parse_args()
    stats = build_sqlite(
        Path(args.input),
        Path(args.output),
        skip_untagged_minor=args.skip_untagged_minor,
    )
    print(
        f"Built {args.output}: {stats['ways']} ways, {stats['segments']} segments, "
        f"{stats['junction_branches']} junction branches ({stats['output_bytes']} bytes)"
    )


if __name__ == "__main__":
    main()
