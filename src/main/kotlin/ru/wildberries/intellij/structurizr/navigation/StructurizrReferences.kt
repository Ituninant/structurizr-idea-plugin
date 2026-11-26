package ru.wildberries.intellij.structurizr.navigation

import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.util.PsiTreeUtil
import ru.wildberries.intellij.structurizr.index.DslTextParser
import ru.wildberries.intellij.structurizr.index.SOFTWARE_SYSTEM
import ru.wildberries.intellij.structurizr.index.StructurizrWorkspaceIndex
import ru.wildberries.intellij.structurizr.language.StructurizrBlock
import ru.wildberries.intellij.structurizr.language.StructurizrFile
import ru.wildberries.intellij.structurizr.language.StructurizrIdentifierAssignment
import ru.wildberries.intellij.structurizr.language.StructurizrKeywordStatement
import ru.wildberries.intellij.structurizr.language.StructurizrRelationship
import ru.wildberries.intellij.structurizr.language.StructurizrStatement
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes
import ru.wildberries.intellij.structurizr.language.isWord

/** The kinds of places in which a word refers to a model element. */
enum class ReferenceRole {
    /** `source -> target`: the word before the arrow. */
    RELATIONSHIP_SOURCE,

    /** `source -> target`: the word after the arrow. */
    RELATIONSHIP_DESTINATION,

    /** `!element target { … }` */
    DIRECTIVE_TARGET,

    /** `include a b` and `exclude a` of a view */
    VIEW_FILTER,

    /** `systemContext target { … }` and the other scoped views */
    VIEW_SCOPE,

    /** `softwareSystemInstance target`, `containerInstance target` */
    INSTANCE_OF,

    /** `element target { … }`, `relationship target { … }` in styles */
    STYLE_TARGET,
}

/** What the editor should propose at the caret. */
class CompletionContext(
    /** The reference being written, when the position refers to a model element. */
    val role: ReferenceRole?,
    /** The element not to propose as a relationship target: its own source. */
    val excluded: PsiElement?,
    /** Keywords that may start a statement here. */
    val keywords: List<String>,
    /** True right of `=`, where an element type is expected. */
    val valuePosition: Boolean = false,
) {
    companion object {
        val NOTHING = CompletionContext(null, null, emptyList())
    }
}

/**
 * One definition of "this word refers to an element" for highlighting, completion and navigation,
 * so that the three can never disagree.
 */
object StructurizrReferences {
    private val DIRECTIVE_KEYWORDS: Set<String> = setOf("!element", "!elements", "!ref", "ref")

    private val INSTANCE_KEYWORDS: Set<String> = setOf((SOFTWARE_SYSTEM + "Instance").lowercase(), "containerinstance")

    private val FILTER_KEYWORDS: Set<String> = setOf("include", "exclude")

    private val VIEW_KEYWORDS: Set<String> = StructurizrKeywords.VIEWS.map { it.lowercase() }.toSet()

    /** `container` and `component` also define elements in the model; only in views do they take an element. */
    private val AMBIGUOUS_VIEW_KEYWORDS: Set<String> = setOf("container", "component")

    /** The role of [word], when it refers to a model element. */
    fun roleOf(word: PsiElement): ReferenceRole? {
        if (!word.isWord || !DslTextParser.isIdentifier(word.text)) return null
        return when (val parent = word.parent) {
            is StructurizrRelationship -> when (word) {
                parent.source -> ReferenceRole.RELATIONSHIP_SOURCE
                parent.destination -> ReferenceRole.RELATIONSHIP_DESTINATION
                else -> null
            }
            is StructurizrKeywordStatement -> parent.arguments.indexOf(word).takeIf { it >= 0 }?.let { roleAtIndex(parent, it) }
            else -> null
        }
    }

    /** The role of argument number [index] of [statement], when it refers to a model element. */
    fun roleAtIndex(statement: StructurizrKeywordStatement, index: Int): ReferenceRole? {
        val keyword = statement.keywordText ?: return null
        val views = inViews(statement)
        return when {
            index == 0 && keyword in DIRECTIVE_KEYWORDS -> ReferenceRole.DIRECTIVE_TARGET
            keyword in FILTER_KEYWORDS && views -> ReferenceRole.VIEW_FILTER
            index == 0 && keyword in VIEW_KEYWORDS && (keyword !in AMBIGUOUS_VIEW_KEYWORDS || views) -> ReferenceRole.VIEW_SCOPE
            index == 0 && keyword in INSTANCE_KEYWORDS -> ReferenceRole.INSTANCE_OF
            index == 0 && keyword in StructurizrKeywords.STYLE_TARGETS && statement.insideBlock("styles") -> ReferenceRole.STYLE_TARGET
            else -> null
        }
    }

