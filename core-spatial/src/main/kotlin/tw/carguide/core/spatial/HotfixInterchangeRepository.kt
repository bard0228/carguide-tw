package tw.carguide.core.spatial

import android.content.Context
import org.json.JSONArray
import tw.carguide.core.model.RoadElevationIntent
import java.io.File

/**
 * Loads user-editable `hotfix_interchanges.json` overrides for notorious Taiwan interchanges.
 *
 * On Android, copies the default asset into `context.getExternalFilesDir(null)/hotfix_interchanges.json`
 * (or `filesDir` fallback) on first launch so drivers can freely edit or add interchanges on device.
 */
class HotfixInterchangeRepository(
    initialEntries: List<HotfixInterchange> = emptyList()
) {
    @Volatile
    private var entries: List<HotfixInterchange> = initialEntries

    fun getAll(): List<HotfixInterchange> = entries

    fun replaceAll(newEntries: List<HotfixInterchange>) {
        entries = newEntries
    }

    fun loadFromJsonString(jsonText: String): List<HotfixInterchange> {
        val parsed = parseJson(jsonText)
        entries = parsed
        return parsed
    }

    /**
     * Finds the closest matching Hotfix interchange whose trigger radius, heading tolerance,
     * and required keyword all match the current GPS sample and notification context.
     */
    fun findMatch(
        lat: Double,
        lng: Double,
        headingDeg: Float,
        notificationContextText: String
    ): HotfixInterchange? {
        var best: HotfixInterchange? = null
        var bestDist = Double.MAX_VALUE

        for (item in entries) {
            val dist = GeoMath.haversineMeters(lat, lng, item.lat, item.lng)
            if (dist > item.triggerRadiusMeters) continue

            val headingDiff = GeoMath.minimumBearingDiffDeg(headingDeg, item.headingDeg)
            if (headingDiff > item.headingToleranceDeg) continue

            if (item.requiredKeyword.isNotBlank() &&
                !notificationContextText.contains(item.requiredKeyword, ignoreCase = true)
            ) {
                continue
            }

            if (dist < bestDist) {
                bestDist = dist
                best = item
            }
        }
        return best
    }

    companion object {
        const val DEFAULT_FILE_NAME = "hotfix_interchanges.json"

        fun parseJson(jsonText: String): List<HotfixInterchange> {
            val arr = JSONArray(jsonText)
            val result = ArrayList<HotfixInterchange>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val recArray = obj.optJSONArray("recommendedLaneIndices")
                val recIndices = buildList {
                    if (recArray != null) {
                        for (j in 0 until recArray.length()) {
                            add(recArray.getInt(j))
                        }
                    }
                }
                val intentStr = obj.optString("elevationIntent", RoadElevationIntent.UNKNOWN.name)
                val intent = runCatching { RoadElevationIntent.valueOf(intentStr) }
                    .getOrDefault(RoadElevationIntent.UNKNOWN)

                result.add(
                    HotfixInterchange(
                        id = obj.getString("id"),
                        name = obj.optString("name", ""),
                        lat = obj.getDouble("lat"),
                        lng = obj.getDouble("lng"),
                        headingDeg = obj.getDouble("headingDeg").toFloat(),
                        headingToleranceDeg = obj.optDouble("headingToleranceDeg", 35.0).toFloat(),
                        triggerRadiusMeters = obj.optInt("triggerRadiusMeters", 800),
                        requiredKeyword = obj.optString("requiredKeyword", ""),
                        elevationIntent = intent,
                        totalLanes = obj.optInt("totalLanes", 0),
                        recommendedLaneIndices = recIndices,
                        ttsOverride = obj.optString("ttsOverride").takeIf { it.isNotBlank() }
                    )
                )
            }
            return result
        }

        /**
         * Ensures a user-editable `hotfix_interchanges.json` exists in app storage (seeded from assets)
         * and returns a loaded [HotfixInterchangeRepository] along with the editable [File] handle.
         */
        fun loadOrSeedOnAndroid(context: Context): Pair<HotfixInterchangeRepository, File> {
            val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
            val editableFile = File(baseDir, DEFAULT_FILE_NAME)
            val assetText = runCatching {
                context.assets.open(DEFAULT_FILE_NAME).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }.getOrNull()

            if (!editableFile.exists()) {
                if (!assetText.isNullOrBlank()) {
                    runCatching { editableFile.writeText(assetText, Charsets.UTF_8) }
                }
            } else if (!assetText.isNullOrBlank()) {
                runCatching {
                    val existingArr = JSONArray(editableFile.readText(Charsets.UTF_8))
                    val assetArr = JSONArray(assetText)
                    val existingIds = HashSet<String>(existingArr.length())
                    for (i in 0 until existingArr.length()) {
                        existingIds.add(existingArr.getJSONObject(i).optString("id"))
                    }
                    var added = false
                    for (i in 0 until assetArr.length()) {
                        val obj = assetArr.getJSONObject(i)
                        if (obj.optString("id") !in existingIds) {
                            existingArr.put(obj)
                            added = true
                        }
                    }
                    if (added) {
                        editableFile.writeText(existingArr.toString(2), Charsets.UTF_8)
                    }
                }
            }

            val repo = HotfixInterchangeRepository()
            val text = runCatching {
                if (editableFile.exists()) {
                    editableFile.readText(Charsets.UTF_8)
                } else {
                    assetText
                }
            }.getOrNull()

            if (!text.isNullOrBlank()) {
                runCatching { repo.loadFromJsonString(text) }
            }
            return repo to editableFile
        }
    }
}
