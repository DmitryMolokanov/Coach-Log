package ru.training.tracker

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

private enum class Period(val label: String) {
    DAY("День"), WEEK("Неделя"), MONTH("Месяц"), QUARTER("Квартал"), YEAR("Год"), CUSTOM("Диапазон")
}

private data class Totals(val groupCount: Int, val personalCount: Int, val group: Long, val personal: Long) {
    val amount get() = group + personal
    val count get() = groupCount + personalCount
}

private fun List<Visit>.totals(): Totals {
    val (group, personal) = partition { it.kind == Kind.GROUP }
    return Totals(group.size, personal.size, group.sumOf(Visit::amount), personal.sumOf(Visit::amount))
}

private data class Bucket(val date: LocalDate, val totals: Totals)

private enum class Interval {
    DAY, WEEK, MONTH;

    val detailPeriod: Period
        get() = when (this) {
            DAY -> Period.DAY
            WEEK -> Period.WEEK
            MONTH -> Period.MONTH
        }

    fun start(date: LocalDate): LocalDate = when (this) {
        DAY -> date
        WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        MONTH -> date.withDayOfMonth(1)
    }

}

private enum class Metric(val label: String) {
    INCOME("Поступления"), VISITS("Посещения");

    fun parts(totals: Totals): Pair<Long, Long> = when (this) {
        INCOME -> totals.group to totals.personal
        VISITS -> totals.groupCount.toLong() to totals.personalCount.toLong()
    }

    fun display(value: Long) = if (this == INCOME) money(value) else "$value пос."
}

private val russian = Locale.forLanguageTag("ru-RU")
private val shortDate = DateTimeFormatter.ofPattern("dd.MM", russian)
private val fullDate = DateTimeFormatter.ofPattern("dd.MM.yyyy", russian)
private val shortMonth = DateTimeFormatter.ofPattern("LLL", russian)
private val fullMonth = DateTimeFormatter.ofPattern("LLLL yyyy", russian)

private fun bucketLabel(date: LocalDate, interval: Interval, from: LocalDate, to: LocalDate, compact: Boolean = false): String =
    when (interval) {
        Interval.DAY -> date.format(if (compact) shortDate else fullDate)
        Interval.WEEK -> "${maxOf(date, from).format(shortDate)}–${minOf(date.plusDays(6), to).format(shortDate)}"
        Interval.MONTH -> date.format(if (compact) shortMonth else fullMonth)
    }

