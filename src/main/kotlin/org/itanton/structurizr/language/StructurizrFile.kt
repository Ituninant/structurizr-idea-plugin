package org.itanton.structurizr.language

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.openapi.fileTypes.FileType
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiElement

class StructurizrFile(viewProvider: FileViewProvider) : PsiFileBase(viewProvider, StructurizrLanguage) {
    val statements: List<PsiElement>
        get() = significantChildren().filter { it.firstChild != null }

    override fun getFileType(): FileType = StructurizrFileType

    override fun toString(): String = "Structurizr DSL file"
}
