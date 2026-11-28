package tw.carguide

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import tw.carguide.core.parser.NavigationRuntime
import tw.carguide.core.parser.NotificationParser
import tw.carguide.core.spatial.AndroidSqliteRoadDataSource
import tw.carguide.core.spatial.DecisionDiagnostics
import tw.carguide.core.spatial.GpsSample
import tw.carguide.core.spatial.GuidanceDecisionEngine
import tw.carguide.core.spatial.HotfixInterchangeRepository
import tw.carguide.core.spatial.SpatialMatcher
import java.io.File

/**
 * Process-level coordinator bridging `:core-spatial` (`taiwan_roads.sqlite` R*Tree +
 * user-editable `hotfix_interchanges.json`) with [NavigationRuntime] and Ticket #2 trajectory replay.
 */
object SpatialGuidanceController {

    private var dataSource: AndroidSqliteRoadDataSource? = null
    private var hotfixRepo: HotfixInterchangeRepository? = null
    private var hotfixFile: File? = null
    private var engine: GuidanceDecisionEngine? = null

    private val _lastDiagnostics = MutableStateFlow(DecisionDiagnostics())
    val lastDiagnostics: StateFlow<DecisionDiagnostics> = _lastDiagnostics.asStateFlow()

    private val _hotfixCount = MutableStateFlow(0)
    val hotfixCount: StateFlow<Int> = _hotfixCount.asStateFlow()

    private val _hotfixPath = MutableStateFlow("")
    val hotfixPath: StateFlow<String> = _hotfixPath.asStateFlow()

    @Synchronized
    fun ensureInitialized(context: Context) {
        if (engine != null) return
        val appCtx = context.applicationContext
        val ds = AndroidSqliteRoadDataSource.openFromAssetsOrStorage(appCtx)
        val (repo, file) = HotfixInterchangeRepository.loadOrSeedOnAndroid(appCtx)

        dataSource = ds
        hotfixRepo = repo
        hotfixFile = file
        _hotfixCount.value = repo.getAll().size
        _hotfixPath.value = file.absolutePath
        engine = GuidanceDecisionEngine(
            spatialMatcher = SpatialMatcher(ds),
            hotfixRepository = repo
        )
    }

    fun reloadHotfixFile(): Int {
        val file = hotfixFile ?: return 0
        val repo = hotfixRepo ?: return 0
        if (!file.exists()) return repo.getAll().size
        val loaded = runCatching {
            repo.loadFromJsonString(file.readText(Charsets.UTF_8))
        }.getOrNull() ?: return repo.getAll().size
        _hotfixCount.value = loaded.size
        return loaded.size
    }

    /**
     * Runs a simulated GPS coordinate + Google Maps notification through the real SQLite R*Tree
     * spatial engine & Hotfix repository, publishing the enriched GuidanceEvent to the live overlay.
     */
    fun replayTrajectoryPoint(
        context: Context,
        title: String,
        text: String,
        lat: Double,
        lng: Double,
        headingDeg: Float,
        speedKmh: Int,
        accuracyMeters: Float = 6f
    ) {
        ensureInitialized(context)
        val now = System.currentTimeMillis()
        val parsed = NotificationParser.parse(
            title = title,
            text = text,
            subText = "",
            timestampMs = now
        )
        val gps = GpsSample(
            lat = lat,
            lng = lng,
            headingDeg = headingDeg,
            speedKmh = speedKmh,
            accuracyMeters = accuracyMeters,
            timestampMs = now
        )
        val decision = engine!!.evaluate(parsed, gps, nowMs = now)
        _lastDiagnostics.value = decision.diagnostics
        NavigationRuntime.stateHolder.onEnrichedGuidanceEvent(decision.event, parsed)
    }
}
