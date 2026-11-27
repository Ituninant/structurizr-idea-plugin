package ru.wildberries.intellij.structurizr.language

import com.intellij.lang.ASTNode
import com.intellij.psi.ElementManipulators
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.PsiReference
import com.intellij.psi.impl.source.tree.CompositePsiElement
import com.intellij.psi.impl.source.tree.LeafPsiElement
import com.intellij.psi.tree.ICompositeElementType
import com.intellij.psi.tree.IElementType
import com.intellij.util.IncorrectOperationException
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes.ARROW
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes.EQUALS
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes.SCRIPT_TEXT
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes.WORD
import ru.wildberries.intellij.structurizr.navigation.StructurizrElementReference
import ru.wildberries.intellij.structurizr.navigation.StructurizrReferences

private fun PsiElement.isSignificant(): Boolean = this !is PsiWhiteSpace && this !is PsiComment

/** True for leaves: tokens, not nodes. */
val PsiElement.isLeafToken: Boolean get() = firstChild == null

val PsiElement.isWord: Boolean get() = node.elementType == WORD

/** Children without whitespace and comments, in document order. */
fun PsiElement.significantChildren(): List<PsiElement> =
    generateSequence(firstChild) { it.nextSibling }.filter { it.isSignificant() }.toList()

/**
 * A node of the program tree whose companion object is also the type of such nodes:
 * the companion exists once, [StructurizrNode.createCompositeNode]] creates one instance per node.
 */
sealed class StructurizrNode(type: IElementType) : CompositePsiElement(type) {
    abstract class NodeType(name: String) : IElementType(name, StructurizrLanguage), ICompositeElementType

    override fun toString(): String = elementType.toString()
}

/**
 * The leaf of a word. Plain leaves never carry references, so this class attaches them itself whenever the
 * word refers to a model element or is a path to a file (`!include`, `theme`…); that is what makes
 * Cmd+click, Go to Declaration and Rename work for element identifiers, and Cmd+click and Go to
 * Declaration for the files and directories a path names.
 */
class StructurizrWordLeaf(type: IElementType, text: CharSequence) : LeafPsiElement(type, text) {
    override fun getReferences(): Array<PsiReference> {
        StructurizrReferences.pathReference(this)?.let { return arrayOf(it) }
        val role = StructurizrReferences.roleOf(this) ?: return PsiReference.EMPTY_ARRAY
        return arrayOf(StructurizrElementReference(this, role))
    }
}

/**
 * The leaf of a string. A path may be written in quotes (`!include "a/b.dsl"`, `theme "theme.json"`), and
 * it names a file the same way.
 */
class StructurizrStringLeaf(type: IElementType, text: CharSequence) : LeafPsiElement(type, text) {
    override fun getReferences(): Array<PsiReference> = StructurizrReferences.pathReference(this)?.let { arrayOf(it) } ?: PsiReference.EMPTY_ARRAY
}

/** Common shape of every statement: some tokens, then an optional block. */
sealed class StructurizrStatement(type: IElementType) : StructurizrNode(type) {
    /** The block that ends the statement, if any. */
    abstract val block: StructurizrBlock?

    /** Blocks this statement is nested in, innermost first. */
    val enclosingBlocks: List<StructurizrBlock>
        get() = generateSequence(parent) { it.parent }.filterIsInstance<StructurizrBlock>().toList()

    /** Keyword of the innermost enclosing block, lower case: `model`, `views`, `styles`, `person`, `group`… */
    val enclosingBlockKeyword: String? get() = enclosingBlocks.firstOrNull()?.ownerKeyword

    /** True when one of the enclosing blocks has one of the given keywords. */
    fun insideBlock(vararg keywords: String): Boolean = enclosingBlocks.any { it.ownerKeyword in keywords }
}

/** `keyword argument* block?`. */
class StructurizrKeywordStatement : StructurizrStatement(Type) {
    /** The first word of the statement: `model`, `!include`, `systemContext`, `tags`… */
    val keyword: PsiElement? get() = firstChild?.takeIf { it.isWord }

    /** [keyword] in lower case. */
    val keywordText: String? get() = keyword?.text?.lowercase()

    /** Leaf tokens after the keyword and before the block: words, strings, colours. */
    val arguments: List<PsiElement>
        get() = significantChildren().drop(1).filter { it.isLeafToken }

    override val block: StructurizrBlock?
        get() = significantChildren().filterIsInstance<StructurizrBlock>().firstOrNull()

    fun isKeyword(vararg names: String): Boolean = keywordText in names

    companion object Type : StructurizrNode.NodeType("STRUCTURIZR_KEYWORD_STATEMENT") {
        override fun createCompositeNode(): ASTNode = StructurizrKeywordStatement()
    }
}

/**
 * `identifier = …`: the place where an element, a relationship or a custom type gets its name.
 *
 * The named element of the language: references resolve to it, so Find Usages and Rename, which the IDE
 * runs for named elements, work for its identifier and everything that refers to it.
 */
