package app.morningroutine.sound

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Sounds are synthesized on the device (soft bell tones), so the app ships no third-party
 * audio files.
 */
object Tones {
    private const val RATE = 22050

    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    /** A soft bell: sine plus a quiet octave, with exponential decay. */
    private fun bell(freq: Double, seconds: Double, gain: Double): ShortArray {
        val n = (RATE * seconds).toInt()
        return ShortArray(n) { i ->
            val t = i.toDouble() / RATE
            val attack = (t / 0.015).coerceAtMost(1.0)
            val env = attack * exp(-3.2 * t / seconds)
            val v = sin(2 * PI * freq * t) + 0.25 * sin(2 * PI * freq * 2 * t) + 0.08 * sin(2 * PI * freq * 3 * t)
            (v / 1.33 * env * gain * Short.MAX_VALUE).toInt().toShort()
        }
    }

    private fun mix(parts: List<Pair<Double, ShortArray>>): ShortArray {
        val len = parts.maxOf { (start, s) -> (start * RATE).toInt() + s.size }
        val out = IntArray(len)
        for ((start, s) in parts) {
            val off = (start * RATE).toInt()
            for (i in s.indices) out[off + i] += s[i].toInt()
        }
        return ShortArray(len) { out[it].coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort() }
    }

    private suspend fun play(pcm: ShortArray) = withContext(Dispatchers.IO) {
        val track = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
        try {
            track.write(pcm, 0, pcm.size)
            track.play()
            delay(pcm.size * 1000L / RATE + 50)
        } finally {
            track.release()
        }
    }

    /** Two-note "ding-dong" played before a spoken reminder. */
    suspend fun chime() = play(mix(listOf(0.0 to bell(880.0, 0.9, 0.35), 0.28 to bell(659.25, 1.2, 0.35))))

    /** Brighter rising arpeggio for a star. */
    suspend fun fanfare() = play(
        mix(listOf(523.25, 659.25, 783.99, 1046.5).mapIndexed { i, f -> i * 0.14 to bell(f, 1.0, 0.3) })
    )

    /** Firm double knock for running late. */
    suspend fun knock() = play(mix(listOf(0.0 to bell(392.0, 0.5, 0.45), 0.22 to bell(392.0, 0.6, 0.45))))

    /** One phrase of the gentle wake-up melody. [step] varies the phrase; [gain] fades in over time. */
    suspend fun wakePhrase(step: Int, gain: Double) {
        // Pentatonic (C major) phrases, slow and soft.
        val phrases = listOf(
            listOf(523.25, 659.25, 783.99, 659.25),
            listOf(587.33, 783.99, 880.0, 783.99),
            listOf(659.25, 783.99, 1046.5, 880.0),
            listOf(523.25, 587.33, 659.25, 523.25),
        )
        val notes = phrases[step % phrases.size]
        play(mix(notes.mapIndexed { i, f -> i * 0.55 to bell(f, 2.2, gain) }))
    }
}
