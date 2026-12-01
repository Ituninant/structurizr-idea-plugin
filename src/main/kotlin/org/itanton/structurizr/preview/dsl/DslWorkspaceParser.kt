package org.itanton.structurizr.preview.dsl

import org.itanton.structurizr.model.IdentifierContext
import org.itanton.structurizr.model.IdentifierMode
import java.io.IOException

/**
 * What an include resolved to. [isDirectory] tells the parser where nested includes of the
 * resolved text live: relative to the directory for a directory include, relative to the
 * parent of the path for a file include — regardless of the file's extension.
 */
data class ResolvedInclude(val text: String, val isDirectory: Boolean = false)

class DslWorkspaceParser(private val includeResolver: (String) -> ResolvedInclude? = { null }) {
    fun parse(text: String): DslWorkspace {
        val workspace = DslWorkspace()
        val state = State(workspace)
        val statements = readStatements(text)
        val root = statements.firstOrNull { it.keyword == "workspace" }
        if (root != null) {
            val strings = root.args.drop(1).filter { it.quoted }
            strings.firstOrNull()?.let { workspace.name = it.text }
            strings.getOrNull(1)?.let { workspace.description = it.text }
            readWorkspaceStatements(root.children, state)
        } else {
            readWorkspaceStatements(statements, state)
        }
        resolveDeferred(state)
        if (workspace.views.isEmpty()) addGeneratedViews(workspace)
        return workspace
    }

    internal data class Token(val text: String, val quoted: Boolean = false) {
        val isArrow: Boolean get() = !quoted && text == "->"
        val lower: String get() = text.lowercase()
    }

    private class Statement(val args: List<Token>, val children: List<Statement>, val hasBlock: Boolean) {
        val keyword: String? get() = args.firstOrNull()?.takeIf { !it.quoted }?.lower
    }

    private sealed interface Lexeme {
        data class Word(val token: Token) : Lexeme
        data object Newline : Lexeme
        data object Open : Lexeme
        data object Close : Lexeme
    }

    private fun lex(text: String): List<Lexeme> {
        val out = mutableListOf<Lexeme>()
        var i = 0
        var lineStart = true
        val n = text.length
        while (i < n) {
            val c = text[i]
            when {
                c == '\n' -> { out += Lexeme.Newline; i++; lineStart = true; continue }
                c == '\\' && text.startsWith("\n", i + 1) -> { i += 2; continue }
                c == '\\' && text.startsWith("\r\n", i + 1) -> { i += 3; continue }
                c.isWhitespace() -> { i++; continue }
                c == '/' && text.startsWith("/*", i) -> {
                    val closing = text.indexOf("*/", i + 2)
                    val end = if (closing >= 0) closing + 2 else n
                    while (i < end) {
                        if (text[i] == '\n') {
                            out += Lexeme.Newline
                            lineStart = true
                        }
                        i++
                    }
                    continue
                }
                c == '/' && text.startsWith("//", i) || (c == '#' && lineStart) -> {
                    while (i < n && text[i] != '\n') i++
                    continue
                }
                c == '{' -> { out += Lexeme.Open; i++ }
                c == '}' -> { out += Lexeme.Close; i++ }
                c == '"' && text.startsWith("\"\"\"", i) -> {
                    val closing = text.indexOf("\"\"\"", i + 3)
                    val end = if (closing >= 0) closing else n
                    out += Lexeme.Word(Token(text.substring(i + 3, end).trimIndent().trim(), quoted = true))
                    i = minOf(n, end + 3)
                }
                c == '"' -> {
                    val sb = StringBuilder()
                    i++
                    while (i < n && text[i] != '"' && text[i] != '\n') {
                        if (text[i] == '\\' && i + 1 < n && text[i + 1] == '"') { sb.append('"'); i += 2; continue }
                        sb.append(text[i]); i++
                    }
                    if (i < n && text[i] == '"') i++
                    out += Lexeme.Word(Token(sb.toString(), quoted = true))
                }
                else -> {
                    val start = i
                    while (i < n && !text[i].isWhitespace() && text[i] != '{' && text[i] != '}' && text[i] != '"') i++
                    out += Lexeme.Word(Token(text.substring(start, i)))
                }
            }
            lineStart = false
        }
        return out
    }

