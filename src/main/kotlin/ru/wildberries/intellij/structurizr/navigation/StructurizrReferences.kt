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
    fun roleOf(word: PsiElement): ReferenceRole? = elementPositionOf(word)?.takeIf { DslTextParser.isIdentifier(word.text) }

    /**
     * The role of the place [word] stands in, wherever an element is written: at either end of a
     * relationship, in the scope of a view, in `include`, `exclude` and the steps of an animation.
     *
     * The text of the word does not matter here. [roleOf] goes by it too, since a word that is no
     * identifier names no element; the validation underlines such a word where it stands.
     */
    fun elementPositionOf(word: PsiElement): ReferenceRole? {
        if (!word.isWord) return null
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
     * The keywords whose first argument is a path to a file or a directory of the workspace: `!include
     * ./model/a.dsl`, `theme ../styles/theme.json`, `!docs ../docs`, `script`, `!adrs`, `icon`, `logo`.
     * Nothing else in the language is a path that could be followed.
     */
    private val PATH_KEYWORDS: Set<String> = setOf("!include", "theme", "script", "!docs", "!adrs", "icon", "logo")

    /** The keyword of a `workspace` after which the path of the workspace to extend comes. */
    private const val EXTENDS_KEYWORD = "extends"

    /** A URL or a data URI, which names no file of the workspace: `https://…`, `data:image/svg+xml;…`. */
    private val URI = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

    /**
     * The range of the path in the text of [leaf], when [leaf] is the argument that names a file: the
     * first argument of a statement whose keyword is one of [PATH_KEYWORDS], or the argument after
     * `extends` of a `workspace`. A path may be written in quotes, and the quotes are no part of it.
     *
     * Null for every other leaf.
     */
    fun pathIn(leaf: PsiElement): TextRange? {
        val statement = leaf.parent as? StructurizrKeywordStatement ?: return null
        val arguments = statement.arguments
        val keyword = statement.keywordText ?: return null
        val isThePath = when {
            keyword in PATH_KEYWORDS -> arguments.firstOrNull() === leaf
            keyword == "workspace" -> arguments.indexOfFirst { it.text.equals(EXTENDS_KEYWORD, ignoreCase = true) }
                .takeIf { it >= 0 }?.let { arguments.getOrNull(it + 1) === leaf } == true
            else -> false
        }
        if (!isThePath) return null
        val text = leaf.text
        val start = text.indexOfFirst { it != '"' }.coerceAtLeast(0)
        val end = text.indexOfLast { it != '"' } + 1
        return if (end <= start) null else TextRange(start, end)
    }

    /**
     * The reference of the path of [leaf] to what it names, relative to the file: the file, or the
     * directory of a path that ends in `/`. Null when [leaf] is no path, and for a URL or a data URI,
     * which name no file.
     *
     * It is the one reference of the path, and it covers the path whole. The editor takes the reference at
     * the caret, or under the mouse, for the link: so the whole path is highlighted and opened wherever on
     * it the caret is, and a directory in the middle of a path is not opened by itself. (Of several
     * references at one place the IDE takes the innermost: a reference to a step would win over one to
     * the path there, which is why the steps are no references in the editor; see [directorySteps].)
     */
    fun pathReference(leaf: PsiElement): PsiReference? {
        val path = pathIn(leaf) ?: return null
        val text = leaf.text
        if (URI.containsMatchIn(text.substring(path.startOffset, path.endOffset))) return null
        return StructurizrPathReference(leaf, steps(text, path).last(), path)
    }

    /**
     * The ranges, in the text of [leaf], of the steps of its path that end in `/` before the last step:
     * the directories the path goes through. Empty when the leaf is no path, or goes through none.
     *
     * They are no references in the editor, where the whole path is one link (see [pathReference]);
     * [StructurizrDirectoryInPaths] gives a reference for each of them to Find Usages and Rename of the
     * directory, so that renaming it renames the step in every path.
     */
    fun directorySteps(leaf: PsiElement): List<TextRange> = pathIn(leaf)?.let { steps(leaf.text, it).dropLast(1) }.orEmpty()

    /**
     * The steps of the path, in order: each that ends in `/` up to and including the slash, the last one
     * up to the end of the path.
     */
    private fun steps(text: String, path: TextRange): List<TextRange> {
        val steps = ArrayList<TextRange>()
        var stepStart = path.startOffset
        for (i in path.startOffset until path.endOffset) {
            if (text[i] == '/') {
                steps += TextRange(stepStart, i + 1)
                stepStart = i + 1
            }
        }
        if (stepStart < path.endOffset) steps += TextRange(stepStart, path.endOffset)
        return steps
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

    /** What a statement may start with where it stands. */
    class StatementStart(
        /** The keywords, in lower case; the directives are among them everywhere. */
        val keywords: Set<String>,
        /** True where a line may start with the element a relationship goes from, `source -> destination`. */
        val relationships: Boolean,
    )

    /**
     * What a statement may start with where [statement] stands, see [StatementStart]. Null where the plugin
     * cannot say what starts a statement there, so that a word is reported nowhere on its guess: in a block
     * whose keywords it does not know, such as a theme; in a block that takes no statements, see
     * [StructurizrKeywords.FREE_CONTENT]; in the value of `x = …`; at the top level of a file that is no
     * workspace and that goes into blocks of more than one kind, or of none.
     */
    fun statementStart(statement: StructurizrStatement): StatementStart? {
        val file = statement.containingFile ?: return null
        if (statement.parent is StructurizrIdentifierAssignment) return null
        val directives = StructurizrKeywords.DIRECTIVES.lowercase()
        // The blocks the statement is in, innermost first, and around the outermost of them the blocks the file is `!include`d in.
        val blocks = statement.enclosingBlocks
        val enclosing = blocks.map { it.ownerKeyword } + includeContexts(file).map { it }
        val innermost = enclosing.firstOrNull()?.lowercase() ?: return null
        if (innermost in StructurizrKeywords.FREE_CONTENT) return null
        val elementBody = blocks.firstOrNull()?.isElementBody == true
        val custom = customTypes(file)
        val keywords = when {
            blocks.isNotEmpty() -> StructurizrKeywords.statementKeywords(enclosing, elementBody)
            // The top level of a workspace; the top level of any other file that goes nowhere is nothing to say anything about.
            enclosing.isEmpty() -> if (isWorkspace(file)) StructurizrKeywords.CORE + StructurizrKeywords.DIRECTIVES else return null
            else -> StructurizrKeywords.fragmentKeywords(includeContexts(file), custom)
        }
        // Only the directives are certain there: the plugin does not know what starts a statement, and reports no word.
        if (keywords == StructurizrKeywords.DIRECTIVES) return null
        return StatementStart(
            keywords.lowercase() + directives + custom,
            StructurizrKeywords.allowsRelationships(enclosing, elementBody),
        )
    }

    /** True for a file that is a workspace: its first statement opens one. */
    private fun isWorkspace(file: PsiFile): Boolean =
        ((file as? StructurizrFile)?.statements?.firstOrNull() as? StructurizrKeywordStatement)?.isKeyword("workspace") == true

    private fun List<String>.lowercase(): Set<String> = mapTo(HashSet()) { it.lowercase() }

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
