package ru.wildberries.intellij.structurizr.language

import com.intellij.openapi.fileTypes.LanguageFileType
import javax.swing.Icon

class StructurizrFileType : LanguageFileType(StructurizrLanguage) {
    override fun getName(): String = "Structurizr DSL (WBBI)"

    override fun getDescription(): String = "Structurizr DSL workspace and its included files"

    override fun getDefaultExtension(): String = DEFAULT_EXTENSION

    override fun getIcon(): Icon = StructurizrIcons.FILE

    companion object {
        @JvmField
        val INSTANCE = StructurizrFileType()

        const val DEFAULT_EXTENSION = "dsl"
    }
}
