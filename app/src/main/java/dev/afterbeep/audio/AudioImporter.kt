package dev.afterbeep.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

data class ImportResult(
    val ok: Boolean,
    val displayName: String = "",
    val durationMs: Long = 0,
    val trimmed: Boolean = false,
    val error: String? = null,
)

/**
 * Decodes user-selected audio files (MP3, M4A, AAC, OGG, FLAC, WAV, etc.) into
 * 48 kHz 16-bit mono PCM WAV — the exact format Engine.java streams into the call.
 */
object AudioImporter {
    const val TARGET_RATE = 48_000
    const val DEFAULT_MAX_MS = 60_000L

    suspend fun importAudio(
        ctx: Context,
        uri: Uri,
        target: File,
        normalize: Boolean = true,
        maxDurationMs: Long = DEFAULT_MAX_MS,
    ): ImportResult = withContext(Dispatchers.IO) {
        val displayName = queryDisplayName(ctx, uri) ?: "Imported greeting"
        val tmpInput = File(target.parentFile, "greeting_import.src")
        val tmpOut = File(target.parentFile, "greeting_import.wav.tmp")
        try {
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmpInput).use { output -> input.copyTo(output) }
            } ?: return@withContext ImportResult(false, error = "Couldn't open that audio file")

            if (tmpInput.length() < 128) {
                return@withContext ImportResult(false, error = "Selected file is empty")
            }

            // Try fast-path WAV PCM first, fall back to MediaExtractor + MediaCodec for MP3/M4A/OGG/FLAC/etc.
            val decoded = decodeWavPcm(tmpInput, maxDurationMs) ?: decodeWithMediaCodec(tmpInput, maxDurationMs)
                ?: return@withContext ImportResult(false, error = "Unsupported audio format")

            if (decoded.samples.size < TARGET_RATE / 2) {
                return@withContext ImportResult(false, error = "Audio is too short (minimum 0.5 s)")
            }

