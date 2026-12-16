package dev.rasne.intactfolio.core

import dev.rasne.intactfolio.model.ExcelCell
import dev.rasne.intactfolio.model.ExcelCellFormat
import dev.rasne.intactfolio.model.ExcelSheet
import dev.rasne.intactfolio.model.ExcelWorkbookData
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilder
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import kotlin.math.max

class XlsxEngine {

    companion object {
        const val S_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
        const val XML_NS = "http://www.w3.org/XML/1998/namespace"
        private const val R_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        private const val WORKBOOK_ENTRY = "xl/workbook.xml"
        private const val WORKBOOK_RELS_ENTRY = "xl/_rels/workbook.xml.rels"
        private const val CONTENT_TYPES_ENTRY = "[Content_Types].xml"
        private const val SHARED_STRINGS_ENTRY = "xl/sharedStrings.xml"
        private const val CALC_CHAIN_ENTRY = "xl/calcChain.xml"
        private const val STYLES_ENTRY = "xl/styles.xml"
        private const val STYLES_REL_TYPE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles"
        private const val STYLES_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"
        private const val PKG_REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships"
        private const val CT_NS = "http://schemas.openxmlformats.org/package/2006/content-types"
        private const val MINIMAL_STYLES_XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<styleSheet xmlns=\"$S_NS\">" +
            "<fonts count=\"1\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>" +
            "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>" +
            "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>" +
            "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
            "<cellXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/></cellXfs>" +
            "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>" +
            "</styleSheet>"
        private const val MIN_DISPLAY_ROWS = 12
        private const val MIN_DISPLAY_COLS = 6

        fun colIndexToLetter(col: Int): String {
            var n = col
            val sb = StringBuilder()
            while (n >= 0) {
                val rem = n % 26
                sb.append(('A'.code + rem).toChar())
                n = (n / 26) - 1
            }
            return sb.reverse().toString()
        }

        fun letterToColIndex(letters: String): Int {
            var result = 0
            for (ch in letters.uppercase()) {
                if (ch !in 'A'..'Z') return -1
                result = result * 26 + (ch - 'A' + 1)
            }
            return result - 1
        }

        /** Returns Pair(row1Based, col0Based) or null if invalid. */
        fun parseCellRef(ref: String): Pair<Int, Int>? {
            val clean = ref.trim().replace("$", "")
            val match = Regex("^([A-Za-z]+)(\\d+)$").matchEntire(clean) ?: return null
            val col = letterToColIndex(match.groupValues[1])
            val row = match.groupValues[2].toIntOrNull() ?: return null
            if (col < 0 || row < 1) return null
            return row to col
        }

        fun makeCellRef(row: Int, col: Int): String = "${colIndexToLetter(col)}$row"
    }

    fun parse(file: File): ExcelWorkbookData {
        ZipFile(file).use { zip ->
            if (findZipEntry(zip, WORKBOOK_ENTRY) == null) {
                throw IOException("Excel dosyası geçersiz: xl/workbook.xml bulunamadı.")
            }
            val sharedStrings = parseSharedStrings(zip)
            val cellFormats = parseCellFormats(zip)
            val relsMap = parseWorkbookRels(zip)
            val sheetMetaList = parseWorkbookSheets(zip, relsMap)

            val sheets = sheetMetaList.mapIndexed { idx, (name, entryPath) ->
                parseSheet(zip, idx, name, entryPath, sharedStrings, cellFormats)
            }
            if (sheets.isEmpty()) {
                throw IOException("Excel dosyasında çalışma sayfası bulunamadı.")
            }
            return ExcelWorkbookData(sheets)
        }
    }

    fun updateCell(
        file: File,
        sheetIndex: Int,
        row: Int,
        col: Int,
        newValue: String
    ): Result<ExcelWorkbookData> = runCatching {
        require(row >= 1 && col >= 0) { "Geçersiz hücre konumu." }
        val workbook = parse(file)
        val sheet = workbook.sheets.getOrNull(sheetIndex)
            ?: throw IllegalArgumentException("Çalışma sayfası bulunamadı ($sheetIndex).")

        val isFormula = newValue.startsWith("=") && newValue.length > 1
        val hasFormulasOnSheet = sheet.cells.values.any { it.formula != null }
        val updatedCellsMap = sheet.cells.toMutableMap()
        if (newValue.isEmpty()) {
            updatedCellsMap.remove(row to col)
        } else {
            updatedCellsMap[row to col] = ExcelCell(
                row = row,
                col = col,
                ref = makeCellRef(row, col),
                value = if (isFormula) "" else newValue,
                formula = if (isFormula) newValue.substring(1) else null,
                isNumeric = !isFormula && isPureNumber(newValue)
            )
        }
        val evaluatedSheetCells = XlsxFormulaEvaluator.evaluateSheet(updatedCellsMap)

        rewriteSheetXml(file, sheet.entryPath, stripCalcChain = isFormula || hasFormulasOnSheet) { doc, sheetData, root ->
            val prefix = sheetData.prefix ?: root.prefix
            val rowEl = findOrCreateRow(doc, sheetData, prefix, row)
            val cellRef = makeCellRef(row, col)
            val cellEl = findOrCreateCell(doc, rowEl, prefix, cellRef, col)

            // Remove old <f>, <v>, <is> children while keeping style attribute "s"
            val toRemove = directElementChildren(cellEl).filter {
                val ln = localNameOf(it)
                ln == "f" || ln == "v" || ln == "is"
            }
            toRemove.forEach { cellEl.removeChild(it) }

            when {
                newValue.isEmpty() -> {
                    cellEl.removeAttribute("t")
                }
                isFormula -> {
                    cellEl.removeAttribute("t")
                    val fEl = createElement(doc, prefix, "f")
                    fEl.textContent = newValue.substring(1)
                    cellEl.appendChild(fEl)
                }
                isPureNumber(newValue) -> {
                    cellEl.removeAttribute("t")
                    val vEl = createElement(doc, prefix, "v")
                    vEl.textContent = newValue
                    cellEl.appendChild(vEl)
                }
                else -> {
                    cellEl.setAttribute("t", "inlineStr")
                    val isEl = createElement(doc, prefix, "is")
                    val tEl = createElement(doc, prefix, "t")
                    tEl.setAttributeNS(XML_NS, "xml:space", "preserve")
                    tEl.textContent = newValue
                    isEl.appendChild(tEl)
                    cellEl.appendChild(isEl)
                }
            }
            syncEvaluatedFormulaCaches(doc, sheetData, prefix, evaluatedSheetCells)
            updateDimensionIfPresent(root, sheetData)
        }
        parse(file)
    }

