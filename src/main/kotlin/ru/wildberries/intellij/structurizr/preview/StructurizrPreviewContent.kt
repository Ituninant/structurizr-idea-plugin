// Adapted from the plugin "Structurizr DSL" by Jakub Jirák, Apache License 2.0 (see THIRD_PARTY_NOTICES.md).
/* Copyright 2026 Jakub Jirák. SPDX-License-Identifier: Apache-2.0 */
package ru.wildberries.intellij.structurizr.preview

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
import ru.wildberries.intellij.structurizr.language.StructurizrFileType
import javax.swing.JComponent

/**
 * Content of the Structurizr Preview tool window, where the diagrams are shown: a [StructurizrPreviewPanel]
 * that follows the `.dsl` file selected in the editor and re-renders as it is edited. A workspace is shown
 * as itself; any other file, as the workspace that includes it.
 */
class StructurizrPreviewContent(private val project: Project) : Disposable {

    @Volatile
    private var currentFile: VirtualFile? = null

    internal val panel = StructurizrPreviewPanel(project) {
        // Runs inside a read action on a background thread (see StructurizrPreviewPanel.source).
        val file = currentFile?.takeIf { it.isValid } ?: return@StructurizrPreviewPanel null
        DiagramRendererService.getInstance(project).sourceOf(file)
    }

    /** The top-level Swing component for embedding in a tool window. */
    val component: JComponent get() = panel

    /** The `.dsl` file selected in the editor, which the preview shows; null when there is none. */
    val trackedFile: VirtualFile? get() = currentFile

    init {
        Disposer.register(this, panel)
        project.messageBus.connect(this).subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER, object : FileEditorManagerListener {
            override fun selectionChanged(event: FileEditorManagerEvent) {
                event.newFile?.let { track(it) }
            }
        })
        EditorFactory.getInstance().eventMulticaster.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                val file = FileDocumentManager.getInstance().getFile(event.document) ?: return
                if (file == currentFile) panel.scheduleRefresh()
            }
        }, this)
        // Which workspace includes a file is looked up through the index of the IDE: shown once it is up to date.
        project.messageBus.connect(this).subscribe(DumbService.DUMB_MODE, object : DumbService.DumbModeListener {
            override fun exitDumbMode() = panel.refreshNow()
        })
        FileEditorManager.getInstance(project).selectedFiles.firstOrNull { it.fileType == StructurizrFileType }?.let { track(it) }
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
