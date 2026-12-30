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
import android.widget.LinearLayout
import android.widget.TextView
import dev.afterbeep.AfterbeepApp
import kotlin.math.abs
import kotlin.math.sin

/**
 * System-wide Dynamic Island-style floating pill shown at the top of the screen
 * whenever a call is ringing, forwarded, answered, playing greeting, or recording on voicemail.
 *
 * Tap the pill to smoothly expand/collapse details (caller name, live state, timer, quick actions).
 * Requires "Display over other apps" (SYSTEM_ALERT_WINDOW). Falls back cleanly to Android 16
 * Live Update chip in StatusService when overlay permission is not granted.
 */
object DynamicIslandController {
    private val main = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var root: FrameLayout? = null
    private var pill: LinearLayout? = null
    private var waveView: IslandWaveView? = null
    private var dotView: View? = null
    private var titleView: TextView? = null
    private var subtitleView: TextView? = null
    private var timerView: TextView? = null
    private var expandedRow: LinearLayout? = null

    private var expanded = false
    private var activeSince = 0L
    private var currentState = "idle"
    private var currentCaller = ""
    private var previewRunning = false
    private var lastShownWasCall = false

    private val ticker = object : Runnable {
        override fun run() {
            if (root == null) return
            val elapsed = ((System.currentTimeMillis() - activeSince).coerceAtLeast(0L) / 1000L)
            timerView?.text = "%d:%02d".format(elapsed / 60, elapsed % 60)
            waveView?.invalidate()
            main.postDelayed(this, 60L)
        }
    }

    private val dismissRunnable = Runnable { hideInternal() }

    fun canDrawOverlay(ctx: Context): Boolean = Settings.canDrawOverlays(ctx)

    /** Syncs the floating Dynamic Island with the live voicemail engine state. */
    fun update(ctx: Context, enabled: Boolean, state: String, callerLabel: String, stateSince: Long) {
        if (previewRunning) return
        main.post {
            val active = enabled && state in setOf("ringing", "answering", "greeting", "recording")
            if (active) {
                main.removeCallbacks(dismissRunnable)
                if (!canDrawOverlay(ctx)) return@post
                lastShownWasCall = true
                if (currentState != state || activeSince == 0L) {
                    if (state == "recording" || currentState == "idle" || currentState == "off") {
                        activeSince = if (stateSince > 0L) stateSince else System.currentTimeMillis()
                    }
                    currentState = state
                }
                currentCaller = callerLabel.ifBlank { "Incoming call" }
                showOrUpdate(ctx, currentState, currentCaller)
            } else if (lastShownWasCall && root != null) {
                lastShownWasCall = false
                currentState = "saved"
                showSavedAndDismiss()
            } else {
                hideInternal()
            }
        }
    }

    /** Plays a short interactive demo so the user can preview the Dynamic Island without placing a call. */
    fun preview(ctx: Context) {
        if (!canDrawOverlay(ctx)) return
        main.post {
            main.removeCallbacks(dismissRunnable)
            previewRunning = true
            activeSince = System.currentTimeMillis()
            currentState = "ringing"
            currentCaller = "Priya Sharma"
            showOrUpdate(ctx, "ringing", "Priya Sharma")

            main.postDelayed({
                if (!previewRunning) return@postDelayed
                currentState = "greeting"
                showOrUpdate(ctx, "greeting", "Priya Sharma")
            }, 2200L)

            main.postDelayed({
                if (!previewRunning) return@postDelayed
                currentState = "recording"
                activeSince = System.currentTimeMillis()
                expanded = true
                applyExpandedLayout(animated = true)
                showOrUpdate(ctx, "recording", "Priya Sharma")
            }, 4600L)

            main.postDelayed({
                if (!previewRunning) return@postDelayed
                previewRunning = false
                showSavedAndDismiss()
            }, 8200L)
        }
    }

    fun hide() {
        previewRunning = false
        lastShownWasCall = false
        main.post { hideInternal() }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureCreated(ctx: Context) {
        if (root != null) return
        val appCtx = ctx.applicationContext
        val windowManager = appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        wm = windowManager

        val container = FrameLayout(appCtx)
        val density = appCtx.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val card = LinearLayout(appCtx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(9), dp(14), dp(9))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(28).toFloat()
                setColor(Color.parseColor("#FA0B0C10"))
                setStroke(dp(1), Color.parseColor("#66FF8A4C"))
            }
            elevation = dp(16).toFloat()
            isClickable = true
            setOnClickListener {
                expanded = !expanded
                applyExpandedLayout(animated = true)
            }
        }

