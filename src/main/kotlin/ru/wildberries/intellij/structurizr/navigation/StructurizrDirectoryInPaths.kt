package ru.wildberries.intellij.structurizr.navigation

import com.intellij.psi.PsiDirectory
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiReference
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.Processor
import com.intellij.util.QueryExecutor
import ru.wildberries.intellij.structurizr.language.StructurizrFileType
import ru.wildberries.intellij.structurizr.language.StructurizrKeywordStatement

/**
 * The steps of paths that go through a directory, for Find Usages and Rename of the directory.
 *
 * In the editor a path is one link, to the file it names (see [StructurizrReferences.pathReference]), and
 * a directory in the middle of a path is no link of its own. So that renaming such a directory still
 * renames the step in every path, this gives the IDE a reference to the directory for each step, where
 * it looks for references when a directory is to be renamed or its usages shown.
 *
 * The last step of a path that ends in `/` is left out: it is what the path names, and the reference of
 * the path already stands for it; a second reference to the same place would rename it twice.
 */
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
                    for (step in StructurizrReferences.directorySteps(path)) {
                        val reference = StructurizrPathReference(path, step, step)
                        if (reference.resolve() == directory && !consumer.process(reference)) return false
                    }
                }
            }
        }
        return true
    }
}
