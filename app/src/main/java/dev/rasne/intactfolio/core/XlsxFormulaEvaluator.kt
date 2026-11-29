package dev.rasne.intactfolio.core

import dev.rasne.intactfolio.model.ExcelCell
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.round

/**
 * Çevrimdışı Excel formül değerlendiricisi.
 * SUM, AVERAGE/AVG, MIN, MAX, COUNT, ABS, ROUND, IF fonksiyonlarını;
 * hücre başvurularını (A1, $B$2), aralıkları (A1:B10), aritmetik ve karşılaştırma
 * operatörlerini ve döngüsel başvuru korumasını destekler.
 */
object XlsxFormulaEvaluator {

    private class FormulaErrorException(val code: String) : RuntimeException(code)

    fun evaluateSheet(cells: Map<Pair<Int, Int>, ExcelCell>): Map<Pair<Int, Int>, ExcelCell> {
        if (cells.values.none { it.formula != null }) return cells
        val mutable = cells.toMutableMap()
        val cache = mutableMapOf<Pair<Int, Int>, Any?>()
        for ((coord, cell) in cells) {
            val formula = cell.formula ?: continue
            val result = evaluateCell(coord, formula, cells, mutableSetOf(), cache)
            val hasValidCachedValue = cell.value.isNotBlank() &&
                !cell.value.startsWith("=") &&
                !cell.value.startsWith("#")
            if (result == "#NAME?" && hasValidCachedValue) {
                continue
            }
            val formatted = formatResult(result)
            val isNumeric = result is Double && !result.isNaN() && !result.isInfinite()
            mutable[coord] = cell.copy(value = formatted, isNumeric = isNumeric)
        }
        return mutable
    }

    fun evaluateFormula(
        formula: String,
        cells: Map<Pair<Int, Int>, ExcelCell>,
        visiting: MutableSet<Pair<Int, Int>> = mutableSetOf()
    ): Any? {
        val raw = formula.trim().removePrefix("=").trim()
        if (raw.isEmpty()) return ""
        return try {
            Parser(raw, cells, visiting, mutableMapOf()).parseFullExpression()
        } catch (e: FormulaErrorException) {
            e.code
        } catch (_: Exception) {
            "#ERR!"
        }
    }

    private fun evaluateCell(
        coord: Pair<Int, Int>,
        formula: String,
        cells: Map<Pair<Int, Int>, ExcelCell>,
        visiting: MutableSet<Pair<Int, Int>>,
        cache: MutableMap<Pair<Int, Int>, Any?>
    ): Any? {
        if (cache.containsKey(coord)) return cache[coord]
        if (!visiting.add(coord)) return "#CYCLE!"
        return try {
            val raw = formula.trim().removePrefix("=").trim()
            val result = Parser(raw, cells, visiting, cache).parseFullExpression()
            cache[coord] = result
            result
        } catch (e: FormulaErrorException) {
            e.code
        } catch (_: Exception) {
            "#ERR!"
        } finally {
            visiting.remove(coord)
        }
    }

    fun formatResult(value: Any?): String = when (value) {
        null -> ""
        is Boolean -> if (value) "TRUE" else "FALSE"
        is Double -> {
            if (value.isNaN() || value.isInfinite()) {
                "#ERR!"
            } else if (abs(value) < 1e15) {
                val longVal = value.toLong()
                if (abs(value - longVal.toDouble()) < 1e-9) {
                    longVal.toString()
                } else {
                    String.format(Locale.US, "%.4f", value)
                        .trimEnd('0')
                        .trimEnd('.')
                }
            } else {
                String.format(Locale.US, "%.4E", value)
            }
        }
        else -> value.toString()
    }

