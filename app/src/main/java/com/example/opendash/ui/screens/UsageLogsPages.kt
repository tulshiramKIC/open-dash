package com.example.opendash.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.opendash.data.ApiUsage
import com.example.opendash.ui.OpenDashIcons
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.automirrored.outlined.Send
import com.example.opendash.ui.theme.AppFont
import com.example.opendash.ui.theme.Lime
import com.example.opendash.ui.theme.Ink
import androidx.compose.material3.Icon
import com.example.opendash.util.DebugLog

@Composable
private fun PageHeader(title: String, onBack: () -> Unit, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        RoundIcon(OpenDashIcons.ChevronLeft, "Back", onClick = onBack)
        Spacer(Modifier.width(12.dp))
        Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 28.sp, fontWeight = FontWeight.Bold,
            fontFamily = AppFont, letterSpacing = (-0.5).sp, modifier = Modifier.weight(1f))
        trailing()
    }
}

@Composable
private fun Pill(label: String, on: Boolean, onClick: () -> Unit) {
    Text(label, color = if (on) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
        fontSize = 13.sp, fontWeight = FontWeight.Medium, fontFamily = AppFont,
        modifier = Modifier.clip(CircleShape)
            .background(if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp))
}

// ── Usage ───────────────────────────────────────────────────────────────────

private data class Meter(val key: String, val provider: String, val label: String, val note: String? = null)
private val METERS = listOf(
    Meter(ApiUsage.GOOGLE_TILES, "Google", "Map tiles (backup only)",
        "Only used as a fallback if Google blocks the free map images. Normally stays at 0"),
    Meter(ApiUsage.GOOGLE_ROUTES, "Google", "Routes"),
    Meter(ApiUsage.GOOGLE_PLACES, "Google", "Place searches"),
    Meter(ApiUsage.MAPBOX, "Mapbox", "Routes"),
)
private val METER_COLORS = mapOf(
    ApiUsage.GOOGLE_TILES to Color(0xFF4285F4), ApiUsage.GOOGLE_ROUTES to Color(0xFF34A853),
    ApiUsage.GOOGLE_PLACES to Color(0xFFFBBC04), ApiUsage.MAPBOX to Color(0xFF9C6ADE),
)

