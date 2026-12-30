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
 * Always-on, silent notification showing whether voicemail is On or Off right now — no surprises.
 * Also drives the floating Dynamic Island pill and Android 16 Live Update chip whenever a call
 * is forwarded/received on voicemail.
 */
class StatusService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val app = AfterbeepApp.instance
        startForeground(ID, build(View.from(app)), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        // This service keeps our process alive, so it's also where we keep watching for a chance to start.
        if (!app.engine.status.value.running && app.repository.settings.state.value.paired) app.engine.startWhenReady()
        scope.launch {
            combine(app.engine.status, app.engine.usbDebug, app.engine.busy, app.repository.settings.state) { st, _, _, settings ->
                val caller = if (st.number.isNotBlank()) app.repository.lookupName(st.number) ?: st.number else ""
                Triple(View.from(app, caller), st, settings.dynamicIslandEnabled to caller)
            }.distinctUntilChanged().collect { (v, st, islandInfo) ->
                val (islandEnabled, caller) = islandInfo
                runCatching { NotificationManagerCompat.from(this@StatusService).notify(ID, build(v)) }
                DynamicIslandController.update(this@StatusService, islandEnabled, st.state, caller, st.stateSince)
                VoicemailTile.refresh(this@StatusService)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        DynamicIslandController.hide()
        scope.cancel()
        super.onDestroy()
    }

    /** Everything the notification shows; equality drives updates. */
    private data class View(
        val on: Boolean,
        val title: String,
        val text: String,
        val chip: String,
        val canStart: Boolean,
    ) {
        companion object {
            fun from(app: AfterbeepApp, caller: String = ""): View {
                val st = app.engine.status.value
                val s = app.repository.settings.state.value
                val busy = app.engine.busy.value
                val who = caller.ifBlank { "Incoming call" }
                return when {
                    busy != null -> View(false, "Voicemail starting…", busy, "Starting", false)
                    st.running && !s.enabled -> View(false, "Voicemail paused", "“Take messages” is off — calls ring normally", "Paused", false)
                    st.running -> when (st.state) {
                        "ringing" -> View(true, who, "Call ringing — forwarding to voicemail soon…", "Incoming", false)
                        "answering" -> View(true, who, "Voicemail answering call…", "Answering", false)
                        "greeting" -> View(true, who, "Playing your greeting into the call…", "Greeting", false)
                        "recording" -> View(true, who, "Recording voicemail message…", "Rec VM", false)
                        else -> View(
                            true, "Voicemail on",
                            "Listening · answers after ${s.ringSeconds} s" +
                                if (!app.engine.usbDebugOn) " · ⚠ USB debugging off" else "",
                            "VM on",
                            false,
                        )
                    }
                    else -> View(
                        false, "Voicemail off",
                        app.engine.diagnose()?.let { "Calls ring normally. $it" } ?: "Calls ring normally. Tap to start.",
                        "VM off",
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
            .setColor(if (v.on) 0xFF43E5A0.toInt() else 0xFFFF5470.toInt())
            .setContentTitle(v.title)
            .setContentText(v.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(v.text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            // Android 16 "Live Update": pinned to the top of the shade + a Dynamic Island-like status-bar chip.
            .setRequestPromotedOngoing(true)
            .setShortCriticalText(v.chip)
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

        /** Safe to call often; only allowed while the app is in the foreground or from boot. */
        fun start(ctx: Context) {
            if (!AfterbeepApp.instance.repository.settings.state.value.statusNotification) return
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, StatusService::class.java)) }
        }

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, StatusService::class.java)) }
    }
}