    private class Parser(
        private val input: String,
        private val cells: Map<Pair<Int, Int>, ExcelCell>,
        private val visiting: MutableSet<Pair<Int, Int>>,
        private val cache: MutableMap<Pair<Int, Int>, Any?>
    ) {
        private var pos = 0

        fun parseFullExpression(): Any? {
            val result = parseExpression()
            skipWhitespace()
            if (pos < input.length) throw FormulaErrorException("#ERR!")
            return result
        }

        fun parseExpression(): Any? = parseComparison()

        private fun parseComparison(): Any? {
            var left = parseAddSub()
            while (true) {
                skipWhitespace()
                val op = when {
                    peek("<>") -> "<>"
                    peek("!=") -> "!="
                    peek("<=") -> "<="
                    peek(">=") -> ">="
                    peek("==") -> "=="
                    peek("=") -> "="
                    peek("<") -> "<"
                    peek(">") -> ">"
                    else -> null
                } ?: break
                pos += op.length
                val right = parseAddSub()
                left = compareValues(left, right, op)
            }
            return left
        }

        private fun parseAddSub(): Any? {
            var left = parseMulDiv()
            while (true) {
                skipWhitespace()
                val op = when {
                    peek("+") -> '+'
                    peek("-") -> '-'
                    else -> null
                } ?: break
                pos++
                val right = parseMulDiv()
                val a = toNumber(left)
                val b = toNumber(right)
                left = if (op == '+') a + b else a - b
            }
            return left
        }

        private fun parseMulDiv(): Any? {
            var left = parseUnary()
            while (true) {
                skipWhitespace()
                val op = when {
                    peek("*") -> '*'
                    peek("/") -> '/'
                    else -> null
                } ?: break
                pos++
                val right = parseUnary()
                val a = toNumber(left)
                val b = toNumber(right)
                left = if (op == '*') {
                    a * b
                } else {
                    if (abs(b) < 1e-12) throw FormulaErrorException("#DIV/0!")
                    a / b
                }
            }
            return left
        }

        private fun parseUnary(): Any? {
            skipWhitespace()
            return when {
                peek("+") -> {
                    pos++
                    toNumber(parseUnary())
                }
                peek("-") -> {
                    pos++
                    -toNumber(parseUnary())
                }
                else -> parsePrimary()
            }
        }

        private fun parsePrimary(): Any? {
            skipWhitespace()
            if (pos >= input.length) throw FormulaErrorException("#ERR!")

            val ch = input[pos]
            if (ch == '(') {
                pos++
                val inside = parseExpression()
                skipWhitespace()
                if (!peek(")")) throw FormulaErrorException("#ERR!")
                pos++
                return inside
            }

            if (ch == '"') {
                return parseStringLiteral()
            }

            if (ch.isDigit() || ch == '.') {
                return parseNumberLiteral()
            }

            if (ch.isLetter() || ch == '$') {
                val tokenStart = pos
                while (pos < input.length && (input[pos].isLetterOrDigit() || input[pos] == '$' || input[pos] == '_')) {
                    pos++
                }
                val ident = input.substring(tokenStart, pos)
                skipWhitespace()

                // Function call?
                if (peek("(")) {
                    return parseFunctionCall(ident)
                }

                // Boolean literal?
                if (ident.equals("TRUE", ignoreCase = true)) return true
                if (ident.equals("FALSE", ignoreCase = true)) return false

                // Cell reference
                val coord = XlsxEngine.parseCellRef(ident) ?: throw FormulaErrorException("#NAME?")
                return resolveCellValue(coord)
            }

            throw FormulaErrorException("#ERR!")
        }

        private fun parseStringLiteral(): String {
            pos++ // skip opening quote
            val sb = StringBuilder()
            while (pos < input.length) {
                val c = input[pos++]
                if (c == '"') {
                    if (pos < input.length && input[pos] == '"') {
                        sb.append('"')
                        pos++
                    } else {
                        return sb.toString()
                    }
                } else {
                    sb.append(c)
                }
            }
            throw FormulaErrorException("#ERR!")
        }

        private fun parseNumberLiteral(): Double {
            val start = pos
            while (pos < input.length && (input[pos].isDigit() || input[pos] == '.')) {
                pos++
            }
            return input.substring(start, pos).toDoubleOrNull()
                ?: throw FormulaErrorException("#ERR!")
        }

        private fun parseFunctionCall(rawName: String): Any? {
            pos++ // consume '('
            val name = rawName.uppercase(Locale.US)
            val argSlices = splitArguments()

            return when (name) {
                "SUM" -> collectNumericArgs(argSlices).sum()
                "AVERAGE", "AVG" -> {
                    val nums = collectNumericArgs(argSlices)
                    if (nums.isEmpty()) throw FormulaErrorException("#DIV/0!")
                    nums.average()
                }
                "MIN" -> collectNumericArgs(argSlices).minOrNull() ?: 0.0
                "MAX" -> collectNumericArgs(argSlices).maxOrNull() ?: 0.0
                "COUNT" -> collectNumericArgs(argSlices).size.toDouble()
                "ABS" -> {
                    if (argSlices.size != 1) throw FormulaErrorException("#ERR!")
                    abs(toNumber(evalSubExpr(argSlices[0])))
                }
                "ROUND" -> {
                    if (argSlices.size !in 1..2) throw FormulaErrorException("#ERR!")
                    val number = toNumber(evalSubExpr(argSlices[0]))
                    val digits = if (argSlices.size == 2) toNumber(evalSubExpr(argSlices[1])).toInt() else 0
                    val factor = 10.0.pow(digits)
                    round(number * factor) / factor
                }
                "IF" -> {
                    if (argSlices.size !in 2..3) throw FormulaErrorException("#ERR!")
                    val condVal = evalSubExpr(argSlices[0])
                    val isTrue = when (condVal) {
                        is Boolean -> condVal
                        is Double -> abs(condVal) > 1e-12
                        is String -> condVal.equals("TRUE", ignoreCase = true)
                        else -> false
                    }
                    if (isTrue) {
                        evalSubExpr(argSlices[1])
                    } else if (argSlices.size == 3) {
                        evalSubExpr(argSlices[2])
                    } else {
                        false
                    }
                }
                else -> throw FormulaErrorException("#NAME?")
            }
        }

        private fun splitArguments(): List<String> {
            skipWhitespace()
            if (peek(")")) {
                pos++
                return emptyList()
            }
            val args = mutableListOf<String>()
            var depth = 0
            var inQuotes = false
            var argStart = pos
            while (pos < input.length) {
                val c = input[pos]
                if (c == '"') {
                    inQuotes = !inQuotes
                } else if (!inQuotes) {
                    when (c) {
                        '(' -> depth++
                        ')' -> {
                            if (depth == 0) {
                                args.add(input.substring(argStart, pos).trim())
                                pos++
                                return args
                            }
                            depth--
                        }
                        ',', ';' -> {
                            if (depth == 0) {
                                args.add(input.substring(argStart, pos).trim())
                                argStart = pos + 1
                            }
                        }
                    }
                }
                pos++
            }
            throw FormulaErrorException("#ERR!")
        }

        private fun evalSubExpr(expr: String): Any? {
            if (expr.isEmpty()) return ""
            return Parser(expr, cells, visiting, cache).parseFullExpression()
        }

        private fun collectNumericArgs(argSlices: List<String>): List<Double> {
            val numbers = mutableListOf<Double>()
            for (raw in argSlices) {
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) continue
                val colonIdx = trimmed.indexOf(':')
                if (colonIdx > 0 && !trimmed.contains('(')) {
                    val startCoord = XlsxEngine.parseCellRef(trimmed.substring(0, colonIdx))
                    val endCoord = XlsxEngine.parseCellRef(trimmed.substring(colonIdx + 1))
                    if (startCoord != null && endCoord != null) {
                        val rMin = minOf(startCoord.first, endCoord.first)
                        val rMax = maxOf(startCoord.first, endCoord.first)
                        val cMin = minOf(startCoord.second, endCoord.second)
                        val cMax = maxOf(startCoord.second, endCoord.second)
                        // Seyrek harita üzerinde yalnızca dolu hücreleri gez; A1:A1048576 gibi tam sütun aralıklarında donmayı önler.
                        val matchingCoords = cells.keys
                            .filter { (r, c) -> r in rMin..rMax && c in cMin..cMax }
                            .sortedWith(compareBy({ it.first }, { it.second }))
                        for (coord in matchingCoords) {
                            resolveRangeNumeric(coord)?.let { numbers.add(it) }
                        }
                        continue
                    }
                }

                val evaluated = evalSubExpr(trimmed)
                when (evaluated) {
                    is Double -> numbers.add(evaluated)
                    is String -> {
                        if (evaluated.startsWith("#")) throw FormulaErrorException(evaluated)
                        evaluated.toDoubleOrNull()?.let { numbers.add(it) }
                    }
                }
            }
            return numbers
        }

