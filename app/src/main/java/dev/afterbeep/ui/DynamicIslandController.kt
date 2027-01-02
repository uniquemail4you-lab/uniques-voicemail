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
import dev.afterbeep.ai.JarvisAssistant
import kotlin.math.abs
import kotlin.math.sin

/**
 * Translucent Frosted-Glass J.A.R.V.I.S. Dynamic Island.
 *
 * - Only appears during active calls (ringing, answering, greeting, recording) or previews.
 *   Nothing stays permanently on screen while idle.
 * - Positioned cleanly BELOW the status bar (`y = statusBarInset + 8dp`),
 *   purely centered (`Gravity.TOP or Gravity.CENTER_HORIZONTAL`, `x = 0`), sleek compact width.
 * - On incoming `ringing` calls, smoothly expands with instant tap buttons:
 *   **Receive** | **Voicemail** | **Decline**.
 */
object DynamicIslandController {
    private val main = Handler(Looper.getMainLooper())

    private var wm: WindowManager? = null
    private var root: FrameLayout? = null
    private var pill: LinearLayout? = null
    private var waveView: JarvisWaveView? = null
    private var avatarView: ImageView? = null
    private var titleView: TextView? = null
    private var subtitleView: TextView? = null
    private var timerView: TextView? = null
    private var expandedArea: LinearLayout? = null
    private var ringButtonsRow: LinearLayout? = null
    private var normalButtonsRow: LinearLayout? = null

    private var expanded = false
    private var activeSince = 0L
    private var currentState = "idle"
    private var currentCaller = ""
    private var previewRunning = false
    private var lastShownWasCall = false
    private var voiceListening = false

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

    /** Syncs the Dynamic Island call capsule with the live engine state. Hidden completely when idle. */
    fun update(
        ctx: Context,
        enabled: Boolean,
        state: String,
        callerLabel: String,
        stateSince: Long,
    ) {
        if (previewRunning) return
        main.post {
            val activeCall = enabled && state in setOf("ringing", "answering", "greeting", "recording")
            if (activeCall) {
                main.removeCallbacks(dismissRunnable)
                if (!canDrawOverlay(ctx)) return@post
                lastShownWasCall = true
                if (currentState != state || activeSince == 0L) {
                    if (state in setOf("ringing", "recording") || currentState == "idle" || currentState == "off") {
                        activeSince = if (stateSince > 0L) stateSince else System.currentTimeMillis()
                    }
                    currentState = state
                }
                currentCaller = callerLabel.ifBlank { "Incoming call" }
                showOrUpdate(ctx, currentState, currentCaller, autoExpandRing = (state == "ringing"))
            } else {
                voiceListening = false
                if (lastShownWasCall && root != null) {
                    lastShownWasCall = false
                    currentState = "saved"
                    showSavedAndDismiss()
                } else {
                    hideIslandInternal()
                }
            }
        }
    }

    fun setVoiceListening(listening: Boolean) {
        main.post {
            voiceListening = listening
            if (currentState == "ringing") {
                val sub = if (listening) "SAY: RECEIVE / VM" else "INCOMING · ASK"
                subtitleView?.text = sub
                subtitleView?.setTextColor(Color.parseColor(if (listening) "#00F5A0" else "#00E5FF"))
            }
        }
    }

    /** Compact frosted-glass Dynamic Island preview (purely centered right below status bar). */
    fun preview(ctx: Context) {
        if (!canDrawOverlay(ctx)) return
        main.post {
            main.removeCallbacks(dismissRunnable)
            previewRunning = true
            expanded = false
            voiceListening = false
            activeSince = System.currentTimeMillis()
            currentState = "ringing"
            currentCaller = "Priya Sharma"
            showOrUpdate(ctx, "ringing", "Priya Sharma", autoExpandRing = false)
            applyExpandedLayout(animated = false)

            main.postDelayed({
                if (!previewRunning) return@postDelayed
                currentState = "greeting"
                showOrUpdate(ctx, "greeting", "Priya Sharma", autoExpandRing = false)
            }, 2200L)

            main.postDelayed({
                if (!previewRunning) return@postDelayed
                currentState = "recording"
                activeSince = System.currentTimeMillis()
                showOrUpdate(ctx, "recording", "Priya Sharma", autoExpandRing = false)
            }, 4400L)

            main.postDelayed({
                if (!previewRunning) return@postDelayed
                previewRunning = false
                showSavedAndDismiss()
            }, 7200L)
        }
    }

