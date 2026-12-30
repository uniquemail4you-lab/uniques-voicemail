package dev.afterbeep.ui.screens

import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material.icons.rounded.Voicemail
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.afterbeep.ai.AiInsight
import dev.afterbeep.audio.PlaybackState
import dev.afterbeep.data.Voicemail
import dev.afterbeep.engine.EngineStatus
import dev.afterbeep.ui.MainViewModel
import dev.afterbeep.ui.components.Avatar
import dev.afterbeep.ui.components.PlayButton
import dev.afterbeep.ui.components.Rings
import dev.afterbeep.ui.components.StatusPill
import dev.afterbeep.ui.components.Waveform
import dev.afterbeep.ui.components.Wordmark
import dev.afterbeep.ui.components.formatDuration
import dev.afterbeep.ui.theme.Ab

@Composable
fun InboxScreen(vm: MainViewModel, openId: String?, consumedOpen: () -> Unit, onEngineClick: () -> Unit) {
    val messages by vm.messages.collectAsStateWithLifecycle()
    val status by vm.engineStatus.collectAsStateWithLifecycle()
    val playback by vm.player.state.collectAsStateWithLifecycle()
    val waves by vm.waves.collectAsStateWithLifecycle()
    val analyzingIds by vm.analyzingIds.collectAsStateWithLifecycle()

    val unread = messages.count { it.unread && !it.archived }
    val urgent = messages.count { !it.archived && it.ai?.priority == "URGENT" }
    // 0 = Unread, 1 = All (inbox), 2 = Urgent (AI), 3 = Archived.
    var tab by rememberSaveable { mutableStateOf(if (unread > 0) 0 else 1) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }

    val baseList = when (tab) {
        0 -> messages.filter { !it.archived && (it.unread || it.id == expanded) }
        1 -> messages.filter { !it.archived }
        2 -> messages.filter { !it.archived && it.ai?.priority == "URGENT" }
        else -> messages.filter { it.archived }
    }
    val q = query.trim().lowercase()
    val list = if (q.isEmpty()) baseList else baseList.filter { m ->
        m.displayName.lowercase().contains(q) ||
            m.number.lowercase().contains(q) ||
            (m.ai?.transcript?.lowercase()?.contains(q) == true) ||
            (m.ai?.summary?.lowercase()?.contains(q) == true) ||
            (m.ai?.category?.lowercase()?.contains(q) == true)
    }
    val listState = rememberLazyListState()

    LaunchedEffect(openId, messages.size) {
        if (openId != null && messages.any { it.id == openId }) {
            tab = if (messages.first { it.id == openId }.archived) 3 else 0
            expanded = openId
            consumedOpen()
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 130.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Wordmark(size = 20)
                Spacer(Modifier.weight(1f))
                EngineIndicator(status, onEngineClick)
            }
        }
        item {
            val s by vm.settings.collectAsStateWithLifecycle()
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Ab.GlassCard)
                    .border(1.dp, Ab.OutlineSoft, RoundedCornerShape(16.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (unread > 0) "$unread UNHEARD" else "ALL CLEAR",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (unread > 0) Ab.Cyan else Ab.Mint,
                )
                Text(
                    if (s.callMode == "screen") "MODE · SCREEN" else "MODE · VOICEMAIL",
                    style = MaterialTheme.typography.labelSmall,
                    color = Ab.Ice.copy(alpha = 0.85f),
                )
                Text(
                    if (s.geminiApiKey.isNotBlank()) "AI · GEMINI" else "AI · LOCAL",
                    style = MaterialTheme.typography.labelSmall,
                    color = Ab.Amber,
                )
            }
        }
        if (messages.isNotEmpty()) {
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search callers, transcripts, categories…", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(Icons.Rounded.Search, null, tint = Ab.Muted, modifier = Modifier.size(19.dp)) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            Icon(
                                Icons.Rounded.Close, "Clear search", tint = Ab.Muted,
                                modifier = Modifier.size(18.dp).clickable { query = "" },
                            )
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(50),
                    textStyle = MaterialTheme.typography.bodyMedium,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Ab.Orange.copy(alpha = 0.6f),
                        unfocusedBorderColor = Ab.Outline.copy(alpha = 0.5f),
                        focusedContainerColor = Ab.Surface,
                        unfocusedContainerColor = Ab.Surface,
                        cursorColor = Ab.Orange,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        item {
            Segmented(
                listOf(
                    "Unread" to unread,
                    "All" to messages.count { !it.archived },
                    "Urgent" to urgent,
                    "Archive" to messages.count { it.archived },
                ),
                tab,
            ) { tab = it; expanded = null }
            Spacer(Modifier.height(4.dp))
        }
        if (list.isEmpty()) {
            item { EmptyState(tab, status.running, query.isNotBlank()) }
        } else {
            items(list, key = { it.id }) { m ->
                LaunchedEffect(m.id) { vm.loadWave(m) }
                MessageCard(
                    m = m,
                    expanded = expanded == m.id,
                    analyzing = analyzingIds.contains(m.id),
                    wave = waves[m.id],
                    playback = playback,
                    onClick = { expanded = if (expanded == m.id) null else m.id },
                    onPlay = { vm.play(m) },
                    onSeek = { if (playback.key == m.id) vm.player.seek(it) else { vm.play(m); vm.player.seek(it) } },
                    onSpeed = vm.player::cycleSpeed,
                    onCall = { vm.callBack(m) },
                    onArchive = { vm.archive(m, !m.archived); expanded = null },
                    onToggleRead = { vm.setUnread(m, !m.unread) },
                    onDelete = { vm.delete(m); expanded = null },
                    onAnalyze = { vm.analyzeVoicemail(m) },
                    onCopy = { label, text -> vm.copyText(label, text) },
                    onReply = { text -> vm.shareReplySms(m, text) },
                )
            }
        }
    }
}

