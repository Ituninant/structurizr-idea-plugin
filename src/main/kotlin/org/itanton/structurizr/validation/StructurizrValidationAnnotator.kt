package org.itanton.structurizr.validation

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiWhiteSpace
import org.itanton.structurizr.index.DslTextParser
import org.itanton.structurizr.index.StructurizrWorkspaceIndex
import org.itanton.structurizr.index.WorkspaceModel
import org.itanton.structurizr.language.StructurizrFile
import org.itanton.structurizr.language.StructurizrIdentifierAssignment
import org.itanton.structurizr.language.StructurizrKeywordStatement
import org.itanton.structurizr.language.StructurizrRelationship
import org.itanton.structurizr.language.StructurizrTokenTypes
import org.itanton.structurizr.language.StructurizrWordLeaf
import org.itanton.structurizr.language.significantChildren
import org.itanton.structurizr.navigation.ReferenceRole
import org.itanton.structurizr.navigation.StructurizrReferences

class StructurizrValidationAnnotator : Annotator {
    override fun annotate(element: PsiElement, holder: AnnotationHolder) {
        val file = element.containingFile as? StructurizrFile ?: return
        val session = holder.currentAnnotationSession
        val validation = session.getUserData(VALIDATION) ?: StructurizrFileValidation(file).also {
            session.putUserData(VALIDATION, it)
        }
        validation.validate(element) { range, message ->
            holder.newAnnotation(HighlightSeverity.ERROR, message).range(range).create()
        }
    }

    private companion object {
        val VALIDATION = Key.create<StructurizrFileValidation>("structurizr file validation")
    }
}

private typealias ReportError = (TextRange, String) -> Unit

internal class StructurizrFileValidation(private val file: StructurizrFile) {
    private val workspace: WorkspaceModel? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        if (DumbService.getInstance(file.project).isDumb) null else StructurizrWorkspaceIndex.of(file.project).workspace
    }

    fun validate(element: PsiElement, report: ReportError) {
        when (element) {
            is StructurizrWordLeaf -> validateElementReference(element, report)
            is StructurizrRelationship -> if (StructurizrReferences.isInViewOrStyles(element)) {
                validateRelationshipSource(element, report)
                validateDeclaredRelationship(element.source, element.destination, report)
            }
            is StructurizrKeywordStatement -> {
                validateStatementStart(element, report)
                validateKeyword(element, report)
                referencedRelationship(element)?.let { (source, destination) ->
                    validateDeclaredRelationship(source, destination, report)
                }
            }
        }
    }

    private fun validateElementReference(word: PsiElement, report: ReportError) {
        val position = StructurizrReferences.elementPositionOf(word) ?: return
        val text = word.text
        if (position in NAMED_BY_AN_IDENTIFIER) {
            text.firstOrNull { it.isLetter() && it.code > LAST_ASCII }?.let { foreign ->
                report(word.textRange, "'$text' has the letter '$foreign' of another alphabet in it: an element is named with Latin letters, digits and _")
                return
            }
            if (!DslTextParser.isIdentifier(text)) {
                report(word.textRange, "'$text' is not an identifier: an element is named with a Latin letter or _ first, then Latin letters, digits and _")
                return
            }
        } else if (!DslTextParser.isIdentifier(text)) {
            return
        }
        val model = workspace ?: return
        val url = file.virtualFile?.url ?: return
        val isDefined = if (position.isRelationshipEndpoint) model.containsEndpoint(text, url, word.textOffset)
        else model.containsDefinition(text, url, word.textOffset)
        if (!isDefined) {
            report(word.textRange, "Element '$text' is not defined in the workspace")
        }
    }

    private fun referencedRelationship(statement: StructurizrKeywordStatement): Pair<PsiElement, PsiElement>? {
        val styleForRelationship = statement.isKeyword("relationship") && statement.insideBlock("styles")
        if (!styleForRelationship && !StructurizrReferences.isInViewOrStyles(statement)) return null
        val parts = statement.significantChildren()
        val arrow = parts.indexOfFirst { it.node.elementType == StructurizrTokenTypes.ARROW }
        if (arrow <= 0 || arrow == parts.lastIndex) return null
        val source = parts[arrow - 1] as? StructurizrWordLeaf ?: return null
        val destination = parts[arrow + 1] as? StructurizrWordLeaf ?: return null
        return source to destination
    }

    private fun validateRelationshipSource(relationship: StructurizrRelationship, report: ReportError) {
        val arrow = relationship.arrow ?: return
        if (relationship.source == null) {
            report(arrow.textRange, "A relationship in a diagram starts with the element it goes from, before '->'")
        }
    }

    private fun validateKeyword(statement: StructurizrKeywordStatement, report: ReportError) {
        val keyword = statement.keyword ?: return
        val start = StructurizrReferences.statementStart(statement) ?: return
        val text = keyword.text.lowercase()
        if (text in start.keywords) return
        if (start.allowsRelationships) {
            val url = file.virtualFile?.url ?: return
            if (statement.significantChildren().size == 1 && workspace?.containsDefinition(keyword.text, url, keyword.textOffset) == true) return
            report(keyword.textRange, "'${keyword.text}' is neither a keyword of the DSL nor an element of the workspace: a line starts with a keyword, or with the element a relationship goes from")
        } else {
            report(keyword.textRange, "There is no keyword '${keyword.text}' in the DSL")
        }
    }

    private fun validateStatementStart(statement: StructurizrKeywordStatement, report: ReportError) {
        if (statement.keyword != null || statement.parent is StructurizrIdentifierAssignment) return
        if (statement.insideBlock("documentation", "adrs", "decisions", "perspectives", "properties")) return
        val first = statement.firstChild ?: return
        if (first is PsiWhiteSpace || first is PsiComment) return
        report(first.textRange, "Unexpected '${first.text}': a statement starts with a word")
    }

    private fun validateDeclaredRelationship(source: PsiElement?, destination: PsiElement?, report: ReportError) {
        if (source == null || destination == null) return
        val model = workspace ?: return
        val from = file.virtualFile?.url ?: return
        if (!model.containsEndpoint(source.text, from, source.textOffset) ||
            !model.containsEndpoint(destination.text, from, destination.textOffset)) return
        if (model.hasRelationship(source.text, destination.text, from, source.textOffset)) return
        report(
            TextRange(source.textRange.startOffset, destination.textRange.endOffset),
            "Relationship '${source.text} -> ${destination.text}' is not declared in the model",
        )
    }

    private companion object {
        val NAMED_BY_AN_IDENTIFIER = setOf(
            ReferenceRole.RELATIONSHIP_SOURCE, ReferenceRole.RELATIONSHIP_DESTINATION,
            ReferenceRole.DIRECTIVE_TARGET, ReferenceRole.INSTANCE_OF,
        )

        const val LAST_ASCII = 0x7F
    }
}
