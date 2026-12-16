package dev.rasne.intactfolio.core

import dev.rasne.intactfolio.model.WordElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class DocxFormattingTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val engine = DocxEngine()

    @Test
    fun alignmentOnlyChange_keepsMixedRunFormatting() {
        val file = tempFolder.newFile("mixed.docx")
        createMixedRunDocx(file)
        val para = engine.parse(file).elements.filterIsInstance<WordElement.WordParagraph>().first()

        engine.updateParagraph(file, para.bodyIndex, para.text, alignment = "center").getOrThrow()

        val xml = documentXml(file)
        assertTrue(xml.contains("w:jc w:val=\"center\""))
        assertEquals(2, Regex("<w:r>").findAll(xml).count())
        assertEquals(1, Regex("<w:b/>").findAll(xml).count())
        assertTrue(xml.contains("Kalın"))
    }

    @Test
    fun boldToggleWithSameText_appliesToEveryRunWithoutMerging() {
        val file = tempFolder.newFile("bold.docx")
        createMixedRunDocx(file)
        val para = engine.parse(file).elements.filterIsInstance<WordElement.WordParagraph>().first()

        engine.updateParagraph(file, para.bodyIndex, para.text, isBold = true).getOrThrow()

        val xml = documentXml(file)
        assertEquals(2, Regex("<w:r>").findAll(xml).count())
        assertEquals(2, Regex("<w:b/>").findAll(xml).count())
    }

    private fun documentXml(file: File): String = ZipFile(file).use { zip ->
        zip.getInputStream(zip.getEntry("word/document.xml")).bufferedReader().readText()
    }

    private fun createMixedRunDocx(target: File) {
        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>"""
        val rels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>"""
        val docXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t xml:space="preserve">Normal </w:t></w:r><w:r><w:rPr><w:b/></w:rPr><w:t>Kalın</w:t></w:r></w:p><w:sectPr/></w:body></w:document>"""
        ZipOutputStream(FileOutputStream(target)).use { zos ->
            fun put(name: String, text: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(text.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            put("[Content_Types].xml", contentTypes)
            put("_rels/.rels", rels)
            put("word/document.xml", docXml)
        }
    }
}
