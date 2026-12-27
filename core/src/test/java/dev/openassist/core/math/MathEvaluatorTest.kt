package dev.openassist.core.math

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MathEvaluatorTest {
    private fun eval(expr: String): String = MathEvaluator.evaluate(expr).formatted

    @Test
    fun arithmeticAndOperatorPrecedence() {
        assertEquals("14", eval("2 + 3 * 4"))
        assertEquals("20", eval("(2 + 3) * 4"))
        assertEquals("512", eval("2^3^2"))
        assertEquals("-4", eval("-2^2"))
        assertEquals("14", eval("2(3+4)"))
        assertEquals("16", eval("2**4"))
        assertEquals("1", eval("10 % 3"))
        assertEquals("1", eval("10 mod 3"))
        assertEquals("0.5", eval("50%"))
        assertEquals("100", eval("50% * 200"))
    }

    @Test
    fun constantsAndFunctions() {
        assertEquals("4", eval("sqrt(16)"))
        assertEquals("3", eval("sqrt(9) + 0"))
        assertEquals("120", eval("5!"))
        assertEquals("1", eval("sin(pi/2)"))
        assertEquals("2", eval("log(100)"))
        assertEquals("1", eval("ln(e)"))
        assertEquals("3", eval("cbrt(27)"))
        assertEquals("7", eval("max(3, 7, 5)"))
        assertEquals("6", eval("gcd(12, 18)"))
        assertEquals("36", eval("lcm(12, 18)"))
        assertEquals("2", eval("round(1.6)"))
        assertEquals("0.3", eval("0.1+0.2"))
    }

    @Test
    fun latexNotation() {
        assertEquals("0.75", eval("""\frac{1}{2} + \frac{1}{4}"""))
        assertEquals("3", eval("""\sqrt{9}"""))
        assertEquals("3", eval("""\sqrt[3]{27}"""))
        assertEquals("14", eval("""2 \cdot (3 + 4)"""))
        assertEquals("10", eval("""\frac{20}{2}"""))
        assertEquals("2", eval("""\sqrt{4}"""))
        assertEquals("6.28318530718", eval("""2\pi""").take(13))
    }

    @Test
    fun errorsAreReported() {
        for (expr in listOf("1/0", "sqrt(-1)", "foo(2)", "2 +", "(2+3", "")) {
            try {
                MathEvaluator.evaluate(expr)
                fail("Expected failure for '$expr'")
            } catch (_: MathParseException) {
                // expected
            }
        }
    }

    @Test
    fun mcpToolReturnsJsonAnswer() = runBlocking {
        val server = MathMcpServer()
        val tool = server.listTools().single()
        assertEquals("calculate", tool.name)
        val raw = server.callTool(
            "calculate",
            buildJsonObject { put("expression", "2+2") }
        )
        val obj = Json.parseToJsonElement(raw).jsonObject
        assertEquals("4", obj["result"]?.jsonPrimitive?.contentOrNull)
        assertTrue(obj["ok"]?.jsonPrimitive?.contentOrNull == "true")
    }
}
