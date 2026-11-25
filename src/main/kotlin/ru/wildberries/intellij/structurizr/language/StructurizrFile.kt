package ru.wildberries.intellij.structurizr.language

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.openapi.fileTypes.FileType
import com.intellij.psi.FileViewProvider

class StructurizrFile(viewProvider: FileViewProvider) : PsiFileBase(viewProvider, StructurizrLanguage) {
    override fun getFileType(): FileType = StructurizrFileType.INSTANCE

    override fun toString(): String = "Structurizr DSL file"
}
