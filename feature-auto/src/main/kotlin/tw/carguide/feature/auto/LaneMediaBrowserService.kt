package tw.carguide.feature.auto

import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.media.MediaBrowserServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import tw.carguide.core.parser.NavigationRuntime

/**
 * Android Auto Coolwalk MediaBrowserService (ADR-002 / Ticket #5).
 *
 * Event-driven MediaSession lifecycle:
 * - Only activates `MediaSessionCompat` and pushes the 512x512 high-contrast card bitmap
 *   (`METADATA_KEY_ALBUM_ART`) when entering a junction alert zone or Hotfix override.
 * - Releases the session (`isActive = false`, `STATE_NONE`) as soon as the vehicle returns
 *   to cruise or ends navigation so the user's music app seamlessly reclaims the Coolwalk card.
 */
class LaneMediaBrowserService : MediaBrowserServiceCompat() {

    companion object {
        private const val ROOT_ID = "carguide_tw_root"
        private const val ITEM_GUIDANCE_ID = "carguide_tw_active_guidance"
    }

    private lateinit var mediaSession: MediaSessionCompat
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        mediaSession = MediaSessionCompat(this, "CarGuideTwCoolwalkSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    // Keep silent: CarGuide TW never steals audio playback from music apps
                }

                override fun onPause() {
                    deactivateSession()
                }

                override fun onStop() {
                    deactivateSession()
                }
            })
            setPlaybackState(
                PlaybackStateCompat.Builder()
                    .setState(PlaybackStateCompat.STATE_NONE, 0L, 0f)
                    .build()
            )
            isActive = false
        }
        sessionToken = mediaSession.sessionToken
        startObservingGuidance()
    }

    override fun onGetRoot(
        clientPackageName: String,
        clientUid: Int,
        rootHints: Bundle?
    ): BrowserRoot {
        return BrowserRoot(ROOT_ID, null)
    }

    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowserCompat.MediaItem>>
    ) {
        if (parentId != ROOT_ID) {
            result.sendResult(mutableListOf())
            return
        }
        val item = MediaBrowserCompat.MediaItem(
            MediaDescriptionCompat.Builder()
                .setMediaId(ITEM_GUIDANCE_ID)
                .setTitle("CarGuide TW 車道與高架引導")
                .setSubtitle("進入路口自動顯示高對比車道副卡")
                .build(),
            MediaBrowserCompat.MediaItem.FLAG_PLAYABLE
        )
        result.sendResult(mutableListOf(item))
    }

    override fun onDestroy() {
        observerJob?.cancel()
        observerJob = null
        deactivateSession()
        mediaSession.release()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startObservingGuidance() {
        if (observerJob != null) return
        observerJob = serviceScope.launch {
            combine(
                NavigationRuntime.stateHolder.uiState,
                CoolwalkRuntimeConfig.enabled,
                CoolwalkRuntimeConfig.compatibilityMode
            ) { uiState, enabled, compatMode ->
                Triple(uiState, enabled, compatMode)
            }.collect { (uiState, enabled, compatMode) ->
                val decision = CoolwalkSessionPolicy.evaluate(uiState, enabled)
                if (decision.shouldActivateSession && decision.event != null) {
                    pushCoolwalkCard(decision, compatMode)
                } else {
                    deactivateSession()
                }
            }
        }
    }

    private fun pushCoolwalkCard(
        decision: CoolwalkCardDecision,
        compatMode: CoolwalkCompatibilityMode
    ) {
        val event = decision.event ?: return
        val artBitmap = CoolwalkCardBitmapRenderer.render(event)

        val metadata = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, ITEM_GUIDANCE_ID)
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, decision.title)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, decision.subtitle)
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, "CarGuide TW")
            .putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, artBitmap)
            .build()

        val playbackState = when (compatMode) {
            CoolwalkCompatibilityMode.METADATA_ONLY_PRESERVE_MUSIC -> PlaybackStateCompat.STATE_PAUSED
            CoolwalkCompatibilityMode.ACTIVE_PLAYBACK_TAKEOVER -> PlaybackStateCompat.STATE_PLAYING
        }

        mediaSession.setMetadata(metadata)
        mediaSession.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(PlaybackStateCompat.ACTION_STOP or PlaybackStateCompat.ACTION_PAUSE)
                .setState(playbackState, 0L, 1.0f)
                .build()
        )
        if (!mediaSession.isActive) {
            mediaSession.isActive = true
        }
        CoolwalkRuntimeConfig.setSessionActive(true)
    }

    private fun deactivateSession() {
        if (mediaSession.isActive) {
            mediaSession.setPlaybackState(
                PlaybackStateCompat.Builder()
                    .setState(PlaybackStateCompat.STATE_NONE, 0L, 0f)
                    .build()
            )
            mediaSession.isActive = false
        }
        CoolwalkRuntimeConfig.setSessionActive(false)
    }
}
