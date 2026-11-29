package dev.rasne.intactfolio.core

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.print.pdf.PrintedPdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import dev.rasne.intactfolio.R
import dev.rasne.intactfolio.model.ExcelWorkbookData
import dev.rasne.intactfolio.model.WordDocumentData
import dev.rasne.intactfolio.model.WordElement
import dev.rasne.intactfolio.model.WordPage
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Native Android Print / Save-as-PDF helper.
 * Always writes selectable vector text (direct PDF stream for PDFs; PrintedPdfDocument + StaticLayout/drawText for Word & Excel).
 */
object DocumentPrintHelper {

    fun printPdf(context: Context, pdfFile: File, jobName: String, pageCount: Int) {
        val printManager = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
        val attrs = PrintAttributes.Builder()
            .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
            .build()

        val adapter = object : PrintDocumentAdapter() {
            override fun onLayout(
                oldAttributes: PrintAttributes?,
                newAttributes: PrintAttributes,
                cancellationSignal: CancellationSignal?,
                callback: LayoutResultCallback,
                extras: Bundle?
            ) {
                if (cancellationSignal?.isCanceled == true) {
                    callback.onLayoutCancelled()
                    return
                }
                val info = PrintDocumentInfo.Builder(jobName)
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .setPageCount(max(1, pageCount))
                    .build()
                callback.onLayoutFinished(info, newAttributes != oldAttributes)
            }

            override fun onWrite(
                pages: Array<out PageRange>,
                destination: ParcelFileDescriptor,
                cancellationSignal: CancellationSignal?,
                callback: WriteResultCallback
            ) {
                if (cancellationSignal?.isCanceled == true) {
                    callback.onWriteCancelled()
                    return
                }
                try {
                    FileInputStream(pdfFile).use { input ->
                        FileOutputStream(destination.fileDescriptor).use { output ->
                            input.copyTo(output)
                        }
                    }
                    callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (e: Exception) {
                    callback.onWriteFailed(e.message ?: context.getString(R.string.error_print_start))
                }
            }
        }
        printManager.print(jobName, adapter, attrs)
    }

    fun printWord(context: Context, document: WordDocumentData, jobName: String) {
        val printManager = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
        val attrs = PrintAttributes.Builder()
            .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
            .build()
        val pages = document.pages.ifEmpty { listOf(WordPage(1, document.elements)) }

        val adapter = object : PrintDocumentAdapter() {
            private var printAttributes: PrintAttributes = attrs

            override fun onLayout(
                oldAttributes: PrintAttributes?,
                newAttributes: PrintAttributes,
                cancellationSignal: CancellationSignal?,
                callback: LayoutResultCallback,
                extras: Bundle?
            ) {
                if (cancellationSignal?.isCanceled == true) {
                    callback.onLayoutCancelled()
                    return
                }
                printAttributes = newAttributes
                val info = PrintDocumentInfo.Builder(jobName)
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .setPageCount(pages.size)
                    .build()
                callback.onLayoutFinished(info, newAttributes != oldAttributes)
            }

            override fun onWrite(
                pageRanges: Array<out PageRange>,
                destination: ParcelFileDescriptor,
                cancellationSignal: CancellationSignal?,
                callback: WriteResultCallback
            ) {
                val pdfDoc = PrintedPdfDocument(context, printAttributes)
                try {
                    val borderPaint = Paint().apply {
                        color = Color.rgb(180, 184, 192)
                        strokeWidth = 0.75f
                        style = Paint.Style.STROKE
                    }
                    val headerBgPaint = Paint().apply {
                        color = Color.rgb(241, 243, 246)
                        style = Paint.Style.FILL
                    }
                    val footerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.rgb(110, 114, 122)
                        textSize = 9.5f
                    }

                    val writtenPages = mutableListOf<PageRange>()
                    for (idx in pages.indices) {
                        if (cancellationSignal?.isCanceled == true) {
                            callback.onWriteCancelled()
                            return
                        }
                        if (!containsPage(pageRanges, idx)) continue

                        val pageData = pages[idx]
                        val pdfPage = pdfDoc.startPage(idx)
                        val canvas = pdfPage.canvas
                        val pageW = pdfPage.info.pageWidth.toFloat()
                        val pageH = pdfPage.info.pageHeight.toFloat()
                        val marginX = 48f
                        val marginTop = 48f
                        val marginBottom = 48f
                        val contentW = (pageW - marginX * 2f).toInt().coerceAtLeast(100)

                        var y = marginTop
                        val maxY = pageH - marginBottom - 16f

                        for (el in pageData.elements) {
                            if (y >= maxY) break
                            when (el) {
                                is WordElement.WordParagraph -> {
                                    if (el.text.isBlank()) {
                                        y += 10f
                                        continue
                                    }
                                    val fontSize = when {
                                        el.headingLevel == 1 -> 18f
                                        el.headingLevel == 2 -> 15f
                                        el.headingLevel >= 3 -> 13f
                                        else -> 11f
                                    }
                                    val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                                        color = Color.rgb(26, 28, 30)
                                        textSize = fontSize
                                        typeface = if (el.isBold || el.isHeading) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                                    }
                                    val align = when (el.alignment?.lowercase()) {
                                        "center" -> Layout.Alignment.ALIGN_CENTER
                                        "right", "end" -> Layout.Alignment.ALIGN_OPPOSITE
                                        else -> Layout.Alignment.ALIGN_NORMAL
                                    }
                                    val layout = StaticLayout.Builder
                                        .obtain(el.text, 0, el.text.length, textPaint, contentW)
                                        .setAlignment(align)
                                        .setLineSpacing(2f, 1.15f)
                                        .build()

                                    canvas.save()
                                    canvas.translate(marginX, y)
                                    layout.draw(canvas)
                                    canvas.restore()
                                    y += layout.height + if (el.isHeading) 10f else 7f
                                }
                                is WordElement.WordTable -> {
                                    val rows = el.rows
                                    if (rows.isEmpty()) continue
                                    val colCount = max(1, rows.maxOf { it.cells.size })
                                    val colW = contentW.toFloat() / colCount
                                    val cellPad = 5f
                                    val cellTextW = (colW - cellPad * 2f).toInt().coerceAtLeast(20)

                                    for ((rowIdx, row) in rows.withIndex()) {
                                        if (y >= maxY) break
                                        val rowPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                                            color = Color.rgb(26, 28, 30)
                                            textSize = 10f
                                            typeface = if (rowIdx == 0) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                                        }
                                        val layouts = (0 until colCount).map { colIdx ->
                                            val cellText = row.cells.getOrNull(colIdx)?.text ?: ""
                                            StaticLayout.Builder
                                                .obtain(cellText, 0, cellText.length, rowPaint, cellTextW)
                                                .setLineSpacing(1f, 1.1f)
                                                .build()
                                        }
                                        val rowH = max(20f, (layouts.maxOfOrNull { it.height } ?: 12) + cellPad * 2f)

                                        for (colIdx in 0 until colCount) {
                                            val left = marginX + colIdx * colW
                                            if (rowIdx == 0) {
                                                canvas.drawRect(left, y, left + colW, y + rowH, headerBgPaint)
                                            }
                                            canvas.drawRect(left, y, left + colW, y + rowH, borderPaint)
                                            canvas.save()
                                            canvas.translate(left + cellPad, y + cellPad)
                                            layouts[colIdx].draw(canvas)
                                            canvas.restore()
                                        }
                                        y += rowH
                                    }
                                    y += 10f
                                }
                            }
                        }

                        val footerText = context.getString(R.string.word_page_footer, pageData.pageNumber, pages.size)
                        val footerW = footerPaint.measureText(footerText)
                        canvas.drawText(footerText, pageW - marginX - footerW, pageH - 28f, footerPaint)

                        pdfDoc.finishPage(pdfPage)
                        writtenPages.add(PageRange(idx, idx))
                    }

                    FileOutputStream(destination.fileDescriptor).use { out ->
                        pdfDoc.writeTo(out)
                    }
                    callback.onWriteFinished(
                        if (writtenPages.isEmpty()) arrayOf(PageRange.ALL_PAGES) else writtenPages.toTypedArray()
                    )
                } catch (e: Exception) {
                    callback.onWriteFailed(e.message ?: context.getString(R.string.error_print_start))
                } finally {
                    pdfDoc.close()
                }
            }
        }
        printManager.print(jobName, adapter, attrs)
    }

    fun printExcel(
        context: Context,
        workbook: ExcelWorkbookData,
        activeSheetIndex: Int,
        jobName: String
    ) {
        val sheet = workbook.sheets.getOrNull(activeSheetIndex) ?: workbook.sheets.firstOrNull() ?: return
        val printManager = context.getSystemService(Context.PRINT_SERVICE) as PrintManager
        val attrs = PrintAttributes.Builder()
            .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
            .build()

        val lastDataRow = max(1, sheet.cells.keys.maxOfOrNull { it.first } ?: 1)
        val lastDataCol = max(0, sheet.cells.keys.maxOfOrNull { it.second } ?: 0)
        val colCount = lastDataCol + 1

        val adapter = object : PrintDocumentAdapter() {
            private var printAttributes: PrintAttributes = attrs
            private var rowsPerPage: Int = 28
            private var pageCount: Int = 1

            override fun onLayout(
                oldAttributes: PrintAttributes?,
                newAttributes: PrintAttributes,
                cancellationSignal: CancellationSignal?,
                callback: LayoutResultCallback,
                extras: Bundle?
            ) {
                if (cancellationSignal?.isCanceled == true) {
                    callback.onLayoutCancelled()
                    return
                }
                printAttributes = newAttributes
                val pageHeightPt = (newAttributes.mediaSize?.heightMils ?: 11690) * 72f / 1000f
                val usableHeight = max(200f, pageHeightPt - 132f)
                rowsPerPage = max(1, (usableHeight / 20f).toInt())
                pageCount = max(1, ceil(lastDataRow.toFloat() / rowsPerPage).toInt())

                val info = PrintDocumentInfo.Builder(jobName)
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .setPageCount(pageCount)
                    .build()
                callback.onLayoutFinished(info, newAttributes != oldAttributes)
            }

            override fun onWrite(
                pageRanges: Array<out PageRange>,
                destination: ParcelFileDescriptor,
                cancellationSignal: CancellationSignal?,
                callback: WriteResultCallback
            ) {
                val pdfDoc = PrintedPdfDocument(context, printAttributes)
                try {
                    val borderPaint = Paint().apply {
                        color = Color.rgb(180, 184, 192)
                        strokeWidth = 0.6f
                        style = Paint.Style.STROKE
                    }
                    val headerBgPaint = Paint().apply {
                        color = Color.rgb(235, 238, 243)
                        style = Paint.Style.FILL
                    }
                    val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.rgb(26, 28, 30)
                        textSize = 13f
                        typeface = Typeface.DEFAULT_BOLD
                    }
                    val headerTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.rgb(26, 28, 30)
                        textSize = 9.5f
                        typeface = Typeface.DEFAULT_BOLD
                    }
                    val cellTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.rgb(26, 28, 30)
                        textSize = 9.5f
                    }
                    val footerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.rgb(110, 114, 122)
                        textSize = 9f
                    }

                    val writtenPages = mutableListOf<PageRange>()
                    for (pageIdx in 0 until pageCount) {
                        if (cancellationSignal?.isCanceled == true) {
                            callback.onWriteCancelled()
                            return
                        }
                        if (!containsPage(pageRanges, pageIdx)) continue

                        val pdfPage = pdfDoc.startPage(pageIdx)
                        val canvas = pdfPage.canvas
                        val pageW = pdfPage.info.pageWidth.toFloat()
                        val pageH = pdfPage.info.pageHeight.toFloat()
                        val marginX = 36f
                        val rowHeaderW = 28f
                        val tableW = pageW - marginX * 2f
                        val dataColW = max(36f, (tableW - rowHeaderW) / colCount)
                        val rowH = 20f

                        var y = 40f
                        canvas.drawText(sheet.name, marginX, y, titlePaint)
                        y += 14f

                        // Column headers
                        drawGridCell(canvas, "#", marginX, y, rowHeaderW, rowH, headerTextPaint, headerBgPaint, borderPaint, center = true)
                        for (col in 0 until colCount) {
                            val left = marginX + rowHeaderW + col * dataColW
                            drawGridCell(
                                canvas,
                                XlsxEngine.colIndexToLetter(col),
                                left,
                                y,
                                dataColW,
                                rowH,
                                headerTextPaint,
                                headerBgPaint,
                                borderPaint,
                                center = true
                            )
                        }
                        y += rowH

                        val startRow = pageIdx * rowsPerPage + 1
                        val endRow = min(lastDataRow, startRow + rowsPerPage - 1)
                        for (r in startRow..endRow) {
                            drawGridCell(canvas, r.toString(), marginX, y, rowHeaderW, rowH, headerTextPaint, headerBgPaint, borderPaint, center = true)
                            for (col in 0 until colCount) {
                                val left = marginX + rowHeaderW + col * dataColW
                                val cell = sheet.cells[r to col]
                                val value = cell?.value ?: ""
                                val paint = if (r == 1) headerTextPaint else cellTextPaint
                                drawGridCell(
                                    canvas,
                                    value,
                                    left,
                                    y,
                                    dataColW,
                                    rowH,
                                    paint,
                                    bgPaint = if (r == 1) headerBgPaint else null,
                                    borderPaint = borderPaint,
                                    center = false,
                                    alignRight = cell?.isNumeric == true
                                )
                            }
                            y += rowH
                        }

                        val footerText = context.getString(R.string.word_page_footer, pageIdx + 1, pageCount)
                        val fw = footerPaint.measureText(footerText)
                        canvas.drawText(footerText, pageW - marginX - fw, pageH - 22f, footerPaint)

                        pdfDoc.finishPage(pdfPage)
                        writtenPages.add(PageRange(pageIdx, pageIdx))
                    }

                    FileOutputStream(destination.fileDescriptor).use { out ->
                        pdfDoc.writeTo(out)
                    }
                    callback.onWriteFinished(
                        if (writtenPages.isEmpty()) arrayOf(PageRange.ALL_PAGES) else writtenPages.toTypedArray()
                    )
                } catch (e: Exception) {
                    callback.onWriteFailed(e.message ?: context.getString(R.string.error_print_start))
                } finally {
                    pdfDoc.close()
                }
            }
        }
        printManager.print(jobName, adapter, attrs)
    }

    private fun drawGridCell(
        canvas: Canvas,
        text: String,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        textPaint: TextPaint,
        bgPaint: Paint?,
        borderPaint: Paint,
        center: Boolean = false,
        alignRight: Boolean = false
    ) {
        if (bgPaint != null) {
            canvas.drawRect(left, top, left + width, top + height, bgPaint)
        }
        canvas.drawRect(left, top, left + width, top + height, borderPaint)
        if (text.isEmpty()) return

        canvas.save()
        canvas.clipRect(left + 2f, top + 1f, left + width - 2f, top + height - 1f)
        val textW = textPaint.measureText(text)
        val baseline = top + height / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
        val x = when {
            center -> left + max(3f, (width - textW) / 2f)
            alignRight -> left + width - 4f - textW
            else -> left + 4f
        }
        canvas.drawText(text, x, baseline, textPaint)
        canvas.restore()
    }

    private fun containsPage(ranges: Array<out PageRange>, pageIndex: Int): Boolean {
        return ranges.any { range ->
            pageIndex in range.start..range.end
        }
    }
}
