package org.itanton.structurizr.index

import java.util.concurrent.ConcurrentHashMap

internal class IncludeGraph(
    files: Map<String, DslFileModel>,
    resolve: (DslFileModel, String) -> List<String>,
) {
    private val workspaceFiles = files.values.filter { it.isWorkspace }.mapTo(LinkedHashSet()) { it.path }
    private val targetsByDirective = files.mapValues { (_, file) ->
        file.includes.distinct().associateWith { resolve(file, it.target).filter(files::containsKey).distinct() }
    }
    private val outgoing = targetsByDirective.mapValues { (_, directives) ->
        directives.values.flatten().distinct()
    }
    private val incoming = buildMap<String, MutableList<IncludeOrigin>> {
        for ((source, directives) in targetsByDirective) {
            for ((directive, targets) in directives) {
                for (target in targets) getOrPut(target, ::mutableListOf).add(IncludeOrigin(source, directive.block))
            }
        }
    }
    private val closures = ConcurrentHashMap<String, Set<String>>()
    private val enclosingBlocks = ConcurrentHashMap<String, Set<String>>()
    private val owners = ConcurrentHashMap<String, Set<String>>()

    fun filesIncludedBy(file: String): Set<String> = closures.computeIfAbsent(file) {
        buildSet {
            val pending = ArrayDeque<String>()
            pending.addLast(file)
            while (pending.isNotEmpty()) {
                val current = pending.removeLast()
                if (!add(current)) continue
                pending.addAll(outgoing[current].orEmpty().asReversed())
            }
        }
    }

    fun workspacesOf(file: String): Set<String> = owners.computeIfAbsent(file) {
        workspaceFiles.filterTo(LinkedHashSet()) { file in filesIncludedBy(it) }
    }

    fun targetsOf(file: String, directive: IncludeDirective): List<String> =
        targetsByDirective[file]?.get(directive).orEmpty()

    fun contextsOf(file: String): Set<String> = enclosingBlocks.computeIfAbsent(file) {
        buildSet {
            val pending = ArrayDeque<String>()
            val visited = mutableSetOf<String>()
            pending.addLast(file)
            while (pending.isNotEmpty()) {
                val current = pending.removeLast()
                if (!visited.add(current)) continue
                for ((source, block) in incoming[current].orEmpty()) {
                    if (block != null) {
                        add(block)
                    } else if (source !in workspaceFiles) {
                        pending.addLast(source)
                    }
                }
            }
        }
    }

    private data class IncludeOrigin(val file: String, val block: String?)
}
