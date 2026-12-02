package com.example.opendash.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.em
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.opendash.data.CurrencySettings
import com.example.opendash.data.Expense
import com.example.opendash.data.FuelFillup
import com.example.opendash.data.OpenDashCurrency
import com.example.opendash.data.formatCurrencyAmount
import com.example.opendash.ui.OpenDashIcons
import com.example.opendash.ui.theme.*
import com.example.opendash.viewmodel.FuelRow
import com.example.opendash.viewmodel.GarageViewModel
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/*
 * Expenses: period picker (Month / Year / All / Trips, with a ‹ month › stepper), a dark
 * total card with change vs the previous period and a stacked 6-month chart, fuel and
 * mileage tiles, a tappable category breakdown that filters the list, and transactions
 * grouped by day. "Add" opens a bottom sheet with a custom category dropdown and a
 * custom calendar.
 */

// ── Categories ──────────────────────────────────────────────────────────────

private data class Cat(val name: String, val icon: ImageVector, val color: Color)

private val CATS = listOf(
    Cat("Fuel", OpenDashIcons.Fuel, Color(0xFFF59E0B)),
    Cat("Service", OpenDashIcons.Wrench, Color(0xFF3B82F6)),
    Cat("Repairs", OpenDashIcons.Engine, Color(0xFFEF4444)),
    Cat("Insurance", OpenDashIcons.ShieldCheck, Color(0xFF8B5CF6)),
    Cat("PUC", OpenDashIcons.FileText, Color(0xFF14B8A6)),
    Cat("Gear", OpenDashIcons.Person, Color(0xFFEC4899)),
    Cat("Accessories", OpenDashIcons.Zap, Color(0xFF06B6D4)),
    Cat("Tolls", OpenDashIcons.Road, Color(0xFF84A93C)),
    Cat("Parking", OpenDashIcons.Pin, Color(0xFF64748B)),
    Cat("Food", OpenDashIcons.Receipt, Color(0xFFF97316)),
    Cat("Stay", OpenDashIcons.Moon, Color(0xFF10B981)),
    Cat("Others", OpenDashIcons.Wallet, Color(0xFF9CA3AF)),
)

/** Old entries used "Riding Gear" / "Transport"; show them under today's names. */
private fun canonical(raw: String): String = when (raw) {
    "Riding Gear" -> "Gear"
    "Transport" -> "Others"
    else -> if (CATS.any { it.name == raw }) raw else "Others"
}

private fun cat(name: String): Cat = CATS.first { it.name == canonical(name) }

// ── Periods ─────────────────────────────────────────────────────────────────

private enum class Mode(val label: String) { MONTH("Month"), YEAR("Year"), ALL("All"), TRIPS("Trips") }

private fun monthStart(cal: Calendar): Calendar = (cal.clone() as Calendar).apply {
    set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}

private fun yearStart(cal: Calendar): Calendar = monthStart(cal).apply { set(Calendar.MONTH, Calendar.JANUARY) }

/** [start, end) for a period, or null for "everything". */
private fun range(mode: Mode, anchor: Calendar): LongRange? = when (mode) {
    Mode.MONTH -> monthStart(anchor).let { s ->
        s.timeInMillis until (s.clone() as Calendar).apply { add(Calendar.MONTH, 1) }.timeInMillis
    }
    Mode.YEAR -> yearStart(anchor).let { s ->
        s.timeInMillis until (s.clone() as Calendar).apply { add(Calendar.YEAR, 1) }.timeInMillis
    }
    else -> null
}

private fun shifted(anchor: Calendar, mode: Mode, by: Int): Calendar = (anchor.clone() as Calendar).apply {
    add(if (mode == Mode.YEAR) Calendar.YEAR else Calendar.MONTH, by)
}

private val fmtMonthYear = SimpleDateFormat("MMMM yyyy", Locale.getDefault())
private val fmtMonth = SimpleDateFormat("MMMM", Locale.getDefault())
private val fmtMonthShort = SimpleDateFormat("MMM", Locale.getDefault())
private val fmtYear = SimpleDateFormat("yyyy", Locale.getDefault())
private val fmtDayHeader = SimpleDateFormat("EEE, d MMM", Locale.getDefault())
private val fmtDateField = SimpleDateFormat("EEE, d MMM yyyy", Locale.getDefault())

// ── Screen ──────────────────────────────────────────────────────────────────

