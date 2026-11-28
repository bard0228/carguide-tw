package tw.carguide.core.spatial

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.Closeable
import java.io.File

/**
 * Android SQLite R*Tree implementation of [RoadSpatialDataSource].
 *
 * Copies the bundled `taiwan_roads.sqlite` from assets into app storage on first launch
 * (or opens an updated full-Taiwan `taiwan_roads.sqlite` placed by the user in app external files dir).
 */
class AndroidSqliteRoadDataSource(
    private val db: SQLiteDatabase
) : RoadSpatialDataSource, Closeable {

    override fun querySegmentsInBounds(
        minLat: Double,
        maxLat: Double,
        minLng: Double,
        maxLng: Double
    ): List<RoadSegmentCandidate> {
        val sql = """
            SELECT
                s.seg_id, s.way_id, w.name, w.ref, w.highway, w.oneway,
                w.lanes, w.lanes_forward, w.lanes_backward,
                w.turn_lanes, w.turn_lanes_forward, w.turn_lanes_backward,
                w.maxspeed, w.is_bridge, w.layer, w.is_link,
                s.start_node_id, s.end_node_id,
                s.start_lat, s.start_lng, s.end_lat, s.end_lng, s.bearing_deg
            FROM road_segments_rtree r
            JOIN road_segments s ON s.seg_id = r.id
            JOIN road_ways w ON w.way_id = s.way_id
            WHERE r.max_lat >= ? AND r.min_lat <= ?
              AND r.max_lng >= ? AND r.min_lng <= ?
            LIMIT 64
        """.trimIndent()

        val args = arrayOf(
            minLat.toString(),
            maxLat.toString(),
            minLng.toString(),
            maxLng.toString()
        )
        val results = ArrayList<RoadSegmentCandidate>()
        db.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                results.add(
                    RoadSegmentCandidate(
                        segId = c.getLong(0),
                        wayId = c.getLong(1),
                        name = c.getString(2).orEmpty(),
                        ref = c.getString(3).orEmpty(),
                        highway = c.getString(4).orEmpty(),
                        oneway = c.getInt(5),
                        lanes = if (c.isNull(6)) null else c.getInt(6),
                        lanesForward = if (c.isNull(7)) null else c.getInt(7),
                        lanesBackward = if (c.isNull(8)) null else c.getInt(8),
                        turnLanes = if (c.isNull(9)) null else c.getString(9),
                        turnLanesForward = if (c.isNull(10)) null else c.getString(10),
                        turnLanesBackward = if (c.isNull(11)) null else c.getString(11),
                        maxspeedKmh = if (c.isNull(12)) null else c.getInt(12),
                        isBridge = c.getInt(13) == 1,
                        layer = c.getInt(14),
                        isLink = c.getInt(15) == 1,
                        startNodeId = c.getLong(16),
                        endNodeId = c.getLong(17),
                        startLat = c.getDouble(18),
                        startLng = c.getDouble(19),
                        endLat = c.getDouble(20),
                        endLng = c.getDouble(21),
                        bearingDeg = c.getFloat(22)
                    )
                )
            }
        }
        return results
    }

    override fun queryJunctionBranches(nodeId: Long): List<JunctionBranchRecord> {
        val sql = """
            SELECT node_id, lat, lng, branch_way_id, bearing_deg, is_elevated, road_class, road_name
            FROM junction_branches
            WHERE node_id = ?
        """.trimIndent()
        val results = ArrayList<JunctionBranchRecord>()
        db.rawQuery(sql, arrayOf(nodeId.toString())).use { c ->
            while (c.moveToNext()) {
                results.add(
                    JunctionBranchRecord(
                        nodeId = c.getLong(0),
                        lat = c.getDouble(1),
                        lng = c.getDouble(2),
                        branchWayId = c.getLong(3),
                        bearingDeg = c.getFloat(4),
                        isElevated = c.getInt(5) == 1,
                        roadClass = c.getString(6).orEmpty(),
                        roadName = c.getString(7).orEmpty()
                    )
                )
            }
        }
        return results
    }

    override fun close() {
        runCatching { db.close() }
    }

    companion object {
        const val DB_FILE_NAME = "taiwan_roads.sqlite"

        fun openFromAssetsOrStorage(context: Context): AndroidSqliteRoadDataSource {
            val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
            val dbFile = File(baseDir, DB_FILE_NAME)
            if (!dbFile.exists() || dbFile.length() == 0L) {
                context.assets.open(DB_FILE_NAME).use { input ->
                    dbFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }
            val database = SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY
            )
            return AndroidSqliteRoadDataSource(database)
        }
    }
}
