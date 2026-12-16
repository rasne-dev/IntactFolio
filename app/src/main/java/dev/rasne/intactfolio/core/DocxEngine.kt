package dev.rasne.intactfolio.core

import dev.rasne.intactfolio.model.WordDocumentData
import dev.rasne.intactfolio.model.WordElement
import dev.rasne.intactfolio.model.WordImage
import dev.rasne.intactfolio.model.WordPage
import dev.rasne.intactfolio.model.WordPageSetup
import dev.rasne.intactfolio.model.WordTableCell
import dev.rasne.intactfolio.model.WordTableRow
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
import kotlin.math.ceil
import kotlin.math.max

class DocxEngine {

    private companion object {
        const val W_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
        const val XML_NS = "http://www.w3.org/XML/1998/namespace"
        const val DOCUMENT_ENTRY = "word/document.xml"
        const val DOCUMENT_RELS_ENTRY = "word/_rels/document.xml.rels"
        const val TWIPS_PER_POINT = 20f
        const val EMUS_PER_POINT = 12700f
        const val MAX_IMAGE_BYTES = 20L * 1024L * 1024L
    }

    fun parse(file: File): WordDocumentData {
        ZipFile(file).use { zip ->
            val entry = findZipEntry(zip, DOCUMENT_ENTRY)
                ?: throw IOException("DOCX belgesi geçersiz: word/document.xml bulunamadı.")
            val doc = zip.getInputStream(entry).use { input ->
                createSecureDocumentBuilder().parse(input)
            }
            val body = findBodyElement(doc)
                ?: throw IOException("DOCX belgesi geçersiz: <w:body> bulunamadı.")
            val relsMap = parseDocumentRels(zip)
            val imageBytesCache = mutableMapOf<String, ByteArray?>()
            return parseBody(body, relsMap, zip, imageBytesCache)
        }
    }

    fun updateParagraph(
        file: File,
        bodyIndex: Int,
        newText: String,
        isBold: Boolean? = null,
        isItalic: Boolean? = null,
        isUnderline: Boolean? = null,
        alignment: String? = null,
        headingLevel: Int? = null,
        colorHex: String? = null
    ): Result<WordDocumentData> = runCatching {
        rewriteDocumentXml(file) { doc, body ->
            val children = directElementChildren(body)
            val paragraph = children.getOrNull(bodyIndex)
                ?: throw IllegalArgumentException("Paragraf bulunamadı (indeks: $bodyIndex).")
            if (localNameOf(paragraph) != "p") {
                throw IllegalArgumentException("Seçilen öğe bir paragraf değil.")
            }
            applyParagraphProperties(doc, paragraph, paragraph.prefix ?: body.prefix, alignment, headingLevel)
            if (newText == extractParagraphContent(paragraph).text) {
                // Text unchanged: keep every run (mixed formatting, links, fields) and only restyle it.
                applyRunFormattingInPlace(doc, paragraph, isBold, isItalic, isUnderline, colorHex)
            } else {
                replaceParagraphText(doc, paragraph, newText, isBold, isItalic, isUnderline, colorHex)
            }
        }
        parse(file)
    }

    private fun applyRunFormattingInPlace(
        doc: Document,
        paragraph: Element,
        isBold: Boolean?,
        isItalic: Boolean?,
        isUnderline: Boolean?,
        colorHex: String?
    ) {
        if (isBold == null && isItalic == null && isUnderline == null && colorHex == null) return
        val runs = mutableListOf<Element>()
        fun collectRuns(node: Element) {
            for (child in directElementChildren(node)) {
                when (localNameOf(child)) {
                    "r" -> runs.add(child)
                    // Nested text boxes and drawings belong to other paragraphs.
                    "drawing", "pict", "AlternateContent", "txbxContent", "pPr" -> Unit
                    else -> collectRuns(child)
                }
            }
        }
        collectRuns(paragraph)
        for (run in runs) {
            val existing = directElementChildren(run).firstOrNull { localNameOf(it) == "rPr" }
            val updated = applyRunProperties(doc, existing, run.prefix ?: paragraph.prefix, isBold, isItalic, isUnderline, colorHex)
            if (existing == null && updated != null) {
                val first = run.firstChild
                if (first != null) run.insertBefore(updated, first) else run.appendChild(updated)
            }
        }
    }

    fun deleteElement(file: File, bodyIndex: Int): Result<WordDocumentData> = runCatching {
        rewriteDocumentXml(file) { _, body ->
            val children = directElementChildren(body)
            val target = children.getOrNull(bodyIndex)
                ?: throw IllegalArgumentException("Silinecek öğe bulunamadı (indeks: $bodyIndex).")
            if (localNameOf(target) == "sectPr") {
                throw IllegalArgumentException("Belge bölüm ayarları silinemez.")
            }
            body.removeChild(target)
        }
        parse(file)
    }

    fun addParagraph(
        file: File,
        text: String,
        insertAfterBodyIndex: Int? = null,
        isBold: Boolean? = null,
        isItalic: Boolean? = null,
        isUnderline: Boolean? = null,
        alignment: String? = null,
        headingLevel: Int? = null,
        colorHex: String? = null
    ): Result<WordDocumentData> = runCatching {
        rewriteDocumentXml(file) { doc, body ->
            val prefix = body.prefix
            val newP = createElement(doc, prefix, "p")
            applyParagraphProperties(doc, newP, prefix, alignment, headingLevel)
            val styledRPr = applyRunProperties(doc, null, prefix, isBold, isItalic, isUnderline, colorHex)
            appendTextRuns(doc, newP, prefix, text, clonedRPr = styledRPr)

            val children = directElementChildren(body)
            val targetAfter = insertAfterBodyIndex?.let { children.getOrNull(it) }
            val nextSibling = targetAfter?.nextSibling
            if (nextSibling != null) {
                body.insertBefore(newP, nextSibling)
            } else if (targetAfter != null) {
                body.appendChild(newP)
            } else {
                val sectPr = children.lastOrNull { localNameOf(it) == "sectPr" }
                if (sectPr != null) {
                    body.insertBefore(newP, sectPr)
                } else {
                    body.appendChild(newP)
                }
            }
        }
        parse(file)
    }

