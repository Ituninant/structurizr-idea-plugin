package org.itanton.structurizr.settings

import com.intellij.openapi.options.Configurable
import com.intellij.openapi.project.Project
import javax.swing.JComponent

class StructurizrProjectSettingsConfigurable(private val project: Project) : Configurable {
    private var settingsComponent: StructurizrProjectSettingsComponent? = null

    override fun getDisplayName(): String = "Structurizr DSL"

    override fun createComponent(): JComponent {
        val component = StructurizrProjectSettingsComponent()
        settingsComponent = component
        return component.panel
    }

    override fun isModified(): Boolean {
        val settings = StructurizrProjectSettings.getInstance(project)
        return settingsComponent?.isModified(settings) ?: false
    }

    override fun apply() {
        val settings = StructurizrProjectSettings.getInstance(project)
        settingsComponent?.applyTo(settings)
    }

    override fun reset() {
        val settings = StructurizrProjectSettings.getInstance(project)
        settingsComponent?.resetFrom(settings)
    }

    override fun disposeUIResources() {
        settingsComponent = null
    }
}
