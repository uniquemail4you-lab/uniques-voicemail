package dev.afterbeep.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.afterbeep.ai.GreetingTone
import dev.afterbeep.data.GreetingPreset
import dev.afterbeep.ui.MainViewModel
import dev.afterbeep.ui.components.BeepButton
import dev.afterbeep.ui.components.Card
import dev.afterbeep.ui.components.GhostButton
import dev.afterbeep.ui.components.PlayButton
import dev.afterbeep.ui.components.SectionLabel
import dev.afterbeep.ui.components.Waveform
import dev.afterbeep.ui.components.formatDuration
import dev.afterbeep.ui.theme.Ab

@Composable
fun GreetingScreen(vm: MainViewModel) {
    val info by vm.greetingInfo.collectAsStateWithLifecycle()
    val library by vm.greetingLibrary.collectAsStateWithLifecycle()
    val playback by vm.player.state.collectAsStateWithLifecycle()
    val recording by vm.greeting.recording.collectAsStateWithLifecycle()
    val level by vm.greeting.level.collectAsStateWithLifecycle()
    val levels by vm.greeting.levels.collectAsStateWithLifecycle()
    val elapsed by vm.greeting.elapsedMs.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val aiScriptBusy by vm.aiScriptBusy.collectAsStateWithLifecycle()

    var text by rememberSaveable(settings.greetingText) { mutableStateOf(settings.greetingText) }
    var screenPrompt by rememberSaveable(settings.screenPromptText) { mutableStateOf(settings.screenPromptText) }
    var selectedTone by rememberSaveable { mutableStateOf(GreetingTone.Hinglish) }
    var customNote by rememberSaveable { mutableStateOf("") }
    var showSaveDialog by remember { mutableStateOf(false) }
    var presetName by remember { mutableStateOf("") }

    val ctx = LocalContext.current
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) vm.recordGreeting() }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.uploadGreeting(uri)
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            containerColor = Ab.Surface2,
            titleContentColor = Ab.Text,
            textContentColor = Ab.Muted,
            title = { Text("Save to Greeting Library") },
            text = {
                OutlinedTextField(
                    value = presetName,
                    onValueChange = { presetName = it },
                    placeholder = { Text("e.g. In a Meeting, Travel, Casual") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                BeepButton("Save", enabled = presetName.isNotBlank()) {
                    vm.saveGreetingToLibrary(presetName)
                    presetName = ""
                    showSaveDialog = false
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) { Text("Cancel", color = Ab.Muted) }
            },
        )
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())
            .padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 130.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Greeting Studio", style = MaterialTheme.typography.headlineMedium, color = Ab.Text)
        Text(
            "Record your voice, upload any audio file, or write and synthesize a greeting with AI.",
            style = MaterialTheme.typography.bodyMedium, color = Ab.Muted,
        )

        // ---- current greeting
        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("Now playing to callers", Modifier.padding(start = 0.dp, bottom = 0.dp).weight(1f))
                if (info.source.isNotBlank()) {
                    Box(
                        Modifier.clip(RoundedCornerShape(50))
                            .background(Ab.Orange.copy(alpha = 0.14f))
                            .padding(horizontal = 10.dp, vertical = 3.dp)
                    ) {
                        Text(info.source, style = MaterialTheme.typography.labelSmall, color = Ab.Orange)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (info.exists) {
                val mine = playback.key == "greeting"
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PlayButton(mine && playback.playing, 54.dp) { vm.playGreeting() }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Waveform(info.wave, if (mine) playback.progress else 0f, height = 44.dp) { frac ->
                            if (mine) vm.player.seek(frac) else { vm.playGreeting(); vm.player.seek(frac) }
                        }
                        Spacer(Modifier.height(4.dp))
                        val subtitle = buildString {
                            if (info.label.isNotBlank()) append(info.label).append(" · ")
                            append(formatDuration(info.durationMs))
                            append(" · then a beep")
                        }
                        Text(subtitle, style = MaterialTheme.typography.labelMedium, color = Ab.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallActionPill(Icons.Rounded.BookmarkAdd, "Save", Ab.Amber, Modifier.weight(1f)) {
                        presetName = info.label.ifBlank { "${info.source.ifBlank { "My" }} greeting" }
                        showSaveDialog = true
                    }
                    SmallActionPill(Icons.Rounded.Share, "Share", Ab.Text, Modifier.weight(1f)) { vm.shareActiveGreeting() }
                    SmallActionPill(Icons.Rounded.DeleteOutline, "Clear", Ab.Red, Modifier.weight(1f)) { vm.deleteActiveGreeting() }
                }
            } else {
                Text("No greeting yet — callers will only hear the beep.", style = MaterialTheme.typography.bodyMedium, color = Ab.Amber)
            }
        }

        // ---- record
        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("Record your voice", Modifier.padding(start = 0.dp, bottom = 0.dp).weight(1f))
                if (settings.autoNormalizeGreeting) {
                    Text("Studio boost", style = MaterialTheme.typography.labelSmall, color = Ab.Mint)
                }
            }
            Spacer(Modifier.height(8.dp))
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                RecordButton(recording, level) {
                    when {
                        recording -> vm.stopRecording()
                        ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> vm.recordGreeting()
                        else -> micPerm.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
                if (recording) {
                    Spacer(Modifier.height(8.dp))
                    LiveLevelBars(levels, Modifier.fillMaxWidth(0.8f).height(34.dp))
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (recording) "Recording · ${formatDuration(elapsed)} — tap to finish" else "Tap to record (up to 30 s, noise suppressed)",
                    style = MaterialTheme.typography.labelLarge, color = if (recording) Ab.Coral else Ab.Muted,
                )
            }
        }

        // ---- upload audio
        Card {
            SectionLabel("Upload greeting audio", Modifier.padding(start = 0.dp))
            Text(
                "Pick any MP3, M4A, AAC, WAV, OGG, or FLAC file from your phone. It's automatically converted to crisp 48 kHz call audio (up to 60 s).",
                style = MaterialTheme.typography.bodySmall, color = Ab.Muted,
            )
            Spacer(Modifier.height(12.dp))
            BeepButton(
                text = if (info.importing) "Converting audio…" else "Choose audio file",
                modifier = Modifier.fillMaxWidth(),
                enabled = !info.importing && !recording,
                leading = {
                    if (info.importing) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Ab.Ink)
                    else Icon(Icons.Rounded.UploadFile, null, tint = Ab.Ink, modifier = Modifier.size(18.dp))
                },
            ) {
                audioPicker.launch(arrayOf("audio/*"))
            }
        }

        // ---- AI script writer + voice generator
        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("AI script & voice", Modifier.padding(start = 0.dp, bottom = 0.dp).weight(1f))
                Text(
                    if (settings.geminiApiKey.isNotBlank()) "Gemini AI" else "On-Device AI",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (settings.geminiApiKey.isNotBlank()) Ab.Mint else Ab.Amber,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text("Pick a style and let AI write your greeting:", style = MaterialTheme.typography.bodySmall, color = Ab.Muted)
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GreetingTone.entries.forEach { tone ->
                    val sel = tone == selectedTone
                    Box(
                        Modifier.clip(RoundedCornerShape(50))
                            .background(if (sel) Ab.Orange else Ab.Surface3)
                            .clickable { selectedTone = tone }
                            .padding(horizontal = 13.dp, vertical = 7.dp),
                    ) {
                        Text(tone.label, style = MaterialTheme.typography.labelMedium, color = if (sel) Ab.Ink else Ab.Text)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = customNote,
                    onValueChange = { customNote = it },
                    placeholder = { Text("Optional: e.g. in a meeting till 5 PM") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium,
                    shape = RoundedCornerShape(14.dp),
                    colors = fieldColors(),
                    modifier = Modifier.weight(1f),
                )
                GhostButton(
                    text = if (aiScriptBusy) "…" else "Write",
                    color = Ab.Amber,
                ) {
                    if (!aiScriptBusy) vm.writeAiScript(selectedTone, customNote) { text = it }
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = text, onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(), minLines = 3,
                textStyle = MaterialTheme.typography.bodyLarge,
                shape = RoundedCornerShape(18.dp),
                colors = fieldColors(),
            )
            Spacer(Modifier.height(12.dp))
            Text("Voice language", style = MaterialTheme.typography.labelMedium, color = Ab.Muted)
            Spacer(Modifier.height(6.dp))
            val langs = listOf("auto" to "Auto", "en-IN" to "English (IN)", "en-US" to "English (US)", "hi-IN" to "Hindi")
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                langs.forEach { (tag, label) ->
                    val sel = settings.ttsLanguage == tag
                    Box(
                        Modifier.clip(RoundedCornerShape(50))
                            .background(if (sel) Ab.Surface3 else Color.Transparent)
                            .border(1.dp, if (sel) Ab.Orange else Ab.Outline, RoundedCornerShape(50))
                            .clickable { vm.updateSettings { it.copy(ttsLanguage = tag) } }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(label, style = MaterialTheme.typography.labelMedium, color = if (sel) Ab.Orange else Ab.Muted)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            CompactSlider("Speech speed", "${"%.2f".format(settings.ttsRate)}×", settings.ttsRate, 0.7f..1.3f) { v ->
                vm.updateSettings { it.copy(ttsRate = v) }
            }
            CompactSlider("Voice pitch", "${"%.2f".format(settings.ttsPitch)}×", settings.ttsPitch, 0.8f..1.25f) { v ->
                vm.updateSettings { it.copy(ttsPitch = v) }
            }
            Spacer(Modifier.height(10.dp))
            BeepButton(
                text = if (info.generating) "Creating voice…" else "Create with AI voice",
                modifier = Modifier.fillMaxWidth(),
                enabled = !info.generating && text.isNotBlank(),
                leading = {
                    if (info.generating) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Ab.Ink)
                    else Icon(Icons.Rounded.AutoAwesome, null, tint = Ab.Ink, modifier = Modifier.size(18.dp))
                },
            ) { vm.generateGreeting(text) }
        }

        // ---- iOS Call Screening voice prompt
        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("Call Screening Prompt", Modifier.padding(start = 0.dp, bottom = 0.dp).weight(1f))
                Text(
                    if (settings.callMode == "screen") "ARMED" else "STANDBY",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (settings.callMode == "screen") Ab.Mint else Ab.Muted,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "What J.A.R.V.I.S. asks callers before you decide to Accept, send to Voicemail, or Decline (iOS Call Screen style).",
                style = MaterialTheme.typography.bodySmall, color = Ab.Muted,
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = screenPrompt,
                onValueChange = { screenPrompt = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
                textStyle = MaterialTheme.typography.bodyMedium,
                shape = RoundedCornerShape(16.dp),
                colors = fieldColors(),
            )
            Spacer(Modifier.height(10.dp))
            BeepButton(
                text = "Generate screening voice",
                modifier = Modifier.fillMaxWidth(),
                enabled = screenPrompt.isNotBlank(),
                leading = { Icon(Icons.Rounded.AutoAwesome, null, tint = Ab.Ink, modifier = Modifier.size(17.dp)) },
            ) { vm.generateScreenPrompt(screenPrompt) }
        }

        // ---- saved greetings library
        if (library.isNotEmpty()) {
            SectionLabel("Saved greetings library")
            Card(padding = 12.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    library.forEach { preset ->
                        PresetRow(
                            preset = preset,
                            active = settings.activeGreetingId == preset.id,
                            playing = playback.key == "preset:${preset.id}" && playback.playing,
                            onPlay = { vm.playPreset(preset) },
                            onUse = { vm.activateGreeting(preset) },
                            onDelete = { vm.deleteGreetingPreset(preset) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PresetRow(
    preset: GreetingPreset,
    active: Boolean,
    playing: Boolean,
    onPlay: () -> Unit,
    onUse: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (active) Ab.Orange.copy(alpha = 0.1f) else Ab.Surface2)
            .border(1.dp, if (active) Ab.Orange.copy(alpha = 0.45f) else Ab.Outline.copy(0.4f), RoundedCornerShape(16.dp))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayButton(playing, 38.dp, onPlay)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(preset.label, style = MaterialTheme.typography.titleSmall, color = Ab.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${preset.source} · ${formatDuration(preset.durationMs)}", style = MaterialTheme.typography.labelSmall, color = Ab.Muted)
        }
        if (active) {
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(Ab.Mint.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Check, null, tint = Ab.Mint, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("Active", style = MaterialTheme.typography.labelSmall, color = Ab.Mint)
            }
        } else {
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(Ab.Surface3).clickable(onClick = onUse)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) { Text("Use", style = MaterialTheme.typography.labelMedium, color = Ab.Text) }
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Rounded.DeleteOutline, "Delete preset", tint = Ab.Faint, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun SmallActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier.clip(RoundedCornerShape(14.dp)).background(Ab.Surface2)
            .border(1.dp, Ab.Outline.copy(0.5f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick).padding(vertical = 9.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = tint)
    }
}

@Composable
private fun LiveLevelBars(levels: List<Float>, modifier: Modifier) {
    Canvas(modifier) {
        val count = 28
        val gap = 3.dp.toPx()
        val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
        val brush = Brush.horizontalGradient(listOf(Ab.Amber, Ab.Coral))
        val slice = if (levels.size >= count) levels.takeLast(count) else List(count - levels.size) { 0.06f } + levels
        slice.forEachIndexed { i, v ->
            val amp = (v * 2.2f).coerceIn(0.08f, 1f)
            val h = amp * size.height
            drawRoundRect(
                brush = brush,
                topLeft = Offset(i * (barW + gap), (size.height - h) / 2f),
                size = Size(barW, h),
                cornerRadius = CornerRadius(barW / 2f),
            )
        }
    }
}

@Composable
private fun CompactSlider(label: String, valueText: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = Ab.Muted, modifier = Modifier.weight(1f))
            Text(valueText, style = MaterialTheme.typography.labelMedium, color = Ab.Orange, fontWeight = FontWeight.Bold)
        }
        Slider(
            value = value, onValueChange = onChange, valueRange = range,
            colors = SliderDefaults.colors(thumbColor = Ab.Amber, activeTrackColor = Ab.Orange, inactiveTrackColor = Ab.Surface3),
        )
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Ab.Orange,
    unfocusedBorderColor = Ab.Outline,
    focusedContainerColor = Ab.Surface2,
    unfocusedContainerColor = Ab.Surface2,
    cursorColor = Ab.Orange,
)

@Composable
private fun RecordButton(recording: Boolean, level: Float, onClick: () -> Unit) {
    val ring by animateFloatAsState(if (recording) 1f + level * 0.9f else 1f, label = "lvl")
    Box(Modifier.size(140.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(140.dp)) {
            val r = size.minDimension / 2
            drawCircle(Ab.Coral.copy(alpha = if (recording) 0.16f else 0.06f), radius = r * 0.62f * ring)
            drawCircle(
                Brush.linearGradient(listOf(Ab.Amber, Ab.Coral)), radius = r * 0.62f * ring,
                style = Stroke(if (recording) 3.dp.toPx() else 1.5.dp.toPx()), alpha = if (recording) 0.9f else 0.35f,
            )
        }
        Box(
            Modifier.size(80.dp).clip(CircleShape).background(if (recording) Brush.linearGradient(listOf(Ab.Coral, Ab.Red)) else Ab.Beep)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (recording) Icons.Rounded.Stop else Icons.Rounded.Mic, null, tint = Ab.Ink, modifier = Modifier.size(36.dp))
        }
    }
}