    fun addTable(file: File, rows: Int = 3, cols: Int = 3): Result<WordDocumentData> = runCatching {
        val safeRows = rows.coerceIn(1, 10)
        val safeCols = cols.coerceIn(1, 6)
        rewriteDocumentXml(file) { doc, body ->
            val prefix = body.prefix
            val tbl = createElement(doc, prefix, "tbl")

            val tblPr = createElement(doc, prefix, "tblPr")
            val borders = createElement(doc, prefix, "tblBorders")
            for (edge in listOf("top", "left", "bottom", "right", "insideH", "insideV")) {
                val border = createElement(doc, prefix, edge)
                setWAttr(border, prefix, "val", "single")
                setWAttr(border, prefix, "sz", "4")
                setWAttr(border, prefix, "space", "0")
                setWAttr(border, prefix, "color", "CCCCCC")
                borders.appendChild(border)
            }
            tblPr.appendChild(borders)
            tbl.appendChild(tblPr)

            for (r in 0 until safeRows) {
                val tr = createElement(doc, prefix, "tr")
                for (c in 0 until safeCols) {
                    val tc = createElement(doc, prefix, "tc")
                    val p = createElement(doc, prefix, "p")
                    val cellText = if (r == 0) "Başlık ${c + 1}" else ""
                    val rPr = if (r == 0) applyRunProperties(doc, null, prefix, true, null, null, null) else null
                    appendTextRuns(doc, p, prefix, cellText, rPr)
                    tc.appendChild(p)
                    tr.appendChild(tc)
                }
                tbl.appendChild(tr)
            }

            val sectPr = directElementChildren(body).lastOrNull { localNameOf(it) == "sectPr" }
            if (sectPr != null) {
                body.insertBefore(tbl, sectPr)
            } else {
                body.appendChild(tbl)
            }
        }
        parse(file)
    }

    fun addPageBreak(file: File): Result<WordDocumentData> = runCatching {
        rewriteDocumentXml(file) { doc, body ->
            val prefix = body.prefix

            val breakP = createElement(doc, prefix, "p")
            val breakRun = createElement(doc, prefix, "r")
            val br = createElement(doc, prefix, "br")
            br.setAttributeNS(W_NS, if (!prefix.isNullOrBlank()) "$prefix:type" else "type", "page")
            breakRun.appendChild(br)
            breakP.appendChild(breakRun)

            val newPageP = createElement(doc, prefix, "p")
            appendTextRuns(doc, newPageP, prefix, "", clonedRPr = null)

            val children = directElementChildren(body)
            val sectPr = children.lastOrNull { localNameOf(it) == "sectPr" }
            if (sectPr != null) {
                body.insertBefore(breakP, sectPr)
                body.insertBefore(newPageP, sectPr)
            } else {
                body.appendChild(breakP)
                body.appendChild(newPageP)
            }
        }
        parse(file)
    }

    fun updateTableCell(
        file: File,
        bodyIndex: Int,
        rowIndex: Int,
        colIndex: Int,
        newText: String
    ): Result<WordDocumentData> = runCatching {
        rewriteDocumentXml(file) { doc, body ->
            val children = directElementChildren(body)
            val table = children.getOrNull(bodyIndex)
                ?: throw IllegalArgumentException("Tablo bulunamadı (indeks: $bodyIndex).")
            if (localNameOf(table) != "tbl") {
                throw IllegalArgumentException("Seçilen öğe bir tablo değil.")
            }
            val rows = directElementChildren(table).filter { localNameOf(it) == "tr" }
            val row = rows.getOrNull(rowIndex)
                ?: throw IllegalArgumentException("Tablo satırı bulunamadı ($rowIndex).")
            val cells = directElementChildren(row).filter { localNameOf(it) == "tc" }
            val cell = cells.getOrNull(colIndex)
                ?: throw IllegalArgumentException("Tablo hücresi bulunamadı ($colIndex).")

            val cellParagraphs = directElementChildren(cell).filter { localNameOf(it) == "p" }
            if (cellParagraphs.isNotEmpty()) {
                val firstP = cellParagraphs.first()
                replaceParagraphText(doc, firstP, newText)
                for (i in 1 until cellParagraphs.size) {
                    cell.removeChild(cellParagraphs[i])
                }
            } else {
                val prefix = cell.prefix ?: body.prefix
                val newP = createElement(doc, prefix, "p")
                appendTextRuns(doc, newP, prefix, newText, clonedRPr = null)
                cell.appendChild(newP)
            }
        }
        parse(file)
    }