    private fun readStatements(text: String): List<Statement> {
        val lexemes = lex(text)
        var lexemeIndex = 0

        fun block(): List<Statement> {
            val result = mutableListOf<Statement>()
            var tokens = mutableListOf<Token>()
            fun flush(children: List<Statement> = emptyList(), hasBlock: Boolean = false) {
                if (tokens.isEmpty() && !hasBlock) return
                result += Statement(tokens, children, hasBlock)
                tokens = mutableListOf()
            }
            while (lexemeIndex < lexemes.size) {
                when (val lexeme = lexemes[lexemeIndex++]) {
                    is Lexeme.Word -> tokens += lexeme.token
                    Lexeme.Newline -> flush()
                    Lexeme.Open -> flush(block(), hasBlock = true)
                    Lexeme.Close -> { flush(); return result }
                }
            }
            flush()
            return result
        }
        return block()
    }

    private class State(val workspace: DslWorkspace) {
        var identifierMode = IdentifierMode.FLAT
        val activeIncludes = mutableSetOf<String>()
        var includeDir = ""
        val pendingRelationships = mutableListOf<PendingRelationship>()
        val viewCounters = mutableMapOf<DslViewType, Int>()
        var nextUid = 0

        fun identifierContext(parent: DslElement?, environment: String?): IdentifierContext {
            val ancestors = parent?.selfAndAncestors?.mapNotNull(workspace::identifierOf)?.toList().orEmpty()
            val environmentId = workspace.environmentIdentifiers.entries.firstOrNull { it.value == environment }?.key
            return IdentifierContext(identifierMode, ancestors + listOfNotNull(environmentId))
        }
    }

    private sealed interface RelationshipEndpoint {
        fun resolve(workspace: DslWorkspace, context: IdentifierContext): DslElement?

        data class CurrentElement(val element: DslElement) : RelationshipEndpoint {
            override fun resolve(workspace: DslWorkspace, context: IdentifierContext): DslElement = element
        }

        data class Identifier(val name: String) : RelationshipEndpoint {
            override fun resolve(workspace: DslWorkspace, context: IdentifierContext): DslElement? = workspace.resolve(name, context)
        }
    }

    private class PendingRelationship(
        val source: RelationshipEndpoint,
        val destination: RelationshipEndpoint,
        val context: IdentifierContext,
        val description: String,
        val technology: String,
        val tags: List<String>,
    )

    private fun readInclude(statement: Statement, state: State, body: (List<Statement>) -> Unit) {
        val target = statement.args.getOrNull(1)?.text ?: return
        val path = if (target.contains("://")) target else normalizePath(state.includeDir + target)
        if (state.activeIncludes.size >= MAX_INCLUDE_DEPTH || !state.activeIncludes.add(path)) return
        val outerDir = state.includeDir
        try {
            val resolved = try {
                includeResolver(path) ?: return
            } catch (_: IOException) {
                return
            }
            state.includeDir = if (resolved.isDirectory) {
                "$path/"
            } else {
                path.substring(0, path.lastIndexOf('/') + 1)
            }
            val statements = readStatements(resolved.text)
            body(statements.firstOrNull { it.keyword == "workspace" }?.children ?: statements)
        } finally {
            state.activeIncludes.remove(path)
            state.includeDir = outerDir
        }
    }

