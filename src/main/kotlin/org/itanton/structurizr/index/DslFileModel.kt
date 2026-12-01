package org.itanton.structurizr.index

import org.itanton.structurizr.model.IdentifierMode

data class SourceLocation(val file: String, val line: Int, val offset: Int)

const val SOFTWARE_SYSTEM: String = "softwareSystem"

class ElementDefinition(
    val name: String,
    val kind: String,
    val description: String?,
    val location: SourceLocation,
) {
    val typeLabel: String
        get() = KIND_LABELS[kind.lowercase()] ?: kind

    override fun toString(): String = "$name ($kind) @ ${location.file}:${location.line + 1}"

    companion object {
        val ELEMENT_KEYWORDS: Set<String> =
            (listOf("person", "container", "component", "element") +
                listOf(SOFTWARE_SYSTEM, "deploymentEnvironment", "deploymentNode", "infrastructureNode").map { it.lowercase() }).toSet()

        private val KIND_LABELS: Map<String, String> = mapOf(
            "person" to "Person",
            SOFTWARE_SYSTEM.lowercase() to "Software System",
            "container" to "Container",
            "component" to "Component",
            "deploymentenvironment" to "Deployment Environment",
            "deploymentnode" to "Deployment Node",
            "infrastructurenode" to "Infrastructure Node",
            "element" to "Element",
        )
    }
}

val VIEW_KINDS: List<String> = listOf(
    "systemlandscape", "systemcontext", "container", "component", "dynamic", "deployment", "filtered", "custom", "image",
)

val VIEW_BLOCKS: Set<String> = setOf("views", "styles") + VIEW_KINDS

class RelationshipDefinition(val source: String, val destination: String, val location: SourceLocation)

data class IncludeDirective(val target: String, val block: String?)

class DslFileModel internal constructor(
    val path: String,
    val isWorkspace: Boolean,
    internal val events: List<DslFileEvent>,
) {
    val includes: List<IncludeDirective> = events.filterIsInstance<DslFileEvent.Include>().map { it.directive }
    val definitions: List<ElementDefinition> = events.filterIsInstance<DslFileEvent.Definition>().map { it.element }
    val relationships: List<RelationshipDefinition> = events.filterIsInstance<DslFileEvent.Relationship>().map { it.definition }
}

