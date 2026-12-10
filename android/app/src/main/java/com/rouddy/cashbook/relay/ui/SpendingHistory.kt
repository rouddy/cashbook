package com.rouddy.cashbook.relay.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.rouddy.cashbook.relay.book.MonthlySummary
import com.rouddy.cashbook.relay.book.RefData
import com.rouddy.cashbook.relay.book.amountText
import com.rouddy.cashbook.relay.book.compactWon
import com.rouddy.cashbook.relay.book.monthTitle
import java.time.YearMonth
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong

private val CATEGORY_COLORS = listOf(
    Color(0xFF228269), Color(0xFFB66518), Color(0xFF8B55B1), Color(0xFFBC4F69), Color(0xFF207D97),
    Color(0xFF83832C), Color(0xFF6D6056), Color(0xFF5364BE), Color(0xFFAB4E2C), Color(0xFF63814D),
    Color(0xFFA3528F),
)

private data class HistoryCategory(val id: Int?, val name: String, val color: Color)
private data class HistoryColumn(val month: YearMonth, val values: Map<Int?, Long>) {
    val total = values.values.sum()
    val positive = values.values.sumOf { it.coerceAtLeast(0L) }
    val negative = values.values.sumOf { it.coerceAtMost(0L) }
}

@Composable
internal fun SpendingHistory(s: MonthlySummary, ref: RefData, onMonthChange: (YearMonth) -> Unit, modifier: Modifier = Modifier) {
    val accent = chartColors().accent
    val totals = remember(s.history) { s.history.map { it.projectedByCategory } }
    val categories = remember(totals, s.ledgerId, ref, accent) {
        totals.flatMap { it.keys }.distinct().sortedWith(nullsLast(naturalOrder())).mapIndexed { index, id ->
            val category = ref.category(id)
            val ledger = if (s.ledgerId == null) ref.ledger(category?.ledgerId) else null
            val name = listOfNotNull(ledger?.name, category?.name ?: "미분류").joinToString(" · ")
            val color = when (index) {
                0 -> accent
                in 1..CATEGORY_COLORS.size -> CATEGORY_COLORS[index - 1]
                else -> Color.hsl((index * 137.5f) % 360f, 0.58f, 0.43f)
            }
            HistoryCategory(id, name, color)
        }
    }
    var hidden by rememberSaveable(s.ledgerId) { mutableStateOf(arrayListOf<Int?>()) }
    var asTable by rememberSaveable { mutableStateOf(false) }
    var selectedMonth by rememberSaveable(s.month, s.ledgerId) { mutableStateOf(s.month) }
    val visible = categories.filterNot { it.id in hidden }
    val columns = s.history.zip(totals) { month, amounts ->
        HistoryColumn(YearMonth.parse(month.month), amounts.filterKeys { it !in hidden })
    }
    val selected = columns.firstOrNull { it.month.toString() == selectedMonth }
    val nonzero = columns.map { it.total }.filter { it != 0L }
    val average = nonzero.takeIf { it.isNotEmpty() }?.average()
    Panel(
        modifier = modifier,
        title = "월별 소비 추이",
        sub = "최근 12개월 소비 (예정 포함)",
    ) {
        if (categories.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HistoryFilter(categories, hidden, onChange = { hidden = it })
                TextButton(onClick = { asTable = !asTable }) { Text(if (asTable) "차트로 보기" else "표로 보기") }
            }
        }
        when {
            categories.isEmpty() -> Text("이 기간에 표시할 소비가 없습니다")
            visible.isEmpty() -> Text("표시할 카테고리를 선택하세요")
            else -> {
                if (!asTable) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        visible.forEach { category ->
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(8.dp).background(category.color))
                                Text(category.name, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    HistoryChart(columns, visible, average, selected?.month, onSelect = { selectedMonth = it.toString() })
                }
                average?.let { Text("12개월 평균 ${amountText(it)}원", style = MaterialTheme.typography.bodySmall) }
                if (asTable) {
                    HistoryTable(columns, selected?.month, onSelect = { selectedMonth = it.toString() }) { column ->
                        HistoryDetails(column, visible, s.month, onMonthChange)
                    }
                } else if (selected != null) {
                    HorizontalDivider()
                    Text("${monthTitle(selected.month)} · ${amountText(selected.total)}원", style = MaterialTheme.typography.titleSmall)
                    HistoryDetails(selected, visible, s.month, onMonthChange)
                }
            }
        }
    }
}

@Composable
private fun HistoryFilter(categories: List<HistoryCategory>, hidden: List<Int?>, onChange: (ArrayList<Int?>) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val count = categories.count { it.id !in hidden }
    Box {
        TextButton(onClick = { expanded = true }) {
            Text(if (count == categories.size) "카테고리 전체" else "카테고리 ${count}개")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text("전체 선택") }, onClick = { onChange(arrayListOf()) })
            DropdownMenuItem(text = { Text("전체 해제") }, onClick = { onChange(ArrayList(categories.map { it.id })) })
            categories.forEach { category ->
                val checked = category.id !in hidden
                DropdownMenuItem(
                    text = { Text(category.name) },
                    trailingIcon = { Checkbox(checked = checked, onCheckedChange = null) },
                    modifier = Modifier.semantics { selected = checked },
                    onClick = { onChange(ArrayList(if (checked) hidden + category.id else hidden - category.id)) },
                )
            }
        }
    }
}