    /**
     * Updates a cell's value (when [newValue] is not null) and/or its formatting in one step.
     * Formatting clones the cell's current style so number formats, fills and borders are kept.
     */
    fun editCell(
        file: File,
        sheetIndex: Int,
        row: Int,
        col: Int,
        newValue: String?,
        format: ExcelCellFormat?
    ): Result<ExcelWorkbookData> = runCatching {
        var result: ExcelWorkbookData? = null
        if (newValue != null) result = updateCell(file, sheetIndex, row, col, newValue).getOrThrow()
        if (format != null) result = formatCell(file, sheetIndex, row, col, format).getOrThrow()
        result ?: parse(file)
    }

    fun formatCell(
        file: File,
        sheetIndex: Int,
        row: Int,
        col: Int,
        format: ExcelCellFormat
    ): Result<ExcelWorkbookData> = runCatching {
        require(row >= 1 && col >= 0) { "Geçersiz hücre konumu." }
        val sheet = parse(file).sheets.getOrNull(sheetIndex)
            ?: throw IllegalArgumentException("Çalışma sayfası bulunamadı ($sheetIndex).")
        val cellRef = makeCellRef(row, col)

        val replacements = mutableMapOf<String, ByteArray>()
        ZipFile(file).use { zip ->
            val sheetEntry = findZipEntry(zip, sheet.entryPath)
                ?: throw IOException("Çalışma sayfası bulunamadı: ${sheet.entryPath}")
            val sheetDoc = zip.getInputStream(sheetEntry).use { createSecureDocumentBuilder().parse(it) }
            val root = sheetDoc.documentElement ?: throw IOException("Geçersiz worksheet XML.")
            var sheetData = directElementChildren(root).firstOrNull { localNameOf(it) == "sheetData" }
            if (sheetData == null) {
                sheetData = createElement(sheetDoc, root.prefix, "sheetData")
                root.appendChild(sheetData)
            }
            val prefix = sheetData.prefix ?: root.prefix
            val cellEl = findOrCreateCell(sheetDoc, findOrCreateRow(sheetDoc, sheetData, prefix, row), prefix, cellRef, col)
            val currentXf = cellEl.getAttribute("s").toIntOrNull() ?: 0

            val stylesEntry = findZipEntry(zip, STYLES_ENTRY)
            val stylesDoc = if (stylesEntry != null) {
                zip.getInputStream(stylesEntry).use { createSecureDocumentBuilder().parse(it) }
            } else {
                // Some generators (and older blank files) omit styles.xml; add one and register it.
                addStylesPartRegistration(zip, replacements)
                createSecureDocumentBuilder().parse(MINIMAL_STYLES_XML.byteInputStream(Charsets.UTF_8))
            }
            val newXf = resolveStyleIndex(stylesDoc, currentXf, format)
            if (newXf == 0) cellEl.removeAttribute("s") else cellEl.setAttribute("s", newXf.toString())

            replacements[sheetEntry.name] = serializeXml(sheetDoc)
            replacements[stylesEntry?.name ?: STYLES_ENTRY] = serializeXml(stylesDoc)
        }
        rewriteZipEntries(file, replacements)
        parse(file)
    }

