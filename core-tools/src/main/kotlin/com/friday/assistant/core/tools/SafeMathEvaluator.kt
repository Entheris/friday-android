package com.friday.assistant.core.tools

/**
 * Pure Kotlin recursive-descent arithmetic evaluator supporting +, -, *, /, unary minus, and parentheses.
 */
object SafeMathEvaluator {
    fun evaluate(expression: String): Result<Double> = runCatching {
        val parser = Parser(expression.replace(" ", ""))
        val value = parser.parseExpression()
        if (!parser.isAtEnd()) {
            throw IllegalArgumentException("Unexpected character '${parser.peek()}' at position ${parser.pos}")
        }
        if (value.isNaN() || value.isInfinite()) {
            throw ArithmeticException("Result is undefined (division by zero or overflow)")
        }
        value
    }

    private class Parser(private val src: String) {
        var pos: Int = 0

        fun isAtEnd(): Boolean = pos >= src.length
        fun peek(): Char = src[pos]

        fun parseExpression(): Double {
            var left = parseTerm()
            while (!isAtEnd()) {
                when (peek()) {
                    '+' -> { pos++; left += parseTerm() }
                    '-' -> { pos++; left -= parseTerm() }
                    else -> break
                }
            }
            return left
        }

        private fun parseTerm(): Double {
            var left = parseFactor()
            while (!isAtEnd()) {
                when (peek()) {
                    '*' -> { pos++; left *= parseFactor() }
                    '/' -> {
                        pos++
                        val divisor = parseFactor()
                        if (divisor == 0.0) throw ArithmeticException("Division by zero")
                        left /= divisor
                    }
                    else -> break
                }
            }
            return left
        }

        private fun parseFactor(): Double {
            if (isAtEnd()) throw IllegalArgumentException("Unexpected end of expression")
            return when (peek()) {
                '+' -> { pos++; parseFactor() }
                '-' -> { pos++; -parseFactor() }
                '(' -> {
                    pos++
                    val value = parseExpression()
                    if (isAtEnd() || peek() != ')') throw IllegalArgumentException("Missing closing parenthesis")
                    pos++
                    value
                }
                else -> parseNumber()
            }
        }

        private fun parseNumber(): Double {
            val start = pos
            var seenDot = false
            while (!isAtEnd()) {
                val c = peek()
                if (c.isDigit()) {
                    pos++
                } else if (c == '.' && !seenDot) {
                    seenDot = true
                    pos++
                } else {
                    break
                }
            }
            if (start == pos) throw IllegalArgumentException("Expected number at position $pos")
            return src.substring(start, pos).toDouble()
        }
    }
}
