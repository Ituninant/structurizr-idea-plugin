package org.itanton.structurizr.files

import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VirtualFile

internal fun String.isHttpUrl(): Boolean = when (substringBefore("://", missingDelimiterValue = "").lowercase()) {
    "http", "https" -> true
    else -> false
}

internal fun VirtualFile.pathInProject(project: Project): String {
    val roots = ProjectRootManager.getInstance(project).contentRoots.map { it.path } + listOfNotNull(project.basePath)
    val prefix = roots.asSequence()
        .map { it.trimEnd('/') + "/" }
        .filter { path.startsWith(it) }
        .maxByOrNull { it.length }
    return if (prefix == null) name else path.removePrefix(prefix)
}