/** What the user's own keys used this month: per-counter bars vs the free amount + a daily chart. */
@Composable
internal fun UsagePage(provider: String, onBack: () -> Unit) {
    val meters = METERS.filter { it.provider == provider }
    val counts by ApiUsage.counts.collectAsState()
    val daily by ApiUsage.daily.collectAsState()
    val cal = remember { java.util.Calendar.getInstance() }
    val today = cal.get(java.util.Calendar.DAY_OF_MONTH)
    val daysInMonth = cal.getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
    val monthName = remember { java.text.SimpleDateFormat("MMMM", java.util.Locale.getDefault()).format(cal.time) }
    val resetOn = remember {
        (cal.clone() as java.util.Calendar).apply { add(java.util.Calendar.MONTH, 1); set(java.util.Calendar.DAY_OF_MONTH, 1) }
            .let { java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(it.time) }
    }
    var filter by remember { mutableStateOf<String?>(null) }   // null = all counters
    var picked by remember { mutableStateOf(today) }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState())
            .statusBarsPadding().padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 190.dp),
    ) {
        PageHeader("$provider usage", onBack)
        Text("$monthName · counts restart on $resetOn", color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.5.sp, fontFamily = AppFont, modifier = Modifier.padding(top = 6.dp, start = 4.dp))

        // Bars per counter, against the free monthly amount.
        Spacer(Modifier.height(16.dp))
        run {
            Column(Modifier.fillMaxWidth().padding(bottom = 14.dp).clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp)) {
                meters.forEachIndexed { i, m ->
                    if (i > 0) Spacer(Modifier.height(14.dp))
                    val used = counts[m.key] ?: 0
                    val free = ApiUsage.FREE[m.key] ?: 1
                    val frac = (used.toFloat() / free).coerceIn(0f, 1f)
                    val col = METER_COLORS[m.key] ?: MaterialTheme.colorScheme.primary
                    val selected = filter == m.key
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable { filter = if (selected) null else m.key }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(col))
                            Spacer(Modifier.width(8.dp))
                            Text(m.label, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, fontFamily = AppFont,
                                modifier = Modifier.weight(1f))
                            Text("%,d / %,d".format(used, free), color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 13.sp, fontFamily = AppFont)
                        }
                        m.note?.let {
                            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
                                lineHeight = 16.sp, fontFamily = AppFont, modifier = Modifier.padding(top = 2.dp, start = 18.dp))
                        }
                        Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(8.dp).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                            Box(Modifier.fillMaxWidth(frac).fillMaxHeight().clip(CircleShape)
                                .background(if (used > free) Color(0xFFD64545) else col))
                        }
                        val over = used - free
                        val price = ApiUsage.PRICE_PER_1000[m.key]
                        val paused = ApiUsage.blocked(m.key)
                        Text(when {
                                paused -> "Paused: free amount used. Back on $resetOn (Stop at free limit is on)"
                                over > 0 && price != null -> "Over the free amount: about $%.2f so far".format(over / 1000.0 * price)
                                over > 0 -> "Over the free amount: billed by $provider"
                                else -> "%.1f%% of the free monthly amount".format(used * 100f / free)
                            }, color = if (over > 0 || paused) Color(0xFFD64545) else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp, fontFamily = AppFont, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }

        // Daily chart; tap a bar for that day's numbers. Tap a meter above to chart only it.
        FieldLabel(if (filter == null) "Day by day" else "Day by day · ${METERS.first { it.key == filter }.label.lowercase()}")
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp)) {
            val keys = filter?.let { listOf(it) } ?: meters.map { it.key }
            val totals = (1..daysInMonth).map { d -> keys.sumOf { daily[d]?.get(it) ?: 0 } }
            val maxV = (totals.maxOrNull() ?: 0).coerceAtLeast(1)
            val track = MaterialTheme.colorScheme.surfaceContainerHighest
            val pickColor = MaterialTheme.colorScheme.onSurface
            Canvas(Modifier.fillMaxWidth().height(140.dp).pointerInput(daysInMonth) {
                detectTapGestures { o -> picked = ((o.x / size.width) * daysInMonth).toInt().coerceIn(0, daysInMonth - 1) + 1 }
            }) {
                val slot = size.width / daysInMonth
                val bw = slot * 0.62f
                for (d in 1..daysInMonth) {
                    val x = (d - 1) * slot + (slot - bw) / 2
                    drawRoundRect(track, Offset(x, 0f), Size(bw, size.height), CornerRadius(bw / 2))
                    // Stack each counter's share of that day.
                    var top = size.height
                    for (k in keys) {
                        val v = daily[d]?.get(k) ?: 0
                        if (v == 0) continue
                        val h = size.height * v / maxV
                        top -= h
                        drawRoundRect(METER_COLORS[k] ?: pickColor, Offset(x, top), Size(bw, h), CornerRadius(bw / 2))
                    }
                    if (d == picked) drawRoundRect(pickColor, Offset(x - 2f, -2f), Size(bw + 4f, size.height + 4f),
                        CornerRadius(bw / 2), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3f))
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Text("1", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, fontFamily = AppFont, modifier = Modifier.weight(1f))
                Text("$daysInMonth", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, fontFamily = AppFont)
            }
            Spacer(Modifier.height(10.dp))
            Text("$picked $monthName" + if (picked == today) " (today)" else "", color = MaterialTheme.colorScheme.onSurface,
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
            val dayMap = daily[picked].orEmpty()
            if (keys.all { (dayMap[it] ?: 0) == 0 })
                Text("Nothing used", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, fontFamily = AppFont,
                    modifier = Modifier.padding(top = 4.dp))
            else keys.forEach { k ->
                val v = dayMap[k] ?: 0
                if (v > 0) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(METER_COLORS[k] ?: pickColor))
                    Spacer(Modifier.width(8.dp))
                    val m = METERS.first { it.key == k }
                    Text(m.label, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.5.sp,
                        fontFamily = AppFont, modifier = Modifier.weight(1f))
                    Text("%,d".format(v), color = MaterialTheme.colorScheme.onSurface, fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
                }
            }
        }
        Text("Counted on this phone only. Free amounts are approximate; your " +
            (if (provider == "Google") "Google Cloud" else "Mapbox") + " billing page has the real numbers.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 17.sp, fontFamily = AppFont,
            modifier = Modifier.padding(top = 12.dp, start = 4.dp, end = 4.dp))
    }
}

