package org.itanton.structurizr.settings

import com.intellij.openapi.options.Configurable
import javax.swing.JComponent

class StructurizrSettingsConfigurable : Configurable {
    private var settingsComponent: StructurizrSettingsComponent? = null

    override fun getDisplayName(): String = "Structurizr DSL"

    override fun createComponent(): JComponent {
        val component = StructurizrSettingsComponent()
        settingsComponent = component
        return component.panel
    }

    override fun isModified(): Boolean {
        val settings = StructurizrSettings.getInstance()
        return settingsComponent?.isModified(settings) ?: false
    }

    override fun apply() {
        val settings = StructurizrSettings.getInstance()
        settingsComponent?.applyTo(settings)
    }

    override fun reset() {
        val settings = StructurizrSettings.getInstance()
        settingsComponent?.resetFrom(settings)
    }

    override fun disposeUIResources() {
        settingsComponent = null
    }
}
