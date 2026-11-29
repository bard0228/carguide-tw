package tw.carguide.core.parser

import tw.carguide.core.model.ManeuverType
import tw.carguide.core.model.ParsedNotification
import tw.carguide.core.model.RoadElevationIntent
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pure Traditional Chinese Google Maps navigation notification parser.
 *
 * Key design invariants:
 * - Never reads `subText` for maneuver distance (Google Maps places total trip ETA/distance there).
 * - Checks explicit surface/non-elevated negation keywords (`勿上橋`, `走平面`, `橋下`) BEFORE elevated keywords.
 * - Absorbs chained maneuver extraction (`接著左轉`, `隨後靠右`) and clean road-prefix stripping.
 * - Strictly refuses to fabricate lanes or speed limits; returns `isValid = false` on non-navigation text.
 */
object NotificationParser {

    private val DISTANCE_REGEX = Regex(
        """(\d+(?:\.\d+)?)\s*(公里|km|公尺|米|m)(?![a-zA-Z])""",
        RegexOption.IGNORE_CASE
    )

    private val CHAINED_MANEUVER_REGEX = Regex(
        """(?:隨後|接著|然後|再)\s*(向左微轉|向右微轉|微靠左|微靠右|向左急轉|向右急轉|向左轉|左轉|向右轉|右轉|靠左行駛|靠右行駛|靠左|靠右|迴轉|掉頭|直行)"""
    )

    private val NON_NAVIGATION_NOISE_KEYWORDS = listOf(
        "下載離線地圖",
        "離線地圖已更新",
        "分享您的位置",
        "探索附近",
        "撰寫評論",
        "為這個地點評分",
        "時間軸",
        "正在搜尋 GPS"
    )

    private val EXIT_TO_SURFACE_KEYWORDS = listOf(
        "下匝道",
        "下交流道",
        "下高架",
        "下橋",
        "出口下",
        "下出口"
    )

    private val SURFACE_NEGATION_KEYWORDS = listOf(
        "勿上橋",
        "不上橋",
        "不上高架",
        "切勿上高架",
        "橋下",
        "走平面",
        "平面道路",
        "平面車道",
        "平面側車道",
        "慢車道"
    )

    private val STAY_ELEVATED_KEYWORDS = listOf(
        "維持高架",
        "保持高架",
        "繼續行駛高架",
        "保持主線",
        "維持主線",
        "繼續行駛國道",
        "續行高架",
        "續行主線"
    )

    private val ELEVATED_RAMP_KEYWORDS = listOf(
        "上高架",
        "上橋",
        "高架引道",
        "高架道路",
        "高架橋",
        "高架",
        "引道",
        "匝道",
        "出口",
        "系統交流道",
        "交流道",
        "快官",
        "快速道路",
        "快速公路",
        "新生高架",
        "建國高架",
        "市民高架",
        "環河快速",
        "水源快速",
        "洲美快速"
    )

    private val EXPRESSWAY_ROAD_REGEX = Regex(
        """(國道\s*\d+號?|國\d+|台\s*(?:61|62|64|65|66|68|72|74|76|78|82|84|86|88)\s*線?|快速道路|快速公路|系統交流道|交流道|快官|五楊|汐五|高架)"""
    )

    private val LEADING_DISTANCE_REGEX = Regex(
        """^\s*\d+(?:\.\d+)?\s*(?:公里|km|公尺|米|m)\s*(?:後)?\s*""",
        RegexOption.IGNORE_CASE
    )

    private val LEADING_ACTION_PHRASE_REGEX = Regex(
        """^(?:請)?(?:在前方|前方)?\s*(?:向左微轉|向右微轉|微靠左|微靠右|向左急轉|向右急轉|向左轉|左轉|向右轉|右轉|靠左行駛|靠右行駛|靠左|靠右|匯入|迴轉|掉頭|直行|繼續直行|行駛|走)?\s*(?:出口匝道|出口|匝道)?\s*(?:，|,|、|\s)*(前往|進入|朝|往|沿著|走)\s*(.+)$"""
    )

