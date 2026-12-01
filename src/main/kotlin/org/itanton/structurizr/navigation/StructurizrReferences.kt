package org.itanton.structurizr.navigation

import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.IndexNotReadyException
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.util.PsiTreeUtil
import org.itanton.structurizr.index.DslTextParser
import org.itanton.structurizr.index.SOFTWARE_SYSTEM
import org.itanton.structurizr.index.StructurizrWorkspaceIndex
import org.itanton.structurizr.index.WorkspaceModel
import org.itanton.structurizr.language.StructurizrBlock
import org.itanton.structurizr.language.StructurizrFile
import org.itanton.structurizr.language.StructurizrIdentifierAssignment
import org.itanton.structurizr.language.StructurizrKeywordStatement
import org.itanton.structurizr.language.StructurizrRelationship
import org.itanton.structurizr.language.StructurizrStatement
import org.itanton.structurizr.language.StructurizrTokenTypes
import org.itanton.structurizr.language.isWord

enum class ReferenceRole {
    RELATIONSHIP_SOURCE,

    RELATIONSHIP_DESTINATION,

    DIRECTIVE_TARGET,

    VIEW_FILTER,

    VIEW_SCOPE,

    INSTANCE_OF,

    STYLE_TARGET;

    val isRelationshipEndpoint: Boolean
        get() = this == RELATIONSHIP_SOURCE || this == RELATIONSHIP_DESTINATION
}

class CompletionContext(
    val role: ReferenceRole?,
    val excluded: PsiElement?,
    val keywords: List<String>,
    val valuePosition: Boolean = false,
) {
    companion object {
        val NOTHING = CompletionContext(null, null, emptyList())
    }
}

object StructurizrReferences {
    private val DIRECTIVE_KEYWORDS: Set<String> = setOf("!element", "!elements", "!ref", "ref")

    private val INSTANCE_KEYWORDS: Set<String> = setOf((SOFTWARE_SYSTEM + "Instance").lowercase(), "containerinstance", "instanceof")

    private val FILTER_KEYWORDS: Set<String> = setOf("include", "exclude")

    private val SCOPED_VIEWS: Set<String> = setOf("systemcontext", "container", "component", "dynamic", "deployment", "image")

    private val AMBIGUOUS_VIEW_KEYWORDS: Set<String> = setOf("container", "component")

    fun roleOf(word: PsiElement): ReferenceRole? = elementPositionOf(word)?.takeIf { DslTextParser.isIdentifier(word.text) }

    fun elementPositionOf(word: PsiElement): ReferenceRole? {
        if (!word.isWord) return null
        return when (val parent = word.parent) {
            is StructurizrRelationship -> when (word) {
                parent.source -> ReferenceRole.RELATIONSHIP_SOURCE
                parent.destination -> ReferenceRole.RELATIONSHIP_DESTINATION
                else -> null
            }
            is StructurizrKeywordStatement -> {
                if (word == parent.keyword && parent.isAnimationStep()) ReferenceRole.VIEW_FILTER
                else parent.arguments.indexOf(word).takeIf { it >= 0 }?.let { roleAtIndex(parent, it) }
            }
            else -> null
        }
    }

    fun roleAtIndex(statement: StructurizrKeywordStatement, index: Int): ReferenceRole? {
        val keyword = statement.keywordText ?: return null
        return when {
            index == 0 && keyword in DIRECTIVE_KEYWORDS -> ReferenceRole.DIRECTIVE_TARGET
            (keyword in FILTER_KEYWORDS || statement.isAnimationStep()) && isInViewsBlock(statement) -> ReferenceRole.VIEW_FILTER
            index == 0 && keyword in SCOPED_VIEWS && (keyword !in AMBIGUOUS_VIEW_KEYWORDS || isInViewsBlock(statement)) -> ReferenceRole.VIEW_SCOPE
            index == 0 && keyword in INSTANCE_KEYWORDS -> ReferenceRole.INSTANCE_OF
            index == 0 && keyword in StructurizrKeywords.STYLE_TARGETS && statement.insideBlock("styles") -> ReferenceRole.STYLE_TARGET
            else -> null
        }
    }

    private fun StructurizrKeywordStatement.isAnimationStep(): Boolean = enclosingBlockKeyword == "animation"

    private fun isInViewsBlock(statement: StructurizrStatement): Boolean =
        statement.insideBlock("views") || includeContexts(statement.containingFile).any { StructurizrKeywords.isViewBlock(it) }

    fun isInViewOrStyles(statement: StructurizrStatement): Boolean =
        statement.enclosingBlocks.any { StructurizrKeywords.isViewBlock(it.ownerKeyword) } ||
            includeContexts(statement.containingFile).any { StructurizrKeywords.isViewBlock(it) }

    fun valueKeywords(): List<String> = StructurizrKeywords.ELEMENT_TYPES + StructurizrKeywords.DEPLOYMENT

    class StatementStart(
        val keywords: Set<String>,
        val allowsRelationships: Boolean,
    )

    fun statementStart(statement: StructurizrStatement): StatementStart? {
        val file = statement.containingFile ?: return null
        if (statement.parent is StructurizrIdentifierAssignment) return null
        val blocks = statement.enclosingBlocks
        val contexts = includeContexts(file)
        val enclosing = blocks.map { it.ownerKeyword } + contexts
        if (enclosing.firstOrNull()?.lowercase() in StructurizrKeywords.FREE_CONTENT) return null
        if (enclosing.isEmpty() && !isWorkspace(file)) return null
        val elementBody = blocks.firstOrNull()?.isElementBody == true
        val custom = customTypes(file)
        val keywords = when {
            blocks.isNotEmpty() -> StructurizrKeywords.statementKeywords(enclosing, elementBody)
            contexts.isEmpty() -> StructurizrKeywords.CORE + StructurizrKeywords.DIRECTIVES
            else -> StructurizrKeywords.fragmentKeywords(contexts, custom)
        }
        if (keywords == StructurizrKeywords.DIRECTIVES) return null
        return StatementStart(
            keywords.lowercase() + StructurizrKeywords.DIRECTIVES.lowercase() + custom,
            StructurizrKeywords.allowsRelationships(enclosing, elementBody),
        )
    }

