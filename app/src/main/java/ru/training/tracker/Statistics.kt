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
import java.time.temporal.IsoFields
import java.util.Locale

private enum class Period(val label: String) {
    DAY("День"), WEEK("Неделя"), MONTH("Месяц"), QUARTER("Квартал"), YEAR("Год"), CUSTOM("Диапазон")
}

private enum class QuarterMode(val label: String, val month: Int = 0) {
    ROLLING("Последние 3 месяца"),
    WINTER("Зима", 12), SPRING("Весна", 3), SUMMER("Лето", 6), AUTUMN("Осень", 9),
    CALENDAR("Календарный квартал");

    fun start(anchor: LocalDate): LocalDate = when (this) {
        ROLLING -> anchor.withDayOfMonth(1).minusMonths(2)
        CALENDAR -> Interval.QUARTER.start(anchor)
        else -> LocalDate.of(anchor.year, month, 1)
    }

    companion object {
        fun season(start: LocalDate) = entries.first { it.month == start.monthValue }
    }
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
    DAY, WEEK, MONTH, QUARTER;

    val detailPeriod: Period
        get() = when (this) {
            DAY -> Period.DAY
            WEEK -> Period.WEEK
            MONTH -> Period.MONTH
            QUARTER -> Period.QUARTER
        }

    fun start(date: LocalDate): LocalDate = when (this) {
        DAY -> date
        WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        MONTH -> date.withDayOfMonth(1)
        QUARTER -> date.withDayOfMonth(1).withMonth((date.monthValue - 1) / 3 * 3 + 1)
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

private fun bucketLabel(date: LocalDate, interval: Interval, compact: Boolean = false): String =
    when (interval) {
        Interval.DAY -> date.format(if (compact) shortDate else fullDate)
        Interval.WEEK -> "${date.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)}-я нед."
        Interval.MONTH -> date.format(if (compact) shortMonth else fullMonth)
        Interval.QUARTER -> "${date.get(IsoFields.QUARTER_OF_YEAR)} кв." + if (compact) "" else " ${date.year}"
    }

@Composable
internal fun Statistics(visits: List<Visit>, modifier: Modifier, clientName: String? = null) {
    var periodIndex by rememberSaveable { mutableIntStateOf(Period.MONTH.ordinal) }
    var anchorText by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var fromText by rememberSaveable { mutableStateOf(LocalDate.now().withDayOfMonth(1).toString()) }
    var toText by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var view by rememberSaveable { mutableIntStateOf(0) }
    var metricIndex by rememberSaveable { mutableIntStateOf(0) }
    var quarterMode by rememberSaveable { mutableStateOf(QuarterMode.ROLLING) }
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
        Period.QUARTER -> quarterMode.start(anchor).let { it to it.plusMonths(3).minusDays(1) }
        Period.YEAR -> anchor.withDayOfYear(1) to anchor.withMonth(12).withDayOfMonth(31)
        Period.CUSTOM -> LocalDate.parse(fromText) to LocalDate.parse(toText)
    }
    val interval = when (period) {
        Period.DAY, Period.WEEK -> Interval.DAY
        Period.MONTH -> Interval.WEEK
        Period.QUARTER -> Interval.MONTH
        Period.YEAR -> Interval.QUARTER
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
    val periodTitle = when (period) {
        Period.DAY -> anchor.format(fullDate)
        Period.WEEK -> "${from.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)}-я неделя, ${from.plusDays(3).format(fullMonth)}"
        Period.MONTH -> anchor.format(fullMonth)
        Period.QUARTER -> when (quarterMode) {
            QuarterMode.ROLLING -> quarterMode.label
            QuarterMode.CALENDAR -> "${from.get(IsoFields.QUARTER_OF_YEAR)} квартал ${from.year}"
            else -> "${quarterMode.label} ${from.year}"
        }
        Period.YEAR -> anchor.year.toString()
        Period.CUSTOM -> period.label
    }

    fun movePeriod(direction: Long) {
        val nextAnchor = when (period) {
            Period.DAY -> anchor.plusDays(direction)
            Period.WEEK -> anchor.plusWeeks(direction)
            Period.MONTH -> anchor.plusMonths(direction)
            Period.YEAR -> anchor.plusYears(direction)
            Period.QUARTER -> {
                if (quarterMode.month == 0) {
                    anchor.plusMonths(3 * direction)
                } else {
                    val nextSeason = from.plusMonths(3 * direction)
                    quarterMode = QuarterMode.season(nextSeason)
                    nextSeason
                }
            }
            Period.CUSTOM -> {
                val shift = (ChronoUnit.DAYS.between(from, to) + 1) * direction
                fromText = from.plusDays(shift).toString()
                toText = to.plusDays(shift).toString()
                return
            }
        }
        anchorText = nextAnchor.toString()
    }

    LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (clientName != null) {
            item { Text(clientName, style = MaterialTheme.typography.headlineSmall) }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { movePeriod(-1) }, modifier = Modifier.semantics {
                    contentDescription = "Предыдущий период"
                }) { Text("‹", style = MaterialTheme.typography.headlineSmall) }
                MenuChoice(Period.entries.map(Period::label), periodIndex, Modifier.weight(1f)) {
                    periodIndex = it
                    if (Period.entries[it] == Period.QUARTER) quarterMode = QuarterMode.ROLLING
                }
                IconButton(onClick = { movePeriod(1) }, modifier = Modifier.semantics {
                    contentDescription = "Следующий период"
                }) { Text("›", style = MaterialTheme.typography.headlineSmall) }
            }
            MenuChoice(listOf("График", "Таблица"), view) { view = it }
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
            } else if (period == Period.DAY) {
                DateButton(anchor, periodTitle) { anchorText = it.toString() }
            } else if (period == Period.QUARTER) {
                val choices = QuarterMode.entries.filter { it != QuarterMode.CALENDAR || quarterMode == it }
                MenuChoice(choices.map { if (it == quarterMode) periodTitle else it.label }, choices.indexOf(quarterMode)) {
                    quarterMode = choices[it]
                }
                if (quarterMode == QuarterMode.ROLLING) {
                    Text("${from.format(fullMonth)} — ${to.format(fullMonth)}", style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                Text(periodTitle, style = MaterialTheme.typography.titleMedium)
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
                TableRow(bucketLabel(bucket.date, interval),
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
                        label = { bucketLabel(it, interval, compact = true) },
                        accessibleLabel = { bucketLabel(it, interval) },
                        onBucketClick = if (period == Period.DAY) null else { date ->
                            anchorText = maxOf(date, from).toString()
                            periodIndex = interval.detailPeriod.ordinal
                            if (interval == Interval.QUARTER) quarterMode = QuarterMode.CALENDAR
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
