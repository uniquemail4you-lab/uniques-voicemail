package dev.afterbeep.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppSettings(
    val enabled: Boolean = true,
    val ringSeconds: Int = 15,
    val maxSeconds: Int = 120,
    val silenceLocal: Boolean = true,
    val starredRingThrough: Boolean = false,
    val autoStart: Boolean = true,
    val paired: Boolean = false,
    val onboarded: Boolean = false,
    /** True after a successful start until the user taps Stop — lets us notice the engine dying. */
    val engineWanted: Boolean = false,
    val statusNotification: Boolean = true,
    /** Engine rejects every "Allow debugging?" prompt; new computers only via Wireless-debugging pairing code. */
    val lockDebugging: Boolean = true,
    val greetingText: String = DEFAULT_GREETING,
    val ownerName: String = "Unique",
    val greetingSource: String = "",
    val greetingLabel: String = "",
    val activeGreetingId: String = "",
    val ttsLanguage: String = "auto",
    val ttsRate: Float = 0.95f,
    val ttsPitch: Float = 1.0f,
    val autoNormalizeGreeting: Boolean = true,
    val aiAutoAnalyze: Boolean = true,
    val geminiApiKey: String = "",
    val geminiModel: String = "gemini-2.5-flash",
    val dynamicIslandEnabled: Boolean = true,
    /** Transparent zero-text Jarvis glass Arc Reactor orb shown while on standby (replaces "VM on" text). */
    val jarvisGlassChipEnabled: Boolean = true,
    /** "screen" = iOS-style Live Call Screening, "voicemail" = classic auto-voicemail. */
    val callMode: String = "screen",
    /** When true in screen mode, saved contacts ring normally and only unknown numbers are screened. */
    val screenUnknownOnly: Boolean = false,
    val screenPromptText: String = DEFAULT_SCREEN_PROMPT,
    val screenListenSeconds: Int = 18,
    val screenAutoVoicemail: Boolean = true,
) {
    companion object {
        const val DEFAULT_GREETING =
            "Hi, you've reached Unique. I can't take your call right now, so please leave a message after the beep and I'll get back to you soon."
        const val DEFAULT_SCREEN_PROMPT =
            "Hello, this is Unique's J.A.R.V.I.S. assistant. Please state your name and the reason for your call, and I'll check if Unique is available."
    }
}

class SettingsStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("unique_voicemail", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppSettings> = _state.asStateFlow()

    private fun load() = AppSettings(
        enabled = prefs.getBoolean("enabled", true),
        ringSeconds = prefs.getInt("ringSeconds", 15),
        maxSeconds = prefs.getInt("maxSeconds", 120),
        silenceLocal = prefs.getBoolean("silenceLocal", true),
        starredRingThrough = prefs.getBoolean("starredRingThrough", false),
        autoStart = prefs.getBoolean("autoStart", true),
        paired = prefs.getBoolean("paired", false),
        onboarded = prefs.getBoolean("onboarded", false),
        engineWanted = prefs.getBoolean("engineWanted", false),
        statusNotification = prefs.getBoolean("statusNotification", true),
        lockDebugging = prefs.getBoolean("lockDebugging", true),
        greetingText = prefs.getString("greetingText", AppSettings.DEFAULT_GREETING) ?: AppSettings.DEFAULT_GREETING,
        ownerName = prefs.getString("ownerName", "Unique") ?: "Unique",
        greetingSource = prefs.getString("greetingSource", "") ?: "",
        greetingLabel = prefs.getString("greetingLabel", "") ?: "",
        activeGreetingId = prefs.getString("activeGreetingId", "") ?: "",
        ttsLanguage = prefs.getString("ttsLanguage", "auto") ?: "auto",
        ttsRate = prefs.getFloat("ttsRate", 0.95f),
        ttsPitch = prefs.getFloat("ttsPitch", 1.0f),
        autoNormalizeGreeting = prefs.getBoolean("autoNormalizeGreeting", true),
        aiAutoAnalyze = prefs.getBoolean("aiAutoAnalyze", true),
        geminiApiKey = prefs.getString("geminiApiKey", "") ?: "",
        geminiModel = prefs.getString("geminiModel", "gemini-2.5-flash") ?: "gemini-2.5-flash",
        dynamicIslandEnabled = prefs.getBoolean("dynamicIslandEnabled", true),
        jarvisGlassChipEnabled = prefs.getBoolean("jarvisGlassChipEnabled", true),
        callMode = prefs.getString("callMode", "screen") ?: "screen",
        screenUnknownOnly = prefs.getBoolean("screenUnknownOnly", false),
        screenPromptText = prefs.getString("screenPromptText", AppSettings.DEFAULT_SCREEN_PROMPT) ?: AppSettings.DEFAULT_SCREEN_PROMPT,
        screenListenSeconds = prefs.getInt("screenListenSeconds", 18),
        screenAutoVoicemail = prefs.getBoolean("screenAutoVoicemail", true),
    )

    fun update(block: (AppSettings) -> AppSettings) {
        val s = block(_state.value)
        prefs.edit()
            .putBoolean("enabled", s.enabled)
            .putInt("ringSeconds", s.ringSeconds)
            .putInt("maxSeconds", s.maxSeconds)
            .putBoolean("silenceLocal", s.silenceLocal)
            .putBoolean("starredRingThrough", s.starredRingThrough)
            .putBoolean("autoStart", s.autoStart)
            .putBoolean("paired", s.paired)
            .putBoolean("onboarded", s.onboarded)
            .putBoolean("engineWanted", s.engineWanted)
            .putBoolean("statusNotification", s.statusNotification)
            .putBoolean("lockDebugging", s.lockDebugging)
            .putString("greetingText", s.greetingText)
            .putString("ownerName", s.ownerName)
            .putString("greetingSource", s.greetingSource)
            .putString("greetingLabel", s.greetingLabel)
            .putString("activeGreetingId", s.activeGreetingId)
            .putString("ttsLanguage", s.ttsLanguage)
            .putFloat("ttsRate", s.ttsRate)
            .putFloat("ttsPitch", s.ttsPitch)
            .putBoolean("autoNormalizeGreeting", s.autoNormalizeGreeting)
            .putBoolean("aiAutoAnalyze", s.aiAutoAnalyze)
            .putString("geminiApiKey", s.geminiApiKey)
            .putString("geminiModel", s.geminiModel)
            .putBoolean("dynamicIslandEnabled", s.dynamicIslandEnabled)
            .putBoolean("jarvisGlassChipEnabled", s.jarvisGlassChipEnabled)
            .putString("callMode", s.callMode)
            .putBoolean("screenUnknownOnly", s.screenUnknownOnly)
            .putString("screenPromptText", s.screenPromptText)
            .putInt("screenListenSeconds", s.screenListenSeconds)
            .putBoolean("screenAutoVoicemail", s.screenAutoVoicemail)
            .apply()
        _state.value = s
    }
}
