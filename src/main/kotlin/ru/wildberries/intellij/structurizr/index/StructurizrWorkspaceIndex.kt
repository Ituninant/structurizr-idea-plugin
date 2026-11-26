package ru.wildberries.intellij.structurizr.index

import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import ru.wildberries.intellij.structurizr.language.StructurizrFileType
import ru.wildberries.intellij.structurizr.language.StructurizrIdentifierAssignment
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service

/**
 * The [WorkspaceModel] of a project, fed from the virtual file system.
 *
 * Call it from a read action. The model is rebuilt whenever a DSL file changes on disk or in an open editor.
 */
@Service(Service.Level.PROJECT)
class StructurizrWorkspaceIndex(private val project: Project) {
    private var files: Map<String, VirtualFile> = emptyMap()
    private var signature = Int.MIN_VALUE
    private var current: WorkspaceModel = WorkspaceModel.build(emptyList()) { _, _ -> emptyList() }

    /** All DSL files of the project tied together by their `!include`s. */
    val workspace: WorkspaceModel
        get() {
            val latest = dslFiles().associateBy { it.url }
            val latestSignature = latest.entries.fold(17) { acc, (url, file) ->
                acc * 31 + url.hashCode() + (stampOf(file) * 31).toInt()
            }
            if (latestSignature != signature || latest.keys != files.keys) {
                val parsed = latest.mapValues { (_, file) -> DslTextParser.parse(file.url, textOf(file)) }
                files = latest
                signature = latestSignature
                current = WorkspaceModel.build(parsed.values) { including, target -> resolve(including, target) }
            }
            return current
        }

    /** Elements that completion and navigation may offer in [file]. */
    fun elementsVisibleFrom(file: PsiFile): List<ElementDefinition> = workspace.elementsVisibleFrom(file.virtualFile.url)

    /**
     * The definition at [location] in the PSI, wherever the file lives: the assignment whose identifier is
     * the word there, or the word itself where the tree has nothing around it.
     */
    fun definitionAt(location: SourceLocation): PsiElement? {
        val virtualFile = files[location.file] ?: return null
        val psiFile = PsiManager.getInstance(project).findFile(virtualFile) ?: return null
        val word = psiFile.findElementAt(location.offset)?.takeIf { it.node.elementType == StructurizrTokenTypes.WORD } ?: return null
        return word.parent as? StructurizrIdentifierAssignment ?: word
    }

    private fun dslFiles(): Collection<VirtualFile> =
        FilenameIndex.getAllFilesByExt(project, StructurizrFileType.DEFAULT_EXTENSION, GlobalSearchScope.projectScope(project))

    private fun stampOf(file: VirtualFile): Long {
        val document = FileDocumentManager.getInstance().getDocument(file)
        return file.modificationStamp + (document?.modificationStamp ?: 0L)
    }

    /** The text as it is being edited; unsaved changes count. */
    private fun textOf(file: VirtualFile): String {
        val document: Document? = FileDocumentManager.getInstance().getDocument(file)
        return document?.text ?: VfsUtilCore.loadText(file)
    }

    /** `!include` targets are relative to the including file; a directory means its DSL files, by name. */
    private fun resolve(including: DslFileModel, target: String): List<String> {
        if (target.startsWith("http://", ignoreCase = true) || target.startsWith("https://", ignoreCase = true)) return emptyList()
        val base = files[including.path]?.parent ?: return emptyList()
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

    companion object {
        fun of(project: Project): StructurizrWorkspaceIndex = project.service()
    }
}