    private val SIMPLE_PREFIX_REGEX = Regex(
        """^(前往|進入|朝|往|沿著|走)\s*(.+)$"""
    )

    private val TRAILING_NOISE_REGEX = Regex(
        """(?:，|,|、|\s)*(?:隨後|接著|然後|再).*$"""
    )

    private val TRIM_PUNCTUATION = charArrayOf('・', '•', '·', '-', '–', '—', '，', ',', '、', '。', ' ')

    fun parse(
        title: String,
        text: String,
        subText: String = "",
        bigText: String = "",
        iconClassifiedManeuver: ManeuverType = ManeuverType.UNKNOWN,
        timestampMs: Long = System.currentTimeMillis()
    ): ParsedNotification {
        val cleanTitle = title.trim()
        val rawBody = text.trim()
        val cleanBig = bigText.trim()
        val effectiveBody = if (cleanBig.length > rawBody.length) cleanBig else rawBody
        val cleanSub = subText.trim()

        val primaryText = listOf(cleanTitle, effectiveBody)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()

        if (primaryText.isBlank() || NON_NAVIGATION_NOISE_KEYWORDS.any { primaryText.contains(it) }) {
            return invalidNotification(
                timestampMs = timestampMs,
                rawTitle = cleanTitle,
                rawText = effectiveBody,
                rawSubText = cleanSub,
                iconClassifiedManeuver = iconClassifiedManeuver
            )
        }

        // Extract maneuver distance ONLY from title/body (never subText which holds total trip distance).
        val distanceMeters = extractDistanceMeters(cleanTitle)
            .takeIf { it > 0 }
            ?: extractDistanceMeters(effectiveBody)

        // Extract chained maneuver before stripping it out for primary maneuver & road name.
        val chainedMatch = CHAINED_MANEUVER_REGEX.find(primaryText)
        val chainedManeuver = chainedMatch?.groupValues?.getOrNull(1)?.let { detectDirectionFromText(it) }
            ?.takeIf { it != ManeuverType.UNKNOWN }

        val textWithoutChained = if (chainedMatch != null) {
            primaryText.removeRange(chainedMatch.range).trim()
        } else {
            primaryText
        }

        val textManeuver = detectDirectionFromText(textWithoutChained)
        val resolvedManeuver = when {
            textManeuver != ManeuverType.UNKNOWN -> textManeuver
            iconClassifiedManeuver != ManeuverType.UNKNOWN -> iconClassifiedManeuver
            else -> ManeuverType.UNKNOWN
        }

        val elevationIntent = detectElevationIntent(textWithoutChained)
        val isExpressway = EXPRESSWAY_ROAD_REGEX.containsMatchIn(textWithoutChained)

        val (roadPrefix, targetRoadName) = extractRoadPrefixAndTarget(
            title = cleanTitle,
            body = effectiveBody
        )

        val hasNavigationSignal = distanceMeters > 0 ||
            resolvedManeuver != ManeuverType.UNKNOWN ||
            elevationIntent != RoadElevationIntent.UNKNOWN

        val isValid = hasNavigationSignal && (targetRoadName.isNotBlank() || distanceMeters > 0)

        return ParsedNotification(
            timestampMs = timestampMs,
            isValid = isValid,
            targetRoadName = targetRoadName,
            roadPrefix = roadPrefix,
            distanceMeters = distanceMeters,
            maneuver = resolvedManeuver,
            chainedManeuver = chainedManeuver,
            elevationIntent = elevationIntent,
            roadClassIsExpressway = isExpressway,
            iconClassifiedManeuver = iconClassifiedManeuver,
            rawTitle = cleanTitle,
            rawText = effectiveBody,
            rawSubText = cleanSub
        )
    }

    fun extractDistanceMeters(text: String): Int {
        if (text.isBlank()) return 0
        val match = DISTANCE_REGEX.find(text) ?: return 0
        val value = match.groupValues[1].toDoubleOrNull() ?: return 0
        if (value <= 0.0) return 0
        val unit = match.groupValues[2].lowercase(Locale.ROOT)
        return when (unit) {
            "公里", "km" -> (value * 1000.0).roundToInt()
            else -> value.roundToInt()
        }
    }