@Composable
private fun EngineIndicator(status: EngineStatus, onClick: () -> Unit) {
    val (label, color) = when {
        !status.running -> "OFFLINE" to Ab.Red
        status.state == "ringing" -> "INCOMING" to Ab.Amber
        status.state == "screening" -> "SCREENING" to Ab.Cyan
        status.state == "picked_up" -> "LIVE CALL" to Ab.Mint
        status.state in setOf("answering", "greeting", "recording") -> "RECORDING" to Ab.Coral
        else -> "ONLINE" to Ab.Mint
    }
    StatusPill(label, color, pulsing = status.running, onClick = onClick)
}

@Composable
private fun Segmented(options: List<Pair<String, Int>>, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(Ab.Surface).border(1.dp, Ab.Outline.copy(0.6f), RoundedCornerShape(50)).padding(4.dp)
    ) {
        options.forEachIndexed { i, (label, count) ->
            val sel = i == selected
            Row(
                Modifier.weight(1f).clip(RoundedCornerShape(50))
                    .background(if (sel) Ab.Surface3 else Color.Transparent)
                    .clickable { onSelect(i) }.padding(vertical = 9.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = if (sel) Ab.Text else Ab.Muted, maxLines = 1)
                if (count > 0) {
                    Spacer(Modifier.width(4.dp))
                    Text("$count", style = MaterialTheme.typography.labelSmall, color = if (sel) Ab.Orange else Ab.Faint)
                }
            }
        }
    }
}