@Composable
fun ExpensesScreen(vm: GarageViewModel = viewModel()) {
    val ui by vm.ui.collectAsState()
    val ctx = LocalContext.current
    remember(ctx) { CurrencySettings.init(ctx); true }
    val currency by CurrencySettings.currency.collectAsState()

    var mode by remember { mutableStateOf(Mode.MONTH) }
    var anchor by remember { mutableStateOf(Calendar.getInstance()) }
    var trip by remember { mutableStateOf<String?>(null) }
    var catFilter by remember { mutableStateOf<String?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<Expense?>(null) }

    val now = remember { Calendar.getInstance() }
    val trips = remember(ui.expenses) {
        ui.expenses.filter { it.trip.isNotBlank() }
            .groupBy { it.trip }
            .map { (name, list) -> Triple(name, list.sumOf { it.amount }, list.maxOf { it.dateMs }) }
            .sortedByDescending { it.third }
    }

    val r = range(mode, anchor)
    val inPeriod = remember(ui.expenses, mode, anchor, trip) {
        when (mode) {
            Mode.TRIPS -> if (trip == null) emptyList() else ui.expenses.filter { it.trip == trip }
            else -> ui.expenses.filter { r == null || it.dateMs in r }
        }
    }
    val total = inPeriod.sumOf { it.amount }
    val shown = inPeriod
        .filter { catFilter == null || canonical(it.category) == catFilter }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .padding(horizontal = 16.dp)
                // Room for dock (~100dp) + floating Add pill (~60dp) so the last row scrolls clear of both.
                .padding(top = 12.dp, bottom = 190.dp),
        ) {
            // Header: title + active bike
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                Text(
                    "Expenses", color = MaterialTheme.colorScheme.onSurface, fontSize = 30.sp,
                    fontWeight = FontWeight.Bold, fontFamily = AppFont, letterSpacing = (-0.6).sp,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Icon(OpenDashIcons.Motor, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(ui.activeVehicleName, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium, fontFamily = AppFont, maxLines = 1)
                }
            }

            Spacer(Modifier.height(16.dp))
            Segmented(Mode.entries.map { it.label }, Mode.entries.indexOf(mode)) {
                mode = Mode.entries[it]; catFilter = null
                if (mode == Mode.TRIPS && trip == null) trip = trips.firstOrNull()?.first
            }

            Spacer(Modifier.height(12.dp))
            when (mode) {
                Mode.MONTH, Mode.YEAR -> {
                    val canNext = if (mode == Mode.YEAR) anchor.get(Calendar.YEAR) < now.get(Calendar.YEAR)
                    else monthStart(anchor).before(monthStart(now))
                    Stepper(
                        label = if (mode == Mode.YEAR) fmtYear.format(anchor.time) else fmtMonthYear.format(anchor.time),
                        canNext = canNext,
                        onPrev = { anchor = shifted(anchor, mode, -1); catFilter = null },
                        onNext = { anchor = shifted(anchor, mode, 1); catFilter = null },
                    )
                }
                Mode.TRIPS -> TripChips(trips.map { it.first }, trip) { trip = it; catFilter = null }
                Mode.ALL -> {}
            }

            // Total card
            Spacer(Modifier.height(12.dp))
            val title = when (mode) {
                Mode.MONTH -> "Spent in ${fmtMonth.format(anchor.time)}"
                Mode.YEAR -> "Spent in ${fmtYear.format(anchor.time)}"
                Mode.ALL -> "Spent in total"
                Mode.TRIPS -> trip?.let { "Spent on $it" } ?: "Trips"
            }
            val delta: String? = if (mode == Mode.MONTH || mode == Mode.YEAR) {
                val prevAnchor = shifted(anchor, mode, -1)
                val pr = range(mode, prevAnchor)!!
                val prev = ui.expenses.filter { it.dateMs in pr }.sumOf { it.amount }
                val prevName = if (mode == Mode.YEAR) fmtYear.format(prevAnchor.time) else fmtMonth.format(prevAnchor.time)
                when {
                    prev == 0.0 && total == 0.0 -> null
                    prev == 0.0 -> "Nothing logged in $prevName"
                    total > prev -> "${formatCurrencyAmount(total - prev, currency)} more than $prevName"
                    total < prev -> "${formatCurrencyAmount(prev - total, currency)} less than $prevName"
                    else -> "Same as $prevName"
                }
            } else if (mode == Mode.TRIPS && trip != null) {
                "${inPeriod.size} entries"
            } else null
            val bars = remember(ui.expenses, mode, anchor) { chartBars(ui.expenses, mode, anchor) }
            TotalCard(
                title = title,
                amount = if (mode == Mode.TRIPS && trip == null) null else formatCurrencyAmount(total, currency),
                symbol = currency.symbol,
                delta = delta,
                emptyTrips = mode == Mode.TRIPS && trips.isEmpty(),
                chart = when (mode) {
                    Mode.ALL -> null   // All is just the lifetime total; no chart
                    Mode.MONTH, Mode.YEAR -> if (bars.isEmpty()) null else ({
                        MonthBars(bars, currency) { b -> anchor = b.start; mode = if (b.isYear) Mode.YEAR else Mode.MONTH; catFilter = null }
                    })
                    Mode.TRIPS -> null
                },
            )

            // Fuel + mileage tiles
            if (mode != Mode.TRIPS) {
                Spacer(Modifier.height(10.dp))
                val fills = ui.fuel.filter { r == null || it.fill.dateMs in r }
                val fuelSpend = inPeriod.filter { canonical(it.category) == "Fuel" }.sumOf { it.amount }
                val litres = fills.sumOf { it.fill.litres }
                val withKm = fills.filter { it.kmpl != null }
                val km = withKm.sumOf { it.kmpl!! * it.fill.litres }
                val kmLitres = withKm.sumOf { it.fill.litres }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    StatTile(
                        icon = OpenDashIcons.Fuel, label = "Fuel",
                        value = formatCurrencyAmount(fuelSpend, currency),
                        sub = if (litres > 0) "%.1f L".format(litres) else "No fill-ups",
                        modifier = Modifier.weight(1f),
                    )
                    StatTile(
                        icon = OpenDashIcons.Gauge, label = "Mileage",
                        value = if (km > 0 && kmLitres > 0) "%.1f km/l".format(km / kmLitres) else "Not yet",
                        sub = if (km > 0) "${formatCurrencyAmount(withKm.sumOf { it.fill.cost } / km, currency, 2)} per km"
                        else "Needs 2 fill-ups",
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Category split (one stacked bar) + chips that filter the list right below
            Spacer(Modifier.height(22.dp))
            SectionLabel("Expenses", null) {}
            if (inPeriod.isNotEmpty()) {
                CategoryStrip(inPeriod, total, catFilter, currency) { c -> catFilter = if (catFilter == c) null else c }
                Spacer(Modifier.height(12.dp))
            }
            if (shown.isEmpty()) {
                Text(
                    when {
                        mode == Mode.TRIPS && trips.isEmpty() -> "Add a trip name when you log an expense to group a tour."
                        mode == Mode.MONTH -> "Nothing logged in ${fmtMonth.format(anchor.time)}."
                        mode == Mode.YEAR -> "Nothing logged in ${fmtYear.format(anchor.time)}."
                        else -> "Nothing logged yet."
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.5.sp, fontFamily = AppFont,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                )
            } else {
                TxnList(shown, currency) { detail = it }
            }
        }

        // Add: ink pill with lime circle, bottom-right above the dock
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 16.dp, bottom = 92.dp)
                .clip(CircleShape)
                .background(Ink)
                .clickable { showAdd = true }
                .padding(start = 18.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
        ) {
            Text("Add expense", color = OnInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
            Spacer(Modifier.width(12.dp))
            Box(Modifier.size(38.dp).clip(CircleShape).background(Lime), contentAlignment = Alignment.Center) {
                Icon(OpenDashIcons.Plus, null, tint = Ink, modifier = Modifier.size(18.dp))
            }
        }
    }

    if (showAdd) AddExpenseSheet(
        currency = currency,
        odometerKm = ui.odometerKm,
        lastFill = ui.fuel.firstOrNull()?.fill,
        trips = trips.map { it.first },
        defaultTrip = if (mode == Mode.TRIPS) trip else null,
        onDismiss = { showAdd = false },
        onSave = { c, amount, note, dateMs, tripName, litres, odo, station ->
            vm.addExpense(c, amount, note, dateMs, trip = tripName, fuelLitres = litres, odometerKm = odo, station = station)
            showAdd = false
        },
    )

    detail?.let { e ->
        ExpenseDetailDialog(e, ui.fuel.firstOrNull { it.fill.sid == e.sid }, currency,
            onDelete = { vm.deleteExpense(e); detail = null }, onDismiss = { detail = null })
    }
}

/** Big money figure: currency symbol at full size, same ink and baseline as the digits. */
private fun money(text: String, symbol: String) = androidx.compose.ui.text.buildAnnotatedString {
    if (text.startsWith(symbol)) {
        append(symbol)
        append(' ') // thin space
        append(text.removePrefix(symbol))
    } else append(text)
}

// ── Period controls ─────────────────────────────────────────────────────────


@Composable
private fun Stepper(label: String, canNext: Boolean, onPrev: () -> Unit, onNext: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        RoundIcon(OpenDashIcons.ChevronLeft, "Previous", onClick = onPrev)
        Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
            fontFamily = AppFont, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
        RoundIcon(OpenDashIcons.ChevronRight, "Next", enabled = canNext, onClick = onNext)
    }
}


