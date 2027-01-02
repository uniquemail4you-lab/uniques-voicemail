package dev.afterbeep.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.afterbeep.BuildConfig
import dev.afterbeep.ui.DynamicIslandController
import dev.afterbeep.ui.MainViewModel
import dev.afterbeep.ui.components.BeepButton
import dev.afterbeep.ui.components.Card
import dev.afterbeep.ui.components.GhostButton
import dev.afterbeep.ui.components.SectionLabel
import dev.afterbeep.ui.components.StatusPill
import dev.afterbeep.ui.theme.Ab

@Composable
fun SettingsScreen(vm: MainViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val status by vm.engineStatus.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val error by vm.lastError.collectAsStateWithLifecycle()
    val geminiTestStatus by vm.geminiTestStatus.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var canOverlay by remember { mutableStateOf(DynamicIslandController.canDrawOverlay(ctx)) }
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                canOverlay = DynamicIslandController.canDrawOverlay(ctx)
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    var ownerNameDraft by remember(s.ownerName) { mutableStateOf(s.ownerName) }
    var apiKeyDraft by remember(s.geminiApiKey) { mutableStateOf(s.geminiApiKey) }

    val contactsPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.updateSettings { it.copy(starredRingThrough = true) }
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())
            .padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 130.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // ---- Jarvis profile header
        Row(
            Modifier.fillMaxWidth().padding(bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            dev.afterbeep.ui.components.JarvisAvatar(size = 54.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("J.A.R.V.I.S. // SYSTEM", style = MaterialTheme.typography.labelSmall, color = Ab.Cyan)
                Text("System & HUD", style = MaterialTheme.typography.headlineMedium, color = Ab.Text)
            }
            StatusPill(
                label = if (status.running) "ONLINE" else "OFFLINE",
                color = if (status.running) Ab.Mint else Ab.Red,
                pulsing = status.running,
            )
        }

        // ---- engine
        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Engine Core", style = MaterialTheme.typography.titleLarge, color = Ab.Text)
                    Text(
                        if (status.running) "Active · pid ${status.pid} · Voicemail"
                        else "Offline — calls ring normally",
                        style = MaterialTheme.typography.bodySmall, color = Ab.Muted,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            if (busy != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Ab.Orange)
                    Spacer(Modifier.width(10.dp))
                    Text(busy!!, style = MaterialTheme.typography.bodyMedium, color = Ab.Text)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    BeepButton(if (status.running) "Restart" else "Boot core") {
                        val reason = vm.engine.diagnose()
                        if (reason != null && s.paired && !reason.startsWith("Connect to Wi-Fi")) {
                            vm.engine.startWhenReady()
                            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } else if (!s.paired) {
                            vm.updateSettings { it.copy(onboarded = false) }
                        } else vm.engine.startWhenReady()
                    }
                    if (status.running) GhostButton("Stop", color = Ab.Red) { vm.engine.stopEngine() }
                    GhostButton("Wireless ADB") {
                        ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
            }
            error?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, style = MaterialTheme.typography.bodySmall, color = Ab.Red)
            }
            val usb by vm.engine.usbDebug.collectAsStateWithLifecycle()
            if (s.paired && !usb) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "USB debugging is off — Unique's Voicemail will stop as soon as you leave Wi-Fi. Turn it on in Developer options (no cable needed).",
                    style = MaterialTheme.typography.bodySmall, color = Ab.Amber,
                )
                Spacer(Modifier.height(8.dp))
                GhostButton("Turn on USB debugging") {
                    ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            if (!s.paired) {
                Spacer(Modifier.height(10.dp))
                GhostButton("Pair with Wireless debugging") { vm.updateSettings { it.copy(onboarded = false) } }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Starting needs Wi-Fi and Wireless debugging for a moment. With USB debugging on, it then keeps running off Wi-Fi until the next reboot.",
                style = MaterialTheme.typography.bodySmall, color = Ab.Faint,
            )
        }

        // ---- J.A.R.V.I.S. Call Assistant
        SectionLabel("J.A.R.V.I.S. Call Assistant")
        Card(padding = 12.dp) {
            val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                if (granted) vm.updateSettings { it.copy(jarvisVoiceCommands = true) }
            }
            ToggleRow(
                "Announce caller name",
                "J.A.R.V.I.S. speaks who is calling & asks “Receive or Voicemail?”",
                s.jarvisAnnounceCaller,
            ) { v -> vm.updateSettings { it.copy(jarvisAnnounceCaller = v) } }
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf("hinglish" to "Hinglish", "en" to "English", "hi" to "Hindi").forEach { (id, label) ->
                    val sel = s.jarvisLanguage == id
                    Box(
                        Modifier.weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (sel) Ab.Cyan.copy(alpha = 0.22f) else Ab.Surface2)
                            .border(1.dp, if (sel) Ab.Cyan else Ab.OutlineSoft, RoundedCornerShape(14.dp))
                            .clickable {
                                vm.updateSettings { it.copy(jarvisLanguage = id) }
                                vm.refreshJarvisVoice()
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(label, style = MaterialTheme.typography.labelMedium, color = if (sel) Ab.Ice else Ab.Muted)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Divider()
            ToggleRow(
                "Hands-free voice command",
                "After asking, say “Receive”, “Voicemail”, or “Decline” (uses mic briefly)",
                s.jarvisVoiceCommands,
            ) { v ->
                if (v && ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    micPerm.launch(Manifest.permission.RECORD_AUDIO)
                } else vm.updateSettings { it.copy(jarvisVoiceCommands = v) }
            }
            Divider()
            ToggleRow(
                "J.A.R.V.I.S. talks on voicemail",
                "Speaks a personalized intro & polite goodbye when you tap Voicemail or miss the call",
                s.jarvisTalksOnVoicemail,
            ) { v ->
                vm.updateSettings { it.copy(jarvisTalksOnVoicemail = v) }
                if (v) vm.refreshJarvisVoice()
            }
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BeepButton("Preview Prompt", Modifier.weight(1f)) { vm.previewJarvisCallPrompt() }
                GhostButton("Refresh Voice", Modifier.weight(1f), color = Ab.Cyan) { vm.refreshJarvisVoice() }
            }
        }

        // ---- Dynamic Island
        SectionLabel("Jarvis Glass Dynamic Island")
        Card(padding = 12.dp) {
            ToggleRow(
                "Dynamic Island call pill",
                "Compact frosted-glass capsule centered cleanly below the status bar during live voicemail calls.",
                s.dynamicIslandEnabled,
            ) { v -> vm.updateSettings { it.copy(dynamicIslandEnabled = v) } }
            Spacer(Modifier.height(8.dp))
            if (!canOverlay) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    BeepButton("Allow overlay", Modifier.weight(1f)) {
                        runCatching {
                            ctx.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${ctx.packageName}"),
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                    StatusPill(label = "Needed", color = Ab.Amber, pulsing = false)
                }
            } else {
                BeepButton("Preview Island", Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                    vm.previewDynamicIsland()
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Positioned cleanly below the status bar and dead-center horizontally. Tap the pill to expand quick actions.",
                style = MaterialTheme.typography.bodySmall,
                color = Ab.Faint,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }

        // ---- AI features
        SectionLabel("AI & Greeting Voice")
        Card(padding = 12.dp) {
            Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("AI mode", style = MaterialTheme.typography.titleMedium, color = Ab.Text, modifier = Modifier.weight(1f))
                    StatusPill(
                        label = if (s.geminiApiKey.isNotBlank()) "Gemini AI" else "On-Device",
                        color = if (s.geminiApiKey.isNotBlank()) Ab.Mint else Ab.Amber,
                        pulsing = false,
                    )
                }
                OutlinedTextField(
                    value = ownerNameDraft,
                    onValueChange = {
                        ownerNameDraft = it
                        vm.updateSettings { st -> st.copy(ownerName = it) }
                    },
                    label = { Text("Your name (for AI greetings)") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = settingsFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = apiKeyDraft,
                    onValueChange = {
                        apiKeyDraft = it
                        vm.clearGeminiTestStatus()
                        vm.updateSettings { st -> st.copy(geminiApiKey = it.trim()) }
                    },
                    label = { Text("Optional Gemini API key (Hindi/Hinglish/English AI)") },
                    placeholder = { Text("AIza… (stored locally only)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = RoundedCornerShape(14.dp),
                    colors = settingsFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf("gemini-2.5-flash" to "2.5 Flash", "gemini-2.5-flash-lite" to "2.5 Lite").forEach { (id, label) ->
                        val sel = s.geminiModel == id
                        Box(
                            Modifier.clip(RoundedCornerShape(50))
                                .background(if (sel) Ab.Surface3 else Color.Transparent)
                                .border(1.dp, if (sel) Ab.Orange else Ab.Outline, RoundedCornerShape(50))
                                .clickable { vm.updateSettings { it.copy(geminiModel = id) } }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(label, style = MaterialTheme.typography.labelMedium, color = if (sel) Ab.Orange else Ab.Muted)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    GhostButton("Test key") { vm.testGeminiKey(apiKeyDraft, s.geminiModel) }
                }
                geminiTestStatus?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = if (msg.startsWith("✓")) Ab.Mint else Ab.Amber)
                }
            }
            Spacer(Modifier.height(6.dp))
            Divider()
            ToggleRow(
                "Auto-analyze new voicemails",
                "Automatically transcribes, summarizes, and flags urgent/spam messages when a new voicemail arrives",
                s.aiAutoAnalyze,
            ) { v -> vm.updateSettings { it.copy(aiAutoAnalyze = v) } }
            Divider()
            ToggleRow(
                "Auto-boost greeting loudness",
                "Normalizes recorded & uploaded greetings so callers hear you clearly over the phone line",
                s.autoNormalizeGreeting,
            ) { v -> vm.updateSettings { it.copy(autoNormalizeGreeting = v) } }
        }

        // ---- answering
        SectionLabel("Answering")
        Card(padding = 6.dp) {
            ToggleRow("Take messages", "Answer calls I don't pick up", s.enabled) { v -> vm.updateSettings { it.copy(enabled = v) } }
            Divider()
            SliderRow("Answer after", "${s.ringSeconds} s of ringing", s.ringSeconds.toFloat(), 3f..40f) { v ->
                vm.updateSettings { it.copy(ringSeconds = v.toInt()) }
            }
            Divider()
            SliderRow("Longest message", "${s.maxSeconds / 60}:%02d".format(s.maxSeconds % 60), s.maxSeconds.toFloat(), 30f..300f) { v ->
                vm.updateSettings { it.copy(maxSeconds = (v / 10).toInt() * 10) }
            }
        }

        SectionLabel("Privacy")
        Card(padding = 6.dp) {
            ToggleRow("Silent on this phone", "Caller is never played out of my earpiece or speaker", s.silenceLocal) { v ->
                vm.updateSettings { it.copy(silenceLocal = v) }
            }
            Divider()
            ToggleRow("Favourites ring through", "Starred contacts always ring — never sent to voicemail", s.starredRingThrough) { v ->
                if (v && ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    contactsPerm.launch(Manifest.permission.READ_CONTACTS)
                } else vm.updateSettings { it.copy(starredRingThrough = v) }
            }
        }

        SectionLabel("Alerts")
        Card(padding = 6.dp) {
            ToggleRow(
                "Status notification", "Always shows whether voicemail is On or Off — no surprises",
                s.statusNotification,
            ) { v ->
                vm.updateSettings { it.copy(statusNotification = v) }
                if (v) dev.afterbeep.engine.StatusService.start(ctx) else dev.afterbeep.engine.StatusService.stop(ctx)
            }
        }
        Card {
            Text("Quick Settings tile", style = MaterialTheme.typography.titleMedium, color = Ab.Text)
            Text(
                "A “Voicemail · On/Off” tile at the very top of the pull-down — always visible, above every notification.",
                style = MaterialTheme.typography.bodySmall, color = Ab.Muted,
            )
            Spacer(Modifier.height(12.dp))
            GhostButton("Add to Quick Settings") {
                ctx.getSystemService(android.app.StatusBarManager::class.java).requestAddTileService(
                    android.content.ComponentName(ctx, dev.afterbeep.engine.VoicemailTile::class.java),
                    "Voicemail",
                    android.graphics.drawable.Icon.createWithResource(ctx, dev.afterbeep.R.drawable.ic_stat_beep),
                    ctx.mainExecutor,
                ) { }
            }
        }
        Card {
            Text("New voicemail notifications", style = MaterialTheme.typography.titleMedium, color = Ab.Text)
            Text(
                "OnePlus hides pop-up banners for new apps. Open settings and turn on Banners, Lock screen and Sound so every message pings you.",
                style = MaterialTheme.typography.bodySmall, color = Ab.Muted,
            )
            Spacer(Modifier.height(12.dp))
            GhostButton("Notification settings") {
                ctx.startActivity(
                    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                        .putExtra(Settings.EXTRA_CHANNEL_ID, dev.afterbeep.AfterbeepApp.CH_MESSAGES)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }

        SectionLabel("Security")
        Card(padding = 6.dp) {
            ToggleRow(
                "Lock debugging to trusted devices",
                "Rejects every “Allow debugging?” prompt instantly — strangers on Wi-Fi or a USB cable can't get in, even if you tap Allow by mistake. Add your own computer with Wireless debugging → Pair with code.",
                s.lockDebugging,
            ) { v -> vm.updateSettings { it.copy(lockDebugging = v) } }
        }

        SectionLabel("After a reboot")
        Card(padding = 6.dp) {
            ToggleRow(
                "Restart automatically",
                if (vm.engine.hasSecureSettings) "Flips Wireless debugging on for a few seconds on Wi-Fi, then off"
                else "Needs a one-time permission — start the engine once and it's granted",
                s.autoStart && vm.engine.hasSecureSettings, enabled = vm.engine.hasSecureSettings,
            ) { v -> vm.updateSettings { it.copy(autoStart = v) } }
            val blocked by vm.engine.grantBlocked.collectAsStateWithLifecycle()
            if (blocked && !vm.engine.hasSecureSettings) {
                Text(
                    "Your phone blocked the permission. Turn on Developer options → “Disable permission monitoring”, then tap Restart above.",
                    style = MaterialTheme.typography.bodySmall, color = Ab.Amber,
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                )
            }
        }

        Spacer(Modifier.height(4.dp))
        Text(
            "Unique's Voicemail ${BuildConfig.VERSION_NAME} · on-device first, private by design",
            style = MaterialTheme.typography.bodySmall, color = Ab.Faint, modifier = Modifier.padding(start = 6.dp),
        )
    }
}

@Composable
private fun Divider() = HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = Ab.Outline.copy(alpha = 0.6f))

@Composable
private fun settingsFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Ab.Orange,
    unfocusedBorderColor = Ab.Outline,
    focusedContainerColor = Ab.Surface2,
    unfocusedContainerColor = Ab.Surface2,
    cursorColor = Ab.Orange,
)

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = if (enabled) Ab.Text else Ab.Faint)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Ab.Muted)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked, onChange, enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Ab.Ink, checkedTrackColor = Ab.Orange, checkedBorderColor = Ab.Orange,
                uncheckedThumbColor = Ab.Muted, uncheckedTrackColor = Ab.Surface3, uncheckedBorderColor = Ab.Outline,
            ),
        )
    }
}

@Composable
private fun SliderRow(title: String, value: String, current: Float, range: ClosedFloatingPointRange<Float>, onDone: (Float) -> Unit) {
    var v by remember(current) { mutableFloatStateOf(current) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Ab.Text, modifier = Modifier.weight(1f))
            Text(value, style = MaterialTheme.typography.labelLarge, color = Ab.Orange)
        }
        Slider(
            value = v, onValueChange = { v = it; onDone(it) }, valueRange = range,
            colors = SliderDefaults.colors(thumbColor = Ab.Amber, activeTrackColor = Ab.Orange, inactiveTrackColor = Ab.Surface3),
        )
    }
}