object DslTextParser {
    private val ASSIGNMENT = Regex("""^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*([A-Za-z_][A-Za-z0-9_]*)""")
    private val TOKEN = Regex("""\S+""")
    private val ELEMENT_DIRECTIVES = setOf("!element", "!ref", "!extend", "ref")
    private val VIEW_FILTERS = setOf("include", "exclude")
    private val INCLUDE = Regex("""^\s*!include\s+(?:"([^"]+)"|(\S.*?))\s*(?:\s+(?://|#).*)?$""", RegexOption.IGNORE_CASE)
    private val STRING = Regex(""""((?:[^"\\]|\\.)*)"""")
    private val IDENTIFIER = Regex("""^[A-Za-z_][A-Za-z0-9_]*$""")

    fun isIdentifier(text: String): Boolean = text.split('.').all { IDENTIFIER.matches(it) }

    fun parse(path: String, text: String): DslFileModel {
        val events = ArrayList<DslFileEvent>()
        var isWorkspace = false
        var scriptDepth = 0
        var nextLineOffset = 0
        val scanner = LineScanner()
        val blocks = ArrayDeque<BlockFrame>()

        for ((lineNumber, raw) in text.lineSequence().withIndex()) {
            val lineOffset = nextLineOffset
            val lineEnd = lineOffset + raw.length
            nextLineOffset = lineEnd + if (text.startsWith("\r\n", lineEnd)) 2 else 1
            val (code, structure) = scanner.scan(raw)
            if (scriptDepth > 0) {
                scriptDepth += braceBalance(structure)
                continue
            }
            if (structure.isBlank()) continue
            val firstWord = structure.trimStart().takeWhile { it.isLetterOrDigit() || it == '_' || it == '!' }.lowercase()
            if (firstWord == "!script" && '{' in structure) {
                scriptDepth = braceBalance(structure)
                continue
            }
            if (firstWord == "workspace") isWorkspace = true

            val assignment = if (firstWord.startsWith('!')) null else assignmentIn(code, structure)
            val definition = assignment?.let {
                ElementDefinition(it.name, it.kind, it.description, SourceLocation(path, lineNumber, lineOffset + it.offset))
            }
            val enclosingBlock = blocks.lastOrNull()
            val insideView = enclosingBlock?.insideView == true
            if (firstWord == "!include") {
                val include = INCLUDE.matchEntire(raw)
                val target = include?.groups?.get(1)?.value ?: include?.groups?.get(2)?.value
                if (!target.isNullOrBlank()) {
                    events += DslFileEvent.Include(IncludeDirective(target, enclosingBlock?.keyword), lineOffset, insideView)
                }
            } else if (firstWord == "!identifiers" && !insideView) {
                IdentifierMode.from(TOKEN.findAll(structure).drop(1).firstOrNull()?.value)?.let {
                    events += DslFileEvent.Mode(it, lineOffset)
                }
            } else if (definition != null && !insideView) {
                events += DslFileEvent.Definition(definition)
            }
            val opensView = assignment == null && firstWord in VIEW_BLOCKS
            if (firstWord !in VIEW_FILTERS && !opensView && !insideView && "->" in structure) {
                relationshipIn(path, structure, lineNumber, lineOffset, enclosingBlock?.elementName)?.let { events += it }
            }

            var openedOnThisLine = false
            for ((column, c) in structure.withIndex()) {
                when (c) {
                    '{' -> {
                        val withinView = blocks.lastOrNull()?.insideView == true || opensView || openedOnThisLine
                        val elementName = if (openedOnThisLine) null else openedElementName(structure, assignment, firstWord)
                        val opensElement = elementName != null && !withinView
                        if (elementName != null && opensElement) {
                            val bodyOffset = lineOffset + column + 1
                            events += if (definition != null) DslFileEvent.OpenElement(definition, bodyOffset)
                            else DslFileEvent.OpenExisting(elementName, bodyOffset)
                        }
                        val keyword = if (openedOnThisLine) "" else assignment?.kind?.lowercase() ?: firstWord
                        blocks.addLast(BlockFrame(keyword, elementName, withinView, opensElement))
                        openedOnThisLine = true
                    }
                    '}' -> if (blocks.removeLastOrNull()?.opensElement == true) events += DslFileEvent.CloseElement(lineOffset + column)
                }
            }
        }
        return DslFileModel(path, isWorkspace, events.sortedBy { it.offset })
    }

    private fun braceBalance(text: String): Int = text.count { it == '{' } - text.count { it == '}' }

    private data class BlockFrame(val keyword: String, val elementName: String?, val insideView: Boolean, val opensElement: Boolean)

    private fun relationshipIn(path: String, structure: String, line: Int, lineOffset: Int, enclosing: String?): DslFileEvent.Relationship? {
        val tokens = TOKEN.findAll(structure).map { it.value to it.range.first }.toList()
        val arrow = tokens.indexOfFirst { it.first == "->" }
        if (arrow < 0) return null
        val destination = tokens.getOrNull(arrow + 1)?.takeIf { isIdentifier(it.first) } ?: return null
        val source = tokens.getOrNull(arrow - 1)?.takeIf { isIdentifier(it.first) }
        val from = source?.first ?: enclosing?.takeIf { it.isNotEmpty() } ?: "this"
        val offset = lineOffset + (source?.second ?: tokens[arrow].second)
        return DslFileEvent.Relationship(
            RelationshipDefinition(from, destination.first, SourceLocation(path, line, offset)),
            implicitSource = source == null || from.equals("this", ignoreCase = true),
        )
    }

    private fun openedElementName(structure: String, assignment: Assignment?, keyword: String): String? {
        if (assignment != null) return assignment.name
        if (keyword !in ELEMENT_DIRECTIVES) return null
        val arguments = structure.trimStart().drop(keyword.length).substringBefore('{')
        return TOKEN.findAll(arguments).firstOrNull { isIdentifier(it.value) }?.value
    }

    private class Assignment(val name: String, val kind: String, val description: String?, val offset: Int)

    private fun assignmentIn(code: String, structure: String): Assignment? {
        val match =
            ASSIGNMENT
                .find(structure)
                ?.takeUnless { structure.substring(it.range.last + 1).trimStart().startsWith("->") }
                ?: return null
        val description = STRING.find(code, match.range.last + 1)?.groupValues?.get(1)
            ?.replace("\\\"", "\"")?.replace("\\\\", "\\")
        val identifier = match.groups[1] ?: return null
        return Assignment(identifier.value, match.groupValues[2], description, identifier.range.first)
    }

    private class LineScanner {
        private var inBlockComment = false
        private var inTextBlock = false

        fun scan(raw: String): Pair<String, String> {
            val code = StringBuilder(raw.length)
            val out = StringBuilder(raw.length)
            var inString = false
            var i = 0
            loop@ while (i < raw.length) {
                when {
                    inBlockComment -> if (raw.startsWith("*/", i)) {
                        inBlockComment = false
                        code.append("*/")
                        out.append("*/")
                        i += 2
                    } else {
                        code.append(' ')
                        out.append(' ')
                        i++
                    }
                    inTextBlock -> if (raw.startsWith("\"\"\"", i)) {
                        inTextBlock = false
                        code.append("\"\"\"")
                        out.append("\"\"\"")
                        i += 3
                    } else {
                        code.append(raw[i])
                        out.append(' ')
                        i++
                    }
                    inString -> if (raw[i] == '\\' && i + 1 < raw.length) {
                        code.append(raw, i, i + 2)
                        out.append("  ")
                        i += 2
                    } else if (raw[i] == '"') {
                        inString = false
                        code.append('"')
                        out.append('"')
                        i++
                    } else {
                        code.append(raw[i])
                        out.append(' ')
                        i++
                    }
                    raw.startsWith("//", i) || raw[i] == '#' && !isColorLiteral(raw, i) -> break@loop
                    raw.startsWith("/*", i) -> {
                        inBlockComment = true
                        code.append("/*")
                        out.append("/*")
                        i += 2
                    }
                    raw.startsWith("\"\"\"", i) -> {
                        inTextBlock = true
                        code.append("\"\"\"")
                        out.append("\"\"\"")
                        i += 3
                    }
                    raw[i] == '"' -> {
                        inString = true
                        code.append('"')
                        out.append('"')
                        i++
                    }
                    else -> {
                        code.append(raw[i])
                        out.append(raw[i])
                        i++
                    }
                }
            }
            val blank = " ".repeat(raw.length - out.length)
            return code.append(blank).toString() to out.append(blank).toString()
        }

        private fun isColorLiteral(raw: String, at: Int): Boolean {
            for (i in at + 1..at + 6) {
                val c = raw.getOrNull(i) ?: return false
                if (!(c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F')) return false
            }
            val after = raw.getOrNull(at + 7) ?: return true
            return !(after.isLetterOrDigit() || after == '_')
        }
    }
}
