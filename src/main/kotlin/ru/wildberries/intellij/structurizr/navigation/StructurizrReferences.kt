package ru.wildberries.intellij.structurizr.navigation

import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiReference
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.util.PsiTreeUtil
import ru.wildberries.intellij.structurizr.index.DslTextParser
import ru.wildberries.intellij.structurizr.index.ElementDefinition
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

    /** `include a b` and `exclude a` of a view, and the elements of an animation step */
    VIEW_FILTER,

    /** `systemContext target { … }` and the other views scoped to an element */
    VIEW_SCOPE,

    /** `softwareSystemInstance target`, `containerInstance target`, `instanceOf target` */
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

    private val INSTANCE_KEYWORDS: Set<String> = setOf((SOFTWARE_SYSTEM + "Instance").lowercase(), "containerinstance", "instanceof")

    private val FILTER_KEYWORDS: Set<String> = setOf("include", "exclude")

    /** Views whose first argument is the element they are scoped to; the others take a key. */
    private val SCOPED_VIEWS: Set<String> = setOf("systemcontext", "container", "component", "dynamic", "deployment", "image")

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
            is StructurizrKeywordStatement -> {
                // A line of an animation step is a list of elements, its first word included.
                if (word == parent.keyword && parent.isAnimationStep()) ReferenceRole.VIEW_FILTER
                else parent.arguments.indexOf(word).takeIf { it >= 0 }?.let { roleAtIndex(parent, it) }
            }
            else -> null
        }
    }

    /** The role of argument number [index] of [statement], when it refers to a model element. */
    fun roleAtIndex(statement: StructurizrKeywordStatement, index: Int): ReferenceRole? {
        val keyword = statement.keywordText ?: return null
        val views = inViews(statement)
        return when {
            index == 0 && keyword in DIRECTIVE_KEYWORDS -> ReferenceRole.DIRECTIVE_TARGET
            views && (keyword in FILTER_KEYWORDS || statement.isAnimationStep()) -> ReferenceRole.VIEW_FILTER
            index == 0 && keyword in SCOPED_VIEWS && (keyword !in AMBIGUOUS_VIEW_KEYWORDS || views) -> ReferenceRole.VIEW_SCOPE
            index == 0 && keyword in INSTANCE_KEYWORDS -> ReferenceRole.INSTANCE_OF
            index == 0 && keyword in StructurizrKeywords.STYLE_TARGETS && statement.insideBlock("styles") -> ReferenceRole.STYLE_TARGET
            else -> null
        }
    }

    /**
     * True for the path of an `!include`: the first argument of a statement whose keyword is `!include`.
     * Nothing else in the language is a path that could be followed.
     */
    fun isIncludePath(leaf: PsiElement): Boolean {
        val statement = leaf.parent as? StructurizrKeywordStatement ?: return false
        return statement.isKeyword("!include") && statement.arguments.firstOrNull() === leaf
    }

    /**
     * A reference for every step of the path of an `!include`, as written or in quotes: to the directory
     * a step that ends in `/` names, and to the file or directory the last step does, each relative to
     * the file that includes it. An empty list for every other leaf.
     */
    fun includeReferences(leaf: PsiElement): List<PsiReference> {
        if (!isIncludePath(leaf)) return emptyList()
        val text = leaf.text
        val start = text.indexOfFirst { it != '"' }.coerceAtLeast(0)
        val end = text.indexOfLast { it != '"' } + 1
        val references = ArrayList<PsiReference>()
        var stepStart = start
        for (i in start until end) {
            if (text[i] == '/') {
                references += StructurizrIncludeReference(leaf, TextRange(stepStart, i + 1))
                stepStart = i + 1
            }
        }
        if (stepStart < end) references += StructurizrIncludeReference(leaf, TextRange(stepStart, end))
        return references
    }

    /** `animation { a b c }` of a view: each line lists the elements of one step. */
    private fun StructurizrKeywordStatement.isAnimationStep(): Boolean = enclosingBlockKeyword == "animation"

    /**
     * True in the `views` block, and in a file that is only ever included into views: views are often
     * written in fragment files that have no block of their own.
     */
    private fun inViews(statement: StructurizrStatement): Boolean =
        statement.insideBlock("views") || includeContexts(statement.containingFile).any { StructurizrKeywords.isViewBlock(it) }

    /**
     * True for a statement that is part of a diagram, where a relationship is used rather than declared: in
     * the body of a view, in the `views` block, or anywhere in a file that goes into one.
     */
    fun inADiagram(statement: StructurizrStatement): Boolean =
        statement.enclosingBlocks.any { StructurizrKeywords.isViewBlock(it.ownerKeyword) } ||
            includeContexts(statement.containingFile).any { StructurizrKeywords.isViewBlock(it) }

    /** Element types and the like, for the position right of `=`. */
    fun valueKeywords(): List<String> = StructurizrKeywords.ELEMENT_TYPES + StructurizrKeywords.DEPLOYMENT

    /** What to propose at [offset] of [file]. */
    fun contextAt(file: PsiFile, offset: Int): CompletionContext {
        // The word that is being typed: the one the caret ends. At the end of a word `findElementAt(offset)`
        // already returns what follows it, so the character before the caret is what identifies the word.
        val typed = (if (offset > 0) file.findElementAt(offset - 1) else null)?.takeIf { it.isWord }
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
        if (blocks.isEmpty()) return fragmentStart(file)
        // The blocks the file itself is `!include`d in lie around the outermost block of the file.
        val enclosing = blocks.map { it.ownerKeyword } + includeContexts(file)
        val elementBody = blocks.first().isElementBody
        val role = if (StructurizrKeywords.allowsRelationships(enclosing, elementBody)) ReferenceRole.RELATIONSHIP_SOURCE else null
        return CompletionContext(role, null, StructurizrKeywords.statementKeywords(enclosing, elementBody))
    }

    /** The top level of a file: a workspace, or a fragment that `!include` pulls into blocks elsewhere. */
    private fun fragmentStart(file: PsiFile): CompletionContext {
        val contexts = includeContexts(file)
        val role = if (StructurizrKeywords.fragmentAllowsRelationships(contexts, customTypes(file))) ReferenceRole.RELATIONSHIP_SOURCE else null
        return CompletionContext(role, null, StructurizrKeywords.fragmentKeywords(contexts, customTypes(file)))
    }

    /** In a file without blocks: the blocks the file is `!include`d in, lower case. */
    private fun includeContexts(file: PsiFile): Set<String> = runCatching {
        if (file is StructurizrFile && file.virtualFile != null) {
            StructurizrWorkspaceIndex.of(file.project).workspace.includeContextsOf(file.virtualFile.url)
        } else {
            emptySet()
        }
    }.getOrDefault(emptySet())

    /** The element types of the workspace that the DSL does not define, lower case: `database`, `queue`… */
    private fun customTypes(file: PsiFile): Set<String> = runCatching {
        if (file is StructurizrFile && file.virtualFile != null) {
            StructurizrWorkspaceIndex.of(file.project).elementsVisibleFrom(file)
                .map { it.kind.lowercase() }
                .filterNot { it in ElementDefinition.ELEMENT_KEYWORDS }
                .toSet()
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
