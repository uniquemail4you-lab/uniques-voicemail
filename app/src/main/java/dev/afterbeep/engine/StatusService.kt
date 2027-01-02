package dev.afterbeep.engine

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.afterbeep.AfterbeepApp
import dev.afterbeep.R
import dev.afterbeep.ai.JarvisAssistant
import dev.afterbeep.ui.DynamicIslandController
import dev.afterbeep.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Silent foreground service monitoring the shell-uid engine.
 *
 * - Permanently removes the old "VM on" / "VM off" text status-bar chip.
 * - Nothing stays permanently on screen while idle.
 * - On incoming ringing calls:
 *     - Drives the centered frosted-glass Jarvis Dynamic Island with Receive / Voicemail / Decline buttons
 *     - Adds the same 1-tap actions to the incoming notification
 *     - Optionally speaks the caller name via J.A.R.V.I.S. TTS and asks "Receive or Voicemail?"
 *     - Optionally listens briefly for a hands-free voice command ("Receive" / "Voicemail" / "Decline")
 * - Ensures J.A.R.V.I.S. intro/outro WAV files exist when "J.A.R.V.I.S. talks on voicemail" is enabled.
 */
class StatusService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var lastAnnouncedKey = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val app = AfterbeepApp.instance
        startForeground(ID, build(View.from(app)), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        if (!app.engine.status.value.running && app.repository.settings.state.value.paired) app.engine.startWhenReady()

        // Ensure J.A.R.V.I.S. voicemail intro & outro audio are ready in the background
        scope.launch {
            val s = app.repository.settings.state.value
            if (s.jarvisTalksOnVoicemail) {
                runCatching { JarvisAssistant.synthesizeJarvisVoiceFiles(this@StatusService, app.repository, s) }
            }
        }

        scope.launch {
            combine(app.engine.status, app.engine.usbDebug, app.engine.busy, app.repository.settings.state) { st, _, _, settings ->
                val caller = if (st.number.isNotBlank()) app.repository.lookupName(st.number) ?: st.number else ""
                Triple(View.from(app, caller), st, settings to caller)
            }.distinctUntilChanged().collect { (v, st, info) ->
                val (settings, caller) = info
                runCatching { NotificationManagerCompat.from(this@StatusService).notify(ID, build(v)) }
                DynamicIslandController.update(
                    ctx = this@StatusService,
                    enabled = settings.dynamicIslandEnabled,
                    state = st.state,
                    callerLabel = caller,
                    stateSince = st.stateSince,
                )

                if (st.state == "ringing" && settings.enabled) {
                    val key = "${st.number}:${st.stateSince}"
                    if (key != lastAnnouncedKey) {
                        lastAnnouncedKey = key
                        if (settings.jarvisAnnounceCaller) {
                            JarvisAssistant.announceIncomingCall(this@StatusService, caller, settings) {
                                if (settings.jarvisVoiceCommands && app.engine.status.value.state == "ringing") {
                                    JarvisAssistant.listenForVoiceDecision(
                                        ctx = this@StatusService,
                                        settings = settings,
                                        onListeningChanged = { DynamicIslandController.setVoiceListening(it) },
                                        onCommand = { cmd ->
                                            app.repository.sendCallCommand(cmd)
                                            DynamicIslandController.setVoiceListening(false)
                                        },
                                    )
                                }
                            }
                        } else if (settings.jarvisVoiceCommands) {
                            JarvisAssistant.listenForVoiceDecision(
                                ctx = this@StatusService,
                                settings = settings,
                                onListeningChanged = { DynamicIslandController.setVoiceListening(it) },
                                onCommand = { cmd ->
                                    app.repository.sendCallCommand(cmd)
                                    DynamicIslandController.setVoiceListening(false)
                                },
                            )
                        }
                    }
                } else {
                    if (lastAnnouncedKey.isNotEmpty()) {
                        lastAnnouncedKey = ""
                        JarvisAssistant.stopAll()
                        DynamicIslandController.setVoiceListening(false)
                    }
                }

                VoicemailTile.refresh(this@StatusService)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CALL_CMD) {
            val cmd = intent.getStringExtra(EXTRA_CMD)
            if (!cmd.isNullOrBlank()) {
                JarvisAssistant.stopAll()
                AfterbeepApp.instance.repository.sendCallCommand(cmd)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        JarvisAssistant.stopAll()
        DynamicIslandController.hideAll()
        scope.cancel()
        super.onDestroy()
    }

    /** Everything the notification shows; zero "VM on" text anywhere. */
    private data class View(
        val on: Boolean,
        val activeCall: Boolean,
        val ringing: Boolean,
        val title: String,
        val text: String,
        val canStart: Boolean,
    ) {
        companion object {
            fun from(app: AfterbeepApp, caller: String = ""): View {
                val st = app.engine.status.value
                val s = app.repository.settings.state.value
                val busy = app.engine.busy.value
                val who = caller.ifBlank { "Incoming call" }
                return when {
                    busy != null -> View(false, false, false, "J.A.R.V.I.S. initializing…", busy, false)
                    st.running && !s.enabled -> View(false, false, false, "J.A.R.V.I.S. paused", "Voicemail is off — calls ring normally", false)
                    st.running -> when (st.state) {
                        "ringing" -> View(true, true, true, who, "Receive or send to J.A.R.V.I.S. voicemail?", false)
                        "answered" -> View(true, true, false, who, "Live call active", false)
                        "answering" -> View(true, true, false, who, "Answering call…", false)
                        "greeting" -> View(true, true, false, who, if (s.jarvisTalksOnVoicemail) "J.A.R.V.I.S. speaking to caller…" else "Playing greeting…", false)
                        "recording" -> View(true, true, false, who, "Recording message…", false)
                        else -> View(
                            true, false, false,
                            "J.A.R.V.I.S. online",
                            "Ready · announces callers & answers after ${s.ringSeconds} s" +
                                if (!app.engine.usbDebugOn) " · ⚠ USB debugging off" else "",
                            false,
                        )
                    }
                    else -> View(
                        false, false, false,
                        "J.A.R.V.I.S. offline",
                        app.engine.diagnose()?.let { "Calls ring normally. $it" } ?: "Calls ring normally. Tap to start.",
                        true,
                    )
                }
            }
        }
    }

    private fun cmdAction(reqCode: Int, cmd: String, label: String): NotificationCompat.Action {
        val intent = Intent(this, StatusService::class.java).apply {
            action = ACTION_CALL_CMD
            putExtra(EXTRA_CMD, cmd)
        }
        val pi = PendingIntent.getService(
            this, reqCode, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Action.Builder(R.drawable.ic_stat_beep, label, pi).build()
    }

    private fun build(v: View): Notification {
        val open = PendingIntent.getActivity(
            this, 20, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, AfterbeepApp.CH_STATUS)
            .setSmallIcon(R.drawable.ic_stat_beep)
            .setColor(if (v.on) 0xFF00E5FF.toInt() else 0xFFFF4567.toInt())
            .setContentTitle(v.title)
            .setContentText(v.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(v.text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(if (v.ringing) NotificationCompat.CATEGORY_CALL else NotificationCompat.CATEGORY_STATUS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setPriority(if (v.activeCall) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_LOW)
            .setRequestPromotedOngoing(v.activeCall)
            .setContentIntent(open)
            .apply {
                if (v.ringing) {
                    addAction(cmdAction(31, "answer", "Receive"))
                    addAction(cmdAction(32, "voicemail", "Voicemail"))
                    addAction(cmdAction(33, "decline", "Decline"))
                } else if (v.canStart) addAction(
                    R.drawable.ic_stat_beep, "Start",
                    PendingIntent.getActivity(
                        this@StatusService, 21,
                        Intent(this@StatusService, MainActivity::class.java).putExtra(MainActivity.EXTRA_START, true)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
            }
            .build()
    }

    companion object {
        const val ID = 30
        const val ACTION_CALL_CMD = "dev.afterbeep.CALL_CMD"
        const val EXTRA_CMD = "cmd"

        fun start(ctx: Context) {
            if (!AfterbeepApp.instance.repository.settings.state.value.statusNotification) return
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, StatusService::class.java)) }
        }

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, StatusService::class.java)) }
    }
}
