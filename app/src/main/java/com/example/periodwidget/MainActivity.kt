package com.example.periodwidget

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

class MainActivity : ComponentActivity() {

    private val viewModel: PeriodViewModel by viewModels {
        val app = application as PeriodWidgetApplication
        PeriodViewModel.Factory(PeriodRepository(app.store))
    }

    private val openAddOnStart = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openAddOnStart.value = intent.getBooleanExtra(WIDGET_EXTRA_OPEN_ADD, false)

        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    PeriodScreen(
                        viewModel = viewModel,
                        openAddOnStart = openAddOnStart.value,
                        onAddConsumed = { openAddOnStart.value = false }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(WIDGET_EXTRA_OPEN_ADD, false)) {
            openAddOnStart.value = true
        }
        // The widget may have gone stale while the app was closed.
        WidgetUpdateWorker.enqueueNow(applicationContext)
    }

    override fun onStop() {
        super.onStop()
        WidgetUpdateWorker.enqueueNow(applicationContext)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PeriodScreen(
    viewModel: PeriodViewModel,
    openAddOnStart: Boolean,
    onAddConsumed: () -> Unit
) {
    val periods by viewModel.periods.observeAsState(emptyList())
    val stats by viewModel.stats.observeAsState(CycleStats())
    val todayStatus by viewModel.todayStatus.observeAsState("正在读取…")
    val notice by viewModel.notice.observeAsState()
    val symptoms by viewModel.symptoms.observeAsState(emptyMap())
    val symptomInsight by viewModel.symptomInsight.observeAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showAdd by remember { mutableStateOf(false) }
    var selectedDate by remember { mutableStateOf<LocalDate?>(null) }
    // Which period's symptoms are being edited; the start date identifies it.
    var symptomTarget by remember { mutableStateOf<String?>(null) }
    val sheetState = rememberModalBottomSheetState()
    val today = remember { LocalDate.now() }

    // Backup uses the system file pickers rather than a fixed path: the app has no
    // storage permission, and a user-chosen location is what makes the file findable
    // again after a reinstall.
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            viewModel.exportData { text ->
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(text.toByteArray(Charsets.UTF_8))
                    }
                }.onSuccess {
                    viewModel.postNotice("已导出到所选位置")
                }.onFailure {
                    viewModel.postNotice("导出失败：${it.message ?: "无法写入"}")
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    input.readBytes().toString(Charsets.UTF_8)
                }
            }.onSuccess { text ->
                if (text.isNullOrBlank()) {
                    viewModel.postNotice("文件是空的")
                } else {
                    viewModel.importData(text)
                }
            }.onFailure {
                viewModel.postNotice("读不到文件：${it.message ?: "无法打开"}")
            }
        }
    }

    // The widget's quick-add button sets the extra on the launch intent, so the
    // dialog has to open once after the first composition. LaunchedEffect keeps
    // the state write out of the composition phase.
    LaunchedEffect(openAddOnStart) {
        if (openAddOnStart) {
            showAdd = true
            onAddConsumed()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        TodayCard(todayStatus)

        if (notice != null) {
            Spacer(Modifier.height(10.dp))
            NoticeBar(notice!!) { viewModel.consumeNotice() }
        }

        Spacer(Modifier.height(16.dp))
        StatsRow(stats)
        Spacer(Modifier.height(16.dp))
        PredictionsCard(stats)

        if (stats.staleOpenDays > 0) {
            Spacer(Modifier.height(10.dp))
            StaleOpenHint(stats)
        }

        if (stats.overdueDays > 0) {
            Spacer(Modifier.height(10.dp))
            OverdueHint(stats.overdueDays)
        }

        Spacer(Modifier.height(16.dp))
        Text(
            "点日历上的日期，可以在下方选择「这天来了」或「这天走了」",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        CalendarCard(
            today = today,
            periods = periods,
            stats = stats,
            onPickDate = { selectedDate = it }
        )
        Spacer(Modifier.height(16.dp))
        if (symptomInsight != null) {
            SymptomCard(symptomInsight!!)
            Spacer(Modifier.height(16.dp))
        }
        HistoryCard(
            periods = periods,
            symptoms = symptoms,
            onRemove = { viewModel.removePeriod(it) },
            onFinishToday = {
                viewModel.markDeparted(today)
                WidgetUpdateWorker.enqueueNow(context.applicationContext)
            },
            onEditSymptom = { startDate -> symptomTarget = startDate }
        )
        Spacer(Modifier.height(24.dp))

        Button(
            onClick = { showAdd = true },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("按日期录入（滚轮）", fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }

        Spacer(Modifier.height(14.dp))
        BackupCard(
            hasData = periods.isNotEmpty(),
            onExport = { exportLauncher.launch(DataExport.suggestedFileName()) },
            onImport = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
        )
        Spacer(Modifier.height(32.dp))
    }

    if (showAdd) {
        AddPeriodDialog(
            defaultLength = stats.periodLength,
            onDismiss = { showAdd = false },
            onConfirm = { date, length ->
                viewModel.addPeriod(date, length)
                WidgetUpdateWorker.enqueueNow(context.applicationContext)
                showAdd = false
            }
        )
    }

    val picked = selectedDate
    if (picked != null) {
        val covering = periods.firstOrNull { it.covers(picked) }
        // The record this sheet manages: the one covering the day, else the closest
        // one that had already started, so post-end days can still edit their record.
        val managed = covering
            ?: periods.filter { p -> p.start?.let { !it.isAfter(picked) } == true }
                .maxByOrNull { it.startDate }
        ModalBottomSheet(
            onDismissRequest = { selectedDate = null },
            sheetState = sheetState
        ) {
            DayActionSheet(
                date = picked,
                periods = periods,
                covering = covering,
                symptom = managed?.let { symptoms[it.startDate] },
                onArrived = {
                    viewModel.markArrived(picked)
                    WidgetUpdateWorker.enqueueNow(context.applicationContext)
                    scope.launch { sheetState.hide() }.invokeOnCompletion { selectedDate = null }
                },
                onDeparted = {
                    viewModel.markDeparted(picked)
                    WidgetUpdateWorker.enqueueNow(context.applicationContext)
                    scope.launch { sheetState.hide() }.invokeOnCompletion { selectedDate = null }
                },
                onReopen = {
                    managed?.startDate?.let { viewModel.reopen(it) }
                    scope.launch { sheetState.hide() }.invokeOnCompletion { selectedDate = null }
                },
                onDelete = {
                    managed?.startDate?.let { viewModel.removePeriod(it) }
                    WidgetUpdateWorker.enqueueNow(context.applicationContext)
                    scope.launch { sheetState.hide() }.invokeOnCompletion { selectedDate = null }
                },
                onEditSymptom = {
                    // Hand the start date to the dialog, then close the sheet so the
                    // dialog is not opened behind it.
                    val target = managed?.startDate
                    scope.launch { sheetState.hide() }.invokeOnCompletion {
                        selectedDate = null
                        if (target != null) symptomTarget = target
                    }
                },
                onDismiss = { selectedDate = null }
            )
        }
    }

    val symptomStart = symptomTarget
    if (symptomStart != null) {
        SymptomDialog(
            startDate = symptomStart,
            existing = symptoms[symptomStart],
            onDismiss = { symptomTarget = null },
            onConfirm = {
                viewModel.saveSymptom(it)
                symptomTarget = null
            }
        )
    }
}

/**
 * Export / import controls.
 *
 * The copy says why this exists rather than just naming the action: a user who has
 * never lost data has no reason to click "备份". Naming the concrete risk (换签名
 * 必须卸载、换手机) is what makes someone actually use it.
 */
@Composable
private fun BackupCard(
    hasData: Boolean,
    onExport: () -> Unit,
    onImport: () -> Unit
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("备份与恢复", fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "备份文件存在你自己选的位置。换手机、或某次更新需要先卸载时，用它把记录带回来。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onExport,
                    modifier = Modifier.weight(1f),
                    enabled = hasData
                ) {
                    Text(if (hasData) "导出备份" else "暂无数据", fontSize = 13.sp)
                }
                OutlinedButton(
                    onClick = onImport,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("从备份恢复", fontSize = 13.sp)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "恢复是「合并」：备份里没有的记录不会被删掉。",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun NoticeBar(text: String, onDismiss: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFB3555A).copy(alpha = 0.10f))
    ) {
        Row(
            Modifier.padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text,
                Modifier.weight(1f),
                fontSize = 13.sp,
                color = Color(0xFFB3555A)
            )
            TextButton(onClick = onDismiss) { Text("知道了", fontSize = 12.sp) }
        }
    }
}