@Composable
private fun TripChips(trips: List<String>, selected: String?, onSelect: (String) -> Unit) {
    if (trips.isEmpty()) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        trips.forEach { t ->
            val on = t == selected
            Text(
                t, color = if (on) OnInk else MaterialTheme.colorScheme.onSurface, fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium, fontFamily = AppFont,
                modifier = Modifier.clip(CircleShape)
                    .background(if (on) Ink else MaterialTheme.colorScheme.surfaceContainer)
                    .clickable { onSelect(t) }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            )
        }
    }
}

// ── Total card + chart ──────────────────────────────────────────────────────

private data class Bar(val label: String, val total: Double, val start: Calendar, val highlight: Boolean, val isYear: Boolean = false)

/**
 * Month: 6 months ending at the selected one. Year: its 12 months. All: adapts to history,
 * monthly bars from the first expense when that's 12 months or less, else one bar per year.
 * One colour; the highlight is lime.
 */
private fun chartBars(expenses: List<Expense>, mode: Mode, anchor: Calendar): List<Bar> {
    if (expenses.isEmpty()) return emptyList()
    val now = Calendar.getInstance()
    fun monthSum(s: Calendar): Double {
        val e = (s.clone() as Calendar).apply { add(Calendar.MONTH, 1) }
        return expenses.filter { it.dateMs >= s.timeInMillis && it.dateMs < e.timeInMillis }.sumOf { it.amount }
    }
    if (mode == Mode.ALL) {
        val first = monthStart(Calendar.getInstance().apply { timeInMillis = expenses.minOf { it.dateMs } })
        val span = (now.get(Calendar.YEAR) - first.get(Calendar.YEAR)) * 12 + now.get(Calendar.MONTH) - first.get(Calendar.MONTH) + 1
        if (span > 12) {
            val years = (first.get(Calendar.YEAR)..now.get(Calendar.YEAR)).map { y ->
                val s = yearStart(now).apply { set(Calendar.YEAR, y) }
                val e = (s.clone() as Calendar).apply { add(Calendar.YEAR, 1) }
                Bar(y.toString(), expenses.filter { it.dateMs >= s.timeInMillis && it.dateMs < e.timeInMillis }.sumOf { it.amount }, s, false, isYear = true)
            }
            return years.mapIndexed { i, b -> b.copy(highlight = i == years.lastIndex) }
        }
        val months = (0 until maxOf(span, 1)).map { (first.clone() as Calendar).apply { add(Calendar.MONTH, it) } }
        val bars = months.map { Bar(fmtMonthShort.format(it.time), monthSum(it), it, false) }
        return bars.mapIndexed { i, b -> b.copy(highlight = i == bars.lastIndex) }
    }
    val months: List<Calendar> = if (mode == Mode.YEAR) (0..11).map { m -> yearStart(anchor).apply { set(Calendar.MONTH, m) } }
    else (5 downTo 0).map { monthStart(anchor).apply { add(Calendar.MONTH, -it) } }
    val bars = months.map { s ->
        Bar(fmtMonthShort.format(s.time).let { if (mode == Mode.YEAR) it.take(1) else it }, monthSum(s), s, false)
    }
    if (bars.all { it.total == 0.0 }) return emptyList()
    if (mode == Mode.MONTH) return bars.mapIndexed { i, b -> b.copy(highlight = i == bars.lastIndex) }
    // Year: this month if it's in that year, else the biggest month.
    val cur = bars.indexOfFirst { it.start.get(Calendar.YEAR) == now.get(Calendar.YEAR) && it.start.get(Calendar.MONTH) == now.get(Calendar.MONTH) }
    val hi = if (cur >= 0) cur else bars.indices.maxBy { bars[it].total }
    return bars.mapIndexed { i, b -> b.copy(highlight = i == hi) }
}

