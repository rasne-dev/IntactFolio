package dev.rasne.intactfolio.core

import dev.rasne.intactfolio.model.ExcelCell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class XlsxFormulaEvaluatorTest {

    private fun cell(row: Int, col: Int, value: String, formula: String? = null): Pair<Pair<Int, Int>, ExcelCell> {
        val isNum = formula == null && value.toDoubleOrNull() != null
        return (row to col) to ExcelCell(
            row = row,
            col = col,
            ref = XlsxEngine.makeCellRef(row, col),
            value = value,
            formula = formula,
            isNumeric = isNum
        )
    }

    @Test
    fun evaluateSheet_handlesAggregateFunctionsAndIgnoresBlankCellsInRange() {
        val sheet = mapOf(
            cell(1, 0, "10"),
            cell(2, 0, "20"),
            cell(4, 0, "30"), // row 3 is intentionally blank
            cell(5, 0, "", "SUM(A1:A4)"),
            cell(6, 0, "", "AVERAGE(A1:A4)"),
            cell(7, 0, "", "MIN(A1:A4)"),
            cell(8, 0, "", "MAX(A1:A4)"),
            cell(9, 0, "", "COUNT(A1:A4)")
        )

        val evaluated = XlsxFormulaEvaluator.evaluateSheet(sheet)
        assertEquals("60", evaluated[5 to 0]?.value)
        assertEquals("20", evaluated[6 to 0]?.value)
        assertEquals("10", evaluated[7 to 0]?.value)
        assertEquals("30", evaluated[8 to 0]?.value)
        assertEquals("3", evaluated[9 to 0]?.value)
        assertTrue(evaluated[5 to 0]?.isNumeric == true)
    }

    @Test
    fun evaluateSheet_handlesArithmeticParenthesesAndIfWithSemicolons() {
        val sheet = mapOf(
            cell(1, 0, "100"),
            cell(1, 1, "25"),
            cell(2, 0, "", "(A1 + B1) * 2 / 5"),
            cell(2, 1, "", "IF(A1>=100; \"Başarılı\"; \"Beklemede\")"),
            cell(3, 0, "", "IF(B1>50, 1, 0)")
        )

        val evaluated = XlsxFormulaEvaluator.evaluateSheet(sheet)
        assertEquals("50", evaluated[2 to 0]?.value)
        assertEquals("Başarılı", evaluated[2 to 1]?.value)
        assertEquals("0", evaluated[3 to 0]?.value)
    }

    @Test
    fun evaluateSheet_handlesDivisionByZeroAndCircularReferencesSafely() {
        val sheet = mapOf(
            cell(1, 0, "10"),
            cell(1, 1, "0"),
            cell(2, 0, "", "A1/B1"),
            cell(3, 0, "", "B3+1"),
            cell(3, 1, "", "A3+1")
        )

        val evaluated = XlsxFormulaEvaluator.evaluateSheet(sheet)
        assertEquals("#DIV/0!", evaluated[2 to 0]?.value)
        assertEquals("#CYCLE!", evaluated[3 to 0]?.value)
        assertEquals("#CYCLE!", evaluated[3 to 1]?.value)
    }

    @Test
    fun evaluateSheet_handlesHugeSparseRangeWithoutFreezing() {
        val sheet = mapOf(
            cell(1, 0, "10"),
            cell(2, 0, "20"),
            cell(50, 0, "30"),
            cell(1, 1, "", "SUM(A1:A1048576)"),
            cell(2, 1, "", "AVERAGE(A1:A100000)"),
            cell(1, 26, "", "SUM(A1:A100000)")
        )

        val evaluated = XlsxFormulaEvaluator.evaluateSheet(sheet)
        assertEquals("60", evaluated[1 to 1]?.value)
        assertEquals("20", evaluated[2 to 1]?.value)
        assertEquals("60", evaluated[1 to 26]?.value)
    }

    @Test
    fun evaluateSheet_preservesCachedValueForUnsupportedFormulaAndRejectsTrailingGarbage() {
        val sheet = mapOf(
            cell(1, 0, "10"),
            cell(2, 0, "1500", "VLOOKUP(A1,B1:C10,2,FALSE)"),
            cell(3, 0, "", "UNKNOWNFUNC(1)"),
            cell(4, 0, "", "1 + 2 foo")
        )

        val evaluated = XlsxFormulaEvaluator.evaluateSheet(sheet)
        assertEquals("1500", evaluated[2 to 0]?.value)
        assertEquals("#NAME?", evaluated[3 to 0]?.value)
        assertEquals("#ERR!", evaluated[4 to 0]?.value)
    }
}
