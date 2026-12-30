package com.xilon.jarvis

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

/** Safe pure-Kotlin recursive-descent arithmetic expression evaluator (no eval/DCL). */
object LocalCalculator {

    fun evaluate(expression: String): String {
        val cleaned = expression.trim()
            .replace(',', '.')
            .replace('×', '*')
            .replace('÷', '/')
            .replace('−', '-')
        require(cleaned.isNotEmpty() && cleaned.length <= 200) { "Expresie matematică invalidă." }
        val parser = Parser(cleaned)
        val result = parser.parseExpression()
        parser.skipSpaces()
        require(parser.isAtEnd()) { "Caracter neașteptat la poziția ${parser.pos + 1}." }
        require(result.isFinite()) { "Rezultat nedefinit (împărțire la zero sau depășire)." }
        return formatNumber(result)
    }

    private fun formatNumber(value: Double): String {
        val bd = BigDecimal.valueOf(value).setScale(8, RoundingMode.HALF_UP).stripTrailingZeros()
        return bd.toPlainString()
    }

    private class Parser(private val src: String) {
        var pos = 0

        fun isAtEnd(): Boolean = pos >= src.length

        fun skipSpaces() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        private fun consume(expected: Char): Boolean {
            skipSpaces()
            if (pos < src.length && src[pos] == expected) {
                pos++
                return true
            }
            return false
        }

        fun parseExpression(): Double {
            var x = parseTerm()
            while (true) {
                x = when {
                    consume('+') -> x + parseTerm()
                    consume('-') -> x - parseTerm()
                    else -> return x
                }
            }
        }

        private fun parseTerm(): Double {
            var x = parsePower()
            while (true) {
                x = when {
                    consume('*') -> x * parsePower()
                    consume('/') -> {
                        val d = parsePower()
                        require(d != 0.0) { "Împărțire la zero." }
                        x / d
                    }
                    else -> return x
                }
            }
        }

        private fun parsePower(): Double {
            var x = parseUnary()
            if (consume('^')) {
                x = x.pow(parsePower())
            }
            return x
        }

        private fun parseUnary(): Double {
            if (consume('+')) return parseUnary()
            if (consume('-')) return -parseUnary()
            return parsePostfix()
        }

        private fun parsePostfix(): Double {
            var x = parsePrimary()
            while (consume('%')) {
                x /= 100.0
            }
            return x
        }

        private fun parsePrimary(): Double {
            skipSpaces()
            if (consume('(')) {
                val x = parseExpression()
                require(consume(')')) { "Lipsește paranteza de închidere ')'." }
                return x
            }
            val start = pos
            if (pos < src.length && (src[pos].isDigit() || src[pos] == '.')) {
                while (pos < src.length && (src[pos].isDigit() || src[pos] == '.')) pos++
                return src.substring(start, pos).toDoubleOrNull()
                    ?: throw IllegalArgumentException("Număr invalid.")
            }
            if (pos < src.length && src[pos].isLetter()) {
                while (pos < src.length && src[pos].isLetter()) pos++
                return when (val ident = src.substring(start, pos).lowercase()) {
                    "pi" -> Math.PI
                    "e" -> Math.E
                    "sqrt" -> {
                        require(consume('(')) { "Folosește sqrt(x)." }
                        val v = parseExpression()
                        require(consume(')')) { "Lipsește ')' după sqrt." }
                        require(v >= 0.0) { "Radical dintr-un număr negativ." }
                        sqrt(v)
                    }
                    "abs" -> {
                        require(consume('(')) { "Folosește abs(x)." }
                        val v = parseExpression()
                        require(consume(')')) { "Lipsește ')' după abs." }
                        abs(v)
                    }
                    else -> throw IllegalArgumentException("Funcție necunoscută: $ident")
                }
            }
            throw IllegalArgumentException("Expresie incompletă la poziția ${pos + 1}.")
        }
    }
}
