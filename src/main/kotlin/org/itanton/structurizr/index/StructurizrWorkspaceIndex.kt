package org.itanton.structurizr.index

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import org.itanton.structurizr.files.isHttpUrl
import org.itanton.structurizr.language.StructurizrFileType
import org.itanton.structurizr.language.StructurizrIdentifierAssignment
import org.itanton.structurizr.language.StructurizrTokenTypes

@Service(Service.Level.PROJECT)
class StructurizrWorkspaceIndex(private val project: Project) {
    @Volatile
    private var snapshot: WorkspaceSnapshot? = null

    val workspace: WorkspaceModel
        get() {
            val files = dslFiles().associateBy { it.url }
            val documentManager = FileDocumentManager.getInstance()
            val documents = files.mapValues { (_, file) -> documentManager.getCachedDocument(file) }
            val revisions = files.mapValues { (url, file) ->
                val document = documents[url]
                FileRevision(file, file.modificationStamp, document?.modificationStamp)
            }
            val previous = snapshot
            if (previous != null && previous.revisions == revisions) return previous.workspace

            val parsed = files.mapValues { (url, file) ->
                ProgressManager.checkCanceled()
                val cached = previous?.files?.get(url)
                if (cached != null && previous.revisions[url] == revisions[url]) cached
                else DslTextParser.parse(url, documents[url]?.immutableCharSequence?.toString() ?: VfsUtilCore.loadText(file))
            }
            val workspace = WorkspaceModel.build(parsed.values) { including, target ->
                resolve(files.getValue(including.path), target)
            }
            snapshot = WorkspaceSnapshot(revisions, parsed, workspace)
            return workspace
        }

    fun elementsVisibleFrom(file: PsiFile): List<ElementDefinition> =
        file.virtualFile?.let { workspace.elementsVisibleFrom(it.url) }.orEmpty()

    fun definitionAt(location: SourceLocation): PsiElement? {
        val virtualFile = VirtualFileManager.getInstance().findFileByUrl(location.file) ?: return null
        val psiFile = PsiManager.getInstance(project).findFile(virtualFile) ?: return null
        val word = psiFile.findElementAt(location.offset)?.takeIf { it.node.elementType == StructurizrTokenTypes.WORD } ?: return null
        return word.parent as? StructurizrIdentifierAssignment ?: word
    }

    private fun dslFiles(): Collection<VirtualFile> =
        FilenameIndex.getAllFilesByExt(project, StructurizrFileType.DEFAULT_EXTENSION, GlobalSearchScope.projectScope(project))

    private fun resolve(including: VirtualFile, target: String): List<String> {
        if (target.isHttpUrl()) return emptyList()
        val base = including.parent ?: return emptyList()
        val resolved = VfsUtil.findRelativeFile(target, base) ?: return emptyList()
        return if (resolved.isDirectory) {
            resolved.children
                .filter { !it.isDirectory && it.extension.equals(StructurizrFileType.DEFAULT_EXTENSION, ignoreCase = true) }
                .sortedBy { it.name }
                .map { it.url }
        } else {
            listOf(resolved.url)
        }
    }

    private data class FileRevision(val file: VirtualFile, val fileStamp: Long, val documentStamp: Long?)

    private data class WorkspaceSnapshot(
        val revisions: Map<String, FileRevision>,
        val files: Map<String, DslFileModel>,
        val workspace: WorkspaceModel,
    )

    companion object {
        fun of(project: Project): StructurizrWorkspaceIndex = project.service()
    }
}
