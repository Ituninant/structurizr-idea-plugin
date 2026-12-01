package org.itanton.structurizr.navigation

import com.intellij.lang.refactoring.NamesValidator
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.PsiReference
import com.intellij.psi.search.SearchScope
import com.intellij.refactoring.rename.RenamePsiElementProcessor
import com.intellij.util.containers.MultiMap
import org.itanton.structurizr.files.pathInProject
import org.itanton.structurizr.index.DslTextParser
import org.itanton.structurizr.index.StructurizrWorkspaceIndex
import org.itanton.structurizr.language.StructurizrIdentifierAssignment
import org.itanton.structurizr.language.StructurizrWordLeaf

class StructurizrRenameProcessor : RenamePsiElementProcessor() {
    private val log = Logger.getInstance(StructurizrRenameProcessor::class.java)

    override fun canProcessElement(element: PsiElement): Boolean =
        element is StructurizrIdentifierAssignment || (element as? StructurizrWordLeaf)?.references?.any { it is StructurizrElementReference } == true

    override fun substituteElementToRename(element: PsiElement, editor: Editor?): PsiElement? {
        val references = (element as? StructurizrWordLeaf)?.references?.filterIsInstance<StructurizrElementReference>().orEmpty()
        val caret = editor?.caretModel?.offset?.minus(element.textOffset)
        val reference = references.firstOrNull { caret != null && it.rangeInElement.containsOffset(caret) } ?: references.firstOrNull()
        val definition = reference?.resolve()
        if (definition == null && element is StructurizrWordLeaf && StructurizrReferences.roleOf(element) != null) {
            log.info("Structurizr rename: the word '${element.text}' in ${where(element)} refers to no element that is defined, so it is renamed alone")
        }
        return definition ?: super.substituteElementToRename(element, editor)
    }

    override fun prepareRenaming(element: PsiElement, newName: String, allRenames: MutableMap<PsiElement, String>, scope: SearchScope) {
        allRenames[element] = newName
        log.info("Structurizr rename: '${(element as? PsiNamedElement)?.name}' in ${where(element)} to '$newName'")
    }

    override fun findReferences(element: PsiElement, searchScope: SearchScope, searchInCommentsAndStrings: Boolean): Collection<PsiReference> {
        val references = super.findReferences(element, searchScope, searchInCommentsAndStrings)
        val files = references.mapNotNull { it.element.containingFile?.virtualFile }.toSet()
        log.info("Structurizr rename: '${(element as? PsiNamedElement)?.name}' is referred to by ${references.size} words in ${files.size} files")
        return references
    }

    override fun findExistingNameConflicts(element: PsiElement, newName: String, conflicts: MultiMap<PsiElement, String>) {
        val definition = element as? StructurizrIdentifierAssignment ?: return
        val file = definition.containingFile?.virtualFile?.url ?: return
        val offset = definition.identifier?.textOffset ?: return
        val index = StructurizrWorkspaceIndex.of(definition.project)
        val other = index.workspace.conflictingDefinition(file, offset, newName)?.let { index.definitionAt(it.location) } ?: return
        if (other != definition) {
            conflicts.putValue(definition, "An element named '$newName' is already defined in ${other.containingFile?.name}")
        }
    }

    private fun where(element: PsiElement): String {
        val path = element.containingFile?.virtualFile?.pathInProject(element.project) ?: "<no file>"
        return "$path:${element.textRange.startOffset}"
    }
}

class StructurizrNamesValidator : NamesValidator {
    override fun isKeyword(name: String, project: Project?): Boolean = false

    override fun isIdentifier(name: String, project: Project?): Boolean = '.' !in name && DslTextParser.isIdentifier(name)
}
