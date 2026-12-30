package dev.afterbeep.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/** Creates greeting.wav (16-bit PCM mono) — the engine plays it into the call. */
class GreetingManager(private val ctx: Context, private val target: () -> File) {
    private val _recording = MutableStateFlow(false)
    val recording: StateFlow<Boolean> = _recording.asStateFlow()
    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level.asStateFlow()
    private val _levels = MutableStateFlow<List<Float>>(emptyList())
    val levels: StateFlow<List<Float>> = _levels.asStateFlow()
    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    @Volatile private var stopRequested = false

    /** Records from the mic until [stop] or [maxMs]. Applies optional noise suppression & loudness normalization. */
    @SuppressLint("MissingPermission")
    suspend fun record(maxMs: Long = 30_000, normalize: Boolean = true): Boolean = withContext(Dispatchers.IO) {
        val rate = 48_000
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            rate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            max(min * 4, 48_000),
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return@withContext false
        }
        val ns = runCatching {
            if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true } else null
        }.getOrNull()

        val tmp = File(target().parentFile, "greeting.rec")
        val pcm = ByteArrayOutputStream()
        val recentLevels = ArrayDeque<Float>()
        stopRequested = false
        _recording.value = true
        _levels.value = emptyList()
        val start = System.currentTimeMillis()
        try {
            val buf = ByteArray(4800)
            rec.startRecording()
            while (!stopRequested && System.currentTimeMillis() - start < maxMs) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) break
                pcm.write(buf, 0, n)
                var peak = 0
                for (i in 0 until n - 1 step 2) {
                    val sample = ((buf[i].toInt() and 0xff) or (buf[i + 1].toInt() shl 8)).toShort().toInt()
                    peak = max(peak, abs(sample))
                }
                val lv = (peak / 32768f).coerceIn(0f, 1f)
                _level.value = lv
                recentLevels.addLast(lv)
                while (recentLevels.size > 36) recentLevels.removeFirst()
                _levels.value = recentLevels.toList()
                _elapsedMs.value = System.currentTimeMillis() - start
            }
        } finally {
            runCatching { rec.stop() }
            runCatching { ns?.release() }
            rec.release()
            _recording.value = false
            _level.value = 0f
            _levels.value = emptyList()
        }
        val bytes = pcm.toByteArray()
        if (bytes.size < rate) return@withContext false // < 0.5 s
        if (normalize) {
            val samples = ShortArray(bytes.size / 2) { i ->
                ((bytes[2 * i].toInt() and 0xff) or (bytes[2 * i + 1].toInt() shl 8)).toShort()
            }
            Wav.writeMono16(tmp, Wav.normalizePcm16(samples), rate)
        } else {
            FileOutputStream(tmp).use { out ->
                out.write(ByteArray(44))
                out.write(bytes)
            }
            Wav.fixHeader(tmp, rate)
        }
        tmp.renameTo(target())
    }

    fun stop() { stopRequested = true }

    /** Synthesizes [text] with the system TTS voice into greeting.wav. Supports language tag, rate, and pitch. */
    suspend fun synthesize(
        text: String,
        languageTag: String = "auto",
        rate: Float = 0.95f,
        pitch: Float = 1.0f,
    ): Boolean = withContext(Dispatchers.Main) {
        val ready = CompletableDeferred<Boolean>()
        lateinit var tts: TextToSpeech
        tts = TextToSpeech(ctx) { ready.complete(it == TextToSpeech.SUCCESS) }
        try {
            if (!withTimeout(10_000) { ready.await() }) return@withContext false
            val locale = when (languageTag) {
                "en-IN" -> Locale("en", "IN")
                "en-US" -> Locale.US
                "hi-IN" -> Locale("hi", "IN")
                else -> Locale.getDefault()
            }
            val res = tts.setLanguage(locale)
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts.language = Locale.getDefault()
            }
            tts.setSpeechRate(rate.coerceIn(0.6f, 1.5f))
            tts.setPitch(pitch.coerceIn(0.7f, 1.4f))
            val out = File(target().parentFile, "greeting.tts")
            val done = CompletableDeferred<Boolean>()
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { done.complete(true) }
                @Deprecated("Deprecated in Java") override fun onError(id: String?) { done.complete(false) }
            })
            tts.synthesizeToFile(text, Bundle(), out, "greeting")
            val ok = withTimeout(30_000) { done.await() }
            if (ok && out.length() > 1000) {
                withContext(Dispatchers.IO) { out.renameTo(target()) }
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        } finally {
            tts.shutdown()
        }
    }
}

object Wav {
    fun fixHeader(f: File, rate: Int, channels: Int = 1) {
        RandomAccessFile(f, "rw").use { raf ->
            val dataLen = (raf.length() - 44).toInt().coerceAtLeast(0)
            raf.seek(0)
            raf.write(buildHeader(dataLen, rate, channels))
        }
    }