/** "₹950", "₹3.3k", "₹12k", "₹1.2L" style short label for bar tops. */
private fun shortMoney(v: Double, currency: OpenDashCurrency): String {
    val sym = currency.symbol
    return when {
        v >= 100_000 -> sym + "%.1fL".format(v / 100_000).replace(".0L", "L")
        v >= 10_000 -> sym + "%.0fk".format(v / 1000)
        v >= 1_000 -> sym + "%.1fk".format(v / 1000).replace(".0k", "k")
        else -> sym + "%.0f".format(v)
    }
}

@Composable
private fun TotalCard(
    title: String, amount: String?, symbol: String, delta: String?, emptyTrips: Boolean,
    chart: (@Composable () -> Unit)? = null,
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(InkCard).padding(20.dp),
    ) {
        Text(title, color = OnInkMuted, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, fontFamily = AppFont,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(4.dp))
        if (amount != null) {
            Text(money(amount, symbol), color = OnInk, style = StatStyle.copy(fontSize = 44.sp, lineHeight = 48.sp))
        } else {
            Text(if (emptyTrips) "No trips yet" else "Pick a trip", color = OnInk, fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
        }
        if (delta != null) {
            Text(delta, color = OnInkMuted, fontSize = 13.sp, fontFamily = AppFont, modifier = Modifier.padding(top = 4.dp))
        }
        if (chart != null) {
            Spacer(Modifier.height(18.dp))
            chart()
        }
    }
}

/** Slim one-colour month bars; empty months are stubs; tap a bar to open that month. */
@Composable
private fun MonthBars(bars: List<Bar>, currency: OpenDashCurrency, onTap: (Bar) -> Unit) {
    val max = bars.maxOf { it.total }.coerceAtLeast(1.0)
    Row(Modifier.fillMaxWidth().height(110.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
        bars.forEach { b ->
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Bottom,
                modifier = Modifier.weight(1f).fillMaxHeight().clickable { onTap(b) },
            ) {
                if (b.highlight && b.total > 0) {
                    Text(shortMoney(b.total, currency),
                        color = OnInk, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont, maxLines = 1, softWrap = false,
                        modifier = Modifier.wrapContentWidth(unbounded = true))
                    Spacer(Modifier.height(4.dp))
                }
                val frac = (b.total / max).toFloat()
                Box(
                    Modifier.fillMaxWidth(0.62f).widthIn(max = 28.dp)
                        .height(if (b.total > 0) (80 * frac).coerceAtLeast(6f).dp else 3.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (b.highlight) Lime else OnInk.copy(alpha = if (b.total > 0) 0.32f else 0.12f)),
                )
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        bars.forEach { b ->
            Text(b.label, color = if (b.highlight) OnInk else OnInkMuted, fontSize = 10.5.sp, fontFamily = AppFont,
                fontWeight = if (b.highlight) FontWeight.SemiBold else FontWeight.Normal,
                textAlign = TextAlign.Center, maxLines = 1, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun StatTile(icon: ImageVector, label: String, value: String, sub: String, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium, fontFamily = AppFont)
        }
        Spacer(Modifier.height(6.dp))
        Text(value, color = MaterialTheme.colorScheme.onSurface, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
            fontFamily = AppFont, maxLines = 1, style = TextStyle(fontFeatureSettings = TNUM))
        Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontFamily = AppFont,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
    }
}

// ── Breakdown + list ────────────────────────────────────────────────────────

@Composable
private fun SectionLabel(title: String, action: String?, onAction: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 2.dp, bottom = 10.dp)) {
        Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
            fontFamily = AppFont, modifier = Modifier.weight(1f))
        if (action != null) {
            Text(action, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.5.sp, fontWeight = FontWeight.Medium,
                fontFamily = AppFont, modifier = Modifier.clip(CircleShape).clickable(onClick = onAction)
                    .padding(horizontal = 8.dp, vertical = 4.dp))
        }
    }
}

