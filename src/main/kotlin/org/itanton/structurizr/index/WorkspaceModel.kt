package org.itanton.structurizr.index

import org.itanton.structurizr.model.ElementIdentifiers
import org.itanton.structurizr.model.IdentifierContext
import org.itanton.structurizr.model.IdentifierMode
import java.util.concurrent.ConcurrentHashMap

class WorkspaceModel private constructor(
    private val files: Map<String, DslFileModel>,
    private val includes: IncludeGraph,
) {
    private val symbols = ConcurrentHashMap<String, WorkspaceSymbols>()
    private val visibleElements = ConcurrentHashMap<String, List<ElementDefinition>>()
    private val customTypes = ConcurrentHashMap<String, Set<String>>()

    fun filesIncludedBy(file: String): Set<String> = includes.filesIncludedBy(file)

    fun workspacesOf(file: String): Set<String> = includes.workspacesOf(file)

    fun filesVisibleFrom(file: String): Set<String> {
        val owners = workspacesOf(file).ifEmpty { setOf(file) }
        return buildSet { owners.forEach { addAll(filesIncludedBy(it)) } }
    }

    fun includeContextsOf(file: String): Set<String> = includes.contextsOf(file)

    fun elementsVisibleFrom(file: String): List<ElementDefinition> = visibleElements.computeIfAbsent(file) {
        workspaceSymbols(file).flatMap { it.definitions }.map { it.value }.distinctBy { it.location }
            .sortedBy { it.location.file != file }
    }

    internal fun customElementTypes(file: String): Set<String> = customTypes.computeIfAbsent(file) {
        elementsVisibleFrom(file).map { it.kind.lowercase() }.filterNotTo(linkedSetOf()) { it in ElementDefinition.ELEMENT_KEYWORDS }
    }

    fun relationshipsVisibleFrom(file: String): Set<Pair<String, String>> =
        workspaceSymbols(file).flatMapTo(linkedSetOf()) { it.relationships }

    fun hasRelationship(source: String, destination: String, from: String, offset: Int = 0): Boolean =
        workspaceSymbols(from).any { workspace ->
            workspace.contextsAt(from, offset).any context@{ context ->
                val start = workspace.resolveEndpoint(source, context) ?: return@context false
                val end = workspace.resolveEndpoint(destination, context) ?: return@context false
                (start.name.lowercase() to end.name.lowercase()) in workspace.relationships
            }
        }

    fun definitionOf(name: String, from: String, offset: Int = 0): ElementDefinition? =
        resolve(name, from, offset).map { it.value }.distinctBy { it.location }.singleOrNull()

    internal fun containsDefinition(name: String, from: String, offset: Int): Boolean = resolve(name, from, offset).isNotEmpty()

    internal fun containsEndpoint(name: String, from: String, offset: Int): Boolean =
        resolveEndpoint(name, from, offset).isNotEmpty()

    internal fun endpointDefinition(name: String, from: String, offset: Int): ElementDefinition? =
        resolveEndpoint(name, from, offset).distinctBy { it.location }.singleOrNull()

    internal fun definitionOfSegment(name: String, segmentEnd: Int, from: String, offset: Int): ElementDefinition? {
        if (segmentEnd == name.length) return definitionOf(name, from, offset)
        val suffix = name.length - segmentEnd
        return workspaceSymbols(from).flatMap { workspace ->
            workspace.contextsAt(from, offset).mapNotNull { context ->
                val resolved = workspace.resolve(name, context) ?: return@mapNotNull null
                workspace.resolve(resolved.name.dropLast(suffix), IdentifierContext())?.value
            }
        }.distinctBy { it.location }.singleOrNull()
    }

    internal fun completionElements(file: String, offset: Int): List<ElementIdentifiers.Entry<ElementDefinition>> {
        val workspaces = workspaceSymbols(file).associateWith { it.contextsAt(file, offset) }
        val names = workspaces.flatMap { (workspace, contexts) ->
            val scopes = contexts.filter { it.mode == IdentifierMode.HIERARCHICAL }.flatMap { it.enclosing }.distinct()
            workspace.definitions.flatMap { entry ->
                val aliases = scopes.mapNotNull { parent ->
                    val prefix = "$parent."
                    if (entry.name.startsWith(prefix, ignoreCase = true)) entry.name.drop(prefix.length) else null
                }
                listOf(entry.name) + aliases
            }
        }
        return names.distinctBy { it.lowercase() }.mapNotNull { name ->
            val definition = workspaces.flatMap { (workspace, contexts) ->
                contexts.mapNotNull { workspace.resolve(name, it)?.value }
            }.distinctBy { it.location }.singleOrNull()
            definition?.let { ElementIdentifiers.Entry(name, it) }
        }
    }

    internal fun conflictingDefinition(file: String, offset: Int, newName: String): ElementDefinition? {
        val declaration = files[file]?.definitions?.firstOrNull { it.location.offset == offset }?.location ?: return null
        return workspaceSymbols(file).firstNotNullOfOrNull { workspace ->
            workspace.namesOf(declaration).firstNotNullOfOrNull { current ->
                val prefix = current.substringBeforeLast('.', "")
                val qualified = if (prefix.isEmpty()) newName else "$prefix.$newName"
                workspace.resolve(qualified, IdentifierContext())?.value?.takeIf { it.location != declaration }
            }
        }
    }

    private fun resolve(name: String, file: String, offset: Int): List<ElementIdentifiers.Entry<ElementDefinition>> =
        workspaceSymbols(file).flatMap { workspace ->
            workspace.contextsAt(file, offset).mapNotNull { workspace.resolve(name, it) }
        }

    private fun resolveEndpoint(name: String, file: String, offset: Int): List<ElementDefinition> =
        workspaceSymbols(file).flatMap { workspace ->
            workspace.contextsAt(file, offset).mapNotNull { workspace.resolveEndpoint(name, it)?.value }
        }

    private fun workspaceSymbols(file: String): List<WorkspaceSymbols> = workspacesOf(file).ifEmpty { setOf(file) }
        .map { root -> symbols.computeIfAbsent(root) { WorkspaceSymbols(it, files, includes) } }

    companion object {
        fun build(models: Collection<DslFileModel>, resolve: (DslFileModel, String) -> List<String>): WorkspaceModel {
            val byPath = models.associateBy { it.path }
            return WorkspaceModel(byPath, IncludeGraph(byPath, resolve))
        }
    }
}
