package io.github.blackwellcode.streamvault.player

import android.content.Context
import android.content.SharedPreferences
import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Switch “Normalize volume”; off by default, like on the desktop. */
class VolumeLevelingStore(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PlaybackSpeedStore.PREFS_NAME, Context.MODE_PRIVATE),
    )

    fun isEnabled(): Boolean = prefs.getBoolean(KEY_NORMALIZE_VOLUME, false)

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_NORMALIZE_VOLUME, enabled).apply()
    }

    companion object {
        const val KEY_NORMALIZE_VOLUME = "normalize_volume"
    }
}

/** The switch for the whole app: VOD and live player follow the same state. */
class VolumeLevelingSetting(private val store: VolumeLevelingStore) {
    private val _enabled = MutableStateFlow(store.isEnabled())
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    /** Takes effect immediately and is saved. */
    fun setEnabled(on: Boolean) {
        store.setEnabled(on)
        _enabled.value = on
    }
}

/**
 * Compressor with makeup gain: above [thresholdDb] the level is compressed by [ratio] and then raised
 * so that [referenceDb] (usual speaking volume) stays equally loud. Quieter parts become louder,
 * louder parts quieter. The limiter catches peaks so that nothing clips.
 */
internal data class LevelingParams(
    val thresholdDb: Float = -30f,
    val ratio: Float = 3f,
    val referenceDb: Float = -18f,
    val kneeDb: Float = 6f,
    val attackMs: Float = 10f,
    val releaseMs: Float = 250f,
    val limiterThresholdDb: Float = -1f,
    val limiterRatio: Float = 10f,
    val limiterAttackMs: Float = 1f,
    val limiterReleaseMs: Float = 60f,
) {
    val makeupGainDb: Float get() = (referenceDb - thresholdDb).coerceAtLeast(0f) * (1f - 1f / ratio)
}

/** An effect attached to an audio session. */
internal fun interface LevelingEffect {
    fun release()
}

/**
 * Holds at most one effect, always on the current audio session of the player.
 * If the device cannot create the effect, the video continues unchanged.
 */
@OptIn(UnstableApi::class)
internal class VolumeLeveler(
    enabled: Boolean,
    private val create: (Int) -> LevelingEffect = { createLevelingEffect(it) },
    private val logError: (String, Throwable) -> Unit = { msg, e -> Log.e(TAG, msg, e) },
) {
    private var enabled = enabled
    private var sessionId = C.AUDIO_SESSION_ID_UNSET
    private var effect: LevelingEffect? = null

    fun setEnabled(on: Boolean) {
        if (on == enabled) return
        enabled = on
        if (on) attach() else detach()
    }

    fun onSession(id: Int) {
        if (id == sessionId) return
        detach()
        sessionId = id
        attach()
    }

    /** Call before releasing the player. */
    fun release() {
        detach()
        sessionId = C.AUDIO_SESSION_ID_UNSET
    }

    private fun attach() {
        // Session 0 would be the sound of the whole device.
        if (!enabled || sessionId == C.AUDIO_SESSION_ID_UNSET || effect != null) return
        effect = try {
            create(sessionId)
        } catch (e: RuntimeException) {
            // Besides IllegalArgument/IllegalState/UnsupportedOperationException, AudioEffect also throws RuntimeException itself.
            logError("Volume normalization unavailable", e)
            null
        }
    }

    private fun detach() {
        val old = effect ?: return
        effect = null
        try {
            old.release()
        } catch (e: RuntimeException) {
            logError("Volume normalization did not shut down cleanly", e)
        }
    }

    private companion object {
        const val TAG = "StreamVaultLeveler"
    }
}

/** Keeps the effect of one screen on its current player and follows the switch. */
@OptIn(UnstableApi::class)
internal class PlayerLeveling(
    scope: CoroutineScope,
    enabled: StateFlow<Boolean>,
    private val leveler: VolumeLeveler = VolumeLeveler(enabled.value),
) {
    private val listener = object : Player.Listener {
        override fun onAudioSessionIdChanged(audioSessionId: Int) = leveler.onSession(audioSessionId)
    }

    init {
        scope.launch { enabled.collect(leveler::setEnabled) }
    }

    fun attach(player: ExoPlayer) {
        player.addListener(listener)
        leveler.onSession(player.audioSessionId)
    }

    /** Call before releasing the player. */
    fun detach(player: ExoPlayer) {
        player.removeListener(listener)
        leveler.release()
    }
}

private fun createLevelingEffect(sessionId: Int, params: LevelingParams = LevelingParams()): LevelingEffect {
    // One band over the whole audible range; the system adapts the channel count to the session.
    val config = DynamicsProcessing.Config.Builder(
        DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2, false, 0, true, 1, false, 0, true,
    ).build()
    val band = DynamicsProcessing.MbcBand(
        true, FULL_RANGE_HZ, params.attackMs, params.releaseMs, params.ratio, params.thresholdDb, params.kneeDb,
        // No noise gate: quiet passages should stay audible.
        NOISE_GATE_OFF_DB, 1f, 0f, params.makeupGainDb,
    )
    config.setMbcAllChannelsTo(DynamicsProcessing.Mbc(true, true, 1).apply { setBand(0, band) })
    config.setLimiterAllChannelsTo(
        DynamicsProcessing.Limiter(
            true, true, 0, params.limiterAttackMs, params.limiterReleaseMs, params.limiterRatio, params.limiterThresholdDb, 0f,
        ),
    )
    val effect = DynamicsProcessing(0, sessionId, config)
    try {
        val status = effect.setEnabled(true)
        check(status == AudioEffect.SUCCESS) { "Enabling refused ($status)" }
    } catch (e: RuntimeException) {
        effect.release()
        throw e
    }
    return LevelingEffect(effect::release)
}

private const val FULL_RANGE_HZ = 20_000f
private const val NOISE_GATE_OFF_DB = -90f
