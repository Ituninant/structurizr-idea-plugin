package org.itanton.structurizr.language

import com.intellij.openapi.fileTypes.LanguageFileType
import javax.swing.Icon

object StructurizrFileType : LanguageFileType(StructurizrLanguage) {
    override fun getName(): String = "Structurizr DSL"

    override fun getDescription(): String = "Structurizr DSL workspace and its included files"

    override fun getDefaultExtension(): String = DEFAULT_EXTENSION

    override fun getIcon(): Icon = StructurizrIcons.FILE

    const val DEFAULT_EXTENSION = "dsl"
}
