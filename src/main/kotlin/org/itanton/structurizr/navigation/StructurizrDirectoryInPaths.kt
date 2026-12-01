package org.itanton.structurizr.navigation

import com.intellij.psi.PsiDirectory
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiReference
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.Processor
import com.intellij.util.QueryExecutor
import org.itanton.structurizr.language.StructurizrFileType
import org.itanton.structurizr.language.StructurizrKeywordStatement

class StructurizrDirectoryInPaths : QueryExecutor<PsiReference, ReferencesSearch.SearchParameters> {
    override fun execute(queryParameters: ReferencesSearch.SearchParameters, consumer: Processor<in PsiReference>): Boolean {
        val directory = queryParameters.elementToSearch as? PsiDirectory ?: return true
        val scope = queryParameters.effectiveSearchScope as? GlobalSearchScope ?: return true
        val project = directory.project
        val manager = PsiManager.getInstance(project)
        for (file in FilenameIndex.getAllFilesByExt(project, StructurizrFileType.DEFAULT_EXTENSION, scope)) {
            val psi = manager.findFile(file) ?: continue
            for (statement in PsiTreeUtil.collectElementsOfType(psi, StructurizrKeywordStatement::class.java)) {
                for (path in statement.arguments) {
                    for (step in StructurizrPathReferences.directorySteps(path)) {
                        val reference = StructurizrPathReference(path, step, step)
                        if (reference.resolve() == directory && !consumer.process(reference)) return false
                    }
                }
            }
        }
        return true
    }
}
