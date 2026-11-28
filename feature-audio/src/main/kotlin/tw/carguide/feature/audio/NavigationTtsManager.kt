package tw.carguide.feature.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import tw.carguide.core.model.GuidanceEvent
import java.util.Locale

/**
 * Single dominant navigation TTS pipeline (ADR-002).
 *
 * Uses `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE` + `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`
 * so background music (Spotify / YouTube Music / KKBOX) smoothly ducks during announcements
 * and automatically restores full volume on completion without pausing playback.
 */
class NavigationTtsManager(
    context: Context,
    private val planner: TtsAnnouncementPlanner = TtsAnnouncementPlanner()
) : TextToSpeech.OnInitListener {

    enum class VoiceProfile {
        STANDARD_FEMALE,
        DEEP_MALE
    }

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val navAudioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(
        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
    )
        .setAudioAttributes(navAudioAttributes)
        .setWillPauseWhenDucked(false)
        .build()

    private var tts: TextToSpeech? = null

    @Volatile
    private var isTtsReady: Boolean = false

    @Volatile
    private var isEnabled: Boolean = true

    @Volatile
    private var voiceProfile: VoiceProfile = VoiceProfile.STANDARD_FEMALE

    private val _lastSpokenText = MutableStateFlow("")
    val lastSpokenText: StateFlow<String> = _lastSpokenText.asStateFlow()

    init {
        runCatching {
            tts = TextToSpeech(appContext, this)
        }
    }

    override fun onInit(status: Int) {
        val engine = tts ?: return
        if (status != TextToSpeech.SUCCESS) return

        val langRes = engine.setLanguage(Locale.TAIWAN)
        if (langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.setLanguage(Locale.TRADITIONAL_CHINESE)
        }
        engine.setAudioAttributes(navAudioAttributes)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) {
                abandonAudioFocus()
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                abandonAudioFocus()
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                abandonAudioFocus()
            }
        })
        isTtsReady = true
        applyVoiceProfile(voiceProfile)
    }

    fun setVoiceProfile(profile: VoiceProfile) {
        voiceProfile = profile
        if (isTtsReady) {
            applyVoiceProfile(profile)
        }
    }

    fun getVoiceProfile(): VoiceProfile = voiceProfile

    private fun applyVoiceProfile(profile: VoiceProfile) {
        val engine = tts ?: return
        runCatching {
            val twVoices = engine.voices
                ?.filter { v ->
                    val lang = v.locale.language.lowercase(Locale.ROOT)
                    val country = v.locale.country.uppercase(Locale.ROOT)
                    (lang == "zh" || lang == "cmn") && (country == "TW" || v.name.contains("-tw-", ignoreCase = true))
                }
                ?.sortedBy { it.name }
                .orEmpty()

            when (profile) {
                VoiceProfile.STANDARD_FEMALE -> {
                    val femaleVoice = twVoices.firstOrNull { v ->
                        val n = v.name.lowercase(Locale.ROOT)
                        !n.contains("male") && !n.contains("ctd") && !n.contains("cte")
                    } ?: twVoices.firstOrNull()
                    if (femaleVoice != null) engine.voice = femaleVoice
                    engine.setPitch(1.00f)
                    engine.setSpeechRate(1.08f)
                }

                VoiceProfile.DEEP_MALE -> {
                    // Prefer Google TTS zh-TW male voice packs (e.g. cmn-tw-x-ctd / cte / explicit male)
                    val maleVoice = twVoices.firstOrNull { v ->
                        val n = v.name.lowercase(Locale.ROOT)
                        n.contains("ctd") || n.contains("cte") || n.contains("male")
                    } ?: twVoices.getOrNull(1) ?: twVoices.firstOrNull()

                    if (maleVoice != null) {
                        engine.voice = maleVoice
                    }
                    // Apply calm, deeper baritone tuning (subtle if native male voice found, deeper if single pack)
                    val isNativeMale = maleVoice?.name?.lowercase(Locale.ROOT)?.let {
                        it.contains("ctd") || it.contains("cte") || it.contains("male")
                    } == true
                    engine.setPitch(if (isNativeMale) 0.90f else 0.78f)
                    engine.setSpeechRate(1.01f)
                }
            }
        }
    }

    fun setEnabled(enabled: Boolean) {
        isEnabled = enabled
        if (!enabled) {
            runCatching { tts?.stop() }
            abandonAudioFocus()
        }
    }

    fun isEnabled(): Boolean = isEnabled

    /**
     * Evaluates a [GuidanceEvent] through [TtsAnnouncementPlanner] and speaks if an unspoken
     * mileage stage is reached.
     */
    fun onGuidanceEvent(event: GuidanceEvent) {
        if (!isEnabled) return
        val planned = planner.plan(event) ?: return
        speak(planned.text, flushQueue = planned.stage == TtsAnnouncementPlanner.AnnouncementStage.NEAR)
    }

    fun onNavigationCleared() {
        planner.reset()
        runCatching { tts?.stop() }
        abandonAudioFocus()
    }

    /**
     * Speaks an utterance immediately while ducking background music via AudioFocus.
     */
    fun speak(text: String, flushQueue: Boolean = true) {
        if (!isEnabled || text.isBlank()) return
        _lastSpokenText.value = text
        if (!isTtsReady) return

        requestAudioFocus()
        val queueMode = if (flushQueue) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val utteranceId = "carguide_tts_${System.currentTimeMillis()}"
        runCatching {
            tts?.speak(text, queueMode, null, utteranceId)
        }.onFailure {
            abandonAudioFocus()
        }
    }

    fun shutdown() {
        isTtsReady = false
        isEnabled = false
        planner.reset()
        abandonAudioFocus()
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
    }

    private fun requestAudioFocus() {
        runCatching {
            audioManager?.requestAudioFocus(focusRequest)
        }
    }

    private fun abandonAudioFocus() {
        runCatching {
            audioManager?.abandonAudioFocusRequest(focusRequest)
        }
    }
}
