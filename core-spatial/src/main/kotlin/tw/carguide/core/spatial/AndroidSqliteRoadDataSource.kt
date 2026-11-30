package tw.carguide.core.spatial

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.Closeable
import java.io.File

/**
 * Android SQLite implementation of [RoadSpatialDataSource].
 *
 * Uses the native B-Tree spatial `grid_key` index + bounding box columns on `road_segments`
 * so it runs cleanly on EVERY stock Android / Pixel device (whose system `libsqlite.so` does
 * NOT bundle the SQLite `rtree` virtual-table extension).
 *
 * Automatically refreshes the cached DB from assets when `db_metadata.schema_version` upgrades.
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
        val gridKeys = GeoMath.computeGridKeysForBounds(minLat, maxLat, minLng, maxLng)
        if (gridKeys.isEmpty()) return emptyList()

        val placeholders = gridKeys.joinToString(",") { "?" }
        val sql = """
            SELECT
                s.seg_id, s.way_id, w.name, w.ref, w.highway, w.oneway,
                w.lanes, w.lanes_forward, w.lanes_backward,
                w.turn_lanes, w.turn_lanes_forward, w.turn_lanes_backward,
                w.maxspeed, w.is_bridge, w.layer, w.is_link,
                s.start_node_id, s.end_node_id,
                s.start_lat, s.start_lng, s.end_lat, s.end_lng, s.bearing_deg
            FROM road_segments s
            JOIN road_ways w ON w.way_id = s.way_id
            WHERE s.grid_key IN ($placeholders)
              AND s.max_lat >= ? AND s.min_lat <= ?
              AND s.max_lng >= ? AND s.min_lng <= ?
            LIMIT 64
        """.trimIndent()

        val args = ArrayList<String>(gridKeys.size + 4).apply {
            gridKeys.forEach { add(it.toString()) }
            add(minLat.toString())
            add(maxLat.toString())
            add(minLng.toString())
            add(maxLng.toString())
        }.toTypedArray()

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
        const val REQUIRED_SCHEMA_VERSION = "2"

        private const val DB_PREFS = "carguide_db_prefs"
        private const val KEY_COPIED_VERSION = "copied_db_version_code"

        fun openFromAssetsOrStorage(context: Context): AndroidSqliteRoadDataSource {
            val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
            val dbFile = File(baseDir, DB_FILE_NAME)
            val appVersionCode = runCatching {
                val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    pInfo.longVersionCode
                } else {
                    @Suppress("DEPRECATION")
                    pInfo.versionCode.toLong()
                }
            }.getOrDefault(0L)
            val prefs = context.getSharedPreferences(DB_PREFS, Context.MODE_PRIVATE)
            val copiedVersion = prefs.getLong(KEY_COPIED_VERSION, -1L)

            val needsCopy = !dbFile.exists() ||
                dbFile.length() == 0L ||
                !hasCompatibleSchema(dbFile) ||
                (appVersionCode > 0L && copiedVersion != appVersionCode)
            if (needsCopy) {
                copyAssetToFile(context, dbFile)
                if (appVersionCode > 0L) {
                    prefs.edit().putLong(KEY_COPIED_VERSION, appVersionCode).apply()
                }
            }

            val database = SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY
            )
            return AndroidSqliteRoadDataSource(database)
        }

        private fun hasCompatibleSchema(dbFile: File): Boolean {
            return runCatching {
                SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    val schemaOk = db.rawQuery(
                        "SELECT value FROM db_metadata WHERE key = 'schema_version' LIMIT 1",
                        null
                    ).use { cursor ->
                        cursor.moveToFirst() && cursor.getString(0) == REQUIRED_SCHEMA_VERSION
                    }
                    val sourceOk = db.rawQuery(
                        "SELECT value FROM db_metadata WHERE key = 'source_file' LIMIT 1",
                        null
                    ).use { cursor ->
                        cursor.moveToFirst() && cursor.getString(0) == "taiwan-latest.osm.pbf"
                    }
                    schemaOk && sourceOk
                }
            }.getOrDefault(false)
        }

        private fun copyAssetToFile(context: Context, targetFile: File) {
            targetFile.parentFile?.mkdirs()
            val tempFile = File(targetFile.parentFile, "${DB_FILE_NAME}.tmp")
            context.assets.open(DB_FILE_NAME).use { input ->
                tempFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            if (targetFile.exists()) {
                targetFile.delete()
            }
            tempFile.renameTo(targetFile)
        }
    }
}
