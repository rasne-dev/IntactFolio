package dev.rasne.intactfolio.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.util.Matrix
import dev.rasne.intactfolio.model.PdfTextBlock
import dev.rasne.intactfolio.model.TextEditOperation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream
import java.util.UUID

class PdfEngine(private val context: Context) {

    private var currentFile: File? = null
    private var pfd: ParcelFileDescriptor? = null
    private var nativeRenderer: PdfRenderer? = null

    // Mutex to prevent concurrent PdfRenderer access (Android requires single-threaded usage)
    private val rendererMutex = Mutex()

    companion object {
        /** Tek bir sayfa bitmap'i için piksel bütçesi (~48 MB ARGB_8888). Büyük sayfalarda OOM'u önler. */
        private const val MAX_RENDER_PIXELS = 12_000_000L
        private const val A4_ASPECT_RATIO = 595.3f / 841.9f
        private const val MIN_FIT_FONT_SIZE = 6f

        /**
         * Örneklenen ARGB piksellerinin kanal bazlı medyanını 0..1 RGB üçlüsü olarak hesaplar.
         * Medyan kullanımı, kenardaki ince çizgilerin veya harf piksellerinin arka plan rengini bozmasını önler.
         */
        internal fun computeMedianRgb(pixels: IntArray): Triple<Float, Float, Float> {
            if (pixels.isEmpty()) return Triple(1f, 1f, 1f)
            val n = pixels.size
            val rs = IntArray(n)
            val gs = IntArray(n)
            val bs = IntArray(n)
            for (i in 0 until n) {
                val c = pixels[i]
                rs[i] = (c ushr 16) and 0xFF
                gs[i] = (c ushr 8) and 0xFF
                bs[i] = c and 0xFF
            }
            rs.sort()
            gs.sort()
            bs.sort()
            val mid = n / 2
            val r = if (n % 2 == 1) rs[mid] else (rs[mid - 1] + rs[mid]) / 2
            val g = if (n % 2 == 1) gs[mid] else (gs[mid - 1] + gs[mid]) / 2
            val b = if (n % 2 == 1) bs[mid] else (bs[mid - 1] + bs[mid]) / 2
            return Triple(r / 255f, g / 255f, b / 255f)
        }
    }

    suspend fun openFile(file: File): Int = withContext(Dispatchers.IO) {
        rendererMutex.withLock {
            closeInternal()
            currentFile = file
            openRendererHandles(file)
            return@withContext nativeRenderer?.pageCount ?: 0
        }
    }

    suspend fun getPageAspectRatios(): Map<Int, Float> = withContext(Dispatchers.IO) {
        rendererMutex.withLock {
            val renderer = nativeRenderer ?: return@withContext emptyMap()
            val ratios = HashMap<Int, Float>(renderer.pageCount)
            for (index in 0 until renderer.pageCount) {
                // A single unreadable page must not abort the whole document; fall back to A4.
                ratios[index] = try {
                    renderer.openPage(index).use { page ->
                        if (page.height > 0 && page.width > 0) {
                            page.width.toFloat() / page.height.toFloat()
                        } else {
                            A4_ASPECT_RATIO
                        }
                    }
                } catch (_: Exception) {
                    A4_ASPECT_RATIO
                }
            }
            return@withContext ratios
        }
    }

    private fun openRendererHandles(file: File) {
        closeRendererHandles()
        pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        nativeRenderer = PdfRenderer(pfd!!)
    }

    private fun closeRendererHandles() {
        try {
            nativeRenderer?.close()
        } catch (_: Exception) {}
        nativeRenderer = null

        try {
            pfd?.close()
        } catch (_: Exception) {}
        pfd = null
    }