@Composable
private fun CatBadge(c: Cat, size: androidx.compose.ui.unit.Dp) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(size).clip(CircleShape).background(c.color.copy(alpha = 0.16f)),
    ) { Icon(c.icon, null, tint = c.color, modifier = Modifier.size(size * 0.52f)) }
}

/** Notes written before this screen start with "1-Dec-2026 04:30 PM · ". Drop that. */
private fun cleanNote(note: String): String =
    note.replace(Regex("^\\d{1,2}-\\w{3}-\\d{4} \\d{1,2}:\\d{2} [AaPp][Mm]( · )?"), "").trim()

private fun dayLabel(ms: Long): String {
    val d = Calendar.getInstance().apply { timeInMillis = ms }
    val today = Calendar.getInstance()
    fun same(a: Calendar, b: Calendar) = a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    val yest = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
    return when {
        same(d, today) -> "Today"
        same(d, yest) -> "Yesterday"
        else -> fmtDayHeader.format(Date(ms))
    }
}

/** One stacked bar for the whole split, then filter chips "● Fuel ₹20". */
@Composable
private fun CategoryStrip(
    items: List<Expense>, total: Double, selected: String?, currency: OpenDashCurrency, onToggle: (String) -> Unit,
) {
    val parts = CATS.mapNotNull { c ->
        items.filter { canonical(it.category) == c.name }.sumOf { it.amount }.takeIf { it > 0 }?.let { c to it }
    }.sortedByDescending { it.second }
    Row(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        parts.forEach { (c, sum) ->
            Box(Modifier.weight((sum / total).toFloat().coerceAtLeast(0.02f)).fillMaxHeight()
                .background(c.color.copy(alpha = if (selected == null || selected == c.name) 1f else 0.25f)))
        }
    }
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        parts.forEach { (c, sum) ->
            val on = selected == c.name
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clip(CircleShape)
                    .background(if (on) Ink else MaterialTheme.colorScheme.surfaceContainer)
                    .clickable { onToggle(c.name) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(c.color))
                Spacer(Modifier.width(7.dp))
                Text(c.name, color = if (on) OnInk else MaterialTheme.colorScheme.onSurface, fontSize = 13.sp,
                    fontWeight = FontWeight.Medium, fontFamily = AppFont)
                Spacer(Modifier.width(6.dp))
                Text(formatCurrencyAmount(sum, currency), color = if (on) OnInkMuted else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp, fontFamily = AppFont, style = TextStyle(fontFeatureSettings = TNUM))
            }
        }
    }
}

/** All transactions in one card, day labels inline; latest 8 until "Show all". */
@Composable
private fun TxnList(items: List<Expense>, currency: OpenDashCurrency, onOpen: (Expense) -> Unit) {
    var expanded by remember(items.size) { mutableStateOf(false) }
    val sorted = items.sortedByDescending { it.dateMs }
    val visible = if (expanded) sorted else sorted.take(8)
    val groups = visible.groupBy { dayLabel(it.dateMs) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(vertical = 4.dp)) {
    groups.forEach { (day, list) ->
        Text(day, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight.Medium,
            fontFamily = AppFont, modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 2.dp))
        Column(Modifier.fillMaxWidth()) {
            list.forEach { e ->
                val c = cat(e.category)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { onOpen(e) }.padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    CatBadge(c, 38.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.name, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFamily = AppFont)
                        val np = parseNote(e.note)
                        val sub = listOfNotNull(
                            e.trip.takeIf { it.isNotBlank() },
                            np.where ?: np.note,
                            np.litres?.let { "%.1f L".format(it) },
                        ).joinToString(" · ")
                        if (sub.isNotBlank()) {
                            Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.5.sp, fontFamily = AppFont,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(formatCurrencyAmount(e.amount, currency), color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold, fontFamily = AppFont, style = TextStyle(fontFeatureSettings = TNUM))
                }
            }
        }
    }
    if (sorted.size > 8) {
        Text(
            if (expanded) "Show less" else "Show all ${sorted.size}",
            color = MaterialTheme.colorScheme.onSurface, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 14.dp),
        )
    }
    }
}

