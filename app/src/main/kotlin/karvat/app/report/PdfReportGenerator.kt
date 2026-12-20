package karvat.app.report

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import karvat.core.model.Posture
import karvat.core.report.CareReportBuilder
import karvat.core.report.CareReportData
import karvat.core.report.ReportProblemRow
import karvat.core.report.ReportTimelineRow
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Generates multi-page A4 PDF care reports using Android's built-in [PdfDocument]
 * (zero extra libraries, zero network). Text uses [StaticLayout] so Tamil and Hindi
 * scripts shape correctly in the current app language.
 */
object PdfReportGenerator {

    private const val PAGE_W = 595 // A4 points
    private const val PAGE_H = 842
    private const val MARGIN = 36f
    private const val CONTENT_W = PAGE_W - MARGIN * 2

    private val TEAL = Color.rgb(0x0D, 0x94, 0x88)
    private val TEAL_LIGHT = Color.rgb(0xE6, 0xF7, 0xF5)
    private val SKY = Color.rgb(0x02, 0x84, 0xC7)
    private val AMBER = Color.rgb(0xD9, 0x77, 0x06)
    private val CORAL = Color.rgb(0xDC, 0x26, 0x26)
    private val INK = Color.rgb(0x0F, 0x17, 0x2A)
    private val MUTED = Color.rgb(0x47, 0x55, 0x69)
    private val BORDER = Color.rgb(0xCB, 0xD5, 0xE1)