@Composable
private fun MessageCard(
    m: Voicemail,
    expanded: Boolean,
    analyzing: Boolean,
    wave: FloatArray?,
    playback: PlaybackState,
    onClick: () -> Unit,
    onPlay: () -> Unit,
    onSeek: (Float) -> Unit,
    onSpeed: () -> Unit,
    onCall: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
    onToggleRead: () -> Unit,
    onAnalyze: () -> Unit,
    onCopy: (String, String) -> Unit,
    onReply: (String) -> Unit,
) {
    val mine = playback.key == m.id
    val ai = m.ai
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(if (expanded) Ab.Surface2 else Ab.Surface)
            .border(
                1.dp,
                when {
                    expanded -> Ab.Orange.copy(alpha = 0.4f)
                    ai?.priority == "URGENT" -> Ab.Coral.copy(alpha = 0.45f)
                    else -> Ab.Outline.copy(0.5f)
                },
                RoundedCornerShape(24.dp),
            )
            .clickable(onClick = onClick)
            .animateContentSize(spring(stiffness = 500f))
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(m.name, m.number.ifBlank { m.id })
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        m.displayName, style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (m.unread) FontWeight.ExtraBold else FontWeight.SemiBold,
                        color = Ab.Text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (ai != null) AiPriorityChip(ai)
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    "${relative(m.receivedAt)} · ${formatDuration(m.durationMs)}",
                    style = MaterialTheme.typography.bodySmall, color = Ab.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (!expanded && ai?.summary?.isNotBlank() == true) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        ai.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = Ab.Text.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            if (m.unread) Box(Modifier.size(10.dp).clip(CircleShape).background(Ab.Beep))
            else if (!expanded && wave != null) Waveform(wave.sliceArray(0 until minOf(14, wave.size)), 0f, Modifier.width(48.dp), height = 22.dp)
        }
        AnimatedVisibility(expanded, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Column(Modifier.padding(top = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PlayButton(mine && playback.playing, 52.dp, onPlay)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Waveform(wave ?: FloatArray(0), if (mine) playback.progress else 0f, height = 40.dp, onSeek = onSeek)
                        Spacer(Modifier.height(6.dp))
                        Row {
                            Text(
                                formatDuration(if (mine) playback.positionMs else 0), style = MaterialTheme.typography.labelMedium, color = Ab.Muted,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(formatDuration(m.durationMs), style = MaterialTheme.typography.labelMedium, color = Ab.Faint)
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(Ab.Surface3).clickable(onClick = onSpeed).padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("${playback.speed.let { if (it % 1f == 0f) it.toInt().toString() else it.toString() }}×", style = MaterialTheme.typography.labelMedium, color = Ab.Text)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (m.unread) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(Ab.Beep))
                        Spacer(Modifier.width(6.dp))
                        Text("Unheard — stays here until you listen", style = MaterialTheme.typography.labelMedium, color = Ab.Amber)
                    } else {
                        Text("Listened", style = MaterialTheme.typography.labelMedium, color = Ab.Faint)
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        if (m.unread) "Mark listened" else "Mark unread",
                        style = MaterialTheme.typography.labelMedium, color = Ab.Muted,
                        modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onToggleRead).padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }

                // ---- AI intelligence panel
                Spacer(Modifier.height(12.dp))
                AiPanel(ai = ai, analyzing = analyzing, onAnalyze = onAnalyze, onCopy = onCopy, onReply = onReply)

                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Action(Icons.Rounded.Call, "Call back", Ab.Mint, Modifier.weight(1f), enabled = m.number.isNotBlank(), onClick = onCall)
                    Action(if (m.archived) Icons.Rounded.Unarchive else Icons.Rounded.Archive, if (m.archived) "Inbox" else "Archive", Ab.Text, Modifier.weight(1f), onClick = onArchive)
                    Action(Icons.Rounded.DeleteOutline, "Delete", Ab.Red, Modifier.weight(1f), onClick = onDelete)
                }
            }
        }
    }
}

@Composable
private fun AiPriorityChip(ai: AiInsight) {
    val (label, color) = when {
        ai.priority == "URGENT" -> "URGENT" to Ab.Red
        ai.priority == "SPAM" -> "SPAM" to Ab.Amber
        ai.isLikelySilence -> "Silence" to Ab.Muted
        else -> ai.category to Ab.Mint
    }
    Box(
        Modifier.clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1)
    }
}

