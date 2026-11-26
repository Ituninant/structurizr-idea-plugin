// Adapted from the plugin "Structurizr DSL" by Jakub Jirák, Apache License 2.0 (see THIRD_PARTY_NOTICES.md).
/* Copyright 2026 Jakub Jirák. SPDX-License-Identifier: Apache-2.0 */
package ru.wildberries.intellij.structurizr.actions

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.project.DumbAware
import ru.wildberries.intellij.structurizr.language.StructurizrFileType
import ru.wildberries.intellij.structurizr.preview.StructurizrPreviewPanel

/**
 * Action that refreshes the Structurizr diagram preview.
 */
class RefreshPreviewAction : AnAction(), DumbAware {

    /** Refreshes the preview for the current editor and file. */
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        StructurizrPreviewPanel.refreshAll(project)
    }

    /** Enables the action only for Structurizr DSL files. */
    override fun update(e: AnActionEvent) {
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE)
        e.presentation.isEnabled = file?.fileType == StructurizrFileType
    }
}
