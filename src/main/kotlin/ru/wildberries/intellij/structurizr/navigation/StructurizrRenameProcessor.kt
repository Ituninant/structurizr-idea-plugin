package ru.wildberries.intellij.structurizr.navigation

import com.intellij.lang.refactoring.NamesValidator
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.search.SearchScope
import com.intellij.refactoring.rename.RenamePsiElementProcessor
import com.intellij.util.containers.MultiMap
import ru.wildberries.intellij.structurizr.index.DslTextParser
import ru.wildberries.intellij.structurizr.index.StructurizrWorkspaceIndex
import ru.wildberries.intellij.structurizr.language.StructurizrIdentifierAssignment
import ru.wildberries.intellij.structurizr.language.StructurizrWordLeaf

/**
 * Rename of an element definition and of the words that refer to it.
 *
 * The IDE renames only what a processor of the language handles: it takes from here what to rename, finds
 * every reference to it through its own search, and replaces the text of each reference through the
 * manipulator of the word. A word that refers to an element stands for the definition, so that the
 * definition changes together with all its references.
 */
class StructurizrRenameProcessor : RenamePsiElementProcessor() {
    // The path of an `!include` is a word that carries references too, to files: those are left to the IDE.
    override fun canProcessElement(element: PsiElement): Boolean =
        element is StructurizrIdentifierAssignment || (element as? StructurizrWordLeaf)?.references?.any { it is StructurizrElementReference } == true

    /** A word that refers to an element stands for the definition it refers to. */
    override fun substituteElementToRename(element: PsiElement, editor: Editor?): PsiElement? =
        (element as? StructurizrWordLeaf)?.references?.filterIsInstance<StructurizrElementReference>()?.firstNotNullOfOrNull { it.resolve() }
            ?: super.substituteElementToRename(element, editor)

    override fun prepareRenaming(element: PsiElement, newName: String, allRenames: MutableMap<PsiElement, String>, scope: SearchScope) {
        allRenames[element] = newName
    }

    /** An element with the new name that the references would resolve to instead: they would follow it. */
    override fun findExistingNameConflicts(element: PsiElement, newName: String, conflicts: MultiMap<PsiElement, String>) {
        val definition = element as? StructurizrIdentifierAssignment ?: return
        val file = definition.containingFile?.virtualFile?.url ?: return
        val index = StructurizrWorkspaceIndex.of(definition.project)
        val other = index.workspace.definitionOf(newName, file)?.let { index.definitionAt(it.location) } ?: return
        if (other != definition) {
            conflicts.putValue(definition, "An element named '$newName' is already defined in ${other.containingFile?.name}")
        }
    }
}

/** The name of an element is an identifier as the text parser sees one, `name` or `prefix.name`. */
class StructurizrNamesValidator : NamesValidator {
    override fun isKeyword(name: String, project: Project?): Boolean = false

    override fun isIdentifier(name: String, project: Project?): Boolean = DslTextParser.isIdentifier(name)
}
