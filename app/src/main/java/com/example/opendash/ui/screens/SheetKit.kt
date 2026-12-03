package com.example.opendash.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.opendash.ui.OpenDashIcons
import androidx.compose.foundation.gestures.draggable
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.animation.core.animateFloat
import kotlinx.coroutines.launch
import com.example.opendash.ui.theme.*
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.Dialog
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/*
 * Shared sheet / form pieces for the redesigned screens (Expenses, Garage): one look for
 * segmented controls, round icon buttons, pill buttons, the lime-circle action pill and
 * single-line inputs with labels above.
 */

@Composable
internal fun Segmented(
    options: List<String>,
    selected: Int,
    track: Color = MaterialTheme.colorScheme.surfaceContainer,
    /** Options shown dimmed; tapping one calls [onLocked] instead of selecting it. */
    locked: Set<Int> = emptySet(),
    onLocked: (Int) -> Unit = {},
    onSelect: (Int) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(CircleShape).background(track).padding(4.dp),
    ) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.weight(1f).clip(CircleShape)
                    .background(if (on) Ink else Color.Transparent)
                    .clickable { if (i in locked) onLocked(i) else onSelect(i) }
                    .alpha(if (i in locked) 0.4f else 1f)
                    .padding(vertical = 10.dp),
            ) {
                Text(label, color = if (on) OnInk else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.5.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, fontFamily = AppFont)
            }
        }
    }
}

@Composable
internal fun RoundIcon(icon: ImageVector, desc: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(enabled = enabled, onClick = onClick).alpha(if (enabled) 1f else 0.3f),
    ) { Icon(icon, desc, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp)) }
}

/** Dark mode: ink pills sit on near-black sheets and lose their shape — add a hairline edge. */
@Composable
internal fun Modifier.inkEdge(): Modifier =
    if (LocalIsDark.current) this.border(1.dp, OnInk.copy(alpha = 0.18f), CircleShape) else this

@Composable
internal fun PillButton(label: String, modifier: Modifier, dark: Boolean, textColor: Color? = null, enabled: Boolean = true, onClick: () -> Unit) {
    // Plain colours for both states (no alpha layer): the fill must always paint.
    val bg = if (dark) Ink else MaterialTheme.colorScheme.surfaceContainerHighest
    val fg = textColor ?: if (dark) OnInk else MaterialTheme.colorScheme.onSurface
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(CircleShape)
            .then(if (dark) Modifier.inkEdge() else Modifier)
            .background(if (enabled) bg else bg.copy(alpha = 0.35f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 14.dp),
    ) {
        Text(label, color = if (enabled) fg else fg.copy(alpha = 0.6f), fontSize = 14.5.sp,
            fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
    }
}

@Composable
internal fun FieldLabel(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.5.sp, fontWeight = FontWeight.Medium,
        fontFamily = AppFont, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
}

/** Single-line input: label sits above (FieldLabel), so long labels never wrap the box. */
@Composable
internal fun InputBox(value: String, onChange: (String) -> Unit, placeholder: String, keyboard: KeyboardType = KeyboardType.Text) {
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        textStyle = TextStyle(fontSize = 15.sp, fontFamily = AppFont, color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
        modifier = Modifier.fillMaxWidth(),
        decorationBox = { inner ->
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(horizontal = 14.dp, vertical = 14.dp),
            ) {
                if (value.isEmpty()) Text(placeholder, fontSize = 15.sp, fontFamily = AppFont, color = MaterialTheme.colorScheme.outline, maxLines = 1)
                inner()
            }
        },
    )
}

/** Primary action: ink pill with a lime circle at the end (Home "Connect dash", "Add expense"). */
@Composable
internal fun LimePill(
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    fill: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.clip(CircleShape).inkEdge().background(Ink).clickable(onClick = onClick)
            .padding(start = if (fill) 22.dp else 18.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
    ) {
        Text(label, color = OnInk, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont,
            modifier = if (fill) Modifier.weight(1f) else Modifier)
        if (!fill) Spacer(Modifier.width(12.dp))
        Box(Modifier.size(40.dp).clip(CircleShape).background(Lime), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Ink, modifier = Modifier.size(18.dp))
        }
    }
}

private val calFmtMonthYear = SimpleDateFormat("MMMM yyyy", Locale.getDefault())

private fun calMonthStart(cal: Calendar): Calendar = (cal.clone() as Calendar).apply {
    set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}

