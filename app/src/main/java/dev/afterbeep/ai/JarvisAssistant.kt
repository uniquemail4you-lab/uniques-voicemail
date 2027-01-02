package dev.afterbeep.ai

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import dev.afterbeep.audio.GreetingManager
import dev.afterbeep.data.AppSettings
import dev.afterbeep.data.VoicemailRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * J.A.R.V.I.S. Call Assistant:
 *  - Announces incoming caller name via TTS and asks "Receive or Voicemail?"
 *  - Optional hands-free voice command listener ("Receive / Answer / Uthao", "Voicemail / Jarvis", "Decline / Cut")
 *  - Synthesizes J.A.R.V.I.S. spoken intro & polite goodbye WAVs played into the call when voicemail takes over.
 */
object JarvisAssistant {
    @Volatile private var activeTts: TextToSpeech? = null
    @Volatile private var activeRecognizer: SpeechRecognizer? = null

    fun announcementText(caller: String, settings: AppSettings): String {
        val who = caller.ifBlank {
            when (settings.jarvisLanguage) {
                "hi" -> "अज्ञात नंबर"
                "en" -> "an unknown caller"
                else -> "unknown number"
            }
        }
        return when (settings.jarvisLanguage) {
            "hi" -> "$who का कॉल आ रहा है। रिसीव करना है या वॉइसमेल पर भेजना है?"
            "en" -> "Incoming call from $who. Would you like to receive, or send to voicemail?"
            else -> "$who ka call aa raha hai. Receive karna hai ya voicemail par bhejna hai?"
        }
    }

    fun jarvisIntroScript(settings: AppSettings): String {
        val name = settings.ownerName.trim().ifBlank { "Unique" }
        return when (settings.jarvisLanguage) {
            "hi" -> "नमस्ते, मैं $name का जार्विस असिस्टेंट हूँ। $name अभी कॉल नहीं उठा सकते। कृपया बीप के बाद अपना संदेश छोड़ दें, मैं उन तक पहुँचा दूँगा।"
            "en" -> "Hello, this is $name's Jarvis assistant. $name can't take your call right now. Please leave your message after the beep and I'll pass it along right away."
            else -> "Hello! Main $name ka Jarvis assistant hoon. $name abhi call pick nahi kar pa rahe hain. Beep ke baad apna message chhod dijiye, main unhe pahuncha dunga."
        }
    }

    fun jarvisOutroScript(settings: AppSettings): String {
        val name = settings.ownerName.trim().ifBlank { "Unique" }
        return when (settings.jarvisLanguage) {
            "hi" -> "धन्यवाद। मैंने आपका संदेश $name के लिए सेव कर लिया है। नमस्ते।"
            "en" -> "Got it, thank you! I've saved your message for $name. Have a great day!"
            else -> "Thank you! Maine aapka message $name ke liye save kar liya hai. Have a great day!"
        }
    }

    private fun localeFor(settings: AppSettings): Locale = when (settings.jarvisLanguage) {
        "hi" -> Locale.forLanguageTag("hi-IN")
        "en" -> Locale.forLanguageTag("en-IN")
        else -> Locale.forLanguageTag("en-IN")
    }

    private fun ttsTagFor(settings: AppSettings): String = when (settings.jarvisLanguage) {
        "hi" -> "hi-IN"
        else -> "en-IN"
    }

