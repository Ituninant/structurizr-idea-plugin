package org.itanton.structurizr.settings

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.util.xmlb.XmlSerializerUtil
import com.intellij.util.xmlb.annotations.Transient

@State(name = "StructurizrProjectSettings", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
class StructurizrProjectSettings : PersistentStateComponent<StructurizrProjectSettings> {
    @JvmField var overridePreviewSettings: Boolean = false
    @JvmField var projectPreviewDelayMs: Int = 500

    override fun getState(): StructurizrProjectSettings = this

    override fun loadState(state: StructurizrProjectSettings) {
        XmlSerializerUtil.copyBean(state, this)
    }

    @get:Transient
    val effectivePreviewDelayMs: Int
        get() = if (overridePreviewSettings) projectPreviewDelayMs else StructurizrSettings.getInstance().previewDelayMs

    companion object {
        fun getInstance(project: Project): StructurizrProjectSettings = project.service()
    }
}
