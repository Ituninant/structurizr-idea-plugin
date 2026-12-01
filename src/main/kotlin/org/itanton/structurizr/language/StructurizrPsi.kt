package org.itanton.structurizr.language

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
import org.itanton.structurizr.language.StructurizrTokenTypes.ARROW
import org.itanton.structurizr.language.StructurizrTokenTypes.EQUALS
import org.itanton.structurizr.language.StructurizrTokenTypes.SCRIPT_TEXT
import org.itanton.structurizr.language.StructurizrTokenTypes.WORD
import org.itanton.structurizr.navigation.StructurizrElementReference
import org.itanton.structurizr.navigation.StructurizrPathReferences
import org.itanton.structurizr.navigation.StructurizrReferences

private fun PsiElement.isSignificant(): Boolean = this !is PsiWhiteSpace && this !is PsiComment

private fun PsiElement.childrenInOrder(): Sequence<PsiElement> = generateSequence(firstChild) { it.nextSibling }

val PsiElement.isLeafToken: Boolean get() = firstChild == null

val PsiElement.isWord: Boolean get() = node.elementType == WORD

fun PsiElement.significantChildren(): List<PsiElement> =
    childrenInOrder().filter(PsiElement::isSignificant).toList()

sealed class StructurizrNode(type: IElementType) : CompositePsiElement(type) {
    abstract class NodeType(name: String) : IElementType(name, StructurizrLanguage), ICompositeElementType

    override fun toString(): String = elementType.toString()
}

class StructurizrWordLeaf(type: IElementType, text: CharSequence) : LeafPsiElement(type, text) {
    override fun getReferences(): Array<PsiReference> {
        StructurizrPathReferences.pathReference(this)?.let { return arrayOf(it) }
        val role = StructurizrReferences.roleOf(this) ?: return PsiReference.EMPTY_ARRAY
        return StructurizrElementReference.forWord(this, role)
    }
}

class StructurizrStringLeaf(type: IElementType, text: CharSequence) : LeafPsiElement(type, text) {
    override fun getReferences(): Array<PsiReference> = StructurizrPathReferences.pathReference(this)?.let { arrayOf(it) } ?: PsiReference.EMPTY_ARRAY
}

sealed class StructurizrStatement(type: IElementType) : StructurizrNode(type) {
    abstract val block: StructurizrBlock?

    val enclosingBlocks: List<StructurizrBlock>
        get() = generateSequence(parent) { it.parent }.filterIsInstance<StructurizrBlock>().toList()

    val enclosingBlockKeyword: String? get() = enclosingBlocks.firstOrNull()?.ownerKeyword

    fun insideBlock(vararg keywords: String): Boolean = enclosingBlocks.any { it.ownerKeyword in keywords }
}

class StructurizrKeywordStatement : StructurizrStatement(Type) {
    val keyword: PsiElement? get() = firstChild?.takeIf { it.isWord }

    val keywordText: String? get() = keyword?.text?.lowercase()

    val arguments: List<PsiElement>
        get() = significantChildren().drop(1).filter { it.isLeafToken }

    override val block: StructurizrBlock?
        get() = childrenInOrder().firstNotNullOfOrNull { it as? StructurizrBlock }

    fun isKeyword(vararg names: String): Boolean = keywordText in names

    companion object Type : NodeType("STRUCTURIZR_KEYWORD_STATEMENT") {
        override fun createCompositeNode(): ASTNode = StructurizrKeywordStatement()
    }
}

class StructurizrIdentifierAssignment : StructurizrStatement(Type), PsiNameIdentifierOwner {
    val identifier: PsiElement? get() = firstChild?.takeIf { it.isWord }

    override fun getNameIdentifier(): PsiElement? = identifier

    override fun getName(): String? = identifier?.text

    override fun setName(name: String): PsiElement {
        val word = identifier ?: throw IncorrectOperationException("The definition has no name to replace")
        val manipulator = ElementManipulators.getManipulator(word)
            ?: throw IncorrectOperationException("The word ${word.text} of the definition cannot be replaced")
        manipulator.handleContentChange(word, manipulator.getRangeInElement(word), name)
        return this
    }

    val value: PsiElement?
        get() = significantChildren().firstOrNull { !it.isWord && it.node.elementType != EQUALS }

    override val block: StructurizrBlock?
        get() = when (val assigned = value) {
            is StructurizrStatement -> assigned.block
            is StructurizrBlock -> assigned
            else -> null
        }

    val valueKeyword: PsiElement?
        get() = (value as? StructurizrKeywordStatement)?.keyword

    companion object Type : NodeType("STRUCTURIZR_IDENTIFIER_ASSIGNMENT") {
        override fun createCompositeNode(): ASTNode = StructurizrIdentifierAssignment()
    }
}

class StructurizrRelationship : StructurizrStatement(Type) {
    val arrow: PsiElement? get() = childrenInOrder().firstOrNull { it.node.elementType == ARROW }

    val source: PsiElement?
        get() = generateSequence(arrow?.prevSibling) { it.prevSibling }.firstOrNull(PsiElement::isSignificant)?.takeIf { it.isWord }

    val destination: PsiElement? get() = destinationParts().firstOrNull()?.takeIf { it.isLeafToken }

    val description: List<PsiElement> get() = destinationParts().drop(1).filter { it.isLeafToken }.toList()

    override val block: StructurizrBlock?
        get() = childrenInOrder().firstNotNullOfOrNull { it as? StructurizrBlock }

    private fun destinationParts(): Sequence<PsiElement> =
        generateSequence(arrow?.nextSibling) { it.nextSibling }.filter(PsiElement::isSignificant)

    companion object Type : NodeType("STRUCTURIZR_RELATIONSHIP_STATEMENT") {
        override fun createCompositeNode(): ASTNode = StructurizrRelationship()
    }
}

class StructurizrBlock : StructurizrNode(Type) {
    val statements: List<PsiElement>
        get() = significantChildren().filter { !it.isLeafToken }

    val ownerKeyword: String?
        get() = when (val owner = parent) {
            is StructurizrKeywordStatement -> owner.keywordText
            is StructurizrIdentifierAssignment -> owner.valueKeyword?.text?.lowercase()
            is StructurizrRelationship -> "relationship"
            else -> null
        }

    val isElementBody: Boolean
        get() = when (val owner = parent) {
            is StructurizrIdentifierAssignment -> true
            is StructurizrKeywordStatement -> owner.parent is StructurizrIdentifierAssignment
            else -> false
        }

    companion object Type : NodeType("STRUCTURIZR_BLOCK") {
        override fun createCompositeNode(): ASTNode = StructurizrBlock()
    }
}

class StructurizrScriptBlock : StructurizrNode(Type) {
    val text: PsiElement?
        get() = childrenInOrder().firstOrNull { it.node.elementType == SCRIPT_TEXT }

    companion object Type : NodeType("STRUCTURIZR_SCRIPT_BLOCK") {
        override fun createCompositeNode(): ASTNode = StructurizrScriptBlock()
    }
}