    /** Speaks the incoming caller announcement & asks Receive or Voicemail. Calls [onDone] on main thread. */
    fun announceIncomingCall(
        ctx: Context,
        caller: String,
        settings: AppSettings,
        onDone: () -> Unit = {},
    ) {
        stopAll()
        val text = announcementText(caller, settings)
        val appCtx = ctx.applicationContext
        var ttsRef: TextToSpeech? = null
        ttsRef = TextToSpeech(appCtx) { status ->
            val tts = ttsRef ?: return@TextToSpeech
            if (status != TextToSpeech.SUCCESS) {
                tts.shutdown()
                onDone()
                return@TextToSpeech
            }
            activeTts = tts
            runCatching {
                val res = tts.setLanguage(localeFor(settings))
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts.language = Locale.getDefault()
                }
                tts.setSpeechRate(settings.ttsRate.coerceIn(0.8f, 1.2f))
                tts.setPitch(settings.ttsPitch.coerceIn(0.8f, 1.2f))
                tts.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) {
                        runCatching { tts.shutdown() }
                        if (activeTts === tts) activeTts = null
                        onDone()
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) {
                        runCatching { tts.shutdown() }
                        if (activeTts === tts) activeTts = null
                        onDone()
                    }
                })
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), "jarvis_announce")
            }.onFailure {
                runCatching { tts.shutdown() }
                if (activeTts === tts) activeTts = null
                onDone()
            }
        }
    }

    /** Short hands-free voice command listener: "answer", "voicemail", or "decline". */
    fun listenForVoiceDecision(
        ctx: Context,
        settings: AppSettings,
        onListeningChanged: (Boolean) -> Unit = {},
        onCommand: (String) -> Unit,
    ) {
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) return
        stopRecognizer()

        runCatching {
            val sr = SpeechRecognizer.createSpeechRecognizer(ctx.applicationContext)
            activeRecognizer = sr
            onListeningChanged(true)
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(error: Int) {
                    onListeningChanged(false)
                    stopRecognizer()
                }
                override fun onResults(results: Bundle?) {
                    onListeningChanged(false)
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    val cmd = parseVoiceCommand(matches)
                    stopRecognizer()
                    if (cmd != null) onCommand(cmd)
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    val cmd = parseVoiceCommand(matches)
                    if (cmd != null) {
                        onListeningChanged(false)
                        stopRecognizer()
                        onCommand(cmd)
                    }
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, ttsTagFor(settings))
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 4)
            }
            sr.startListening(intent)
        }.onFailure {
            onListeningChanged(false)
            stopRecognizer()
        }
    }

    private fun parseVoiceCommand(phrases: List<String>): String? {
        val joined = phrases.joinToString(" ").lowercase(Locale.getDefault())
        if (joined.isBlank()) return null
        return when {
            listOf("voicemail", "voice mail", "message", "jarvis", "baat", "bhej").any { it in joined } -> "voicemail"
            listOf("receive", "recieve", "answer", "pick", "uthao", "utha", "haan", "yes", "hello").any { it in joined } -> "answer"
            listOf("decline", "reject", "cut", "hang up", "kaat", "band", "cancel", "no", "nahi").any { it in joined } -> "decline"
            else -> null
        }
    }

    /** Generates jarvis_intro.wav and jarvis_outro.wav so Engine can speak directly into voicemail calls. */
    suspend fun synthesizeJarvisVoiceFiles(
        ctx: Context,
        repo: VoicemailRepository,
        settings: AppSettings,
        force: Boolean = false,
    ): Boolean = withContext(Dispatchers.IO) {
        val tag = ttsTagFor(settings)
        var okIntro = repo.jarvisIntroFile.exists()
        var okOutro = repo.jarvisOutroFile.exists()
        if (force || !okIntro) {
            okIntro = GreetingManager(ctx) { repo.jarvisIntroFile }
                .synthesize(jarvisIntroScript(settings), tag, settings.ttsRate, settings.ttsPitch)
        }
        if (force || !okOutro) {
            okOutro = GreetingManager(ctx) { repo.jarvisOutroFile }
                .synthesize(jarvisOutroScript(settings), tag, settings.ttsRate, settings.ttsPitch)
        }
        okIntro && okOutro
    }

    fun stopRecognizer() {
        val sr = activeRecognizer
        activeRecognizer = null
        if (sr != null) runCatching { sr.stopListening(); sr.cancel(); sr.destroy() }
    }

    fun stopAll() {
        stopRecognizer()
        val tts = activeTts
        activeTts = null
        if (tts != null) runCatching { tts.stop(); tts.shutdown() }
    }
}