    private fun parseCellFormats(zip: ZipFile): List<ExcelCellFormat> {
        val entry = findZipEntry(zip, STYLES_ENTRY) ?: return emptyList()
        return try {
            val doc = zip.getInputStream(entry).use { createSecureDocumentBuilder().parse(it) }
            val root = doc.documentElement ?: return emptyList()
            val fonts = childNamed(root, "fonts")?.let { f -> directElementChildren(f).filter { localNameOf(it) == "font" } }.orEmpty()
            val xfs = childNamed(root, "cellXfs")?.let { x -> directElementChildren(x).filter { localNameOf(it) == "xf" } }.orEmpty()
            xfs.map { xf ->
                val font = xf.getAttribute("fontId").toIntOrNull()?.let { fonts.getOrNull(it) }
                val align = childNamed(xf, "alignment")?.getAttribute("horizontal")?.lowercase()
                ExcelCellFormat(
                    isBold = font != null && isToggleOn(font, "b"),
                    isItalic = font != null && isToggleOn(font, "i"),
                    horizontalAlign = align?.takeIf { it == "left" || it == "center" || it == "right" }
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun isToggleOn(font: Element, tag: String): Boolean {
        val el = childNamed(font, tag) ?: return false
        val v = el.getAttribute("val")
        return v.isEmpty() || v == "1" || v.equals("true", ignoreCase = true)
    }

    private fun childNamed(parent: Element, name: String): Element? =
        directElementChildren(parent).firstOrNull { localNameOf(it) == name }

    /** Returns the cellXfs index matching [baseXf] with [format] applied, reusing identical entries. */
    private fun resolveStyleIndex(stylesDoc: Document, baseXf: Int, format: ExcelCellFormat): Int {
        val root = stylesDoc.documentElement
        val prefix = root.prefix
        val fontsEl = childNamed(root, "fonts") ?: createElement(stylesDoc, prefix, "fonts").also {
            root.insertBefore(it, root.firstChild)
        }
        val cellXfsEl = childNamed(root, "cellXfs") ?: createElement(stylesDoc, prefix, "cellXfs").also {
            root.appendChild(it)
        }
        val fonts = directElementChildren(fontsEl).filter { localNameOf(it) == "font" }
        val xfs = directElementChildren(cellXfsEl).filter { localNameOf(it) == "xf" }

        val xf = (xfs.getOrNull(baseXf)?.cloneNode(true) as? Element) ?: createElement(stylesDoc, prefix, "xf").apply {
            setAttributeNS(null, "numFmtId", "0"); setAttributeNS(null, "fontId", "0"); setAttributeNS(null, "fillId", "0")
            setAttributeNS(null, "borderId", "0"); setAttributeNS(null, "xfId", "0")
        }

        // Font: clone the current one and set b/i in schema order (b, i must come first).
        val baseFont = xf.getAttribute("fontId").toIntOrNull()?.let { fonts.getOrNull(it) }
        val font = (baseFont?.cloneNode(true) as? Element) ?: createElement(stylesDoc, prefix, "font")
        directElementChildren(font).filter { localNameOf(it) == "b" || localNameOf(it) == "i" }.forEach { font.removeChild(it) }
        if (format.isItalic) font.insertBefore(createElement(stylesDoc, prefix, "i"), font.firstChild)
        if (format.isBold) font.insertBefore(createElement(stylesDoc, prefix, "b"), font.firstChild)
        var fontIndex = fonts.indexOfFirst { it.isEqualNode(font) }
        if (fontIndex < 0) {
            fontsEl.appendChild(font)
            fontIndex = fonts.size
            fontsEl.setAttributeNS(null, "count", (fonts.size + 1).toString())
        }
        xf.setAttributeNS(null, "fontId", fontIndex.toString())
        if (fontIndex != 0) xf.setAttributeNS(null, "applyFont", "1") else xf.removeAttribute("applyFont")

        // Alignment must be the first child of <xf>; keep vertical/wrap settings.
        val alignment = childNamed(xf, "alignment") ?: createElement(stylesDoc, prefix, "alignment").also {
            xf.insertBefore(it, xf.firstChild)
        }
        if (format.horizontalAlign != null) {
            alignment.setAttributeNS(null, "horizontal", format.horizontalAlign)
        } else {
            alignment.removeAttribute("horizontal")
        }
        if (alignment.attributes.length == 0) {
            xf.removeChild(alignment)
            xf.removeAttribute("applyAlignment")
        } else {
            xf.setAttributeNS(null, "applyAlignment", "1")
        }

        val existing = xfs.indexOfFirst { it.isEqualNode(xf) }
        if (existing >= 0) return existing
        cellXfsEl.appendChild(xf)
        cellXfsEl.setAttributeNS(null, "count", (xfs.size + 1).toString())
        return xfs.size
    }

    private fun addStylesPartRegistration(zip: ZipFile, replacements: MutableMap<String, ByteArray>) {
        findZipEntry(zip, WORKBOOK_RELS_ENTRY)?.let { relsEntry ->
            val relsDoc = zip.getInputStream(relsEntry).use { createSecureDocumentBuilder().parse(it) }
            val relsRoot = relsDoc.documentElement
            val ids = directElementChildren(relsRoot).map { it.getAttribute("Id") }.toSet()
            var n = ids.size + 1
            while ("rId$n" in ids) n++
            val rel = relsDoc.createElementNS(PKG_REL_NS, "Relationship")
            rel.setAttribute("Id", "rId$n")
            rel.setAttribute("Type", STYLES_REL_TYPE)
            rel.setAttribute("Target", "styles.xml")
            relsRoot.appendChild(rel)
            replacements[relsEntry.name] = serializeXml(relsDoc)
        }
        findZipEntry(zip, CONTENT_TYPES_ENTRY)?.let { ctEntry ->
            val ctDoc = zip.getInputStream(ctEntry).use { createSecureDocumentBuilder().parse(it) }
            val override = ctDoc.createElementNS(CT_NS, "Override")
            override.setAttribute("PartName", "/$STYLES_ENTRY")
            override.setAttribute("ContentType", STYLES_CONTENT_TYPE)
            ctDoc.documentElement.appendChild(override)
            replacements[ctEntry.name] = serializeXml(ctDoc)
        }
    }

    /** Rewrites the package replacing (or adding) the given entries; all other entries are copied as-is. */
    private fun rewriteZipEntries(file: File, replacements: Map<String, ByteArray>) {
        val tempFile = File(file.parentFile ?: file.absoluteFile.parentFile, "xlsx_tmp_${System.nanoTime()}.xlsx")
        var copiedSuccessfully = false
        try {
            ZipFile(file).use { zip ->
                ZipOutputStream(FileOutputStream(tempFile)).use { zos ->
                    val written = mutableSetOf<String>()
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        val replacement = replacements.entries.firstOrNull { it.key.equals(entry.name, ignoreCase = true) }
                        if (replacement != null) {
                            writeZipEntry(zos, entry.name, replacement.value)
                            written.add(replacement.key)
                        } else {
                            zos.putNextEntry(ZipEntry(entry.name))
                            zip.getInputStream(entry).use { it.copyTo(zos) }
                            zos.closeEntry()
                        }
                    }
                    replacements.filterKeys { it !in written }.forEach { (name, data) -> writeZipEntry(zos, name, data) }
                }
            }
            copiedSuccessfully = true
            replaceFile(tempFile, file)
        } finally {
            if (!copiedSuccessfully && tempFile.exists()) tempFile.delete()
        }
    }

    fun addRow(file: File, sheetIndex: Int, afterRow: Int): Result<ExcelWorkbookData> = runCatching {
        require(afterRow >= 0) { "Geçersiz satır indeksi." }
        val workbook = parse(file)
        val sheet = workbook.sheets.getOrNull(sheetIndex)
            ?: throw IllegalArgumentException("Çalışma sayfası bulunamadı.")

        rewriteSheetXml(file, sheet.entryPath, stripCalcChain = true) { doc, sheetData, root ->
            val prefix = sheetData.prefix ?: root.prefix
            val rows = directElementChildren(sheetData).filter { localNameOf(it) == "row" }
            for (rowEl in rows.reversed()) {
                val r = rowEl.getAttribute("r").toIntOrNull() ?: continue
                if (r > afterRow) {
                    val newR = r + 1
                    rowEl.setAttribute("r", newR.toString())
                    shiftRowCellsRow(rowEl, newR)
                }
            }
            findOrCreateRow(doc, sheetData, prefix, afterRow + 1)
            updateDimensionIfPresent(root, sheetData)
        }
        parse(file)
    }

    fun deleteRow(file: File, sheetIndex: Int, row: Int): Result<ExcelWorkbookData> = runCatching {
        require(row >= 1) { "Geçersiz satır indeksi." }
        val workbook = parse(file)
        val sheet = workbook.sheets.getOrNull(sheetIndex)
            ?: throw IllegalArgumentException("Çalışma sayfası bulunamadı.")

        rewriteSheetXml(file, sheet.entryPath, stripCalcChain = true) { _, sheetData, root ->
            val rows = directElementChildren(sheetData).filter { localNameOf(it) == "row" }
            for (rowEl in rows) {
                val r = rowEl.getAttribute("r").toIntOrNull() ?: continue
                when {
                    r == row -> sheetData.removeChild(rowEl)
                    r > row -> {
                        val newR = r - 1
                        rowEl.setAttribute("r", newR.toString())
                        shiftRowCellsRow(rowEl, newR)
                    }
                }
            }
            updateDimensionIfPresent(root, sheetData)
        }
        parse(file)
    }

    fun addColumn(file: File, sheetIndex: Int, afterCol: Int): Result<ExcelWorkbookData> = runCatching {
        require(afterCol >= -1) { "Geçersiz sütun indeksi." }
        val workbook = parse(file)
        val sheet = workbook.sheets.getOrNull(sheetIndex)
            ?: throw IllegalArgumentException("Çalışma sayfası bulunamadı.")

        rewriteSheetXml(file, sheet.entryPath, stripCalcChain = true) { _, sheetData, root ->
            val rows = directElementChildren(sheetData).filter { localNameOf(it) == "row" }
            for (rowEl in rows) {
                val cells = directElementChildren(rowEl).filter { localNameOf(it) == "c" }
                for (cellEl in cells) {
                    val parsed = parseCellRef(cellEl.getAttribute("r")) ?: continue
                    val (r, c) = parsed
                    if (c > afterCol) {
                        cellEl.setAttribute("r", makeCellRef(r, c + 1))
                    }
                }
            }
            updateDimensionIfPresent(root, sheetData)
        }
        parse(file)
    }

    fun deleteColumn(file: File, sheetIndex: Int, col: Int): Result<ExcelWorkbookData> = runCatching {
        require(col >= 0) { "Geçersiz sütun indeksi." }
        val workbook = parse(file)
        val sheet = workbook.sheets.getOrNull(sheetIndex)
            ?: throw IllegalArgumentException("Çalışma sayfası bulunamadı.")

        rewriteSheetXml(file, sheet.entryPath, stripCalcChain = true) { _, sheetData, root ->
            val rows = directElementChildren(sheetData).filter { localNameOf(it) == "row" }
            for (rowEl in rows) {
                val cells = directElementChildren(rowEl).filter { localNameOf(it) == "c" }
                for (cellEl in cells) {
                    val parsed = parseCellRef(cellEl.getAttribute("r")) ?: continue
                    val (r, c) = parsed
                    when {
                        c == col -> rowEl.removeChild(cellEl)
                        c > col -> cellEl.setAttribute("r", makeCellRef(r, c - 1))
                    }
                }
            }
            updateDimensionIfPresent(root, sheetData)
        }
        parse(file)
    }

    fun addSheet(file: File, name: String? = null): Result<ExcelWorkbookData> = runCatching {
        val workbook = parse(file)
        val existingNames = workbook.sheets.map { it.name }.toSet()
        var sheetName = name?.trim()?.takeIf { it.isNotEmpty() }
        if (sheetName == null) {
            var num = workbook.sheets.size + 1
            while ("Sayfa $num" in existingNames) num++
            sheetName = "Sayfa $num"
        }

        val tempFile = File(file.parentFile ?: file.absoluteFile.parentFile, "xlsx_add_sheet_${System.nanoTime()}.xlsx")
        var copiedSuccessfully = false
        try {
            ZipFile(file).use { zip ->
                val wbEntry = findZipEntry(zip, WORKBOOK_ENTRY)
                    ?: throw IOException("xl/workbook.xml bulunamadı.")
                val relsEntry = findZipEntry(zip, WORKBOOK_RELS_ENTRY)
                val ctEntry = findZipEntry(zip, CONTENT_TYPES_ENTRY)

                val existingNamesInZip = mutableSetOf<String>()
                val zipEnum = zip.entries()
                while (zipEnum.hasMoreElements()) {
                    existingNamesInZip.add(zipEnum.nextElement().name.lowercase())
                }

                var sheetFileNum = workbook.sheets.size + 1
                var newSheetPath = "xl/worksheets/sheet$sheetFileNum.xml"
                while (newSheetPath.lowercase() in existingNamesInZip) {
                    sheetFileNum++
                    newSheetPath = "xl/worksheets/sheet$sheetFileNum.xml"
                }
                val relTarget = newSheetPath.removePrefix("xl/")

                val relsDoc = if (relsEntry != null) {
                    zip.getInputStream(relsEntry).use { createSecureDocumentBuilder().parse(it) }
                } else {
                    val emptyRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"/>"""
                    createSecureDocumentBuilder().parse(emptyRels.byteInputStream())
                }
                val relsRoot = relsDoc.documentElement ?: throw IOException("Geçersiz rels XML.")
                val existingRelIds = directElementChildren(relsRoot)
                    .mapNotNull { it.getAttribute("Id") }
                    .toSet()
                var rIdNum = existingRelIds.size + 1
                while ("rId$rIdNum" in existingRelIds) rIdNum++
                val newRId = "rId$rIdNum"

                val relNs = relsRoot.namespaceURI ?: "http://schemas.openxmlformats.org/package/2006/relationships"
                val relEl = relsDoc.createElementNS(relNs, "Relationship")
                relEl.setAttribute("Id", newRId)
                relEl.setAttribute("Type", "$R_NS/worksheet")
                relEl.setAttribute("Target", relTarget)
                relsRoot.appendChild(relEl)
                val updatedRelsBytes = serializeXml(relsDoc)

                val wbDoc = zip.getInputStream(wbEntry).use { createSecureDocumentBuilder().parse(it) }
                val wbRoot = wbDoc.documentElement ?: throw IOException("Geçersiz workbook XML.")
                val sheetsEl = directElementChildren(wbRoot).firstOrNull { localNameOf(it) == "sheets" }
                    ?: createElement(wbDoc, wbRoot.prefix, "sheets").also { wbRoot.appendChild(it) }
                val maxSheetId = directElementChildren(sheetsEl)
                    .mapNotNull { it.getAttribute("sheetId").toIntOrNull() }
                    .maxOrNull() ?: 0
                val newSheetEl = createElement(wbDoc, wbRoot.prefix, "sheet")
                newSheetEl.setAttribute("name", sheetName)
                newSheetEl.setAttribute("sheetId", (maxSheetId + 1).toString())
                newSheetEl.setAttributeNS(R_NS, "r:id", newRId)
                sheetsEl.appendChild(newSheetEl)
                val updatedWbBytes = serializeXml(wbDoc)

                val updatedCtBytes = ctEntry?.let { entry ->
                    val ctDoc = zip.getInputStream(entry).use { createSecureDocumentBuilder().parse(it) }
                    val ctRoot = ctDoc.documentElement
                    if (ctRoot != null) {
                        val ctNs = ctRoot.namespaceURI ?: "http://schemas.openxmlformats.org/package/2006/content-types"
                        val partName = "/$newSheetPath"
                        val alreadyPresent = directElementChildren(ctRoot).any {
                            localNameOf(it) == "Override" && it.getAttribute("PartName") == partName
                        }
                        if (!alreadyPresent) {
                            val ov = ctDoc.createElementNS(ctNs, "Override")
                            ov.setAttribute("PartName", partName)
                            ov.setAttribute("ContentType", "application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml")
                            ctRoot.appendChild(ov)
                        }
                        serializeXml(ctDoc)
                    } else null
                }

                val blankSheetXml = """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                        <dimension ref="A1:A1"/>
                        <sheetData/>
                    </worksheet>
                """.trimIndent().toByteArray(Charsets.UTF_8)

                ZipOutputStream(FileOutputStream(tempFile)).use { zos ->
                    var wroteRels = false
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        when {
                            entry.name.equals(wbEntry.name, ignoreCase = true) ->
                                writeZipEntry(zos, wbEntry.name, updatedWbBytes)
                            relsEntry != null && entry.name.equals(relsEntry.name, ignoreCase = true) -> {
                                writeZipEntry(zos, relsEntry.name, updatedRelsBytes)
                                wroteRels = true
                            }
                            ctEntry != null && updatedCtBytes != null && entry.name.equals(ctEntry.name, ignoreCase = true) ->
                                writeZipEntry(zos, ctEntry.name, updatedCtBytes)
                            else -> {
                                zos.putNextEntry(ZipEntry(entry.name))
                                zip.getInputStream(entry).use { it.copyTo(zos) }
                                zos.closeEntry()
                            }
                        }
                    }
                    if (!wroteRels) {
                        writeZipEntry(zos, WORKBOOK_RELS_ENTRY, updatedRelsBytes)
                    }
                    writeZipEntry(zos, newSheetPath, blankSheetXml)
                }
            }
            copiedSuccessfully = true
            replaceFile(tempFile, file)
        } finally {
            if (!copiedSuccessfully && tempFile.exists()) {
                tempFile.delete()
            }
        }
        parse(file)
    }

    fun sortByColumn(
        file: File,
        sheetIndex: Int,
        col: Int,
        ascending: Boolean = true
    ): Result<ExcelWorkbookData> = runCatching {
        require(col >= 0) { "Geçersiz sütun indeksi." }
        val workbook = parse(file)
        val sheet = workbook.sheets.getOrNull(sheetIndex)
            ?: throw IllegalArgumentException("Çalışma sayfası bulunamadı.")

        rewriteSheetXml(file, sheet.entryPath, stripCalcChain = true) { _, sheetData, root ->
            val allRows = directElementChildren(sheetData).filter { localNameOf(it) == "row" }
            val dataRows = allRows.filter { (it.getAttribute("r").toIntOrNull() ?: 0) >= 2 }
            if (dataRows.size < 2) return@rewriteSheetXml

            val targetRowNums = dataRows.mapNotNull { it.getAttribute("r").toIntOrNull() }.sorted()
            if (targetRowNums.size != dataRows.size) return@rewriteSheetXml

            val sortedRows = dataRows.sortedWith { rowA, rowB ->
                val rA = rowA.getAttribute("r").toIntOrNull() ?: 0
                val rB = rowB.getAttribute("r").toIntOrNull() ?: 0
                val valA = sheet.cells[rA to col]?.value?.trim().orEmpty()
                val valB = sheet.cells[rB to col]?.value?.trim().orEmpty()

                val cmp = when {
                    valA.isEmpty() && valB.isEmpty() -> 0
                    valA.isEmpty() -> 1
                    valB.isEmpty() -> -1
                    else -> {
                        val numA = valA.toDoubleOrNull()
                        val numB = valB.toDoubleOrNull()
                        val rawCmp = if (numA != null && numB != null) {
                            numA.compareTo(numB)
                        } else {
                            valA.compareTo(valB, ignoreCase = true)
                        }
                        if (ascending) rawCmp else -rawCmp
                    }
                }
                cmp
            }

            dataRows.forEach { sheetData.removeChild(it) }
            sortedRows.forEachIndexed { idx, rowEl ->
                val newR = targetRowNums[idx]
                rowEl.setAttribute("r", newR.toString())
                shiftRowCellsRow(rowEl, newR)
                sheetData.appendChild(rowEl)
            }
            updateDimensionIfPresent(root, sheetData)
        }
        parse(file)
    }

    fun createBlankXlsx(targetFile: File, sheetName: String = "Sayfa 1") {
        val safeName = sheetName.trim().ifEmpty { "Sayfa 1" }
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
        val contentTypes = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                <Default Extension="xml" ContentType="application/xml"/>
                <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
            </Types>
        """.trimIndent()

        val rootRels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
            </Relationships>
        """.trimIndent()

        val workbookXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                      xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                <sheets>
                    <sheet name="$safeName" sheetId="1" r:id="rId1"/>
                </sheets>
            </workbook>
        """.trimIndent()

        val workbookRels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
            </Relationships>
        """.trimIndent()

        val sheet1Xml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                <dimension ref="A1:A1"/>
                <sheetData/>
            </worksheet>
        """.trimIndent()

        ZipOutputStream(FileOutputStream(targetFile)).use { zos ->
            writeZipEntry(zos, "[Content_Types].xml", contentTypes.toByteArray(Charsets.UTF_8))
            writeZipEntry(zos, "_rels/.rels", rootRels.toByteArray(Charsets.UTF_8))
            writeZipEntry(zos, WORKBOOK_ENTRY, workbookXml.toByteArray(Charsets.UTF_8))
            writeZipEntry(zos, WORKBOOK_RELS_ENTRY, workbookRels.toByteArray(Charsets.UTF_8))
            writeZipEntry(zos, "xl/worksheets/sheet1.xml", sheet1Xml.toByteArray(Charsets.UTF_8))
        }
    }

    fun createSampleXlsx(targetFile: File) {
        val contentTypes = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                <Default Extension="xml" ContentType="application/xml"/>
                <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                <Override PartName="/xl/worksheets/sheet2.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
            </Types>
        """.trimIndent()

        val rootRels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
            </Relationships>
        """.trimIndent()

        val workbookXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                      xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                <sheets>
                    <sheet name="Bütçe" sheetId="1" r:id="rId1"/>
                    <sheet name="Notlar" sheetId="2" r:id="rId2"/>
                </sheets>
            </workbook>
        """.trimIndent()

        val workbookRels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/>
            </Relationships>
        """.trimIndent()

        val sheet1Xml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                <dimension ref="A1:C5"/>
                <sheetData>
                    <row r="1">
                        <c r="A1" t="inlineStr"><is><t>Kalem</t></is></c>
                        <c r="B1" t="inlineStr"><is><t>Tutar (TL)</t></is></c>
                        <c r="C1" t="inlineStr"><is><t>Kategori</t></is></c>
                    </row>
                    <row r="2">
                        <c r="A2" t="inlineStr"><is><t>Market</t></is></c>
                        <c r="B2"><v>1250</v></c>
                        <c r="C2" t="inlineStr"><is><t>Gıda</t></is></c>
                    </row>
                    <row r="3">
                        <c r="A3" t="inlineStr"><is><t>Ulaşım</t></is></c>
                        <c r="B3"><v>480</v></c>
                        <c r="C3" t="inlineStr"><is><t>Sabit</t></is></c>
                    </row>
                    <row r="4">
                        <c r="A4" t="inlineStr"><is><t>Faturalar</t></is></c>
                        <c r="B4"><v>920</v></c>
                        <c r="C4" t="inlineStr"><is><t>Zorunlu</t></is></c>
                    </row>
                    <row r="5">
                        <c r="A5" t="inlineStr"><is><t>Toplam</t></is></c>
                        <c r="B5"><f>SUM(B2:B4)</f><v>2650</v></c>
                        <c r="C5" t="inlineStr"><is><t>Aylık</t></is></c>
                    </row>
                </sheetData>
            </worksheet>
        """.trimIndent()

        val sheet2Xml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                <dimension ref="A1:B2"/>
                <sheetData>
                    <row r="1">
                        <c r="A1" t="inlineStr"><is><t>Bilgi</t></is></c>
                        <c r="B1" t="inlineStr"><is><t>Değer</t></is></c>
                    </row>
                    <row r="2">
                        <c r="A2" t="inlineStr"><is><t>Çevrimdışı Düzenleme</t></is></c>
                        <c r="B2" t="inlineStr"><is><t>Herhangi bir hücreye dokunun</t></is></c>
                    </row>
                </sheetData>
            </worksheet>
        """.trimIndent()

        ZipOutputStream(FileOutputStream(targetFile)).use { zos ->
            writeZipEntry(zos, "[Content_Types].xml", contentTypes.toByteArray(Charsets.UTF_8))
            writeZipEntry(zos, "_rels/.rels", rootRels.toByteArray(Charsets.UTF_8))
            writeZipEntry(zos, WORKBOOK_ENTRY, workbookXml.toByteArray(Charsets.UTF_8))
            writeZipEntry(zos, WORKBOOK_RELS_ENTRY, workbookRels.toByteArray(Charsets.UTF_8))
            writeZipEntry(zos, "xl/worksheets/sheet1.xml", sheet1Xml.toByteArray(Charsets.UTF_8))
            writeZipEntry(zos, "xl/worksheets/sheet2.xml", sheet2Xml.toByteArray(Charsets.UTF_8))
        }
    }

    private fun parseSharedStrings(zip: ZipFile): List<String> {
        val entry = findZipEntry(zip, SHARED_STRINGS_ENTRY) ?: return emptyList()
        val doc = zip.getInputStream(entry).use { createSecureDocumentBuilder().parse(it) }
        val root = doc.documentElement ?: return emptyList()
        return directElementChildren(root)
            .filter { localNameOf(it) == "si" }
            .map { si ->
                val sb = StringBuilder()
                collectAllTextElements(si, sb)
                sb.toString()
            }
    }

    private fun collectAllTextElements(node: Node, sb: StringBuilder) {
        val children = node.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child.nodeType != Node.ELEMENT_NODE) continue
            when (localNameOf(child)) {
                "rPh" -> continue // Ignore phonetic guide text
                "t" -> sb.append(child.textContent ?: "")
                else -> collectAllTextElements(child, sb)
            }
        }
    }

    private fun parseWorkbookRels(zip: ZipFile): Map<String, String> {
        val entry = findZipEntry(zip, WORKBOOK_RELS_ENTRY) ?: return emptyMap()
        val doc = zip.getInputStream(entry).use { createSecureDocumentBuilder().parse(it) }
        val root = doc.documentElement ?: return emptyMap()
        val map = mutableMapOf<String, String>()
        for (rel in directElementChildren(root)) {
            if (localNameOf(rel) != "Relationship") continue
            val id = rel.getAttribute("Id")
            val target = rel.getAttribute("Target")
            if (id.isNotBlank() && target.isNotBlank()) {
                map[id] = normalizeXlPath(target)
            }
        }
        return map
    }

    internal fun normalizeXlPath(target: String): String {
        val raw = target.trim().replace('\\', '/').trimStart('/')
        val combined = if (raw.startsWith("xl/", ignoreCase = true)) raw else "xl/$raw"
        val resolved = ArrayDeque<String>()
        for (part in combined.split('/')) {
            when {
                part.isEmpty() || part == "." -> continue
                part == ".." -> if (resolved.isNotEmpty()) resolved.removeLast()
                else -> resolved.addLast(part)
            }
        }
        return resolved.joinToString("/")
    }

    private fun parseWorkbookSheets(zip: ZipFile, relsMap: Map<String, String>): List<Pair<String, String>> {
        val entry = findZipEntry(zip, WORKBOOK_ENTRY)
            ?: throw IOException("xl/workbook.xml bulunamadı.")
        val doc = zip.getInputStream(entry).use { createSecureDocumentBuilder().parse(it) }
        val root = doc.documentElement ?: return emptyList()
        val sheetsEl = directElementChildren(root).firstOrNull { localNameOf(it) == "sheets" } ?: return emptyList()
        val sheetEls = directElementChildren(sheetsEl).filter { localNameOf(it) == "sheet" }
        return sheetEls.mapIndexed { idx, sheetEl ->
            val name = sheetEl.getAttribute("name").ifBlank { "Sayfa ${idx + 1}" }
            val rId = attrByLocalName(sheetEl, "id")
            val path = rId?.let { relsMap[it] } ?: "xl/worksheets/sheet${idx + 1}.xml"
            name to path
        }
    }

    private fun parseSheet(
        zip: ZipFile,
        sheetIndex: Int,
        name: String,
        entryPath: String,
        sharedStrings: List<String>,
        cellFormats: List<ExcelCellFormat> = emptyList()
    ): ExcelSheet {
        val entry = findZipEntry(zip, entryPath)
            ?: throw IOException("Çalışma sayfası XML dosyası bulunamadı: $entryPath")
        val doc = zip.getInputStream(entry).use { createSecureDocumentBuilder().parse(it) }
        val root = doc.documentElement ?: throw IOException("Geçersiz sayfa XML: $entryPath")
        val sheetData = directElementChildren(root).firstOrNull { localNameOf(it) == "sheetData" }

        val cells = mutableMapOf<Pair<Int, Int>, ExcelCell>()
        var actualMaxRow = 0
        var actualMaxCol = -1

        if (sheetData != null) {
            var fallbackRow = 0
            for (rowEl in directElementChildren(sheetData)) {
                if (localNameOf(rowEl) != "row") continue
                val rowNum = rowEl.getAttribute("r").toIntOrNull() ?: (fallbackRow + 1)
                fallbackRow = rowNum
                var fallbackCol = 0

                for (cellEl in directElementChildren(rowEl)) {
                    if (localNameOf(cellEl) != "c") continue
                    val refAttr = cellEl.getAttribute("r")
                    val parsed = if (refAttr.isNotBlank()) parseCellRef(refAttr) else null
                    val r = parsed?.first ?: rowNum
                    val c = parsed?.second ?: fallbackCol
                    fallbackCol = c + 1
                    val resolvedRef = if (refAttr.isNotBlank()) refAttr else makeCellRef(r, c)

                    val type = cellEl.getAttribute("t")
                    val fEl = directElementChildren(cellEl).firstOrNull { localNameOf(it) == "f" }
                    val vEl = directElementChildren(cellEl).firstOrNull { localNameOf(it) == "v" }
                    val isEl = directElementChildren(cellEl).firstOrNull { localNameOf(it) == "is" }

                    val formula = fEl?.textContent?.takeIf { it.isNotEmpty() }
                    val rawV = vEl?.textContent ?: ""

                    var isNumeric = false
                    val value = when (type) {
                        "s" -> {
                            val ssIdx = rawV.toIntOrNull()
                            if (ssIdx != null && ssIdx in sharedStrings.indices) sharedStrings[ssIdx] else rawV
                        }
                        "inlineStr" -> {
                            if (isEl != null) {
                                val sb = StringBuilder()
                                collectAllTextElements(isEl, sb)
                                sb.toString()
                            } else {
                                rawV
                            }
                        }
                        "b" -> if (rawV == "1") "TRUE" else if (rawV == "0") "FALSE" else rawV
                        "str", "e" -> rawV
                        else -> {
                            if (rawV.isNotEmpty()) {
                                isNumeric = rawV.toDoubleOrNull() != null
                                rawV
                            } else if (formula != null) {
                                "=$formula"
                            } else {
                                ""
                            }
                        }
                    }

                    if (value.isNotEmpty() || formula != null) {
                        val format = cellEl.getAttribute("s").toIntOrNull()?.let { cellFormats.getOrNull(it) }
                        cells[r to c] = ExcelCell(
                            row = r,
                            col = c,
                            ref = resolvedRef,
                            value = value,
                            formula = formula,
                            isNumeric = isNumeric,
                            isBold = format?.isBold ?: false,
                            isItalic = format?.isItalic ?: false,
                            horizontalAlign = format?.horizontalAlign
                        )
                        actualMaxRow = max(actualMaxRow, r)
                        actualMaxCol = max(actualMaxCol, c)
                    }
                }
            }
        }

        val evaluatedCells = XlsxFormulaEvaluator.evaluateSheet(cells)
        return ExcelSheet(
            index = sheetIndex,
            name = name,
            entryPath = entryPath,
            maxRow = max(actualMaxRow, MIN_DISPLAY_ROWS),
            maxCol = max(actualMaxCol + 1, MIN_DISPLAY_COLS),
            cells = evaluatedCells
        )
    }

    private fun rewriteSheetXml(
        file: File,
        sheetEntryPath: String,
        stripCalcChain: Boolean,
        mutator: (Document, Element, Element) -> Unit
    ) {
        val tempFile = File(file.parentFile ?: file.absoluteFile.parentFile, "xlsx_tmp_${System.nanoTime()}.xlsx")
        var copiedSuccessfully = false
        try {
            ZipFile(file).use { zip ->
                val sheetEntry = findZipEntry(zip, sheetEntryPath)
                    ?: throw IOException("Çalışma sayfası bulunamadı: $sheetEntryPath")
                val doc = zip.getInputStream(sheetEntry).use { createSecureDocumentBuilder().parse(it) }
                val root = doc.documentElement
                    ?: throw IOException("Geçersiz worksheet XML.")
                var sheetData = directElementChildren(root).firstOrNull { localNameOf(it) == "sheetData" }
                if (sheetData == null) {
                    sheetData = createElement(doc, root.prefix, "sheetData")
                    root.appendChild(sheetData)
                }

                mutator(doc, sheetData, root)
                val updatedBytes = serializeXml(doc)

                ZipOutputStream(FileOutputStream(tempFile)).use { zos ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (stripCalcChain && entry.name.equals(CALC_CHAIN_ENTRY, ignoreCase = true)) {
                            continue
                        }
                        if (entry.name.equals(sheetEntry.name, ignoreCase = true)) {
                            writeZipEntry(zos, sheetEntry.name, updatedBytes)
                        } else {
                            zos.putNextEntry(ZipEntry(entry.name))
                            zip.getInputStream(entry).use { it.copyTo(zos) }
                            zos.closeEntry()
                        }
                    }
                }
            }
            copiedSuccessfully = true
            replaceFile(tempFile, file)
        } finally {
            if (!copiedSuccessfully && tempFile.exists()) {
                tempFile.delete()
            }
        }
    }

    private fun findOrCreateRow(doc: Document, sheetData: Element, prefix: String?, targetRow: Int): Element {
        val rows = directElementChildren(sheetData).filter { localNameOf(it) == "row" }
        var insertBefore: Element? = null
        for (rowEl in rows) {
            val r = rowEl.getAttribute("r").toIntOrNull() ?: continue
            if (r == targetRow) return rowEl
            if (r > targetRow && insertBefore == null) {
                insertBefore = rowEl
            }
        }
        val newRow = createElement(doc, prefix, "row")
        newRow.setAttribute("r", targetRow.toString())
        if (insertBefore != null) {
            sheetData.insertBefore(newRow, insertBefore)
        } else {
            sheetData.appendChild(newRow)
        }
        return newRow
    }

    private fun findOrCreateCell(
        doc: Document,
        rowEl: Element,
        prefix: String?,
        cellRef: String,
        targetCol: Int
    ): Element {
        val cells = directElementChildren(rowEl).filter { localNameOf(it) == "c" }
        var insertBefore: Element? = null
        for (cellEl in cells) {
            val parsed = parseCellRef(cellEl.getAttribute("r")) ?: continue
            val col = parsed.second
            if (col == targetCol) return cellEl
            if (col > targetCol && insertBefore == null) {
                insertBefore = cellEl
            }
        }
        val newCell = createElement(doc, prefix, "c")
        newCell.setAttribute("r", cellRef)
        if (insertBefore != null) {
            rowEl.insertBefore(newCell, insertBefore)
        } else {
            rowEl.appendChild(newCell)
        }
        return newCell
    }

    private fun syncEvaluatedFormulaCaches(
        doc: Document,
        sheetData: Element,
        prefix: String?,
        evaluatedCells: Map<Pair<Int, Int>, ExcelCell>
    ) {
        for (rowEl in directElementChildren(sheetData)) {
            if (localNameOf(rowEl) != "row") continue
            val fallbackR = rowEl.getAttribute("r").toIntOrNull() ?: continue
            for (cellEl in directElementChildren(rowEl)) {
                if (localNameOf(cellEl) != "c") continue
                val coord = parseCellRef(cellEl.getAttribute("r")) ?: continue
                val fEl = directElementChildren(cellEl).firstOrNull { localNameOf(it) == "f" } ?: continue
                if (fEl.textContent.isNullOrEmpty()) continue
                val evalCell = evaluatedCells[coord] ?: evaluatedCells[fallbackR to coord.second] ?: continue
                if (evalCell.value.startsWith("#")) continue

                directElementChildren(cellEl).filter { localNameOf(it) == "v" }.forEach { cellEl.removeChild(it) }
                if (evalCell.isNumeric) {
                    cellEl.removeAttribute("t")
                } else {
                    cellEl.setAttribute("t", "str")
                }
                val vEl = createElement(doc, prefix, "v")
                vEl.textContent = evalCell.value
                cellEl.appendChild(vEl)
            }
        }
    }

    private fun shiftRowCellsRow(rowEl: Element, newRowNum: Int) {
        val cells = directElementChildren(rowEl).filter { localNameOf(it) == "c" }
        for (cellEl in cells) {
            val parsed = parseCellRef(cellEl.getAttribute("r")) ?: continue
            cellEl.setAttribute("r", makeCellRef(newRowNum, parsed.second))
        }
    }

    private fun updateDimensionIfPresent(root: Element, sheetData: Element) {
        val dimEl = directElementChildren(root).firstOrNull { localNameOf(it) == "dimension" } ?: return
        var maxRow = 1
        var maxCol = 0
        for (rowEl in directElementChildren(sheetData)) {
            if (localNameOf(rowEl) != "row") continue
            val r = rowEl.getAttribute("r").toIntOrNull()
            if (r != null) maxRow = max(maxRow, r)
            for (cellEl in directElementChildren(rowEl)) {
                if (localNameOf(cellEl) != "c") continue
                val parsed = parseCellRef(cellEl.getAttribute("r")) ?: continue
                maxRow = max(maxRow, parsed.first)
                maxCol = max(maxCol, parsed.second)
            }
        }
        dimEl.setAttribute("ref", "A1:${makeCellRef(maxRow, maxCol)}")
    }

    private fun isPureNumber(text: String): Boolean {
        val num = text.toDoubleOrNull() ?: return false
        if (num.isNaN() || num.isInfinite()) return false
        val stripped = text.removePrefix("-").removePrefix("+")
        // Preserve leading-zero identifiers like "0123" as strings
        if (stripped.length > 1 && stripped.startsWith("0") && !stripped.startsWith("0.")) {
            return false
        }
        return true
    }

    private fun directElementChildren(parent: Element): List<Element> {
        val result = mutableListOf<Element>()
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType == Node.ELEMENT_NODE) {
                result.add(node as Element)
            }
        }
        return result
    }

    private fun localNameOf(node: Node): String {
        return node.localName ?: node.nodeName.substringAfter(':')
    }

    private fun attrByLocalName(el: Element, localName: String): String? {
        val attrs = el.attributes
        for (i in 0 until attrs.length) {
            val attr = attrs.item(i)
            if (localNameOf(attr) == localName) {
                return attr.nodeValue
            }
        }
        return null
    }

    private fun createElement(doc: Document, prefix: String?, localName: String): Element {
        val qName = if (!prefix.isNullOrBlank()) "$prefix:$localName" else localName
        return doc.createElementNS(S_NS, qName)
    }

    private fun serializeXml(doc: Document): ByteArray {
        val out = ByteArrayOutputStream()
        val transformer = TransformerFactory.newInstance().newTransformer().apply {
            setOutputProperty(OutputKeys.ENCODING, "UTF-8")
            setOutputProperty(OutputKeys.METHOD, "xml")
            setOutputProperty(OutputKeys.INDENT, "no")
        }
        transformer.transform(DOMSource(doc), StreamResult(out))
        return out.toByteArray()
    }

    private fun writeZipEntry(zos: ZipOutputStream, name: String, data: ByteArray) {
        zos.putNextEntry(ZipEntry(name))
        zos.write(data)
        zos.closeEntry()
    }

    private fun replaceFile(source: File, target: File) {
        if (target.exists() && !target.delete()) {
            source.copyTo(target, overwrite = true)
            source.delete()
            return
        }
        if (!source.renameTo(target)) {
            source.copyTo(target, overwrite = true)
            source.delete()
        }
    }

    private fun findZipEntry(zip: ZipFile, targetPath: String): ZipEntry? {
        zip.getEntry(targetPath)?.let { return it }
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (entry.name.equals(targetPath, ignoreCase = true)) {
                return entry
            }
        }
        return null
    }

    private fun createSecureDocumentBuilder(): DocumentBuilder {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            try {
                isExpandEntityReferences = false
            } catch (_: Throwable) {
            }
            try {
                isXIncludeAware = false
            } catch (_: Throwable) {
            }
            try {
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            } catch (_: Throwable) {
            }
            try {
                setFeature("http://xml.org/sax/features/external-general-entities", false)
            } catch (_: Throwable) {
            }
            try {
                setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            } catch (_: Throwable) {
            }
        }
        return factory.newDocumentBuilder()
    }
}
