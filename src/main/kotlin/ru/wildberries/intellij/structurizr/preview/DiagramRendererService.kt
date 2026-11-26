// Adapted from the plugin "Structurizr DSL" by Jakub Jirák, Apache License 2.0 (see THIRD_PARTY_NOTICES.md).
/* Copyright 2026 Jakub Jirák. SPDX-License-Identifier: Apache-2.0 */
package ru.wildberries.intellij.structurizr.preview

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.Computable
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import ru.wildberries.intellij.structurizr.index.DslTextParser
import ru.wildberries.intellij.structurizr.index.StructurizrWorkspaceIndex
import ru.wildberries.intellij.structurizr.language.StructurizrFileType
import ru.wildberries.intellij.structurizr.preview.dsl.DslView
import ru.wildberries.intellij.structurizr.preview.dsl.DslViewType
import ru.wildberries.intellij.structurizr.preview.dsl.DslWorkspace
import ru.wildberries.intellij.structurizr.preview.dsl.PreviewResult
import ru.wildberries.intellij.structurizr.preview.dsl.StructurizrPreviewEngine

/**
 * Project-level service that says what the preview shows for a file and renders it to SVG, for the
 * preview and the exports.
 *
 * Rendering is done by the built-in [StructurizrPreviewEngine], which honours the selected view
 * (type, scope, include/exclude) and resolves `!include` relative to the file that includes.
 */
@Service(Service.Level.PROJECT)
class DiagramRendererService(@Suppress("unused") private val project: Project) {

    private val log = Logger.getInstance(DiagramRendererService::class.java)

    /** A key made up by the preview for a view that has none of its own: the type and a number. */
    private val generated = Regex("""[A-Za-z]+-\d{3,}""")

    /**
     * Renders the given [dslContent] to SVG.
     *
     * @param dslContent the Structurizr DSL source text
     * @param viewKey    key of the view to render; `null` renders the workspace's default view
     * @param file       the file the DSL comes from, used to resolve `!include`
     * @return the SVG string, or `null` on failure
     */
    fun renderToSvg(dslContent: String, viewKey: String? = null, file: VirtualFile? = null): String? =
        render(dslContent, viewKey, file)?.svg

    /** Renders [viewKey] and also returns the views the workspace defines, for the view selector. */
    fun render(dslContent: String, viewKey: String?, file: VirtualFile?): PreviewResult? = try {
        StructurizrPreviewEngine.render(dslContent, viewKey, includeResolver(file))
    } catch (e: Exception) {
        log.warn("Failed to render Structurizr diagram", e)
        null
    }

    /**
     * What the preview shows for [file], the file selected in the editor, with the text as it is being edited.
     *
     * A workspace is shown as itself. Any other file has no diagrams of its own: what is shown is the
     * workspace that includes it, of several the one nearest to it by path and then the first by name,
     * with the file as it is being edited in the place of what is on disk. A file that no workspace
     * includes has nothing to show and says so.
     */
    fun sourceOf(file: VirtualFile): PreviewSource {
        val text = currentText(file)
        if (DslTextParser.parse(file.url, text).isWorkspace) return PreviewSource.workspace(text, file)
        if (DumbService.getInstance(project).isDumb) {
            return PreviewSource.nothing(
                "${describe(file)} has no diagrams of its own, and the workspace that includes it is looked up " +
                    "once the IDE has finished indexing."
            )
        }
        val workspace = workspaceIncluding(file)
            ?: return PreviewSource.nothing("${describe(file)} has no diagrams of its own, and no workspace includes it.")
        return PreviewSource.fragment(currentText(workspace), workspace, file)
    }

    /**
     * Renders the view [viewKey] of [source]. Without a view, or with one the workspace does not have,
     * it is the view the edited file defines when it defines one, and else the default view.
     */
    fun render(source: PreviewSource, viewKey: String?): PreviewResult? {
        val text = source.text ?: return null
        val workspace = source.workspace ?: return null
        return try {
            val parsed = StructurizrPreviewEngine.parse(text, includeResolver(workspace, source.edited))
            StructurizrPreviewEngine.render(parsed, viewKey ?: viewDefinedBy(source.edited, parsed))
        } catch (e: Exception) {
            log.warn("Failed to render Structurizr diagram", e)
            null
        }
    }

    /** What the views that [file] defines are called; for checks of the plugin. */
    internal fun viewsDefinedIn(file: VirtualFile): List<String> = viewsDefinedIn(currentText(file)).map { it.second }

