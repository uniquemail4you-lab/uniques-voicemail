package dev.afterbeep.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import dev.afterbeep.ai.AiInsight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.sqrt

data class GreetingPreset(
    val id: String,
    val label: String,
    val source: String, // "Recorded", "Uploaded", "AI Voice"
    val durationMs: Long,
    val createdAt: Long,
    val file: File,
)

data class Voicemail(
    val id: String,
    val number: String,
    val name: String?,
    val receivedAt: Long,
    val durationMs: Long,
    val file: File,
    val unread: Boolean,
    val archived: Boolean,
    val ai: AiInsight? = null,
) {
    val displayName: String get() = name ?: number.ifBlank { "Unknown caller" }
}

/**
 * Messages are written by the engine (shell uid) into the app's external files dir:
 *   inbox/<id>.wav + inbox/<id>.json (+ optional inbox/<id>.ai.json cached by AiEngine)
 * Saved greetings live in greetings/<id>.wav + greetings/<id>.json.
 * Read/archived state is app-owned (SharedPreferences).
 */
class VoicemailRepository(private val ctx: Context) {
    val dataDir: File = ctx.getExternalFilesDir(null)!!.also { it.mkdirs() }
    val inboxDir: File = File(dataDir, "inbox").also { it.mkdirs() }
    val greetingsDir: File = File(dataDir, "greetings").also { it.mkdirs() }
    val greetingFile: File get() = File(dataDir, "greeting.wav")
    val screeningFile: File get() = File(dataDir, "screening.wav")
    val screenLiveFile: File get() = File(dataDir, "screen_live.wav")
    val screenReplyFile: File get() = File(dataDir, "screen_reply.wav")
    val screenCmdFile: File get() = File(dataDir, "screen.cmd")
    val settings = SettingsStore(ctx)

    private val statePrefs = ctx.getSharedPreferences("vm_state", Context.MODE_PRIVATE)
    private val nameCache = HashMap<String, String?>()
    private val waveCache = HashMap<String, FloatArray>()

    private val _messages = MutableStateFlow<List<Voicemail>>(emptyList())
    val messages: StateFlow<List<Voicemail>> = _messages.asStateFlow()

    suspend fun refresh() = withContext(Dispatchers.IO) {
        val list = inboxDir.listFiles { f -> f.name.endsWith(".json") && !f.name.endsWith(".ai.json") && !f.name.endsWith(".tmp") }.orEmpty()
            .mapNotNull { runCatching { parse(it) }.getOrNull() }
            .filter { it.file.exists() }
            .sortedByDescending { it.receivedAt }
        _messages.value = list
    }

    private fun parse(f: File): Voicemail {
        val o = JSONObject(f.readText())
        val id = o.getString("id")
        val number = o.optString("number")
        return Voicemail(
            id = id,
            number = number,
            name = lookupName(number),
            receivedAt = o.optLong("receivedAt"),
            durationMs = o.optLong("durationMs"),
            file = File(inboxDir, o.optString("file", "$id.wav")),
            unread = !statePrefs.getBoolean("read:$id", false),
            archived = statePrefs.getBoolean("archived:$id", false),
            ai = loadInsight(id),
        )
    }

    fun loadInsight(id: String): AiInsight? = runCatching {
        val f = File(inboxDir, "$id.ai.json")
        if (!f.exists()) null else AiInsight.fromJson(JSONObject(f.readText()))
    }.getOrNull()

    fun saveInsight(id: String, insight: AiInsight) {
        runCatching {
            val f = File(inboxDir, "$id.ai.json")
            val tmp = File(inboxDir, "$id.ai.json.tmp")
            tmp.writeText(insight.toJson().toString(2))
            if (!tmp.renameTo(f)) { tmp.copyTo(f, overwrite = true); tmp.delete() }
        }
        patch(id) { it.copy(ai = insight) }
    }

    // ---- saved greeting library
    suspend fun listGreetings(): List<GreetingPreset> = withContext(Dispatchers.IO) {
        greetingsDir.listFiles { f -> f.name.endsWith(".json") && !f.name.endsWith(".tmp") }.orEmpty()
            .mapNotNull { jf ->
                runCatching {
                    val o = JSONObject(jf.readText())
                    val id = o.getString("id")
                    val wav = File(greetingsDir, "$id.wav")
                    if (!wav.exists()) return@runCatching null
                    GreetingPreset(
                        id = id,
                        label = o.optString("label", "Greeting"),
                        source = o.optString("source", "Saved"),
                        durationMs = o.optLong("durationMs", 0L),
                        createdAt = o.optLong("createdAt", wav.lastModified()),
                        file = wav,
                    )
                }.getOrNull()
            }
            .sortedByDescending { it.createdAt }
    }

