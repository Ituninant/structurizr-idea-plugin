package ru.wildberries.intellij.structurizr.index

/**
 * The workspace as Structurizr assembles it from files, without any dependency on the IDE:
 * a graph of `!include`s, the element identifiers defined in each file and the relationships declared.
 *
 * Everything here works on plain text, so completion and navigation see the same elements the real
 * workspace has, whatever file they are defined in.
 */

/** Where something is defined. [file] identifies the file, [line] is zero-based, [offset] is in the file text. */
data class SourceLocation(val file: String, val line: Int, val offset: Int)

/** The `softwareSystem` keyword as it is written in the DSL. */
const val SOFTWARE_SYSTEM: String = "softwareSystem"

/** An element with an identifier: `sys = softwareSystem "Name"`. */
class ElementDefinition(
    val name: String,
    /** Keyword or custom type on the right of `=`, as written: `person`, `container`, `Database`. */
    val kind: String,
    /** The first quoted string of the statement, usually the element name. */
    val description: String?,
    val location: SourceLocation,
) {
    /** `Person`, `Software System`, `Container`, `Component`, or the custom type as written. */
    val typeLabel: String
        get() = KIND_LABELS[kind.lowercase()] ?: kind

    /** True for the built-in element keywords, false for custom element types. */
    val isBuiltIn: Boolean
        get() = kind.lowercase() in ELEMENT_KEYWORDS

    override fun toString(): String = "$name ($kind) @ ${location.file}:${location.line + 1}"

    companion object {
        /** The built-in element keywords, lower case. */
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

/** The kinds of view, lower case. The body of a view uses relationships; it declares none. */
val VIEW_KINDS: List<String> = listOf(
    "systemlandscape", "systemcontext", "container", "component", "dynamic", "deployment", "filtered", "custom", "image",
)

/**
 * The blocks whose relationships use the model rather than declare any: `views` with the body of every
 * view, and `styles`, where a relationship is what a style is for.
 */
val VIEW_BLOCKS: Set<String> = setOf("views", "styles") + VIEW_KINDS

/** A relationship the model declares: `source -> destination`, or `-> destination` in the body of [source]. */
class RelationshipDefinition(val source: String, val destination: String, val location: SourceLocation)

/** What one file contributes to the workspace. */
class DslFileModel(
    /** Identifies the file; the IDE adapter uses the file URL. */
    val path: String,
    /** True when the file starts a workspace: one of its statements is `workspace`. */
    val isWorkspace: Boolean,
    /** `!include` targets exactly as written: `../model/model.dsl`, `model`, `"people.dsl"`. */
    val includes: List<String>,
    /**
     * For each entry of [includes], the keyword of the block the directive sits in, lower case: `model`,
     * `views`, `!element`, or the type of the element whose body it is in (`softwaresystem`…). Null at the
     * top level of the file.
     */
    val includeContexts: List<String?>,
    val definitions: List<ElementDefinition>,
    /** The relationships the file declares in the model; those in a view or in styles use the model and are not here. */
    val relationships: List<RelationshipDefinition>,
)

/** Reads [DslFileModel] from text. Comments and `!script` bodies are ignored, strings are kept. */
object DslTextParser {
    private val ASSIGNMENT = Regex("""^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*([A-Za-z_][A-Za-z0-9_]*)""")
    private val TOKEN = Regex("""\S+""")
    private val ELEMENT_DIRECTIVES = setOf("!element", "!elements")
    private val VIEW_FILTERS = setOf("include", "exclude")
    private val INCLUDE = Regex("""^\s*!include\s+(\S.*?)\s*$""", RegexOption.IGNORE_CASE)

    /** A comment at the end of an `!include` line; the slashes of `https://` never follow whitespace. */
    private val TRAILING_COMMENT = Regex("""\s+(//|#).*$""")
    private val STRING = Regex(""""((?:[^"\\]|\\.)*)"""")
    private val IDENTIFIER = Regex("""^[A-Za-z_][A-Za-z0-9_]*$""")
    private val LINE_BREAK = Regex("\r\n|\n|\r")

    /** True for `name`, `ss.api`: a plain or dotted identifier. */
    fun isIdentifier(text: String): Boolean = text.split('.').all { IDENTIFIER.matches(it) }

    fun parse(path: String, text: String): DslFileModel {
        val lines = LINE_BREAK.split(text)
        val lineStarts = IntArray(lines.size)
        var offset = 0
        for (i in lines.indices) {
            lineStarts[i] = offset
            offset += lines[i].length + if (text.startsWith("\r\n", offset + lines[i].length)) 2 else 1
        }

        val includes = ArrayList<String>()
        val definitions = ArrayList<ElementDefinition>()
        val relationships = ArrayList<RelationshipDefinition>()
        var workspace = false
        var depth = 0
        var scriptDepth = -1
        val scanner = Scanner()
        val blocks = ArrayList<String>() // keywords of the blocks currently open
        val elements = ArrayList<String>() // the elements whose bodies are open, innermost last
        val uses = ArrayList<Boolean>() // for each open block, whether it uses relationships rather than declares them
        var includeContexts = ArrayList<String?>()

        for ((lineNumber, raw) in lines.withIndex()) {
            val (code, structure) = scanner.scan(raw)
            val delta = structure.count { it == '{' } - structure.count { it == '}' }
            val firstWord = structure.trimStart().takeWhile { it.isLetterOrDigit() || it == '_' || it == '!' }.lowercase()

            if (scriptDepth >= 0) {
                depth += delta
                if (depth <= scriptDepth) scriptDepth = -1
                continue
            }
            if (structure.isBlank()) continue
            if (firstWord == "!script" && '{' in structure) {
                // The script runs to the brace that closes its block. `!script init.groovy`, a file, has no
                // block: the line is a statement like any other and the next line is DSL.
                scriptDepth = depth
                depth += delta
                // A block that opens and closes on the same line has already ended.
                if (depth <= scriptDepth) scriptDepth = -1
                continue
            }
            if (firstWord == "workspace") workspace = true

            val assignment = if (firstWord.startsWith('!')) null else assignmentIn(code, structure)
            if (firstWord == "!include") {
                INCLUDE.find(raw.replace(TRAILING_COMMENT, ""))?.groupValues?.get(1)?.trim()?.trim('"')?.takeIf { it.isNotEmpty() }?.let {
                    includes += it
                    includeContexts += blocks.lastOrNull()
                }
            } else if (assignment != null) {
                definitions += ElementDefinition(
                    assignment.name,
                    assignment.kind,
                    assignment.description,
                    SourceLocation(path, lineNumber, lineStarts[lineNumber] + assignment.offset),
                )
            }
            // A relationship outside views and styles declares one in the model.
            // `include` and `exclude` name a relationship of a view, and the line that opens a view may hold
            // one; neither declares a relationship.
            val opensView = assignment == null && firstWord.lowercase() in VIEW_BLOCKS
            if (firstWord !in VIEW_FILTERS && !opensView && uses.none { it }) {
                relationshipIn(path, structure, lineNumber, lineStarts[lineNumber], elements.lastOrNull())?.let { relationships += it }
            }

            depth += delta
            // Follow block boundaries, so that the next `!include` knows where it is, and the next `-> destination`
            // knows whose body it stands in.
            var openedOnThisLine = false
            for (c in structure) {
                when (c) {
                    '{' -> {
                        // A block opened by an element definition is a body of the model, whatever its type is
                        // called: `api = container "API" { … }` is no `container` view.
                        val use = (if (openedOnThisLine) true else opensView)
                        uses += use
                        if (openedOnThisLine) {
                            blocks += ""
                            elements += ""
                        } else {
                            // `sys = softwareSystem "S" {` opens the body of a software system, not of `sys`.
                            blocks += (assignment?.kind ?: firstWord).lowercase()
                            elements += elementOpenedOnThisLine(structure, assignment, firstWord)
                        }
                        openedOnThisLine = true
                    }
                    '}' -> if (blocks.isNotEmpty()) {
                        blocks.removeAt(blocks.size - 1)
                        elements.removeAt(elements.size - 1)
                        uses.removeAt(uses.size - 1)
                    }
                }
            }
        }
        return DslFileModel(path, workspace, includes, includeContexts, definitions, relationships)
    }

    /**
     * The relationship the line declares, if it does: `source -> destination`, `name = source -> destination`,
     * or `-> destination` for the [enclosing] element. The location is the start of the source, or of the arrow
     * when the source is the enclosing element.
     */
    private fun relationshipIn(path: String, structure: String, line: Int, lineOffset: Int, enclosing: String?): RelationshipDefinition? {
        val tokens = TOKEN.findAll(structure).map { it.value to it.range.first }.toList()
        val arrow = tokens.indexOfFirst { it.first == "->" }
        if (arrow < 0) return null
        val destination = tokens.getOrNull(arrow + 1)?.takeIf { isIdentifier(it.first) } ?: return null
        val source = tokens.getOrNull(arrow - 1)?.takeIf { isIdentifier(it.first) }
        val from = source?.first ?: enclosing ?: return null
        val offset = lineOffset + (source?.second ?: tokens[arrow].second)
        return RelationshipDefinition(from, destination.first, SourceLocation(path, line, offset))
    }

    /** The identifier of the element whose body the line opens: of an assignment, or of `!element x { … }`. */
    private fun elementOpenedOnThisLine(structure: String, assignment: Assignment?, firstWord: String): String {
        assignment?.let { return it.name }
        if (firstWord.lowercase() !in ELEMENT_DIRECTIVES) return ""
        val keyword = TOKEN.find(structure) ?: return ""
        return TOKEN.findAll(structure, keyword.range.last + 1).firstOrNull { isIdentifier(it.value) }?.value ?: ""
    }

    private class Assignment(val name: String, val kind: String, val description: String?, val offset: Int)

    /** `identifier = type …`, but not `rel = source -> destination`. */
    private fun assignmentIn(code: String, structure: String): Assignment? {
        val match = ASSIGNMENT.find(structure) ?: return null
        if (structure.substring(match.range.last + 1).trimStart().startsWith("->")) return null
        val description = STRING.find(code, match.range.last + 1)?.groupValues?.get(1)
            ?.replace("\\\"", "\"")?.replace("\\\\", "\\")
        // The offset points at the identifier: it is where "go to declaration" lands.
        return Assignment(match.groupValues[1], match.groupValues[2], description, match.groups[1]!!.range.first)
    }

    /**
     * Returns two versions of a line, both as long as the original: `code` has comments blanked out and
     * keeps strings; `structure` has the contents of strings blanked out as well, so braces inside text
     * do not count. A block comment or text block that is not closed keeps following lines blank until it is.
     */
    private class Scanner {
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
            inString = false // an unclosed string ends with the line
            val blank = " ".repeat(raw.length - out.length)
            return code.append(blank).toString() to out.append(blank).toString()
        }

        /** `#rrggbb` is a colour, anything else that starts with `#` is a comment. */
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
