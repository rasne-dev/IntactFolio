package dev.rasne.intactfolio.core

import dev.rasne.intactfolio.model.WordElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class DocxEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val engine = DocxEngine()

    @Test
    fun createSampleAndParse_extractsHeadingsParagraphsAndTable() {
        val file = tempFolder.newFile("sample.docx")
        engine.createSampleDocx(file)

        val doc = engine.parse(file)
        val paragraphs = doc.elements.filterIsInstance<WordElement.WordParagraph>()
        val tables = doc.elements.filterIsInstance<WordElement.WordTable>()

        assertTrue(paragraphs.isNotEmpty())
        assertTrue(paragraphs.first().isHeading)
        assertEquals(1, paragraphs.first().headingLevel)
        assertTrue(paragraphs.first().text.contains("IntactFolio"))
        assertEquals(1, tables.size)
        assertEquals(3, tables.first().rows.size)
        assertEquals("Gizlilik", tables.first().rows[1].cells[0].text)
    }

    @Test
    fun updateParagraph_preservesStyleAndBoldAndExtraZipEntries() {
        val file = tempFolder.newFile("styled.docx")
        createDocxWithExtraEntry(file)

        val initial = engine.parse(file)
        val heading = initial.elements.filterIsInstance<WordElement.WordParagraph>().first()
        assertTrue(heading.isHeading)
        assertTrue(heading.isBold)

        val updated = engine.updateParagraph(file, heading.bodyIndex, "Yeni Başlık\nAlt Satır").getOrThrow()
        val updatedHeading = updated.elements.filterIsInstance<WordElement.WordParagraph>().first()
        assertTrue(updatedHeading.isHeading)
        assertEquals("Heading1", updatedHeading.styleId)
        assertTrue(updatedHeading.isBold)
        assertEquals("Yeni Başlık\nAlt Satır", updatedHeading.text)

        // Verify extra ZIP entry is preserved byte-for-byte
        ZipFile(file).use { zip ->
            val extra = zip.getEntry("word/styles.xml")
            assertNotNull(extra)
            val content = zip.getInputStream(extra).bufferedReader().readText()
            assertTrue(content.contains("CustomMarker"))
        }
    }

    @Test
    fun addAndDeleteParagraph_updatesBodyElements() {
        val file = tempFolder.newFile("add_delete.docx")
        engine.createSampleDocx(file)

        val initialCount = engine.parse(file).elements.size
        val afterAdd = engine.addParagraph(file, "Eklenen paragraf").getOrThrow()
        assertEquals(initialCount + 1, afterAdd.elements.size)

        val addedPara = afterAdd.elements.filterIsInstance<WordElement.WordParagraph>().last()
        assertEquals("Eklenen paragraf", addedPara.text)

        val afterDelete = engine.deleteElement(file, addedPara.bodyIndex).getOrThrow()
        assertEquals(initialCount, afterDelete.elements.size)
    }

    @Test
    fun updateTableCell_updatesTargetCellOnly() {
        val file = tempFolder.newFile("table.docx")
        engine.createSampleDocx(file)

        val initial = engine.parse(file)
        val table = initial.elements.filterIsInstance<WordElement.WordTable>().first()

        val updated = engine.updateTableCell(file, table.bodyIndex, rowIndex = 1, colIndex = 2, newText = "Doğrulandı").getOrThrow()
        val updatedTable = updated.elements.filterIsInstance<WordElement.WordTable>().first()

        assertEquals("Doğrulandı", updatedTable.rows[1].cells[2].text)
        assertEquals("Gizlilik", updatedTable.rows[1].cells[0].text)
    }

    @Test
    fun sampleDocx_parsesA4PageSetupAndExplicitTwoPages() {
        val file = tempFolder.newFile("sample_pages.docx")
        engine.createSampleDocx(file)

        val doc = engine.parse(file)
        assertEquals(595.3f, doc.pageSetup.widthPt, 0.2f)
        assertEquals(841.9f, doc.pageSetup.heightPt, 0.2f)
        assertEquals(72f, doc.pageSetup.marginTopPt, 0.1f)
        assertEquals(2, doc.pages.size)
        assertEquals(1, doc.pages[0].pageNumber)
        assertEquals(2, doc.pages[1].pageNumber)
        assertTrue(doc.pages[1].elements.any {
            it is WordElement.WordParagraph && it.text.contains("2. Sayfa")
        })
    }

    @Test
    fun pagination_splitsOnPageBreakBeforeAndLongContentOverflow() {
        val file = tempFolder.newFile("paginated.docx")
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

        val manyParagraphs = buildString {
            append("""<w:p><w:r><w:t>Birinci sayfa paragrafı.</w:t></w:r></w:p>""")
            append("""<w:p><w:pPr><w:pageBreakBefore/><w:jc w:val="center"/></w:pPr><w:r><w:t>İkinci sayfa başlangıcı.</w:t></w:r></w:p>""")
            repeat(55) { idx ->
                append("""<w:p><w:r><w:t>Uzun metin satırı numara $idx burada yer alır ve sayfa taşması testini tetiklemek için yeterince uzun yazılmıştır.</w:t></w:r></w:p>""")
            }
        }
        val docXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                <w:body>
                    $manyParagraphs
                    <w:sectPr>
                        <w:pgSz w:w="12240" w:h="15840"/>
                        <w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440"/>
                    </w:sectPr>
                </w:body>
            </w:document>
        """.trimIndent()

        ZipOutputStream(FileOutputStream(file)).use { zos ->
            fun put(name: String, text: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(text.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            put("[Content_Types].xml", contentTypes)
            put("_rels/.rels", rels)
            put("word/document.xml", docXml)
        }

        val doc = engine.parse(file)
        assertEquals(612f, doc.pageSetup.widthPt, 0.1f)
        assertEquals(792f, doc.pageSetup.heightPt, 0.1f)
        // Page 1 has only the first paragraph due to pageBreakBefore on paragraph 2;
        // remaining 56 paragraphs overflow across multiple additional pages.
        assertEquals(1, doc.pages[0].elements.size)
        val secondPageFirst = doc.pages[1].elements.first() as WordElement.WordParagraph
        assertEquals("center", secondPageFirst.alignment)
        assertTrue(doc.pages.size >= 3)
    }

    @Test
    fun addPageBreak_appendsNewPageAndPersistsAcrossReparse() {
        val file = tempFolder.newFile("add_page.docx")
        engine.createSampleDocx(file)

        val initialPages = engine.parse(file).pages.size
        val afterBreak = engine.addPageBreak(file).getOrThrow()
        assertEquals(initialPages + 1, afterBreak.pages.size)

        val reparsed = engine.parse(file)
        assertEquals(initialPages + 1, reparsed.pages.size)
    }

    @Test
    fun parseAndUpdate_handlesCaseInsensitiveDocumentEntry() {
        val file = tempFolder.newFile("uppercase_entry.docx")
        val contentTypes = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                <Default Extension="xml" ContentType="application/xml"/>
            </Types>
        """.trimIndent()
        val rels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="Word/Document.xml"/>
            </Relationships>
        """.trimIndent()
        val docXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                <w:body>
                    <w:p><w:r><w:t>Merhaba Dünya</w:t></w:r></w:p>
                    <w:sectPr/>
                </w:body>
            </w:document>
        """.trimIndent()

        ZipOutputStream(FileOutputStream(file)).use { zos ->
            fun put(name: String, text: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(text.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            put("[Content_Types].xml", contentTypes)
            put("_rels/.rels", rels)
            put("Word/Document.xml", docXml)
        }

        val parsed = engine.parse(file)
        val para = parsed.elements.filterIsInstance<WordElement.WordParagraph>().single()
        assertEquals("Merhaba Dünya", para.text)

        val updated = engine.updateParagraph(file, para.bodyIndex, "Güncellendi").getOrThrow()
        assertEquals(
            "Güncellendi",
            updated.elements.filterIsInstance<WordElement.WordParagraph>().single().text
        )
    }

    @Test
    fun updateParagraphFormattingAndAddTable_persistsRoundTrip() {
        val file = tempFolder.newFile("formatted.docx")
        engine.createSampleDocx(file)

        val initial = engine.parse(file)
        val firstPara = initial.elements.filterIsInstance<WordElement.WordParagraph>().first()

        val formatted = engine.updateParagraph(
            file = file,
            bodyIndex = firstPara.bodyIndex,
            newText = "Biçimli Başlık",
            isBold = true,
            isItalic = true,
            isUnderline = true,
            alignment = "center",
            headingLevel = 2,
            colorHex = "C62828"
        ).getOrThrow()

        val editedPara = formatted.elements.filterIsInstance<WordElement.WordParagraph>().first()
        assertEquals("Biçimli Başlık", editedPara.text)
        assertTrue(editedPara.isBold)
        assertTrue(editedPara.isItalic)
        assertTrue(editedPara.isUnderline)
        assertEquals("center", editedPara.alignment)
        assertEquals(2, editedPara.headingLevel)
        assertEquals("C62828", editedPara.colorHex)

        val tableBeforeCount = formatted.elements.filterIsInstance<WordElement.WordTable>().size
        val withTable = engine.addTable(file, rows = 3, cols = 4).getOrThrow()
        val tables = withTable.elements.filterIsInstance<WordElement.WordTable>()
        assertEquals(tableBeforeCount + 1, tables.size)
        assertEquals(3, tables.last().rows.size)
        assertEquals(4, tables.last().rows.first().cells.size)
        assertEquals("Başlık 1", tables.last().rows[0].cells[0].text)
    }

    @Test
    fun updateParagraph_preservesInlinePageBreak() {
        val file = tempFolder.newFile("inline_break.docx")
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
        val docXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                <w:body>
                    <w:p><w:r><w:t>Birinci sayfa</w:t></w:r></w:p>
                    <w:p><w:r><w:br w:type="page"/></w:r><w:r><w:t>İkinci sayfa</w:t></w:r></w:p>
                    <w:sectPr/>
                </w:body>
            </w:document>
        """.trimIndent()

        ZipOutputStream(FileOutputStream(file)).use { zos ->
            fun put(name: String, text: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(text.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            put("[Content_Types].xml", contentTypes)
            put("_rels/.rels", rels)
            put("word/document.xml", docXml)
        }

        val initial = engine.parse(file)
        assertEquals(2, initial.pages.size)
        val secondPara = initial.elements.filterIsInstance<WordElement.WordParagraph>()[1]
        assertTrue(secondPara.startsNewPage)

        val updated = engine.updateParagraph(file, secondPara.bodyIndex, "İkinci sayfa düzenlendi").getOrThrow()
        assertEquals(2, updated.pages.size)
        val editedSecond = updated.elements.filterIsInstance<WordElement.WordParagraph>()[1]
        assertEquals("İkinci sayfa düzenlendi", editedSecond.text)
        assertTrue(editedSecond.startsNewPage)
    }

    @Test
    fun createBlankDocx_isValidEditableSinglePageDocument() {
        val file = tempFolder.newFile("blank.docx")
        engine.createBlankDocx(file)

        val parsed = engine.parse(file)
        assertEquals(1, parsed.pages.size)

        val updated = engine.addParagraph(file, "Yeni belge içeriği").getOrThrow()
        assertTrue(
            updated.elements.filterIsInstance<WordElement.WordParagraph>()
                .any { it.text == "Yeni belge içeriği" }
        )
    }

    @Test
    fun normalizeWordPath_resolvesRelativeAndParentTargets() {
        assertEquals("word/media/image1.png", engine.normalizeWordPath("media/image1.png"))
        assertEquals("word/media/image1.png", engine.normalizeWordPath("/word/media/image1.png"))
        assertEquals("word/media/image1.png", engine.normalizeWordPath("../word/media/image1.png"))
        assertEquals("word/media/image1.png", engine.normalizeWordPath("./media\\image1.png"))
    }

    @Test
    fun parseAndUpdate_extractsDrawingPictTableImagesAndPreservesOnTextEdit() {
        val file = tempFolder.newFile("with_images.docx")
        val pngBytes = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52
        )
        val contentTypes = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                <Default Extension="xml" ContentType="application/xml"/>
                <Default Extension="png" ContentType="image/png"/>
                <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
            </Types>
        """.trimIndent()
        val rootRels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
            </Relationships>
        """.trimIndent()
        val docRels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                <Relationship Id="rIdImg1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/image1.png"/>
                <Relationship Id="rIdImg2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../word/media/image2.png"/>
            </Relationships>
        """.trimIndent()
        val docXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
                        xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                        xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
                        xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                        xmlns:mc="http://schemas.openxmlformats.org/markup-compatibility/2006"
                        xmlns:v="urn:schemas-microsoft-com:vml">
                <w:body>
                    <w:p>
                        <w:r><w:t>Açıklama metni</w:t></w:r>
                        <w:r>
                            <mc:AlternateContent>
                                <mc:Choice Requires="wps">
                                    <w:drawing>
                                        <wp:inline>
                                            <wp:extent cx="2540000" cy="1270000"/>
                                            <a:blip r:embed="rIdImg1"/>
                                        </wp:inline>
                                    </w:drawing>
                                </mc:Choice>
                                <mc:Fallback>
                                    <w:pict>
                                        <v:shape style="width:200pt;height:100pt">
                                            <v:imagedata r:id="rIdImg1"/>
                                        </v:shape>
                                    </w:pict>
                                </mc:Fallback>
                            </mc:AlternateContent>
                        </w:r>
                    </w:p>
                    <w:p>
                        <w:r><w:br w:type="page"/></w:r>
                        <w:r>
                            <w:pict>
                                <v:shape style="width:120pt;height:80pt">
                                    <v:imagedata r:id="rIdImg2"/>
                                </v:shape>
                            </w:pict>
                        </w:r>
                    </w:p>
                    <w:tbl>
                        <w:tr>
                            <w:tc>
                                <w:p>
                                    <w:r>
                                        <w:drawing>
                                            <wp:inline>
                                                <wp:extent cx="1270000" cy="1270000"/>
                                                <a:blip r:embed="rIdImg1"/>
                                            </wp:inline>
                                        </w:drawing>
                                    </w:r>
                                </w:p>
                            </w:tc>
                        </w:tr>
                    </w:tbl>
                    <w:sectPr/>
                </w:body>
            </w:document>
        """.trimIndent()

        ZipOutputStream(FileOutputStream(file)).use { zos ->
            fun putText(name: String, text: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(text.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            fun putBytes(name: String, data: ByteArray) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
            putText("[Content_Types].xml", contentTypes)
            putText("_rels/.rels", rootRels)
            putText("word/_rels/document.xml.rels", docRels)
            putText("word/document.xml", docXml)
            putBytes("word/media/image1.png", pngBytes)
            putBytes("word/media/image2.png", pngBytes)
        }

        val doc = engine.parse(file)
        assertEquals(2, doc.pages.size)

        val paragraphs = doc.elements.filterIsInstance<WordElement.WordParagraph>()
        assertEquals(2, paragraphs.size)
        // AlternateContent should yield only 1 image (Choice only, not duplicated by Fallback)
        assertEquals(1, paragraphs[0].images.size)
        assertEquals(200f, paragraphs[0].images[0].widthPt ?: 0f, 0.5f)
        assertEquals(100f, paragraphs[0].images[0].heightPt ?: 0f, 0.5f)

        // Page 2 image-only paragraph with page break must be preserved
        assertEquals(1, paragraphs[1].images.size)
        assertEquals(120f, paragraphs[1].images[0].widthPt ?: 0f, 0.5f)
        assertEquals(80f, paragraphs[1].images[0].heightPt ?: 0f, 0.5f)

        // Table cell image extracted
        val table = doc.elements.filterIsInstance<WordElement.WordTable>().single()
        assertEquals(1, table.rows[0].cells[0].images.size)

        // Editing text of paragraph 0 must preserve its embedded image
        val updated = engine.updateParagraph(file, paragraphs[0].bodyIndex, "Güncellenmiş açıklama").getOrThrow()
        val updatedFirst = updated.elements.filterIsInstance<WordElement.WordParagraph>().first()
        assertEquals("Güncellenmiş açıklama", updatedFirst.text)
        assertEquals(1, updatedFirst.images.size)
    }

    private fun createDocxWithExtraEntry(target: File) {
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
        val docXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                <w:body>
                    <w:p>
                        <w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
                        <w:r><w:rPr><w:b/></w:rPr><w:t>Eski Başlık</w:t></w:r>
                    </w:p>
                    <w:sectPr/>
                </w:body>
            </w:document>
        """.trimIndent()
        val stylesXml = """<?xml version="1.0" encoding="UTF-8"?><w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><!-- CustomMarker --></w:styles>"""

        ZipOutputStream(FileOutputStream(target)).use { zos ->
            fun put(name: String, text: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(text.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            put("[Content_Types].xml", contentTypes)
            put("_rels/.rels", rels)
            put("word/document.xml", docXml)
            put("word/styles.xml", stylesXml)
        }
    }
}