@Composable
private fun AiPanel(
    ai: AiInsight?,
    analyzing: Boolean,
    onAnalyze: () -> Unit,
    onCopy: (String, String) -> Unit,
    onReply: (String) -> Unit,
) {
    if (ai == null) {
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Ab.Surface3.copy(alpha = 0.85f))
                .border(1.dp, Ab.Orange.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
                .clickable(enabled = !analyzing, onClick = onAnalyze)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (analyzing) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Ab.Amber)
                Spacer(Modifier.width(8.dp))
                Text("Analyzing with AI…", style = MaterialTheme.typography.labelLarge, color = Ab.Amber)
            } else {
                Icon(Icons.Rounded.AutoAwesome, null, tint = Ab.Amber, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(8.dp))
                Text("Transcribe & summarize with AI", style = MaterialTheme.typography.labelLarge, color = Ab.Text)
            }
        }
        return
    }

    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Ab.Surface)
            .border(1.dp, Ab.Outline.copy(0.6f), RoundedCornerShape(18.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = Ab.Amber, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
            Text("AI Summary · ${ai.engine}", style = MaterialTheme.typography.labelSmall, color = Ab.Amber, modifier = Modifier.weight(1f))
            Text(
                if (analyzing) "Refreshing…" else "Re-run",
                style = MaterialTheme.typography.labelSmall, color = Ab.Muted,
                modifier = Modifier.clip(RoundedCornerShape(50)).clickable(enabled = !analyzing, onClick = onAnalyze).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        if (ai.summary.isNotBlank()) {
            Text(ai.summary, style = MaterialTheme.typography.bodyMedium, color = Ab.Text)
        }
        if (ai.transcript.isNotBlank()) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Ab.Surface2).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("TRANSCRIPT", style = MaterialTheme.typography.labelSmall, color = Ab.Faint, modifier = Modifier.weight(1f))
                    Icon(
                        Icons.Rounded.ContentCopy, "Copy transcript", tint = Ab.Muted,
                        modifier = Modifier.size(15.dp).clickable { onCopy("Transcript", ai.transcript) },
                    )
                }
                Text("“${ai.transcript}”", style = MaterialTheme.typography.bodySmall, color = Ab.Muted)
            }
        }
        if (ai.actionItems.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("ACTION ITEMS", style = MaterialTheme.typography.labelSmall, color = Ab.Faint)
                ai.actionItems.forEach { item ->
                    Text("• $item", style = MaterialTheme.typography.bodySmall, color = Ab.Text.copy(alpha = 0.85f))
                }
            }
        }
        if (ai.suggestedReply.isNotBlank()) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Ab.Surface3).padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("SMART REPLY", style = MaterialTheme.typography.labelSmall, color = Ab.Mint)
                    Text(ai.suggestedReply, style = MaterialTheme.typography.bodySmall, color = Ab.Text)
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(Ab.Mint.copy(alpha = 0.16f))
                        .clickable { onReply(ai.suggestedReply) }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Sms, null, tint = Ab.Mint, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Send", style = MaterialTheme.typography.labelSmall, color = Ab.Mint)
                    }
                }
            }
        }
    }
}

@Composable
private fun Action(icon: ImageVector, label: String, tint: Color, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        modifier.clip(RoundedCornerShape(16.dp)).background(Ab.Surface3.copy(alpha = if (enabled) 1f else 0.4f))
            .clickable(enabled = enabled, onClick = onClick).padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint.copy(alpha = if (enabled) 1f else 0.4f), modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = tint.copy(alpha = if (enabled) 1f else 0.4f))
    }
}

@Composable
private fun EmptyState(tab: Int, running: Boolean, searching: Boolean) {
    val archived = tab == 3
    Column(Modifier.fillMaxWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Rings(size = 180.dp) {
            dev.afterbeep.ui.components.JarvisAvatar(size = 82.dp, showRing = false)
        }
        Spacer(Modifier.height(18.dp))
        Text(
            when {
                searching -> "No matching voicemails"
                tab == 0 -> "All caught up"
                tab == 2 -> "No urgent messages"
                archived -> "Nothing archived"
                else -> "No messages yet"
            },
            style = MaterialTheme.typography.titleLarge, color = Ab.Text,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            when {
                searching -> "Try another caller name, keyword, or category."
                archived -> "Messages you archive will rest here."
                tab == 0 -> "Every message has been listened to."
                tab == 2 -> "AI-flagged urgent voicemails will appear here."
                running -> "When you can't pick up, Unique's Voicemail answers,\nplays your greeting and keeps the message here."
                else -> "The engine is off — tap the status pill to start it."
            },
            style = MaterialTheme.typography.bodyMedium, color = Ab.Muted, textAlign = TextAlign.Center,
        )
    }
}

private fun relative(t: Long): String =
    DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()
