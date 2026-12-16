package dev.rasne.intactfolio.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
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
import android.text.TextUtils
import dev.rasne.intactfolio.R
import dev.rasne.intactfolio.model.ExcelSheet
import dev.rasne.intactfolio.model.ExcelWorkbookData
import dev.rasne.intactfolio.model.WordDocumentData
import dev.rasne.intactfolio.model.WordElement
import dev.rasne.intactfolio.model.WordPage
import dev.rasne.intactfolio.model.WordPageSetup
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Native Android Print / Save-as-PDF ve doğrudan PDF / CSV dışa aktarma yardımcısı.
 * Tüm dışa aktarma işlemlerinde görüntü değil seçilebilir vektörel metin yazar.
 */
object DocumentPrintHelper {

    private data class ExcelPrintPageSlice(
        val sheet: ExcelSheet,
        val startRow: Int,
        val endRow: Int,
        val colCount: Int,
        val pageW: Int,
        val pageH: Int
    )

    private sealed class WordPrintItem {
        abstract val height: Float

        data class BlankSpacer(override val height: Float) : WordPrintItem()

        data class ParagraphBlock(
            val layout: StaticLayout,
            val spacingAfter: Float
        ) : WordPrintItem() {
            override val height: Float = layout.height + spacingAfter
        }

        data class ImageBlock(
            val bitmap: Bitmap,
            val drawW: Float,
            val drawH: Float,
            val alignment: String?,
            val spacingAfter: Float
        ) : WordPrintItem() {
            override val height: Float = drawH + spacingAfter
        }

        data class TableRowBlock(
            val layouts: List<StaticLayout>,
            val colW: Float,
            val rowH: Float,
            val cellPad: Float,
            val isHeader: Boolean,
            val spacingAfter: Float = 0f
        ) : WordPrintItem() {
            override val height: Float = rowH + spacingAfter
        }
    }

    private data class WordRenderPage(
        val items: List<WordPrintItem>,
        val marginLeft: Float,
        val marginRight: Float,
        val marginTop: Float
    )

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
        val sourcePages = document.pages.ifEmpty { listOf(WordPage(1, document.elements)) }