@Composable
private fun StaleOpenHint(stats: CycleStats) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFE2725B).copy(alpha = 0.10f))
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(
                "上次经期没有标结束",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFE2725B)
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "从 ${stats.lastPeriodStart} 起已经 ${stats.staleOpenDays} 天。经期不会这么久，" +
                    "多半是忘了点「这天走了」，在那天点一下，预测就会按真实长度重算。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun OverdueHint(days: Int) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFB3555A).copy(alpha = 0.08f))
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(
                "预计日期已过 $days 天",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFB3555A)
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "如果经期已经开始，在日历上点开始那天选「这天来了」，预测会立刻按新数据重算。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun TodayCard(status: String) {
    val color = when {
        status.contains("经期中") -> Color(0xFFE2725B)
        status.contains("排卵") -> Color(0xFF6B4E9E)
        status.contains("易孕") -> Color(0xFF2E8BB0)
        status.contains("预计经期") -> Color(0xFFB3555A)
        else -> Color(0xFFB08D3F)
    }
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.10f))
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(48.dp)
                    .background(color.copy(alpha = 0.15f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.DateRange, contentDescription = null, tint = color)
            }
            Spacer(Modifier.width(14.dp))
            Column {
                Text("今日状态", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(status, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = color)
            }
        }
    }
}

