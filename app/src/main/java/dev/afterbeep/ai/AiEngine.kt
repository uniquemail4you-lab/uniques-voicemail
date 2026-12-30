package dev.afterbeep.ai

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import dev.afterbeep.audio.Wav
import dev.afterbeep.data.AppSettings
import dev.afterbeep.data.Voicemail
import dev.afterbeep.data.VoicemailRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import java.util.Locale

data class AiInsight(
    val transcript: String = "",
    val summary: String = "",
    val priority: String = "NORMAL", // URGENT, NORMAL, INFO, SPAM
    val category: String = "General", // Work, Personal, Delivery, Bank/OTP, Callback, Spam, Silence, General
    val actionItems: List<String> = emptyList(),
    val suggestedReply: String = "",
    val engine: String = "On-Device", // "Gemini AI" or "On-Device"
    val activeSpeechRatio: Float = 0f,
    val isLikelySilence: Boolean = false,
    val analyzedAt: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("transcript", transcript)
        .put("summary", summary)
        .put("priority", priority)
        .put("category", category)
        .put("actionItems", JSONArray(actionItems))
        .put("suggestedReply", suggestedReply)
        .put("engine", engine)
        .put("activeSpeechRatio", activeSpeechRatio.toDouble())
        .put("isLikelySilence", isLikelySilence)
        .put("analyzedAt", analyzedAt)

    companion object {
        fun fromJson(o: JSONObject): AiInsight {
            val items = buildList {
                val arr = o.optJSONArray("actionItems") ?: return@buildList
                for (i in 0 until arr.length()) add(arr.optString(i))
            }.filter { it.isNotBlank() }
            return AiInsight(
                transcript = o.optString("transcript"),
                summary = o.optString("summary"),
                priority = o.optString("priority", "NORMAL"),
                category = o.optString("category", "General"),
                actionItems = items,
                suggestedReply = o.optString("suggestedReply"),
                engine = o.optString("engine", "On-Device"),
                activeSpeechRatio = o.optDouble("activeSpeechRatio", 0.0).toFloat(),
                isLikelySilence = o.optBoolean("isLikelySilence", false),
                analyzedAt = o.optLong("analyzedAt", 0L),
            )
        }
    }
}

enum class GreetingTone(val label: String) {
    Professional("Professional"),
    Friendly("Friendly"),
    Hinglish("Hinglish"),
    Busy("In a Meeting"),
    Funny("Fun"),
    Vacation("Away / Travel"),
}

/**
 * Dual-mode AI engine for Unique's Voicemail:
 *  - Works out-of-the-box offline with Android 13+ on-device SpeechRecognizer + VAD + smart rule analyzer.
 *  - Automatically upgrades to Gemini API (audio transcription, Hindi/Hinglish/English understanding,
 *    summaries, urgency classification, smart replies, and custom greeting scripts) when the user adds a key.
 */
object AiEngine {

    /** Generates a polished voicemail greeting script via Gemini (if configured) or instant built-in templates. */
    suspend fun generateGreetingScript(
        ownerName: String,
        tone: GreetingTone,
        customNote: String,
        settings: AppSettings,
    ): Pair<String, String> = withContext(Dispatchers.IO) {
        val name = ownerName.trim().ifBlank { "Unique" }
        val note = customNote.trim()

        if (settings.geminiApiKey.isNotBlank()) {
            val prompt = buildString {
                append("Write ONE short, natural voicemail greeting script (max 2 sentences, under 32 words, plain spoken text only, no quotes or stage directions) for ")
                append(name)
                append(". Tone: ").append(tone.label).append(". ")
                if (tone == GreetingTone.Hinglish) append("Use natural casual Hinglish (Roman script, friendly Indian style). ")
                if (note.isNotBlank()) append("Include this context: ").append(note).append(". ")
                append("End by asking the caller to leave a message after the beep.")
            }
            val result = callGeminiText(settings.geminiApiKey.trim(), settings.geminiModel, prompt)
            if (!result.isNullOrBlank()) {
                return@withContext result.trim().trim('"', '“', '”') to "Gemini AI"
            }
        }

        val script = when (tone) {
            GreetingTone.Professional ->
                if (note.isNotBlank()) "Hello, you've reached $name. I'm currently unavailable — $note. Please leave your name and message after the beep, and I'll return your call promptly."
                else "Hello, you've reached $name. I'm unable to answer right now. Please leave your name, number, and a brief message after the beep, and I'll get back to you soon."
            GreetingTone.Friendly ->
                if (note.isNotBlank()) "Hey! It's $name. I can't grab the phone right now because $note. Drop me a message after the beep and I'll call you right back!"
                else "Hey there! You've reached $name. Sorry I missed your call — leave a quick message after the beep and I'll get back to you as soon as I can!"
            GreetingTone.Hinglish ->
                if (note.isNotBlank()) "Hey! Main $name bol raha hoon. Abhi thoda busy hoon — $note. Beep ke baad apna message chhod do, main jaldi call back karunga!"
                else "Hi! You've reached $name. Abhi call pick nahi kar pa raha hoon — beep ke baad apna message chhod dijiye, main free hote hi call back karunga!"
            GreetingTone.Busy ->
                if (note.isNotBlank()) "Hi, this is $name. I'm tied up right now — $note. Leave a message after the beep with anything urgent and I'll follow up shortly."
                else "Hi, you've reached $name. I'm in a meeting at the moment. Please leave a message after the beep, and if it's urgent let me know how soon to call back."
            GreetingTone.Funny ->
                if (note.isNotBlank()) "Good news, you reached $name's voicemail! Bad news, I can't pick up ($note). Talk after the beep — make it interesting!"
                else "Hi, you've reached $name. I'm either saving the world or my phone is on silent again. Leave a message after the beep and I'll prove I exist shortly!"
            GreetingTone.Vacation ->
                if (note.isNotBlank()) "Hi, this is $name! I'm currently away — $note. Leave a message after the beep and I'll reply once I'm back."
                else "Hi, you've reached $name. I'm away on a short break with limited phone access. Leave a message after the beep and I'll catch up with you when I'm back!"
        }
        script to "Smart Template"
    }

