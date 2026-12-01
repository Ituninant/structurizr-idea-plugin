package org.itanton.structurizr.preview

import com.intellij.openapi.Disposable
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import org.itanton.structurizr.language.StructurizrFileType
import javax.swing.JComponent

class StructurizrPreviewContent(project: Project) : Disposable {
    @Volatile
    private var currentFile: VirtualFile? = null

    internal val panel = StructurizrPreviewPanel(project) {
        val file = currentFile?.takeIf { it.isValid } ?: return@StructurizrPreviewPanel null
        DiagramRendererService.getInstance(project).sourceOf(file)
    }

    val component: JComponent get() = panel

    val trackedFile: VirtualFile? get() = currentFile

    init {
        Disposer.register(this, panel)
        project.messageBus.connect(this).subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER, object : FileEditorManagerListener {
            override fun selectionChanged(event: FileEditorManagerEvent) {
                event.newFile?.let(::track)
            }
        })
        EditorFactory.getInstance().eventMulticaster.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                val file = FileDocumentManager.getInstance().getFile(event.document) ?: return
                if (file == currentFile) panel.scheduleRefresh()
            }
        }, this)
        project.messageBus.connect(this).subscribe(DumbService.DUMB_MODE, object : DumbService.DumbModeListener {
            override fun exitDumbMode() = panel.refreshNow()
        })
        FileEditorManager.getInstance(project).selectedFiles.firstOrNull { it.fileType == StructurizrFileType }?.let(::track)
    }

    private fun track(file: VirtualFile) {
        if (file.fileType != StructurizrFileType) return
        if (file != currentFile) {
            currentFile = file
            panel.resetSelection()
            panel.refreshNow()
        }
    }

    override fun dispose() = Unit
}