    /**
     * True in the `views` block, and in a file that is only ever included into views: views are often
     * written in fragment files that have no block of their own.
     */
    private fun inViews(statement: StructurizrStatement): Boolean =
        statement.insideBlock("views") || includeContexts(statement.containingFile).any { StructurizrKeywords.isViewBlock(it) }

    /** Element types and the like, for the position right of `=`. */
    fun valueKeywords(): List<String> = StructurizrKeywords.MODEL_ELEMENTS + StructurizrKeywords.DEPLOYMENT

    /** What to propose at [offset] of [file]. */
    fun contextAt(file: PsiFile, offset: Int): CompletionContext {
        // The word that is being typed, if the caret is past its first character.
        val typed = file.findElementAt(offset)?.takeIf { it.isWord && it.textRange.startOffset < offset }
        val anchor = typed ?: previousToken(file, offset) ?: return statementStart(file, null)
        val statement = anchor.ancestors().filterIsInstance<StructurizrStatement>().firstOrNull()

        if (typed != null) {
            roleOf(typed)?.let { return CompletionContext(it, excludedSource(statement, it), emptyList()) }
            // The first word of a statement is its keyword until an `=` or `->` says otherwise.
            return if (statement is StructurizrKeywordStatement && statement.keyword == typed) statementStart(file, statement)
            else CompletionContext.NOTHING
        }

        // A new line starts a statement, and so does the position right after an opening brace.
        if (!sameLine(file, anchor, offset) || statement == null || anchor.node.elementType == StructurizrTokenTypes.RBRACE) {
            return statementStart(file, statement?.parent ?: anchor)
        }
        if (statement.block?.textRange?.contains(anchor.textRange) == true) {
            return statementStart(file, statement.block)
        }

        return when (statement) {
            is StructurizrRelationship -> {
                val afterArrow = anchor.textRange.endOffset >= (statement.arrow?.textRange?.endOffset ?: Int.MAX_VALUE)
                // There is no destination yet, or the caret was placed before the existing one.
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

    /** The start of a statement whose enclosing element is [contextElement]: a block, or the file. */
    private fun statementStart(file: PsiFile, contextElement: PsiElement?): CompletionContext {
        val blocks = contextElement?.ancestors()?.filterIsInstance<StructurizrBlock>()?.toList().orEmpty()
        val innermost = blocks.firstOrNull()
        val fragments = if (innermost == null) includeContexts(file) else emptySet()
        val modelFragment = fragments.isNotEmpty() && fragments.all { StructurizrKeywords.isModelBlock(it) }
        val viewsFragment = fragments.isNotEmpty() && fragments.all { StructurizrKeywords.isViewBlock(it) }
        val model = modelFragment || blocks.any { StructurizrKeywords.isModelBlock(it.ownerKeyword) || it.isElementBody }
        val keywords = StructurizrKeywords.statementKeywords(
            innermost?.ownerKeyword,
            innermost?.isElementBody == true,
            fragmentIsModel = modelFragment,
            fragmentIsViews = viewsFragment,
        )
        return CompletionContext(if (model) ReferenceRole.RELATIONSHIP_SOURCE else null, null, keywords)
    }

    /** In a file without blocks: the blocks the file is `!include`d in, lower case. */
    private fun includeContexts(file: PsiFile): Set<String> = runCatching {
        if (file is StructurizrFile && file.virtualFile != null) {
            StructurizrWorkspaceIndex.of(file.project).workspace.includeContextsOf(file.virtualFile.url)
        } else {
            emptySet()
        }
    }.getOrDefault(emptySet())

    private fun sameLine(file: PsiFile, anchor: PsiElement, offset: Int): Boolean {
        val end = anchor.textRange.endOffset
        return end >= offset || file.text.subSequence(end, offset).none { it == '\n' || it == '\r' }
    }

    /** The last token that ends at or before [offset], skipping whitespace and comments. */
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
