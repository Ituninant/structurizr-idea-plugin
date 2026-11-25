package ru.wildberries.intellij.structurizr.index

/**
 * All [DslFileModel]s of a project tied together by their resolved `!include`s.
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
    private val closures = HashMap<String, Set<String>>()
    private val visible = HashMap<String, List<ElementDefinition>>()
    private val contexts = HashMap<String, Set<String>>()

    /** The file and everything it pulls in through `!include`, in discovery order. */
    fun filesIncludedBy(file: String): Set<String> = closures.getOrPut(file) {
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
     * Keywords of the blocks that [file] is included in, lower case: `model`, `views`… A fragment that is
     * only ever pulled into `model` blocks is model content, even though it has no block of its own.
     * Direct includes of [file] only; a workspace root yields an empty set.
     */
    fun includeContextsOf(file: String): Set<String> = contexts.getOrPut(file) {
        files.values.flatMap { model ->
            model.includes.indices.filter { resolved(model, model.includes[it]) == file }.mapNotNull { model.includeContexts[it]?.lowercase() }
        }.toSet()
    }

    private fun resolved(model: DslFileModel, target: String): String? {
        val index = model.includes.indexOf(target)
        return includes[model.path]?.getOrNull(index)
    }

    /** Every element defined in the files visible from [file], by first definition. */
    fun elementsVisibleFrom(file: String): List<ElementDefinition> = visible.getOrPut(file) {
        (listOf(file) + filesVisibleFrom(file).minus(file)).flatMap { files[it]?.definitions.orEmpty() }.distinctBy { it.name }
    }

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
