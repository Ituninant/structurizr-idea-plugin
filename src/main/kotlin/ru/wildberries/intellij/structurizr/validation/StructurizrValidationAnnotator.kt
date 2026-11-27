package ru.wildberries.intellij.structurizr.validation

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiWhiteSpace
import ru.wildberries.intellij.structurizr.index.DslTextParser
import ru.wildberries.intellij.structurizr.index.StructurizrWorkspaceIndex
import ru.wildberries.intellij.structurizr.index.WorkspaceModel
import ru.wildberries.intellij.structurizr.language.StructurizrFile
import ru.wildberries.intellij.structurizr.language.StructurizrIdentifierAssignment
import ru.wildberries.intellij.structurizr.language.StructurizrKeywordStatement
import ru.wildberries.intellij.structurizr.language.StructurizrRelationship
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes
import ru.wildberries.intellij.structurizr.language.StructurizrWordLeaf
import ru.wildberries.intellij.structurizr.language.significantChildren
import ru.wildberries.intellij.structurizr.navigation.ReferenceRole
import ru.wildberries.intellij.structurizr.navigation.StructurizrReferences

/**
 * Underlines in red what is wrong in a diagram:
 *
 * - an element that is defined nowhere the file can see, wherever the word stands for one: at either end of
 *   a relationship, in the scope of a view, in `include`, `exclude` and the steps of an animation;
 * - a word where an element is named that is no identifier: a letter of another alphabet in it, which looks
 *   the same as a Latin one, a hyphen, a digit in front. Where the DSL takes more than a name, the element
 *   a view is of, `include`, `exclude` and the styles, a word that is no identifier is left alone: `*`,
 *   `element.tag!=Topic`;
 * - a relationship in a diagram that starts with the arrow, so with no element it goes from;
 * - a relationship that the model does not declare, where a diagram uses one: a step of a dynamic view,
 *   `include` or `exclude` of a relationship in a view, or a style for a relationship. The model makes no
 *   secret of its relationships, `a -> b`; Structurizr, asked for one it does not have, makes it up;
 * - a statement that starts with what cannot start one, a string or a colour: `"x" -> y`;
 * - a statement that starts with a word that is no keyword of the block it is in: the `еуые` of a dynamic
 *   view. Where a line may start with the element a relationship goes from, the word must name one instead,
 *   as the line is written source first; an element alone on a line is left alone until the arrow comes.
 *
 * Nothing is reported on a word in a block whose keywords the plugin does not know, such as a theme, nor in
 * the blocks that take no statements, nor in the value of `x = …`.
 *
 * An end of a relationship that is no element is underlined as that element, and the relationship is not
 * reported on top of it. Nothing is checked while the IDE indexes, as the elements and relationships are
 * looked up through its index.
 */
class StructurizrValidationAnnotator : Annotator {

    override fun annotate(element: PsiElement, holder: AnnotationHolder) {
        val file = element.containingFile as? StructurizrFile ?: return
        when (element) {
            is StructurizrWordLeaf -> undefinedElement(element, file, holder)
            is StructurizrRelationship -> if (StructurizrReferences.inADiagram(element)) {
                noSource(element, holder)
                undeclared(element.source, element.destination, file, holder)
            }
            is StructurizrKeywordStatement -> {
                strayToken(element, holder)
                unknownKeyword(element, file, holder)
                relationshipNamed(element)?.let { (source, destination) ->
                    undeclared(source, destination, file, holder)
                }
            }
        }
    }

    private fun undefinedElement(word: PsiElement, file: PsiFile, holder: AnnotationHolder) {
        val position = StructurizrReferences.elementPositionOf(word) ?: return
        val text = word.text
        if (position in NAMED_BY_AN_IDENTIFIER) {
            // A letter of another alphabet looks like a Latin one: a keyboard layout switched in the middle of a word puts it there.
            text.firstOrNull { it.isLetter() && it.code > LAST_ASCII }?.let { foreign ->
                error(holder, word, "'$text' has the letter '$foreign' of another alphabet in it: an element is named with Latin letters, digits and _")
                return
            }
            if (!DslTextParser.isIdentifier(text)) {
                error(holder, word, "'$text' is not an identifier: an element is named with a Latin letter or _ first, then Latin letters, digits and _")
                return
            }
        } else if (!DslTextParser.isIdentifier(text)) {
            // `include *`, `exclude element.tag!=Topic`, `element *` in styles: what is written there is no name of one element.
            return
        }
        val workspace = workspaceOf(file, holder) ?: return
        if (workspace.definitionOf(text, file.virtualFile.url) == null) {
            error(holder, word, "Element '$text' is not defined in the workspace")
        }
    }

