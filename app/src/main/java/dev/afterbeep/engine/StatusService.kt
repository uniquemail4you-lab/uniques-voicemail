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
import dev.afterbeep.ai.AiEngine
import dev.afterbeep.ui.DynamicIslandController
import dev.afterbeep.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Silent foreground service monitoring the shell-uid engine.
 *
 * - Permanently removes the old "VM on" / "VM off" text status-bar chip.
 * - While idle, shows a sleek frosted-glass zero-text Jarvis Arc Reactor orb (when overlay allowed).
 * - During calls (ringing, screening, greeting, recording), drives the centered frosted-glass
 *   Jarvis Dynamic Island pill + real-time caller transcription for iOS-style Call Screening.
 */
class StatusService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var liveTranscriptJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val app = AfterbeepApp.instance
        startForeground(ID, build(View.from(app)), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        if (!app.engine.status.value.running && app.repository.settings.state.value.paired) app.engine.startWhenReady()

        scope.launch {
            combine(app.engine.status, app.engine.usbDebug, app.engine.busy, app.repository.settings.state) { st, _, _, settings ->
                val caller = if (st.number.isNotBlank()) app.repository.lookupName(st.number) ?: st.number else ""
                Triple(View.from(app, caller), st, Triple(settings.dynamicIslandEnabled, settings.jarvisGlassChipEnabled, caller))
            }.distinctUntilChanged().collect { (v, st, info) ->
                val (islandEnabled, glassOrbEnabled, caller) = info
                runCatching { NotificationManagerCompat.from(this@StatusService).notify(ID, build(v)) }
                DynamicIslandController.update(
                    ctx = this@StatusService,
                    enabled = islandEnabled,
                    state = st.state,
                    callerLabel = caller,
                    stateSince = st.stateSince,
                    standbyOrbEnabled = glassOrbEnabled,
                    engineOnline = st.running && app.repository.settings.state.value.enabled,
                )
                if (st.state == "screening") startLiveTranscription(app) else stopLiveTranscription()
                VoicemailTile.refresh(this@StatusService)
            }
        }
    }

    private fun startLiveTranscription(app: AfterbeepApp) {
        if (liveTranscriptJob?.isActive == true) return
        liveTranscriptJob = scope.launch(Dispatchers.IO) {
            var lastSize = 0L
            while (isActive) {
                val f = app.repository.screenLiveFile
                if (f.exists() && f.length() > 4096 && f.length() != lastSize) {
                    lastSize = f.length()
                    val text = runCatching {
                        AiEngine.transcribeFileQuick(this@StatusService, f, app.repository.settings.state.value)
                    }.getOrNull().orEmpty()
                    if (text.isNotBlank()) DynamicIslandController.updateLiveTranscript(text)
                }
                delay(1800L)
            }
        }
    }

    private fun stopLiveTranscription() {
        liveTranscriptJob?.cancel()
        liveTranscriptJob = null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        stopLiveTranscription()
        DynamicIslandController.hideAll()
        scope.cancel()
        super.onDestroy()
    }

    /** Everything the notification shows; zero "VM on" text anywhere. */
    private data class View(
        val on: Boolean,
        val activeCall: Boolean,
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
                    busy != null -> View(false, false, "J.A.R.V.I.S. initializing…", busy, false)
                    st.running && !s.enabled -> View(false, false, "J.A.R.V.I.S. paused", "Call handling is off — calls ring normally", false)
                    st.running -> when (st.state) {
                        "ringing" -> View(true, true, who, "Incoming call detected", false)
                        "answering" -> View(true, true, who, "Connecting assistant…", false)
                        "screening" -> View(true, true, who, "Screening call live — tap Dynamic Island to respond", false)
                        "greeting" -> View(true, true, who, "Playing greeting…", false)
                        "recording" -> View(true, true, who, "Recording message…", false)
                        "picked_up" -> View(true, true, who, "Live call active", false)
                        else -> View(
                            true, false,
                            "J.A.R.V.I.S. online",
                            if (s.callMode == "screen") "Call Screening armed · standby"
                            else "Listening · answers after ${s.ringSeconds} s" +
                                if (!app.engine.usbDebugOn) " · ⚠ USB debugging off" else "",
                            false,
                        )
                    }
                    else -> View(
                        false, false,
                        "J.A.R.V.I.S. offline",
                        app.engine.diagnose()?.let { "Calls ring normally. $it" } ?: "Calls ring normally. Tap to start.",
                        true,
                    )
                }
            }
        }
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
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setPriority(if (v.activeCall) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_LOW)
            // Never show the old "VM on" / "VM off" text chip in the status bar!
            // Only promote live status during an actual active call.
            .setRequestPromotedOngoing(v.activeCall)
            .setContentIntent(open)
            .apply {
                if (v.canStart) addAction(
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

        fun start(ctx: Context) {
            if (!AfterbeepApp.instance.repository.settings.state.value.statusNotification) return
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, StatusService::class.java)) }
        }

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, StatusService::class.java)) }
    }
}
