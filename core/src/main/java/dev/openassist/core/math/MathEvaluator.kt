package dev.openassist.core.math

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.acosh
import kotlin.math.asin
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.atanh
import kotlin.math.cbrt
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.tanh
import kotlin.math.truncate

class MathParseException(message: String) : Exception(message)

data class MathResult(
    val normalizedExpression: String,
    val value: Double,
    val formatted: String
)

/**
 * Dependency-free math expression evaluator.
 *
 * Supports arithmetic, implicit multiplication, constants (pi, e, tau, phi),
 * functions (sqrt, sin, cos, ln, log, min, max, ...), factorial, percent,
 * modulo, and common LaTeX-style notation such as \frac{a}{b}, \sqrt{x},
 * \pi, \cdot, \times, \div, and ^{...}.
 */
object MathEvaluator {
    fun evaluate(input: String): MathResult {
        val normalized = preprocess(input)
        if (normalized.isBlank()) throw MathParseException("Expression is empty")
        val tokens = tokenize(normalized)
        val parser = Parser(tokens)
        val value = parser.parse()
        if (value.isNaN() || value.isInfinite()) {
            throw MathParseException("Result is not a finite number")
        }
        return MathResult(
            normalizedExpression = normalized.trim(),
            value = value,
            formatted = formatNumber(value)
        )
    }

    fun formatNumber(value: Double): String {
        var v = value
        if (v == 0.0) v = 0.0 // normalize -0.0
        val rounded = try {
            BigDecimal.valueOf(v)
                .round(MathContext(12, RoundingMode.HALF_UP))
                .stripTrailingZeros()
        } catch (_: Exception) {
            return String.format(Locale.US, "%.12g", v)
        }
        if (rounded.compareTo(BigDecimal.ZERO) == 0) return "0"
        val scale = rounded.scale()
        return if (scale < -6 || scale > 12) rounded.toString() else rounded.toPlainString()
    }

    private fun preprocess(raw: String): String {
        var s = raw.trim()
        s = s.replace("−", "-").replace("–", "-").replace("—", "-")
        s = s.replace("×", "*").replace("·", "*").replace("⋅", "*")
        s = s.replace("÷", "/")
        s = s.replace("π", "pi").replace("τ", "tau").replace("φ", "phi")
        s = s.replace("√", "sqrt")
        s = s.replace("∞", "")
        s = s.replace("²", "^2").replace("³", "^3").replace("¹", "^1")
        s = s.replace(Regex("""[⁰⁴⁵⁶⁷⁸⁹]+""")) { match ->
            val digits = match.value.map { ch ->
                when (ch) {
                    '⁰' -> '0'
                    '⁴' -> '4'
                    '⁵' -> '5'
                    '⁶' -> '6'
                    '⁷' -> '7'
                    '⁸' -> '8'
                    '⁹' -> '9'
                    else -> '?'
                }
            }.joinToString("")
            "^($digits)"
        }
        s = s.replace("\\left", "").replace("\\right", "")
        s = s.replace("\\,", " ").replace("\\;", " ").replace("\\!", "")
        s = s.replace("\\quad", " ").replace("\\qquad", " ")
        s = s.replace("\\dfrac", "\\frac").replace("\\tfrac", "\\frac")
        s = s.replace("\\cdot", "*").replace("\\times", "*").replace("\\div", "/")
        s = s.replace("\\pi", "pi").replace("\\tau", "tau")
        s = s.replace("\\varphi", "phi").replace("\\phi", "phi")
        s = expandLatexCommands(s)
        s = s.replace(Regex("""\\([A-Za-z]+)""")) { match -> match.groupValues[1] }
        s = s.replace("{", "(").replace("}", ")")
        return s
    }