    /** Interactive preview of J.A.R.V.I.S. asking "Receive or Voicemail?" with live Receive / Voicemail / Decline buttons. */
    fun previewIncomingPrompt(ctx: Context, caller: String = "Priya Sharma") {
        if (!canDrawOverlay(ctx)) return
        main.post {
            main.removeCallbacks(dismissRunnable)
            previewRunning = true
            expanded = true
            voiceListening = false
            activeSince = System.currentTimeMillis()
            currentState = "ringing"
            currentCaller = caller
            showOrUpdate(ctx, "ringing", caller, autoExpandRing = true)

            main.postDelayed({
                if (!previewRunning || currentState != "ringing") return@postDelayed
                previewRunning = false
                showOrUpdate(ctx, "greeting", "J.A.R.V.I.S. answering…", autoExpandRing = false)
                main.postDelayed({ showSavedAndDismiss() }, 2200L)
            }, 9500L)
        }
    }

    fun hideAll() {
        previewRunning = false
        lastShownWasCall = false
        voiceListening = false
        main.post { hideIslandInternal() }
    }

    private fun compactPillWidth(ctx: Context): Int {
        val d = ctx.resources.displayMetrics.density
        val sw = ctx.resources.displayMetrics.widthPixels
        return (sw * 0.60f).toInt().coerceIn((196 * d).toInt(), (252 * d).toInt())
    }

    private fun expandedPillWidth(ctx: Context): Int {
        val d = ctx.resources.displayMetrics.density
        val sw = ctx.resources.displayMetrics.widthPixels
        return (sw - (28 * d).toInt()).coerceAtMost((356 * d).toInt())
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

        val exp = LinearLayout(appCtx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(8), 0, dp(2))
        }

        // Instant tap controls while ringing: Receive | Voicemail | Decline
        val rRow = LinearLayout(appCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        rRow.addView(
            glassBtn(appCtx, "Receive", "#2800F5A0", "#00F5A0") { sendAction(appCtx, "answer") },
            LinearLayout.LayoutParams(0, dp(33), 1f).apply { marginEnd = dp(6) },
        )
        rRow.addView(
            glassBtn(appCtx, "Voicemail", "#2E00E5FF", "#7CEBFF") { sendAction(appCtx, "voicemail") },
            LinearLayout.LayoutParams(0, dp(33), 1.1f).apply { marginEnd = dp(6) },
        )
        rRow.addView(
            glassBtn(appCtx, "Decline", "#28FF4567", "#FF6B85") { sendAction(appCtx, "decline") },
            LinearLayout.LayoutParams(0, dp(33), 0.9f),
        )
        ringButtonsRow = rRow
        exp.addView(rRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // Standard voicemail controls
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

    private fun sendAction(ctx: Context, cmd: String) {
        JarvisAssistant.stopAll()
        if (previewRunning) {
            previewRunning = false
            val msg = when (cmd) {
                "answer" -> "Call received ✓"
                "voicemail" -> "Sent to J.A.R.V.I.S. VM"
                else -> "Call declined"
            }
            currentCaller = msg
            showOrUpdate(ctx, "saved", msg, autoExpandRing = false)
            main.removeCallbacks(dismissRunnable)
            main.postDelayed(dismissRunnable, 1900L)
            return
        }
        AfterbeepApp.instance.repository.sendCallCommand(cmd)
        val feedback = when (cmd) {
            "answer" -> "Connecting call…"
            "voicemail" -> "Routing to J.A.R.V.I.S.…"
            else -> "Ending call…"
        }
        currentState = "saved"
        showOrUpdate(ctx, "saved", feedback, autoExpandRing = false)
        main.removeCallbacks(dismissRunnable)
        main.postDelayed(dismissRunnable, 1800L)
    }

    private fun showOrUpdate(ctx: Context, state: String, caller: String, autoExpandRing: Boolean) {
        if (autoExpandRing) expanded = true
        ensureCreated(ctx)
        val (badge, accentHex) = when (state) {
            "ringing" -> (if (voiceListening) "SAY: RECEIVE / VM" else "INCOMING · ASK") to (if (voiceListening) "#00F5A0" else "#00E5FF")
            "answering" -> "CONNECTING…" to "#7CEBFF"
            "greeting" -> "J.A.R.V.I.S. SPEAKING" to "#38B6FF"
            "recording" -> "REC ●" to "#FF4567"
            "saved" -> "DONE ✓" to "#00F5A0"
            else -> "J.A.R.V.I.S." to "#00E5FF"
        }
        val accent = Color.parseColor(accentHex)
        titleView?.text = caller
        subtitleView?.text = badge
        subtitleView?.setTextColor(accent)
        waveView?.setAccent(accent, state in setOf("ringing", "recording", "greeting"))
        pill?.background = glassBackground(accent, ctx.resources.displayMetrics.density)

        val isRing = state == "ringing"
        ringButtonsRow?.visibility = if (isRing) View.VISIBLE else View.GONE
        normalButtonsRow?.visibility = if (isRing) View.GONE else View.VISIBLE
        if (autoExpandRing) applyExpandedLayout(animated = true)
    }

    private fun showSavedAndDismiss() {
        val ctx = root?.context ?: return
        showOrUpdate(ctx, "saved", currentCaller.ifBlank { "Saved" }, autoExpandRing = false)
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
        voiceListening = false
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