    fun createBlankDocx(targetFile: File) {
        val contentTypes = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                <Default Extension="xml" ContentType="application/xml"/>
                <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
            </Types>
        """.trimIndent()

        val rels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
            </Relationships>
        """.trimIndent()

        val documentXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                <w:body>
                    <w:p><w:r><w:t></w:t></w:r></w:p>
                    <w:sectPr>
                        <w:pgSz w:w="11906" w:h="16838"/>
                        <w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440"/>
                    </w:sectPr>
                </w:body>
            </w:document>
        """.trimIndent()

        ZipOutputStream(FileOutputStream(targetFile)).use { zos ->
            writeZipEntry(zos, "[Content_Types].xml", contentTypes.toByteArray(Charsets.UTF_8))
            writeZipEntry(zos, "_rels/.rels", rels.toByteArray(Charsets.UTF_8))
            writeZipEntry(zos, DOCUMENT_ENTRY, documentXml.toByteArray(Charsets.UTF_8))
        }
    }

    fun createSampleDocx(targetFile: File) {
        val contentTypes = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                <Default Extension="xml" ContentType="application/xml"/>
                <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
            </Types>
        """.trimIndent()

        val rels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
            </Relationships>
        """.trimIndent()

        val documentXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                <w:body>
                    <w:p>
                        <w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
                        <w:r><w:rPr><w:b/></w:rPr><w:t>IntactFolio — Örnek Word Belgesi</w:t></w:r>
                    </w:p>
                    <w:p>
                        <w:r><w:t>Bu belge tamamen çevrimdışı olarak cihazınızda açılır ve sayfa düzenini koruyarak bilgisayardaki gibi sayfa sayfa görüntülenir.</w:t></w:r>
                    </w:p>
                    <w:p>
                        <w:pPr><w:pStyle w:val="Heading2"/></w:pPr>
                        <w:r><w:rPr><w:b/></w:rPr><w:t>Örnek Proje Özeti</w:t></w:r>
                    </w:p>
                    <w:tbl>
                        <w:tr>
                            <w:tc><w:p><w:r><w:rPr><w:b/></w:rPr><w:t>Bölüm</w:t></w:r></w:p></w:tc>
                            <w:tc><w:p><w:r><w:rPr><w:b/></w:rPr><w:t>Açıklama</w:t></w:r></w:p></w:tc>
                            <w:tc><w:p><w:r><w:rPr><w:b/></w:rPr><w:t>Durum</w:t></w:r></w:p></w:tc>
                        </w:tr>
                        <w:tr>
                            <w:tc><w:p><w:r><w:t>Gizlilik</w:t></w:r></w:p></w:tc>
                            <w:tc><w:p><w:r><w:t>İnternet izni yok</w:t></w:r></w:p></w:tc>
                            <w:tc><w:p><w:r><w:t>Aktif</w:t></w:r></w:p></w:tc>
                        </w:tr>
                        <w:tr>
                            <w:tc><w:p><w:r><w:t>Biçim</w:t></w:r></w:p></w:tc>
                            <w:tc><w:p><w:r><w:t>Orijinal .docx yapısı</w:t></w:r></w:p></w:tc>
                            <w:tc><w:p><w:r><w:t>Korunur</w:t></w:r></w:p></w:tc>
                        </w:tr>
                    </w:tbl>
                    <w:p>
                        <w:r><w:br w:type="page"/></w:r>
                    </w:p>
                    <w:p>
                        <w:pPr><w:pStyle w:val="Heading2"/></w:pPr>
                        <w:r><w:rPr><w:b/></w:rPr><w:t>2. Sayfa — Düzenleme İpuçları</w:t></w:r>
                    </w:p>
                    <w:p>
                        <w:r><w:t>Düzenleme moduna geçerek herhangi bir paragrafa veya tablo hücresine dokunabilir, yeni paragraf ya da yeni sayfa ekleyebilirsiniz.</w:t></w:r>
                    </w:p>
                    <w:sectPr>
                        <w:pgSz w:w="11906" w:h="16838"/>
                        <w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440"/>
                    </w:sectPr>
                </w:body>
            </w:document>
        """.trimIndent()

        ZipOutputStream(FileOutputStream(targetFile)).use { zos ->
            writeZipEntry(zos, "[Content_Types].xml", contentTypes.toByteArray(Charsets.UTF_8))
            writeZipEntry(zos, "_rels/.rels", rels.toByteArray(Charsets.UTF_8))
            writeZipEntry(zos, DOCUMENT_ENTRY, documentXml.toByteArray(Charsets.UTF_8))
        }
    }

    private fun parseDocumentRels(zip: ZipFile): Map<String, String> {
        val entry = findZipEntry(zip, DOCUMENT_RELS_ENTRY) ?: return emptyMap()
        val doc = try {
            zip.getInputStream(entry).use { createSecureDocumentBuilder().parse(it) }
        } catch (_: Exception) {
            return emptyMap()
        }
        val root = doc.documentElement ?: return emptyMap()
        val map = mutableMapOf<String, String>()
        for (rel in directElementChildren(root)) {
            if (localNameOf(rel) != "Relationship") continue
            val targetMode = rel.getAttribute("TargetMode")
            if (targetMode.equals("External", ignoreCase = true)) continue
            val id = rel.getAttribute("Id")
            val target = rel.getAttribute("Target")
            if (id.isNotBlank() && target.isNotBlank()) {
                map[id] = normalizeWordPath(target)
            }
        }
        return map
    }

