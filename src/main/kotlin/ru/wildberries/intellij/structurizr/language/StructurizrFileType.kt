package ru.wildberries.intellij.structurizr.language

import com.intellij.openapi.fileTypes.LanguageFileType
import javax.swing.Icon

/**
 * The `.dsl` files: a workspace, or a fragment that `!include` pulls into one.
 *
 * An object, not a class with its instance in a companion object: the plugin names the instance
 * `INSTANCE`, and the code compares file types with the name itself, as in
 * `file.fileType == StructurizrFileType`. With a companion object that expression is the companion,
 * never the file type, and the comparison is always false.
 */
object StructurizrFileType : LanguageFileType(StructurizrLanguage) {
    override fun getName(): String = "Structurizr DSL (WBBI)"

    override fun getDescription(): String = "Structurizr DSL workspace and its included files"

    override fun getDefaultExtension(): String = DEFAULT_EXTENSION

    override fun getIcon(): Icon = StructurizrIcons.FILE

    const val DEFAULT_EXTENSION = "dsl"
}