    fun writeMono16(f: File, samples: ShortArray, rate: Int) {
        val dataLen = samples.size * 2
        val bytes = ByteArray(dataLen)
        for (i in samples.indices) {
            val s = samples[i].toInt()
            bytes[2 * i] = (s and 0xff).toByte()
            bytes[2 * i + 1] = ((s shr 8) and 0xff).toByte()
        }
        FileOutputStream(f).use { out ->
            out.write(buildHeader(dataLen, rate, 1))
            out.write(bytes)
        }
    }

    /** Soft peak normalizes PCM16 audio to ~85% full scale (-1.4 dBFS) with max 6x gain cap. */
    fun normalizePcm16(samples: ShortArray, targetPeak: Float = 27800f, maxGain: Float = 6f): ShortArray {
        var peak = 1
        for (s in samples) {
            val a = abs(s.toInt())
            if (a > peak) peak = a
        }
        if (peak < 250) return samples // near silence; don't amplify background hiss
        val gain = (targetPeak / peak).coerceIn(0.5f, maxGain)
        if (abs(gain - 1f) < 0.08f) return samples
        return ShortArray(samples.size) { i ->
            (samples[i] * gain).toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    private fun buildHeader(dataLen: Int, rate: Int, channels: Int): ByteArray {
        val h = ByteArray(44)
        fun put(o: Int, s: String) = s.forEachIndexed { i, c -> h[o + i] = c.code.toByte() }
        fun le16(o: Int, v: Int) { h[o] = v.toByte(); h[o + 1] = (v shr 8).toByte() }
        fun le32(o: Int, v: Int) { le16(o, v); le16(o + 2, v shr 16) }
        put(0, "RIFF"); le32(4, 36 + dataLen); put(8, "WAVE"); put(12, "fmt ")
        le32(16, 16); le16(20, 1); le16(22, channels); le32(24, rate); le32(28, rate * 2 * channels)
        le16(32, 2 * channels); le16(34, 16); put(36, "data"); le32(40, dataLen)
        return h
    }

    fun durationMs(f: File): Long = runCatching {
        RandomAccessFile(f, "r").use { raf ->
            val h = ByteArray(44); raf.readFully(h)
            val rate = (h[24].toInt() and 0xff) or ((h[25].toInt() and 0xff) shl 8) or ((h[26].toInt() and 0xff) shl 16)
            val ch = (h[22].toInt() and 0xff).coerceAtLeast(1)
            if (rate <= 0) 0L else ((raf.length() - 44).coerceAtLeast(0) * 1000 / (rate.toLong() * 2 * ch))
        }
    }.getOrDefault(0L)

    /** Reads sample rate from a standard WAV header. */
    fun sampleRate(f: File): Int = runCatching {
        RandomAccessFile(f, "r").use { raf ->
            val h = ByteArray(44); raf.readFully(h)
            (h[24].toInt() and 0xff) or ((h[25].toInt() and 0xff) shl 8) or ((h[26].toInt() and 0xff) shl 16)
        }
    }.getOrDefault(16_000)

    /** Simple voice-activity & loudness inspection on a WAV file (works offline instantly). */
    data class AudioStats(val activeSpeechRatio: Float, val peakDb: Float, val isLikelySilence: Boolean)

    fun analyze(f: File): AudioStats = runCatching {
        RandomAccessFile(f, "r").use { raf ->
            val dataLen = (raf.length() - 44).coerceAtLeast(0)
            if (dataLen < 3200) return AudioStats(0f, -60f, true)
            val buf = ByteArray(dataLen.toInt())
            raf.seek(44); raf.readFully(buf)
            val samples = buf.size / 2
            val window = 800
            var activeWindows = 0
            var totalWindows = 0
            var peak = 1
            var i = 0
            while (i + window <= samples) {
                var sumSq = 0.0
                for (j in i until i + window) {
                    val s = ((buf[2 * j].toInt() and 0xff) or (buf[2 * j + 1].toInt() shl 8)).toShort().toInt()
                    val a = abs(s)
                    if (a > peak) peak = a
                    sumSq += (s / 32768.0) * (s / 32768.0)
                }
                val rms = kotlin.math.sqrt(sumSq / window)
                if (rms > 0.018) activeWindows++
                totalWindows++
                i += window
            }
            val ratio = if (totalWindows > 0) activeWindows.toFloat() / totalWindows else 0f
            val peakDb = (20.0 * kotlin.math.log10(peak / 32768.0)).toFloat().coerceAtLeast(-60f)
            AudioStats(ratio, peakDb, isLikelySilence = peak < 600 || ratio < 0.04f)
        }
    }.getOrDefault(AudioStats(0f, -60f, false))
}