    /** Full voicemail analysis: VAD + Gemini audio understanding (if key set) OR Android 13+ on-device STT + smart NLP. */
    suspend fun analyzeVoicemail(
        ctx: Context,
        repo: VoicemailRepository,
        vm: Voicemail,
        settings: AppSettings,
    ): AiInsight = withContext(Dispatchers.IO) {
        val stats = Wav.analyze(vm.file)
        if (stats.isLikelySilence) {
            val insight = AiInsight(
                transcript = "",
                summary = "Mostly silence or background noise detected (possible pocket dial).",
                priority = "INFO",
                category = "Silence",
                actionItems = listOf("Listen briefly to confirm before deleting"),
                suggestedReply = "",
                engine = "On-Device Audio",
                activeSpeechRatio = stats.activeSpeechRatio,
                isLikelySilence = true,
            )
            repo.saveInsight(vm.id, insight)
            return@withContext insight
        }

        // 1) Gemini multimodal audio analysis if API key is configured
        if (settings.geminiApiKey.isNotBlank()) {
            val gemini = analyzeWithGeminiAudio(vm.file, settings.geminiApiKey.trim(), settings.geminiModel, stats)
            if (gemini != null) {
                repo.saveInsight(vm.id, gemini)
                return@withContext gemini
            }
        }

        // 2) On-device Android 13+ SpeechRecognizer transcription using EXTRA_AUDIO_SOURCE
        val transcript = transcribeOnDevice(ctx, vm.file, settings.ttsLanguage)
        val insight = analyzeTranscriptLocally(transcript, vm, stats)
        repo.saveInsight(vm.id, insight)
        insight
    }