@Composable
internal fun Statistics(visits: List<Visit>, modifier: Modifier, clientName: String? = null) {
    var periodIndex by rememberSaveable { mutableIntStateOf(Period.MONTH.ordinal) }
    var anchorText by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var fromText by rememberSaveable { mutableStateOf(LocalDate.now().withDayOfMonth(1).toString()) }
    var toText by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var view by rememberSaveable { mutableIntStateOf(0) }
    var metricIndex by rememberSaveable { mutableIntStateOf(0) }
    val metric = Metric.entries[metricIndex]
    val anchor = LocalDate.parse(anchorText)
    val period = Period.entries[periodIndex]
    val (from, to) = when (period) {
        Period.DAY -> anchor to anchor
        Period.WEEK -> {
            val start = Interval.WEEK.start(anchor)
            start to start.plusDays(6)
        }
        Period.MONTH -> anchor.withDayOfMonth(1) to anchor.withDayOfMonth(anchor.lengthOfMonth())
        Period.QUARTER -> {
            val start = anchor.withDayOfMonth(1).withMonth((anchor.monthValue - 1) / 3 * 3 + 1)
            start to start.plusMonths(3).minusDays(1)
        }
        Period.YEAR -> anchor.withDayOfYear(1) to anchor.withMonth(12).withDayOfMonth(31)
        Period.CUSTOM -> LocalDate.parse(fromText) to LocalDate.parse(toText)
    }
    val interval = when (period) {
        Period.DAY, Period.WEEK -> Interval.DAY
        Period.MONTH, Period.QUARTER -> Interval.WEEK
        Period.YEAR -> Interval.MONTH
        Period.CUSTOM -> {
            val days = ChronoUnit.DAYS.between(from, to) + 1
            when {
                days <= 31 -> Interval.DAY
                days <= 92 -> Interval.WEEK
                else -> Interval.MONTH
            }
        }
    }
    val selected = remember(visits, from, to) { visits.filter { it.day in from..to } }
    val totals = remember(selected) { selected.totals() }
    val buckets = remember(selected, interval) {
        selected.groupBy { interval.start(it.day) }
            .toSortedMap()
            .map { (date, visits) -> Bucket(date, visits.totals()) }
    }
    LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (clientName != null) {
            item { Text(clientName, style = MaterialTheme.typography.headlineSmall) }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MenuChoice(Period.entries.map(Period::label), periodIndex, Modifier.weight(1f)) { periodIndex = it }
                MenuChoice(listOf("График", "Таблица"), view, Modifier.weight(1f)) { view = it }
            }
            if (period == Period.CUSTOM) {
                Column {
                    DateButton(from, "С ${from.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))}") {
                        fromText = it.toString()
                        if (it > to) toText = it.toString()
                    }
                    DateButton(to, "По ${to.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))}") {
                        toText = it.toString()
                        if (it < from) fromText = it.toString()
                    }
                }
            } else {
                DateButton(anchor, onChange = { anchorText = it.toString() })
                Text(if (from == to) from.toString() else "$from — $to",
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(money(totals.amount), style = MaterialTheme.typography.headlineMedium)
                    Text("Всего посещений: ${totals.count}")
                    Text("Групповые · ${totals.groupCount} · ${money(totals.group)}")
                    Text("Персональные · ${totals.personalCount} · ${money(totals.personal)}")
                }
            }
        }
        if (buckets.isEmpty()) item { Text("За выбранный период посещений нет.") }
        if (buckets.isNotEmpty() && view == 1) {
            item { TableRow("Период", "Групповые", "Персональные", "Всего") }
            items(buckets, key = { it.date }) { bucket ->
                val data = bucket.totals
                TableRow(bucketLabel(bucket.date, interval, from, to),
                    "${money(data.group)}\n${data.groupCount} пос.",
                    "${money(data.personal)}\n${data.personalCount} пос.",
                    "${money(data.amount)}\n${data.count} пос.")
                HorizontalDivider()
            }
        }
        if (buckets.isNotEmpty() && view == 0) {
            item { MenuChoice(Metric.entries.map(Metric::label), metricIndex) { metricIndex = it } }
            item {
                key(period, from, to) {
                    BarChart(
                        buckets,
                        metric,
                        label = { bucketLabel(it, interval, from, to, compact = true) },
                        accessibleLabel = { bucketLabel(it, interval, from, to) },
                        onBucketClick = if (period == Period.DAY) null else { date ->
                            anchorText = maxOf(date, from).toString()
                            periodIndex = interval.detailPeriod.ordinal
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun BarChart(
    buckets: List<Bucket>,
    metric: Metric,
    label: (LocalDate) -> String,
    accessibleLabel: (LocalDate) -> String,
    onBucketClick: ((LocalDate) -> Unit)?
) {
    val groupColor = MaterialTheme.colorScheme.tertiary
    val personalColor = MaterialTheme.colorScheme.primaryContainer
    val baseline = MaterialTheme.colorScheme.outlineVariant
    val peak = buckets.maxOf {
        val (group, personal) = metric.parts(it.totals)
        group + personal
    }.coerceAtLeast(1L)
    val labelStyle = MaterialTheme.typography.labelSmall

    Column(Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ChartLegend("Групповые", groupColor)
            ChartLegend("Персональные", personalColor)
        }
        Spacer(Modifier.height(8.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columnWidth = (maxWidth / buckets.size).coerceIn(76.dp, 120.dp)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.Center
            ) {
                buckets.forEach { bucket ->
                    val (group, personal) = metric.parts(bucket.totals)
                    val column = Modifier.width(columnWidth).semantics {
                            contentDescription = "${accessibleLabel(bucket.date)}. " +
                                "Групповые: ${metric.display(group)}. Персональные: ${metric.display(personal)}."
                    }
                    Column(
                        if (onBucketClick == null) column else column.clickable(onClickLabel = "Открыть подробности") {
                            onBucketClick(bucket.date)
                        },
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(Modifier.height(32.dp).padding(horizontal = 2.dp), contentAlignment = Alignment.BottomCenter) {
                            Text(metric.display(group + personal), style = labelStyle, textAlign = TextAlign.Center)
                        }
                        Canvas(Modifier.fillMaxWidth().height(132.dp)) {
                            val width = size.width * 0.58f
                            val groupHeight = size.height * group.toFloat() / peak
                            val personalHeight = size.height * personal.toFloat() / peak
                            val left = (size.width - width) / 2
                            drawRect(groupColor, Offset(left, size.height - groupHeight), Size(width, groupHeight))
                            drawRect(personalColor, Offset(left, size.height - groupHeight - personalHeight), Size(width, personalHeight))
                            drawLine(baseline, Offset(0f, size.height - 1), Offset(size.width, size.height - 1))
                        }
                        Text(label(bucket.date), Modifier.padding(top = 4.dp), style = labelStyle, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

@Composable
private fun TableRow(date: String, group: String, personal: String, total: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val style = MaterialTheme.typography.labelSmall
        Text(date, Modifier.weight(1.1f), style = style)
        Text(group, Modifier.weight(1f), style = style)
        Text(personal, Modifier.weight(1.15f), style = style)
        Text(total, Modifier.weight(1f), style = style)
    }
}

@Composable
private fun ChartLegend(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.size(10.dp)) { drawCircle(color) }
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}
