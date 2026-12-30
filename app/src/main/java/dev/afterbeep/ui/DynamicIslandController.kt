package dev.afterbeep.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.afterbeep.AfterbeepApp
import dev.afterbeep.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sin

/**
 * Translucent Frosted-Glass J.A.R.V.I.S. Dynamic Island + Zero-Text Status Orb.
 *
 * - Fixes status bar overlap: anchored cleanly BELOW the status bar (`y = statusBarInset + 8dp`),
 *   purely centered (`Gravity.TOP or Gravity.CENTER_HORIZONTAL`, `x = 0`), sleek compact width.
 * - Replaces the old "VM on" solid black text chip with a tiny translucent frosted-glass
 *   Jarvis Arc Reactor orb (ZERO text!) while on standby.
 * - Supports full iOS-style Live Call Screening inside the expanded capsule:
 *   live caller transcript + Pick Up / Voicemail / Decline + Quick Speak replies.
 */
object DynamicIslandController {
    private val main = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var wm: WindowManager? = null

    // Active Call Dynamic Island views
    private var root: FrameLayout? = null
    private var pill: LinearLayout? = null
    private var waveView: JarvisWaveView? = null
    private var avatarView: ImageView? = null
    private var titleView: TextView? = null
    private var subtitleView: TextView? = null
    private var timerView: TextView? = null
    private var transcriptBox: TextView? = null
    private var expandedArea: LinearLayout? = null
    private var screenButtonsRow: LinearLayout? = null
    private var quickRepliesRow: LinearLayout? = null
    private var normalButtonsRow: LinearLayout? = null

    // Standby Zero-Text Glass Jarvis Orb (replaces "VM on" status bar text!)
    private var orbRoot: FrameLayout? = null
    private var orbPulseView: View? = null

    private var expanded = false
    private var activeSince = 0L
    private var currentState = "idle"
    private var currentCaller = ""
    private var previewRunning = false
    private var lastShownWasCall = false
    private var isScreeningUi = false

    private val ticker = object : Runnable {
        override fun run() {
            if (root == null) return
            val elapsed = ((System.currentTimeMillis() - activeSince).coerceAtLeast(0L) / 1000L)
            timerView?.text = "%d:%02d".format(elapsed / 60, elapsed % 60)
            waveView?.invalidate()
            main.postDelayed(this, 60L)
        }
    }

    private val dismissRunnable = Runnable { hideIslandInternal() }

    fun canDrawOverlay(ctx: Context): Boolean = Settings.canDrawOverlays(ctx)

    /** Syncs both the active Dynamic Island call capsule and the idle zero-text Jarvis glass orb. */
    fun update(
        ctx: Context,
        enabled: Boolean,
        state: String,
        callerLabel: String,
        stateSince: Long,
        standbyOrbEnabled: Boolean,
        engineOnline: Boolean,
    ) {
        if (previewRunning) return
        main.post {
            val activeCall = enabled && state in setOf("ringing", "answering", "screening", "greeting", "recording")
            if (activeCall) {
                hideOrbInternal()
                main.removeCallbacks(dismissRunnable)
                if (!canDrawOverlay(ctx)) return@post
                lastShownWasCall = true
                if (currentState != state || activeSince == 0L) {
                    if (state in setOf("screening", "recording") || currentState == "idle" || currentState == "off") {
                        activeSince = if (stateSince > 0L) stateSince else System.currentTimeMillis()
                    }
                    currentState = state
                }
                currentCaller = callerLabel.ifBlank { "Incoming call" }
                showOrUpdate(ctx, currentState, currentCaller, autoExpandScreen = (state == "screening"))
            } else {
                if (lastShownWasCall && root != null) {
                    lastShownWasCall = false
                    currentState = "saved"
                    showSavedAndDismiss()
                } else {
                    hideIslandInternal()
                }
                // Show zero-text translucent glass Jarvis orb while on standby (instead of "VM on"!)
                if (standbyOrbEnabled && engineOnline && canDrawOverlay(ctx)) {
                    showStandbyOrb(ctx)
                } else {
                    hideOrbInternal()
                }
            }
        }
    }

    fun updateLiveTranscript(text: String) {
        main.post {
            val box = transcriptBox ?: return@post
            if (text.isNotBlank()) {
                box.visibility = View.VISIBLE
                box.text = "“$text”"
            }
        }
    }