    fun detectDirectionFromText(segment: String): ManeuverType {
        if (segment.isBlank()) return ManeuverType.UNKNOWN
        return when {
            segment.contains("迴轉") || segment.contains("掉頭") -> ManeuverType.U_TURN
            segment.contains("匯入") && segment.contains("左") -> ManeuverType.MERGE_LEFT
            segment.contains("匯入") && segment.contains("右") -> ManeuverType.MERGE_RIGHT
            segment.contains("匯入") -> ManeuverType.MERGE_RIGHT
            segment.contains("靠左") && (segment.contains("出口") || segment.contains("匝道")) -> ManeuverType.EXIT_LEFT
            segment.contains("靠右") && (segment.contains("出口") || segment.contains("匝道")) -> ManeuverType.EXIT_RIGHT
            segment.contains("向左微轉") || segment.contains("微靠左") -> ManeuverType.SLIGHT_LEFT
            segment.contains("向右微轉") || segment.contains("微靠右") -> ManeuverType.SLIGHT_RIGHT
            segment.contains("向左急轉") || segment.contains("向左轉") || segment.contains("左轉") -> ManeuverType.LEFT
            segment.contains("向右急轉") || segment.contains("向右轉") || segment.contains("右轉") -> ManeuverType.RIGHT
            segment.contains("靠左") -> ManeuverType.SLIGHT_LEFT
            segment.contains("靠右") -> ManeuverType.SLIGHT_RIGHT
            segment.contains("出口") || segment.contains("匝道") -> ManeuverType.EXIT_RIGHT
            segment.contains("直行") || segment.contains("繼續行駛") || segment.contains("繼續前進") -> ManeuverType.STRAIGHT
            else -> ManeuverType.UNKNOWN
        }
    }

    fun detectElevationIntent(text: String): RoadElevationIntent {
        if (text.isBlank()) return RoadElevationIntent.UNKNOWN

        // Check exit-to-surface ("下匝道" / "出口下") and surface negation BEFORE generic elevated/ramp keywords.
        if (EXIT_TO_SURFACE_KEYWORDS.any { text.contains(it) }) {
            return RoadElevationIntent.EXIT_TO_SURFACE
        }
        if (SURFACE_NEGATION_KEYWORDS.any { text.contains(it) }) {
            return RoadElevationIntent.SURFACE_ROAD
        }
        if (STAY_ELEVATED_KEYWORDS.any { text.contains(it) }) {
            return RoadElevationIntent.STAY_ELEVATED
        }
        if (ELEVATED_RAMP_KEYWORDS.any { text.contains(it) } ||
            EXPRESSWAY_ROAD_REGEX.containsMatchIn(text)
        ) {
            return RoadElevationIntent.ELEVATED_RAMP
        }
        return RoadElevationIntent.UNKNOWN
    }

    private fun extractRoadPrefixAndTarget(title: String, body: String): Pair<String, String> {
        val titleStripped = stripDistanceAndChained(title)
        val bodyStripped = stripDistanceAndChained(body)

        // Google Maps commonly puts "350 公尺" in title and road/maneuver in body,
        // or puts road name in title and maneuver detail in body.
        val candidate = when {
            isPureActionOrBlank(titleStripped) && bodyStripped.isNotBlank() -> bodyStripped
            titleStripped.isNotBlank() && bodyStripped.isNotBlank() &&
                extractWithPrefix(bodyStripped).second.isNotBlank() &&
                isPureDistanceOrDirection(title) -> bodyStripped
            titleStripped.isNotBlank() -> titleStripped
            else -> bodyStripped
        }

        if (candidate.isBlank()) return "" to ""
        return extractWithPrefix(candidate)
    }

    private val EXPLICIT_DESTINATION_PREPOSITION_REGEX = Regex(
        """(前往|進入|朝|往|沿著)\s*([^，,；;。]+)"""
    )

    private val FALLBACK_WALK_PREPOSITION_REGEX = Regex(
        """^(走)\s*([^，,；;。]+)"""
    )