    fun generate(
        context: Context,
        report: CareReportData,
        fileName: String
    ): File {
        val outputFile = File(ReportStorage.reportsDir(context), fileName)
        val doc = PdfDocument()
        val timeFmt = SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault())
        val shortTimeFmt = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault())

        val timelinePages = CareReportBuilder.paginateRows(
            rows = report.timelineRows,
            firstPageCapacity = 10,
            continuationPageCapacity = 24
        ).ifEmpty { listOf(emptyList()) }

        val totalPages = timelinePages.size + 1 // Extra final page for Problems & Care Plan

        try {
            // Page 1: Header + Summary cards + Posture bar chart + first slice of Timeline table
            val page1Info = PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, 1).create()
            val page1 = doc.startPage(page1Info)
            val c1 = page1.canvas
            c1.drawColor(Color.WHITE)
            var y = drawHeader(c1, report, timeFmt)

            if (report.isEmpty) {
                y = drawStaticText(
                    c1,
                    report.emptyMessage ?: CareReportBuilder.EMPTY_PERIOD_MESSAGE,
                    MARGIN,
                    y + 20f,
                    CONTENT_W.toInt(),
                    14f,
                    MUTED,
                    bold = false
                )
            } else {
                y = drawSummaryCards(c1, report, y + 14f)
                y = drawPostureBarChart(c1, report, y + 16f)
                y = drawSectionTitle(c1, "Turn Timeline", y + 18f)
                drawTimelineTable(c1, timelinePages.first(), y + 6f, shortTimeFmt)
            }
            drawFooter(c1, 1, totalPages)
            doc.finishPage(page1)

            // Continuation pages for remaining timeline rows (repeating table header)
            for (idx in 1 until timelinePages.size) {
                val pageNum = idx + 1
                val info = PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNum).create()
                val page = doc.startPage(info)
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)
                var py = MARGIN
                py = drawSectionTitle(canvas, "Turn Timeline (continued)", py)
                drawTimelineTable(canvas, timelinePages[idx], py + 8f, shortTimeFmt)
                drawFooter(canvas, pageNum, totalPages)
                doc.finishPage(page)
            }

            // Final page: Problems + Care plan
            val lastInfo = PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, totalPages).create()
            val lastPage = doc.startPage(lastInfo)
            val lc = lastPage.canvas
            lc.drawColor(Color.WHITE)
            var ly = MARGIN
            ly = drawSectionTitle(lc, "Problems & Pauses", ly)
            ly = drawProblemsSection(lc, report.problemRows, ly + 8f, shortTimeFmt)
            ly = drawSectionTitle(lc, "Care Plan Used", ly + 22f)
            drawCarePlanSection(lc, report, ly + 8f)
            drawFooter(lc, totalPages, totalPages)
            doc.finishPage(lastPage)

            FileOutputStream(outputFile).use { stream ->
                doc.writeTo(stream)
            }
        } finally {
            doc.close()
        }
        return outputFile
    }

    private fun drawHeader(
        canvas: Canvas,
        report: CareReportData,
        timeFmt: SimpleDateFormat
    ): Float {
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEAL }
        canvas.drawRect(0f, 0f, PAGE_W.toFloat(), 10f, barPaint)

        var y = MARGIN
        y = drawStaticText(canvas, "Karvat — Care Report", MARGIN, y, CONTENT_W.toInt(), 20f, TEAL, bold = true)
        val periodText = "${timeFmt.format(Date(report.periodStartMs))}  →  ${timeFmt.format(Date(report.periodEndMs))}"
        y = drawStaticText(canvas, "Patient: ${report.displayAlias}   ·   Period: $periodText", MARGIN, y + 4f, CONTENT_W.toInt(), 11f, INK, bold = false)
        y = drawStaticText(canvas, "Created: ${timeFmt.format(Date(report.createdAtMs))}   ·   Created on this phone. Not a medical device.", MARGIN, y + 2f, CONTENT_W.toInt(), 9.5f, MUTED, bold = false)

        val linePaint = Paint().apply { color = BORDER; strokeWidth = 1f }
        canvas.drawLine(MARGIN, y + 8f, PAGE_W - MARGIN, y + 8f, linePaint)
        return y + 10f
    }

    private fun drawSummaryCards(canvas: Canvas, report: CareReportData, startY: Float): Float {
        val s = report.summary
        val cards = listOf(
            Triple("Turns counted", "${s.turnsTotal}", "V:${s.turnsVerified} · C:${s.turnsCaregiverOnly} · A:${s.turnsAutomatic}"),
            Triple("On-time %", s.onTimePercent?.let { "$it%" } ?: "--", "Interval: ${report.carePlan.intervalMin} min"),
            Triple("Reminders", "${s.remindersGiven}", "Missed: ${s.remindersMissed}"),
            Triple("Longest stretch", formatDurationShort(s.longestPositionMs), "Avg: ${formatDurationShort(s.averagePositionMs)}")
        )
        val gap = 10f
        val cardW = (CONTENT_W - gap * (cards.size - 1)) / cards.size
        val cardH = 66f
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEAL_LIGHT }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEAL
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }

        cards.forEachIndexed { idx, (label, value, sub) ->
            val left = MARGIN + idx * (cardW + gap)
            val rect = RectF(left, startY, left + cardW, startY + cardH)
            canvas.drawRoundRect(rect, 8f, 8f, bgPaint)
            canvas.drawRoundRect(rect, 8f, 8f, strokePaint)
            drawStaticText(canvas, label, left + 8f, startY + 7f, (cardW - 16f).toInt(), 8.5f, MUTED, bold = true)
            drawStaticText(canvas, value, left + 8f, startY + 21f, (cardW - 16f).toInt(), 17f, INK, bold = true)
            drawStaticText(canvas, sub, left + 8f, startY + 46f, (cardW - 16f).toInt(), 7.8f, TEAL, bold = false)
        }
        return startY + cardH
    }

    private fun drawPostureBarChart(canvas: Canvas, report: CareReportData, startY: Float): Float {
        var y = drawSectionTitle(canvas, "Time per Posture", startY) + 6f
        val entries = report.summary.timePerPostureMs.entries.toList()
        val maxMs = (entries.maxOfOrNull { it.value } ?: 0L).coerceAtLeast(1L)
        val barTrackX = MARGIN + 95f
        val barMaxW = CONTENT_W - 165f
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0xE2, 0xE8, 0xF0) }

        for ((posture, ms) in entries) {
            val label = when (posture) {
                Posture.SUPINE -> "Back"
                Posture.LEFT_SIDE -> "Left side"
                Posture.RIGHT_SIDE -> "Right side"
                Posture.SIDE -> "Side"
                Posture.UNCLEAR -> "Unclear"
                Posture.NO_PERSON -> "No person"
            }
            val barColor = when (posture) {
                Posture.SUPINE -> TEAL
                Posture.LEFT_SIDE -> Color.rgb(0x7C, 0x3A, 0xED)
                Posture.RIGHT_SIDE -> Color.rgb(0xDB, 0x27, 0x77)
                Posture.SIDE -> SKY
                else -> AMBER
            }
            drawStaticText(canvas, label, MARGIN, y, 88, 9.5f, INK, bold = false)
            canvas.drawRoundRect(RectF(barTrackX, y + 2f, barTrackX + barMaxW, y + 12f), 4f, 4f, trackPaint)
            val fillW = (ms.toFloat() / maxMs.toFloat()) * barMaxW
            if (fillW > 0f) {
                val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = barColor }
                canvas.drawRoundRect(RectF(barTrackX, y + 2f, barTrackX + fillW, y + 12f), 4f, 4f, fillPaint)
            }
            drawStaticText(canvas, formatDurationShort(ms), barTrackX + barMaxW + 8f, y, 60, 9f, MUTED, bold = false)
            y += 18f
        }
        return y
    }

    private fun drawTimelineTable(
        canvas: Canvas,
        rows: List<ReportTimelineRow>,
        startY: Float,
        shortTimeFmt: SimpleDateFormat
    ): Float {
        var y = startY
        val headerBg = Paint().apply { color = TEAL }
        canvas.drawRect(MARGIN, y, PAGE_W - MARGIN, y + 20f, headerBg)

        val colX = floatArrayOf(MARGIN + 4f, MARGIN + 88f, MARGIN + 215f, MARGIN + 325f, MARGIN + 425f)
        val colW = intArrayOf(80, 122, 105, 95, 90)
        val headers = arrayOf("Time", "From → To", "How recorded", "Confirmed by", "Response")
        for (i in headers.indices) {
            drawStaticText(canvas, headers[i], colX[i], y + 4f, colW[i], 8.5f, Color.WHITE, bold = true)
        }
        y += 22f

        val stripePaint = Paint().apply { color = Color.rgb(0xF8, 0xFA, 0xFC) }
        val borderPaint = Paint().apply { color = BORDER; strokeWidth = 0.6f }

        if (rows.isEmpty()) {
            return drawStaticText(canvas, "No turn records in this period.", MARGIN + 4f, y + 6f, CONTENT_W.toInt(), 9.5f, MUTED, false)
        }

        rows.forEachIndexed { idx, row ->
            if (idx % 2 == 1) {
                canvas.drawRect(MARGIN, y, PAGE_W - MARGIN, y + 20f, stripePaint)
            }
            drawStaticText(canvas, shortTimeFmt.format(Date(row.timeMs)), colX[0], y + 4f, colW[0], 8.2f, INK, false)
            drawStaticText(canvas, "${row.fromPosture} → ${row.toPosture}", colX[1], y + 4f, colW[1], 8.2f, INK, false)
            drawStaticText(canvas, row.howRecorded, colX[2], y + 4f, colW[2], 8.2f, INK, false)
            drawStaticText(canvas, row.confirmedBy, colX[3], y + 4f, colW[3], 8.2f, INK, false)
            val resp = row.responseTimeMs?.let(::formatDurationShort) ?: "--"
            drawStaticText(canvas, resp, colX[4], y + 4f, colW[4], 8.2f, MUTED, false)
            canvas.drawLine(MARGIN, y + 20f, PAGE_W - MARGIN, y + 20f, borderPaint)
            y += 21f
        }
        return y
    }

    private fun drawProblemsSection(
        canvas: Canvas,
        problems: List<ReportProblemRow>,
        startY: Float,
        shortTimeFmt: SimpleDateFormat
    ): Float {
        var y = startY
        if (problems.isEmpty()) {
            return drawStaticText(canvas, "No problems or pauses recorded in this period.", MARGIN, y, CONTENT_W.toInt(), 10f, MUTED, false)
        }
        for (p in problems.take(28)) {
            val dur = p.durationMs?.let { " (${formatDurationShort(it)})" } ?: ""
            y = drawStaticText(
                canvas,
                "• ${shortTimeFmt.format(Date(p.timeMs))}  —  ${p.label}$dur",
                MARGIN,
                y + 2f,
                CONTENT_W.toInt(),
                9.5f,
                if (p.label.contains("hot", true) || p.label.contains("moved", true)) CORAL else INK,
                bold = false
            )
            if (y > PAGE_H - 170f) break
        }
        return y
    }

    private fun drawCarePlanSection(canvas: Canvas, report: CareReportData, startY: Float): Float {
        var y = startY
        val plan = report.carePlan
        val rotationText = if (plan.rotationOrder.isNotEmpty()) {
            plan.rotationOrder.joinToString(" → ") { it.name }
        } else {
            "Default"
        }
        y = drawStaticText(canvas, "Turn interval: ${plan.intervalMin} min   ·   Grace window: ${plan.graceMin} min   ·   Demo mode: ${if (plan.demoMode) "Yes" else "No"}", MARGIN, y, CONTENT_W.toInt(), 10f, INK, false)
        y = drawStaticText(canvas, "Rotation order: $rotationText", MARGIN, y + 4f, CONTENT_W.toInt(), 10f, MUTED, false)
        return y
    }

    private fun drawSectionTitle(canvas: Canvas, text: String, y: Float): Float =
        drawStaticText(canvas, text, MARGIN, y, CONTENT_W.toInt(), 12f, TEAL, bold = true)

    private fun drawFooter(canvas: Canvas, pageNum: Int, totalPages: Int) {
        val paint = Paint().apply { color = BORDER; strokeWidth = 0.7f }
        canvas.drawLine(MARGIN, PAGE_H - 34f, PAGE_W - MARGIN, PAGE_H - 34f, paint)
        drawStaticText(canvas, "Karvat · Local offline report (no images stored)", MARGIN, PAGE_H - 26f, 360, 8f, MUTED, false)
        drawStaticText(canvas, "Page $pageNum of $totalPages", PAGE_W - MARGIN - 90f, PAGE_H - 26f, 90, 8f, MUTED, false)
    }

    /** Draws wrapped Unicode text using StaticLayout so Tamil and Hindi glyphs shape properly. */
    private fun drawStaticText(
        canvas: Canvas,
        text: String,
        x: Float,
        y: Float,
        width: Int,
        sizeSp: Float,
        color: Int,
        bold: Boolean
    ): Float {
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = sizeSp
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, tp, width.coerceAtLeast(10))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .build()
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
        return y + layout.height
    }

    private fun formatDurationShort(ms: Long): String {
        val totalMin = (ms.coerceAtLeast(0L) / 60_000L)
        val hours = totalMin / 60L
        val mins = totalMin % 60L
        return if (hours > 0L) "${hours}h ${mins}m" else "${mins}m"
    }
}
