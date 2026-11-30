package ua.kpi.tv32.reservecontrol.data.files

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import ua.kpi.tv32.reservecontrol.core.text.fixed
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.calc.JournalAnalytics
import ua.kpi.tv32.reservecontrol.domain.calc.ReserveAssessor
import ua.kpi.tv32.reservecontrol.domain.model.OutageEvent
import ua.kpi.tv32.reservecontrol.domain.model.OutageStatus
import ua.kpi.tv32.reservecontrol.domain.model.Readiness
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import ua.kpi.tv32.reservecontrol.domain.report.PageBreaker
import ua.kpi.tv32.reservecontrol.domain.report.ReportData
import ua.kpi.tv32.reservecontrol.domain.report.ReportRules
import ua.kpi.tv32.reservecontrol.domain.report.ReportSection
import java.io.OutputStream
import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/**
 * Генерація PDF-звіту штатним android.graphics.pdf.PdfDocument: кожна сторінка — Canvas,
 * на якому текст розміщується через StaticLayout (перенесення рядків, кирилиця), таблиці та
 * графіки малюються векторно (без растрових зображень — менший файл і чіткий друк).
 *
 * Звіт формується у два проходи: перший лише розмічає сторінки (без малювання), щоб дізнатися
 * загальну кількість сторінок і сторінки розділів для змісту; другий — малює з нумерацією «X з Y».
 */
class PdfReportWriter {

    data class Result(val pages: Int, val sectionPages: Map<ReportSection, Int>)

    fun write(data: ReportData, out: OutputStream, onProgress: (Float) -> Unit = {}, checkCancelled: () -> Unit = {}): Result {
        val dry = Builder(data, null, 0, emptyMap(), {}, checkCancelled).apply { render() }
        val document = PdfDocument()
        try {
            Builder(data, document, dry.pageCount, dry.sectionStarts, { onProgress(it / dry.pageCount.toFloat()) }, checkCancelled).render()
            checkCancelled()
            document.writeTo(out)
        } finally {
            document.close()
        }
        return Result(dry.pageCount, dry.sectionStarts)
    }