        val adapter = object : PrintDocumentAdapter() {
            private var printAttributes: PrintAttributes = attrs
            private var renderedPages: List<WordRenderPage> = emptyList()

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
                val pageW = (newAttributes.mediaSize?.widthMils ?: 8270) * 72f / 1000f
                val pageH = (newAttributes.mediaSize?.heightMils ?: 11690) * 72f / 1000f
                renderedPages = layoutWordPrintPages(sourcePages, document.pageSetup, pageW, pageH)
                val info = PrintDocumentInfo.Builder(jobName)
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .setPageCount(max(1, renderedPages.size))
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
                    val pagesToDraw = renderedPages
                    val writtenPages = mutableListOf<PageRange>()
                    for (idx in pagesToDraw.indices) {
                        if (cancellationSignal?.isCanceled == true) {
                            callback.onWriteCancelled()
                            return
                        }
                        if (!containsPage(pageRanges, idx)) continue

                        val pdfPage = pdfDoc.startPage(idx)
                        drawWordRenderPageOnCanvas(
                            context = context,
                            canvas = pdfPage.canvas,
                            renderPage = pagesToDraw[idx],
                            pageNumber = idx + 1,
                            totalPages = pagesToDraw.size,
                            pageW = pdfPage.info.pageWidth.toFloat(),
                            pageH = pdfPage.info.pageHeight.toFloat()
                        )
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
        val lastDataRow = max(1, sheet.cells.keys.maxOfOrNull { it.first } ?: 1)
        val lastDataCol = max(0, sheet.cells.keys.maxOfOrNull { it.second } ?: 0)
        val colCount = lastDataCol + 1
        val mediaSize = if (colCount > 6) {
            PrintAttributes.MediaSize.ISO_A4.asLandscape()
        } else {
            PrintAttributes.MediaSize.ISO_A4
        }
        val attrs = PrintAttributes.Builder()
            .setMediaSize(mediaSize)
            .build()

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
                    val writtenPages = mutableListOf<PageRange>()
                    for (pageIdx in 0 until pageCount) {
                        if (cancellationSignal?.isCanceled == true) {
                            callback.onWriteCancelled()
                            return
                        }
                        if (!containsPage(pageRanges, pageIdx)) continue

                        val startRow = pageIdx * rowsPerPage + 1
                        val endRow = min(lastDataRow, startRow + rowsPerPage - 1)
                        val pdfPage = pdfDoc.startPage(pageIdx)
                        drawExcelPageOnCanvas(
                            context = context,
                            canvas = pdfPage.canvas,
                            sheet = sheet,
                            startRow = startRow,
                            endRow = endRow,
                            colCount = colCount,
                            pageW = pdfPage.info.pageWidth.toFloat(),
                            pageH = pdfPage.info.pageHeight.toFloat(),
                            pageNum = pageIdx + 1,
                            totalPages = pageCount
                        )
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

    fun exportWordToPdf(context: Context, document: WordDocumentData, output: OutputStream) {
        val sourcePages = document.pages.ifEmpty { listOf(WordPage(1, document.elements)) }
        val pageW = document.pageSetup.widthPt.takeIf { it >= 200f }?.roundToInt() ?: 595
        val pageH = document.pageSetup.heightPt.takeIf { it >= 200f }?.roundToInt() ?: 842
        val renderPages = layoutWordPrintPages(sourcePages, document.pageSetup, pageW.toFloat(), pageH.toFloat())

        val pdfDoc = PdfDocument()
        try {
            renderPages.forEachIndexed { idx, renderPage ->
                val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, idx + 1).create()
                val page = pdfDoc.startPage(pageInfo)
                drawWordRenderPageOnCanvas(
                    context = context,
                    canvas = page.canvas,
                    renderPage = renderPage,
                    pageNumber = idx + 1,
                    totalPages = renderPages.size,
                    pageW = pageW.toFloat(),
                    pageH = pageH.toFloat()
                )
                pdfDoc.finishPage(page)
            }
            pdfDoc.writeTo(output)
        } finally {
            pdfDoc.close()
        }
    }

    fun exportExcelToPdf(context: Context, workbook: ExcelWorkbookData, output: OutputStream) {
        val slices = mutableListOf<ExcelPrintPageSlice>()
        for (sheet in workbook.sheets) {
            val lastDataRow = max(1, sheet.cells.keys.maxOfOrNull { it.first } ?: 1)
            val lastDataCol = max(0, sheet.cells.keys.maxOfOrNull { it.second } ?: 0)
            val colCount = lastDataCol + 1
            val isLandscape = colCount > 6
            val pageW = if (isLandscape) 842 else 595
            val pageH = if (isLandscape) 595 else 842
            val usableHeight = max(200f, pageH - 132f)
            val rowsPerPage = max(1, (usableHeight / 20f).toInt())
            val sheetPages = max(1, ceil(lastDataRow.toFloat() / rowsPerPage).toInt())
            for (p in 0 until sheetPages) {
                val startRow = p * rowsPerPage + 1
                val endRow = min(lastDataRow, startRow + rowsPerPage - 1)
                slices.add(ExcelPrintPageSlice(sheet, startRow, endRow, colCount, pageW, pageH))
            }
        }
        if (slices.isEmpty()) return

        val pdfDoc = PdfDocument()
        try {
            val totalPages = slices.size
            slices.forEachIndexed { idx, slice ->
                val pageInfo = PdfDocument.PageInfo.Builder(slice.pageW, slice.pageH, idx + 1).create()
                val page = pdfDoc.startPage(pageInfo)
                drawExcelPageOnCanvas(
                    context = context,
                    canvas = page.canvas,
                    sheet = slice.sheet,
                    startRow = slice.startRow,
                    endRow = slice.endRow,
                    colCount = slice.colCount,
                    pageW = slice.pageW.toFloat(),
                    pageH = slice.pageH.toFloat(),
                    pageNum = idx + 1,
                    totalPages = totalPages
                )
                pdfDoc.finishPage(page)
            }
            pdfDoc.writeTo(output)
        } finally {
            pdfDoc.close()
        }
    }

    /**
     * Çalışma sayfasını UTF-8 BOM + RFC-4180 uyumlu CSV formatında yazar.
     */
    fun exportExcelSheetToCsv(sheet: ExcelSheet, output: OutputStream) {
        output.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
        val lastDataRow = sheet.cells.keys.maxOfOrNull { it.first } ?: 0
        val lastDataCol = sheet.cells.keys.maxOfOrNull { it.second } ?: -1
        if (lastDataRow == 0 || lastDataCol < 0) return

        val writer = output.bufferedWriter(Charsets.UTF_8)
        for (r in 1..lastDataRow) {
            for (c in 0..lastDataCol) {
                if (c > 0) writer.write(",")
                val raw = sheet.cells[r to c]?.value.orEmpty()
                writer.write(escapeCsvField(raw))
            }
            writer.write("\r\n")
        }
        writer.flush()
    }

    private fun escapeCsvField(value: String): String {
        val needsQuotes = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        if (!needsQuotes) return value
        return "\"${value.replace("\"", "\"\"")}\""
    }