/** Structured view of an expense note (new "At: x" notes and older "Store: x" ones). */
private data class NoteParts(
    val tank: String? = null,
    val litres: Double? = null,
    val odometer: Int? = null,
    val where: String? = null,
    val parts: String? = null,
    val note: String? = null,
)

private fun parseNote(raw: String): NoteParts {
    var p = NoteParts()
    val free = mutableListOf<String>()
    cleanNote(raw).split(" · ").map { it.trim() }.filter { it.isNotEmpty() }.forEach { s ->
        val litres = Regex("^(?:Fuel: )?([\\d.]+) L$").find(s)?.groupValues?.get(1)?.toDoubleOrNull()
        val odo = Regex("^Odometer: (\\d+) km$").find(s)?.groupValues?.get(1)?.toIntOrNull()
        when {
            s.startsWith("Vehicle:") -> Unit                        // redundant: one bike per list
            s == "Full tank" -> p = p.copy(tank = "Full tank")
            s == "Partial" || s == "Partial tank" -> p = p.copy(tank = "Partial")
            litres != null -> p = p.copy(litres = litres)
            odo != null -> p = p.copy(odometer = odo)
            s.startsWith("At: ") -> p = p.copy(where = s.removePrefix("At: "))
            s.startsWith("Store: ") -> p = p.copy(where = s.removePrefix("Store: "))
            s == "Parts replaced" || s == "No parts replaced" -> p = p.copy(parts = if (s == "Parts replaced") "Replaced" else "None")
            else -> free += s
        }
    }
    return p.copy(note = free.joinToString(" · ").ifBlank { null })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExpenseDetailDialog(
    e: Expense,
    fuel: FuelRow?,
    currency: OpenDashCurrency,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var confirm by remember { mutableStateOf(false) }
    val c = cat(e.category)
    val n = remember(e.note) { parseNote(e.note) }
    val isFuel = c.name == "Fuel"
    // Linked fill-up (same sid) is the reliable source; the note is the fallback.
    val litres = fuel?.fill?.litres?.takeIf { it > 0 } ?: n.litres?.takeIf { it > 0 }
    val odo = fuel?.fill?.odometerKm?.takeIf { it > 0 } ?: n.odometer?.takeIf { it > 0 }
    val where = fuel?.fill?.location?.takeIf { it.isNotBlank() } ?: n.where

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        dragHandle = null,
        sheetGesturesEnabled = false,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(top = 18.dp, bottom = 16.dp)) {
            // Header: what + when, then delete / close
            Row(verticalAlignment = Alignment.CenterVertically) {
                CatBadge(c, 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.name, color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
                    Text(fmtDateField.format(Date(e.dateMs)), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp, fontFamily = AppFont)
                }
                RoundIcon(OpenDashIcons.Trash, "Delete") { confirm = true }
                Spacer(Modifier.width(8.dp))
                RoundIcon(OpenDashIcons.X, "Close", onClick = onDismiss)
            }

            // Ink hero: amount (+ fuel numbers), same language as "Spent in December"
            Spacer(Modifier.height(16.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(InkCard).padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Paid", color = OnInkMuted, fontSize = 13.5.sp, fontWeight = FontWeight.Medium,
                        fontFamily = AppFont, modifier = Modifier.weight(1f))
                    if (e.trip.isNotBlank()) {
                        Text(e.trip, color = OnInk, fontSize = 12.sp, fontWeight = FontWeight.Medium, fontFamily = AppFont,
                            maxLines = 1, modifier = Modifier.clip(CircleShape).background(InkCardHi)
                                .padding(horizontal = 10.dp, vertical = 5.dp))
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(money(formatCurrencyAmount(e.amount, currency), currency.symbol), color = OnInk,
                    style = StatStyle.copy(fontSize = 44.sp, lineHeight = 48.sp))
                if (isFuel) {
                    val stats = buildList {
                        litres?.let { add("%.1f L".format(it) to "litres") }
                        litres?.let { add(formatCurrencyAmount(e.amount / it, currency, 1) to "per litre") }
                        odo?.let { add("%,d".format(it) to "km odo") }
                        fuel?.kmpl?.let { add("%.1f".format(it) to "km/l") }
                    }
                    if (stats.isNotEmpty()) {
                        Spacer(Modifier.height(16.dp))
                        Row(Modifier.fillMaxWidth()) {
                            stats.forEach { (v, l) ->
                                Column(Modifier.weight(1f)) {
                                    Text(v, color = OnInk, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont,
                                        maxLines = 1, style = TextStyle(fontFeatureSettings = TNUM))
                                    Text(l, color = OnInkMuted, fontSize = 11.5.sp, fontFamily = AppFont)
                                }
                            }
                        }
                    }
                }
            }

            // Facts: quiet rows on a white card, only what we know
            val rows = buildList {
                n.tank?.let { add(OpenDashIcons.Drop to it) }
                where?.let { add(OpenDashIcons.LocationPin to it) }
                n.parts?.let { add(OpenDashIcons.Wrench to "Parts: ${it.lowercase()}") }
                n.note?.let { add(OpenDashIcons.Edit to it) }
            }
            if (rows.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(vertical = 6.dp)) {
                    rows.forEach { (icon, text) ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(text, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.5.sp, fontFamily = AppFont)
                        }
                    }
                }
            }

            // Footer: lime-circle pill (Home/Expenses action style); delete only after the trash tap
            Spacer(Modifier.height(18.dp))
            if (!confirm) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clip(CircleShape).background(Ink).clickable(onClick = onDismiss)
                        .padding(start = 22.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
                ) {
                    Text("Done", color = OnInk, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont,
                        modifier = Modifier.weight(1f))
                    Box(Modifier.size(42.dp).clip(CircleShape).background(Lime), contentAlignment = Alignment.Center) {
                        Icon(OpenDashIcons.Check, null, tint = Ink, modifier = Modifier.size(18.dp))
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillButton("Keep", Modifier.weight(1f), dark = false) { confirm = false }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.weight(1f).clip(CircleShape).background(UrgDue).clickable(onClick = onDelete)
                            .padding(vertical = 14.dp),
                    ) {
                        Text(if (isFuel) "Delete with fill-up" else "Delete", color = Color.White, fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
                    }
                }
            }
        }
    }
}