    private fun extractWithPrefix(raw: String): Pair<String, String> {
        val cleaned = raw.trim(*TRIM_PUNCTUATION)
        if (cleaned.isBlank()) return "" to ""

        // Prefer explicit destination prepositions anywhere in the instruction
        // (e.g. "靠右走橋下平面側車道前往市民大道四段，切勿上高架橋" -> "前往", "市民大道四段").
        val explicitMatch = EXPLICIT_DESTINATION_PREPOSITION_REGEX.find(cleaned)
        if (explicitMatch != null) {
            val prefix = explicitMatch.groupValues[1].trim()
            val dest = cleanDestinationSuffix(explicitMatch.groupValues[2])
            if (dest.isNotBlank()) return prefix to dest
        }

        val actionMatch = LEADING_ACTION_PHRASE_REGEX.find(cleaned)
        if (actionMatch != null) {
            val prefix = actionMatch.groupValues[1].trim()
            val firstClause = actionMatch.groupValues[2].split('，', ',', '；', ';', '。').firstOrNull().orEmpty()
            val dest = cleanDestinationSuffix(firstClause)
            if (dest.isNotBlank()) return prefix to dest
        }

        val walkMatch = FALLBACK_WALK_PREPOSITION_REGEX.find(cleaned)
        if (walkMatch != null) {
            val prefix = walkMatch.groupValues[1].trim()
            val dest = cleanDestinationSuffix(walkMatch.groupValues[2])
            if (dest.isNotBlank()) return prefix to dest
        }

        val firstClause = cleaned.split('，', ',', '；', ';', '。').firstOrNull().orEmpty()
        val fallbackDest = cleanDestinationSuffix(firstClause)
        return "" to fallbackDest
    }

    private fun stripDistanceAndChained(input: String): String {
        if (input.isBlank()) return ""
        val noChained = TRAILING_NOISE_REGEX.replace(input, "")
        val noLeadingDist = LEADING_DISTANCE_REGEX.replace(noChained, "")
        val noInlineDist = DISTANCE_REGEX.replace(noLeadingDist, "")
        return noInlineDist.trim(*TRIM_PUNCTUATION)
    }

    private fun cleanDestinationSuffix(dest: String): String {
        var result = dest.trim(*TRIM_PUNCTUATION)
        result = result.removeSuffix("前進").trim(*TRIM_PUNCTUATION)
        result = result.removeSuffix("行駛").trim(*TRIM_PUNCTUATION)
        // Strip leading pure-action words if any remain before a road name
        val leadingActionOnly = Regex("^(?:向左轉|左轉|向右轉|右轉|靠左|靠右|直行|迴轉)\\s+")
        result = leadingActionOnly.replace(result, "").trim(*TRIM_PUNCTUATION)
        return result
    }

    private fun isPureDistanceOrDirection(text: String): Boolean {
        val stripped = stripDistanceAndChained(text)
        return isPureActionOrBlank(stripped)
    }

    private fun isPureActionOrBlank(text: String): Boolean {
        if (text.isBlank()) return true
        val pureActions = setOf(
            "左轉", "向左轉", "右轉", "向右轉", "靠左", "靠右",
            "靠左行駛", "靠右行駛", "向左微轉", "向右微轉",
            "向左急轉", "向右急轉", "直行", "迴轉", "掉頭", "匯入"
        )
        return text in pureActions
    }

    private fun invalidNotification(
        timestampMs: Long,
        rawTitle: String,
        rawText: String,
        rawSubText: String,
        iconClassifiedManeuver: ManeuverType
    ) = ParsedNotification(
        timestampMs = timestampMs,
        isValid = false,
        targetRoadName = "",
        roadPrefix = "",
        distanceMeters = 0,
        maneuver = ManeuverType.UNKNOWN,
        chainedManeuver = null,
        elevationIntent = RoadElevationIntent.UNKNOWN,
        roadClassIsExpressway = false,
        iconClassifiedManeuver = iconClassifiedManeuver,
        rawTitle = rawTitle,
        rawText = rawText,
        rawSubText = rawSubText
    )
}
