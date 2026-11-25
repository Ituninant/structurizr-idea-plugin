package ru.wildberries.intellij.structurizr.language

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.openapi.fileTypes.FileType
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiElement

class StructurizrFile(viewProvider: FileViewProvider) : PsiFileBase(viewProvider, StructurizrLanguage) {
    /** Top-level statements of the file: blocks, comments are not included. */
    val statements: List<PsiElement>
        get() = significantChildren().filter { it.firstChild != null }

    override fun getFileType(): FileType = StructurizrFileType.INSTANCE

    override fun toString(): String = "Structurizr DSL file"
}
