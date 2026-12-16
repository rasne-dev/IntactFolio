package dev.rasne.intactfolio.core

import dev.rasne.intactfolio.model.ExcelCellFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.zip.ZipFile

class XlsxFormattingTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val engine = XlsxEngine()

    @Test
    fun formatCell_onFileWithoutStyles_addsStylesPartAndAppliesFormat() {
        val file = tempFolder.newFile("blank.xlsx")
        engine.createBlankXlsx(file)

        engine.editCell(file, 0, 1, 0, "Başlık", ExcelCellFormat(isBold = true, isItalic = false, horizontalAlign = "center"))
            .getOrThrow()

        val cell = engine.parse(file).sheets[0].cells.getValue(1 to 0)
        assertEquals("Başlık", cell.value)
        assertTrue(cell.isBold)
        assertFalse(cell.isItalic)
        assertEquals("center", cell.horizontalAlign)

        ZipFile(file).use { zip ->
            assertTrue(zip.getEntry("xl/styles.xml") != null)
            val types = zip.getInputStream(zip.getEntry("[Content_Types].xml")).bufferedReader().readText()
            assertTrue(types.contains("/xl/styles.xml"))
            val rels = zip.getInputStream(zip.getEntry("xl/_rels/workbook.xml.rels")).bufferedReader().readText()
            assertTrue(rels.contains("styles.xml"))
        }
    }

    @Test
    fun valueEdit_keepsFormat_andClearingFormatReusesDefaultStyle() {
        val file = tempFolder.newFile("fmt.xlsx")
        engine.createBlankXlsx(file)
        engine.editCell(file, 0, 2, 1, "42", ExcelCellFormat(true, true, "right")).getOrThrow()

        engine.editCell(file, 0, 2, 1, "43", null).getOrThrow()
        var cell = engine.parse(file).sheets[0].cells.getValue(2 to 1)
        assertEquals("43", cell.value)
        assertTrue(cell.isBold && cell.isItalic)
        assertEquals("right", cell.horizontalAlign)

        engine.editCell(file, 0, 2, 1, null, ExcelCellFormat(false, false, null)).getOrThrow()
        cell = engine.parse(file).sheets[0].cells.getValue(2 to 1)
        assertFalse(cell.isBold || cell.isItalic)
        assertNull(cell.horizontalAlign)

        // Re-applying an identical format must not grow the style table.
        engine.editCell(file, 0, 2, 1, null, ExcelCellFormat(true, true, "right")).getOrThrow()
        val styles = ZipFile(file).use { zip ->
            zip.getInputStream(zip.getEntry("xl/styles.xml")).bufferedReader().readText()
        }
        assertEquals(2, Regex("<xf ").findAll(styles.substringAfter("<cellXfs")).count())
    }
}