    /** Quick real-time transcript for live iOS-style Call Screening (Gemini audio if configured, else on-device STT). */
    suspend fun transcribeFileQuick(
        ctx: Context,
        wavFile: File,
        settings: AppSettings,
    ): String = withContext(Dispatchers.IO) {
        if (settings.geminiApiKey.isNotBlank() && wavFile.length() in 4096..6_000_000L) {
            val b64 = runCatching { Base64.getEncoder().encodeToString(wavFile.readBytes()) }.getOrNull()
            if (b64 != null) {
                val body = JSONObject().put(
                    "contents", JSONArray().put(
                        JSONObject().put(
                            "parts", JSONArray()
                                .put(JSONObject().put("text", "Transcribe what the caller says verbatim in plain text (no labels, no quotes). If silence, return empty string."))
                                .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "audio/wav").put("data", b64)))
                        )
                    )
                ).put("generationConfig", JSONObject().put("temperature", 0.0))
                val text = postGemini(settings.geminiApiKey.trim(), settings.geminiModel, body)
                if (!text.isNullOrBlank()) return@withContext text.trim()
            }
        }
        transcribeOnDevice(ctx, wavFile, settings.ttsLanguage)
    }

    /** Verifies a Gemini API key with a tiny text request. */
    suspend fun testGeminiKey(apiKey: String, model: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isBlank()) return@withContext false to "Enter an API key first"
        val res = callGeminiText(key, model, "Reply with the single word OK.")
        if (res != null && res.isNotBlank()) true to "Gemini connected (${model})"
        else false to "Couldn't verify key — check key or internet connection"
    }

    private fun analyzeWithGeminiAudio(
        wavFile: File,
        apiKey: String,
        model: String,
        stats: Wav.AudioStats,
    ): AiInsight? = runCatching {
        if (wavFile.length() > 14_000_000L) return null // guard against huge inline payloads
        val b64 = Base64.getEncoder().encodeToString(wavFile.readBytes())
        val prompt = """
            Analyze this voicemail audio (it may be in English, Hindi, or Hinglish).
            Return ONLY a JSON object with these exact keys:
            {
              "transcript": "verbatim transcript in original language",
              "summary": "concise 1-sentence English summary",
              "priority": "URGENT" | "NORMAL" | "INFO" | "SPAM",
              "category": "Work" | "Personal" | "Delivery" | "Bank/OTP" | "Callback" | "Spam" | "General",
              "actionItems": ["short action item 1"],
              "suggestedReply": "short polite SMS/WhatsApp reply I can send back"
            }
        """.trimIndent()

        val body = JSONObject().put(
            "contents", JSONArray().put(
                JSONObject().put(
                    "parts", JSONArray()
                        .put(JSONObject().put("text", prompt))
                        .put(
                            JSONObject().put(
                                "inline_data", JSONObject()
                                    .put("mime_type", "audio/wav")
                                    .put("data", b64)
                            )
                        )
                )
            )
        ).put(
            "generationConfig", JSONObject()
                .put("responseMimeType", "application/json")
                .put("temperature", 0.2)
        )

        val text = postGemini(apiKey, model, body) ?: return null
        val json = extractJsonObject(text) ?: return null
        val parsed = AiInsight.fromJson(json)
        parsed.copy(
            engine = "Gemini AI",
            activeSpeechRatio = stats.activeSpeechRatio,
            isLikelySilence = false,
            analyzedAt = System.currentTimeMillis(),
        )
    }.getOrNull()

    private fun callGeminiText(apiKey: String, model: String, prompt: String): String? = runCatching {
        val body = JSONObject().put(
            "contents", JSONArray().put(
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))
            )
        ).put("generationConfig", JSONObject().put("temperature", 0.7))
        postGemini(apiKey, model, body)
    }.getOrNull()

    private fun postGemini(apiKey: String, model: String, body: JSONObject): String? {
        val safeModel = model.ifBlank { "gemini-2.5-flash" }
        val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$safeModel:generateContent?key=$apiKey"
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 45_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        return try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null
            val raw = conn.inputStream.bufferedReader().use { it.readText() }
            val root = JSONObject(raw)
            val parts = root.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
            parts?.optJSONObject(0)?.optString("text")?.takeIf { it.isNotBlank() }
        } finally {
            conn.disconnect()
        }
    }

    private fun extractJsonObject(raw: String): JSONObject? = runCatching {
        val trimmed = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        if (start >= 0 && end > start) JSONObject(trimmed.substring(start, end + 1)) else null
    }.getOrNull()

    /** Uses Android 13+ SpeechRecognizer.EXTRA_AUDIO_SOURCE to transcribe a WAV file directly on-device. */
    private suspend fun transcribeOnDevice(ctx: Context, wavFile: File, langPref: String): String {
        val result = CompletableDeferred<String>()
        val sampleRate = Wav.sampleRate(wavFile).coerceIn(8_000, 48_000)

        withContext(Dispatchers.Main) {
            if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
                result.complete("")
                return@withContext
            }
            val recognizer = runCatching {
                if (SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
                } else {
                    SpeechRecognizer.createSpeechRecognizer(ctx)
                }
            }.getOrNull()

            if (recognizer == null) {
                result.complete("")
                return@withContext
            }

            val pipe = runCatching { ParcelFileDescriptor.createPipe() }.getOrNull()
            if (pipe == null) {
                recognizer.destroy()
                result.complete("")
                return@withContext
            }
            val readEnd = pipe[0]
            val writeEnd = pipe[1]

            // Feed raw PCM bytes (skipping 44-byte WAV header) into the pipe on a background thread.
            Thread {
                runCatching {
                    ParcelFileDescriptor.AutoCloseOutputStream(writeEnd).use { out ->
                        RandomAccessFile(wavFile, "r").use { raf ->
                            raf.seek(44)
                            val buf = ByteArray(4096)
                            while (true) {
                                val n = raf.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                            }
                        }
                    }
                }
            }.start()

            val collected = StringBuilder()
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(error: Int) {
                    runCatching { readEnd.close() }
                    recognizer.destroy()
                    if (!result.isCompleted) result.complete(collected.toString().trim())
                }
                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    if (text.isNotBlank()) {
                        if (collected.isNotEmpty()) collected.append(' ')
                        collected.append(text.trim())
                    }
                    runCatching { readEnd.close() }
                    recognizer.destroy()
                    if (!result.isCompleted) result.complete(collected.toString().trim())
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    if (text.isNotBlank() && collected.isEmpty()) collected.append(text.trim())
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val localeTag = when (langPref) {
                "en-IN", "en-US", "hi-IN" -> langPref
                else -> Locale.getDefault().toLanguageTag()
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readEnd)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, sampleRate)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            runCatching { recognizer.startListening(intent) }.onFailure {
                runCatching { readEnd.close() }
                recognizer.destroy()
                if (!result.isCompleted) result.complete("")
            }
        }
        return withTimeoutOrNull(25_000) { result.await() }.orEmpty()
    }

    /** Smart on-device NLP classifier: urgency, category, extracted times/numbers, summary, and reply draft. */
    private fun analyzeTranscriptLocally(
        transcript: String,
        vm: Voicemail,
        stats: Wav.AudioStats,
    ): AiInsight {
        val pct = (stats.activeSpeechRatio * 100).toInt().coerceIn(0, 100)
        if (transcript.isBlank()) {
            return AiInsight(
                transcript = "",
                summary = "Clear speech detected ($pct% active). Add a Gemini API key in Settings for multilingual Hindi/Hinglish/English transcripts.",
                priority = "NORMAL",
                category = "General",
                actionItems = if (vm.number.isNotBlank()) listOf("Listen & consider calling back ${vm.displayName}") else emptyList(),
                suggestedReply = "Hey! Just saw I missed your call and got your voicemail — I'll listen and get back to you shortly.",
                engine = "On-Device Audio",
                activeSpeechRatio = stats.activeSpeechRatio,
                isLikelySilence = false,
            )
        }

        val lower = transcript.lowercase(Locale.getDefault())
        val urgentWords = listOf("urgent", "emergency", "asap", "immediately", "hospital", "jaldi", "zaroori", "important", "right now", "accident", "police")
        val spamWords = listOf("loan", "insurance", "credit card", "offer", "prize", "lottery", "congratulations", "pre-approved", "discount", "free gift", "investment")
        val deliveryWords = listOf("delivery", "parcel", "package", "order", "courier", "amazon", "flipkart", "swiggy", "zomato", "otp", "gate", "outside")
        val workWords = listOf("meeting", "office", "project", "deadline", "client", "interview", "manager", "email", "zoom", "teams", "report", "invoice")
        val bankWords = listOf("bank", "account", "upi", "transaction", "card", "emi", "payment", "otp", "kyc")
        val callbackWords = listOf("call me", "call back", "ring me", "reach out", "text me", "whatsapp", "baat karni", "wapas call")

        val isUrgent = urgentWords.any { it in lower }
        val isSpam = spamWords.count { it in lower } >= 1 && !isUrgent
        val category = when {
            isSpam -> "Spam"
            deliveryWords.any { it in lower } -> "Delivery"
            bankWords.any { it in lower } -> "Bank/OTP"
            workWords.any { it in lower } -> "Work"
            callbackWords.any { it in lower } -> "Callback"
            else -> "Personal"
        }
        val priority = when {
            isUrgent -> "URGENT"
            isSpam -> "SPAM"
            category == "Delivery" || category == "Work" || category == "Callback" -> "NORMAL"
            else -> "NORMAL"
        }

        val actions = mutableListOf<String>()
        val timeRegex = Regex("""\b(\d{1,2}(:\d{2})?\s?(am|pm|AM|PM))\b""")
        timeRegex.find(transcript)?.let { actions.add("Mentioned time: ${it.value}") }
        val phoneRegex = Regex("""\b(\+?\d[\d\s\-]{8,13}\d)\b""")
        phoneRegex.find(transcript)?.let { actions.add("Call number: ${it.value.trim()}") }
        if (callbackWords.any { it in lower } || isUrgent) actions.add("Call back ${vm.displayName}")
        if (category == "Delivery") actions.add("Check delivery / gate update")

        val words = transcript.split(Regex("\\s+")).filter { it.isNotBlank() }
        val summary = if (words.size <= 18) transcript else words.take(18).joinToString(" ") + "…"
        val reply = when {
            isSpam -> ""
            isUrgent -> "Hi, I just read your urgent voicemail. Calling you right back!"
            category == "Delivery" -> "Hi, I got your voicemail regarding the delivery. Could you please share an update?"
            category == "Work" -> "Hi, thanks for leaving a voicemail. I'll review and get back to you shortly."
            else -> "Hey! Got your voicemail — I'll call you back soon."
        }

        return AiInsight(
            transcript = transcript,
            summary = summary,
            priority = priority,
            category = category,
            actionItems = actions.distinct(),
            suggestedReply = reply,
            engine = "On-Device",
            activeSpeechRatio = stats.activeSpeechRatio,
            isLikelySilence = false,
        )
    }
}
