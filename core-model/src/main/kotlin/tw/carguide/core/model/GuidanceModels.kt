package tw.carguide.core.model

/**
 * Canonical road elevation intent derived strictly from notification keywords,
 * maneuver icon features, OSM topology (`bridge`/`layer`/`*_link`), speed profile,
 * and local Hotfix overrides — NEVER from consumer GPS altitude or barometer.
 */
enum class RoadElevationIntent {
    ELEVATED_RAMP,
    EXIT_TO_SURFACE,
    SURFACE_ROAD,
    STAY_ELEVATED,
    UNKNOWN
}

/**
 * Overlay & HUD display modes across phone and windshield modes.
 */
enum class DisplayMode {
    HIDDEN,
    COLLAPSED_PILL,
    EXPANDED_OVERLAY,
    WINDSHIELD_HUD
}

/**
 * Canonical turn & lane maneuver types.
 */
enum class ManeuverType {
    LEFT,
    RIGHT,
    SLIGHT_LEFT,
    SLIGHT_RIGHT,
    STRAIGHT,
    U_TURN,
    MERGE_LEFT,
    MERGE_RIGHT,
    EXIT_LEFT,
    EXIT_RIGHT,
    UNKNOWN
}

/**
 * Three-tier distance urgency color scale (>300m / 100-300m / <100m).
 */
enum class DistanceUrgencyTier {
    CALM,
    PREPARE,
    IMMINENT;

    companion object {
        fun fromDistanceMeters(distanceMeters: Int): DistanceUrgencyTier = when {
            distanceMeters <= 0 -> CALM
            distanceMeters < 100 -> IMMINENT
            distanceMeters <= 300 -> PREPARE
            else -> CALM
        }
    }
}

/**
 * Switchable Liquid Glass UI surface theme (Light / Dark).
 */
enum class ThemeMode {
    LIGHT,
    DARK
}

data class LaneSlot(
    val index: Int, // 0-based from left to right
    val allowedDirections: Set<ManeuverType>,
    val isRecommended: Boolean
)

data class JunctionBranch(
    val bearingDegrees: Float, // 0..360 relative to true north
    val isTargetRoute: Boolean,
    val isElevated: Boolean,
    val roadClass: String
)

/**
 * Immutable Guidance Event driving Overlay, Coolwalk Card, Windshield HUD, and TTS.
 * Under Strict Fallback, `lanes == null` and `osmSpeedLimitKmh == null` MUST hide those elements.
 */
data class GuidanceEvent(
    val timestampMs: Long,
    val targetRoadName: String,
    val distanceMeters: Int,
    val maneuver: ManeuverType,
    val elevationIntent: RoadElevationIntent,
    val lanes: List<LaneSlot>? = null, // null = Strict Fallback: hide lane strip
    val junctionBranches: List<JunctionBranch>? = null,
    val currentSpeedKmh: Int = 0,
    val osmSpeedLimitKmh: Int? = null, // Pure OSM maxspeed; null = Strict Fallback: hide
    val isHotfixMatched: Boolean = false,
    val roadClassIsExpressway: Boolean = false,
    val roadPrefix: String = "",
    val chainedManeuver: ManeuverType? = null,
    val vehicleHeadingDeg: Float = 0f,
    val ttsOverride: String? = null,
    val isLaneInferredFromCount: Boolean = false
) {
    val urgencyTier: DistanceUrgencyTier
        get() = DistanceUrgencyTier.fromDistanceMeters(distanceMeters)

    fun distanceProgressRatio(maxReferenceMeters: Int = if (roadClassIsExpressway) 1200 else 400): Float {
        if (distanceMeters <= 0 || maxReferenceMeters <= 0) return 0f
        if (distanceMeters >= maxReferenceMeters) return 0.14f
        val ratio = 1f - (distanceMeters.toFloat() / maxReferenceMeters.toFloat()) * 0.86f
        return ratio.coerceIn(0.14f, 1f)
    }

    fun formattedDistance(): Pair<String, String> = when {
        distanceMeters <= 0 -> "--" to ""
        distanceMeters < 1000 -> distanceMeters.toString() to "m"
        else -> String.format(java.util.Locale.US, "%.1f", distanceMeters / 1000.0) to "km"
    }
}

/**
 * Output of `:core-parser` before spatial enrichment in `:core-spatial`.
 */
data class ParsedNotification(
    val timestampMs: Long,
    val isValid: Boolean,
    val targetRoadName: String,
    val roadPrefix: String,
    val distanceMeters: Int,
    val maneuver: ManeuverType,
    val chainedManeuver: ManeuverType?,
    val elevationIntent: RoadElevationIntent,
    val roadClassIsExpressway: Boolean,
    val iconClassifiedManeuver: ManeuverType = ManeuverType.UNKNOWN,
    val rawTitle: String = "",
    val rawText: String = "",
    val rawSubText: String = ""
) {
    fun toMinimalGuidanceEvent(currentSpeedKmh: Int = 0): GuidanceEvent = GuidanceEvent(
        timestampMs = timestampMs,
        targetRoadName = targetRoadName,
        distanceMeters = distanceMeters,
        maneuver = maneuver,
        elevationIntent = elevationIntent,
        lanes = null, // Strict Fallback: Ticket #1 has no OSM DB yet, never fabricate fake lanes
        junctionBranches = null,
        currentSpeedKmh = currentSpeedKmh,
        osmSpeedLimitKmh = null, // Strict Fallback: never fabricate speed limits
        isHotfixMatched = false,
        roadClassIsExpressway = roadClassIsExpressway,
        roadPrefix = roadPrefix,
        chainedManeuver = chainedManeuver
    )
}

/**
 * Aggregate live state exposed to UI & OverlayService.
 */
data class NavigationUiState(
    val isListenerConnected: Boolean = false,
    val isOverlayRunning: Boolean = false,
    val isNavigating: Boolean = false,
    val displayMode: DisplayMode = DisplayMode.HIDDEN,
    val isManuallyCollapsed: Boolean = false,
    val isStaleFallback: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.LIGHT,
    val autoCollapseEnabled: Boolean = true,
    val overlayOpacity: Float = 0.85f,
    val activeEvent: GuidanceEvent? = null,
    val lastParsedNotification: ParsedNotification? = null
)