            val finalSamples = if (normalize) Wav.normalizePcm16(decoded.samples) else decoded.samples
            Wav.writeMono16(tmpOut, finalSamples, TARGET_RATE)
            if (!tmpOut.renameTo(target)) {
                tmpOut.copyTo(target, overwrite = true)
                tmpOut.delete()
            }
            val durationMs = finalSamples.size * 1000L / TARGET_RATE
            ImportResult(ok = true, displayName = displayName, durationMs = durationMs, trimmed = decoded.trimmed)
        } catch (t: Throwable) {
            tmpOut.delete()
            ImportResult(false, error = t.message?.take(80) ?: "Failed to import audio")
        } finally {
            tmpInput.delete()
        }
    }

    private data class DecodedAudio(val samples: ShortArray, val trimmed: Boolean)

    private fun decodeWavPcm(file: File, maxDurationMs: Long): DecodedAudio? = runCatching {
        RandomAccessFile(file, "r").use { raf ->
            val header = ByteArray(12)
            raf.readFully(header)
            val riff = String(header, 0, 4, Charsets.US_ASCII)
            val wave = String(header, 8, 4, Charsets.US_ASCII)
            if (riff != "RIFF" || wave != "WAVE") return null

            var audioFormat = -1
            var channels = 1
            var sampleRate = 0
            var bitsPerSample = 16
            var dataOffset = -1L
            var dataSize = 0L

            var pos = 12L
            val chunkHdr = ByteArray(8)
            while (pos + 8 <= raf.length()) {
                raf.seek(pos)
                raf.readFully(chunkHdr)
                val id = String(chunkHdr, 0, 4, Charsets.US_ASCII)
                val size = (chunkHdr[4].toLong() and 0xff) or
                    ((chunkHdr[5].toLong() and 0xff) shl 8) or
                    ((chunkHdr[6].toLong() and 0xff) shl 16) or
                    ((chunkHdr[7].toLong() and 0xff) shl 24)
                if (id == "fmt " && size >= 16) {
                    val fmt = ByteArray(16)
                    raf.readFully(fmt)
                    audioFormat = le16(fmt, 0)
                    channels = le16(fmt, 2).coerceAtLeast(1)
                    sampleRate = le32(fmt, 4)
                    bitsPerSample = le16(fmt, 14)
                } else if (id == "data") {
                    dataOffset = pos + 8
                    dataSize = minOf(size, raf.length() - dataOffset)
                    break
                }
                pos += 8 + size + (size and 1L)
            }
            if (audioFormat != 1 || dataOffset < 0 || sampleRate <= 0) return null
            if (bitsPerSample !in setOf(8, 16, 24)) return null

            val bytesPerSample = bitsPerSample / 8
            val frameSize = bytesPerSample * channels
            val totalFrames = (dataSize / frameSize).toInt()
            val maxFrames = ((maxDurationMs * sampleRate) / 1000L).toInt()
            val trimmed = totalFrames > maxFrames
            val framesToRead = minOf(totalFrames, maxFrames)
            val data = ByteArray(framesToRead * frameSize)
            raf.seek(dataOffset)
            raf.readFully(data)

            val mono = ShortArray(framesToRead)
            for (i in 0 until framesToRead) {
                var sum = 0
                val base = i * frameSize
                for (c in 0 until channels) {
                    val off = base + c * bytesPerSample
                    val s = when (bitsPerSample) {
                        8 -> ((data[off].toInt() and 0xff) - 128) shl 8
                        16 -> ((data[off].toInt() and 0xff) or (data[off + 1].toInt() shl 8)).toShort().toInt()
                        else -> {
                            val v = (data[off].toInt() and 0xff) or
                                ((data[off + 1].toInt() and 0xff) shl 8) or
                                (data[off + 2].toInt() shl 16)
                            (v shl 8) shr 16
                        }
                    }
                    sum += s
                }
                mono[i] = (sum / channels).coerceIn(-32768, 32767).toShort()
            }
            DecodedAudio(resample(mono, sampleRate, TARGET_RATE), trimmed)
        }
    }.getOrNull()

    private fun decodeWithMediaCodec(file: File, maxDurationMs: Long): DecodedAudio? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            extractor.setDataSource(file.absolutePath)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    format = f
                    break
                }
            }
            if (trackIndex < 0 || format == null) return null
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            extractor.selectTrack(trackIndex)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            val maxSrcSamples = ((maxDurationMs * sampleRate) / 1000L).toInt()
            val pcmOut = ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var trimmed = false
            var totalFrames = 0

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(buf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val nf = codec.outputFormat
                        if (nf.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (nf.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            val chunk = ByteArray(info.size)
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            outBuf.get(chunk)
                            val framesInChunk = chunk.size / (2 * channels)
                            val remaining = ((maxDurationMs * sampleRate) / 1000L).toInt() - totalFrames
                            if (remaining <= 0) {
                                trimmed = true
                                outputDone = true
                            } else if (framesInChunk > remaining) {
                                pcmOut.write(chunk, 0, remaining * 2 * channels)
                                totalFrames += remaining
                                trimmed = true
                                outputDone = true
                            } else {
                                pcmOut.write(chunk)
                                totalFrames += framesInChunk
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                    }
                }
            }

            val raw = pcmOut.toByteArray()
            val frameCount = raw.size / (2 * channels)
            if (frameCount == 0) return null
            val bb = java.nio.ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            val mono = ShortArray(frameCount)
            for (i in 0 until frameCount) {
                var sum = 0
                for (c in 0 until channels) sum += bb.short.toInt()
                mono[i] = (sum / channels).coerceIn(-32768, 32767).toShort()
            }
            DecodedAudio(resample(mono, sampleRate, TARGET_RATE), trimmed)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun resample(src: ShortArray, fromRate: Int, toRate: Int): ShortArray {
        if (src.isEmpty() || fromRate == toRate || fromRate <= 0) return src
        val ratio = fromRate.toDouble() / toRate.toDouble()
        val outLen = max(1, (src.size / ratio).roundToInt())
        val out = ShortArray(outLen)
        for (i in 0 until outLen) {
            val pos = i * ratio
            val idx = pos.toInt()
            val frac = pos - idx
            val s0 = src[idx.coerceIn(0, src.lastIndex)].toInt()
            val s1 = src[(idx + 1).coerceIn(0, src.lastIndex)].toInt()
            out[i] = (s0 + (s1 - s0) * frac).roundToInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    private fun queryDisplayName(ctx: Context, uri: Uri): String? = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun le16(b: ByteArray, o: Int) = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8)
    private fun le32(b: ByteArray, o: Int) = le16(b, o) or (le16(b, o + 2) shl 16)
}