    /** Compact frosted-glass Dynamic Island preview (purely centered right below status bar). */
    fun preview(ctx: Context) {
        if (!canDrawOverlay(ctx)) return
        main.post {
            hideOrbInternal()
            main.removeCallbacks(dismissRunnable)
            previewRunning = true
            isScreeningUi = false
            expanded = false
            activeSince = System.currentTimeMillis()
            currentState = "ringing"
            currentCaller = "Priya Sharma"
            showOrUpdate(ctx, "ringing", "Priya Sharma", autoExpandScreen = false)
            applyExpandedLayout(animated = false)

            main.postDelayed({
                if (!previewRunning) return@postDelayed
                currentState = "greeting"
                showOrUpdate(ctx, "greeting", "Priya Sharma", autoExpandScreen = false)
            }, 2200L)

            main.postDelayed({
                if (!previewRunning) return@postDelayed
                currentState = "recording"
                activeSince = System.currentTimeMillis()
                showOrUpdate(ctx, "recording", "Priya Sharma", autoExpandScreen = false)
            }, 4400L)

            main.postDelayed({
                if (!previewRunning) return@postDelayed
                previewRunning = false
                showSavedAndDismiss()
            }, 7200L)
        }
    }

    /** Interactive iPhone-style Call Screening simulation with live-typing transcript & Pick Up / Voicemail / Decline. */
    fun previewCallScreen(ctx: Context) {
        if (!canDrawOverlay(ctx)) return
        main.post {
            hideOrbInternal()
            main.removeCallbacks(dismissRunnable)
            previewRunning = true
            isScreeningUi = true
            activeSince = System.currentTimeMillis()
            currentState = "screening"
            currentCaller = "Unknown · +91 98765"
            expanded = true
            showOrUpdate(ctx, "screening", currentCaller, autoExpandScreen = true)
            updateLiveTranscript("Connecting audio stream…")

            val steps = listOf(
                1000L to "Hi, this is Rohan from",
                2200L to "Hi, this is Rohan from the courier office…",
                3600L to "Hi, this is Rohan from the courier office. Your parcel is at the gate, please confirm.",
            )
            steps.forEach { (delayMs, line) ->
                main.postDelayed({
                    if (previewRunning && currentState == "screening") updateLiveTranscript(line)
                }, delayMs)
            }
            main.postDelayed({
                if (!previewRunning) return@postDelayed
                previewRunning = false
                showSavedAndDismiss()
            }, 10500L)
        }
    }

    fun hideAll() {
        previewRunning = false
        lastShownWasCall = false
        main.post {
            hideIslandInternal()
            hideOrbInternal()
        }
    }

    // ------------------------------------------------------------------ Standby Glass Jarvis Orb (NO "VM on" text!)

