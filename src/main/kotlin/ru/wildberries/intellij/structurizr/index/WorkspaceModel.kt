package ru.wildberries.intellij.structurizr.index

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentMap

/**
 * All [DslFileModel]s of a project tied together by their resolved `!include`s: the elements defined, the
 * relationships declared, and what each file can see of either.
 *
 * A file that is pulled into several workspaces (a shared model, a list of tags) sees the elements of all
 * of them: in practice such files describe the same elements, and completion is more useful with every
 * candidate than with none.
 */
class WorkspaceModel private constructor(
    private val files: Map<String, DslFileModel>,
    /** For each file the files it includes, resolved and in discovery order. */
    private val includes: Map<String, List<String>>,
    private val roots: Set<String>,
) {
    /**
     * Results of the queries, computed on first use. Highlighting reads the model from several threads
     * while completion reads it from the UI thread, so the maps are concurrent and a value is put only after
     * it is complete; a query may run twice, with the same result.
     */
    private val closures: ConcurrentMap<String, Set<String>> = ConcurrentHashMap()
    private val visible: ConcurrentMap<String, List<ElementDefinition>> = ConcurrentHashMap()
    private val declared: ConcurrentMap<String, Set<Pair<String, String>>> = ConcurrentHashMap()
    private val contexts: ConcurrentMap<String, Set<String>> = ConcurrentHashMap()

    /** The file and everything it pulls in through `!include`, in discovery order. */
    fun filesIncludedBy(file: String): Set<String> = closures.getOrCompute(file) {
        buildSet {
            fun visit(current: String) {
                if (add(current)) includes[current]?.forEach(::visit)
            }
            visit(file)
        }
    }

    /** Workspace files whose includes lead to [file]. */
    fun workspacesOf(file: String): Set<String> = roots.filterTo(LinkedHashSet()) { filesIncludedBy(it).contains(file) }

    /** Files that belong to the same workspaces as [file]; a file outside every workspace forms its own. */
    fun filesVisibleFrom(file: String): Set<String> {
        val owners = workspacesOf(file).ifEmpty { setOf(file) }
        return buildSet { owners.forEach { addAll(filesIncludedBy(it)) } }
    }

    /**
     * Keywords of the blocks that [file] is included in, lower case: `model`, `styles`… A fragment that is
     * only ever pulled into `model` blocks is model content, even though it has no block of its own.
     *
     * An `!include` at the top level of a file passes that file's own contexts on: a fragment pulled in by a
     * fragment that in turn is pulled into `model` is model content too. A workspace root yields an empty set.
     */
    fun includeContextsOf(file: String): Set<String> = contexts.getOrCompute(file) { contextsOf(file, HashSet()) }

    private fun contextsOf(file: String, seen: MutableSet<String>): Set<String> = buildSet {
        for (model in files.values) {
            model.includes.indices.filter { resolved(model, model.includes[it]) == file }.forEach { i ->
                val block = model.includeContexts[i]
                if (block != null) {
                    // Included inside that block.
                    add(block.lowercase())
                } else if (!model.isWorkspace && seen.add(model.path)) {
                    // Included at the top level of a fragment: the same blocks as the fragment's.
                    addAll(contextsOf(model.path, seen))
                }
            }
        }
    }

    private fun resolved(model: DslFileModel, target: String): String? {
        val index = model.includes.indexOf(target)
        return includes[model.path]?.getOrNull(index)
    }

    /** Every element defined in the files visible from [file], by first definition. */
    fun elementsVisibleFrom(file: String): List<ElementDefinition> = visible.getOrCompute(file) {
        (listOf(file) + filesVisibleFrom(file).minus(file)).flatMap { files[it]?.definitions.orEmpty() }.distinctBy { it.name }
    }

    /**
     * The relationships that the files visible from [file] declare, each by the identifiers of its ends, lower
     * case. A file that goes into a view declares none: the relationships in it are used there.
     */
    fun relationshipsVisibleFrom(file: String): Set<Pair<String, String>> = declared.getOrCompute(file) {
        (listOf(file) + filesVisibleFrom(file).minus(file))
            .filter { model -> includeContextsOf(model).none { it in VIEW_BLOCKS } }
            .flatMap { files[it]?.relationships.orEmpty() }
            .map { lastPart(it.source) to lastPart(it.destination) }
            .toSet()
    }

    /**
     * True when the model declares a relationship from [source] to [destination] as seen from [from]. The ends
     * are compared by their last part, as a reference is resolved by the last part of a dotted identifier.
     */
    fun hasRelationship(source: String, destination: String, from: String): Boolean =
        (lastPart(source) to lastPart(destination)) in relationshipsVisibleFrom(from)

    private fun lastPart(identifier: String): String = identifier.lowercase().substringAfterLast('.')

    /** The element called [name] as seen from [from]: exact identifier first, then the last part of a dotted one. */
    fun definitionOf(name: String, from: String): ElementDefinition? =
        elementsVisibleFrom(from).firstOrNull { it.name == name }
            ?: elementsVisibleFrom(from).firstOrNull { it.name == name.substringAfterLast('.') }

    val allFiles: Collection<DslFileModel> get() = files.values

    companion object {
        /**
         * @param resolve maps an `!include` target as written in [DslFileModel.includes] to the files it means,
         * relative to the including file; directories are already expanded, URLs yield nothing.
         */
        fun build(models: Collection<DslFileModel>, resolve: (DslFileModel, String) -> List<String>): WorkspaceModel {
            val byPath = models.associateBy { it.path }
            val includes = HashMap<String, List<String>>()
            for (model in models) {
                includes[model.path] = model.includes.flatMap { resolve(model, it) }.filter { byPath.containsKey(it) }.distinct()
            }
            return WorkspaceModel(byPath, includes, models.filter { it.isWorkspace }.mapTo(LinkedHashSet()) { it.path })
        }
    }
}

private inline fun <K, V> ConcurrentMap<K, V>.getOrCompute(key: K, compute: () -> V): V {
    this[key]?.let { return it }
    return compute().also { putIfAbsent(key, it) }
}