@Composable
private fun StatsRow(stats: CycleStats) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatBox("平均周期", "${stats.cycleLength} 天", Modifier.weight(1f))
        StatBox("平均经期", "${stats.periodLength} 天", Modifier.weight(1f))
        StatBox("下次经期", stats.nextPredicted?.takeLast(5) ?: "--", Modifier.weight(1f))
    }
}

@Composable
private fun StatBox(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun PredictionsCard(stats: CycleStats) {
    if (stats.nextPredicted == null) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("预测", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(8.dp))
                Text(
                    predictionBasis(stats),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(10.dp))
            PredictionLine("排卵日", stats.ovulationDay, Color(0xFF6B4E9E)) { daysLabel(stats.ovulationDay) }
            PredictionLine(
                "易孕期",
                stats.fertileWindowStart,
                Color(0xFF2E8BB0)
            ) { fertileLabel(stats) }
            PredictionLine("下次经期", stats.nextPredicted, Color(0xFFB3555A)) {
                val next = parseIso(stats.nextPredicted)
                when {
                    next == null -> ""
                    stats.overdueDays > 0 -> "已推迟 ${stats.overdueDays} 天"
                    ChronoUnit.DAYS.between(LocalDate.now(), next) == 0L -> "就是今天"
                    else -> "预计周期第 1 天"
                }
            }
        }
    }
}

/** Explains where the numbers came from, so a default is never mistaken for data. */
private fun predictionBasis(stats: CycleStats): String = when {
    stats.usingDefaultCycle -> "按默认 28 天"
    stats.cycleSamples == 1 -> "按 1 个周期"
    else -> "按最近 ${stats.cycleSamples} 个周期"
}

