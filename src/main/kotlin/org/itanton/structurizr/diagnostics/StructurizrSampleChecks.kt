package org.itanton.structurizr.diagnostics

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import org.itanton.structurizr.language.StructurizrBlock
import org.itanton.structurizr.language.StructurizrElementTypes
import org.itanton.structurizr.language.StructurizrFile
import org.itanton.structurizr.language.StructurizrIdentifierAssignment
import org.itanton.structurizr.language.StructurizrKeywordStatement
import org.itanton.structurizr.language.StructurizrRelationship
import org.itanton.structurizr.language.StructurizrStatement
import org.itanton.structurizr.navigation.StructurizrReferences

internal class StatementCounts(keyword: Int, assignment: Int, relationship: Int, block: Int, script: Int, errors: Int) {
    private val values = mapOf("keyword" to keyword, "assignment" to assignment, "relationship" to relationship, "block" to block, "script" to script, "errors" to errors)

    fun differing(expected: Map<String, Int>): List<String> = expected.filterKeys { it in values }.filter { (key, value) -> values[key] != value }.keys.map { "$it=${values[it]}" }

    override fun toString(): String = values.entries.joinToString(" ") { "${it.key}=${it.value}" }
}

private class Expectation(text: String) {
    private val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    val role: String? = words.firstOrNull { !it.contains('=') }

    val keys: List<String> = list("keys=")

    val noKeys: List<String> = list("nokeys=")

    val excluded: String? = words.firstOrNull { it.startsWith("excluded=") }?.removePrefix("excluded=")

    private fun list(prefix: String): List<String> =
        words.filter { it.startsWith(prefix) }.flatMap { it.removePrefix(prefix).split(',') }.filter { it.isNotEmpty() }
}

internal class StructurizrSampleChecks(private val file: StructurizrFile, private val counts: StatementCounts) {
    private class Line(val start: Int, val text: String) {
        val code: String = text.substring(0, MARKERS.map { text.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: text.length)
    }

    private val lines: List<Line> = run {
        val result = ArrayList<Line>()
        var start = 0
        for (lineBreak in LINE_BREAK.findAll(file.text)) {
            result += Line(start, file.text.substring(start, lineBreak.range.first))
            start = lineBreak.range.last + 1
        }
        result += Line(start, file.text.substring(start))
        result
    }

    fun run(): List<String> {
        val messages = ArrayList<String>()
        checkFileCounts()?.let(messages::add)
        for ((index, line) in lines.withIndex()) {
            marker(line, KIND)?.let { (code, expected) -> checkKind(index + 1, code, expected)?.let(messages::add) }
            marker(line, CARET)?.let { (code, expected) -> messages += checkCompletion(index + 1, line.start + code.trimEnd().length, expected) }
            PROBE.find(line.text)?.let { probe ->
                val target = if (line.code.isNotBlank()) line else lines.take(index).lastOrNull { it.code.isNotBlank() } ?: return@let
                val number = lines.indexOf(target) + 1
                val end = target.start + target.code.trimEnd().length
                messages += checkCompletion(number, end + (probe.groupValues[1].toIntOrNull() ?: 0), probe.groupValues[2])
            }
        }
        return messages
    }

    private fun marker(line: Line, marker: String): Pair<String, String>? {
        val at = line.text.indexOf(marker)
        if (at < 0) return null
        return line.text.substring(0, at) to line.text.substring(at + marker.length).trim()
    }

    private fun checkFileCounts(): String? {
        val expected = marker(lines.first(), "$KIND file")?.second ?: return null
        val byKey = expected.split(Regex("\\s+")).filter { it.contains('=') }
            .associate { it.substringBefore('=') to (it.substringAfter('=').toIntOrNull() ?: -1) }
        val differing = counts.differing(byKey)
        return result(1, differing.isEmpty(), differing.joinToString(" "), "$FILE_COUNTS ${byKey.entries.joinToString(" ") { "${it.key}=${it.value}" }} (actual: $counts)")
    }

    private fun checkKind(number: Int, statement: String, expected: String): String? {
        val first = statement.indexOfFirst { !it.isWhitespace() }
        if (first < 0) return null
        var node: PsiElement? = file.findElementAt((lines[number - 1].start + first).coerceAtMost(file.textLength - 1))
        while (node != null && node !is StructurizrStatement && node !is StructurizrBlock) node = node.parent
        val actual = when (node) {
            is StructurizrKeywordStatement ->
                if (node.node.findChildByType(StructurizrElementTypes.SCRIPT_BLOCK) != null) "SCRIPT" else "KEYWORD"
            is StructurizrIdentifierAssignment -> "ASSIGNMENT"
            is StructurizrRelationship -> "RELATIONSHIP"
            is StructurizrBlock -> if (node.parent is PsiFile) "BLOCK" else "-"
            else -> "-"
        }
        return result(number, actual == expected, "kind=$actual", expected)
    }

    private fun checkCompletion(number: Int, offset: Int, text: String): String {
        val expected = Expectation(text)
        val context = StructurizrReferences.contextAt(file, offset)
        val role = context.role?.name ?: "-"
        val problems = ArrayList<String>()
        if (expected.role != null && expected.role != role) problems += "role=$role"
        val missing = expected.keys.filterNot { it in context.keywords }
        if (missing.isNotEmpty()) problems += "missing=${missing.joinToString(",")}"
        val unexpected = expected.noKeys.filter { it in context.keywords }
        if (unexpected.isNotEmpty()) problems += "unexpected=${unexpected.joinToString(",")}"
        val excluded = context.excluded?.text ?: "-"
        if (expected.excluded != null && expected.excluded != excluded) problems += "excluded=$excluded"
        val caret = (file.text.substring((offset - 12).coerceAtLeast(0), offset) + "|" + file.text.substring(offset, (offset + 6).coerceAtMost(file.textLength)))
            .replace("\n", "⏎").replace("\r", "")
        return result(number, problems.isEmpty(), problems.joinToString(" "), text.replace(Regex("\\s+"), " ")) + " at \"$caret\""
    }

    private fun result(number: Int, ok: Boolean, problem: String, expected: String): String =
        "DIAG sample ${file.name}:$number ${if (ok) "ok" else "FAIL $problem"} of [$expected]"

    companion object {
        private const val KIND = "//=="
        private const val CARET = "//=>"

        private const val PROBE_PREFIX = "//#"
        private val MARKERS = listOf(KIND, CARET, PROBE_PREFIX)
        private const val FILE_COUNTS = "$KIND file"

        private val PROBE = Regex("""//#\s*@(-?\d+)\s*(.*)$""")
        private val LINE_BREAK = Regex("\r\n|\n|\r")
    }
}
