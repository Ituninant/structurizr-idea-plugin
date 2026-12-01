package org.itanton.structurizr.settings

import com.intellij.ui.JBIntSpinner
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.dsl.builder.panel
import javax.swing.JPanel

class StructurizrSettingsComponent {
    private val autoRefreshCheckbox = JBCheckBox("Refresh preview while typing")
    private val previewDelaySpinner = JBIntSpinner(500, 100, 5000, 100)

    val panel: JPanel = panel {
        group("Preview") {
            row("") { cell(autoRefreshCheckbox) }
            row("Refresh delay (ms):") {
                cell(previewDelaySpinner)
                    .comment("Delay before refreshing the preview after typing")
            }
        }
    }

    fun isModified(settings: StructurizrSettings): Boolean =
        autoRefreshCheckbox.isSelected != settings.autoRefreshPreview ||
            previewDelaySpinner.number != settings.previewDelayMs

    fun applyTo(settings: StructurizrSettings) {
        settings.autoRefreshPreview = autoRefreshCheckbox.isSelected
        settings.previewDelayMs = previewDelaySpinner.number
    }

    fun resetFrom(settings: StructurizrSettings) {
        autoRefreshCheckbox.isSelected = settings.autoRefreshPreview
        previewDelaySpinner.number = settings.previewDelayMs
    }
}
