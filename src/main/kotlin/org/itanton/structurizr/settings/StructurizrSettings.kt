package org.itanton.structurizr.settings

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import com.intellij.util.xmlb.XmlSerializerUtil

@State(name = "StructurizrSettings", storages = [Storage("structurizr.xml")])
class StructurizrSettings : PersistentStateComponent<StructurizrSettings> {
    @JvmField var autoRefreshPreview: Boolean = true
    @JvmField var previewDelayMs: Int = 500

    override fun getState(): StructurizrSettings = this

    override fun loadState(state: StructurizrSettings) {
        XmlSerializerUtil.copyBean(state, this)
    }

    companion object {
        fun getInstance(): StructurizrSettings = service()
    }
}
