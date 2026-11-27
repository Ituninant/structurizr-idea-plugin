package ru.wildberries.intellij.structurizr.navigation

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
import ru.wildberries.intellij.structurizr.index.DslTextParser
import ru.wildberries.intellij.structurizr.index.StructurizrWorkspaceIndex
import ru.wildberries.intellij.structurizr.language.StructurizrIdentifierAssignment
import ru.wildberries.intellij.structurizr.language.StructurizrWordLeaf
import ru.wildberries.intellij.structurizr.preview.DiagramRendererService

/**
 * Rename of an element definition and of the words that refer to it.
 *
 * The IDE renames only what a processor of the language handles: it takes from here what to rename, finds
 * every reference to it through its own search, and replaces the text of each reference through the
 * manipulator of the word. A word that refers to an element stands for the definition, so that the
 * definition changes together with all its references.
 *
 * Every rename writes to the log what it took for the element and how many words it found referring to it:
 * a rename that did not reach every place can be read up from there.
 */
class StructurizrRenameProcessor : RenamePsiElementProcessor() {
    private val log = Logger.getInstance(StructurizrRenameProcessor::class.java)

    // A path (`!include`, `theme`…) is a word that carries references too, to files and directories: those are left to the IDE.
    override fun canProcessElement(element: PsiElement): Boolean =
        element is StructurizrIdentifierAssignment || (element as? StructurizrWordLeaf)?.references?.any { it is StructurizrElementReference } == true

    /** A word that refers to an element stands for the definition it refers to. */
    override fun substituteElementToRename(element: PsiElement, editor: Editor?): PsiElement? {
        val definition = (element as? StructurizrWordLeaf)?.references?.filterIsInstance<StructurizrElementReference>()?.firstNotNullOfOrNull { it.resolve() }
        if (definition == null && element is StructurizrWordLeaf && StructurizrReferences.roleOf(element) != null) {
            // Such a word is renamed alone, which looks like a rename that left its other places as they were.
            log.info("Structurizr rename: the word '${element.text}' in ${where(element)} refers to no element that is defined, so it is renamed alone")
        }
        return definition ?: super.substituteElementToRename(element, editor)
    }

    override fun prepareRenaming(element: PsiElement, newName: String, allRenames: MutableMap<PsiElement, String>, scope: SearchScope) {
        allRenames[element] = newName
        log.info("Structurizr rename: '${(element as? PsiNamedElement)?.name}' in ${where(element)} to '$newName'")
    }

    /**
     * The words that refer to [element]. How many they are, and in how many files, goes to the log: when
     * a rename changes the definition and leaves the other places as they were, none were found.
     */
    override fun findReferences(element: PsiElement, searchScope: SearchScope, searchInCommentsAndStrings: Boolean): Collection<PsiReference> {
        val references = super.findReferences(element, searchScope, searchInCommentsAndStrings)
        val files = references.mapNotNull { it.element.containingFile?.virtualFile }.toSet()
        log.info("Structurizr rename: '${(element as? PsiNamedElement)?.name}' is referred to by ${references.size} words in ${files.size} files")
        return references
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

    /** Where [element] is, for the log: the path of its file in the project and the offset in the file. */
    private fun where(element: PsiElement): String {
        val path = element.containingFile?.virtualFile?.let { DiagramRendererService.pathInProject(it, element.project) } ?: "<no file>"
        return "$path:${element.textRange.startOffset}"
    }
}

/** The name of an element is an identifier as the text parser sees one, `name` or `prefix.name`. */
class StructurizrNamesValidator : NamesValidator {
    override fun isKeyword(name: String, project: Project?): Boolean = false

    override fun isIdentifier(name: String, project: Project?): Boolean = DslTextParser.isIdentifier(name)
}
