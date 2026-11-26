// Adapted from the plugin "Structurizr DSL" by Jakub Jirák, Apache License 2.0 (see THIRD_PARTY_NOTICES.md).
/* Copyright 2026 Jakub Jirák. SPDX-License-Identifier: Apache-2.0 */
package ru.wildberries.intellij.structurizr.preview

import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileEditor.TextEditor
import com.intellij.openapi.fileEditor.TextEditorWithPreview
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.pom.Navigatable

/**
 * A split editor that pairs a standard [TextEditor] with a live
 * [StructurizrPreviewFileEditor] for Structurizr DSL files.
 */
class StructurizrSplitEditor private constructor(
    private val project: Project,
    override val textEditor: TextEditor,
    private val structurizrPreview: StructurizrPreviewFileEditor,
) : TextEditorWithPreview(
    textEditor,
    structurizrPreview,
    // What the pair shows (the editor, the preview or both) is kept by the IDE under this name, in the
    // profile of the user. It is not the "Structurizr Editor" of the plugin this code comes from: a
    // layout chosen there must not decide what this plugin shows, and "Editor only" there would hide
    // a preview that works.
    EDITOR_NAME,
), TextEditor {

    constructor(project: Project, textEditor: TextEditor, file: VirtualFile) :
        this(project, textEditor, StructurizrPreviewFileEditor(project, file))

    init {
        textEditor.editor.document.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                structurizrPreview.scheduleRefresh()
            }
        }, this)
        structurizrPreview.refreshNow()
    }

    override fun getEditor(): Editor = textEditor.editor

    override fun canNavigateTo(navigatable: Navigatable): Boolean =
        textEditor.canNavigateTo(navigatable)

    override fun navigateTo(navigatable: Navigatable) {
        textEditor.navigateTo(navigatable)
    }

    private companion object {
        const val EDITOR_NAME = "Structurizr DSL WBBI Editor"
    }
}