private fun parseIso(text: String?): LocalDate? =
    text?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

private fun daysLabel(date: String?): String {
    val target = parseIso(date) ?: return ""
    val days = ChronoUnit.DAYS.between(LocalDate.now(), target)
    return when {
        days > 0 -> "还有 $days 天"
        days == 0L -> "就是今天"
        else -> "已过 ${-days} 天"
    }
}

private fun fertileLabel(stats: CycleStats): String {
    val start = parseIso(stats.fertileWindowStart) ?: return ""
    val end = parseIso(stats.fertileWindowEnd) ?: return ""
    val today = LocalDate.now()
    // The value column shows the start date, so this must speak about the start,
    // and it names the end date so the window is unambiguous.
    return when {
        today.isBefore(start) ->
            "还有 ${ChronoUnit.DAYS.between(today, start)} 天开始 · 到 ${end.monthValue}月${end.dayOfMonth}日"
        !today.isAfter(end) -> "易孕期中 · 到 ${end.monthValue}月${end.dayOfMonth}日"
        else -> "已结束"
    }
}

@Composable
private fun PredictionLine(label: String, value: String?, color: Color, subtitle: () -> String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(36.dp).background(color.copy(alpha = 0.12f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.DateRange, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle(), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(value?.takeLast(5) ?: "--", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = color)
    }
}

@Composable
private fun CalendarCard(
    today: LocalDate,
    periods: List<PeriodEntity>,
    stats: CycleStats,
    onPickDate: (LocalDate) -> Unit
) {
    var monthOffset by remember { mutableStateOf(0) }
    val shown = remember(today, monthOffset) { today.plusMonths(monthOffset.toLong()) }
    // Recomputed when the data or the displayed month changes. The helper is a
    // pure function, so this needs no hidden state and reacts to observed data.
    val matrix = remember(shown.year, shown.monthValue, periods, stats) {
        CycleCalculator.generateCalendarMatrix(shown.year, shown.monthValue, periods, stats)
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { monthOffset-- }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "上个月")
                }
                Text("${shown.year}年${shown.monthValue}月", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                IconButton(onClick = { monthOffset++ }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "下个月")
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth()) {
                listOf("日", "一", "二", "三", "四", "五", "六").forEach {
                    Text(
                        it, Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            matrix.forEach { week ->
                Row(Modifier.fillMaxWidth()) {
                    week.forEach { day ->
                        DayCell(
                            day = day,
                            onPickDate = onPickDate,
                            isOngoingStart = day != null && periods.any {
                                it.isOngoing && it.startDate == day.date
                            }
                        )
                    }
                }
            }
            CalendarLegend()
        }
    }
}

@Composable
private fun RowScope.DayCell(
    day: DayStatus?,
    onPickDate: (LocalDate) -> Unit,
    isOngoingStart: Boolean
) {
    if (day == null) {
        Box(Modifier.weight(1f).height(46.dp))
        return
    }
    val cell = CalendarPalette.cellFor(day.kind)
    val marked = day.kind != DayKind.ORDINARY
    val date = parseIso(day.date)

    Box(
        Modifier
            .weight(1f)
            .height(46.dp)
            .padding(2.dp)
            .clickable(enabled = date != null) { date?.let(onPickDate) }
            .then(if (marked) Modifier.background(cell.fill, CircleShape) else Modifier)
            // Today is a ring, not a fill, so it composes with the day's kind.
            .then(
                if (day.isToday) Modifier.border(2.dp, CalendarPalette.todayRing, CircleShape)
                else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            "${day.dayOfMonth}",
            fontSize = 13.sp,
            fontWeight = if (day.isToday) FontWeight.Bold else FontWeight.Normal,
            color = when {
                marked -> cell.content
                day.isToday -> CalendarPalette.todayRing
                else -> MaterialTheme.colorScheme.onSurface
            }
        )
        // A still-running period gets a dot so an open record is visible at a glance.
        if (isOngoingStart) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 3.dp)
                    .size(4.dp)
                    .background(Color(0xFFB3555A), CircleShape)
            )
        }
    }
}

