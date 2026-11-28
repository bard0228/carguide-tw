import sqlite3
import tempfile
import unittest
from pathlib import Path

from build_osm_db import build_sqlite, compute_bearing_deg, parse_maxspeed_kmh

FIXTURE_OSM = Path(__file__).resolve().parent.parent / "fixtures" / "taichung_sample.osm"


class BuildOsmDbTest(unittest.TestCase):
    def test_build_taichung_slice_with_rtree_and_strict_nulls(self):
        with tempfile.TemporaryDirectory() as tmpdir:
            out_db = Path(tmpdir) / "taiwan_roads.sqlite"
            stats = build_sqlite(FIXTURE_OSM, out_db)

            # 8 drivable ways; footway 2401 must be excluded
            self.assertEqual(stats["ways"], 8)
            self.assertGreaterEqual(stats["segments"], 9)
            self.assertGreater(stats["junction_branches"], 0)

            conn = sqlite3.connect(str(out_db))
            try:
                cur = conn.cursor()

                # Verify footway was excluded
                cur.execute("SELECT COUNT(*) FROM road_ways WHERE way_id = 2401")
                self.assertEqual(cur.fetchone()[0], 0)

                # Verify Chongde Rd Sec. 3 turn:lanes & maxspeed
                cur.execute(
                    "SELECT name, turn_lanes, maxspeed, is_bridge, layer FROM road_ways WHERE way_id = 2001"
                )
                row = cur.fetchone()
                self.assertEqual(row, ("崇德路三段", "left|through|through|right", 50, 0, 0))

                # Verify THW 74 elevated bridge & N1 ramp link
                cur.execute(
                    "SELECT ref, is_bridge, layer, is_link, maxspeed FROM road_ways WHERE way_id = 2103"
                )
                self.assertEqual(cur.fetchone(), ("國道1號", 1, 2, 1, 40))

                # Verify Strict Fallback: unlabeled residential road keeps NULL for turn_lanes and maxspeed
                cur.execute(
                    "SELECT turn_lanes, turn_lanes_forward, maxspeed FROM road_ways WHERE way_id = 2301"
                )
                self.assertEqual(cur.fetchone(), (None, None, None))

                # Verify R*Tree spatial index query near Chongde Rd (24.1932, 120.6848)
                cur.execute(
                    """
                    SELECT s.way_id, w.name
                    FROM road_segments_rtree r
                    JOIN road_segments s ON s.seg_id = r.id
                    JOIN road_ways w ON w.way_id = s.way_id
                    WHERE r.max_lat >= 24.1925 AND r.min_lat <= 24.1940
                      AND r.max_lng >= 120.6840 AND r.min_lng <= 120.6855
                    """
                )
                hits = cur.fetchall()
                self.assertTrue(any(way_id == 2001 for way_id, _ in hits))

                # Verify junction_branches at Chongde/Huanzhong intersection node 1002
                cur.execute("SELECT COUNT(*) FROM junction_branches WHERE node_id = 1002")
                self.assertEqual(cur.fetchone()[0], 4)
            finally:
                conn.close()

    def test_helpers(self):
        self.assertEqual(parse_maxspeed_kmh("80"), 80)
        self.assertEqual(parse_maxspeed_kmh("60 km/h"), 60)
        self.assertIsNone(parse_maxspeed_kmh("signals"))
        self.assertIsNone(parse_maxspeed_kmh(None))
        self.assertAlmostEqual(compute_bearing_deg(24.0, 120.0, 24.01, 120.0), 0.0, delta=0.5)
        self.assertAlmostEqual(compute_bearing_deg(24.0, 120.0, 24.0, 120.01), 90.0, delta=0.5)


if __name__ == "__main__":
    unittest.main()