// ── Logs ────────────────────────────────────────────────────────────────────

/** Recent app log (in memory), newest first. Copy or share it with a bug report. */
@Composable
internal fun LogsPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val version by DebugLog.version.collectAsState()
    var problemsOnly by remember { mutableStateOf(false) }
    val fmt = remember { java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US) }
    val lines = remember(version, problemsOnly) {
        DebugLog.lines().asReversed().filter { !problemsOnly || it.level == 'W' || it.level == 'E' }
    }
    fun asText() = buildString {
        append("OpenDash ${com.example.opendash.BuildConfig.VERSION_NAME} · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE}\n")
        append(com.example.opendash.data.DashFirmware.summary() + "\n\n")
        // Decrypted bike identity (VIN, serial, part no.) never leaves the phone via Copy.
        DebugLog.lines().filterNot { it.msg.contains("TELEMETRY 0F") }
            .forEach { append("${fmt.format(java.util.Date(it.time))} ${it.level} ${it.tag}: ${it.msg}\n") }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding()
        .padding(horizontal = 16.dp).padding(top = 12.dp)) {
        PageHeader("Logs", onBack)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp, bottom = 10.dp)) {
            Pill("All", !problemsOnly) { problemsOnly = false }
            Pill("Problems", problemsOnly) { problemsOnly = true }
            Spacer(Modifier.weight(1f))
            RoundIcon(Icons.Outlined.ContentCopy, "Copy log") {
                val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("OpenDash log", asText()))
                android.widget.Toast.makeText(ctx, "Log copied", android.widget.Toast.LENGTH_SHORT).show()
            }
            RoundIcon(OpenDashIcons.Trash, "Clear log") { DebugLog.clear() }
        }
        if (lines.isEmpty()) {
            Text(if (problemsOnly) "No warnings or errors." else "Nothing logged yet.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, fontFamily = AppFont,
                modifier = Modifier.padding(top = 24.dp).align(Alignment.CenterHorizontally))
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(bottom = 12.dp)) {
            items(lines) { l ->
                val col = when (l.level) {
                    'E' -> Color(0xFFD64545); 'W' -> Color(0xFFE0A100)
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(fmt.format(java.util.Date(l.time)), color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        Spacer(Modifier.width(8.dp))
                        Text("${l.level} ${l.tag}", color = col, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace)
                    }
                    Text(l.msg, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.5.sp, lineHeight = 17.sp,
                        fontFamily = FontFamily.Monospace)
                }
            }
        }
        // Always-visible prompt: the main reason anyone opens this page is a connection problem.
        Row(verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(top = 8.dp, bottom = 12.dp)
                .clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Can't connect to your bike?", color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
                Text("Send these logs to the developer", color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp, fontFamily = AppFont)
            }
            // Straight to the form: copies the report, opens Google Forms.
            Box(contentAlignment = Alignment.Center,
                modifier = Modifier.size(48.dp).clip(RoundedCornerShape(50)).background(Lime)
                    .clickable { com.example.opendash.data.ConnectionReports.send(ctx) }) {
                Icon(Icons.AutoMirrored.Outlined.Send, "Send logs to the developer", tint = Ink, modifier = Modifier.size(22.dp))
            }
        }
    }
}