/** Colour key for the calendar, matching the reference tracker's legend. */
@Composable
private fun CalendarLegend() {
    val items = listOf(
        "经期" to DayKind.PERIOD,
        "预测经期" to DayKind.PREDICTED_PERIOD,
        "排卵期" to DayKind.FERTILE,
        "排卵日" to DayKind.OVULATION
    )
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items.forEach { (label, kind) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(10.dp)
                        .background(CalendarPalette.cellFor(kind).fill, CircleShape)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    label,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * The drawer opened by tapping a calendar date.
 *
 * Both actions are always visible so the model is learnable ("arrived" / "left"
 * are the only two verbs), but one of them is disabled when it makes no sense,
 * with a sentence that says why. Silently hiding a button leaves the user
 * wondering whether the tap registered.
 */
@Composable
private fun DayActionSheet(
    date: LocalDate,
    periods: List<PeriodEntity>,
    covering: PeriodEntity?,
    symptom: PeriodSymptom?,
    onArrived: () -> Unit,
    onDeparted: () -> Unit,
    onReopen: () -> Unit,
    onDelete: () -> Unit,
    onEditSymptom: () -> Unit,
    onDismiss: () -> Unit
) {
    val alreadyStarted = periods.any { it.startDate == date.toString() }
    // "Departed" acts on the closest period that had already started by this day.
    // It is allowed even when that period is already closed: people mark the start,
    // then realise the real last day was later, and being unable to move the end
    // is the difference between a usable record and one they have to delete.
    val preceding = remember(periods, date) {
        periods
            .filter { p -> p.start?.let { !it.isAfter(date) } == true }
            .maxByOrNull { it.startDate }
    }
    val canDepart = preceding != null
    val weekday = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")[date.dayOfWeek.value - 1]

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp)
    ) {
        Text(
            "${date.year}年${date.monthValue}月${date.dayOfMonth}日 · $weekday",
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(4.dp))
        Text(
            when {
                covering == null && preceding == null -> "这一天之前还没有经期记录"
                covering == null && preceding != null ->
                    "这一天在上一次经期（${preceding.startDate} → ${preceding.endDate ?: "未结束"}）之后"
                covering!!.isOngoing ->
                    "这一天在 ${covering.startDate} 开始、还没标记结束的经期里"
                else -> "这一天的经期：${covering.startDate} → ${covering.endDate}（${covering.resolvedLength()} 天）"
            },
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(18.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = onArrived,
                modifier = Modifier.weight(1f).height(56.dp),
                enabled = !alreadyStarted
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("这天来了", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (alreadyStarted) "已记为开始" else "记为经期第 1 天",
                        fontSize = 10.sp
                    )
                }
            }
            FilledTonalButton(
                onClick = onDeparted,
                modifier = Modifier.weight(1f).height(56.dp),
                enabled = canDepart
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("这天走了", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(
                        when {
                            !canDepart -> "前面没有开始记录"
                            preceding?.isOngoing == true -> "记为经期最后一天"
                            else -> "把最后一天改到这里"
                        },
                        fontSize = 10.sp
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        Text(
            when {
                !canDepart -> "「这天走了」只能标在已经开始的经期上。先在开始那天点「这天来了」。"
                preceding?.isOngoing == true ->
                    "标了结束之后，这次经期的天数会算进平均经期。"
                else -> "会把 ${preceding?.startDate} 那次经期的结束日改成这一天（现在是 ${preceding?.endDate}）。"
            },
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // Manage the record this day belongs to. Falls back to the preceding period
        // so a day *after* a closed period can still reach that record's delete and
        // undo actions — otherwise a mistyped end date would be unreachable except
        // through the start day.
        val manage = covering ?: preceding
        if (manage != null) {
            Spacer(Modifier.height(16.dp))
            // Symptoms are recorded per period, not per day, so this entry is offered
            // whenever the day belongs to some period.
            OutlinedButton(
                onClick = onEditSymptom,
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) {
                Text(
                    if (symptom != null && !symptom.isEmpty) {
                        "症状：${symptom.describe()}"
                    } else {
                        "记录这次经期的症状"
                    },
                    fontSize = 13.sp
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!manage.isOngoing) {
                    OutlinedButton(onClick = onReopen, modifier = Modifier.weight(1f)) {
                        Text("撤销结束", fontSize = 13.sp)
                    }
                }
                OutlinedButton(onClick = onDelete, modifier = Modifier.weight(1f)) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = Color(0xFFE91E63)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("删除整条", fontSize = 13.sp, color = Color(0xFFE91E63))
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
            Text("关闭", fontSize = 13.sp)
        }
    }
}

@Composable
private fun HistoryCard(
    periods: List<PeriodEntity>,
    symptoms: Map<String, PeriodSymptom>,
    onRemove: (String) -> Unit,
    onFinishToday: () -> Unit,
    onEditSymptom: (String) -> Unit
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("历史记录", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            if (periods.isEmpty()) {
                Text(
                    "还没有记录，点日历选「这天来了」，或点下面的按钮",
                    Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    textAlign = TextAlign.Center,
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                periods.forEach { p ->
                    val end = p.endDate
                        ?: parseIso(p.startDate)?.plusDays((p.length - 1).toLong())
                            ?.format(DateTimeFormatter.ISO_LOCAL_DATE)
                    val lenLabel = p.resolvedLength()?.let { "$it 天" } ?: "进行中"
                    val symptom = symptoms[p.startDate]
                    // Tapping the row opens the symptom editor: that is the only thing
                    // on this card a user would want to change after the fact.
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onEditSymptom(p.startDate) }
                            .padding(vertical = 6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    if (p.isOngoing) "${p.startDate} → 未结束"
                                    else "${p.startDate} → ${end ?: "?"}",
                                    fontSize = 14.sp,
                                    fontWeight = if (p.isOngoing) FontWeight.Bold else FontWeight.Normal,
                                    color = if (p.isOngoing) Color(0xFFE2725B)
                                    else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    "持续 $lenLabel",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (p.isOngoing) {
                                TextButton(onClick = onFinishToday) {
                                    Text("今天走了", fontSize = 12.sp)
                                }
                            }
                            IconButton(onClick = { onRemove(p.startDate) }) {
                                Icon(Icons.Default.Delete, contentDescription = "删除", tint = Color(0xFFE91E63))
                            }
                        }
                        // Symptoms hang under the period they belong to, or an explicit
                        // invitation when none were recorded — otherwise a feature nobody
                        // filled in looks like a feature that does not exist.
                        Text(
                            if (symptom != null && !symptom.isEmpty) symptom.describe()
                            else "＋ 记录症状",
                            fontSize = 12.sp,
                            color = if (symptom != null && !symptom.isEmpty) Color(0xFFB3555A)
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

/** What the symptom log adds up to, as a plain sentence. */
@Composable
private fun SymptomCard(insight: SymptomInsight) {
    val sentence = SymptomAnalyzer.describe(insight)
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFB3555A).copy(alpha = 0.07f))
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(
                "症状规律",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFB3555A)
            )
            Spacer(Modifier.height(4.dp))
            Text(
                sentence ?: "已经记录了 ${insight.sampled} 次，再多记几次就能看出规律。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (insight.severeCount >= 2) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "反复严重痛经建议就医评估，这里的记录可以带过去给医生看。",
                    fontSize = 12.sp,
                    color = Color(0xFFB3555A)
                )
            }
        }
    }
}

/**
 * Symptom editor for one period.
 *
 * Chips for the catalogue, a four-step pain scale, and a free-text note for what the
 * catalogue does not cover. Everything is optional — saving an empty form clears the
 * record rather than storing a blank one.
 */
@Composable
private fun SymptomDialog(
    startDate: String,
    existing: PeriodSymptom?,
    onDismiss: () -> Unit,
    onConfirm: (PeriodSymptom) -> Unit
) {
    var pain by remember { mutableStateOf(existing?.pain ?: PainLevel.NONE) }
    var selected by remember { mutableStateOf(existing?.symptoms ?: emptySet()) }
    var note by remember { mutableStateOf(existing?.note ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("$startDate 的症状") },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Text("痛感", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PainLevel.values().forEach { level ->
                        val on = pain == level
                        FilledTonalButton(
                            onClick = { pain = level },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
                        ) {
                            Text(
                                level.label,
                                fontSize = 12.sp,
                                fontWeight = if (on) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                Text("其他症状", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Symptom.values().toList().chunked(3).forEach { rowTags ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        rowTags.forEach { tag ->
                            val on = tag in selected
                            OutlinedButton(
                                onClick = {
                                    selected = if (on) selected - tag else selected + tag
                                },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    tag.label,
                                    fontSize = 12.sp,
                                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                                    color = if (on) Color(0xFFB3555A)
                                    else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        // Keep the grid square when the last row is short.
                    }
                    Spacer(Modifier.height(6.dp))
                }

                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("备注（可不填）", fontSize = 12.sp) },
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = LocalTextStyle.current.copy(fontSize = 13.sp),
                    maxLines = 3
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onConfirm(
                    PeriodSymptom(
                        startDate = startDate,
                        pain = pain,
                        symptoms = selected,
                        note = note
                    )
                )
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

/**
 * A snapping wheel column.
 *
 * Not built on Material's DatePicker because the request was specifically for a
 * scroll wheel. It uses only stable APIs: a LazyColumn whose vertical content
 * padding is half the leftover height, so the item at the top of the viewport is
 * the centred one. After a drag settles, the list snaps to the nearest item and
 * that item is reported as the selection.
 */
@Composable
private fun WheelPicker(
    items: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    itemHeight: Dp = 36.dp,
    visibleCount: Int = 5
) {
    val lastIndex = (items.size - 1).coerceAtLeast(0)
    val state = rememberLazyListState()
    val itemHeightPx = with(LocalDensity.current) { itemHeight.toPx() }
    val outline = MaterialTheme.colorScheme.outlineVariant
    val onSurface = MaterialTheme.colorScheme.onSurface

    // Follow selection changes that originate outside the wheel, e.g. the day
    // count shrinking when a shorter month is chosen.
    LaunchedEffect(selectedIndex, items.size) {
        val target = selectedIndex.coerceIn(0, lastIndex)
        if (state.firstVisibleItemIndex != target || state.firstVisibleItemScrollOffset != 0) {
            state.scrollToItem(target)
        }
    }

    // Snap to the nearest row once scrolling stops, then publish the selection.
    LaunchedEffect(state, items.size) {
        snapshotFlow {
            Triple(
                state.isScrollInProgress,
                state.firstVisibleItemIndex,
                state.firstVisibleItemScrollOffset
            )
        }.collect { (scrolling, index, offset) ->
            if (scrolling) return@collect
            if (offset != 0) {
                val target = (if (offset > itemHeightPx / 2f) index + 1 else index)
                    .coerceIn(0, lastIndex)
                state.animateScrollToItem(target)
            } else {
                val settled = index.coerceIn(0, lastIndex)
                if (settled != selectedIndex) onSelected(settled)
            }
        }
    }

    Box(
        modifier.height(itemHeight * visibleCount),
        contentAlignment = Alignment.Center
    ) {
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = itemHeight * (visibleCount / 2))
        ) {
            items(items.size) { index ->
                val isCentred = index == selectedIndex
                Box(
                    Modifier.fillMaxWidth().height(itemHeight),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = items[index],
                        fontSize = if (isCentred) 17.sp else 14.sp,
                        fontWeight = if (isCentred) FontWeight.Bold else FontWeight.Normal,
                        color = if (isCentred) onSurface else outline
                    )
                }
            }
        }
        // Selection band.
        Box(
            Modifier
                .fillMaxWidth()
                .height(itemHeight)
                .border(1.dp, outline, RoundedCornerShape(6.dp))
        )
    }
}

/**
 * Records a period with wheel pickers instead of a typed date.
 *
 * Typing YYYY-MM-DD was both slow and error-prone; the wheels cannot produce an
 * invalid date, the day column follows the chosen month (leap years included),
 * and the length defaults to the user's own average.
 */
@Composable
private fun AddPeriodDialog(
    defaultLength: Int,
    onDismiss: () -> Unit,
    onConfirm: (String, Int) -> Unit
) {
    val today = remember { LocalDate.now() }
    val years = remember(today) { ((today.year - 5)..(today.year + 1)).toList() }
    val lengthOptions = remember { (2..10).toList() }

    var yearIndex by remember { mutableStateOf(years.indexOf(today.year).coerceAtLeast(0)) }
    var monthIndex by remember { mutableStateOf(today.monthValue - 1) }
    var dayIndex by remember { mutableStateOf(today.dayOfMonth - 1) }
    var lengthIndex by remember {
        mutableStateOf(lengthOptions.indexOf(defaultLength).takeIf { it >= 0 } ?: 4)
    }

    val year = years[yearIndex]
    val month = monthIndex + 1
    val daysInMonth = remember(year, month) { YearMonth.of(year, month).lengthOfMonth() }
    val day = (dayIndex + 1).coerceIn(1, daysInMonth)
    val length = lengthOptions[lengthIndex.coerceIn(0, lengthOptions.lastIndex)]

    fun jumpTo(date: LocalDate) {
        years.indexOf(date.year).takeIf { it >= 0 }?.let { yearIndex = it }
        monthIndex = date.monthValue - 1
        dayIndex = date.dayOfMonth - 1
    }

    // Keep the day wheel inside the chosen month.
    LaunchedEffect(year, month) {
        if (dayIndex > daysInMonth - 1) dayIndex = daysInMonth - 1
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("按日期录入经期") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { jumpTo(today) }) { Text("今天") }
                    TextButton(onClick = { jumpTo(today.minusDays(1)) }) { Text("昨天") }
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    WheelPicker(
                        items = years.map { it.toString() },
                        selectedIndex = yearIndex,
                        onSelected = { yearIndex = it },
                        modifier = Modifier.weight(1.3f)
                    )
                    WheelPicker(
                        items = (1..12).map { it.toString() },
                        selectedIndex = monthIndex,
                        onSelected = { monthIndex = it },
                        modifier = Modifier.weight(1f)
                    )
                    WheelPicker(
                        items = (1..daysInMonth).map { it.toString() },
                        selectedIndex = (dayIndex).coerceIn(0, daysInMonth - 1),
                        onSelected = { dayIndex = it },
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(Modifier.height(10.dp))
                Text(
                    "经期持续",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                WheelPicker(
                    items = lengthOptions.map { "$it 天" },
                    selectedIndex = lengthIndex,
                    onSelected = { lengthIndex = it },
                    modifier = Modifier.fillMaxWidth(0.55f),
                    itemHeight = 32.dp,
                    visibleCount = 3
                )

                Spacer(Modifier.height(10.dp))
                Text(
                    // Braces are required: Kotlin treats CJK characters as
                    // identifier characters, so "$year年" would parse as a
                    // variable named "year年".
                    "${year}年${month}月${day}日 · 持续 $length 天",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onConfirm(LocalDate.of(year, month, day).toString(), length)
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