    /**
     * The relationship that the statement names by its ends, when it is a diagram that uses it: `include a -> b`
     * and `exclude a -> b` in a view, `relationship a -> b` in styles.
     */
    private fun relationshipNamed(statement: StructurizrKeywordStatement): Pair<PsiElement, PsiElement>? {
        val styleForRelationship = statement.isKeyword("relationship") && statement.insideBlock("styles")
        if (!styleForRelationship && !StructurizrReferences.inADiagram(statement)) return null
        val parts = statement.significantChildren()
        val arrow = parts.indexOfFirst { it.node.elementType == StructurizrTokenTypes.ARROW }
        if (arrow <= 0 || arrow == parts.lastIndex) return null
        val source = parts[arrow - 1] as? StructurizrWordLeaf ?: return null
        val destination = parts[arrow + 1] as? StructurizrWordLeaf ?: return null
        return source to destination
    }

    /**
     * A relationship in a diagram starts with the element it goes from. In the model it may start with the
     * arrow: `-> destination` inside an element goes from that element.
     */
    private fun noSource(relationship: StructurizrRelationship, holder: AnnotationHolder) {
        val arrow = relationship.arrow ?: return
        if (relationship.source == null) {
            holder.newAnnotation(HighlightSeverity.ERROR, "A relationship in a diagram starts with the element it goes from, before '->'")
                .range(arrow.textRange).create()
        }
    }

    /**
     * A statement that starts with what cannot start one. Not in the blocks that take other things than
     * statements: documentation holds free text, and a property and a perspective are named by a string:
     * `properties { "structurizr.groupSeparator" "/" }`. The value of `x = …` is no statement of a block.
     */
    /**
     * A statement that starts with a word that starts nothing where it stands: neither a keyword of the
     * block nor, where a line may start with the element a relationship goes from, an element of the
     * workspace. The element is written first and the arrow after it, so an element alone on a line is left
     * alone; a word that names no element is reported at once.
     */
    private fun unknownKeyword(statement: StructurizrKeywordStatement, file: PsiFile, holder: AnnotationHolder) {
        val keyword = statement.keyword ?: return
        val start = StructurizrReferences.statementStart(statement) ?: return
        val text = keyword.text.lowercase()
        if (text in start.keywords) return
        if (start.relationships) {
            if (statement.significantChildren().size == 1 && workspaceOf(file, holder)?.definitionOf(keyword.text, file.virtualFile.url) != null) return
            error(holder, keyword, "'${keyword.text}' is neither a keyword of the DSL nor an element of the workspace: a line starts with a keyword, or with the element a relationship goes from")
        } else {
            error(holder, keyword, "There is no keyword '${keyword.text}' in the DSL")
        }
    }

    private fun strayToken(statement: StructurizrKeywordStatement, holder: AnnotationHolder) {
        if (statement.keyword != null || statement.parent is StructurizrIdentifierAssignment) return
        if (statement.insideBlock("documentation", "adrs", "decisions", "perspectives", "properties")) return
        val first = statement.firstChild ?: return
        if (first is PsiWhiteSpace || first is PsiComment) return
        error(holder, first, "Unexpected '${first.text}': a statement starts with a word")
    }

    private fun undeclared(source: PsiElement?, destination: PsiElement?, file: PsiFile, holder: AnnotationHolder) {
        if (source == null || destination == null) return
        val workspace = workspaceOf(file, holder) ?: return
        val from = file.virtualFile.url
        if (workspace.definitionOf(source.text, from) == null || workspace.definitionOf(destination.text, from) == null) return
        if (workspace.hasRelationship(source.text, destination.text, from)) return
        holder.newAnnotation(HighlightSeverity.ERROR, "Relationship '${source.text} -> ${destination.text}' is not declared in the model")
            .range(TextRange.create(source.textRange.startOffset, destination.textRange.endOffset))
            .create()
    }

    private fun error(holder: AnnotationHolder, element: PsiElement, message: String) {
        holder.newAnnotation(HighlightSeverity.ERROR, message).range(element.textRange).create()
    }

    /**
     * The model of the workspaces of the file, found once for a pass of highlighting over a file: every
     * word of a diagram asks for it. Null while the IDE indexes, when there is no looking anything up.
     */
    private fun workspaceOf(file: PsiFile, holder: AnnotationHolder): WorkspaceModel? {
        val session = holder.currentAnnotationSession
        session.getUserData(WORKSPACE)?.let { return it }
        if (DumbService.getInstance(file.project).isDumb) return null
        return StructurizrWorkspaceIndex.of(file.project).workspace.also { session.putUserData(WORKSPACE, it) }
    }

    private companion object {
        /**
         * The places where the DSL names one element and nothing else: at either end of a relationship,
         * `!element x`, the element an instance is of. The others take `*` and expressions too: `dynamic *`,
         * `include *`, `element *` in styles.
         */
        val NAMED_BY_AN_IDENTIFIER = setOf(
            ReferenceRole.RELATIONSHIP_SOURCE, ReferenceRole.RELATIONSHIP_DESTINATION,
            ReferenceRole.DIRECTIVE_TARGET, ReferenceRole.INSTANCE_OF,
        )

        /** The last character of ASCII; a letter with a greater code is no plain Latin one. */
        const val LAST_ASCII = 0x7F

        val WORKSPACE = Key.create<WorkspaceModel>("structurizr workspace of the highlighting pass")
    }
}