        private fun resolveRangeNumeric(coord: Pair<Int, Int>): Double? {
            if (visiting.contains(coord)) throw FormulaErrorException("#CYCLE!")
            val cell = cells[coord] ?: return null
            val cellFormula = cell.formula
            if (cellFormula != null) {
                val evaluated = evaluateCell(coord, cellFormula, cells, visiting, cache)
                if (evaluated is String && evaluated.startsWith("#")) {
                    throw FormulaErrorException(evaluated)
                }
                return when (evaluated) {
                    is Double -> evaluated
                    is String -> evaluated.toDoubleOrNull()
                    else -> null
                }
            }
            if (cell.value.isBlank()) return null
            return cell.value.toDoubleOrNull()
        }

        private fun resolveCellValue(coord: Pair<Int, Int>): Any {
            if (visiting.contains(coord)) throw FormulaErrorException("#CYCLE!")
            val cell = cells[coord] ?: return 0.0
            val cellFormula = cell.formula
            if (cellFormula != null) {
                val evaluated = evaluateCell(coord, cellFormula, cells, visiting, cache)
                if (evaluated is String && evaluated.startsWith("#")) {
                    throw FormulaErrorException(evaluated)
                }
                return evaluated ?: 0.0
            }
            if (cell.value.isEmpty()) return 0.0
            return cell.value.toDoubleOrNull() ?: cell.value
        }