    internal fun normalizeWordPath(target: String): String {
        val raw = target.trim().replace('\\', '/').trimStart('/')
        val combined = if (raw.startsWith("word/", ignoreCase = true)) raw else "word/$raw"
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

    private fun readImageBytes(
        zip: ZipFile,
        entryPath: String,
        cache: MutableMap<String, ByteArray?>
    ): ByteArray? {
        val key = entryPath.lowercase()
        if (cache.containsKey(key)) return cache[key]
        val entry = findZipEntry(zip, entryPath)
        val bytes = if (entry != null && !entry.isDirectory && (entry.size <= 0L || entry.size <= MAX_IMAGE_BYTES)) {
            try {
                zip.getInputStream(entry).use { input ->
                    val data = input.readBytes()
                    if (data.isNotEmpty() && data.size <= MAX_IMAGE_BYTES) data else null
                }
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
        cache[key] = bytes
        return bytes
    }

    private fun parseBody(
        body: Element,
        relsMap: Map<String, String>,
        zip: ZipFile?,
        imageBytesCache: MutableMap<String, ByteArray?>
    ): WordDocumentData {
        val elements = mutableListOf<WordElement>()
        val children = directElementChildren(body)
        val pageSetup = parsePageSetup(children)

        fun appendParagraphElement(el: Element, id: String, bodyIndex: Int) {
            val styleId = extractParagraphStyleId(el)
            val headingLevel = resolveHeadingLevel(styleId)
            val isHeading = headingLevel > 0
            val isBold = isHeading || hasRunFlag(el, "b")
            val isItalic = hasRunFlag(el, "i")
            val isUnderline = hasUnderlineRun(el)
            val colorHex = extractRunColorHex(el)
            val alignment = extractParagraphAlignment(el)
            val content = extractParagraphContent(el, relsMap, zip, imageBytesCache, id)
            val hasInlineSectPr = hasParagraphSectPr(el)
            val pageBreakBefore = hasPageBreakBefore(el)

            val startsNewPage = pageBreakBefore || content.breakBeforeText
            val hasPageBreakAfter = content.breakAfterText ||
                (content.text.isEmpty() && content.images.isEmpty() && content.sawPageBreak) ||
                hasInlineSectPr

            elements.add(
                WordElement.WordParagraph(
                    id = id,
                    bodyIndex = bodyIndex,
                    text = content.text,
                    styleId = styleId,
                    isBold = isBold,
                    isHeading = isHeading,
                    headingLevel = headingLevel,
                    alignment = alignment,
                    startsNewPage = startsNewPage,
                    hasPageBreakAfter = hasPageBreakAfter,
                    isItalic = isItalic,
                    isUnderline = isUnderline,
                    colorHex = colorHex,
                    images = content.images
                )
            )
        }

        fun appendTableElement(el: Element, id: String, bodyIndex: Int) {
            val rows = parseTableRows(el, relsMap, zip, imageBytesCache, id)
            if (rows.isNotEmpty()) {
                elements.add(
                    WordElement.WordTable(
                        id = id,
                        bodyIndex = bodyIndex,
                        rows = rows
                    )
                )
            }
        }

        fun collectSdtChildren(sdtEl: Element, prefixId: String) {
            val sdtContent = directElementChildren(sdtEl).firstOrNull { localNameOf(it) == "sdtContent" } ?: return
            directElementChildren(sdtContent).forEachIndexed { subIdx, subEl ->
                when (localNameOf(subEl)) {
                    "p" -> appendParagraphElement(subEl, "${prefixId}_p_$subIdx", bodyIndex = -1)
                    "tbl" -> appendTableElement(subEl, "${prefixId}_tbl_$subIdx", bodyIndex = -1)
                    "sdt" -> collectSdtChildren(subEl, "${prefixId}_sdt_$subIdx")
                }
            }
        }

        children.forEachIndexed { index, el ->
            when (localNameOf(el)) {
                "p" -> appendParagraphElement(el, "p_$index", bodyIndex = index)
                "tbl" -> appendTableElement(el, "tbl_$index", bodyIndex = index)
                "sdt" -> collectSdtChildren(el, "sdt_$index")
            }
        }
        val pages = paginateElements(elements, pageSetup)
        return WordDocumentData(elements = elements, pageSetup = pageSetup, pages = pages)
    }

    private fun parsePageSetup(children: List<Element>): WordPageSetup {
        val bodySectPr = children.lastOrNull { localNameOf(it) == "sectPr" }
        val sectPr = bodySectPr ?: children.asReversed()
            .filter { localNameOf(it) == "p" }
            .firstNotNullOfOrNull { p ->
                val pPr = directElementChildren(p).firstOrNull { localNameOf(it) == "pPr" }
                pPr?.let { directElementChildren(it).firstOrNull { c -> localNameOf(c) == "sectPr" } }
            } ?: return WordPageSetup()

        val pgSz = directElementChildren(sectPr).firstOrNull { localNameOf(it) == "pgSz" }
        val pgMar = directElementChildren(sectPr).firstOrNull { localNameOf(it) == "pgMar" }

        val wPt = pgSz?.let { attrByLocalName(it, "w")?.toFloatOrNull()?.div(TWIPS_PER_POINT) }
            ?.takeIf { it > 100f } ?: 595.3f
        val hPt = pgSz?.let { attrByLocalName(it, "h")?.toFloatOrNull()?.div(TWIPS_PER_POINT) }
            ?.takeIf { it > 100f } ?: 841.9f

        val topPt = pgMar?.let { attrByLocalName(it, "top")?.toFloatOrNull()?.div(TWIPS_PER_POINT) }
            ?.takeIf { it >= 0f } ?: 72f
        val bottomPt = pgMar?.let { attrByLocalName(it, "bottom")?.toFloatOrNull()?.div(TWIPS_PER_POINT) }
            ?.takeIf { it >= 0f } ?: 72f
        val leftPt = pgMar?.let { attrByLocalName(it, "left")?.toFloatOrNull()?.div(TWIPS_PER_POINT) }
            ?.takeIf { it >= 0f } ?: 72f
        val rightPt = pgMar?.let { attrByLocalName(it, "right")?.toFloatOrNull()?.div(TWIPS_PER_POINT) }
            ?.takeIf { it >= 0f } ?: 72f

        return WordPageSetup(
            widthPt = wPt,
            heightPt = hPt,
            marginTopPt = topPt,
            marginBottomPt = bottomPt,
            marginLeftPt = leftPt,
            marginRightPt = rightPt
        )
    }

    internal fun paginateElements(
        elements: List<WordElement>,
        pageSetup: WordPageSetup
    ): List<WordPage> {
        val printableHeight = max(200f, pageSetup.heightPt - pageSetup.marginTopPt - pageSetup.marginBottomPt)
        val printableWidth = max(180f, pageSetup.widthPt - pageSetup.marginLeftPt - pageSetup.marginRightPt)

        val pages = mutableListOf<WordPage>()
        val currentElements = mutableListOf<WordElement>()
        var currentHeight = 0f

        fun flushPage(allowEmpty: Boolean = false) {
            if (currentElements.isNotEmpty() || allowEmpty) {
                pages.add(WordPage(pageNumber = pages.size + 1, elements = currentElements.toList()))
                currentElements.clear()
                currentHeight = 0f
            }
        }

        for (el in elements) {
            when (el) {
                is WordElement.WordParagraph -> {
                    val isPureBreakOnly = el.text.isEmpty() && el.images.isEmpty() && (el.startsNewPage || el.hasPageBreakAfter)
                    if (isPureBreakOnly) {
                        if (currentElements.isNotEmpty()) {
                            flushPage()
                        } else {
                            flushPage(allowEmpty = true)
                        }
                        continue
                    }

                    if (el.startsNewPage && currentElements.isNotEmpty()) {
                        flushPage()
                    }

                    val estHeight = estimateParagraphHeightPt(el, printableWidth)
                    if (currentElements.isNotEmpty() && currentHeight + estHeight > printableHeight) {
                        flushPage()
                    }
                    currentElements.add(el)
                    currentHeight += estHeight

                    if (el.hasPageBreakAfter) {
                        flushPage()
                    }
                }
                is WordElement.WordTable -> {
                    val estHeight = estimateTableHeightPt(el, printableWidth)
                    if (currentElements.isNotEmpty() && currentHeight + estHeight > printableHeight) {
                        flushPage()
                    }
                    currentElements.add(el)
                    currentHeight += estHeight
                }
            }
        }

        if (currentElements.isNotEmpty()) {
            flushPage()
        }
        if (pages.isEmpty()) {
            pages.add(WordPage(pageNumber = 1, elements = emptyList()))
        }
        return pages
    }

    private fun estimateImageHeightPt(img: WordImage, maxWidthPt: Float): Float {
        val w = img.widthPt?.takeIf { it > 4f }
        val h = img.heightPt?.takeIf { it > 4f }
        if (w != null && h != null) {
            val scale = if (w > maxWidthPt) maxWidthPt / w else 1f
            return (h * scale).coerceIn(24f, 640f)
        }
        return (h ?: 180f).coerceIn(24f, 640f)
    }

    private fun estimateParagraphHeightPt(p: WordElement.WordParagraph, printableWidth: Float): Float {
        var imagesHeight = 0f
        for (img in p.images) {
            imagesHeight += estimateImageHeightPt(img, printableWidth) + 8f
        }
        if (p.text.isBlank()) {
            return if (imagesHeight > 0f) imagesHeight + 6f else 14f
        }
        val fontSize = when {
            p.headingLevel == 1 -> 20f
            p.headingLevel == 2 -> 16f
            p.headingLevel >= 3 -> 14f
            else -> 11.5f
        }
        val avgCharWidth = fontSize * 0.52f
        val charsPerLine = max(12, (printableWidth / avgCharWidth).toInt())
        var totalLines = 0
        for (segment in p.text.split('\n')) {
            totalLines += max(1, ceil(segment.length.toFloat() / charsPerLine).toInt())
        }
        val lineHeight = fontSize * 1.45f
        val spacingAfter = if (p.isHeading) 10f else 8f
        return totalLines * lineHeight + imagesHeight + spacingAfter
    }

    private fun estimateTableHeightPt(table: WordElement.WordTable, printableWidth: Float): Float {
        var total = 12f
        for (row in table.rows) {
            val colCount = max(1, row.cells.size)
            val colWidth = max(60f, printableWidth / colCount)
            val charsPerLine = max(8, (colWidth / 6.5f).toInt())
            var maxCellHeight = 24f
            for (cell in row.cells) {
                var cellLines = 0
                for (seg in cell.text.split('\n')) {
                    cellLines += max(1, ceil(seg.length.toFloat() / charsPerLine).toInt())
                }
                var cellImagesH = 0f
                for (img in cell.images) {
                    cellImagesH += estimateImageHeightPt(img, max(40f, colWidth - 12f)) + 6f
                }
                val cellH = max(24f, cellLines * 15f + cellImagesH + 10f)
                if (cellH > maxCellHeight) maxCellHeight = cellH
            }
            total += maxCellHeight
        }
        return total
    }

    private fun parseTableRows(
        table: Element,
        relsMap: Map<String, String>,
        zip: ZipFile?,
        imageBytesCache: MutableMap<String, ByteArray?>,
        idPrefix: String
    ): List<WordTableRow> {
        val trNodes = directElementChildren(table).filter { localNameOf(it) == "tr" }
        return trNodes.mapIndexed { rowIdx, tr ->
            val tcNodes = directElementChildren(tr).filter { localNameOf(it) == "tc" }
            val cells = tcNodes.mapIndexed { colIdx, tc ->
                val paragraphs = directElementChildren(tc).filter { localNameOf(it) == "p" }
                val cellImages = mutableListOf<WordImage>()
                val cellText = paragraphs.mapIndexed { pIdx, p ->
                    val content = extractParagraphContent(
                        p = p,
                        relsMap = relsMap,
                        zip = zip,
                        imageBytesCache = imageBytesCache,
                        idPrefix = "${idPrefix}_r${rowIdx}_c${colIdx}_p$pIdx"
                    )
                    cellImages.addAll(content.images)
                    content.text
                }.joinToString("\n")
                WordTableCell(rowIndex = rowIdx, colIndex = colIdx, text = cellText, images = cellImages)
            }
            WordTableRow(rowIndex = rowIdx, cells = cells)
        }
    }

    private fun extractParagraphStyleId(p: Element): String? {
        val pPr = directElementChildren(p).firstOrNull { localNameOf(it) == "pPr" } ?: return null
        val pStyle = directElementChildren(pPr).firstOrNull { localNameOf(it) == "pStyle" } ?: return null
        return attrByLocalName(pStyle, "val")
    }

    private fun extractParagraphAlignment(p: Element): String? {
        val pPr = directElementChildren(p).firstOrNull { localNameOf(it) == "pPr" } ?: return null
        val jc = directElementChildren(pPr).firstOrNull { localNameOf(it) == "jc" } ?: return null
        return attrByLocalName(jc, "val")
    }

    private fun hasPageBreakBefore(p: Element): Boolean {
        val pPr = directElementChildren(p).firstOrNull { localNameOf(it) == "pPr" } ?: return false
        val pbb = directElementChildren(pPr).firstOrNull { localNameOf(it) == "pageBreakBefore" } ?: return false
        val value = attrByLocalName(pbb, "val")?.lowercase()
        return value != "0" && value != "false"
    }

    private fun hasParagraphSectPr(p: Element): Boolean {
        val pPr = directElementChildren(p).firstOrNull { localNameOf(it) == "pPr" } ?: return false
        return directElementChildren(pPr).any { localNameOf(it) == "sectPr" }
    }

    private fun resolveHeadingLevel(styleId: String?): Int {
        if (styleId.isNullOrBlank()) return 0
        val normalized = styleId.trim().lowercase()
        if (normalized == "title") return 1
        if (normalized == "subtitle") return 2
        val match = Regex("^(?:heading|baslik|başlık)(\\d+)$").find(normalized)
        if (match != null) {
            return match.groupValues[1].toIntOrNull()?.coerceIn(1, 6) ?: 1
        }
        return 0
    }

    private fun hasRunFlag(p: Element, tagName: String): Boolean {
        val pPr = directElementChildren(p).firstOrNull { localNameOf(it) == "pPr" }
        val pRPr = pPr?.let { directElementChildren(it).firstOrNull { c -> localNameOf(c) == "rPr" } }
        if (pRPr != null && isFlagEnabledInRPr(pRPr, tagName)) return true

        val runs = directElementChildren(p).filter { localNameOf(it) == "r" }
        if (runs.isEmpty()) return false
        return runs.any { run ->
            val rPr = directElementChildren(run).firstOrNull { localNameOf(it) == "rPr" }
            rPr != null && isFlagEnabledInRPr(rPr, tagName)
        }
    }

    private fun isFlagEnabledInRPr(rPr: Element, tagName: String): Boolean {
        val flag = directElementChildren(rPr).firstOrNull { localNameOf(it) == tagName } ?: return false
        val value = attrByLocalName(flag, "val")?.lowercase()
        return value != "0" && value != "false"
    }

    private fun hasUnderlineRun(p: Element): Boolean {
        val pPr = directElementChildren(p).firstOrNull { localNameOf(it) == "pPr" }
        val pRPr = pPr?.let { directElementChildren(it).firstOrNull { c -> localNameOf(c) == "rPr" } }
        val runRPrs = directElementChildren(p)
            .filter { localNameOf(it) == "r" }
            .mapNotNull { run -> directElementChildren(run).firstOrNull { localNameOf(it) == "rPr" } }
        val allRPrs = if (pRPr != null) listOf(pRPr) + runRPrs else runRPrs
        return allRPrs.any { rPr ->
            val u = directElementChildren(rPr).firstOrNull { localNameOf(it) == "u" } ?: return@any false
            val v = attrByLocalName(u, "val")?.lowercase()
            v == null || v != "none"
        }
    }

    private fun extractRunColorHex(p: Element): String? {
        val pPr = directElementChildren(p).firstOrNull { localNameOf(it) == "pPr" }
        val pRPr = pPr?.let { directElementChildren(it).firstOrNull { c -> localNameOf(c) == "rPr" } }
        val runRPrs = directElementChildren(p)
            .filter { localNameOf(it) == "r" }
            .mapNotNull { run -> directElementChildren(run).firstOrNull { localNameOf(it) == "rPr" } }
        val allRPrs = if (pRPr != null) runRPrs + pRPr else runRPrs
        for (rPr in allRPrs) {
            val c = directElementChildren(rPr).firstOrNull { localNameOf(it) == "color" } ?: continue
            val v = attrByLocalName(c, "val")?.uppercase() ?: continue
            if (v != "AUTO" && v.matches(Regex("^[0-9A-F]{6}$"))) {
                return v
            }
        }
        return null
    }

    private class ParagraphContentScan(
        val relsMap: Map<String, String>,
        val zip: ZipFile?,
        val imageBytesCache: MutableMap<String, ByteArray?>,
        val idPrefix: String
    ) {
        val sb = StringBuilder()
        val images = mutableListOf<WordImage>()
        var sawPageBreak = false
        var breakBeforeText = false
        var breakAfterText = false

        fun hasAnyContent(): Boolean = sb.isNotEmpty() || images.isNotEmpty()
    }

    private data class ParagraphContent(
        val text: String,
        val images: List<WordImage>,
        val sawPageBreak: Boolean,
        val breakBeforeText: Boolean,
        val breakAfterText: Boolean
    )

    private fun extractParagraphContent(
        p: Element,
        relsMap: Map<String, String> = emptyMap(),
        zip: ZipFile? = null,
        imageBytesCache: MutableMap<String, ByteArray?> = mutableMapOf(),
        idPrefix: String = "p"
    ): ParagraphContent {
        val scan = ParagraphContentScan(relsMap, zip, imageBytesCache, idPrefix)
        collectParagraphContent(p, scan)
        return ParagraphContent(
            text = scan.sb.toString(),
            images = scan.images.toList(),
            sawPageBreak = scan.sawPageBreak,
            breakBeforeText = scan.breakBeforeText,
            breakAfterText = scan.breakAfterText
        )
    }

    private fun collectParagraphContent(node: Node, scan: ParagraphContentScan) {
        val children = node.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child.nodeType != Node.ELEMENT_NODE) continue
            val el = child as Element
            when (localNameOf(el)) {
                "pPr", "rPr", "del", "delText", "instrText" -> continue
                "AlternateContent" -> {
                    val choice = directElementChildren(el).firstOrNull { localNameOf(it) == "Choice" }
                    val fallback = directElementChildren(el).firstOrNull { localNameOf(it) == "Fallback" }
                    val branch = choice ?: fallback
                    if (branch != null) {
                        collectParagraphContent(branch, scan)
                    }
                }
                "drawing" -> extractDrawingImages(el, scan)
                "pict" -> extractPictImages(el, scan)
                "t" -> scan.sb.append(el.textContent ?: "")
                "tab" -> scan.sb.append('\t')
                "br" -> {
                    val brType = attrByLocalName(el, "type")?.lowercase()
                    if (brType == "page") {
                        scan.sawPageBreak = true
                        if (!scan.hasAnyContent()) {
                            scan.breakBeforeText = true
                        } else {
                            scan.breakAfterText = true
                        }
                    } else {
                        scan.sb.append('\n')
                    }
                }
                "cr" -> scan.sb.append('\n')
                "lastRenderedPageBreak" -> {
                    scan.sawPageBreak = true
                    if (!scan.hasAnyContent()) {
                        scan.breakBeforeText = true
                    } else {
                        scan.breakAfterText = true
                    }
                }
                else -> collectParagraphContent(el, scan)
            }
        }
    }

    private fun extractDrawingImages(drawingEl: Element, scan: ParagraphContentScan) {
        val zip = scan.zip ?: return
        var widthPt: Float? = null
        var heightPt: Float? = null
        val relIds = mutableListOf<String>()

        fun walk(node: Node) {
            val children = node.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i)
                if (child.nodeType != Node.ELEMENT_NODE) continue
                val el = child as Element
                when (localNameOf(el)) {
                    "extent" -> {
                        if (widthPt == null) {
                            val cx = attrByLocalName(el, "cx")?.toLongOrNull()
                            val cy = attrByLocalName(el, "cy")?.toLongOrNull()
                            if (cx != null && cx > 0L) widthPt = cx / EMUS_PER_POINT
                            if (cy != null && cy > 0L) heightPt = cy / EMUS_PER_POINT
                        }
                    }
                    "blip" -> {
                        val embedId = attrByLocalName(el, "embed")
                        if (!embedId.isNullOrBlank()) {
                            relIds.add(embedId)
                        }
                    }
                    else -> walk(el)
                }
            }
        }

