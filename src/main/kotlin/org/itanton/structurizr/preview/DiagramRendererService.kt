package org.itanton.structurizr.preview

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.ControlFlowException
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Computable
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import org.itanton.structurizr.files.isHttpUrl
import org.itanton.structurizr.files.pathInProject
import org.itanton.structurizr.index.DslTextParser
import org.itanton.structurizr.index.StructurizrWorkspaceIndex
import org.itanton.structurizr.language.StructurizrFileType
import org.itanton.structurizr.preview.dsl.DslView
import org.itanton.structurizr.preview.dsl.DslViewType
import org.itanton.structurizr.preview.dsl.DslWorkspace
import org.itanton.structurizr.preview.dsl.PreviewResult
import org.itanton.structurizr.preview.dsl.ResolvedInclude
import org.itanton.structurizr.preview.dsl.StructurizrPreviewEngine
import java.util.concurrent.CancellationException

@Service(Service.Level.PROJECT)
class DiagramRendererService(private val project: Project) {
    private val log = Logger.getInstance(DiagramRendererService::class.java)

    fun render(dslContent: String, viewKey: String?, file: VirtualFile?): PreviewResult? = renderSafely {
        StructurizrPreviewEngine.render(dslContent, viewKey, includeResolver(file))
    }

    fun sourceOf(file: VirtualFile): PreviewSource {
        val text = currentText(file)
        if (DslTextParser.parse(file.url, text).isWorkspace) return PreviewSource.Workspace(text, file)
        if (DumbService.getInstance(project).isDumb) {
            return PreviewSource.Unavailable(
                "${describe(file)} has no diagrams of its own, and the workspace that includes it is looked up " +
                    "once the IDE has finished indexing."
            )
        }
        val workspace = workspaceIncluding(file)
            ?: return PreviewSource.Unavailable("${describe(file)} has no diagrams of its own, and no workspace includes it.")
        return PreviewSource.Workspace(currentText(workspace), workspace, editedFragment = file)
    }

    fun render(source: PreviewSource.Workspace, viewKey: String?): PreviewResult? = renderSafely {
        val parsed = StructurizrPreviewEngine.parse(source.text, includeResolver(source.file, source.editedFragment))
        val selectedKey = parsed.findView(viewKey)?.key ?: viewDefinedBy(source.editedFragment, parsed)
        StructurizrPreviewEngine.render(parsed, selectedKey)
    }

    private inline fun renderSafely(render: () -> PreviewResult): PreviewResult? = try {
        render()
    } catch (e: Exception) {
        if (e is ControlFlowException || e is CancellationException) throw e
        log.warn("Failed to render Structurizr diagram", e)
        null
    }

    internal fun viewsDefinedIn(file: VirtualFile): List<String> = viewsDefinedIn(currentText(file)).map { it.name }
    private fun workspaceIncluding(file: VirtualFile): VirtualFile? =
        StructurizrWorkspaceIndex.of(project).workspace.workspacesOf(file.url)
            .minWithOrNull(compareBy({ -sharedPathLength(it, file.url) }, { it }))
            ?.let { VirtualFileManager.getInstance().findFileByUrl(it) }

    private fun viewDefinedBy(edited: VirtualFile?, workspace: DslWorkspace): String? {
        edited ?: return null
        return viewDefinedInFragment(currentText(edited), workspace)
    }

    private fun sharedPathLength(a: String, b: String): Int {
        var i = 0
        while (i < a.length && i < b.length && a[i] == b[i]) i++
        return a.lastIndexOf('/', i - 1)
    }

    private fun describe(file: VirtualFile): String = "<code>${StringUtil.escapeXmlEntities(file.pathInProject(project))}</code>"

    companion object {
        private val generated = Regex("""[A-Za-z]+-\d{3,}""")

        /**
         * The key of the workspace view that the edited fragment defines. Views are matched by
         * their explicit key first, so two views that share a title but differ in key are not
         * confused; the title, description or human key falls back to matching by name.
         */
        internal fun viewDefinedInFragment(fragmentText: String, workspace: DslWorkspace): String? {
            val defined = viewsDefinedIn(fragmentText)
            return workspace.views.firstOrNull { view -> defined.any { it.type == view.type && it.key == view.key } }?.key
                ?: workspace.views.firstOrNull { view -> defined.any { it.type == view.type && it.name == nameOf(view) } }?.key
        }

        private class DefinedView(val type: DslViewType, val key: String, val name: String)

        private fun viewsDefinedIn(text: String): List<DefinedView> =
            (StructurizrPreviewEngine.parse(text).views + StructurizrPreviewEngine.parse("views {\n$text\n}").views)
                .filter { !it.generated && nameOf(it).isNotBlank() }
                .map { DefinedView(it.type, it.key, nameOf(it)) }
                .distinct()

        private fun nameOf(view: DslView): String =
            view.title.ifBlank { view.description.ifBlank { view.key.takeUnless { generated.matches(it) }.orEmpty() } }

        fun currentText(file: VirtualFile): String =
            ApplicationManager.getApplication().runReadAction(Computable { FileDocumentManager.getInstance().getDocument(file)?.text })
                ?: String(file.contentsToByteArray(), file.charset)

        fun workspace(file: VirtualFile): DslWorkspace = StructurizrPreviewEngine.parse(currentText(file), includeResolver(file))

        @JvmStatic
        fun getInstance(project: Project): DiagramRendererService = project.service()

        fun includeResolver(file: VirtualFile?, edited: VirtualFile? = null): (String) -> ResolvedInclude? = resolver@{ path ->
            ProgressManager.checkCanceled()
            if (path.isHttpUrl()) return@resolver null
            val base = file?.parent ?: return@resolver null
            val target = base.findFileByRelativePath(path) ?: return@resolver null
            fun text(of: VirtualFile): String {
                ProgressManager.checkCanceled()
                return if (of == edited) currentText(of) else VfsUtilCore.loadText(of)
            }
            if (target.isDirectory) {
                ResolvedInclude(
                    target.children
                        .filter { !it.isDirectory && it.fileType == StructurizrFileType }
                        .sortedBy { it.name }
                        .joinToString("\n") { text(it) },
                    isDirectory = true,
                )
            } else {
                ResolvedInclude(text(target))
            }
        }
    }
}
