package ru.wildberries.intellij.structurizr.diagnostics

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import ru.wildberries.intellij.structurizr.language.StructurizrBlock
import ru.wildberries.intellij.structurizr.language.StructurizrElementTypes
import ru.wildberries.intellij.structurizr.language.StructurizrFile
import ru.wildberries.intellij.structurizr.language.StructurizrIdentifierAssignment
import ru.wildberries.intellij.structurizr.language.StructurizrKeywordStatement
import ru.wildberries.intellij.structurizr.language.StructurizrRelationship
import ru.wildberries.intellij.structurizr.language.StructurizrStatement
import ru.wildberries.intellij.structurizr.navigation.StructurizrReferences

/** How many nodes of each kind a file has, by the key used in the `//== file` check. */
class StatementCounts(val keyword: Int, val assignment: Int, val relationship: Int, val block: Int, val script: Int, val errors: Int) {
    private val values = mapOf("keyword" to keyword, "assignment" to assignment, "relationship" to relationship, "block" to block, "script" to script, "errors" to errors)

    /** The keys among [expected] whose value differs, as `key=actual`. */
    fun differing(expected: Map<String, Int>): List<String> = expected.filterKeys { it in values }.filter { (key, value) -> values[key] != value }.keys.map { "$it=${values[it]}" }

    override fun toString(): String = values.entries.joinToString(" ") { "${it.key}=${it.value}" }
}

/** One expected outcome of a completion check; see [StructurizrSampleChecks] for the notation. */
private class Expectation(text: String) {
    private val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    /** The expected role, `-` for none; null when the check does not say. */
    val role: String? = words.firstOrNull { !it.contains('=') }

    /** Keywords that must be proposed. */
    val keys: List<String> = list("keys=")

    /** Keywords that must not be proposed. */
    val noKeys: List<String> = list("nokeys=")

    /** The name of the element not to propose, `-` for none; null when the check does not say. */
    val excluded: String? = words.firstOrNull { it.startsWith("excluded=") }?.removePrefix("excluded=")

    private fun list(prefix: String): List<String> =
        words.filter { it.startsWith(prefix) }.flatMap { it.removePrefix(prefix).split(',') }.filter { it.isNotEmpty() }
}

/**
 * Checks written into the DSL files themselves, for the headless verification (`tools/verify-plugin.sh`):
 *
 * - `//=> …` at the end of a line says what completion must offer with the caret at the end of the line;
 * - `//# @n …` on the next line says the same for the caret `n` characters away from there, `@-8` being
 *   inside the last word of that line;
 * - `//== KIND` at the end of a line says what kind of statement the line starts: `KEYWORD`, `ASSIGNMENT`,
 *   `RELATIONSHIP`, `SCRIPT`, or `BLOCK` for a block of its own;
 * - `//== file key=value …` as the first line says how many nodes of each kind the file has, with the keys
 *   `keyword`, `assignment`, `relationship`, `block`, `script` and `errors`.
 *
 * What completion must offer is written as the `ROLE` or `-` for none, then any of `keys=a,b` (proposed),
 * `nokeys=c` (not proposed) and `excluded=name` (the source of the relationship, `-` for none).
 *
 * Every check is reported as `DIAG sample <file>:<line> ok|FAIL …`; the reader is `verify-summarize.py`.
 */
class StructurizrSampleChecks(private val file: StructurizrFile, private val counts: StatementCounts) {
    /** A line of the file and the offset at which it starts. */
    private class Line(val start: Int, val text: String) {
        /** The line without its checks. */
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
                // On a line of its own, the probe belongs to the nearest line above that has code.
                val target = if (line.code.isNotBlank()) line else lines.take(index).lastOrNull { it.code.isNotBlank() } ?: return@let
                val number = lines.indexOf(target) + 1
                val end = target.start + target.code.trimEnd().length
                messages += checkCompletion(number, end + (probe.groupValues[1].toIntOrNull() ?: 0), probe.groupValues[2])
            }
        }
        return messages
    }

    /** The code before [marker] in the line, and what follows the marker; null when the line has no such marker. */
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
        val actual = when {
            // A script block is a node of its own, next to the ordinary blocks.
            node is StructurizrKeywordStatement && node.node.findChildByType(StructurizrElementTypes.SCRIPT_BLOCK) != null -> "SCRIPT"
            node is StructurizrKeywordStatement -> "KEYWORD"
            node is StructurizrIdentifierAssignment -> "ASSIGNMENT"
            node is StructurizrRelationship -> "RELATIONSHIP"
            node is StructurizrBlock && node.parent is PsiFile -> "BLOCK"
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
        // Where the caret is, as `<text before>|<text after>`, for lines of the file that carry the check.
        val caret = (file.text.substring((offset - 12).coerceAtLeast(0), offset) + "|" + file.text.substring(offset, (offset + 6).coerceAtMost(file.textLength)))
            .replace("\n", "⏎").replace("\r", "")
        return result(number, problems.isEmpty(), problems.joinToString(" "), text.replace(Regex("\\s+"), " ")) + " at \"$caret\""
    }

    private fun result(number: Int, ok: Boolean, problem: String, expected: String): String =
        "DIAG sample ${file.name}:$number ${if (ok) "ok" else "FAIL $problem"} of [$expected]"

    companion object {
        private const val KIND = "//=="
        private const val CARET = "//=>"

        /** The start of a probe, `//# @n …`, which is a check on the line above when it stands alone. */
        private const val PROBE_PREFIX = "//#"
        private val MARKERS = listOf(KIND, CARET, PROBE_PREFIX)
        private const val FILE_COUNTS = "$KIND file"

        /** `//# @n …` */
        private val PROBE = Regex("""//#\s*@(-?\d+)\s*(.*)$""")
        private val LINE_BREAK = Regex("\r\n|\n|\r")
    }
}