    private fun isWorkspace(file: PsiFile): Boolean =
        ((file as? StructurizrFile)?.statements?.firstOrNull() as? StructurizrKeywordStatement)?.isKeyword("workspace") == true

    private fun List<String>.lowercase(): Set<String> = mapTo(HashSet()) { it.lowercase() }

    fun contextAt(file: PsiFile, offset: Int): CompletionContext {
        val typed = (if (offset > 0) file.findElementAt(offset - 1) else null)?.takeIf { it.isWord }
        val anchor = typed ?: previousToken(file, offset) ?: return statementStart(file, null)
        val statement = anchor.ancestors().filterIsInstance<StructurizrStatement>().firstOrNull()

        if (typed != null) {
            if (DslTextParser.isIdentifier(typed.text.removeSuffix("."))) {
                elementPositionOf(typed)?.let { return CompletionContext(it, excludedSource(statement, it), emptyList()) }
            }
            return if (statement is StructurizrKeywordStatement && statement.keyword == typed) statementStart(file, statement)
            else CompletionContext.NOTHING
        }

        if (!sameLine(file, anchor, offset) || statement == null || anchor.node.elementType == StructurizrTokenTypes.RBRACE) {
            return statementStart(file, statement?.parent ?: anchor)
        }
        if (statement.block?.textRange?.contains(anchor.textRange) == true) {
            return statementStart(file, statement.block)
        }

        return when (statement) {
            is StructurizrRelationship -> {
                val afterArrow = anchor.textRange.endOffset >= (statement.arrow?.textRange?.endOffset ?: Int.MAX_VALUE)
                val destination = statement.destination
                val noDestinationYet = destination == null || destination.textRange.startOffset >= offset
                if (afterArrow && noDestinationYet) {
                    CompletionContext(ReferenceRole.RELATIONSHIP_DESTINATION, statement.source, emptyList())
                } else {
                    CompletionContext.NOTHING
                }
            }
            is StructurizrIdentifierAssignment ->
                if (anchor.node.elementType == StructurizrTokenTypes.EQUALS) {
                    CompletionContext(null, null, valueKeywords(), valuePosition = true)
                }
                else CompletionContext.NOTHING
            is StructurizrKeywordStatement -> {
                val index = statement.arguments.count { it.textRange.endOffset <= offset }
                CompletionContext(roleAtIndex(statement, index), null, emptyList())
            }
        }
    }

    private fun excludedSource(statement: StructurizrStatement?, role: ReferenceRole): PsiElement? =
        (statement as? StructurizrRelationship)?.takeIf { role == ReferenceRole.RELATIONSHIP_DESTINATION }?.source

    private fun statementStart(file: PsiFile, contextElement: PsiElement?): CompletionContext {
        val blocks = contextElement?.ancestors()?.filterIsInstance<StructurizrBlock>()?.toList().orEmpty()
        if (blocks.isEmpty()) return fragmentStart(file)
        val enclosing = blocks.map { it.ownerKeyword } + includeContexts(file)
        val elementBody = blocks.first().isElementBody
        val role = if (StructurizrKeywords.allowsRelationships(enclosing, elementBody)) ReferenceRole.RELATIONSHIP_SOURCE else null
        return CompletionContext(role, null, StructurizrKeywords.statementKeywords(enclosing, elementBody))
    }

    private fun fragmentStart(file: PsiFile): CompletionContext {
        val contexts = includeContexts(file)
        val custom = customTypes(file)
        val role = if (StructurizrKeywords.fragmentAllowsRelationships(contexts, custom)) ReferenceRole.RELATIONSHIP_SOURCE else null
        return CompletionContext(role, null, StructurizrKeywords.fragmentKeywords(contexts, custom))
    }

    private fun includeContexts(file: PsiFile): Set<String> = readIndex(file, WorkspaceModel::includeContextsOf)

    private fun customTypes(file: PsiFile): Set<String> = readIndex(file, WorkspaceModel::customElementTypes)

    private inline fun readIndex(file: PsiFile, lookup: (WorkspaceModel, String) -> Set<String>): Set<String> {
        val url = (file as? StructurizrFile)?.virtualFile?.url ?: return emptySet()
        if (DumbService.getInstance(file.project).isDumb) return emptySet()
        return try {
            lookup(StructurizrWorkspaceIndex.of(file.project).workspace, url)
        } catch (_: IndexNotReadyException) {
            emptySet()
        }
    }

    private fun sameLine(file: PsiFile, anchor: PsiElement, offset: Int): Boolean {
        val end = anchor.textRange.endOffset
        return end >= offset || file.text.subSequence(end, offset).none { it == '\n' || it == '\r' }
    }

    private fun previousToken(file: PsiFile, offset: Int): PsiElement? {
        var element: PsiElement? = file.findElementAt(offset) ?: PsiTreeUtil.getDeepestLast(file)
        while (element != null && !(element.textRange.endOffset <= offset && isToken(element))) {
            element = PsiTreeUtil.prevLeaf(element)
        }
        return element
    }

    private fun isToken(element: PsiElement): Boolean =
        element.firstChild == null && element !is PsiWhiteSpace && element !is PsiComment

    private fun PsiElement.ancestors(): Sequence<PsiElement> = generateSequence(this) { it.parent }
}