    private fun expandLatexCommands(input: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < input.length) {
            when {
                input.startsWith("\\frac", i) -> {
                    val (numerator, afterNum) = readGroup(input, i + 5)
                        ?: throw MathParseException("Invalid \\frac expression")
                    val (denominator, afterDen) = readGroup(input, afterNum)
                        ?: throw MathParseException("Invalid \\frac expression")
                    out.append("((")
                        .append(expandLatexCommands(numerator))
                        .append(")/(")
                        .append(expandLatexCommands(denominator))
                        .append("))")
                    i = afterDen
                }
                input.startsWith("\\sqrt", i) -> {
                    var idx = i + 5
                    while (idx < input.length && input[idx].isWhitespace()) idx++
                    var rootIndex: String? = null
                    if (idx < input.length && input[idx] == '[') {
                        val end = input.indexOf(']', idx + 1)
                        if (end < 0) throw MathParseException("Invalid \\sqrt root index")
                        rootIndex = input.substring(idx + 1, end)
                        idx = end + 1
                    }
                    while (idx < input.length && input[idx].isWhitespace()) idx++
                    val (argument, afterArg) = readGroup(input, idx)
                        ?: readSingleToken(input, idx)
                        ?: throw MathParseException("Invalid \\sqrt expression")
                    val inner = expandLatexCommands(argument)
                    if (rootIndex != null) {
                        out.append("((")
                            .append(inner)
                            .append(")^(1/(")
                            .append(expandLatexCommands(rootIndex))
                            .append(")))")
                    } else {
                        out.append("sqrt(").append(inner).append(")")
                    }
                    i = afterArg
                }
                else -> {
                    out.append(input[i])
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun readGroup(input: String, start: Int): Pair<String, Int>? {
        var idx = start
        while (idx < input.length && input[idx].isWhitespace()) idx++
        if (idx >= input.length) return null
        val open = input[idx]
        val close = when (open) {
            '{' -> '}'
            '(' -> ')'
            else -> return null
        }
        var depth = 0
        var i = idx
        while (i < input.length) {
            val c = input[i]
            if (c == open) depth++
            else if (c == close) {
                depth--
                if (depth == 0) {
                    return input.substring(idx + 1, i) to (i + 1)
                }
            }
            i++
        }
        return null
    }

    private fun readSingleToken(input: String, start: Int): Pair<String, Int>? {
        var idx = start
        while (idx < input.length && input[idx].isWhitespace()) idx++
        if (idx >= input.length) return null
        val c = input[idx]
        if (c.isDigit() || c == '.') {
            var end = idx
            while (end < input.length && (input[end].isDigit() || input[end] == '.')) end++
            return input.substring(idx, end) to end
        }
        if (c.isLetter()) {
            var end = idx
            while (end < input.length && input[end].isLetter()) end++
            return input.substring(idx, end) to end
        }
        return input.substring(idx, idx + 1) to (idx + 1)
    }

    private enum class Kind { NUMBER, IDENT, OP, LPAREN, RPAREN, COMMA, END }

    private data class Token(
        val kind: Kind,
        val text: String,
        val number: Double = 0.0
    )

    private fun tokenize(input: String): List<Token> {
        val tokens = mutableListOf<Token>()
        var i = 0
        while (i < input.length) {
            val c = input[i]
            when {
                c.isWhitespace() -> i++
                c.isDigit() || (c == '.' && i + 1 < input.length && input[i + 1].isDigit()) -> {
                    val start = i
                    while (i < input.length && input[i].isDigit()) i++
                    if (i < input.length && input[i] == '.') {
                        i++
                        while (i < input.length && input[i].isDigit()) i++
                    }
                    if (i < input.length && (input[i] == 'e' || input[i] == 'E')) {
                        var j = i + 1
                        if (j < input.length && (input[j] == '+' || input[j] == '-')) j++
                        val digitStart = j
                        while (j < input.length && input[j].isDigit()) j++
                        if (j > digitStart) i = j
                    }
                    val text = input.substring(start, i)
                    val number = text.toDoubleOrNull()
                        ?: throw MathParseException("Invalid number: $text")
                    tokens += Token(Kind.NUMBER, text, number)
                }
                c.isLetter() || c == '_' -> {
                    val start = i
                    while (i < input.length && (input[i].isLetterOrDigit() || input[i] == '_')) i++
                    tokens += Token(Kind.IDENT, input.substring(start, i))
                }
                c == '(' || c == '[' -> {
                    tokens += Token(Kind.LPAREN, "(")
                    i++
                }
                c == ')' || c == ']' -> {
                    tokens += Token(Kind.RPAREN, ")")
                    i++
                }
                c == ',' -> {
                    tokens += Token(Kind.COMMA, ",")
                    i++
                }
                c == '*' && i + 1 < input.length && input[i + 1] == '*' -> {
                    tokens += Token(Kind.OP, "^")
                    i += 2
                }
                c in "+-*/^%!" -> {
                    tokens += Token(Kind.OP, c.toString())
                    i++
                }
                else -> throw MathParseException("Unexpected character '$c'")
            }
        }
        tokens += Token(Kind.END, "")
        return tokens
    }

    private class Parser(private val tokens: List<Token>) {
        private var index = 0

        fun parse(): Double {
            if (peek().kind == Kind.END) throw MathParseException("Expression is empty")
            val value = parseExpression()
            if (peek().kind != Kind.END) {
                throw MathParseException("Unexpected token '${peek().text}'")
            }
            return value
        }

        private fun peek(offset: Int = 0): Token = tokens.getOrElse(index + offset) { tokens.last() }

        private fun advance(): Token = tokens[index++]

        private fun matchOp(op: String): Boolean {
            val token = peek()
            if (token.kind == Kind.OP && token.text == op) {
                index++
                return true
            }
            return false
        }

        private fun matchKind(kind: Kind): Boolean {
            if (peek().kind == kind) {
                index++
                return true
            }
            return false
        }

        private fun expect(kind: Kind, message: String) {
            if (!matchKind(kind)) throw MathParseException(message)
        }

        private fun parseExpression(): Double = parseAdditive()

        private fun parseAdditive(): Double {
            var value = parseMultiplicative()
            while (true) {
                when {
                    matchOp("+") -> value += parseMultiplicative()
                    matchOp("-") -> value -= parseMultiplicative()
                    else -> return value
                }
            }
        }

        private fun parseMultiplicative(): Double {
            var value = parseUnary()
            while (true) {
                val token = peek()
                when {
                    token.kind == Kind.OP && token.text == "*" -> {
                        index++
                        value *= parseUnary()
                    }
                    token.kind == Kind.OP && token.text == "/" -> {
                        index++
                        val divisor = parseUnary()
                        if (divisor == 0.0) throw MathParseException("Division by zero")
                        value /= divisor
                    }
                    token.kind == Kind.OP && token.text == "%" &&
                        startsOperand(peek(1)) -> {
                        index++
                        val divisor = parseUnary()
                        if (divisor == 0.0) throw MathParseException("Modulo by zero")
                        value %= divisor
                    }
                    token.kind == Kind.IDENT && token.text.equals("mod", ignoreCase = true) -> {
                        index++
                        val divisor = parseUnary()
                        if (divisor == 0.0) throw MathParseException("Modulo by zero")
                        value %= divisor
                    }
                    token.kind == Kind.IDENT || token.kind == Kind.LPAREN -> {
                        value *= parsePower()
                    }
                    else -> return value
                }
            }
        }

        private fun startsOperand(token: Token): Boolean =
            token.kind == Kind.NUMBER || token.kind == Kind.IDENT ||
                token.kind == Kind.LPAREN

        private fun parseUnary(): Double {
            if (matchOp("+")) return parseUnary()
            if (matchOp("-")) return -parseUnary()
            return parsePower()
        }

        private fun parsePower(): Double {
            val base = parsePostfix()
            if (matchOp("^")) {
                val exponent = parseUnary()
                val result = base.pow(exponent)
                if (result.isNaN()) throw MathParseException("Undefined exponentiation")
                return result
            }
            return base
        }

        private fun parsePostfix(): Double {
            var value = parsePrimary()
            while (true) {
                when {
                    matchOp("!") -> value = factorial(value)
                    peek().kind == Kind.OP && peek().text == "%" &&
                        !startsOperand(peek(1)) -> {
                        index++
                        value /= 100.0
                    }
                    else -> return value
                }
            }
        }

        private fun parsePrimary(): Double {
            val token = peek()
            return when (token.kind) {
                Kind.NUMBER -> {
                    index++
                    token.number
                }
                Kind.LPAREN -> {
                    index++
                    val value = parseExpression()
                    expect(Kind.RPAREN, "Missing closing parenthesis")
                    value
                }
                Kind.IDENT -> {
                    index++
                    val name = token.text.lowercase(Locale.US)
                    if (matchKind(Kind.LPAREN)) {
                        val args = mutableListOf<Double>()
                        if (!matchKind(Kind.RPAREN)) {
                            do {
                                args += parseExpression()
                            } while (matchKind(Kind.COMMA))
                            expect(Kind.RPAREN, "Missing closing parenthesis for $name")
                        }
                        callFunction(name, args)
                    } else {
                        val constant = CONSTANTS[name]
                        if (constant != null) {
                            constant
                        } else if (name in FUNCTIONS) {
                            // Allow prefix notation like "sqrt 9" or "\sqrt 9".
                            if (UNARY_FUNCTIONS.contains(name)) {
                                callFunction(name, listOf(parseUnary()))
                            } else {
                                throw MathParseException("Function '$name' requires parentheses")
                            }
                        } else {
                            throw MathParseException("Unknown symbol '$name'")
                        }
                    }
                }
                Kind.END -> throw MathParseException("Unexpected end of expression")
                else -> throw MathParseException("Unexpected token '${token.text}'")
            }
        }

        private fun factorial(value: Double): Double {
            if (value < 0 || abs(value - round(value)) > 1e-9) {
                throw MathParseException("Factorial requires a non-negative integer")
            }
            val n = value.toLong()
            if (n > 170) throw MathParseException("Factorial too large")
            var result = 1.0
            for (i in 2..n) result *= i.toDouble()
            return result
        }
    }

    private val CONSTANTS = mapOf(
        "pi" to PI,
        "e" to kotlin.math.E,
        "tau" to PI * 2.0,
        "phi" to (1.0 + sqrt(5.0)) / 2.0
    )

    private val FUNCTIONS = setOf(
        "sqrt", "cbrt", "abs", "round", "floor", "ceil", "trunc", "sign",
        "ln", "log", "log10", "log2", "exp",
        "sin", "cos", "tan", "asin", "acos", "atan", "atan2",
        "sinh", "cosh", "tanh", "asinh", "acosh", "atanh",
        "min", "max", "pow", "hypot", "fact", "mod", "gcd", "lcm",
        "deg", "rad"
    )

    private val UNARY_FUNCTIONS = setOf(
        "sqrt", "cbrt", "abs", "round", "floor", "ceil", "trunc", "sign",
        "ln", "log", "log10", "log2", "exp",
        "sin", "cos", "tan", "asin", "acos", "atan",
        "sinh", "cosh", "tanh", "asinh", "acosh", "atanh",
        "fact", "deg", "rad"
    )

    private fun callFunction(name: String, args: List<Double>): Double {
        fun requireArgs(count: Int) {
            if (args.size != count) {
                throw MathParseException("$name expects $count argument(s), got ${args.size}")
            }
        }
        fun atLeast(min: Int) {
            if (args.size < min) {
                throw MathParseException("$name expects at least $min argument(s)")
            }
        }
        return when (name) {
            "sqrt" -> {
                requireArgs(1)
                if (args[0] < 0) throw MathParseException("sqrt of negative number")
                sqrt(args[0])
            }
            "cbrt" -> { requireArgs(1); cbrt(args[0]) }
            "abs" -> { requireArgs(1); abs(args[0]) }
            "round" -> {
                if (args.size == 1) round(args[0])
                else if (args.size == 2) {
                    val factor = 10.0.pow(args[1])
                    round(args[0] * factor) / factor
                } else throw MathParseException("round expects 1 or 2 arguments")
            }
            "floor" -> { requireArgs(1); floor(args[0]) }
            "ceil" -> { requireArgs(1); ceil(args[0]) }
            "trunc" -> { requireArgs(1); truncate(args[0]) }
            "sign" -> { requireArgs(1); sign(args[0]) }
            "ln" -> {
                requireArgs(1)
                if (args[0] <= 0) throw MathParseException("ln domain error")
                ln(args[0])
            }
            "log" -> {
                if (args.size == 1) {
                    if (args[0] <= 0) throw MathParseException("log domain error")
                    log10(args[0])
                } else if (args.size == 2) {
                    if (args[0] <= 0 || args[1] <= 0 || args[1] == 1.0) {
                        throw MathParseException("log domain error")
                    }
                    ln(args[0]) / ln(args[1])
                } else throw MathParseException("log expects 1 or 2 arguments")
            }
            "log10" -> {
                requireArgs(1)
                if (args[0] <= 0) throw MathParseException("log10 domain error")
                log10(args[0])
            }
            "log2" -> {
                requireArgs(1)
                if (args[0] <= 0) throw MathParseException("log2 domain error")
                log2(args[0])
            }
            "exp" -> { requireArgs(1); exp(args[0]) }
            "sin" -> { requireArgs(1); sin(args[0]) }
            "cos" -> { requireArgs(1); cos(args[0]) }
            "tan" -> { requireArgs(1); tan(args[0]) }
            "asin" -> {
                requireArgs(1)
                if (args[0] < -1 || args[0] > 1) throw MathParseException("asin domain error")
                asin(args[0])
            }
            "acos" -> {
                requireArgs(1)
                if (args[0] < -1 || args[0] > 1) throw MathParseException("acos domain error")
                acos(args[0])
            }
            "atan" -> { requireArgs(1); atan(args[0]) }
            "atan2" -> { requireArgs(2); atan2(args[0], args[1]) }
            "sinh" -> { requireArgs(1); sinh(args[0]) }
            "cosh" -> { requireArgs(1); cosh(args[0]) }
            "tanh" -> { requireArgs(1); tanh(args[0]) }
            "asinh" -> { requireArgs(1); asinh(args[0]) }
            "acosh" -> {
                requireArgs(1)
                if (args[0] < 1) throw MathParseException("acosh domain error")
                acosh(args[0])
            }
            "atanh" -> {
                requireArgs(1)
                if (args[0] <= -1 || args[0] >= 1) throw MathParseException("atanh domain error")
                atanh(args[0])
            }
            "min" -> { atLeast(1); args.minOrNull()!! }
            "max" -> { atLeast(1); args.maxOrNull()!! }
            "pow" -> { requireArgs(2); args[0].pow(args[1]) }
            "hypot" -> { requireArgs(2); hypot(args[0], args[1]) }
            "fact" -> {
                requireArgs(1)
                val value = args[0]
                if (value < 0 || abs(value - round(value)) > 1e-9) {
                    throw MathParseException("fact requires a non-negative integer")
                }
                val n = value.toLong()
                if (n > 170) throw MathParseException("factorial too large")
                var result = 1.0
                for (i in 2..n) result *= i.toDouble()
                result
            }
            "mod" -> {
                requireArgs(2)
                if (args[1] == 0.0) throw MathParseException("Modulo by zero")
                args[0] % args[1]
            }
            "gcd" -> {
                requireArgs(2)
                gcd(args[0], args[1])
            }
            "lcm" -> {
                requireArgs(2)
                val a = integerArg(args[0], "lcm")
                val b = integerArg(args[1], "lcm")
                if (a == 0L || b == 0L) 0.0 else abs(a / gcd(a.toDouble(), b.toDouble()) * b).toDouble()
            }
            "deg" -> { requireArgs(1); Math.toDegrees(args[0]) }
            "rad" -> { requireArgs(1); Math.toRadians(args[0]) }
            else -> throw MathParseException("Unknown function '$name'")
        }
    }

    private fun integerArg(value: Double, name: String): Long {
        if (abs(value - round(value)) > 1e-9) {
            throw MathParseException("$name requires integer arguments")
        }
        return value.toLong()
    }

    private fun gcd(a: Double, b: Double): Double {
        var x = abs(integerArg(a, "gcd"))
        var y = abs(integerArg(b, "gcd"))
        while (y != 0L) {
            val t = x % y
            x = y
            y = t
        }
        return x.toDouble()
    }
}