    private fun layoutWordPrintPages(
        sourcePages: List<WordPage>,
        pageSetup: WordPageSetup,
        pageW: Float,
        pageH: Float
    ): List<WordRenderPage> {
        val marginLeft = pageSetup.marginLeftPt.coerceIn(32f, pageW * 0.25f)
        val marginRight = pageSetup.marginRightPt.coerceIn(32f, pageW * 0.25f)
        val marginTop = pageSetup.marginTopPt.coerceIn(36f, pageH * 0.2f)
        val marginBottom = pageSetup.marginBottomPt.coerceIn(44f, pageH * 0.2f)
        val contentW = (pageW - marginLeft - marginRight).toInt().coerceAtLeast(100)
        val usableH = max(120f, pageH - marginTop - marginBottom - 16f)

        val result = mutableListOf<WordRenderPage>()

        for (pageData in sourcePages) {
            val currentItems = mutableListOf<WordPrintItem>()
            var usedH = 0f

            fun flushCurrentPage() {
                result.add(
                    WordRenderPage(
                        items = currentItems.toList(),
                        marginLeft = marginLeft,
                        marginRight = marginRight,
                        marginTop = marginTop
                    )
                )
                currentItems.clear()
                usedH = 0f
            }

            fun pushItem(item: WordPrintItem) {
                if (currentItems.isNotEmpty() && usedH + item.height > usableH) {
                    flushCurrentPage()
                }
                currentItems.add(item)
                usedH += item.height
            }

            for (el in pageData.elements) {
                when (el) {
                    is WordElement.WordParagraph -> {
                        if (el.text.isBlank() && el.images.isEmpty()) {
                            pushItem(WordPrintItem.BlankSpacer(10f))
                            continue
                        }
                        if (el.text.isNotBlank()) {
                            val fontSize = when {
                                el.headingLevel == 1 -> 18f
                                el.headingLevel == 2 -> 15f
                                el.headingLevel >= 3 -> 13f
                                else -> 11f
                            }
                            val bold = el.isBold || el.isHeading
                            val style = when {
                                bold && el.isItalic -> Typeface.BOLD_ITALIC
                                bold -> Typeface.BOLD
                                el.isItalic -> Typeface.ITALIC
                                else -> Typeface.NORMAL
                            }
                            val resolvedColor = el.colorHex?.takeIf { it.isNotBlank() }?.let { hex ->
                                try {
                                    Color.parseColor("#${hex.trim().removePrefix("#")}")
                                } catch (_: Exception) {
                                    Color.rgb(26, 28, 30)
                                }
                            } ?: Color.rgb(26, 28, 30)

                            val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                                color = resolvedColor
                                textSize = fontSize
                                typeface = Typeface.create(Typeface.DEFAULT, style)
                                isUnderlineText = el.isUnderline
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
                            val spacingAfter = if (el.isHeading) 10f else 7f
                            pushItem(WordPrintItem.ParagraphBlock(layout = layout, spacingAfter = spacingAfter))
                        }
                        for (img in el.images) {
                            val bmp = decodeSampledBitmap(img.bytes, maxDimPx = 1600) ?: continue
                            if (bmp.width <= 0 || bmp.height <= 0) continue
                            val aspect = bmp.width.toFloat() / bmp.height.toFloat()
                            val maxW = contentW.toFloat()
                            val maxH = usableH * 0.9f
                            var drawW = (img.widthPt?.takeIf { it > 4f } ?: maxW).coerceAtMost(maxW)
                            var drawH = drawW / aspect
                            if (drawH > maxH) {
                                drawH = maxH
                                drawW = (drawH * aspect).coerceAtMost(maxW)
                            }
                            pushItem(
                                WordPrintItem.ImageBlock(
                                    bitmap = bmp,
                                    drawW = drawW,
                                    drawH = drawH,
                                    alignment = el.alignment,
                                    spacingAfter = 8f
                                )
                            )
                        }
                    }
                    is WordElement.WordTable -> {
                        val rows = el.rows
                        if (rows.isEmpty()) continue
                        val colCount = max(1, rows.maxOf { it.cells.size })
                        val colW = contentW.toFloat() / colCount
                        val cellPad = 5f
                        val cellTextW = (colW - cellPad * 2f).toInt().coerceAtLeast(20)

                        for ((rowIdx, row) in rows.withIndex()) {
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
                            val spacingAfter = if (rowIdx == rows.lastIndex) 10f else 0f
                            pushItem(
                                WordPrintItem.TableRowBlock(
                                    layouts = layouts,
                                    colW = colW,
                                    rowH = rowH,
                                    cellPad = cellPad,
                                    isHeader = rowIdx == 0,
                                    spacingAfter = spacingAfter
                                )
                            )
                        }
                    }
                }
            }
            flushCurrentPage()
        }

        if (result.isEmpty()) {
            result.add(WordRenderPage(emptyList(), marginLeft, marginRight, marginTop))
        }
        return result
    }

    private fun drawWordRenderPageOnCanvas(
        context: Context,
        canvas: Canvas,
        renderPage: WordRenderPage,
        pageNumber: Int,
        totalPages: Int,
        pageW: Float,
        pageH: Float
    ) {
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

        val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val marginLeft = renderPage.marginLeft
        val marginRight = renderPage.marginRight
        val contentW = pageW - marginLeft - marginRight
        var y = renderPage.marginTop
        val contentClipBottom = pageH - 36f

        canvas.save()
        canvas.clipRect(0f, 0f, pageW, contentClipBottom)
        for (item in renderPage.items) {
            when (item) {
                is WordPrintItem.BlankSpacer -> {
                    y += item.height
                }
                is WordPrintItem.ParagraphBlock -> {
                    canvas.save()
                    canvas.translate(marginLeft, y)
                    item.layout.draw(canvas)
                    canvas.restore()
                    y += item.height
                }
                is WordPrintItem.ImageBlock -> {
                    val left = when (item.alignment?.lowercase()) {
                        "center" -> marginLeft + max(0f, (contentW - item.drawW) / 2f)
                        "right", "end" -> marginLeft + max(0f, contentW - item.drawW)
                        else -> marginLeft
                    }
                    canvas.drawBitmap(
                        item.bitmap,
                        null,
                        RectF(left, y, left + item.drawW, y + item.drawH),
                        bitmapPaint
                    )
                    y += item.height
                }
                is WordPrintItem.TableRowBlock -> {
                    for (colIdx in item.layouts.indices) {
                        val left = marginLeft + colIdx * item.colW
                        if (item.isHeader) {
                            canvas.drawRect(left, y, left + item.colW, y + item.rowH, headerBgPaint)
                        }
                        canvas.drawRect(left, y, left + item.colW, y + item.rowH, borderPaint)
                        canvas.save()
                        canvas.translate(left + item.cellPad, y + item.cellPad)
                        item.layouts[colIdx].draw(canvas)
                        canvas.restore()
                    }
                    y += item.height
                }
            }
        }
        canvas.restore()

        val footerText = context.getString(R.string.word_page_footer, pageNumber, totalPages)
        val footerW = footerPaint.measureText(footerText)
        canvas.drawText(footerText, pageW - marginRight - footerW, pageH - 22f, footerPaint)
    }

    private fun drawExcelPageOnCanvas(
        context: Context,
        canvas: Canvas,
        sheet: ExcelSheet,
        startRow: Int,
        endRow: Int,
        colCount: Int,
        pageW: Float,
        pageH: Float,
        pageNum: Int,
        totalPages: Int
    ) {
        val marginX = 36f
        val rowHeaderW = 28f
        val tableW = pageW - marginX * 2f
        val safeColCount = max(1, colCount)
        val dataColW = ((tableW - rowHeaderW) / safeColCount).coerceAtLeast(18f)
        val adaptiveFontSize = when {
            dataColW < 28f -> 6.5f
            dataColW < 40f -> 8f
            else -> 9.5f
        }
        val rowH = 20f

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
            textSize = adaptiveFontSize
            typeface = Typeface.DEFAULT_BOLD
        }
        val cellTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(26, 28, 30)
            textSize = adaptiveFontSize
        }
        val footerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(110, 114, 122)
            textSize = 9f
        }

        var y = 40f
        canvas.drawText(sheet.name, marginX, y, titlePaint)
        y += 14f

        drawGridCell(canvas, "#", marginX, y, rowHeaderW, rowH, headerTextPaint, headerBgPaint, borderPaint, center = true)
        for (col in 0 until safeColCount) {
            val left = marginX + rowHeaderW + col * dataColW
            if (left >= pageW - marginX + 0.5f) break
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

        for (r in startRow..endRow) {
            drawGridCell(canvas, r.toString(), marginX, y, rowHeaderW, rowH, headerTextPaint, headerBgPaint, borderPaint, center = true)
            for (col in 0 until safeColCount) {
                val left = marginX + rowHeaderW + col * dataColW
                if (left >= pageW - marginX + 0.5f) break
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

        val footerText = context.getString(R.string.word_page_footer, pageNum, totalPages)
        val fw = footerPaint.measureText(footerText)
        canvas.drawText(footerText, pageW - marginX - fw, pageH - 22f, footerPaint)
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

        val availWidth = (width - 6f).coerceAtLeast(4f)
        val drawnText = TextUtils.ellipsize(text, textPaint, availWidth, TextUtils.TruncateAt.END).toString()
        canvas.save()
        canvas.clipRect(left + 2f, top + 1f, left + width - 2f, top + height - 1f)
        val textW = textPaint.measureText(drawnText)
        val baseline = top + height / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
        val x = when {
            center -> left + max(3f, (width - textW) / 2f)
            alignRight -> max(left + 3f, left + width - 4f - textW)
            else -> left + 3f
        }
        canvas.drawText(drawnText, x, baseline, textPaint)
        canvas.restore()
    }

    private fun decodeSampledBitmap(bytes: ByteArray, maxDimPx: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sampleSize = 1
            val maxSide = max(bounds.outWidth, bounds.outHeight)
            while (maxSide / sampleSize > maxDimPx) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: Throwable) {
            null
        }
    }

    private fun containsPage(ranges: Array<out PageRange>, pageIndex: Int): Boolean {
        return ranges.any { range ->
            pageIndex in range.start..range.end
        }
    }
}