class StructurizrIdentifierAssignment : StructurizrStatement(Type), PsiNameIdentifierOwner {
    /** The word on the left of `=`. */
    val identifier: PsiElement? get() = firstChild?.takeIf { it.isWord }

    /** The word on the left of `=`: what Rename replaces and the IDE takes for the name. */
    override fun getNameIdentifier(): PsiElement? = identifier

    override fun getName(): String? = identifier?.text

    override fun setName(name: String): PsiElement {
        val word = identifier ?: throw IncorrectOperationException("The definition has no name to replace")
        val manipulator = ElementManipulators.getManipulator(word)
            ?: throw IncorrectOperationException("The word ${word.text} of the definition cannot be replaced")
        manipulator.handleContentChange(word, manipulator.getRangeInElement(word), name)
        return this
    }

    /** The statement or block on the right of `=`. */
    val value: PsiElement?
        get() = significantChildren().firstOrNull { !it.isWord && it.node.elementType != EQUALS }

    override val block: StructurizrBlock?
        get() = (value as? StructurizrStatement)?.block ?: value as? StructurizrBlock?

    /** The keyword of the assigned statement: `person`, `container`, or a custom element type. */
    val valueKeyword: PsiElement?
        get() = (value as? StructurizrKeywordStatement)?.keyword

    companion object Type : StructurizrNode.NodeType("STRUCTURIZR_IDENTIFIER_ASSIGNMENT") {
        override fun createCompositeNode(): ASTNode = StructurizrIdentifierAssignment()
    }
}

/** `[source] -> destination description* block?`. */
class StructurizrRelationship : StructurizrStatement(Type) {
    /**
     * Read again on every access: while the text is being typed, the IDE can reparse the statement
     * keeping this very node and only replacing its children, and a list kept from the first access
     * would no longer have the word just typed, which then is taken for no destination.
     */
    private val parts: List<PsiElement> get() = significantChildren()

    private val arrowIndex: Int get() = parts.indexOfFirst { it.node.elementType == ARROW }

    val arrow: PsiElement? get() = parts.getOrNull(arrowIndex)

    /** The word before `->`; absent for `-> destination` inside an element. */
    val source: PsiElement? get() = parts.getOrNull(arrowIndex - 1)?.takeIf { it.isWord }

    /** The first token after `->`: an identifier, or a description for `-> "uses"`. */
    val destination: PsiElement? get() = parts.getOrNull(arrowIndex + 1)?.takeIf { it.isLeafToken }

    /** Tokens after the destination: description, technology, tags. */
    val description: List<PsiElement> get() = parts.drop(arrowIndex + 2).filter { it.isLeafToken }

    override val block: StructurizrBlock?
        get() = parts.filterIsInstance<StructurizrBlock>().firstOrNull()

    companion object Type : StructurizrNode.NodeType("STRUCTURIZR_RELATIONSHIP_STATEMENT") {
        override fun createCompositeNode(): ASTNode = StructurizrRelationship()
    }
}

/** `{ statement* }`. */
class StructurizrBlock : StructurizrNode(Type) {
    /** Statements directly inside the block. */
    val statements: List<PsiElement>
        get() = significantChildren().filter { !it.isLeafToken }

    /** Keyword of the statement that owns this block, lower case; an element body yields its type, `person`, `database`. */
    val ownerKeyword: String?
        get() = when (val owner = parent) {
            is StructurizrKeywordStatement -> owner.keywordText
            is StructurizrIdentifierAssignment -> owner.valueKeyword?.text?.lowercase()
            is StructurizrRelationship -> "relationship"
            else -> null
        }

    /**
     * True for the body of a definition: `sys = softwareSystem "Name" { … }`. The block is the child of the
     * statement right of `=`, or of the assignment itself when there is no type keyword.
     */
    val isElementBody: Boolean
        get() = when (val owner = parent) {
            is StructurizrIdentifierAssignment -> true
            is StructurizrKeywordStatement -> owner.parent is StructurizrIdentifierAssignment
            else -> false
        }

    companion object Type : StructurizrNode.NodeType("STRUCTURIZR_BLOCK") {
        override fun createCompositeNode(): ASTNode = StructurizrBlock()
    }
}

/** The `{ … }` of a `!script` statement; its body is a single [StructurizrTokenTypes.SCRIPT_TEXT] token. */
class StructurizrScriptBlock : StructurizrNode(Type) {
    val text: PsiElement?
        get() = generateSequence(firstChild) { it.nextSibling }.firstOrNull { it.node.elementType == SCRIPT_TEXT }

    companion object Type : StructurizrNode.NodeType("STRUCTURIZR_SCRIPT_BLOCK") {
        override fun createCompositeNode(): ASTNode = StructurizrScriptBlock()
    }
}
