package ua.kpi.tv32.reservecontrol.ui.components

import android.content.Context
import android.graphics.Color as AndroidColor
import android.widget.TextView
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.github.mikephil.charting.charts.BarLineChartBase
import com.github.mikephil.charting.charts.CombinedChart
import com.github.mikephil.charting.charts.PieChart
import com.github.mikephil.charting.components.MarkerView
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.components.YAxis
import com.github.mikephil.charting.data.BarData
import com.github.mikephil.charting.data.BarDataSet
import com.github.mikephil.charting.data.BarEntry
import com.github.mikephil.charting.data.CombinedData
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.data.LineData
import com.github.mikephil.charting.data.LineDataSet
import com.github.mikephil.charting.data.PieData
import com.github.mikephil.charting.data.PieDataSet
import com.github.mikephil.charting.data.PieEntry
import com.github.mikephil.charting.formatter.IndexAxisValueFormatter
import com.github.mikephil.charting.formatter.ValueFormatter
import com.github.mikephil.charting.highlight.Highlight
import com.github.mikephil.charting.utils.MPPointF
import ua.kpi.tv32.reservecontrol.R
import ua.kpi.tv32.reservecontrol.core.text.fixed
import ua.kpi.tv32.reservecontrol.core.text.fmt
import kotlin.math.roundToInt

/** Ряд складеного стовпчика: назва, колір і значення для кожного стовпчика. */
data class StackSeries(val label: String, val color: Int, val values: List<Double>)

/** Лінія поверх стовпчиків; [rightAxis] — окрема шкала праворуч. */
data class LineSeries(val label: String, val color: Int, val values: List<Double>, val rightAxis: Boolean = false)

/** Підказка над вибраним стовпчиком. */
private class ChartMarker(context: Context) : MarkerView(context, R.layout.chart_marker) {
    private val text: TextView = findViewById(R.id.marker_text)
    var describe: (Int) -> String = { "" }

    override fun refreshContent(e: Entry?, highlight: Highlight?) {
        text.text = e?.let { describe(it.x.roundToInt()) }.orEmpty()
        super.refreshContent(e, highlight)
    }

    override fun getOffset(): MPPointF = MPPointF(-(width / 2f), -height.toFloat() - 8f)
}

private fun BarLineChartBase<*>.applyTheme(text: Int, grid: Int) {
    description.isEnabled = false
    setNoDataText("Немає даних за період")
    setNoDataTextColor(text)
    axisLeft.textColor = text
    axisLeft.gridColor = grid
    axisLeft.axisMinimum = 0f
    val whole = object : ValueFormatter() {
        override fun getFormattedValue(value: Float) = value.toDouble().fmt()
    }
    axisLeft.valueFormatter = whole
    axisRight.valueFormatter = whole
    axisRight.axisMinimum = 0f
    axisRight.setDrawGridLines(false)
    xAxis.textColor = text
    xAxis.position = XAxis.XAxisPosition.BOTTOM
    xAxis.setDrawGridLines(false)
    xAxis.granularity = 1f
    legend.textColor = text
    legend.isWordWrapEnabled = true
}

