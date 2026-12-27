package dev.openassist.core.math

import dev.openassist.core.mcp.McpInProcessServer
import dev.openassist.core.mcp.McpTool
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Built-in MCP server for evaluating math expressions without calling an LLM. */
class MathMcpServer : McpInProcessServer {
    override val id: String = "math"
    override val name: String = "Math"
    override val description: String =
        "Built-in math evaluator for arithmetic, functions, constants, and LaTeX-style notation."

    override suspend fun listTools(): List<McpTool> = listOf(
        McpTool(
            name = "calculate",
            title = "Calculate",
            description = "Evaluate a math expression and return the numeric answer. " +
                "Supports standard arithmetic, parentheses, implicit multiplication (2(3+4), 2pi), " +
                "powers (^), factorial (!), percent (50%), modulo (% or mod), constants " +
                "(pi, e, tau, phi), and functions (sqrt, cbrt, abs, round, floor, ceil, ln, log, " +
                "log2, log10, exp, sin, cos, tan, asin, acos, atan, sinh, cosh, tanh, min, max, " +
                "pow, hypot, gcd, lcm, deg, rad). Also accepts LaTeX-style notation such as " +
                "\\frac{1}{2}, \\sqrt{9}, \\sqrt[3]{27}, \\pi, \\cdot, \\times, \\div, and ^{2}.",
            inputSchemaJson = """
                {
                  "type": "object",
                  "properties": {
                    "expression": {
                      "type": "string",
                      "description": "Math expression to evaluate, e.g. '2+3*4', 'sqrt(16)', or '\\frac{1}{2} + 0.25'"
                    }
                  },
                  "required": ["expression"]
                }
            """.trimIndent()
        )
    )

    override suspend fun callTool(toolName: String, arguments: JsonObject): String {
        if (toolName != "calculate") {
            return buildJsonObject { put("error", "Unknown math tool: $toolName") }.toString()
        }
        val expression = arguments["expression"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (expression.isBlank()) {
            return buildJsonObject { put("error", "expression is required") }.toString()
        }
        return try {
            val result = MathEvaluator.evaluate(expression)
            buildJsonObject {
                put("ok", true)
                put("expression", result.normalizedExpression)
                put("result", result.formatted)
                put("numeric", result.value)
            }.toString()
        } catch (e: Exception) {
            buildJsonObject {
                put("error", e.message ?: "Could not evaluate expression")
            }.toString()
        }
    }
}