        walk(drawingEl)
        for (relId in relIds) {
            val entryPath = scan.relsMap[relId] ?: continue
            val bytes = readImageBytes(zip, entryPath, scan.imageBytesCache) ?: continue
            val imgIdx = scan.images.size
            scan.images.add(
                WordImage(
                    id = "${scan.idPrefix}_img_$imgIdx",
                    relId = relId,
                    entryPath = entryPath,
                    bytes = bytes,
                    widthPt = widthPt,
                    heightPt = heightPt
                )
            )
        }
    }

    private fun extractPictImages(pictEl: Element, scan: ParagraphContentScan) {
        val zip = scan.zip ?: return
        var widthPt: Float? = null
        var heightPt: Float? = null
        val relIds = mutableListOf<String>()

        fun parseCssPt(raw: String): Float? {
            val cleaned = raw.trim().lowercase()
            return when {
                cleaned.endsWith("pt") -> cleaned.removeSuffix("pt").trim().toFloatOrNull()
                cleaned.endsWith("in") -> cleaned.removeSuffix("in").trim().toFloatOrNull()?.times(72f)
                cleaned.endsWith("px") -> cleaned.removeSuffix("px").trim().toFloatOrNull()?.times(0.75f)
                cleaned.endsWith("cm") -> cleaned.removeSuffix("cm").trim().toFloatOrNull()?.times(28.3465f)
                cleaned.endsWith("mm") -> cleaned.removeSuffix("mm").trim().toFloatOrNull()?.times(2.83465f)
                else -> cleaned.toFloatOrNull()
            }
        }

        fun walk(node: Node) {
            val children = node.childNodes
            for (i in 0 until children.length) {
                val child = children.item(i)
                if (child.nodeType != Node.ELEMENT_NODE) continue
                val el = child as Element
                when (localNameOf(el)) {
                    "shape", "rect", "oval", "roundrect" -> {
                        val style = el.getAttribute("style")
                        if (style.isNotBlank()) {
                            for (part in style.split(';')) {
                                val kv = part.split(':', limit = 2)
                                if (kv.size == 2) {
                                    when (kv[0].trim().lowercase()) {
                                        "width" -> if (widthPt == null) widthPt = parseCssPt(kv[1])
                                        "height" -> if (heightPt == null) heightPt = parseCssPt(kv[1])
                                    }
                                }
                            }
                        }
                        walk(el)
                    }
                    "imagedata" -> {
                        val relId = attrByLocalName(el, "id") ?: attrByLocalName(el, "relid")
                        if (!relId.isNullOrBlank()) {
                            relIds.add(relId)
                        }
                    }
                    else -> walk(el)
                }
            }
        }

        walk(pictEl)
        for (relId in relIds) {
            val entryPath = scan.relsMap[relId] ?: continue
            val bytes = readImageBytes(zip, entryPath, scan.imageBytesCache) ?: continue
            val imgIdx = scan.images.size
            scan.images.add(
                WordImage(
                    id = "${scan.idPrefix}_pict_$imgIdx",
                    relId = relId,
                    entryPath = entryPath,
                    bytes = bytes,
                    widthPt = widthPt,
                    heightPt = heightPt
                )
            )
        }
    }

    private fun setWAttr(el: Element, prefix: String?, name: String, value: String) {
        val qName = if (!prefix.isNullOrBlank()) "$prefix:$name" else name
        el.setAttributeNS(W_NS, qName, value)
    }

    private fun applyParagraphProperties(
        doc: Document,
        paragraph: Element,
        prefix: String?,
        alignment: String?,
        headingLevel: Int?
    ) {
        if (alignment == null && headingLevel == null) return
        val existingPPr = directElementChildren(paragraph).firstOrNull { localNameOf(it) == "pPr" }
        val pPr = existingPPr ?: createElement(doc, prefix, "pPr").also { created ->
            val firstChild = paragraph.firstChild
            if (firstChild != null) paragraph.insertBefore(created, firstChild) else paragraph.appendChild(created)
        }

        if (headingLevel != null) {
            directElementChildren(pPr).filter { localNameOf(it) == "pStyle" }.forEach { pPr.removeChild(it) }
            if (headingLevel in 1..3) {
                val pStyle = createElement(doc, prefix, "pStyle")
                setWAttr(pStyle, prefix, "val", "Heading$headingLevel")
                val first = pPr.firstChild
                if (first != null) pPr.insertBefore(pStyle, first) else pPr.appendChild(pStyle)
            }
        }

        if (alignment != null) {
            directElementChildren(pPr).filter { localNameOf(it) == "jc" }.forEach { pPr.removeChild(it) }
            val normalizedAlign = when (alignment.lowercase()) {
                "center" -> "center"
                "right", "end" -> "right"
                "both", "justify" -> "both"
                else -> "left"
            }
            val jc = createElement(doc, prefix, "jc")
            setWAttr(jc, prefix, "val", normalizedAlign)
            pPr.appendChild(jc)
        }
    }

    private fun applyRunProperties(
        doc: Document,
        existingRPr: Element?,
        prefix: String?,
        isBold: Boolean?,
        isItalic: Boolean?,
        isUnderline: Boolean?,
        colorHex: String?
    ): Element? {
        if (existingRPr == null && isBold == null && isItalic == null && isUnderline == null && colorHex == null) {
            return null
        }
        val rPr = existingRPr ?: createElement(doc, prefix, "rPr")

        fun setToggle(tag: String, enabled: Boolean?) {
            if (enabled == null) return
            directElementChildren(rPr).filter { localNameOf(it) == tag }.forEach { rPr.removeChild(it) }
            if (enabled) {
                rPr.appendChild(createElement(doc, prefix, tag))
            }
        }

        setToggle("b", isBold)
        setToggle("i", isItalic)

        if (isUnderline != null) {
            directElementChildren(rPr).filter { localNameOf(it) == "u" }.forEach { rPr.removeChild(it) }
            if (isUnderline) {
                val u = createElement(doc, prefix, "u")
                setWAttr(u, prefix, "val", "single")
                rPr.appendChild(u)
            }
        }

        if (colorHex != null) {
            directElementChildren(rPr).filter { localNameOf(it) == "color" }.forEach { rPr.removeChild(it) }
            val cleanedHex = colorHex.trim().removePrefix("#").uppercase()
            if (cleanedHex.matches(Regex("^[0-9A-F]{6}$")) && cleanedHex != "000000") {
                val colorEl = createElement(doc, prefix, "color")
                setWAttr(colorEl, prefix, "val", cleanedHex)
                rPr.appendChild(colorEl)
            }
        }

        return if (directElementChildren(rPr).isEmpty() && existingRPr == null) null else rPr
    }

    private fun replaceParagraphText(
        doc: Document,
        paragraph: Element,
        newText: String,
        isBold: Boolean? = null,
        isItalic: Boolean? = null,
        isUnderline: Boolean? = null,
        colorHex: String? = null
    ) {
        val prefix = paragraph.prefix
        val existingContent = extractParagraphContent(paragraph)
        var pPr: Element? = null
        var firstRPr: Element? = null

        val children = directElementChildren(paragraph)
        for (child in children) {
            when (localNameOf(child)) {
                "pPr" -> if (pPr == null) pPr = child
                "r" -> {
                    if (firstRPr == null) {
                        val rPr = directElementChildren(child).firstOrNull { localNameOf(it) == "rPr" }
                        if (rPr != null) {
                            firstRPr = rPr.cloneNode(true) as Element
                        }
                    }
                }
            }
        }

        val resolvedRPr = applyRunProperties(doc, firstRPr, prefix, isBold, isItalic, isUnderline, colorHex)

        // Paragraf içindeki gömülü görselleri (<w:drawing>, <w:pict>) metin düzenlenirken koru
        val preservedMediaNodes = mutableListOf<Node>()
        fun collectMediaNodes(node: Node) {
            val list = node.childNodes
            for (i in 0 until list.length) {
                val c = list.item(i)
                if (c.nodeType != Node.ELEMENT_NODE) continue
                when (localNameOf(c)) {
                    "drawing", "pict" -> preservedMediaNodes.add(c.cloneNode(true))
                    "AlternateContent" -> {
                        val hasMedia = containsMediaTag(c)
                        if (hasMedia) {
                            preservedMediaNodes.add(c.cloneNode(true))
                        }
                    }
                    else -> collectMediaNodes(c)
                }
            }
        }
        collectMediaNodes(paragraph)

        val toRemove = mutableListOf<Node>()
        val childList = paragraph.childNodes
        for (i in 0 until childList.length) {
            val child = childList.item(i)
            if (child !== pPr) {
                toRemove.add(child)
            }
        }
        toRemove.forEach { paragraph.removeChild(it) }

        if (existingContent.breakBeforeText) {
            appendPageBreakRun(doc, paragraph, prefix)
        }
        if (newText.isNotEmpty() || preservedMediaNodes.isEmpty()) {
            appendTextRuns(doc, paragraph, prefix, newText, resolvedRPr)
        }
        for (mediaNode in preservedMediaNodes) {
            val mediaRun = createElement(doc, prefix, "r")
            mediaRun.appendChild(mediaNode)
            paragraph.appendChild(mediaRun)
        }
        if (existingContent.breakAfterText) {
            appendPageBreakRun(doc, paragraph, prefix)
        }
    }

    private fun containsMediaTag(node: Node): Boolean {
        val list = node.childNodes
        for (i in 0 until list.length) {
            val c = list.item(i)
            if (c.nodeType != Node.ELEMENT_NODE) continue
            val name = localNameOf(c)
            if (name == "drawing" || name == "pict" || containsMediaTag(c)) return true
        }
        return false
    }

    private fun appendPageBreakRun(doc: Document, paragraph: Element, prefix: String?) {
        val run = createElement(doc, prefix, "r")
        val br = createElement(doc, prefix, "br")
        setWAttr(br, prefix, "type", "page")
        run.appendChild(br)
        paragraph.appendChild(run)
    }

    private fun appendTextRuns(
        doc: Document,
        paragraph: Element,
        prefix: String?,
        text: String,
        clonedRPr: Element?
    ) {
        val run = createElement(doc, prefix, "r")
        if (clonedRPr != null) {
            run.appendChild(clonedRPr)
        }
        val lines = text.split("\n")
        lines.forEachIndexed { idx, line ->
            if (idx > 0) {
                run.appendChild(createElement(doc, prefix, "br"))
            }
            val t = createElement(doc, prefix, "t")
            t.setAttributeNS(XML_NS, "xml:space", "preserve")
            t.textContent = line
            run.appendChild(t)
        }
        paragraph.appendChild(run)
    }

    private fun rewriteDocumentXml(file: File, mutator: (Document, Element) -> Unit) {
        val tempFile = File(file.parentFile ?: file.absoluteFile.parentFile, "docx_tmp_${System.nanoTime()}.docx")
        var copiedSuccessfully = false
        try {
            ZipFile(file).use { zip ->
                val docEntry = findZipEntry(zip, DOCUMENT_ENTRY)
                    ?: throw IOException("word/document.xml bulunamadı.")
                val doc = zip.getInputStream(docEntry).use { input ->
                    createSecureDocumentBuilder().parse(input)
                }
                val body = findBodyElement(doc)
                    ?: throw IOException("<w:body> bulunamadı.")

                mutator(doc, body)
                val updatedBytes = serializeXml(doc)

                ZipOutputStream(FileOutputStream(tempFile)).use { zos ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (entry.name.equals(docEntry.name, ignoreCase = true)) {
                            writeZipEntry(zos, docEntry.name, updatedBytes)
                        } else {
                            val newEntry = ZipEntry(entry.name)
                            zos.putNextEntry(newEntry)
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

    private fun findBodyElement(doc: Document): Element? {
        val root = doc.documentElement ?: return null
        return directElementChildren(root).firstOrNull { localNameOf(it) == "body" }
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
        return doc.createElementNS(W_NS, qName)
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