@Composable
private fun HistoryTable(
    columns: List<HistoryColumn>,
    selectedMonth: YearMonth?,
    onSelect: (YearMonth) -> Unit,
    details: @Composable (HistoryColumn) -> Unit,
) {
    Column {
        columns.asReversed().forEach { column ->
            val active = column.month == selectedMonth
            TextButton(
                onClick = { onSelect(column.month) },
                modifier = Modifier.fillMaxWidth().semantics { selected = active },
            ) {
                Text(monthTitle(column.month), Modifier.weight(1f), textAlign = TextAlign.Start)
                Text("${amountText(column.total)}원", textAlign = TextAlign.End)
            }
            if (active) details(column)
        }
    }
}

@Composable
private fun HistoryDetails(
    column: HistoryColumn,
    categories: List<HistoryCategory>,
    currentMonth: String,
    onMonthChange: (YearMonth) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        categories.forEach { category ->
            val amount = column.values[category.id] ?: 0L
            if (amount != 0L) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(category.name, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Text("${amountText(amount)}원", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (column.month.toString() != currentMonth) {
            TextButton(onClick = { onMonthChange(column.month) }) { Text("이 달로 이동") }
        }
    }
}

@Composable
private fun HistoryChart(
    columns: List<HistoryColumn>,
    categories: List<HistoryCategory>,
    average: Double?,
    selected: YearMonth?,
    onSelect: (YearMonth) -> Unit,
) {
    val colors = chartColors()
    val measurer = rememberTextMeasurer()
    val axis = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val low = columns.minOf { it.negative }
    val high = columns.maxOf { it.positive }
    val step = niceStep((high.toDouble() - low) / 4).coerceAtLeast(1.0)
    val first = floor(low / step).toInt()
    val last = ceil(high / step).toInt().coerceAtLeast(first + 1)
    val ticks = (first..last).map { measurer.measure(compactWon((it * step).roundToLong()), axis) }
    val labelWidth = ticks.maxOf { it.size.width }
    Canvas(
        Modifier.fillMaxWidth()
            .height(260.dp)
            .semantics { contentDescription = "최근 12개월 카테고리별 소비 차트, 예정 포함. 표로 보기에서 월별 값을 선택할 수 있습니다." }
            .pointerInput(columns, labelWidth, onSelect) {
                detectTapGestures { tap ->
                    val left = labelWidth + 6.dp.toPx()
                    val band = (size.width - left) / columns.size
                    if (band > 0 && tap.x >= left) {
                        val i = ((tap.x - left) / band).toInt().coerceAtMost(columns.lastIndex)
                        onSelect(columns[i].month)
                    }
                }
            },
    ) {
        val left = labelWidth + 6.dp.toPx()
        val band = (size.width - left) / columns.size
        if (band <= 0f) return@Canvas
        val barWidth = minOf(band * 0.72f, 24.dp.toPx())
        val top = 10.dp.toPx()
        val plotHeight = size.height - top - 22.dp.toPx()
        fun y(value: Double) = top + ((last - value / step) / (last - first)).toFloat() * plotHeight

        ticks.forEachIndexed { i, label ->
            val y = y((first + i) * step)
            drawLine(if (first + i == 0) colors.context else colors.grid, Offset(left, y), Offset(size.width, y))
            drawText(label, topLeft = Offset(labelWidth - label.size.width.toFloat(), y - label.size.height / 2f))
        }
        columns.forEachIndexed { index, column ->
            val cx = left + (index + 0.5f) * band
            var positive = 0.0
            var negative = 0.0
            categories.forEach { category ->
                val value = column.values[category.id] ?: 0L
                if (value != 0L) {
                    val base = if (value > 0) positive else negative
                    val end = base + value
                    if (value > 0) positive = end else negative = end
                    val topY = y(maxOf(base, end))
                    drawRect(
                        category.color.copy(alpha = if (column.month == selected) 1f else 0.72f),
                        topLeft = Offset(cx - barWidth / 2, topY),
                        size = Size(barWidth, y(minOf(base, end)) - topY),
                    )
                }
            }
            if (index % 3 == 0 || index == columns.lastIndex) {
                val label = measurer.measure("${column.month.monthValue}월", axis)
                val x = (cx - label.size.width / 2f).coerceIn(left, (size.width - label.size.width).coerceAtLeast(left))
                drawText(label, topLeft = Offset(x, size.height - label.size.height))
            }
        }
        average?.let {
            val y = y(it)
            drawLine(colors.context, Offset(left, y), Offset(size.width, y), strokeWidth = 2.dp.toPx())
        }
    }
}
