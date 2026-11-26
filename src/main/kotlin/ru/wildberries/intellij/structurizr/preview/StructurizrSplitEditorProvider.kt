// Adapted from the plugin "Structurizr DSL" by Jakub Jirák, Apache License 2.0 (see THIRD_PARTY_NOTICES.md).
/* Copyright 2026 Jakub Jirák. SPDX-License-Identifier: Apache-2.0 */
package ru.wildberries.intellij.structurizr.preview

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.fileEditor.TextEditor
import com.intellij.openapi.fileEditor.impl.text.TextEditorProvider
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import ru.wildberries.intellij.structurizr.settings.StructurizrSettings
import com.intellij.openapi.vfs.VirtualFile
import ru.wildberries.intellij.structurizr.language.StructurizrFileType

/**
 * Provides a split editor (text + preview) for Structurizr DSL files.
 */
class StructurizrSplitEditorProvider : FileEditorProvider, DumbAware {

    private val log = Logger.getInstance(StructurizrSplitEditorProvider::class.java)

    /** Accepts only files whose type matches [StructurizrFileType]. */
    override fun accept(project: Project, file: VirtualFile): Boolean =
        file.fileType == StructurizrFileType

    /**
     * Creates a [StructurizrSplitEditor] wrapping the default text editor.
     *
     * This provider hides the default editor ([FileEditorPolicy.HIDE_DEFAULT_EDITOR]), so throwing
     * here would leave the file with no editor at all — the tab flashes open and closes again.
     * If the preview half cannot be built, the plain text editor is returned instead.
     */
    override fun createEditor(project: Project, file: VirtualFile): FileEditor {
        val textEditor = TextEditorProvider.getInstance().createEditor(project, file) as TextEditor
        if (!StructurizrSettings.getInstance().enableLivePreview) return textEditor
        return try {
            StructurizrSplitEditor(project, textEditor, file)
        } catch (e: LinkageError) {
            log.warn("Diagram preview unavailable; opening $file in the plain text editor", e)
            textEditor
        } catch (e: Exception) {
            log.warn("Failed to create the Structurizr split editor; opening $file in the plain text editor", e)
            textEditor
        }
    }

    override fun getEditorTypeId(): String = "structurizr-split-editor"

    override fun getPolicy(): FileEditorPolicy = FileEditorPolicy.HIDE_DEFAULT_EDITOR
}
