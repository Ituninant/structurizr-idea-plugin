package org.itanton.structurizr.language

import com.intellij.lang.Language
import java.io.Serial
import java.io.Serializable

object StructurizrLanguage : Language("StructurizrDsl") {
    override fun getDisplayName(): String = "Structurizr DSL"

    @Serial
    private fun readResolve(): Any = StructurizrLanguage

    @Serial
    private fun writeReplace(): Any = SerializedLanguage()

    private class SerializedLanguage : Serializable {
        @Serial
        private fun readResolve(): Any = StructurizrLanguage

        private companion object {
            const val serialVersionUID = 1L
        }
    }
}
