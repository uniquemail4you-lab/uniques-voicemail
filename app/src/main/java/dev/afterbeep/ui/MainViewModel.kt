package dev.afterbeep.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.afterbeep.AfterbeepApp
import dev.afterbeep.ai.AiEngine
import dev.afterbeep.ai.GreetingTone
import dev.afterbeep.audio.AudioImporter
import dev.afterbeep.audio.GreetingManager
import dev.afterbeep.audio.Player
import dev.afterbeep.audio.Wav
import dev.afterbeep.data.AppSettings
import dev.afterbeep.data.GreetingPreset
import dev.afterbeep.data.Voicemail
import dev.afterbeep.engine.AutoStartWorker
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as AfterbeepApp
    val repo = app.repository
    val engine = app.engine
    val player = Player()
    val greeting = GreetingManager(app) { repo.greetingFile }

    val messages: StateFlow<List<Voicemail>> = repo.messages
    val settings: StateFlow<AppSettings> = repo.settings.state
    val engineStatus = engine.status
    val pairing = engine.pairing
    val busy = engine.busy
    val lastError = engine.lastError

    private val _greetingInfo = MutableStateFlow(GreetingInfo())
    val greetingInfo: StateFlow<GreetingInfo> = _greetingInfo.asStateFlow()

    private val _greetingLibrary = MutableStateFlow<List<GreetingPreset>>(emptyList())
    val greetingLibrary: StateFlow<List<GreetingPreset>> = _greetingLibrary.asStateFlow()

    private val _waves = MutableStateFlow<Map<String, FloatArray>>(emptyMap())
    val waves: StateFlow<Map<String, FloatArray>> = _waves.asStateFlow()

    private val _analyzingIds = MutableStateFlow<Set<String>>(emptySet())
    val analyzingIds: StateFlow<Set<String>> = _analyzingIds.asStateFlow()

    private val _aiScriptBusy = MutableStateFlow(false)
    val aiScriptBusy: StateFlow<Boolean> = _aiScriptBusy.asStateFlow()

    private val _geminiTestStatus = MutableStateFlow<String?>(null)
    val geminiTestStatus: StateFlow<String?> = _geminiTestStatus.asStateFlow()

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()

    init {
        viewModelScope.launch { while (isActive) { repo.refresh(); delay(3000) } }
        // A message counts as listened once ~90% of it has played (or it ran to the end).
        viewModelScope.launch {
            player.state.collect { s ->
                val id = s.key ?: return@collect
                if (id == "greeting" || id.startsWith("preset:") || s.durationMs <= 0) return@collect
                if (s.positionMs >= s.durationMs * 0.9 || s.durationMs - s.positionMs < 1500) {
                    if (repo.messages.value.any { it.id == id && it.unread }) {
                        repo.markRead(id)
                        app.getSystemService(android.app.NotificationManager::class.java).cancel(id.hashCode())
                    }
                }
            }
        }
        reloadGreeting()
        reloadGreetingLibrary()
        AutoStartWorker.schedule(app)
    }

    fun loadWave(vm: Voicemail) {
        if (_waves.value.containsKey(vm.id)) return
        viewModelScope.launch { _waves.value = _waves.value + (vm.id to repo.waveform(vm.file)) }
    }

    fun play(vm: Voicemail) = player.toggle(vm.id, vm.file)

    fun setUnread(vm: Voicemail, unread: Boolean) {
        if (unread) repo.markUnread(vm.id) else repo.markRead(vm.id)
        _toast.value = if (unread) "Marked as unread" else "Marked as listened"
    }

    fun archive(vm: Voicemail, archived: Boolean) {
        if (player.state.value.key == vm.id) player.release()
        repo.setArchived(vm.id, archived)
        _toast.value = if (archived) "Archived" else "Moved to inbox"
    }

    fun delete(vm: Voicemail) {
        if (player.state.value.key == vm.id) player.release()
        repo.delete(vm.id)
        _toast.value = "Deleted"
    }

    fun callBack(vm: Voicemail) {
        if (vm.number.isBlank()) return
        app.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${vm.number}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun shareReplySms(vm: Voicemail, text: String) {
        if (text.isBlank()) return
        val intent = if (vm.number.isNotBlank()) {
            Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${vm.number}")).putExtra("sms_body", text)
        } else {
            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(intent) }.onFailure { copyText("Suggested reply", text) }
    }

    fun copyText(label: String, text: String) {
        val cm = app.getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        _toast.value = "$label copied"
    }

    fun analyzeVoicemail(vm: Voicemail) {
        if (_analyzingIds.value.contains(vm.id)) return
        viewModelScope.launch {
            _analyzingIds.value = _analyzingIds.value + vm.id
            try {
                val insight = AiEngine.analyzeVoicemail(app, repo, vm, settings.value)
                _toast.value = if (insight.transcript.isNotBlank()) "Analyzed with ${insight.engine}" else insight.summary.take(48)
            } catch (_: Throwable) {
                _toast.value = "AI analysis failed"
            } finally {
                _analyzingIds.value = _analyzingIds.value - vm.id
            }
        }
    }

    fun testGeminiKey(key: String, model: String) {
        viewModelScope.launch {
            _geminiTestStatus.value = "Checking key…"
            val (ok, msg) = AiEngine.testGeminiKey(key, model)
            _geminiTestStatus.value = (if (ok) "✓ " else "✕ ") + msg
        }
    }

    fun clearGeminiTestStatus() { _geminiTestStatus.value = null }

    fun consumeToast() { _toast.value = null }

    // ---- settings
    fun updateSettings(block: (AppSettings) -> AppSettings) {
        repo.settings.update(block)
        engine.syncConfig()
    }

    // ---- greeting studio
    fun reloadGreeting() {
        viewModelScope.launch {
            val f = repo.greetingFile
            val s = settings.value
            _greetingInfo.value = if (f.exists()) {
                GreetingInfo(
                    exists = true,
                    durationMs = Wav.durationMs(f),
                    wave = repo.waveform(f, 64),
                    modified = f.lastModified(),
                    source = s.greetingSource,
                    label = s.greetingLabel,
                )
            } else GreetingInfo()
        }
    }

    fun reloadGreetingLibrary() {
        viewModelScope.launch { _greetingLibrary.value = repo.listGreetings() }
    }

    fun recordGreeting() {
        player.release()
        viewModelScope.launch {
            val ok = greeting.record(normalize = settings.value.autoNormalizeGreeting)
            if (ok) {
                updateSettings { it.copy(greetingSource = "Recorded", greetingLabel = "Voice recording", activeGreetingId = "") }
                _toast.value = "Greeting saved"
            } else {
                _toast.value = "Too short — try again"
            }
            invalidateGreetingWave()
            reloadGreeting()
        }
    }

    fun stopRecording() = greeting.stop()

    fun uploadGreeting(uri: Uri) {
        player.release()
        viewModelScope.launch {
            _greetingInfo.value = _greetingInfo.value.copy(importing = true)
            val res = AudioImporter.importAudio(
                ctx = app,
                uri = uri,
                target = repo.greetingFile,
                normalize = settings.value.autoNormalizeGreeting,
            )
            if (res.ok) {
                val label = res.displayName.substringBeforeLast('.')
                updateSettings { it.copy(greetingSource = "Uploaded", greetingLabel = label, activeGreetingId = "") }
                _toast.value = if (res.trimmed) "Imported (trimmed to 60 s): $label" else "Greeting uploaded: $label"
            } else {
                _toast.value = res.error ?: "Couldn't import audio"
            }
            invalidateGreetingWave()
            reloadGreeting()
        }
    }

    fun generateGreeting(text: String) {
        player.release()
        val s = settings.value
        updateSettings { it.copy(greetingText = text) }
        viewModelScope.launch {
            _greetingInfo.value = _greetingInfo.value.copy(generating = true)
            val ok = greeting.synthesize(text, s.ttsLanguage, s.ttsRate, s.ttsPitch)
            if (ok) {
                updateSettings { it.copy(greetingSource = "AI Voice", greetingLabel = "Generated voice", activeGreetingId = "") }
                _toast.value = "AI voice greeting created"
            } else {
                _toast.value = "Text-to-speech failed"
            }
            invalidateGreetingWave()
            reloadGreeting()
        }
    }

    fun writeAiScript(tone: GreetingTone, customNote: String, onResult: (String) -> Unit) {
        viewModelScope.launch {
            _aiScriptBusy.value = true
            try {
                val (script, source) = AiEngine.generateGreetingScript(settings.value.ownerName, tone, customNote, settings.value)
                onResult(script)
                updateSettings { it.copy(greetingText = script) }
                _toast.value = "Script ready ($source)"
            } finally {
                _aiScriptBusy.value = false
            }
        }
    }

    fun saveGreetingToLibrary(label: String) {
        viewModelScope.launch {
            val f = repo.greetingFile
            if (!f.exists()) return@launch
            val preset = repo.saveCurrentGreetingToLibrary(
                label = label,
                source = settings.value.greetingSource.ifBlank { "Saved" },
                durationMs = Wav.durationMs(f),
            )
            if (preset != null) {
                updateSettings { it.copy(activeGreetingId = preset.id, greetingLabel = preset.label) }
                _toast.value = "Saved “${preset.label}” to library"
                reloadGreetingLibrary()
            }
        }
    }

    fun activateGreeting(preset: GreetingPreset) {
        player.release()
        viewModelScope.launch {
            if (repo.activateGreeting(preset)) {
                updateSettings { it.copy(greetingSource = preset.source, greetingLabel = preset.label, activeGreetingId = preset.id) }
                _toast.value = "Now using “${preset.label}”"
                reloadGreeting()
            }
        }
    }

    fun deleteGreetingPreset(preset: GreetingPreset) {
        if (player.state.value.key == "preset:${preset.id}") player.release()
        viewModelScope.launch {
            repo.deleteGreeting(preset)
            if (settings.value.activeGreetingId == preset.id) {
                updateSettings { it.copy(activeGreetingId = "") }
            }
            _toast.value = "Removed “${preset.label}”"
            reloadGreetingLibrary()
        }
    }

    fun deleteActiveGreeting() {
        if (player.state.value.key == "greeting") player.release()
        repo.deleteActiveGreeting()
        updateSettings { it.copy(greetingSource = "", greetingLabel = "", activeGreetingId = "") }
        _toast.value = "Greeting removed"
        reloadGreeting()
    }

    fun shareActiveGreeting() {
        val f = repo.greetingFile
        if (!f.exists()) return
        runCatching {
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", f)
            val share = Intent(Intent.ACTION_SEND)
                .setType("audio/wav")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_SUBJECT, "Unique's Voicemail greeting")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            app.startActivity(Intent.createChooser(share, "Share greeting").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { _toast.value = "Couldn't share greeting" }
    }

    fun playPreset(preset: GreetingPreset) = player.toggle("preset:${preset.id}", preset.file)

    private fun invalidateGreetingWave() = repo.forgetWaveform(repo.greetingFile)

    fun playGreeting() = player.toggle("greeting", repo.greetingFile)

    fun previewDynamicIsland() {
        if (!DynamicIslandController.canDrawOverlay(app)) {
            _toast.value = "Enable Display over other apps first"
            return
        }
        DynamicIslandController.preview(app)
        _toast.value = "Showing Jarvis Glass Dynamic Island"
    }

    fun previewJarvisCallPrompt() {
        val s = settings.value
        if (s.jarvisAnnounceCaller) {
            dev.afterbeep.ai.JarvisAssistant.announceIncomingCall(app, "Priya Sharma", s)
        }
        if (DynamicIslandController.canDrawOverlay(app)) {
            DynamicIslandController.previewIncomingPrompt(app, "Priya Sharma")
            _toast.value = "J.A.R.V.I.S. asking: Receive or Voicemail?"
        } else {
            _toast.value = "Speaking demo — enable overlay to see buttons"
        }
    }

    fun refreshJarvisVoice() {
        viewModelScope.launch {
            val ok = dev.afterbeep.ai.JarvisAssistant.synthesizeJarvisVoiceFiles(app, repo, settings.value, force = true)
            _toast.value = if (ok) "J.A.R.V.I.S. voice updated" else "Couldn't generate J.A.R.V.I.S. voice"
        }
    }

    override fun onCleared() {
        dev.afterbeep.ai.JarvisAssistant.stopAll()
        player.release()
    }
}

data class GreetingInfo(
    val exists: Boolean = false,
    val durationMs: Long = 0,
    val wave: FloatArray = FloatArray(0),
    val modified: Long = 0,
    val generating: Boolean = false,
    val importing: Boolean = false,
    val source: String = "",
    val label: String = "",
)