    private fun showStandbyOrb(ctx: Context) {
        if (orbRoot != null) return
        val appCtx = ctx.applicationContext
        val windowManager = appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        wm = windowManager
        val d = appCtx.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val wrap = FrameLayout(appCtx).apply {
            setPadding(dp(2), dp(2), dp(2), dp(2))
            isClickable = true
            setOnClickListener {
                val open = Intent(appCtx, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                appCtx.startActivity(open)
            }
        }

        // Translucent frosted glass micro-capsule with Arc Reactor orb + tiny glowing emerald core dot (ZERO text!)
        val capsule = LinearLayout(appCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(3), dp(6), dp(3))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#880D2B40"), Color.parseColor("#66041320")),
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), Color.parseColor("#7000E5FF"))
            }
            elevation = dp(8).toFloat()
        }

        val img = ImageView(appCtx).apply {
            setImageResource(R.drawable.jarvis_avatar)
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
        }
        val dot = View(appCtx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#00F5A0"))
            }
        }
        orbPulseView = dot
        capsule.addView(img, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(4) })
        capsule.addView(dot, LinearLayout.LayoutParams(dp(5), dp(5)))

        wrap.addView(capsule, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))

        // Sits gracefully at the top-center-right edge without covering the clock or "VM on" slot
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = statusBarInset(appCtx) + dp(4)
        }

        runCatching {
            windowManager.addView(wrap, params)
            orbRoot = wrap
            dot.animate().alpha(0.35f).setDuration(1100L).withEndAction(object : Runnable {
                override fun run() {
                    if (orbRoot == null) return
                    val next = if (dot.alpha < 0.6f) 1f else 0.35f
                    dot.animate().alpha(next).setDuration(1100L).withEndAction(this).start()
                }
            }).start()
        }
    }

    private fun hideOrbInternal() {
        val v = orbRoot ?: return
        orbRoot = null
        orbPulseView = null
        runCatching { wm?.removeView(v) }
    }

    // ------------------------------------------------------------------ Active Dynamic Island (Centered, Compact, Glass!)

    private fun compactPillWidth(ctx: Context): Int {
        val d = ctx.resources.displayMetrics.density
        val sw = ctx.resources.displayMetrics.widthPixels
        // Sleek smaller centered capsule (~60% of screen width, capped cleanly at 252dp)
        return (sw * 0.60f).toInt().coerceIn((196 * d).toInt(), (252 * d).toInt())
    }

    private fun expandedPillWidth(ctx: Context): Int {
        val d = ctx.resources.displayMetrics.density
        val sw = ctx.resources.displayMetrics.widthPixels
        return (sw - (28 * d).toInt()).coerceAtMost((352 * d).toInt())
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureCreated(ctx: Context) {
        if (root != null) return
        val appCtx = ctx.applicationContext
        val windowManager = appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        wm = windowManager

        val d = appCtx.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val container = FrameLayout(appCtx)

        val card = LinearLayout(appCtx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(7), dp(11), dp(7))
            background = glassBackground(Color.parseColor("#00E5FF"), d)
            elevation = dp(18).toFloat()
            isClickable = true
            setOnClickListener {
                expanded = !expanded
                applyExpandedLayout(animated = true)
            }
        }

        // Top compact row (centered, slim, sleek!)
        val topRow = LinearLayout(appCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val avatar = ImageView(appCtx).apply {
            setImageResource(R.drawable.jarvis_avatar)
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
        }
        avatarView = avatar
        topRow.addView(avatar, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(8) })

        val textCol = LinearLayout(appCtx).apply { orientation = LinearLayout.VERTICAL }
        val title = TextView(appCtx).apply {
            setTextColor(Color.parseColor("#EAFBFF"))
            textSize = 11.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val sub = TextView(appCtx).apply {
            setTextColor(Color.parseColor("#00E5FF"))
            textSize = 9.5f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleView = title
        subtitleView = sub
        textCol.addView(title)
        textCol.addView(sub)
        topRow.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })

        val wave = JarvisWaveView(appCtx)
        waveView = wave
        topRow.addView(wave, LinearLayout.LayoutParams(dp(28), dp(16)).apply { marginEnd = dp(6) })

        val timer = TextView(appCtx).apply {
            setTextColor(Color.parseColor("#8AB4C6"))
            textSize = 10f
            typeface = Typeface.MONOSPACE
            text = "0:00"
        }
        timerView = timer
        topRow.addView(timer, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        card.addView(topRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // Expandable area: transcript + iOS Call Screening controls / Inbox actions
        val exp = LinearLayout(appCtx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(8), 0, dp(2))
        }

        val tBox = TextView(appCtx).apply {
            setTextColor(Color.parseColor("#EAFBFF"))
            textSize = 11.5f
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#6604121D"))
                setStroke(dp(1), Color.parseColor("#3300E5FF"))
            }
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        transcriptBox = tBox
        exp.addView(tBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })

        // iOS-style Live Call Screening buttons
        val sRow = LinearLayout(appCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        sRow.addView(
            glassBtn(appCtx, "Accept", "#2600F5A0", "#00F5A0") { sendScreenAction(appCtx, "pickup") },
            LinearLayout.LayoutParams(0, dp(32), 1f).apply { marginEnd = dp(6) },
        )
        sRow.addView(
            glassBtn(appCtx, "Voicemail", "#2600E5FF", "#7CEBFF") { sendScreenAction(appCtx, "voicemail") },
            LinearLayout.LayoutParams(0, dp(32), 1f).apply { marginEnd = dp(6) },
        )
        sRow.addView(
            glassBtn(appCtx, "Decline", "#26FF4567", "#FF6B85") { sendScreenAction(appCtx, "decline") },
            LinearLayout.LayoutParams(0, dp(32), 1f),
        )
        screenButtonsRow = sRow
        exp.addView(sRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(6)
        })

        // Quick spoken reply chips during Call Screening
        val qRow = LinearLayout(appCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        listOf(
            "Hold on" to "Please hold for one moment, Unique is checking.",
            "Who's calling?" to "Could you please repeat your name and why you're calling?",
            "Call later" to "Unique is busy right now. Please leave a message or call back later.",
        ).forEachIndexed { idx, (label, spoken) ->
            qRow.addView(
                glassBtn(appCtx, label, "#1AFFFFFF", "#8AB4C6", 9.5f) {
                    if (previewRunning) {
                        updateLiveTranscript("J.A.R.V.I.S. spoke: “$spoken”")
                    } else {
                        speakQuickReply(appCtx, spoken)
                    }
                },
                LinearLayout.LayoutParams(0, dp(26), 1f).apply { if (idx < 2) marginEnd = dp(5) },
            )
        }
        quickRepliesRow = qRow
        exp.addView(qRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // Standard voicemail pill buttons
        val nRow = LinearLayout(appCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        nRow.addView(
            glassBtn(appCtx, "Open Inbox", "#3300E5FF", "#EAFBFF") {
                val open = Intent(appCtx, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                appCtx.startActivity(open)
                expanded = false
                applyExpandedLayout(animated = true)
            },
            LinearLayout.LayoutParams(0, dp(31), 1f).apply { marginEnd = dp(6) },
        )
        nRow.addView(
            glassBtn(appCtx, "Dismiss", "#1AFFFFFF", "#8AB4C6") { hideAll() },
            LinearLayout.LayoutParams(dp(84), dp(31)),
        )
        normalButtonsRow = nRow
        exp.addView(nRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        expandedArea = exp
        card.addView(exp, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val startW = if (expanded) expandedPillWidth(appCtx) else compactPillWidth(appCtx)
        container.addView(card, FrameLayout.LayoutParams(startW, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))

        // Purely centered horizontally, anchored cleanly BELOW the status bar (zero overlap!)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = statusBarInset(appCtx) + dp(8)
        }

        container.alpha = 0f
        container.scaleX = 0.7f
        container.scaleY = 0.7f
        container.translationY = -dp(18).toFloat()

        runCatching {
            windowManager.addView(container, params)
            root = container
            pill = card
            container.animate()
                .alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                .setDuration(320L)
                .setInterpolator(OvershootInterpolator(1.1f))
                .start()
            main.removeCallbacks(ticker)
            main.post(ticker)
        }
    }

    private fun sendScreenAction(ctx: Context, cmd: String) {
        if (previewRunning) {
            previewRunning = false
            val msg = when (cmd) {
                "pickup" -> "Call accepted ✓"
                "voicemail" -> "Sent to voicemail"
                else -> "Call declined"
            }
            currentCaller = msg
            showOrUpdate(ctx, "saved", msg, autoExpandScreen = false)
            main.removeCallbacks(dismissRunnable)
            main.postDelayed(dismissRunnable, 1800L)
            return
        }
        AfterbeepApp.instance.repository.sendScreenCommand(cmd)
        if (cmd == "pickup") {
            showOrUpdate(ctx, "saved", "Call connected ✓", autoExpandScreen = false)
            main.removeCallbacks(dismissRunnable)
            main.postDelayed(dismissRunnable, 1800L)
        }
    }

    private fun speakQuickReply(ctx: Context, text: String) {
        updateLiveTranscript("Speaking: “$text”")
        ioScope.launch {
            val app = AfterbeepApp.instance
            val s = app.repository.settings.state.value
            val mgr = dev.afterbeep.audio.GreetingManager(app) { app.repository.screenReplyFile }
            val ok = mgr.synthesize(text, s.ttsLanguage, s.ttsRate, s.ttsPitch)
            if (ok) app.repository.sendScreenCommand("reply")
        }
    }

    private fun showOrUpdate(ctx: Context, state: String, caller: String, autoExpandScreen: Boolean) {
        if (autoExpandScreen) {
            isScreeningUi = true
            expanded = true
        }
        ensureCreated(ctx)
        val (badge, accentHex) = when (state) {
            "ringing" -> "INCOMING · HUD" to "#00E5FF"
            "answering" -> "CONNECTING…" to "#7CEBFF"
            "screening" -> "SCREENING LIVE" to "#00E5FF"
            "greeting" -> "GREETING" to "#38B6FF"
            "recording" -> "REC ●" to "#FF4567"
            "saved" -> "SAVED ✓" to "#00F5A0"
            else -> "J.A.R.V.I.S." to "#00E5FF"
        }
        val accent = Color.parseColor(accentHex)
        titleView?.text = caller
        subtitleView?.text = badge
        subtitleView?.setTextColor(accent)
        waveView?.setAccent(accent, state in setOf("screening", "recording", "greeting"))
        pill?.background = glassBackground(accent, ctx.resources.displayMetrics.density)

        val screeningNow = state == "screening" || (isScreeningUi && state != "saved")
        screenButtonsRow?.visibility = if (screeningNow) View.VISIBLE else View.GONE
        quickRepliesRow?.visibility = if (screeningNow) View.VISIBLE else View.GONE
        normalButtonsRow?.visibility = if (screeningNow) View.GONE else View.VISIBLE
        if (!screeningNow && state != "saved") transcriptBox?.visibility = View.GONE

        if (autoExpandScreen) applyExpandedLayout(animated = true)
    }

    private fun showSavedAndDismiss() {
        val ctx = root?.context ?: return
        isScreeningUi = false
        showOrUpdate(ctx, "saved", currentCaller.ifBlank { "Saved" }, autoExpandScreen = false)
        waveView?.setActive(false)
        main.removeCallbacks(dismissRunnable)
        main.postDelayed(dismissRunnable, 2200L)
    }

    private fun applyExpandedLayout(animated: Boolean) {
        val card = pill ?: return
        val ctx = card.context
        val targetW = if (expanded) expandedPillWidth(ctx) else compactPillWidth(ctx)
        expandedArea?.visibility = if (expanded) View.VISIBLE else View.GONE
        val lp = card.layoutParams
        val startW = lp.width
        if (!animated || startW == targetW) {
            lp.width = targetW
            card.layoutParams = lp
            return
        }
        ValueAnimator.ofInt(startW, targetW).apply {
            duration = 260L
            interpolator = if (expanded) OvershootInterpolator(0.85f) else DecelerateInterpolator()
            addUpdateListener {
                lp.width = it.animatedValue as Int
                card.layoutParams = lp
            }
            start()
        }
    }

    private fun hideIslandInternal() {
        main.removeCallbacks(ticker)
        main.removeCallbacks(dismissRunnable)
        val view = root ?: return
        val windowManager = wm
        root = null
        pill = null
        expanded = false
        isScreeningUi = false
        activeSince = 0L
        view.animate()
            .alpha(0f).scaleX(0.65f).scaleY(0.65f).translationY(-20f)
            .setDuration(220L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction { runCatching { windowManager?.removeView(view) } }
            .start()
    }

    /** Translucent frosted dark-cyan glass surface with crisp specular border. */
    private fun glassBackground(accent: Int, density: Float): GradientDrawable {
        val borderColor = Color.argb(150, Color.red(accent), Color.green(accent), Color.blue(accent))
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#B00D2A3F"), Color.parseColor("#9E04121E")),
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 26 * density
            setStroke((1.1f * density).toInt().coerceAtLeast(1), borderColor)
        }
    }

    private fun glassBtn(ctx: Context, label: String, bgHex: String, fgHex: String, sizeSp: Float = 11f, onClick: () -> Unit): TextView {
        val d = ctx.resources.displayMetrics.density
        val fg = Color.parseColor(fgHex)
        return TextView(ctx).apply {
            text = label
            gravity = Gravity.CENTER
            textSize = sizeSp
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setTextColor(fg)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16 * d
                setColor(Color.parseColor(bgHex))
                setStroke((0.8f * d).toInt().coerceAtLeast(1), Color.argb(95, Color.red(fg), Color.green(fg), Color.blue(fg)))
            }
            setOnClickListener { onClick() }
        }
    }

    private fun statusBarInset(ctx: Context): Int {
        val id = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) ctx.resources.getDimensionPixelSize(id) else 72
    }
}

/** Compact glowing holographic equalizer bars inside the Jarvis Dynamic Island. */
private class JarvisWaveView(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var accent = Color.parseColor("#00E5FF")
    private var active = true

    fun setAccent(color: Int, isActive: Boolean) {
        accent = color
        active = isActive
        invalidate()
    }

    fun setActive(isActive: Boolean) {
        active = isActive
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bars = 5
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        val gap = w * 0.10f
        val barW = (w - gap * (bars - 1)) / bars
        val t = System.currentTimeMillis() / 150.0
        paint.shader = LinearGradient(0f, 0f, w, 0f, Color.parseColor("#7CEBFF"), accent, Shader.TileMode.CLAMP)
        for (i in 0 until bars) {
            val phase = if (active) abs(sin(t + i * 0.85)).toFloat() else 0.25f
            val barH = (h * (0.28f + 0.72f * phase)).coerceAtLeast(barW)
            val left = i * (barW + gap)
            val top = (h - barH) / 2f
            rect.set(left, top, left + barW, top + barH)
            canvas.drawRoundRect(rect, barW / 2f, barW / 2f, paint)
        }
    }
}