/** Custom month calendar. Past-only by default (expenses); [allowFuture] for expiry dates. */
@Composable
internal fun CalendarDialog(initial: Calendar, onPick: (Calendar) -> Unit, onDismiss: () -> Unit, allowFuture: Boolean = false) {
    var month by remember { mutableStateOf(calMonthStart(initial)) }
    var picked by remember { mutableStateOf(initial.clone() as Calendar) }
    val today = Calendar.getInstance()
    val canNext = allowFuture || calMonthStart(month).before(calMonthStart(today))
    val weekdays = remember {
        val f = SimpleDateFormat("EEEEE", Locale.getDefault())
        val c = Calendar.getInstance().apply { set(Calendar.DAY_OF_WEEK, firstDayOfWeek) }
        (0..6).map { f.format(c.time).also { c.add(Calendar.DAY_OF_WEEK, 1) } }
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow).padding(18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RoundIcon(OpenDashIcons.ChevronLeft, "Previous month") { month = (month.clone() as Calendar).apply { add(Calendar.MONTH, -1) } }
                Text(calFmtMonthYear.format(month.time), color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold, fontFamily = AppFont, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                RoundIcon(OpenDashIcons.ChevronRight, "Next month", enabled = canNext) { month = (month.clone() as Calendar).apply { add(Calendar.MONTH, 1) } }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth()) {
                weekdays.forEach {
                    Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontFamily = AppFont,
                        textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(6.dp))
            val lead = (month.get(Calendar.DAY_OF_WEEK) - month.firstDayOfWeek + 7) % 7
            val days = month.getActualMaximum(Calendar.DAY_OF_MONTH)
            val cells = (List(lead) { 0 } + (1..days)).chunked(7)
            cells.forEach { week ->
                Row(Modifier.fillMaxWidth()) {
                    (0 until 7).forEach { i ->
                        val d = week.getOrNull(i) ?: 0
                        Box(Modifier.weight(1f).aspectRatio(1f).padding(2.dp), contentAlignment = Alignment.Center) {
                            if (d > 0) {
                                val cell = (month.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, d) }
                                val future = !allowFuture && cell.after(today)
                                val isPicked = cell.get(Calendar.YEAR) == picked.get(Calendar.YEAR) &&
                                    cell.get(Calendar.DAY_OF_YEAR) == picked.get(Calendar.DAY_OF_YEAR)
                                val isToday = cell.get(Calendar.YEAR) == today.get(Calendar.YEAR) &&
                                    cell.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.fillMaxSize().clip(CircleShape)
                                        .background(if (isPicked) Ink else Color.Transparent)
                                        .then(if (isToday && !isPicked) Modifier.border(1.dp, MaterialTheme.colorScheme.outline, CircleShape) else Modifier)
                                        .clickable(enabled = !future) { picked = cell },
                                ) {
                                    Text("$d", fontSize = 14.sp, fontFamily = AppFont,
                                        fontWeight = if (isPicked || isToday) FontWeight.SemiBold else FontWeight.Normal,
                                        color = when {
                                            isPicked -> OnInk
                                            future -> MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                                            else -> MaterialTheme.colorScheme.onSurface
                                        })
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("Today", Modifier.weight(1f), dark = false) { onPick(Calendar.getInstance()) }
                PillButton("Done", Modifier.weight(1f), dark = true) { onPick(picked) }
            }
        }
    }
}

/** App switch: ink track with a lime thumb when on, grey track with a white thumb when off. */
@Composable
internal fun OdSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    Box(
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
        modifier = Modifier.size(width = 50.dp, height = 30.dp).clip(CircleShape)
            .background(if (on) Ink else MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable { onChange(!on) }.padding(3.dp),
    ) {
        Box(Modifier.size(24.dp).clip(CircleShape).background(if (on) Lime else Color.White))
    }
}

/**
 * "Launch" slider. Road markings scroll under the knob, faster the further you slide (throttle);
 * rev haptics at 25/50/75%. Release past 85%: the knob shoots off the edge with a lime light
 * trail, the track flashes lime with "Let's ride", then [onComplete]. Early release rolls back.
 */
@Composable
internal fun SwipeToStart(label: String, icon: ImageVector, modifier: Modifier = Modifier, onComplete: () -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val offset = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
    val flash = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
    var trackW by androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var launched by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var roadPhase by androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var revStep by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    // Sparks: x, y, vx, vy, life (1..0). Plain floats in a list updated each frame.
    val sparks = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateListOf<FloatArray>() }
    var shake by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var tick by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val knob = 34.dp
    val pad = 3.dp
    val knobPx = with(density) { knob.toPx() }
    val padPx = with(density) { pad.toPx() }
    val dashPx = with(density) { 14.dp.toPx() }
    val gapPx = with(density) { 12.dp.toPx() }
    val maxX = (trackW - knobPx - padPx * 2).coerceAtLeast(1f)
    val frac = (offset.value / maxX).coerceIn(0f, 1f)

    // Road scroll: speed follows the throttle (slide position); full speed on launch.
    val fracState = androidx.compose.runtime.rememberUpdatedState(frac)
    val launchedState = androidx.compose.runtime.rememberUpdatedState(launched)
    val knobXState = androidx.compose.runtime.rememberUpdatedState(padPx + offset.value)
    var trackH by androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val heightState = androidx.compose.runtime.rememberUpdatedState(trackH)
    val speedState = androidx.compose.runtime.rememberUpdatedState(if (launched) 2200f else 40f + 1100f * frac * frac)
    androidx.compose.runtime.LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            androidx.compose.runtime.withFrameNanos { t ->
                if (last != 0L) {
                    val dt = ((t - last) / 1e9f).coerceAtMost(0.05f)
                    val f = fracState.value
                    roadPhase = (roadPhase + speedState.value * dt) % (dashPx + gapPx)
                    // Emit sparks from the knob's back edge, more with throttle.
                    val rate = if (launchedState.value) 0 else (f * f * 90f * dt * 10f).toInt() + if (f > 0.15f && kotlin.random.Random.nextFloat() < f) 1 else 0
                    repeat(rate.coerceAtMost(4)) {
                        sparks += floatArrayOf(knobXState.value, heightState.value / 2 + (kotlin.random.Random.nextFloat() - 0.5f) * knobPx * 0.7f,
                            -(180f + 900f * f) * (0.6f + kotlin.random.Random.nextFloat() * 0.6f), (kotlin.random.Random.nextFloat() - 0.5f) * 120f, 1f)
                    }
                    val it = sparks.listIterator()
                    while (it.hasNext()) {
                        val sp = it.next()
                        sp[0] += sp[2] * dt; sp[1] += sp[3] * dt; sp[4] -= dt * 1.8f
                        if (sp[4] <= 0f) it.remove()
                    }
                    // Engine shake past half throttle.
                    shake = if (f > 0.5f && !launchedState.value) {
                        val a = (f - 0.5f) * 2f * 2.5f * density.density
                        androidx.compose.ui.geometry.Offset((kotlin.random.Random.nextFloat() - 0.5f) * a, (kotlin.random.Random.nextFloat() - 0.5f) * a)
                    } else androidx.compose.ui.geometry.Offset.Zero
                    tick++
                }
                last = t
            }
        }
    }
    // Rev haptics as the throttle opens.
    androidx.compose.runtime.LaunchedEffect(frac >= 0.25f, frac >= 0.5f, frac >= 0.75f) {
        val step = when { frac >= 0.75f -> 3; frac >= 0.5f -> 2; frac >= 0.25f -> 1; else -> 0 }
        if (step > revStep && !launched) haptic.performHapticFeedback(
            if (step == 3) androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress
            else androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
        revStep = step
    }

    Box(
        modifier.fillMaxWidth().height(knob + pad * 2).clip(CircleShape).background(Ink)
            // Dark mode: the ink track melts into the dark sheet — give it a hairline edge.
            .inkEdge()
            .onSizeChanged { trackW = it.width.toFloat(); trackH = it.height.toFloat() }
            .border(1.5.dp, Lime.copy(alpha = 0.7f * frac * frac), CircleShape),
    ) {
        androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
            val cy = size.height / 2
            // Road centre line, moving left = we're moving right.
            val dash = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(dashPx, gapPx), roadPhase)
            if (frac > 0.01f || launched) drawLine(OnInk.copy(alpha = (0.5f * frac).coerceAtLeast(if (launched) 0.5f else 0f)), androidx.compose.ui.geometry.Offset(knobPx * 0.5f, cy),
                androidx.compose.ui.geometry.Offset(size.width - knobPx * 0.5f, cy), strokeWidth = 3f,
                cap = androidx.compose.ui.graphics.StrokeCap.Round, pathEffect = dash)
            // Light trail behind the knob.
            val end = (padPx + offset.value + knobPx / 2).coerceAtMost(size.width)
            if (frac > 0.01f || launched) drawRect(
                brush = androidx.compose.ui.graphics.Brush.horizontalGradient(
                    0f to Lime.copy(alpha = 0f), 1f to Lime.copy(alpha = 0.6f), startX = end * 0.25f, endX = end),
                size = androidx.compose.ui.geometry.Size(end, size.height),
            )
            @Suppress("UNUSED_EXPRESSION") tick
            sparks.forEach { sp ->
                drawLine(Lime.copy(alpha = sp[4].coerceIn(0f, 1f)), androidx.compose.ui.geometry.Offset(sp[0], sp[1]),
                    androidx.compose.ui.geometry.Offset(sp[0] - sp[2] * 0.02f, sp[1] - sp[3] * 0.02f), strokeWidth = 2.5f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round)
            }
            if (flash.value > 0f) drawRect(Lime.copy(alpha = flash.value))
        }
        // "km/h" waits at the finish line; the number rides in the knob.
        Text(label, color = OnInk.copy(alpha = (1f - frac * 25f).coerceIn(0f, 1f) * (1f - flash.value)), fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold, fontFamily = AppFont, modifier = Modifier.align(Alignment.Center).padding(start = knob))
        if (flash.value > 0.05f) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.align(Alignment.Center)) {
            Icon(OpenDashIcons.Flag, null, tint = Ink.copy(alpha = flash.value), modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Let's ride", color = Ink.copy(alpha = flash.value), fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = AppFont)
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .padding(pad)
                .offset { androidx.compose.ui.unit.IntOffset((offset.value + shake.x).toInt(), shake.y.toInt()) }
                .size(knob).clip(CircleShape).background(Lime)
                .draggable(
                    orientation = androidx.compose.foundation.gestures.Orientation.Horizontal,
                    enabled = !launched,
                    state = androidx.compose.foundation.gestures.rememberDraggableState { d ->
                        scope.launch { offset.snapTo((offset.value + d).coerceIn(0f, maxX)) }
                    },
                    onDragStopped = {
                        if (offset.value > maxX * 0.85f) {
                            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                            repeat(36) {
                                val ang = (kotlin.random.Random.nextFloat() - 0.5f) * 2.6f
                                val sp = 400f + kotlin.random.Random.nextFloat() * 900f
                                sparks += floatArrayOf(padPx + offset.value + knobPx / 2, trackH / 2,
                                    -kotlin.math.cos(ang) * sp, kotlin.math.sin(ang) * sp * 0.5f, 1f)
                            }
                            scope.launch {
                                launched = true
                                // Shoot off the edge, flash lime, then hand over.
                                launch { offset.animateTo(trackW + knobPx, androidx.compose.animation.core.tween(280, easing = androidx.compose.animation.core.FastOutLinearInEasing)) }
                                flash.animateTo(1f, androidx.compose.animation.core.tween(260))
                                onComplete()
                                kotlinx.coroutines.delay(1400)
                                flash.snapTo(0f); offset.snapTo(0f); revStep = 0
                                launched = false
                            }
                        } else scope.launch {
                            revStep = 0
                            offset.animateTo(0f, androidx.compose.animation.core.spring(dampingRatio = 0.6f, stiffness = 300f))
                        }
                    },
                ),
        ) {
            Icon(icon, null, tint = Ink, modifier = Modifier.size(17.dp))
        }
    }
}

/** Yes/no (or info) bottom sheet in the app's sheet style — replaces Material AlertDialogs. */
@Composable
internal fun ConfirmSheet(
    title: String,
    body: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    cancel: String? = "Cancel",
    danger: Boolean = false,
) {
    OSheet(onDismiss) {
        OSheetHead(title, body, onDismiss)
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (cancel != null) PillButton(cancel, Modifier.weight(1f), dark = false, onClick = onDismiss)
            PillButton(confirm, Modifier.weight(1f), dark = !danger, textColor = if (danger) Color(0xFFD64545) else null, onClick = onConfirm)
        }
    }
}

/** Small outlined "i" button that opens an explanation sheet. 32 dp touch target, 22 dp ring. */
@Composable
internal fun InfoDot(onClick: () -> Unit) {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(32.dp).clip(CircleShape).clickable(onClick = onClick)) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(22.dp)
            .border(1.5.dp, MaterialTheme.colorScheme.onSurfaceVariant, CircleShape)) {
            Text("i", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
                fontWeight = FontWeight.Bold, fontFamily = AppFont)
        }
    }
}