    /** The workspace that includes [file]; of several, the one nearest to it by path, then the first by name. */
    private fun workspaceIncluding(file: VirtualFile): VirtualFile? =
        StructurizrWorkspaceIndex.of(project).workspace.workspacesOf(file.url)
            .minWithOrNull(compareBy<String>({ -sharedPathLength(it, file.url) }, { it }))
            ?.let { VirtualFileManager.getInstance().findFileByUrl(it) }

    /** The key of the first view of [workspace] that the file [edited] defines, which is by type and by what it is called. */
    private fun viewDefinedBy(edited: VirtualFile?, workspace: DslWorkspace): String? {
        edited ?: return null
        val defined = viewsDefinedIn(currentText(edited))
        return workspace.views.firstOrNull { defined.contains(it.type to nameOf(it)) }?.key
    }

    /**
     * The views the text defines, each by its type and what it is called: those in a `views` block of its
     * own, and those on top of it, for a file that is included into the block. A view the preview makes up
     * for a workspace without views is defined by no one.
     */
    private fun viewsDefinedIn(text: String): List<Pair<DslViewType, String>> =
        (StructurizrPreviewEngine.parse(text).views + StructurizrPreviewEngine.parse("views {\n$text\n}").views)
            .filter { !it.generated && nameOf(it).isNotBlank() }
            .map { it.type to nameOf(it) }
            .distinct()

    /** What a view is called: its `title`, else the description it is declared with, else a key of its own and not one made up for it. */
    private fun nameOf(view: DslView): String =
        view.title.ifBlank { view.description.ifBlank { view.key.takeUnless { generated.matches(it) }.orEmpty() } }

    /** How much of the path to the directory of [a] is also the beginning of [b]. */
    private fun sharedPathLength(a: String, b: String): Int {
        var i = 0
        while (i < a.length && i < b.length && a[i] == b[i]) i++
        return a.lastIndexOf('/', i)
    }

    /** The file by its path in the project, in a `<code>`. */
    private fun describe(file: VirtualFile): String = "<code>${StringUtil.escapeXmlEntities(pathInProject(file, project))}</code>"

    companion object {
        /**
         * The text to render for [file]: the editor's document when it is open (so unsaved edits are
         * exported exactly as the preview shows them), otherwise the file on disk.
         */
        fun currentText(file: VirtualFile): String =
            ApplicationManager.getApplication().runReadAction(Computable { FileDocumentManager.getInstance().getDocument(file)?.text })
                ?: String(file.contentsToByteArray(), file.charset)

        /** The path of [file] from the root of [project], as the tree of the project shows it; by its name alone when it lies elsewhere. */
        fun pathInProject(file: VirtualFile, project: Project): String {
            val roots = ProjectRootManager.getInstance(project).contentRoots.map { it.path } + listOfNotNull(project.basePath)
            val root = roots.filter { file.path.startsWith(it.trimEnd('/') + "/") }.maxByOrNull { it.length }
            return root?.let { file.path.removePrefix(it.trimEnd('/') + "/") } ?: file.name
        }

        /** Parses [file] (current editor text, `!include`s resolved) into the preview's workspace model. */
        fun workspace(file: VirtualFile): DslWorkspace = StructurizrPreviewEngine.parse(currentText(file), includeResolver(file))

        /** Retrieves the project-level singleton instance. */
        @JvmStatic
        fun getInstance(project: Project): DiagramRendererService =
            project.service()

        /**
         * Resolves `!include` targets relative to [file]'s directory. A directory includes every `.dsl`
         * file in it, as Structurizr does; remote URLs are not fetched by the preview. The text of [edited]
         * is taken as it is being edited, not as it is on disk.
         */
        fun includeResolver(file: VirtualFile?, edited: VirtualFile? = null): (String) -> String? = resolver@{ path ->
            if (path.startsWith("http://") || path.startsWith("https://")) return@resolver null
            val base = file?.parent ?: return@resolver null
            val target = base.findFileByRelativePath(path) ?: return@resolver null
            fun text(of: VirtualFile) = if (of == edited) currentText(of) else VfsUtilCore.loadText(of)
            if (target.isDirectory) {
                target.children
                    .filter { !it.isDirectory && it.fileType == StructurizrFileType }
                    .sortedBy { it.name }
                    .joinToString("\n") { text(it) }
            } else {
                text(target)
            }
        }
    }
}
