package org.itanton.structurizr.settings

import com.intellij.ui.JBIntSpinner
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.dsl.builder.panel
import javax.swing.JPanel

class StructurizrProjectSettingsComponent {
    private val overridePreviewCheckbox = JBCheckBox("Override global preview settings")
    private val projectPreviewDelaySpinner = JBIntSpinner(500, 100, 5000, 100)

    val panel: JPanel = panel {
        group("Preview") {
            row("") { cell(overridePreviewCheckbox) }
            row("Preview delay (ms):") { cell(projectPreviewDelaySpinner) }
        }
        row("") {
            comment("Project settings override global Structurizr DSL settings.")
        }
    }

    fun isModified(settings: StructurizrProjectSettings): Boolean =
        overridePreviewCheckbox.isSelected != settings.overridePreviewSettings ||
            projectPreviewDelaySpinner.number != settings.projectPreviewDelayMs

    fun applyTo(settings: StructurizrProjectSettings) {
        settings.overridePreviewSettings = overridePreviewCheckbox.isSelected
        settings.projectPreviewDelayMs = projectPreviewDelaySpinner.number
    }

    fun resetFrom(settings: StructurizrProjectSettings) {
        overridePreviewCheckbox.isSelected = settings.overridePreviewSettings
        projectPreviewDelaySpinner.number = settings.projectPreviewDelayMs
    }
}