    suspend fun saveCurrentGreetingToLibrary(label: String, source: String, durationMs: Long): GreetingPreset? = withContext(Dispatchers.IO) {
        if (!greetingFile.exists()) return@withContext null
        val id = "g_${System.currentTimeMillis()}"
        val destWav = File(greetingsDir, "$id.wav")
        val destJson = File(greetingsDir, "$id.json")
        greetingFile.copyTo(destWav, overwrite = true)
        val cleanLabel = label.trim().ifBlank { "$source greeting" }
        val meta = JSONObject()
            .put("id", id)
            .put("label", cleanLabel)
            .put("source", source)
            .put("durationMs", durationMs)
            .put("createdAt", System.currentTimeMillis())
        destJson.writeText(meta.toString(2))
        GreetingPreset(id, cleanLabel, source, durationMs, System.currentTimeMillis(), destWav)
    }

    suspend fun activateGreeting(preset: GreetingPreset): Boolean = withContext(Dispatchers.IO) {
        if (!preset.file.exists()) return@withContext false
        val tmp = File(dataDir, "greeting.switch.tmp")
        preset.file.copyTo(tmp, overwrite = true)
        val ok = tmp.renameTo(greetingFile) || runCatching { tmp.copyTo(greetingFile, overwrite = true); tmp.delete(); true }.getOrDefault(false)
        if (ok) forgetWaveform(greetingFile)
        ok
    }

    suspend fun deleteGreeting(preset: GreetingPreset) = withContext(Dispatchers.IO) {
        preset.file.delete()
        File(greetingsDir, "${preset.id}.json").delete()
    }

    fun deleteActiveGreeting() {
        greetingFile.delete()
        forgetWaveform(greetingFile)
    }

    fun markRead(id: String) { statePrefs.edit().putBoolean("read:$id", true).apply(); patch(id) { it.copy(unread = false) } }
    fun markUnread(id: String) { statePrefs.edit().putBoolean("read:$id", false).apply(); patch(id) { it.copy(unread = true) } }
    fun setArchived(id: String, archived: Boolean) {
        statePrefs.edit().putBoolean("archived:$id", archived).apply(); patch(id) { it.copy(archived = archived) }
    }

    fun delete(id: String) {
        File(inboxDir, "$id.wav").delete()
        File(inboxDir, "$id.json").delete()
        File(inboxDir, "$id.ai.json").delete()
        statePrefs.edit().remove("read:$id").remove("archived:$id").apply()
        _messages.value = _messages.value.filterNot { it.id == id }
    }

    private fun patch(id: String, f: (Voicemail) -> Voicemail) {
        _messages.value = _messages.value.map { if (it.id == id) f(it) else it }
    }

    fun lookupName(number: String): String? {
        if (number.isBlank()) return null
        nameCache[number]?.let { return it }
        if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        val name = runCatching {
            ctx.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
        nameCache[number] = name
        return name
    }

    /** Numbers of starred contacts, for the "favourites ring through" rule. */
    fun starredNumbers(): List<String> {
        if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return emptyList()
        return runCatching {
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                "${ContactsContract.CommonDataKinds.Phone.STARRED}=1", null, null
            )?.use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }.orEmpty()
        }.getOrDefault(emptyList())
    }

    /** All saved contact phone numbers, for "screen unknown callers only". */
    fun allContactNumbers(): List<String> {
        if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return emptyList()
        return runCatching {
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                null, null, null
            )?.use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }.orEmpty().distinct()
        }.getOrDefault(emptyList())
    }

    /** Sends an instant live command ("pickup", "voicemail", "decline", "reply") to the running Engine. */
    fun sendScreenCommand(cmd: String) {
        runCatching {
            val tmp = File(dataDir, "screen.cmd.tmp")
            tmp.writeText(cmd)
            if (!tmp.renameTo(screenCmdFile)) { tmp.copyTo(screenCmdFile, overwrite = true); tmp.delete() }
        }
    }

    fun forgetWaveform(file: File) { waveCache.remove(file.path) }

    /** ~[bars] normalized RMS buckets for drawing a waveform. */
    suspend fun waveform(file: File, bars: Int = 56): FloatArray = withContext(Dispatchers.IO) {
        waveCache[file.path]?.let { return@withContext it }
        val out = FloatArray(bars)
        runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val dataLen = (raf.length() - 44).coerceAtLeast(0)
                val samples = (dataLen / 2).toInt()
                if (samples == 0) return@use
                val bytes = ByteArray(dataLen.toInt())
                raf.seek(44); raf.readFully(bytes)
                val per = (samples / bars).coerceAtLeast(1)
                var max = 1e-6f
                for (b in 0 until bars) {
                    var sum = 0.0
                    val start = b * per
                    val end = minOf(samples, start + per)
                    for (i in start until end) {
                        val s = ((bytes[2 * i].toInt() and 0xff) or (bytes[2 * i + 1].toInt() shl 8)).toShort() / 32768.0
                        sum += s * s
                    }
                    out[b] = sqrt(sum / (end - start).coerceAtLeast(1)).toFloat()
                    if (out[b] > max) max = out[b]
                }
                for (b in 0 until bars) out[b] = (out[b] / max).coerceIn(0.06f, 1f)
            }
        }
        waveCache[file.path] = out
        out
    }
}
