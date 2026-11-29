package com.example.myapplication.pw22.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.myapplication.journal.PowerSource
import com.example.myapplication.pw22.domain.TimeBucket
import com.example.myapplication.ui.theme.SourceColors
import com.github.mikephil.charting.charts.CombinedChart
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.components.YAxis
import com.github.mikephil.charting.data.BarData
import com.github.mikephil.charting.data.BarDataSet
import com.github.mikephil.charting.data.BarEntry
import com.github.mikephil.charting.data.CombinedData
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.data.LineData
import com.github.mikephil.charting.data.LineDataSet
import com.github.mikephil.charting.formatter.IndexAxisValueFormatter
import com.github.mikephil.charting.highlight.Highlight
import com.github.mikephil.charting.listener.OnChartValueSelectedListener
import kotlin.math.roundToInt

fun PowerSource.chartColor() = when (this) {
    PowerSource.GENSET -> SourceColors.GENSET
    PowerSource.UPS -> SourceColors.UPS
    PowerSource.RESERVE -> SourceColors.RESERVE
}

/**
 * Графік за обраний період (MPAndroidChart у Compose через AndroidView):
 * складені стовпчики — години без мережі за джерелами живлення, лінія — витрата палива ДГУ (права вісь).
 * Дані перебудовуються лише при зміні вибірки; натискання на стовпчик передає індекс у [onSelect].
 */
@Composable
fun JournalChart(buckets: List<TimeBucket>, onSelect: (Int?) -> Unit, modifier: Modifier = Modifier) {
    val text = MaterialTheme.colorScheme.onSurface.toArgb()
    val grid = MaterialTheme.colorScheme.outlineVariant.toArgb()
    val fuelColor = MaterialTheme.colorScheme.error.toArgb()
    val select by rememberUpdatedState(onSelect)
    AndroidView(
        modifier = modifier.fillMaxWidth().height(260.dp),
        factory = { context ->
            CombinedChart(context).apply {
                description.isEnabled = false
                setNoDataText("Немає записів за період")
                drawOrder = arrayOf(CombinedChart.DrawOrder.BAR, CombinedChart.DrawOrder.LINE)
                isScaleYEnabled = false
                isDoubleTapToZoomEnabled = true
                xAxis.position = XAxis.XAxisPosition.BOTTOM
                xAxis.setDrawGridLines(false)
                xAxis.granularity = 1f
                xAxis.textColor = text
                axisLeft.textColor = text
                axisLeft.gridColor = grid
                axisLeft.axisMinimum = 0f
                axisRight.textColor = fuelColor
                axisRight.axisMinimum = 0f
                axisRight.setDrawGridLines(false)
                legend.textColor = text
                legend.isWordWrapEnabled = true
                setOnChartValueSelectedListener(object : OnChartValueSelectedListener {
                    override fun onValueSelected(e: Entry?, h: Highlight?) = select(e?.x?.roundToInt())
                    override fun onNothingSelected() = select(null)
                })
            }
        },
        update = { chart ->
            if (chart.tag == buckets) return@AndroidView
            chart.tag = buckets
            if (buckets.isEmpty()) {
                chart.clear()
                return@AndroidView
            }
            val sources = PowerSource.entries
            val bars = BarDataSet(
                buckets.mapIndexed { i, b -> BarEntry(i.toFloat(), sources.map { b.hours[it]?.toFloat() ?: 0f }.toFloatArray()) },
                "",
            ).apply {
                colors = sources.map { it.chartColor().toArgb() }
                stackLabels = sources.map { "${it.label}, год" }.toTypedArray()
                setDrawValues(false)
                axisDependency = YAxis.AxisDependency.LEFT
            }
            val fuel = LineDataSet(buckets.mapIndexed { i, b -> Entry(i.toFloat(), b.fuelL.toFloat()) }, "Паливо ДГУ, л").apply {
                color = fuelColor
                setCircleColor(fuelColor)
                circleRadius = 2.5f
                lineWidth = 2f
                setDrawValues(false)
                mode = LineDataSet.Mode.HORIZONTAL_BEZIER
                axisDependency = YAxis.AxisDependency.RIGHT
            }
            chart.data = CombinedData().apply {
                setData(BarData(bars).apply { barWidth = 0.7f })
                setData(LineData(fuel))
            }
            chart.xAxis.valueFormatter = IndexAxisValueFormatter(buckets.map { it.label })
            chart.xAxis.axisMinimum = -0.5f
            chart.xAxis.axisMaximum = buckets.size - 0.5f
            chart.xAxis.labelCount = minOf(buckets.size, 7)
            chart.fitScreen()
            chart.highlightValues(null)
            chart.animateY(500)
        },
    )
}