    private fun normalizePath(path: String): String {
        val parts = ArrayDeque<String>()
        for (part in path.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty() && parts.last() != "..") parts.removeLast() else parts.addLast("..")
                else -> parts.addLast(part)
            }
        }
        return parts.joinToString("/")
    }

    private fun readWorkspaceStatements(statements: List<Statement>, state: State) {
        for (statement in statements) {
            when (statement.keyword) {
                "name" -> statement.args.getOrNull(1)?.let { state.workspace.name = it.text }
                "description" -> statement.args.getOrNull(1)?.let { state.workspace.description = it.text }
                "model" -> readModelStatements(statement.children, state, parent = null, environment = null)
                "views" -> readViewStatements(statement.children, state)
                "!identifiers" -> IdentifierMode.from(statement.args.getOrNull(1)?.text)?.let { state.identifierMode = it }
                "!include" -> readInclude(statement, state) { readWorkspaceStatements(it, state) }
                else -> Unit
            }
        }
    }

    private fun tokenTexts(args: List<Token>): List<String> = args.map { it.text }

    private fun readModelStatements(statements: List<Statement>, state: State, parent: DslElement?, environment: String?) {
        for (statement in statements) {
            var args = statement.args
            var identifier: String? = null
            if (args.size >= 2 && !args[0].quoted && args[1].text == "=" && !args[1].quoted) {
                identifier = args[0].text
                args = args.drop(2)
            }
            val arrow = args.indexOfFirst { it.isArrow }
            if (arrow >= 0) {
                readRelationship(args, arrow, parent, state.identifierContext(parent, environment), state)
                continue
            }
            val keyword = args.firstOrNull()?.takeIf { !it.quoted }?.lower ?: continue
            val rest = tokenTexts(args.drop(1))
            fun element(type: DslElementType, technologyIndex: Int?, tagsIndex: Int): DslElement {
                val element = DslElement(
                    uid = state.nextUid++,
                    identifier = identifier,
                    type = type,
                    name = rest.getOrElse(0) { type.displayName },
                    description = rest.getOrElse(1) { "" },
                    technology = technologyIndex?.let { rest.getOrNull(it) } ?: "",
                    parent = parent,
                    environment = environment,
                )
                rest.getOrNull(tagsIndex)?.let { addTags(element.tags, it) }
                state.workspace.register(element, state.identifierContext(parent, environment))
                return element
            }
            when (keyword) {
                "person" -> element(DslElementType.PERSON, null, 2).also { readElementBody(statement.children, state, it) }
                "softwaresystem" -> element(DslElementType.SOFTWARE_SYSTEM, null, 2).also { readElementBody(statement.children, state, it) }
                "container" -> element(DslElementType.CONTAINER, 2, 3).also { readElementBody(statement.children, state, it) }
                "component" -> element(DslElementType.COMPONENT, 2, 3).also { readElementBody(statement.children, state, it) }
                "group", "enterprise" -> readModelStatements(statement.children, state, parent, environment)
                "deploymentenvironment" -> {
                    val name = rest.getOrElse(0) { "Default" }
                    identifier?.let { state.workspace.environmentIdentifiers[it] = name }
                    readModelStatements(statement.children, state, parent = null, environment = name)
                }
                "deploymentgroup" -> Unit
                "deploymentnode" -> element(DslElementType.DEPLOYMENT_NODE, 2, 4).also { readElementBody(statement.children, state, it) }
                "infrastructurenode" -> element(DslElementType.INFRASTRUCTURE_NODE, 2, 3).also { readElementBody(statement.children, state, it) }
                "softwaresysteminstance", "containerinstance" -> {
                    val type = if (keyword == "containerinstance") {
                        DslElementType.CONTAINER_INSTANCE
                    } else {
                        DslElementType.SOFTWARE_SYSTEM_INSTANCE
                    }
                    val instance = DslElement(
                        uid = state.nextUid++,
                        identifier = identifier,
                        type = type,
                        name = rest.getOrElse(0) { type.displayName },
                        parent = parent,
                        environment = environment,
                        instanceOf = rest.firstOrNull(),
                    )
                    state.workspace.register(instance, state.identifierContext(parent, environment))
                    readElementBody(statement.children, state, instance)
                }
                "!ref", "!element", "!extend" -> {
                    val target = state.workspace.resolve(rest.firstOrNull(), state.identifierContext(parent, environment))
                    if (target != null) readElementBody(statement.children, state, target)
                }
                "!identifiers" -> IdentifierMode.from(rest.firstOrNull())?.let { state.identifierMode = it }
                "!include" -> readInclude(statement, state) { readModelStatements(it, state, parent, environment) }
                else -> if (parent != null) elementProperty(keyword, rest, parent)
            }
        }
    }

    private fun readElementBody(statements: List<Statement>, state: State, element: DslElement) {
        if (statements.isEmpty()) return
        readModelStatements(statements, state, element, element.environment)
    }

    private fun elementProperty(keyword: String, values: List<String>, element: DslElement) {
        when (keyword) {
            "description" -> values.firstOrNull()?.let { element.description = it }
            "technology" -> values.firstOrNull()?.let { element.technology = it }
            "tag", "tags" -> values.forEach { addTags(element.tags, it) }
            else -> Unit
        }
    }

    private fun readRelationship(args: List<Token>, arrow: Int, current: DslElement?, context: IdentifierContext, state: State) {
        val sourceText = args.take(arrow).lastOrNull()?.text
        val source = when {
            sourceText == null || sourceText.equals("this", ignoreCase = true) ->
                RelationshipEndpoint.CurrentElement(current ?: return)
            else -> RelationshipEndpoint.Identifier(sourceText)
        }
        val after = tokenTexts(args.drop(arrow + 1))
        val destinationText = after.firstOrNull() ?: return
        val destination = if (destinationText.equals("this", ignoreCase = true) && current != null) {
            RelationshipEndpoint.CurrentElement(current)
        } else {
            RelationshipEndpoint.Identifier(destinationText)
        }
        state.pendingRelationships += PendingRelationship(
            source = source,
            destination = destination,
            context = context,
            description = after.getOrElse(1) { "" },
            technology = after.getOrElse(2) { "" },
            tags = listOfNotNull(after.getOrNull(3)),
        )
    }

    private fun resolveDeferred(state: State) {
        val ws = state.workspace
        for (instance in ws.elements) {
            val target = ws.resolveInstance(instance) ?: continue
            instance.name = target.name
            instance.description = target.description
            instance.technology = target.technology
        }
        for (pending in state.pendingRelationships) {
            val source = pending.source.resolve(ws, pending.context) ?: continue
            val destination = pending.destination.resolve(ws, pending.context) ?: continue
            ws.relationships += DslRelationship(source, destination, pending.description, pending.technology).also { relationship ->
                pending.tags.forEach { addTags(relationship.tags, it) }
            }
        }
    }

    private fun addTags(target: MutableSet<String>, raw: String) {
        raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { target += it }
    }

    private fun readViewStatements(statements: List<Statement>, state: State) {
        for (statement in statements) {
            val keyword = statement.keyword ?: continue
            val rest = statement.args.drop(1).map { it.text }
            val view: DslView = when (keyword) {
                "systemlandscape" -> newView(state, DslViewType.SYSTEM_LANDSCAPE, null, null, rest.firstOrNull(), rest.getOrNull(1))
                "systemcontext" -> newView(state, DslViewType.SYSTEM_CONTEXT, rest.firstOrNull(), null, rest.getOrNull(1), rest.getOrNull(2))
                "container" -> newView(state, DslViewType.CONTAINER, rest.firstOrNull(), null, rest.getOrNull(1), rest.getOrNull(2))
                "component" -> newView(state, DslViewType.COMPONENT, rest.firstOrNull(), null, rest.getOrNull(1), rest.getOrNull(2))
                "deployment" ->
                    newView(state, DslViewType.DEPLOYMENT, rest.firstOrNull(), rest.getOrNull(1), rest.getOrNull(2), rest.getOrNull(3))
                "dynamic" -> newView(state, DslViewType.DYNAMIC, rest.firstOrNull(), null, rest.getOrNull(1), rest.getOrNull(2))
                "custom" -> newView(state, DslViewType.CUSTOM, null, null, rest.firstOrNull(), rest.getOrNull(2)).also { v ->
                    rest.getOrNull(1)?.let { v.title = it }
                }
                "image" -> newView(state, DslViewType.IMAGE, rest.firstOrNull(), null, rest.getOrNull(1), null)
                "filtered" -> newView(state, DslViewType.FILTERED, null, null, rest.getOrNull(3), rest.getOrNull(4)).also { v ->
                    v.baseKey = rest.firstOrNull()
                    v.filterInclude = rest.getOrNull(1)?.lowercase() != "exclude"
                    rest.getOrNull(2)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.let { v.filterTags += it }
                }
                "!include" -> { readInclude(statement, state) { readViewStatements(it, state) }; continue }
                else -> continue
            }
            viewBody(statement.children, view)
            state.workspace.views += view
        }
    }

    private fun newView(
        state: State,
        type: DslViewType,
        scope: String?,
        environment: String?,
        key: String?,
        description: String?,
    ): DslView {
        val generatedKey = {
            val n = (state.viewCounters[type] ?: 0) + 1
            state.viewCounters[type] = n
            "${type.keyPrefix}-${n.toString().padStart(3, '0')}"
        }
        return DslView(type, key?.takeIf { it.isNotBlank() } ?: generatedKey(), scope, environment, description ?: "")
    }

    private fun viewBody(statements: List<Statement>, view: DslView) {
        for (statement in statements) {
            val arrow = statement.args.indexOfFirst { it.isArrow }
            if (view.type == DslViewType.DYNAMIC && arrow > 0) {
                val source = statement.args[arrow - 1].text
                val after = statement.args.drop(arrow + 1).map { it.text }
                after.firstOrNull()?.let { view.steps += DslDynamicStep(source, it, after.getOrElse(1) { "" }) }
                continue
            }
            if (view.type == DslViewType.DYNAMIC && statement.hasBlock && statement.args.isEmpty()) {
                viewBody(statement.children, view)
                continue
            }
            val rest = statement.args.drop(1).map { it.text }
            when (statement.keyword) {
                "include" -> if ("->" !in rest) view.includes += rest
                "exclude" -> if ("->" !in rest) view.excludes += rest
                "title" -> rest.firstOrNull()?.let { view.title = it }
                "description" -> rest.firstOrNull()?.let { view.description = it }
                "default" -> view.isDefault = true
                else -> Unit
            }
        }
    }

    private fun addGeneratedViews(ws: DslWorkspace) {
        val systems = ws.elements.filter { it.type == DslElementType.SOFTWARE_SYSTEM }
        if (ws.elements.none { it.type == DslElementType.PERSON || it.type == DslElementType.SOFTWARE_SYSTEM }) return
        ws.views += DslView(DslViewType.SYSTEM_LANDSCAPE, "SystemLandscape", generated = true).also { it.includes += "*" }
        for (system in systems) {
            val scope = ws.identifierOf(system) ?: continue
            ws.views += DslView(DslViewType.SYSTEM_CONTEXT, "SystemContext-$scope", scope, generated = true)
                .also { it.includes += "*" }
            if (ws.children(system).any { it.type == DslElementType.CONTAINER }) {
                ws.views += DslView(DslViewType.CONTAINER, "Container-$scope", scope, generated = true)
                    .also { it.includes += "*" }
            }
        }
        for (container in ws.elements.filter { it.type == DslElementType.CONTAINER }) {
            val scope = ws.identifierOf(container) ?: continue
            if (ws.children(container).any { it.type == DslElementType.COMPONENT }) {
                ws.views += DslView(DslViewType.COMPONENT, "Component-$scope", scope, generated = true)
                    .also { it.includes += "*" }
            }
        }
    }

    private companion object {
        const val MAX_INCLUDE_DEPTH = 8
    }
}