/** Складені стовпчики з лінією (MPAndroidChart): масштабування щипком, підказка після натискання. */
@Composable
fun StackedBarChart(
    labels: List<String>,
    stacks: List<StackSeries>,
    line: LineSeries?,
    describe: (Int) -> String,
    modifier: Modifier = Modifier,
    height: Dp = 260.dp,
) {
    val text = MaterialTheme.colorScheme.onSurface.toArgb()
    val grid = MaterialTheme.colorScheme.outlineVariant.toArgb()
    val currentDescribe by rememberUpdatedState(describe)
    AndroidView(
        modifier = modifier.fillMaxWidth().height(height),
        factory = { context ->
            CombinedChart(context).apply {
                applyTheme(text, grid)
                drawOrder = arrayOf(CombinedChart.DrawOrder.BAR, CombinedChart.DrawOrder.LINE)
                isScaleYEnabled = false
                isDoubleTapToZoomEnabled = true
                marker = ChartMarker(context).also { it.chartView = this }
            }
        },
        update = { chart ->
            (chart.marker as? ChartMarker)?.describe = { currentDescribe(it) }
            // Дані перебудовуються лише тоді, коли вони справді змінились
            val key = Triple(labels, stacks, line)
            val previous = chart.tag as? Triple<*, *, *>
            if (previous == key) return@AndroidView
            chart.tag = key
            if (labels.isEmpty()) {
                chart.clear()
                return@AndroidView
            }
            val bars = BarDataSet(
                labels.indices.map { i -> BarEntry(i.toFloat(), stacks.map { it.values[i].toFloat() }.toFloatArray()) },
                "",
            ).apply {
                colors = stacks.map { it.color }
                stackLabels = stacks.map { it.label }.toTypedArray()
                setDrawValues(false)
                axisDependency = YAxis.AxisDependency.LEFT
            }
            chart.data = CombinedData().apply {
                setData(BarData(bars).apply { barWidth = 0.72f })
                if (line != null) setData(LineData(LineDataSet(
                    line.values.mapIndexed { i, v -> Entry(i.toFloat(), v.toFloat()) },
                    line.label,
                ).apply {
                    color = line.color
                    lineWidth = 2.2f
                    setDrawCircles(line.values.size <= 31)
                    circleRadius = 2.2f
                    setCircleColor(line.color)
                    setDrawValues(false)
                    mode = LineDataSet.Mode.HORIZONTAL_BEZIER
                    axisDependency = if (line.rightAxis) YAxis.AxisDependency.RIGHT else YAxis.AxisDependency.LEFT
                }))
            }
            chart.axisRight.isEnabled = line?.rightAxis == true
            chart.axisRight.textColor = line?.color ?: text
            chart.xAxis.valueFormatter = IndexAxisValueFormatter(labels)
            chart.xAxis.axisMinimum = -0.5f
            chart.xAxis.axisMaximum = labels.size - 0.5f
            chart.xAxis.labelCount = minOf(labels.size, 7)
            // Новий період — нова анімація; поповнення тих самих стовпчиків не скидає масштаб
            if (previous?.first != labels) {
                chart.highlightValues(null)
                chart.fitScreen()
                chart.animateY(400)
            }
            chart.notifyDataSetChanged()
            chart.invalidate()
        },
    )
}

/** Кільцева діаграма часток. */
@Composable
fun ShareChart(parts: List<Triple<String, Double, Int>>, center: String, modifier: Modifier = Modifier, height: Dp = 220.dp) {
    val text = MaterialTheme.colorScheme.onSurface.toArgb()
    AndroidView(
        modifier = modifier.fillMaxWidth().height(height),
        factory = { context ->
            PieChart(context).apply {
                description.isEnabled = false
                setUsePercentValues(true)
                setHoleColor(AndroidColor.TRANSPARENT)
                holeRadius = 54f
                transparentCircleRadius = 58f
                setDrawEntryLabels(false)
                setCenterTextColor(text)
                setCenterTextSize(13f)
                legend.textColor = text
                legend.isWordWrapEnabled = true
                setExtraOffsets(22f, 6f, 22f, 6f)
                isRotationEnabled = false
                rotationAngle = 180f
            }
        },
        update = { chart ->
            val visible = parts.filter { it.second > 0 }
            chart.data = PieData(PieDataSet(visible.map { PieEntry(it.second.toFloat(), it.first) }, "").apply {
                colors = visible.map { it.third }
                sliceSpace = 2f
                valueTextSize = 12f
                valueTextColor = text
                yValuePosition = PieDataSet.ValuePosition.OUTSIDE_SLICE
                valueLineColor = text
                valueFormatter = object : ValueFormatter() {
                    override fun getFormattedValue(value: Float) = "${value.toDouble().fixed(1)} %"
                }
            })
            chart.centerText = center
            chart.invalidate()
        },
    )
}
