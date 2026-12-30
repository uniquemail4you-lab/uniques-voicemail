package dev.afterbeep.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.afterbeep.R
import dev.afterbeep.ui.theme.Ab
import kotlin.math.abs

/** Full-screen translucent void-navy backdrop with subtle ambient cyan Arc Reactor glow and faint HUD rings. */
@Composable
fun JarvisBackdrop(modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "bg_orb")
    val spin by t.animateFloat(0f, 360f, infiniteRepeatable(tween(42_000, easing = LinearEasing)), label = "spin")
    Canvas(modifier.fillMaxSize()) {
        // Deep glass gradient base
        drawRect(
            Brush.verticalGradient(
                listOf(Color(0xFF04101B), Color(0xFF03080E), Color(0xFF04121F))
            )
        )
        // Top-right cyan atmospheric glow
        drawCircle(
            Brush.radialGradient(
                listOf(Color(0x2B00E5FF), Color(0x0D0088AA), Color.Transparent),
                center = Offset(size.width * 0.85f, size.height * 0.08f),
                radius = size.width * 0.9f,
            ),
            radius = size.width * 0.9f,
            center = Offset(size.width * 0.85f, size.height * 0.08f),
        )
        // Lower-left deep blue depth glow
        drawCircle(
            Brush.radialGradient(
                listOf(Color(0x1E0099FF), Color(0x09004477), Color.Transparent),
                center = Offset(size.width * 0.12f, size.height * 0.82f),
                radius = size.width * 0.85f,
            ),
            radius = size.width * 0.85f,
            center = Offset(size.width * 0.12f, size.height * 0.82f),
        )
        // Subtle rotating HUD compass ring in background
        val c = Offset(size.width * 0.5f, size.height * 0.34f)
        val r = size.minDimension * 0.62f
        rotate(spin, pivot = c) {
            drawCircle(Color(0x0C00E5FF), radius = r, center = c, style = Stroke(1.dp.toPx()))
            for (angle in 0 until 360 step 45) {
                drawArc(
                    color = Color(0x1600E5FF),
                    startAngle = angle.toFloat(),
                    sweepAngle = 14f,
                    useCenter = false,
                    topLeft = Offset(c.x - r * 0.92f, c.y - r * 0.92f),
                    size = Size(r * 1.84f, r * 1.84f),
                    style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }
    }
}

/** Circular glass-encased Jarvis Arc Reactor profile image with slowly rotating HUD halo. */
@Composable
fun JarvisAvatar(size: Dp = 44.dp, showRing: Boolean = true, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "j_avatar")
    val spin by t.animateFloat(0f, 360f, infiniteRepeatable(tween(14_000, easing = LinearEasing)), label = "s")
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        if (showRing) {
            Canvas(Modifier.fillMaxSize()) {
                val r = this.size.minDimension / 2f
                rotate(spin) {
                    drawArc(
                        color = Ab.Cyan.copy(alpha = 0.72f),
                        startAngle = 0f,
                        sweepAngle = 68f,
                        useCenter = false,
                        style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round),
                    )
                    drawArc(
                        color = Ab.Ice.copy(alpha = 0.55f),
                        startAngle = 135f,
                        sweepAngle = 55f,
                        useCenter = false,
                        style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round),
                    )
                    drawArc(
                        color = Ab.Amber.copy(alpha = 0.55f),
                        startAngle = 250f,
                        sweepAngle = 36f,
                        useCenter = false,
                        style = Stroke(1.4.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
                drawCircle(Ab.Cyan.copy(alpha = 0.14f), radius = r * 0.94f, style = Stroke(1.dp.toPx()))
            }
        }
        Image(
            painter = painterResource(R.drawable.jarvis_avatar),
            contentDescription = "J.A.R.V.I.S. core",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(if (showRing) size * 0.86f else size)
                .clip(CircleShape)
                .border(0.8.dp, Ab.Ice.copy(alpha = 0.45f), CircleShape),
        )
    }
}

/** "Unique's Voicemail" holographic HUD wordmark with Jarvis avatar orb. */
@Composable
fun Wordmark(modifier: Modifier = Modifier, size: Int = 22) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        JarvisAvatar(size = (size * 1.55f).dp)
        Spacer(Modifier.width(9.dp))
        Column {
            Text(
                "J.A.R.V.I.S. · OS",
                fontFamily = FontFamily.Monospace,
                fontSize = (size * 0.40f).sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.6.sp,
                color = Ab.Cyan.copy(alpha = 0.9f),
            )
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = Ab.Text)) { append("Unique's ") }
                    withStyle(SpanStyle(color = Ab.Ice)) { append("Voicemail") }
                },
                fontSize = size.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = (-size * 0.03).sp,
            )
        }
    }
}

/** Live engine indicator pill: frosted glass + glowing pulsing dot. */
@Composable
fun StatusPill(label: String, color: Color, pulsing: Boolean, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val t = rememberInfiniteTransition(label = "pulse")
    val scale by t.animateFloat(1f, 2.3f, infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing)), label = "s")
    val alpha by t.animateFloat(0.6f, 0f, infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing)), label = "a")
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(Brush.horizontalGradient(listOf(color.copy(alpha = 0.14f), Color(0x66061926))))
            .border(1.dp, color.copy(alpha = 0.42f), RoundedCornerShape(50))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(10.dp)) {
            if (pulsing) Box(
                Modifier.size(7.dp).graphicsLayer { scaleX = scale; scaleY = scale; this.alpha = alpha }
                    .clip(CircleShape).background(color)
            )
            Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        }
        Spacer(Modifier.width(7.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = color, maxLines = 1)
    }
}

