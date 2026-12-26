package com.aurum.app.ui.common

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.aurum.app.data.Prefs
import com.aurum.app.l10n.tr
import com.aurum.app.ui.theme.LocalPalette
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/** The dial's voice where there is one; null keeps dials silent and hides the switch. */
val LocalDialSound = staticCompositionLocalOf<DialSound?> { null }

/**
 * A short mechanical tick for each notch of a dial, made here from a decaying
 * tone and a little noise. Off until the person turns it on, and silent when
 * the phone is.
 */
class DialSound(private val prefs: Prefs) {
    var isOn by mutableStateOf(prefs.dialSound)
        private set
    private var soft: AudioTrack? = null
    private var firm: AudioTrack? = null
    private var lastMillis = 0L

    fun toggle() {
        isOn = !isOn
        prefs.dialSound = isOn
        if (isOn) tick(true) else release()
    }

    fun tick(isFirm: Boolean) {
        if (!isOn) return
        val now = SystemClock.uptimeMillis()
        // A fast wheel purrs instead of piling clicks on one another.
        if (now - lastMillis < 24 && !isFirm) return
        lastMillis = now
        runCatching {
            val track = if (isFirm) firm ?: track(1500.0, 0.5).also { firm = it } else soft ?: track(2600.0, 0.28).also { soft = it }
            if (track.playState != AudioTrack.PLAYSTATE_STOPPED) track.stop()
            track.reloadStaticData()
            track.play()
        }
    }

    fun release() {
        soft?.release()
        firm?.release()
        soft = null
        firm = null
    }

    private fun track(hertz: Double, volume: Double): AudioTrack {
        val random = Random(7)
        val samples = ShortArray(RATE / 70) { i ->
            val t = i.toDouble() / RATE
            val body = sin(2 * PI * hertz * t) * exp(-t * 520)
            val click = (random.nextDouble() * 2 - 1) * exp(-t * 1800)
            ((body * 0.7 + click * 0.3) * volume * Short.MAX_VALUE).toInt().toShort()
        }
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
            )
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
            .also { it.write(samples, 0, samples.size) }
    }

    private companion object { const val RATE = 44_100 }
}

/** Turns the ticking on and off, beside the dial it belongs to. */
@Composable
internal fun SoundButton(sound: DialSound) {
    val label = if (sound.isOn) tr("Turn dial sound off") else tr("Turn dial sound on")
    val p = LocalPalette.current
    IconButton(sound::toggle, Modifier.semantics { contentDescription = label }) {
        Icon(if (sound.isOn) AurumIcons.sound else AurumIcons.soundOff, null, tint = if (sound.isOn) p.accent else p.textTertiary, modifier = Modifier.size(18.dp))
    }
}