// ── Add sheet ───────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddExpenseSheet(
    currency: OpenDashCurrency,
    odometerKm: Int,
    lastFill: FuelFillup?,
    trips: List<String>,
    defaultTrip: String?,
    onDismiss: () -> Unit,
    onSave: (category: String, amount: Double, note: String, dateMs: Long, trip: String, litres: Double?, odo: Int?, station: String) -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var category by remember { mutableStateOf("Fuel") }
    var catOpen by remember { mutableStateOf(false) }
    var amount by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(Calendar.getInstance()) }
    var showCal by remember { mutableStateOf(false) }
    var litres by remember { mutableStateOf("") }
    var odo by remember { mutableStateOf("") }
    var fullTank by remember { mutableStateOf(true) }
    var where by remember { mutableStateOf("") }
    var trip by remember { mutableStateOf(defaultTrip ?: "") }
    var note by remember { mutableStateOf("") }

    val amt = amount.toDoubleOrNull()
    val valid = amt != null && amt > 0
    val isFuel = category == "Fuel"

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        dragHandle = null,
        // No drag-to-dismiss: scrolling the form would otherwise tug the whole sheet
        // and spring it back. Close with X, scrim tap or Back.
        sheetGesturesEnabled = false,
    ) {
      // No stretch overscroll on the form either (the "content jumps and returns" bounce).
      CompositionLocalProvider(androidx.compose.foundation.LocalOverscrollFactory provides null) {
        // Fixed height for every category, so the sheet doesn't jump when the form
        // grows (Fuel) or shrinks (PUC). Fields scroll; Save stays pinned at the bottom.
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.93f).imePadding()
                .padding(horizontal = 20.dp).padding(top = 18.dp, bottom = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Add expense", color = MaterialTheme.colorScheme.onSurface, fontSize = 20.sp,
                    fontWeight = FontWeight.Bold, fontFamily = AppFont, modifier = Modifier.weight(1f))
                RoundIcon(OpenDashIcons.X, "Close", onClick = onDismiss)
            }
          Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {

            // Amount: the one big thing
            Spacer(Modifier.height(18.dp))
            // Amount: a visible field (grey box + label) so it reads as an input. The currency
            // symbol is drawn as part of the text, so it turns ink with the digits.
            FieldLabel("Amount")
            val amtStyle = StatStyle.copy(fontSize = 44.sp, lineHeight = 48.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            val sym = currency.symbol
            val prefix = remember(sym) {
                androidx.compose.ui.text.input.VisualTransformation { text ->
                    if (text.isEmpty()) androidx.compose.ui.text.input.TransformedText(text, androidx.compose.ui.text.input.OffsetMapping.Identity)
                    else androidx.compose.ui.text.input.TransformedText(
                        androidx.compose.ui.text.AnnotatedString(sym + text.text),
                        object : androidx.compose.ui.text.input.OffsetMapping {
                            override fun originalToTransformed(offset: Int) = offset + sym.length
                            override fun transformedToOriginal(offset: Int) = (offset - sym.length).coerceIn(0, text.length)
                        },
                    )
                }
            }
            val amountFocus = remember { androidx.compose.ui.focus.FocusRequester() }
            LaunchedEffect(Unit) { kotlinx.coroutines.delay(250); amountFocus.requestFocus() }
            BasicTextField(
                value = amount,
                onValueChange = { v -> if (v.length <= 9 && v.count { it == '.' } <= 1 && v.all { it.isDigit() || it == '.' }) amount = v },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                visualTransformation = prefix,
                textStyle = amtStyle.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                modifier = Modifier.fillMaxWidth().focusRequester(amountFocus),
                decorationBox = { inner ->
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .padding(horizontal = 16.dp, vertical = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (amount.isEmpty()) Text(sym + "0", style = amtStyle, color = MaterialTheme.colorScheme.outline, modifier = Modifier.fillMaxWidth())
                        inner()
                    }
                },
            )

            // Category: custom dropdown
            Spacer(Modifier.height(18.dp))
            FieldLabel("Category")
            val c = cat(category)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable { catOpen = !catOpen }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                CatBadge(c, 32.dp)
                Spacer(Modifier.width(10.dp))
                Text(c.name, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                    fontFamily = AppFont, modifier = Modifier.weight(1f))
                Icon(OpenDashIcons.ChevronDown, null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp).then(if (catOpen) Modifier.alpha(0.6f) else Modifier))
            }
            AnimatedVisibility(catOpen) {
                Column(
                    Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CATS.chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { option ->
                                val on = option.name == category
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                        .background(if (on) MaterialTheme.colorScheme.surfaceContainerLowest else Color.Transparent)
                                        .then(if (on) Modifier.border(1.5.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(12.dp)) else Modifier)
                                        .clickable { category = option.name; catOpen = false }
                                        .padding(vertical = 10.dp),
                                ) {
                                    CatBadge(option, 30.dp)
                                    Spacer(Modifier.height(4.dp))
                                    Text(option.name, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp,
                                        fontFamily = AppFont, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            // Date: custom calendar
            Spacer(Modifier.height(14.dp))
            FieldLabel("Date")
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable { showCal = true }
                    .padding(horizontal = 14.dp, vertical = 14.dp),
            ) {
                Icon(OpenDashIcons.Cal, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    dayLabel(date.timeInMillis).let { if (it == "Today" || it == "Yesterday") "$it, ${fmtDayHeader.format(date.time)}" else fmtDateField.format(date.time) },
                    color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, fontFamily = AppFont, modifier = Modifier.weight(1f),
                )
                Icon(OpenDashIcons.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
            }

            if (isFuel) {
                if (lastFill != null) {
                    Spacer(Modifier.height(14.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .clickable {
                                amount = "%.0f".format(lastFill.cost)
                                litres = "%.2f".format(lastFill.litres).trimEnd('0').trimEnd('.')
                                where = lastFill.location
                            }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    ) {
                        Icon(OpenDashIcons.Sync, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Repeat last fill · ${formatCurrencyAmount(lastFill.cost, currency)}, %.1f L".format(lastFill.litres),
                            color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium, fontFamily = AppFont,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                FieldLabel("Tank")
                Segmented(listOf("Full tank", "Partial"), if (fullTank) 0 else 1,
                    track = MaterialTheme.colorScheme.surfaceContainerHigh) { fullTank = it == 0 }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        FieldLabel("Litres")
                        InputBox(litres, { litres = it }, "0.0", KeyboardType.Decimal)
                    }
                    Column(Modifier.weight(1f)) {
                        FieldLabel("Odometer (km)")
                        InputBox(odo, { odo = it.filter(Char::isDigit) }, "%d".format(odometerKm), KeyboardType.Number)
                    }
                }
                val l = litres.toDoubleOrNull()
                if (amt != null && l != null && l > 0) {
                    Text("${formatCurrencyAmount(amt / l, currency, 2)} per litre", color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.5.sp, fontFamily = AppFont, modifier = Modifier.padding(start = 4.dp, top = 6.dp))
                }
            }

            Spacer(Modifier.height(14.dp))
            FieldLabel(if (isFuel) "Fuel station" else "Where")
            InputBox(where, { where = it }, if (isFuel) "Optional" else "Shop or place, optional")

            Spacer(Modifier.height(14.dp))
            FieldLabel("Trip")
            InputBox(trip, { trip = it.take(40) }, "Optional, e.g. Spiti 2026")
            if (trips.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState())) {
                    trips.take(6).forEach { t ->
                        Text(t, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.5.sp, fontFamily = AppFont,
                            modifier = Modifier.clip(CircleShape)
                                .background(if (t == trip) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainerHigh)
                                .clickable { trip = if (trip == t) "" else t }
                                .padding(horizontal = 12.dp, vertical = 7.dp))
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            FieldLabel("Note")
            InputBox(note, { note = it.take(200) }, "Optional")
            Spacer(Modifier.height(12.dp))
          }

            Spacer(Modifier.height(12.dp))
            PillButton("Save expense", Modifier.fillMaxWidth(), dark = true, enabled = valid) {
                val l = litres.toDoubleOrNull()
                val o = odo.toIntOrNull()
                val noteText = listOfNotNull(
                    if (isFuel) (if (fullTank) "Full tank" else "Partial") else null,
                    if (isFuel && l != null) "%.2f L".format(l) else null,
                    where.trim().takeIf { it.isNotBlank() }?.let { "At: $it" },
                    note.trim().takeIf { it.isNotBlank() },
                ).joinToString(" · ")
                val when_ = (date.clone() as Calendar).apply {
                    val n = Calendar.getInstance()
                    set(Calendar.HOUR_OF_DAY, n.get(Calendar.HOUR_OF_DAY)); set(Calendar.MINUTE, n.get(Calendar.MINUTE))
                }.timeInMillis
                onSave(category, amt!!, noteText, when_, trip.trim(),
                    if (isFuel) l else null, if (isFuel) o else null, if (isFuel) where.trim() else "")
            }
        }
      }
    }

    if (showCal) CalendarDialog(date, onPick = { date = it; showCal = false }, onDismiss = { showCal = false })
}



// ── Calendar ────────────────────────────────────────────────────────────────