    private class Builder(
        private val data: ReportData,
        private val document: PdfDocument?,
        private val totalPages: Int,
        private val toc: Map<ReportSection, Int>,
        private val onPage: (Int) -> Unit,
        private val checkCancelled: () -> Unit,
    ) {
        var pageCount = 0
        val sectionStarts = linkedMapOf<ReportSection, Int>()
        private var page: PdfDocument.Page? = null
        private var canvas: Canvas? = null
        private var y = 0f

        private val regular = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT; color = INK }
        private val bold = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD; color = INK }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val sections = ReportSection.entries.filter { it in data.request.sections }

        fun render() {
            titlePage()
            sections.forEachIndexed { index, section ->
                newPage()
                sectionStarts[section] = pageCount
                heading("${index + 1}. ${section.title}")
                when (section) {
                    ReportSection.SUMMARY -> summary()
                    ReportSection.TABLE -> table()
                    ReportSection.CHARTS -> charts()
                    ReportSection.READINESS -> readiness()
                    ReportSection.PHOTOS -> photos()
                    ReportSection.CONCLUSIONS -> conclusions()
                }
            }
            finishPage()
        }

        private fun period() = "${TimeText.date(data.request.period.first)} – ${TimeText.date(data.request.period.last)}"

        private fun num(value: Double, decimals: Int) = value.fixed(decimals)

        // ---------- Сторінки ----------

        private fun newPage() {
            finishPage()
            checkCancelled()
            pageCount++
            if (document != null) {
                page = document.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageCount).create())
                canvas = page!!.canvas
            }
            y = TOP
            if (pageCount > 1) decorate()
                    }

        private fun finishPage() {
            page?.let {
                document?.finishPage(it)
                onPage(pageCount)
            }
            page = null
            canvas = null
        }

        /** Колонтитули: об'єкт і період зверху, дата формування та «Сторінка X з Y» знизу. */
        private fun decorate() {
            val c = canvas ?: return
            regular.textSize = 8f
            regular.color = MUTED
            c.drawText("Система аварійного електропостачання · ${data.request.title}", MARGIN, 34f, regular)
            val period = period()
            c.drawText(period, PAGE_W - MARGIN - regular.measureText(period), 34f, regular)
            stroke.color = LINE
            stroke.strokeWidth = 0.6f
            c.drawLine(MARGIN, 40f, PAGE_W - MARGIN, 40f, stroke)
            c.drawLine(MARGIN, PAGE_H - 36f, PAGE_W - MARGIN, PAGE_H - 36f, stroke)
            c.drawText("Сформовано ${TimeText.dateTime(data.generatedAt)} · РезервКонтроль", MARGIN, PAGE_H - 24f, regular)
            val number = "Сторінка $pageCount з $totalPages"
            c.drawText(number, PAGE_W - MARGIN - regular.measureText(number), PAGE_H - 24f, regular)
            regular.color = INK
        }

        private fun titlePage() {
            newPage()
            val c = canvas
            fill.color = NAVY
            c?.drawRect(0f, 0f, PAGE_W.toFloat(), 210f, fill)
            // Емблема: блискавка в колі
            stroke.color = Color.WHITE
            stroke.strokeWidth = 4f
            c?.drawCircle(PAGE_W - 90f, 105f, 44f, stroke)
            fill.color = AMBER
            c?.drawPath(Path().apply {
                moveTo(PAGE_W - 84f, 72f); lineTo(PAGE_W - 108f, 110f); lineTo(PAGE_W - 92f, 110f)
                lineTo(PAGE_W - 96f, 140f); lineTo(PAGE_W - 70f, 100f); lineTo(PAGE_W - 86f, 100f); close()
            }, fill)
            y = 60f
            text("ЗВІТ", MARGIN, CONTENT_W - 120f, 14f, bold, Color.argb(200, 255, 255, 255))
            text("про стан системи аварійного електропостачання", MARGIN, CONTENT_W - 120f, 22f, bold, Color.WHITE)
            text(data.request.title, MARGIN, CONTENT_W - 120f, 14f, regular, Color.argb(230, 255, 255, 255))
            y = 240f
            keyValue("Об'єктів у звіті", data.sites.size.toString())
            keyValue("Період", "${period()} (${data.days} діб)")
            keyValue("Відповідальний", data.request.responsible.ifBlank { "—" })
            keyValue("Сформовано", TimeText.dateTime(data.generatedAt))
            keyValue("Записів журналу", data.events.size.toString())
            y += 24f
            heading("Зміст")
            sections.forEachIndexed { index, section ->
                val label = "${index + 1}. ${section.title}"
                val number = toc[section]?.toString() ?: "…"
                regular.textSize = 11f
                canvas?.let { cv ->
                    cv.drawText(label, MARGIN, y + 11f, regular)
                    val numW = regular.measureText(number)
                    cv.drawText(number, PAGE_W - MARGIN - numW, y + 11f, regular)
                    // Крапкові «провідники» між назвою розділу та номером сторінки
                    val dotsStart = MARGIN + regular.measureText(label) + 6f
                    var x = dotsStart
                    while (x < PAGE_W - MARGIN - numW - 6f) { cv.drawText(".", x, y + 11f, regular); x += 4f }
                }
                y += 18f
            }
            y += 20f
            text(
                "Звіт сформовано автоматично на основі журналу відключень, реєстру об'єктів і фото обладнання.",
                MARGIN, CONTENT_W, 9f, regular, MUTED,
            )
        }

        // ---------- Розділи ----------

        private fun summary() {
            val s = data.stats
            keyValue("Кількість відключень", s.count.toString())
            keyValue("Тривалість роботи від резерву", "${num(s.hours, 1)} год")
            keyValue("Доступність мережі", "${num(data.availability, 2)} %")
            keyValue("Енергія від резервних джерел", "${num(s.energyKwh, 0)} кВт·год")
            keyValue("Витрата палива ДГУ", "${num(s.fuelL, 1)} л")
            keyValue("Середня тривалість відключення", "${num(s.averageMin, 0)} хв")
            keyValue("Збої АВР / затримки пуску", "${data.events.count { it.status == OutageStatus.FAILED }} / ${data.events.count { it.status == OutageStatus.DELAYED }}")
            keyValue("Випробування АВР", data.testRuns.toString())
            y += 16f
            subheading("Розподіл за джерелами живлення")
            val columns = listOf("Джерело" to 150f, "Відключень" to 80f, "Годин" to 80f, "Енергія, кВт·год" to 110f, "Паливо, л" to 91f)
            tableHeader(columns)
            JournalAnalytics.SOURCES.forEachIndexed { i, src ->
                val list = data.events.filter { it.source == src }
                tableRow(
                    columns,
                    listOf(src.label, list.size.toString(), num(list.sumOf { it.durationMin } / 60.0, 1), num(list.sumOf { it.energyKwh }, 0), num(list.sumOf { it.fuelL }, 1)),
                    zebra = i % 2 == 1,
                    marker = src.color(),
                )
            }
        }

        private fun table() {
            val columns = listOf(
                "№" to 22f, "Дата" to 54f, "Поч." to 32f, "Об'єкт" to 110f, "хв" to 28f, "Джерело" to 50f, "Причина" to 82f,
                "кВт" to 36f, "Паливо, л" to 42f, "Стан" to 55f,
            )
            if (data.events.isEmpty()) {
                text("За обраний період записів немає.", MARGIN, CONTENT_W, 10f, regular, MUTED)
                return
            }
            val pages = PageBreaker.paginate(List(data.events.size + 1) { ROW_H }, BOTTOM - y, BOTTOM - TOP, ROW_H)
            var index = 0
            pages.forEachIndexed { p, rows ->
                if (p > 0) newPage()
                if (rows.isEmpty()) return@forEachIndexed
                tableHeader(columns)
                rows.forEach { row ->
                    checkCancelled()
                    if (row < data.events.size) {
                        val r = data.events[row]
                        tableRow(columns, recordCells(++index, r), zebra = row % 2 == 1, alert = r.status != OutageStatus.OK)
                    } else {
                        val s = data.stats
                        tableRow(columns, listOf("", "Разом", "", "${s.count} подій", data.events.sumOf { it.durationMin }.toString(), "", "", "", num(s.fuelL, 1), ""), zebra = false, boldRow = true)
                    }
                }
            }
        }

        private fun recordCells(n: Int, r: OutageEvent) = listOf(
            n.toString(), TimeText.date(r.startedAt), TimeText.time(r.startedAt), data.siteName(r.facilityId), r.durationMin.toString(), r.source.label, r.cause.label,
            num(r.loadKw, 0), num(r.fuelL, 1), r.status.label,
        )

        /** Стан резерву кожного об'єкта на момент формування звіту. */
        private fun readiness() {
            val columns = listOf("Об'єкт" to 150f, "Категорія" to 120f, "Навант., кВт" to 60f, "Автономність" to 80f, "Норма, год" to 50f, "Готовність" to 51f)
            tableHeader(columns)
            data.sites.forEachIndexed { i, site ->
                if (y + ROW_H > BOTTOM) { newPage(); tableHeader(columns) }
                val a = ReserveAssessor.assess(site)
                tableRow(
                    columns,
                    listOf(site.facility.name, site.facility.category.label, num(a.loadKw, 0), TimeText.hours(a.totalHours), num(a.requiredHours, 0), a.readiness.label),
                    zebra = i % 2 == 1,
                    alert = a.readiness == Readiness.CRITICAL,
                )
            }
        }

        private fun charts() {
            subheading(if (data.days > JournalAnalytics.DAILY_LIMIT) "Години роботи від резерву по тижнях" else "Години роботи від резерву по днях")
            barChart(MARGIN, y, CONTENT_W, 220f)
            y += 250f
            val half = (CONTENT_W - 20f) / 2
            val top = y
            subheading("Енергія за джерелами")
            donut(MARGIN, y, half, 190f)
            y = top
            text("Накопичена витрата палива, л", MARGIN + half + 20f, half, 11f, bold, INK)
            fuelLine(MARGIN + half + 20f, y + 4f, half, 180f)
            y = top + 220f
        }

        private fun photos() {
            if (data.photos.isEmpty()) {
                text("Фото обладнання не додано.", MARGIN, CONTENT_W, 10f, regular, MUTED)
                return
            }
            val cellW = (CONTENT_W - 16f) / 2
            val cellH = 200f
            data.photos.take(MAX_PHOTOS).forEachIndexed { i, photo ->
                checkCancelled()
                val col = i % 2
                if (col == 0 && i > 0) y += cellH + 34f
                if (y + cellH + 30f > BOTTOM) { newPage(); heading("${sections.indexOf(ReportSection.PHOTOS) + 1}. ${ReportSection.PHOTOS.title} (продовження)") }
                val x = MARGIN + col * (cellW + 16f)
                val c = canvas
                if (c != null) {
                    // Фото зменшується до ~900 px перед вставкою: PDF не роздувається, пам'ять не переповнюється
                    val bitmap = ImageOptimizer.thumbnail(photo.file, 900)
                    if (bitmap != null) {
                        val scale = minOf(cellW / bitmap.width, cellH / bitmap.height)
                        val w = bitmap.width * scale
                        val h = bitmap.height * scale
                        val rect = RectF(x + (cellW - w) / 2, y + (cellH - h) / 2, x + (cellW + w) / 2, y + (cellH + h) / 2)
                        c.drawBitmap(bitmap, null, rect, Paint(Paint.FILTER_BITMAP_FLAG))
                        bitmap.recycle()
                    }
                    stroke.color = LINE
                    c.drawRect(x, y, x + cellW, y + cellH, stroke)
                }
                val saved = y
                y += cellH + 4f
                text(photo.caption, x, cellW, 9f, regular, MUTED)
                y = saved
            }
            y += cellH + 40f
        }

        private fun conclusions() {
            ReportRules.conclusions(data).forEach { line ->
                checkCancelled()
                if (y + 40f > BOTTOM) newPage()
                bullet(line)
            }
            y += 30f
            if (y + 60f > BOTTOM) newPage()
            text("Відповідальний за систему аварійного живлення:", MARGIN, CONTENT_W, 10f, regular, INK)
            y += 18f
            canvas?.drawLine(MARGIN, y, MARGIN + 180f, y, stroke.apply { color = INK; strokeWidth = 0.8f })
            text(data.request.responsible.ifBlank { "ПІБ" }, MARGIN + 200f, CONTENT_W - 200f, 10f, regular, INK)
        }

        // ---------- Примітиви ----------

        /** Текст із перенесенням рядків по ширині [width]; повертає висоту і зсуває курсор [y]. */
        private fun text(value: String, x: Float, width: Float, size: Float, paint: TextPaint, color: Int, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL): Float {
            paint.textSize = size
            paint.color = color
            val layout = StaticLayout.Builder.obtain(value, 0, value.length, paint, width.toInt()).setAlignment(align).build()
            canvas?.let { c ->
                c.save()
                c.translate(x, y)
                layout.draw(c)
                c.restore()
            }
            y += layout.height + 4f
            paint.color = INK
            return layout.height.toFloat()
        }

        private fun heading(value: String) {
            text(value, MARGIN, CONTENT_W, 15f, bold, NAVY)
            fill.color = AMBER
            canvas?.drawRect(MARGIN, y, MARGIN + 60f, y + 2.5f, fill)
            y += 12f
        }

        private fun subheading(value: String) = text(value, MARGIN, CONTENT_W, 11.5f, bold, INK).also { y += 2f }

        private fun keyValue(key: String, value: String) {
            regular.textSize = 10.5f
            bold.textSize = 10.5f
            canvas?.drawText(key, MARGIN, y + 11f, regular.apply { color = MUTED })
            canvas?.drawText(value, MARGIN + 210f, y + 11f, bold.apply { color = INK })
            regular.color = INK
            stroke.color = LINE
            stroke.strokeWidth = 0.4f
            canvas?.drawLine(MARGIN, y + 16f, PAGE_W - MARGIN, y + 16f, stroke)
            y += 20f
        }

        private fun bullet(value: String) {
            fill.color = AMBER
            canvas?.drawCircle(MARGIN + 4f, y + 7f, 2.5f, fill)
            text(value, MARGIN + 14f, CONTENT_W - 14f, 10.5f, regular, INK)
            y += 4f
        }

        private fun tableHeader(columns: List<Pair<String, Float>>) {
            fill.color = NAVY
            canvas?.drawRect(MARGIN, y, MARGIN + columns.sumOf { it.second.toDouble() }.toFloat(), y + ROW_H, fill)
            bold.textSize = 7.5f
            bold.color = Color.WHITE
            var x = MARGIN
            columns.forEach { (title, w) ->
                canvas?.drawText(fit(title, w - 6f, bold), x + 3f, y + ROW_H - 5f, bold)
                x += w
            }
            bold.color = INK
            y += ROW_H
        }

        private fun tableRow(columns: List<Pair<String, Float>>, cells: List<String>, zebra: Boolean, alert: Boolean = false, boldRow: Boolean = false, marker: Int? = null) {
            val width = columns.sumOf { it.second.toDouble() }.toFloat()
            if (zebra || boldRow) {
                fill.color = if (boldRow) Color.rgb(0xFF, 0xF3, 0xE0) else Color.rgb(0xF2, 0xF5, 0xFA)
                canvas?.drawRect(MARGIN, y, MARGIN + width, y + ROW_H, fill)
            }
            val paint = if (boldRow) bold else regular
            paint.textSize = 7.5f
            var x = MARGIN
            columns.forEachIndexed { i, (_, w) ->
                paint.color = if (alert && i == columns.lastIndex) Color.rgb(0xC6, 0x28, 0x28) else INK
                var textX = x + 3f
                if (i == 0 && marker != null) {
                    fill.color = marker
                    canvas?.drawRect(x + 3f, y + 4f, x + 9f, y + ROW_H - 4f, fill)
                    textX += 10f
                }
                canvas?.drawText(fit(cells.getOrElse(i) { "" }, w - 6f, paint), textX, y + ROW_H - 5f, paint)
                x += w
            }
            paint.color = INK
            stroke.color = LINE
            stroke.strokeWidth = 0.3f
            canvas?.drawLine(MARGIN, y + ROW_H, MARGIN + width, y + ROW_H, stroke)
            y += ROW_H
        }

        private fun fit(value: String, width: Float, paint: TextPaint): String =
            TextUtils.ellipsize(value, paint, width, TextUtils.TruncateAt.END).toString()

        // ---------- Графіки ----------

        /** Складені стовпчики годин без мережі за джерелами з «гарним» кроком осі Y. */
        private fun barChart(x: Float, top: Float, width: Float, height: Float) {
            val c = canvas ?: return
            val buckets = data.buckets
            if (buckets.isEmpty()) return
            val left = x + 30f
            val bottom = top + height - 24f
            val plotH = bottom - top - 6f
            val plotW = x + width - left
            val maxValue = max(buckets.maxOf { it.totalHours }, 0.5)
            val step = niceStep(maxValue / 4)
            val axisMax = ceil(maxValue / step) * step
            regular.textSize = 7f
            regular.color = MUTED
            stroke.color = LINE
            stroke.strokeWidth = 0.4f
            var tick = 0.0
            while (tick <= axisMax + 1e-9) {
                val ty = (bottom - tick / axisMax * plotH).toFloat()
                c.drawLine(left, ty, x + width, ty, stroke)
                val label = num(tick, if (step < 1) 1 else 0)
                c.drawText(label, left - 4f - regular.measureText(label), ty + 2.5f, regular)
                tick += step
            }
            val slot = plotW / buckets.size
            val barW = slot * 0.7f
            val labelEvery = max(1, ceil(buckets.size / 10.0).toInt())
            buckets.forEachIndexed { i, b ->
                var base = bottom
                JournalAnalytics.SOURCES.forEach { src ->
                    val h = ((b.hours[src] ?: 0.0) / axisMax * plotH).toFloat()
                    if (h > 0) {
                        fill.color = src.color()
                        c.drawRect(left + i * slot + (slot - barW) / 2, base - h, left + i * slot + (slot + barW) / 2, base, fill)
                        base -= h
                    }
                }
                if (i % labelEvery == 0) c.drawText(b.label, left + i * slot + slot / 2 - regular.measureText(b.label) / 2, bottom + 10f, regular)
            }
            stroke.color = INK
            c.drawLine(left, bottom, x + width, bottom, stroke)
            legend(left, bottom + 14f)
            regular.color = INK
        }

        private fun legend(x: Float, top: Float) {
            val c = canvas ?: return
            var lx = x
            regular.textSize = 7.5f
            regular.color = INK
            JournalAnalytics.SOURCES.forEach { src ->
                fill.color = src.color()
                c.drawRect(lx, top, lx + 8f, top + 8f, fill)
                c.drawText(src.label, lx + 11f, top + 7.5f, regular)
                lx += 22f + regular.measureText(src.label)
            }
        }

        /** Кільцева діаграма часток енергії з підписами відсотків. */
        private fun donut(x: Float, top: Float, width: Float, height: Float) {
            val c = canvas ?: return
            val values = JournalAnalytics.SOURCES.map { src -> src to data.events.filter { it.source == src }.sumOf { it.energyKwh } }
            val total = values.sumOf { it.second }
            if (total <= 0) return
            val r = minOf(width / 2 - 70f, height / 2 - 10f)
            val cx = x + r + 6f
            val cy = top + height / 2
            val oval = RectF(cx - r, cy - r, cx + r, cy + r)
            var angle = -90f
            values.forEach { (src, v) ->
                val sweep = (v / total * 360).toFloat()
                fill.color = src.color()
                c.drawArc(oval, angle, sweep, true, fill)
                angle += sweep
            }
            fill.color = Color.WHITE
            c.drawCircle(cx, cy, r * 0.55f, fill)
            bold.textSize = 10f
            val center = "${num(total, 0)}"
            c.drawText(center, cx - bold.measureText(center) / 2, cy + 2f, bold)
            regular.textSize = 7f
            c.drawText("кВт·год", cx - regular.measureText("кВт·год") / 2, cy + 11f, regular)
            var ly = top + 20f
            regular.textSize = 8f
            values.forEach { (src, v) ->
                fill.color = src.color()
                c.drawRect(cx + r + 14f, ly - 7f, cx + r + 22f, ly + 1f, fill)
                c.drawText("${src.label}: ${num(v / total * 100, 1)} %", cx + r + 26f, ly, regular)
                ly += 14f
            }
        }

        /** Накопичена витрата палива за періодом (лінійний графік зі штрихуванням під лінією). */
        private fun fuelLine(x: Float, top: Float, width: Float, height: Float) {
            val c = canvas ?: return
            val buckets = data.buckets
            if (buckets.isEmpty()) return
            var acc = 0.0
            val points = buckets.map { acc += it.fuelL; acc }
            val maxV = max(points.last(), 1.0)
            val left = x + 30f
            val bottom = top + height - 20f
            val plotW = x + width - left
            val plotH = bottom - top - 6f
            regular.textSize = 7f
            regular.color = MUTED
            stroke.color = LINE
            stroke.strokeWidth = 0.4f
            listOf(0.0, maxV / 2, maxV).forEach { v ->
                val ty = (bottom - v / maxV * plotH).toFloat()
                c.drawLine(left, ty, x + width, ty, stroke)
                val label = num(v, 0)
                c.drawText(label, left - 4f - regular.measureText(label), ty + 2.5f, regular)
            }
            val path = Path()
            val area = Path().apply { moveTo(left, bottom) }
            points.forEachIndexed { i, v ->
                val px = left + plotW * (if (points.size == 1) 0.5f else i / (points.size - 1f))
                val py = (bottom - v / maxV * plotH).toFloat()
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                area.lineTo(px, py)
            }
            area.lineTo(left + plotW, bottom)
            area.close()
            fill.color = Color.argb(50, 0xC6, 0x28, 0x28)
            c.drawPath(area, fill)
            stroke.color = Color.rgb(0xC6, 0x28, 0x28)
            stroke.strokeWidth = 1.6f
            c.drawPath(path, stroke)
            c.drawText(buckets.first().label, left, bottom + 10f, regular)
            c.drawText(buckets.last().label, x + width - regular.measureText(buckets.last().label), bottom + 10f, regular)
            regular.color = INK
        }

        private fun niceStep(raw: Double): Double {
            val magnitude = 10.0.pow(kotlin.math.floor(log10(raw.coerceAtLeast(1e-6))))
            val n = raw / magnitude
            return magnitude * when {
                n <= 1 -> 1.0
                n <= 2 -> 2.0
                n <= 5 -> 5.0
                else -> 10.0
            }
        }
    }

    companion object {
        const val PAGE_W = 595 // A4, пункти (1/72 дюйма)
        const val PAGE_H = 842
        const val MARGIN = 42f
        const val CONTENT_W = PAGE_W - 2 * MARGIN
        const val TOP = 56f
        const val BOTTOM = PAGE_H - 48f
        const val ROW_H = 16f
        const val MAX_PHOTOS = 6
        private val INK = Color.rgb(0x1A, 0x1C, 0x20)
        private val MUTED = Color.rgb(0x5F, 0x63, 0x68)
        private val LINE = Color.rgb(0xC4, 0xC7, 0xCE)
        private val NAVY = Color.rgb(0x12, 0x35, 0x5B)
        private val AMBER = Color.rgb(0xFF, 0xB3, 0x00)

        private fun SupplySource.color(): Int = when (this) {
            SupplySource.GRID -> Color.rgb(0x1E, 0x88, 0xE5)
            SupplySource.GENSET -> Color.rgb(0xFB, 0x8C, 0x00)
            SupplySource.UPS -> Color.rgb(0x43, 0xA0, 0x47)
            SupplySource.NONE -> Color.rgb(0x6D, 0x4C, 0x41)
        }
    }
}