    suspend fun renderPage(pageIndex: Int, densityMultiplier: Float = 3.0f): Bitmap? = withContext(Dispatchers.IO) {
        rendererMutex.withLock {
            val renderer = nativeRenderer ?: return@withContext null
            if (pageIndex < 0 || pageIndex >= renderer.pageCount) return@withContext null

            // Callers (edit/undo flows) are not guarded; a render failure must surface as null, not crash.
            val page = try {
                renderer.openPage(pageIndex)
            } catch (_: Exception) {
                return@withContext null
            }
            try {
                // Poster/plan gibi çok büyük sayfalarda bellek taşmasını önlemek için ölçeği sınırla
                var scale = PageGeometry.cappedRenderScale(page.width, page.height, densityMultiplier, MAX_RENDER_PIXELS)
                var attempt = 0
                while (attempt < 2) {
                    try {
                        val width = (page.width * scale).toInt().coerceAtLeast(1)
                        val height = (page.height * scale).toInt().coerceAtLeast(1)

                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)

                        try {
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        } catch (_: Exception) {
                            bitmap.recycle()
                            return@withContext null
                        }
                        return@withContext bitmap
                    } catch (_: OutOfMemoryError) {
                        // Bellek yetmedi: yarı çözünürlükle bir kez daha dene
                        scale /= 2f
                        attempt++
                    }
                }
                return@withContext null
            } finally {
                page.close()
            }
        }
    }

    suspend fun extractTextBlocks(pageIndex: Int, file: File? = currentFile): List<PdfTextBlock> = withContext(Dispatchers.IO) {
        val targetFile = file ?: return@withContext emptyList()
        if (!targetFile.exists()) return@withContext emptyList()

        try {
            PDDocument.load(targetFile).use { doc ->
                if (pageIndex < 0 || pageIndex >= doc.numberOfPages) {
                    return@withContext emptyList()
                }
                val locator = PdfTextLocator(pageIndex)
                return@withContext locator.locateTextBlocks(doc)
            }
        } catch (e: Exception) {
            return@withContext emptyList()
        }
    }

    private fun resolveFont(
        doc: PDDocument,
        isBold: Boolean = false,
        isItalic: Boolean = false
    ): Pair<PDFont, Boolean> {
        val candidateFontPaths = when {
            isBold && isItalic -> listOf(
                "/system/fonts/Roboto-BoldItalic.ttf",
                "/system/fonts/RobotoStatic-BoldItalic.ttf",
                "/system/fonts/NotoSans-BoldItalic.ttf",
                "/system/fonts/Roboto-Bold.ttf",
                "/system/fonts/Roboto-Regular.ttf"
            )
            isBold -> listOf(
                "/system/fonts/Roboto-Bold.ttf",
                "/system/fonts/RobotoStatic-Bold.ttf",
                "/system/fonts/NotoSans-Bold.ttf",
                "/system/fonts/DroidSans-Bold.ttf",
                "/system/fonts/Roboto-Regular.ttf"
            )
            isItalic -> listOf(
                "/system/fonts/Roboto-Italic.ttf",
                "/system/fonts/RobotoStatic-Italic.ttf",
                "/system/fonts/NotoSans-Italic.ttf",
                "/system/fonts/Roboto-Regular.ttf"
            )
            else -> listOf(
                "/system/fonts/Roboto-Regular.ttf",
                "/system/fonts/RobotoStatic-Regular.ttf",
                "/system/fonts/NotoSans-Regular.ttf",
                "/system/fonts/NotoSansTurkish-Regular.ttf",
                "/system/fonts/DroidSans.ttf"
            )
        }

        for (path in candidateFontPaths) {
            val f = File(path)
            if (f.exists() && f.canRead()) {
                try {
                    val font = PDType0Font.load(doc, f)
                    return Pair(font, true)
                } catch (_: Exception) {}
            }
        }

        val fallback = when {
            isBold && isItalic -> PDType1Font.HELVETICA_BOLD_OBLIQUE
            isBold -> PDType1Font.HELVETICA_BOLD
            isItalic -> PDType1Font.HELVETICA_OBLIQUE
            else -> PDType1Font.HELVETICA
        }
        return Pair(fallback, false)
    }

    private fun setTextColor(contentStream: PDPageContentStream, colorRgb: Int) {
        val r = ((colorRgb shr 16) and 0xFF) / 255f
        val g = ((colorRgb shr 8) and 0xFF) / 255f
        val b = (colorRgb and 0xFF) / 255f
        contentStream.setNonStrokingColor(r, g, b)
    }

    private fun setStrokeColor(contentStream: PDPageContentStream, colorRgb: Int) {
        val r = ((colorRgb shr 16) and 0xFF) / 255f
        val g = ((colorRgb shr 8) and 0xFF) / 255f
        val b = (colorRgb and 0xFF) / 255f
        contentStream.setStrokingColor(r, g, b)
    }

    private fun drawUnderlineIfNeeded(
        contentStream: PDPageContentStream,
        x: Float,
        baselineY: Float,
        textWidth: Float,
        fontSize: Float,
        colorRgb: Int,
        isUnderline: Boolean
    ) {
        if (!isUnderline || textWidth <= 0f) return
        val underlineY = baselineY - maxOf(1.5f, fontSize * 0.12f)
        setStrokeColor(contentStream, colorRgb)
        contentStream.setLineWidth(maxOf(0.75f, fontSize * 0.06f))
        contentStream.moveTo(x, underlineY)
        contentStream.lineTo(x + textWidth, underlineY)
        contentStream.stroke()
    }

    private fun sanitizeForType1(text: String): String {
        val sb = StringBuilder(text.length)
        for (c in text) {
            when (c) {
                'ı' -> sb.append('i')
                'İ' -> sb.append('I')
                'ş' -> sb.append('s')
                'Ş' -> sb.append('S')
                'ğ' -> sb.append('g')
                'Ğ' -> sb.append('G')
                'ç' -> sb.append('c')
                'Ç' -> sb.append('C')
                'ö' -> sb.append('o')
                'Ö' -> sb.append('O')
                'ü' -> sb.append('u')
                'Ü' -> sb.append('U')
                else -> {
                    // Only include characters in WinAnsiEncoding range
                    if (c.code in 32..255) {
                        sb.append(c)
                    } else {
                        sb.append('?')
                    }
                }
            }
        }
        return sb.toString()
    }

    /** Görüntülenen (CropBox + /Rotate uygulanmış) sayfa yüksekliği. PDFTextStripper koordinatlarıyla aynı uzay. */
    private fun displayHeightOf(page: PDPage): Float {
        val crop = page.cropBox
        return PageGeometry.displaySize(crop.width, crop.height, page.rotation).second
    }

    /** Görüntülenen (CropBox + /Rotate uygulanmış) sayfa genişliği. */
    private fun displayWidthOf(page: PDPage): Float {
        val crop = page.cropBox
        return PageGeometry.displaySize(crop.width, crop.height, page.rotation).first
    }

    /**
     * İçerik akışını "görüntü uzayına" alır: sol-alt orijin, y yukarı, döndürülmüş ve kırpılmış sayfa.
     * Böylece aşağıdaki çizim kodu, sayfa döndürülmüş veya MediaBox orijini (0,0) değilse de doğru yere yazar.
     * Standart (döndürülmemiş, orijini 0,0 olan) sayfalarda dönüşüm kimliktir ve hiçbir şey eklenmez.
     */
    private fun enterDisplaySpace(contentStream: PDPageContentStream, page: PDPage) {
        val crop = page.cropBox
        val m = PageGeometry.displayToUserMatrix(
            crop.lowerLeftX, crop.lowerLeftY, crop.width, crop.height, page.rotation
        )
        if (!PageGeometry.isIdentity(m)) {
            contentStream.transform(Matrix(m[0], m[1], m[2], m[3], m[4], m[5]))
        }
    }

    /**
     * Satır sonu, sekme ve diğer kontrol karakterlerini tek boşluğa çevirir.
     * Aksi halde fontlarda glifi olmadığı için metne '?' olarak yazılırdı.
     */
    private fun normalizeControlChars(text: String): String {
        val sb = StringBuilder(text.length)
        var lastWasSpace = false
        for (c in text) {
            val isControl = c.code < 32 || c.code == 0x7F || c == '\u2028' || c == '\u2029'
            if (isControl) {
                if (!lastWasSpace) sb.append(' ')
                lastWasSpace = true
            } else {
                sb.append(c)
                lastWasSpace = (c == ' ')
            }
        }
        return sb.toString().trim()
    }

    /**
     * Önce geçici dosyaya yazıp sonra yerine taşır. Kayıt sırasında (disk dolu, süreç ölümü vb.)
     * hata olursa çalışma dosyası bozulmaz ve önceki hali korunur.
     */
    private fun saveAtomically(doc: PDDocument, target: File) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        try {
            doc.save(tmp)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    /**
     * Metin bloğunun dış çevresindeki piksellerden sayfa arka plan rengini örnekler.
     * rendererMutex kilidi altındayken ve nativeRenderer henüz kapatılmadan çağrılmalıdır.
     */
    private fun sampleBackgroundColorLocked(pageIndex: Int, normalizedBounds: RectF): Triple<Float, Float, Float> {
        val renderer = nativeRenderer ?: return Triple(1f, 1f, 1f)
        if (pageIndex < 0 || pageIndex >= renderer.pageCount) return Triple(1f, 1f, 1f)
        var bitmap: Bitmap? = null
        val page = try {
            renderer.openPage(pageIndex)
        } catch (_: Exception) {
            return Triple(1f, 1f, 1f)
        }
        try {
            val scale = PageGeometry.cappedRenderScale(page.width, page.height, 1.0f, 1_500_000L)
            val bmpW = (page.width * scale).toInt().coerceAtLeast(16)
            val bmpH = (page.height * scale).toInt().coerceAtLeast(16)
            bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

            val pad = 3
            val x1 = (normalizedBounds.left * bmpW).toInt()
            val y1 = (normalizedBounds.top * bmpH).toInt()
            val x2 = (normalizedBounds.right * bmpW).toInt()
            val y2 = (normalizedBounds.bottom * bmpH).toInt()

            val topY = (y1 - pad).coerceIn(0, bmpH - 1)
            val botY = (y2 + pad).coerceIn(0, bmpH - 1)
            val leftX = (x1 - pad).coerceIn(0, bmpW - 1)
            val rightX = (x2 + pad).coerceIn(0, bmpW - 1)
            val clampedX1 = x1.coerceIn(0, bmpW - 1)
            val clampedX2 = x2.coerceIn(clampedX1, bmpW - 1)
            val clampedY1 = y1.coerceIn(0, bmpH - 1)
            val clampedY2 = y2.coerceIn(clampedY1, bmpH - 1)

            val samples = IntArray(40)
            var count = 0
            val stepsH = 12
            val spanX = (clampedX2 - clampedX1).coerceAtLeast(1)
            for (i in 0..stepsH) {
                val sx = (clampedX1 + (spanX * i) / stepsH).coerceIn(0, bmpW - 1)
                if (count < samples.size) samples[count++] = bitmap.getPixel(sx, topY)
                if (count < samples.size) samples[count++] = bitmap.getPixel(sx, botY)
            }
            val stepsV = 5
            val spanY = (clampedY2 - clampedY1).coerceAtLeast(1)
            for (i in 0..stepsV) {
                val sy = (clampedY1 + (spanY * i) / stepsV).coerceIn(0, bmpH - 1)
                if (count < samples.size) samples[count++] = bitmap.getPixel(leftX, sy)
                if (count < samples.size) samples[count++] = bitmap.getPixel(rightX, sy)
            }
            return computeMedianRgb(samples.copyOf(count))
        } catch (_: Throwable) {
            return Triple(1f, 1f, 1f)
        } finally {
            try {
                page.close()
            } catch (_: Exception) {}
            try {
                bitmap?.recycle()
            } catch (_: Exception) {}
        }
    }

    /**
     * Applies a modification directly to the working PDF file,
     * re-opens renderer handles, allowing instant live re-rendering.
     */
    suspend fun applyEditLive(
        operation: TextEditOperation,
        targetFile: File
    ): Result<PdfTextBlock?> = withContext(Dispatchers.IO) {
        rendererMutex.withLock {
            try {
                val (bgR, bgG, bgB) = sampleBackgroundColorLocked(
                    operation.targetBlock.pageIndex,
                    operation.targetBlock.normalizedBounds
                )
                closeRendererHandles()

                var updatedBlock: PdfTextBlock? = null
                PDDocument.load(targetFile).use { doc ->
                    val (font, isUnicodeFont) = resolveFont(doc, operation.isBold, operation.isItalic)
                    val pageIdx = operation.targetBlock.pageIndex

                    if (pageIdx in 0 until doc.numberOfPages) {
                        val page = doc.getPage(pageIdx)
                        val pageWidth = displayWidthOf(page)
                        val pageHeight = displayHeightOf(page)

                        val contentStream = PDPageContentStream(
                            doc,
                            page,
                            PDPageContentStream.AppendMode.APPEND,
                            true,
                            true
                        )
                        enterDisplaySpace(contentStream, page)

                        val bounds = operation.targetBlock.pdfBounds
                        val pdfY = pageHeight - bounds.bottom
                        val boxHeight = bounds.height()
                        val boxWidth = bounds.width()

                        // Generous padding around the bounding box to ensure zero text traces or underlines remain
                        val padX = maxOf(4f, operation.targetBlock.fontSize * 0.12f)
                        val padY = maxOf(3f, operation.targetBlock.fontSize * 0.16f)

                        contentStream.setNonStrokingColor(bgR, bgG, bgB)
                        contentStream.addRect(
                            bounds.left - padX,
                            pdfY - padY,
                            boxWidth + (padX * 2f),
                            boxHeight + (padY * 2f)
                        )
                        contentStream.fill()

                        // If not removed, draw the replacement text
                        if (!operation.isRemoved && operation.newText.isNotBlank()) {
                            val cleanedNewText = normalizeControlChars(operation.newText)
                            var textToWrite = if (isUnicodeFont) cleanedNewText else sanitizeForType1(cleanedNewText)
                            var targetFontSize = operation.fontSizeOverride?.takeIf { it > 0f }
                                ?: operation.targetBlock.fontSize
                            if (targetFontSize <= 0f) targetFontSize = 12f

                            var textWidth = try {
                                font.getStringWidth(textToWrite) / 1000f * targetFontSize
                            } catch (e: Exception) {
                                textToWrite = sanitizeForType1(textToWrite)
                                try {
                                    font.getStringWidth(textToWrite) / 1000f * targetFontSize
                                } catch (_: Exception) {
                                    textToWrite.length * targetFontSize * 0.5f
                                }
                            }

                            if (operation.horizontalAlign == null &&
                                operation.fontSizeOverride == null &&
                                textWidth > boxWidth &&
                                boxWidth > 1f
                            ) {
                                val ratio = (boxWidth / textWidth).coerceIn(0.4f, 1f)
                                targetFontSize *= ratio
                                textWidth = try {
                                    font.getStringWidth(textToWrite) / 1000f * targetFontSize
                                } catch (_: Exception) {
                                    boxWidth
                                }
                            }

                            // Aligned or resized text is not limited to its old box; keep it inside the page.
                            val availableWidth = if (operation.horizontalAlign != null) {
                                pageWidth * 0.84f
                            } else {
                                pageWidth * 0.96f - bounds.left
                            }
                            if (availableWidth > 1f && textWidth > availableWidth) {
                                targetFontSize = (targetFontSize * availableWidth / textWidth).coerceAtLeast(MIN_FIT_FONT_SIZE)
                                textWidth = measureTextWidth(font, textToWrite, targetFontSize)
                            }

                            val targetX = when (operation.horizontalAlign?.lowercase()) {
                                "left" -> (pageWidth * 0.08f).coerceIn(0f, (pageWidth - textWidth).coerceAtLeast(0f))
                                "center" -> ((pageWidth - textWidth) / 2f).coerceIn(0f, (pageWidth - textWidth).coerceAtLeast(0f))
                                "right" -> (pageWidth * 0.92f - textWidth).coerceIn(0f, (pageWidth - textWidth).coerceAtLeast(0f))
                                else -> bounds.left
                            }

                            val baselineFromTop = if (operation.targetBlock.baselineY > 0f) {
                                operation.targetBlock.baselineY
                            } else {
                                bounds.bottom - (boxHeight * 0.15f)
                            }
                            val targetY = pageHeight - baselineFromTop

                            contentStream.beginText()
                            contentStream.setFont(font, targetFontSize)
                            setTextColor(contentStream, operation.colorRgb)
                            contentStream.newLineAtOffset(targetX, targetY)
                            try {
                                contentStream.showText(textToWrite)
                            } catch (e: Exception) {
                                contentStream.showText(sanitizeForType1(textToWrite))
                            }
                            contentStream.endText()

                            drawUnderlineIfNeeded(
                                contentStream = contentStream,
                                x = targetX,
                                baselineY = targetY,
                                textWidth = textWidth,
                                fontSize = targetFontSize,
                                colorRgb = operation.colorRgb,
                                isUnderline = operation.isUnderline
                            )

                            val topPdf = minOf(bounds.top, baselineFromTop - targetFontSize * 1.15f)
                            val bottomPdf = maxOf(bounds.bottom, baselineFromTop + targetFontSize * 0.35f)
                            val newPdfBounds = RectF(targetX, topPdf, targetX + textWidth, bottomPdf)
                            val newNormBounds = RectF(
                                (newPdfBounds.left / pageWidth).coerceIn(0f, 1f),
                                (newPdfBounds.top / pageHeight).coerceIn(0f, 1f),
                                (newPdfBounds.right / pageWidth).coerceIn(0f, 1f),
                                (newPdfBounds.bottom / pageHeight).coerceIn(0f, 1f)
                            )
                            updatedBlock = operation.targetBlock.copy(
                                text = textToWrite,
                                normalizedBounds = newNormBounds,
                                pdfBounds = newPdfBounds,
                                fontSize = targetFontSize,
                                baselineY = baselineFromTop,
                                isBold = operation.isBold,
                                isItalic = operation.isItalic,
                                colorRgb = operation.colorRgb,
                                isUnderline = operation.isUnderline
                            )
                        }

                        contentStream.close()
                    }

                    saveAtomically(doc, targetFile)
                }

                currentFile = targetFile
                openRendererHandles(targetFile)
                return@withContext Result.success(updatedBlock)
            } catch (e: Exception) {
                try {
                    currentFile?.let { openRendererHandles(it) }
                } catch (_: Exception) {}
                return@withContext Result.failure(e)
            }
        }
    }

    suspend fun addTextLive(
        targetFile: File,
        pageIndex: Int,
        text: String,
        normX: Float,
        normY: Float,
        fontSize: Float,
        isBold: Boolean = false,
        isItalic: Boolean = false,
        colorRgb: Int = 0x000000,
        isUnderline: Boolean = false,
        horizontalAlign: String? = null
    ): Result<PdfTextBlock> = withContext(Dispatchers.IO) {
        rendererMutex.withLock {
            try {
                closeRendererHandles()

                var newBlock: PdfTextBlock? = null
                PDDocument.load(targetFile).use { doc ->
                    val (font, isUnicodeFont) = resolveFont(doc, isBold, isItalic)
                    if (pageIndex in 0 until doc.numberOfPages) {
                        val page = doc.getPage(pageIndex)
                        val pageWidth = displayWidthOf(page)
                        val pageHeight = displayHeightOf(page)

                        val contentStream = PDPageContentStream(
                            doc,
                            page,
                            PDPageContentStream.AppendMode.APPEND,
                            true,
                            true
                        )
                        enterDisplaySpace(contentStream, page)

                        val cleanedText = normalizeControlChars(text)
                        val textToWrite = if (isUnicodeFont) cleanedText else sanitizeForType1(cleanedText)
                        var targetFontSize = if (fontSize > 0f) fontSize else 14f

                        var textWidth = measureTextWidth(font, textToWrite, targetFontSize)
                        // Long single-line text would run off the page: shrink it to the printable width.
                        val availableWidth = pageWidth * 0.84f
                        if (textWidth > availableWidth) {
                            targetFontSize = (targetFontSize * availableWidth / textWidth).coerceAtLeast(MIN_FIT_FONT_SIZE)
                            textWidth = measureTextWidth(font, textToWrite, targetFontSize)
                        }

                        val normWidth = (textWidth / pageWidth).coerceIn(0f, 1f)
                        val resolvedNormX = when (horizontalAlign?.lowercase()) {
                            "left" -> 0.08f.coerceIn(0f, (1f - normWidth).coerceAtLeast(0f))
                            "center" -> ((1f - normWidth) / 2f).coerceIn(0f, 1f)
                            "right" -> (0.92f - normWidth).coerceIn(0f, (1f - normWidth).coerceAtLeast(0f))
                            // Keep the tapped position, but pull the line back so it ends inside the page.
                            else -> normX.coerceIn(0f, (0.96f - normWidth).coerceAtLeast(0f))
                        }

                        val x = resolvedNormX * pageWidth
                        val y = pageHeight - (normY * pageHeight)

                        contentStream.beginText()
                        contentStream.setFont(font, targetFontSize)
                        setTextColor(contentStream, colorRgb)
                        contentStream.newLineAtOffset(x, y)
                        try {
                            contentStream.showText(textToWrite)
                        } catch (e: Exception) {
                            contentStream.showText(sanitizeForType1(textToWrite))
                        }
                        contentStream.endText()

                        drawUnderlineIfNeeded(
                            contentStream = contentStream,
                            x = x,
                            baselineY = y,
                            textWidth = textWidth,
                            fontSize = targetFontSize,
                            colorRgb = colorRgb,
                            isUnderline = isUnderline
                        )
                        contentStream.close()

                        val topOfChar = normY - (targetFontSize * 1.15f / pageHeight)
                        val bottomOfChar = normY + (targetFontSize * 0.35f / pageHeight)

                        val normRect = RectF(
                            resolvedNormX.coerceIn(0f, 1f),
                            topOfChar.coerceIn(0f, 1f),
                            (resolvedNormX + normWidth).coerceIn(0f, 1f),
                            bottomOfChar.coerceIn(0f, 1f)
                        )
                        val pdfRect = RectF(
                            x,
                            topOfChar * pageHeight,
                            x + textWidth,
                            bottomOfChar * pageHeight
                        )

                        newBlock = PdfTextBlock(
                            id = UUID.randomUUID().toString(),
                            text = textToWrite,
                            pageIndex = pageIndex,
                            normalizedBounds = normRect,
                            pdfBounds = pdfRect,
                            fontSize = targetFontSize,
                            baselineY = normY * pageHeight,
                            isBold = isBold,
                            isItalic = isItalic,
                            colorRgb = colorRgb,
                            isUnderline = isUnderline
                        )
                    }

                    saveAtomically(doc, targetFile)
                }

                currentFile = targetFile
                openRendererHandles(targetFile)
                return@withContext if (newBlock != null) Result.success(newBlock!!) else Result.failure(IllegalStateException("Sayfa bulunamadı."))
            } catch (e: Exception) {
                try {
                    currentFile?.let { openRendererHandles(it) }
                } catch (_: Exception) {}
                return@withContext Result.failure(e)
            }
        }
    }

    suspend fun moveTextBlockLive(
        targetFile: File,
        block: PdfTextBlock,
        newNormX: Float,
        newNormY: Float
    ): Result<PdfTextBlock> = withContext(Dispatchers.IO) {
        rendererMutex.withLock {
            try {
                val (bgR, bgG, bgB) = sampleBackgroundColorLocked(block.pageIndex, block.normalizedBounds)
                closeRendererHandles()

                var updatedBlock: PdfTextBlock? = null
                PDDocument.load(targetFile).use { doc ->
                    val (font, isUnicodeFont) = resolveFont(doc, block.isBold, block.isItalic)
                    val pageIdx = block.pageIndex

                    if (pageIdx in 0 until doc.numberOfPages) {
                        val page = doc.getPage(pageIdx)
                        val pageWidth = displayWidthOf(page)
                        val pageHeight = displayHeightOf(page)

                        val contentStream = PDPageContentStream(
                            doc,
                            page,
                            PDPageContentStream.AppendMode.APPEND,
                            true,
                            true
                        )
                        enterDisplaySpace(contentStream, page)

                        // 1. Cover original text with sampled background color
                        val bounds = block.pdfBounds
                        val pdfY = pageHeight - bounds.bottom
                        val boxHeight = bounds.height()
                        val boxWidth = bounds.width()

                        val padX = maxOf(4f, block.fontSize * 0.12f)
                        val padY = maxOf(3f, block.fontSize * 0.16f)

                        contentStream.setNonStrokingColor(bgR, bgG, bgB)
                        contentStream.addRect(
                            bounds.left - padX,
                            pdfY - padY,
                            boxWidth + (padX * 2f),
                            boxHeight + (padY * 2f)
                        )
                        contentStream.fill()

                        // 2. Draw text at new location
                        val cleanedBlockText = normalizeControlChars(block.text)
                        val textToWrite = if (isUnicodeFont) cleanedBlockText else sanitizeForType1(cleanedBlockText)
                        val targetFontSize = if (block.fontSize > 0f) block.fontSize else 12f

                        val textWidth = try {
                            font.getStringWidth(textToWrite) / 1000f * targetFontSize
                        } catch (e: Exception) {
                            val san = sanitizeForType1(textToWrite)
                            try {
                                font.getStringWidth(san) / 1000f * targetFontSize
                            } catch (_: Exception) {
                                san.length * targetFontSize * 0.5f
                            }
                        }

                        val baselineNormY = (newNormY + (targetFontSize * 1.15f / pageHeight)).coerceIn(0f, 1f)
                        val newX = newNormX * pageWidth
                        val newY = pageHeight - (baselineNormY * pageHeight)

                        contentStream.beginText()
                        contentStream.setFont(font, targetFontSize)
                        setTextColor(contentStream, block.colorRgb)
                        contentStream.newLineAtOffset(newX, newY)
                        try {
                            contentStream.showText(textToWrite)
                        } catch (e: Exception) {
                            contentStream.showText(sanitizeForType1(textToWrite))
                        }
                        contentStream.endText()
                        drawUnderlineIfNeeded(
                            contentStream = contentStream,
                            x = newX,
                            baselineY = newY,
                            textWidth = textWidth,
                            fontSize = targetFontSize,
                            colorRgb = block.colorRgb,
                            isUnderline = block.isUnderline
                        )
                        contentStream.close()

                        val topOfChar = newNormY
                        val bottomOfChar = baselineNormY + (targetFontSize * 0.35f / pageHeight)
                        val normWidth = textWidth / pageWidth

                        val normRect = RectF(
                            newNormX.coerceIn(0f, 1f),
                            topOfChar.coerceIn(0f, 1f),
                            (newNormX + normWidth).coerceIn(0f, 1f),
                            bottomOfChar.coerceIn(0f, 1f)
                        )
                        val pdfRect = RectF(
                            newX,
                            topOfChar * pageHeight,
                            newX + textWidth,
                            bottomOfChar * pageHeight
                        )

                        updatedBlock = block.copy(
                            normalizedBounds = normRect,
                            pdfBounds = pdfRect,
                            baselineY = baselineNormY * pageHeight
                        )
                    }

                    saveAtomically(doc, targetFile)
                }

                currentFile = targetFile
                openRendererHandles(targetFile)
                return@withContext if (updatedBlock != null) Result.success(updatedBlock!!) else Result.failure(IllegalStateException("Metin taşınamadı."))
            } catch (e: Exception) {
                try {
                    currentFile?.let { openRendererHandles(it) }
                } catch (_: Exception) {}
                return@withContext Result.failure(e)
            }
        }
    }

    /**
     * Geri alma için: çalışma dosyasını anlık görüntüyle değiştirir.
     * Render tutamaçları mutex altında kapatılıp yeniden açıldığından, sürmekte olan bir render
     * ile çakışıp çökme riski yoktur. Kopyalama önce geçici dosyaya yapılır; başarısız olursa
     * mevcut çalışma dosyası bozulmaz.
     */
    suspend fun restoreFile(snapshot: File, target: File): Int = withContext(Dispatchers.IO) {
        rendererMutex.withLock {
            closeRendererHandles()
            val tmp = File(target.parentFile, target.name + ".restore")
            try {
                snapshot.copyTo(tmp, overwrite = true)
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                }
            } catch (e: Exception) {
                try { openRendererHandles(target) } catch (_: Exception) {}
                throw e
            } finally {
                if (tmp.exists()) tmp.delete()
            }
            currentFile = target
            openRendererHandles(target)
            return@withContext nativeRenderer?.pageCount ?: 0
        }
    }

    suspend fun addNewPage(
        targetFile: File,
        insertAfterPageIndex: Int = -1
    ): Result<Int> = withContext(Dispatchers.IO) {
        rendererMutex.withLock {
            try {
                closeRendererHandles()

                val newCount = PDDocument.load(targetFile).use { doc ->
                    val referencePage = if (doc.numberOfPages > 0) {
                        doc.getPage(
                            if (insertAfterPageIndex in 0 until doc.numberOfPages) insertAfterPageIndex else 0
                        )
                    } else {
                        null
                    }
                    val pageSize = if (referencePage != null) {
                        val ref = referencePage.mediaBox
                        PDRectangle(ref.width, ref.height)
                    } else {
                        PDRectangle.A4
                    }

                    val newPage = PDPage(pageSize)
                    // Yeni sayfa, yanına eklendiği sayfayla aynı yönde görünsün
                    if (referencePage != null) newPage.rotation = referencePage.rotation
                    val total = doc.numberOfPages

                    if (insertAfterPageIndex in 0 until (total - 1)) {
                        val next = doc.getPage(insertAfterPageIndex + 1)
                        doc.pages.insertBefore(newPage, next)
                    } else {
                        doc.addPage(newPage)
                    }

                    saveAtomically(doc, targetFile)
                    doc.numberOfPages
                }

                currentFile = targetFile
                openRendererHandles(targetFile)
                return@withContext Result.success(newCount)
            } catch (e: Exception) {
                try {
                    currentFile?.let { openRendererHandles(it) }
                } catch (_: Exception) {}
                return@withContext Result.failure(e)
            }
        }
    }

    suspend fun deletePage(
        targetFile: File,
        pageIndex: Int
    ): Result<Int> = withContext(Dispatchers.IO) {
        rendererMutex.withLock {
            try {
                closeRendererHandles()
                val newCount = PDDocument.load(targetFile).use { doc ->
                    if (doc.numberOfPages <= 1) {
                        throw IllegalStateException("Son sayfa silinemez.")
                    }
                    if (pageIndex !in 0 until doc.numberOfPages) {
                        throw IllegalArgumentException("Geçersiz sayfa indeksi: $pageIndex")
                    }
                    doc.removePage(pageIndex)
                    saveAtomically(doc, targetFile)
                    doc.numberOfPages
                }
                currentFile = targetFile
                openRendererHandles(targetFile)
                return@withContext Result.success(newCount)
            } catch (e: Exception) {
                try {
                    currentFile?.let { openRendererHandles(it) }
                } catch (_: Exception) {}
                return@withContext Result.failure(e)
            }
        }
    }

    private fun measureTextWidth(font: PDFont, text: String, fontSize: Float): Float = try {
        font.getStringWidth(text) / 1000f * fontSize
    } catch (_: Exception) {
        try {
            font.getStringWidth(sanitizeForType1(text)) / 1000f * fontSize
        } catch (_: Exception) {
            text.length * fontSize * 0.5f
        }
    }

    /** True only when the file needs a user (open) password; owner-only restrictions open without one. */
    suspend fun requiresPassword(file: File): Boolean = withContext(Dispatchers.IO) {
        try {
            PDDocument.load(file).close()
            false
        } catch (_: InvalidPasswordException) {
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Replaces [file] with a decrypted copy so PdfRenderer and live editing can work on it.
     * The decrypted copy lives only in the app-private cache. Returns false on a wrong password.
     */
    suspend fun decryptInPlace(file: File, password: String): Boolean = withContext(Dispatchers.IO) {
        val temp = File(file.parentFile, "${file.name}.dec")
        try {
            PDDocument.load(file, password).use { doc ->
                doc.isAllSecurityToBeRemoved = true
                doc.save(temp)
            }
            if (!temp.renameTo(file)) {
                temp.copyTo(file, overwrite = true)
                temp.delete()
            }
            true
        } catch (_: InvalidPasswordException) {
            temp.delete()
            false
        }
    }

    /** Writes [source] to [output] protected again with [password] (AES-256, all permissions kept). */
    fun writeEncrypted(source: File, output: OutputStream, password: String) {
        PDDocument.load(source).use { doc ->
            val policy = StandardProtectionPolicy(password, password, AccessPermission())
            policy.encryptionKeyLength = 256
            doc.protect(policy)
            doc.save(output)
        }
    }

    suspend fun createBlankPdf(targetFile: File): File = withContext(Dispatchers.IO) {
        PDDocument().use { document ->
            document.addPage(PDPage(PDRectangle.A4))
            document.save(targetFile)
        }
        return@withContext targetFile
    }

    suspend fun createSamplePdf(targetFile: File): File = withContext(Dispatchers.IO) {
        val document = PDDocument()
        val page = PDPage(PDRectangle.A4)
        document.addPage(page)

        val contentStream = PDPageContentStream(document, page)

        // Title
        contentStream.beginText()
        contentStream.setFont(PDType1Font.HELVETICA_BOLD, 22f)
        contentStream.newLineAtOffset(50f, 750f)
        contentStream.showText("IntactFolio Ornek Belge")
        contentStream.endText()

        // Subtitle
        contentStream.beginText()
        contentStream.setFont(PDType1Font.HELVETICA, 13f)
        contentStream.setNonStrokingColor(0.2f, 0.4f, 0.8f)
        contentStream.newLineAtOffset(50f, 720f)
        contentStream.showText("Sayfa Duzenini Koruyan PDF Duzenleyici")
        contentStream.endText()

        // Horizontal separator
        contentStream.setStrokingColor(0.8f, 0.8f, 0.8f)
        contentStream.setLineWidth(1f)
        contentStream.moveTo(50f, 700f)
        contentStream.lineTo(545f, 700f)
        contentStream.stroke()

        // Paragraph 1
        contentStream.beginText()
        contentStream.setFont(PDType1Font.HELVETICA, 12f)
        contentStream.setNonStrokingColor(0f, 0f, 0f)
        contentStream.newLineAtOffset(50f, 660f)
        contentStream.showText("Bu metin uzerine dokunarak dogrudan degistirebilirsiniz.")
        contentStream.endText()

        // Paragraph 2
        contentStream.beginText()
        contentStream.setFont(PDType1Font.HELVETICA, 12f)
        contentStream.newLineAtOffset(50f, 630f)
        contentStream.showText("Duzenleme sonrasinda sayfa duzeni ve satir yapisi bozulmaz.")
        contentStream.endText()

        // Paragraph 3
        contentStream.beginText()
        contentStream.setFont(PDType1Font.HELVETICA_BOLD, 12f)
        contentStream.newLineAtOffset(50f, 600f)
        contentStream.showText("Istediginiz metni silebilir veya yerine yeni metin yazabilirsiniz.")
        contentStream.endText()

        // Paragraph 4
        contentStream.beginText()
        contentStream.setFont(PDType1Font.HELVETICA_OBLIQUE, 11f)
        contentStream.setNonStrokingColor(0.4f, 0.4f, 0.4f)
        contentStream.newLineAtOffset(50f, 550f)
        contentStream.showText("Kaydet butonuna basarak duzenlenmis PDF belgenizi disa aktarabilirsiniz.")
        contentStream.endText()

        contentStream.close()
        document.save(targetFile)
        document.close()

        return@withContext targetFile
    }

    fun close() {
        closeRendererHandles()
        currentFile = null
    }

    private fun closeInternal() {
        closeRendererHandles()
        currentFile = null
    }
}