        // Top compact Dynamic Island row
        val topRow = LinearLayout(appCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dot = View(appCtx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#FFB547"))
            }
        }
        dotView = dot
        topRow.addView(dot, LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(9) })

        val textCol = LinearLayout(appCtx).apply {
            orientation = LinearLayout.VERTICAL
        }
        val title = TextView(appCtx).apply {
            setTextColor(Color.parseColor("#F3F4F7"))
            textSize = 13f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val sub = TextView(appCtx).apply {
            setTextColor(Color.parseColor("#FFB547"))
            textSize = 10.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleView = title
        subtitleView = sub
        textCol.addView(title)
        textCol.addView(sub)
        topRow.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10) })

        val wave = IslandWaveView(appCtx)
        waveView = wave
        topRow.addView(wave, LinearLayout.LayoutParams(dp(42), dp(20)).apply { marginEnd = dp(8) })

        val timer = TextView(appCtx).apply {
            setTextColor(Color.parseColor("#8D94A3"))
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            text = "0:00"
        }
        timerView = timer
        topRow.addView(timer, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        card.addView(topRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // Expandable action row
        val actions = LinearLayout(appCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(0, dp(10), 0, dp(2))
        }
        val openBtn = pillActionButton(appCtx, "Open Inbox", "#FF8A4C", "#0B0C10") {
            val open = Intent(appCtx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            appCtx.startActivity(open)
            expanded = false
            applyExpandedLayout(animated = true)
        }
        val hideBtn = pillActionButton(appCtx, "Dismiss", "#242833", "#F3F4F7") {
            hide()
        }
        actions.addView(openBtn, LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(8) })
        actions.addView(hideBtn, LinearLayout.LayoutParams(dp(92), dp(34)))
        expandedRow = actions
        card.addView(actions, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val compactWidth = (appCtx.resources.displayMetrics.widthPixels * 0.72f).toInt().coerceAtMost(dp(290))
        container.addView(card, FrameLayout.LayoutParams(compactWidth, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))

        // Place right under top edge (hugging camera cutout like Dynamic Island)
        val topOffset = statusBarInset(appCtx) / 4 + dp(6)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = topOffset
        }

        container.alpha = 0f
        container.scaleX = 0.65f
        container.scaleY = 0.65f
        container.translationY = -dp(24).toFloat()

        runCatching {
            windowManager.addView(container, params)
            root = container
            pill = card
            container.animate()
                .alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                .setDuration(360L)
                .setInterpolator(OvershootInterpolator(1.15f))
                .start()
            main.removeCallbacks(ticker)
            main.post(ticker)
        }
    }

    private fun showOrUpdate(ctx: Context, state: String, caller: String) {
        ensureCreated(ctx)
        val (badge, accentHex) = when (state) {
            "ringing" -> "Forwarded to Voicemail…" to "#FFB547"
            "answering" -> "Voicemail answering…" to "#FF8A4C"
            "greeting" -> "Playing greeting…" to "#FF8A4C"
            "recording" -> "Recording message ●" to "#FF6B5B"
            "saved" -> "Voicemail saved ✓" to "#43E5A0"
            else -> "Unique's Voicemail" to "#FFB547"
        }
        val accent = Color.parseColor(accentHex)
        titleView?.text = caller
        subtitleView?.text = badge
        subtitleView?.setTextColor(accent)
        (dotView?.background as? GradientDrawable)?.setColor(accent)
        waveView?.setAccent(accent, state == "recording" || state == "greeting")
        (pill?.background as? GradientDrawable)?.setStroke(
            ctx.resources.displayMetrics.density.toInt().coerceAtLeast(1),
            Color.argb(120, Color.red(accent), Color.green(accent), Color.blue(accent)),
        )
    }

    private fun showSavedAndDismiss() {
        val ctx = root?.context ?: return
        showOrUpdate(ctx, "saved", currentCaller.ifBlank { "Unique's Voicemail" })
        waveView?.setActive(false)
        main.removeCallbacks(dismissRunnable)
        main.postDelayed(dismissRunnable, 2400L)
    }

    private fun applyExpandedLayout(animated: Boolean) {
        val card = pill ?: return
        val ctx = card.context
        val density = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val screenW = ctx.resources.displayMetrics.widthPixels
        val targetW = if (expanded) (screenW - dp(24)).coerceAtMost(dp(380))
        else (screenW * 0.72f).toInt().coerceAtMost(dp(290))

        expandedRow?.visibility = if (expanded) View.VISIBLE else View.GONE
        val lp = card.layoutParams
        val startW = lp.width
        if (!animated) {
            lp.width = targetW
            card.layoutParams = lp
            return
        }
        ValueAnimator.ofInt(startW, targetW).apply {
            duration = 280L
            interpolator = if (expanded) OvershootInterpolator(0.9f) else DecelerateInterpolator()
            addUpdateListener {
                lp.width = it.animatedValue as Int
                card.layoutParams = lp
            }
            start()
        }
    }

    private fun hideInternal() {
        main.removeCallbacks(ticker)
        main.removeCallbacks(dismissRunnable)
        val view = root ?: return
        val windowManager = wm
        root = null
        pill = null
        expanded = false
        activeSince = 0L
        view.animate()
            .alpha(0f).scaleX(0.6f).scaleY(0.6f).translationY(-30f)
            .setDuration(240L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                runCatching { windowManager?.removeView(view) }
            }
            .start()
    }

    private fun pillActionButton(ctx: Context, label: String, bgHex: String, fgHex: String, onClick: () -> Unit): TextView {
        val d = ctx.resources.displayMetrics.density
        return TextView(ctx).apply {
            text = label
            gravity = Gravity.CENTER
            textSize = 12f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setTextColor(Color.parseColor(fgHex))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 20 * d
                setColor(Color.parseColor(bgHex))
            }
            setOnClickListener { onClick() }
        }
    }

    private fun statusBarInset(ctx: Context): Int {
        val id = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) ctx.resources.getDimensionPixelSize(id) else 48
    }
}

/** Smooth animated equalizer bars inside the Dynamic Island pill. */
private class IslandWaveView(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var accent = Color.parseColor("#FF8A4C")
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
        val bars = 6
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        val gap = w * 0.08f
        val barW = (w - gap * (bars - 1)) / bars
        val t = System.currentTimeMillis() / 160.0
        paint.shader = LinearGradient(0f, 0f, w, 0f, Color.parseColor("#FFB547"), accent, Shader.TileMode.CLAMP)
        for (i in 0 until bars) {
            val phase = if (active) abs(sin(t + i * 0.72)).toFloat() else 0.25f
            val barH = (h * (0.25f + 0.75f * phase)).coerceAtLeast(barW)
            val left = i * (barW + gap)
            val top = (h - barH) / 2f
            rect.set(left, top, left + barW, top + barH)
            canvas.drawRoundRect(rect, barW / 2f, barW / 2f, paint)
        }
    }
}