@Composable
fun Avatar(name: String?, seed: String, size: Dp = 46.dp) {
    val (a, b) = Ab.avatarPairs[abs(seed.hashCode()) % Ab.avatarPairs.size]
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.linearGradient(listOf(a.copy(alpha = 0.85f), b.copy(alpha = 0.85f))))
            .border(1.dp, Ab.Ice.copy(alpha = 0.45f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        val initials = name?.split(" ")?.filter { it.isNotBlank() }?.take(2)?.joinToString("") { it.first().uppercase() }
        if (!initials.isNullOrBlank() && initials.first().isLetter()) {
            Text(initials, color = Ab.Ink, fontWeight = FontWeight.Black, fontSize = (size.value * 0.36).sp)
        } else {
            Icon(Icons.Rounded.Phone, null, tint = Ab.Ink, modifier = Modifier.size(size * 0.44f))
        }
    }
}

/** Bar waveform; played part in holographic cyan gradient. Tap / drag to seek. */
@Composable
fun Waveform(
    bars: FloatArray,
    progress: Float,
    modifier: Modifier = Modifier,
    height: Dp = 44.dp,
    onSeek: ((Float) -> Unit)? = null,
) {
    val seek = if (onSeek != null) Modifier
        .pointerInput(Unit) { detectTapGestures { onSeek((it.x / size.width).coerceIn(0f, 1f)) } }
        .pointerInput(Unit) { detectHorizontalDragGestures { ch, _ -> onSeek((ch.position.x / size.width).coerceIn(0f, 1f)) } }
    else Modifier
    Canvas(modifier.fillMaxWidth().height(height).then(seek)) {
        if (bars.isEmpty()) return@Canvas
        val gap = 3.dp.toPx()
        val w = ((size.width - gap * (bars.size - 1)) / bars.size).coerceAtLeast(1.5f)
        val brush = Brush.horizontalGradient(listOf(Ab.Ice, Ab.Cyan, Ab.Coral), 0f, size.width)
        bars.forEachIndexed { i, v ->
            val x = i * (w + gap)
            val h = (v * size.height).coerceAtLeast(w)
            val played = (x + w / 2) / size.width <= progress
            val tl = Offset(x, (size.height - h) / 2)
            if (played) drawRoundRect(brush, tl, Size(w, h), CornerRadius(w / 2))
            else drawRoundRect(Ab.Cyan.copy(alpha = 0.22f), tl, Size(w, h), CornerRadius(w / 2))
        }
    }
}

@Composable
fun PlayButton(playing: Boolean, size: Dp = 48.dp, onClick: () -> Unit) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(Ab.Beep)
            .border(1.dp, Ab.Ice.copy(alpha = 0.7f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, tint = Ab.Ink, modifier = Modifier.size(size * 0.55f))
    }
}

/** Frosted translucent glass card with specular top-edge cyan border. */
@Composable
fun Card(modifier: Modifier = Modifier, padding: Dp = 18.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(Ab.GlassCard)
            .border(1.dp, Ab.GlassBorder, RoundedCornerShape(24.dp))
            .padding(padding),
        content = content,
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) = Row(
    modifier.padding(start = 6.dp, bottom = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Box(Modifier.size(width = 8.dp, height = 2.dp).clip(RoundedCornerShape(2.dp)).background(Ab.Cyan))
    Spacer(Modifier.width(7.dp))
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = Ab.Ice.copy(alpha = 0.85f))
}

/** Glowing holographic glass primary button. */
@Composable
fun BeepButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, leading: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(if (enabled) Ab.BeepH else Brush.horizontalGradient(listOf(Ab.Surface3, Ab.Surface3)))
            .border(1.dp, if (enabled) Ab.Ice.copy(alpha = 0.65f) else Ab.OutlineSoft, RoundedCornerShape(50))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        leading?.invoke()
        if (leading != null) Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (enabled) Ab.Ink else Ab.Faint, maxLines = 1)
    }
}

/** Translucent glass outlined pill button. */
@Composable
fun GhostButton(text: String, modifier: Modifier = Modifier, color: Color = Ab.Ice, onClick: () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0x55091F30))
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = MaterialTheme.typography.labelLarge, color = color, maxLines = 1) }
}

/** Rotating concentric Arc Reactor sound rings for empty states and the setup hero. */
@Composable
fun Rings(modifier: Modifier = Modifier, size: Dp = 170.dp, center: @Composable () -> Unit) {
    val t = rememberInfiniteTransition(label = "rings")
    val p by t.animateFloat(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart), label = "p")
    val spin by t.animateFloat(0f, 360f, infiniteRepeatable(tween(18_000, easing = LinearEasing)), label = "spin")
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val max = this.size.minDimension / 2
            for (k in 0 until 3) {
                val f = ((p + k / 3f) % 1f)
                drawCircle(Ab.Cyan.copy(alpha = (1 - f) * 0.4f), radius = max * (0.4f + 0.6f * f), style = Stroke(1.3.dp.toPx()))
            }
            rotate(spin) {
                val rr = max * 0.78f
                for (a in listOf(0f, 120f, 240f)) {
                    drawArc(
                        color = Ab.Ice.copy(alpha = 0.55f),
                        startAngle = a,
                        sweepAngle = 42f,
                        useCenter = false,
                        topLeft = Offset(this.size.width / 2 - rr, this.size.height / 2 - rr),
                        size = Size(rr * 2, rr * 2),
                        style = Stroke(2.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }
        }
        Box(
            Modifier
                .size(size * 0.48f)
                .clip(CircleShape)
                .background(Ab.GlassCardElevated)
                .drawBehind { drawCircle(Ab.GlassBorderActive, style = Stroke(1.8.dp.toPx())) },
            contentAlignment = Alignment.Center,
        ) { center() }
    }
}

fun formatDuration(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}