        private fun toNumber(value: Any?): Double = when (value) {
            null -> 0.0
            is Double -> value
            is Boolean -> if (value) 1.0 else 0.0
            is String -> {
                if (value.isEmpty()) 0.0
                else if (value.startsWith("#")) throw FormulaErrorException(value)
                else value.toDoubleOrNull() ?: throw FormulaErrorException("#VALUE!")
            }
            else -> throw FormulaErrorException("#VALUE!")
        }

        private fun compareValues(left: Any?, right: Any?, op: String): Boolean {
            val leftNum = (left as? Double) ?: (left as? String)?.toDoubleOrNull()
            val rightNum = (right as? Double) ?: (right as? String)?.toDoubleOrNull()

            val cmp = if (leftNum != null && rightNum != null) {
                leftNum.compareTo(rightNum)
            } else {
                formatResult(left).compareTo(formatResult(right), ignoreCase = true)
            }

            return when (op) {
                "=", "==" -> cmp == 0
                "<>", "!=" -> cmp != 0
                "<" -> cmp < 0
                "<=" -> cmp <= 0
                ">" -> cmp > 0
                ">=" -> cmp >= 0
                else -> false
            }
        }

        private fun skipWhitespace() {
            while (pos < input.length && input[pos].isWhitespace()) pos++
        }

        private fun peek(token: String): Boolean =
            input.startsWith(token, startIndex = pos)
    }
}
