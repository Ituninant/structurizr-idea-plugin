package org.itanton.structurizr.index

import org.itanton.structurizr.model.ElementIdentifiers
import org.itanton.structurizr.model.IdentifierContext
import org.itanton.structurizr.model.IdentifierMode

internal class WorkspaceSymbols(
    root: String,
    files: Map<String, DslFileModel>,
    includes: IncludeGraph,
) {
    private val replay = Replay(files, includes).apply { visit(root) }
    val definitions: Collection<ElementIdentifiers.Entry<ElementDefinition>> get() = replay.identifiers.entries

    val relationships: Set<Pair<String, String>> by lazy {
        replay.relationships.mapNotNullTo(linkedSetOf()) { (event, context, current) ->
            val source = if (event.implicitSource) current else resolve(event.definition.source, context)?.name
            val destination = resolveEndpoint(event.definition.destination, context)?.name
            if (source == null || destination == null) null else source.lowercase() to destination.lowercase()
        }
    }

    fun contextsAt(file: String, offset: Int): List<IdentifierContext> =
        replay.contexts[file].orEmpty().map { points ->
            val exact = points.binarySearchBy(offset) { it.offset }
            points[if (exact >= 0) exact else -exact - 2].context
        }.distinct()

    fun resolve(name: String, context: IdentifierContext): ElementIdentifiers.Entry<ElementDefinition>? =
        replay.identifiers.resolve(name, context)

    fun resolveEndpoint(name: String, context: IdentifierContext): ElementIdentifiers.Entry<ElementDefinition>? =
        if (name.equals("this", ignoreCase = true)) {
            context.enclosing.firstOrNull()?.let { resolve(it, IdentifierContext()) }
        } else {
            resolve(name, context)
        }

    fun namesOf(definition: SourceLocation): Set<String> = replay.names[definition].orEmpty()

    private class Replay(
        private val files: Map<String, DslFileModel>,
        private val includes: IncludeGraph,
    ) {
        val identifiers = ElementIdentifiers<ElementDefinition>()
        val names = mutableMapOf<SourceLocation, MutableSet<String>>()
        val contexts = mutableMapOf<String, MutableList<List<ContextPoint>>>()
        val relationships = mutableListOf<ScopedRelationship>()
        private val activeFiles = mutableSetOf<String>()
        private val enclosingByName = mutableMapOf<String, List<String>>()
        private var mode = IdentifierMode.FLAT

        fun visit(file: String, enclosing: List<String> = emptyList()) {
            val model = files[file] ?: return
            if (!activeFiles.add(file)) return

            val scopes = mutableListOf(enclosing)
            val declarations = mutableMapOf<SourceLocation, String>()
            val points = mutableListOf(ContextPoint(0, IdentifierContext(mode, enclosing)))
            for (event in model.events) {
                val context = IdentifierContext(mode, scopes.last())
                when (event) {
                    is DslFileEvent.Definition -> {
                        val element = event.element
                        val name = context.qualify(element.name)
                        identifiers.register(name, element)
                        declarations[element.location] = name
                        names.getOrPut(element.location, ::linkedSetOf).add(name)
                        enclosingByName.putIfAbsent(name.lowercase(), context.enclosing)
                    }
                    is DslFileEvent.Include -> if (!event.insideView) {
                        for (target in includes.targetsOf(file, event.directive)) visit(target, context.enclosing)
                    } else {
                        for (target in includes.targetsOf(file, event.directive)) visitView(target)
                    }
                    is DslFileEvent.Mode -> mode = event.mode
                    is DslFileEvent.OpenElement -> scopes +=
                        listOfNotNull(declarations[event.definition.location]) + context.enclosing
                    is DslFileEvent.OpenExisting -> {
                        val existing = identifiers.resolve(event.identifier, context)?.name
                        scopes += if (existing == null) emptyList() else listOf(existing) + enclosingByName[existing.lowercase()].orEmpty()
                    }
                    is DslFileEvent.CloseElement -> scopes.removeLast()
                    is DslFileEvent.Relationship -> relationships += ScopedRelationship(event, context, context.enclosing.firstOrNull())
                }
                val updated = IdentifierContext(mode, scopes.last())
                if (updated != context) {
                    val point = ContextPoint(event.offset, updated)
                    if (points.last().offset == point.offset) points[points.lastIndex] = point else points += point
                }
            }
            contexts.getOrPut(file, ::mutableListOf).add(points)
            activeFiles.remove(file)
        }

        private fun visitView(file: String) {
            val model = files[file] ?: return
            if (!activeFiles.add(file)) return
            contexts.getOrPut(file, ::mutableListOf).add(listOf(ContextPoint(0, IdentifierContext(mode))))
            for (event in model.events.filterIsInstance<DslFileEvent.Include>()) {
                for (target in includes.targetsOf(file, event.directive)) visitView(target)
            }
            activeFiles.remove(file)
        }
    }

    private data class ContextPoint(val offset: Int, val context: IdentifierContext)
    private data class ScopedRelationship(
        val event: DslFileEvent.Relationship,
        val context: IdentifierContext,
        val current: String?,
    )
}
