package ru.wildberries.intellij.structurizr

import com.intellij.openapi.application.ApplicationManager

/** Constants shared by the plugin's components. */
object BuildInfo {
    const val PLUGIN_ID = "ru.wildberries.intellij.structurizr"

    /** True when running inside the IntelliJ test framework rather than a real IDE. */
    fun isUnitTestMode(): Boolean = ApplicationManager.getApplication().isUnitTestMode
}
