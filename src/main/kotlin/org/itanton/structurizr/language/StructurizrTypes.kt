package org.itanton.structurizr.language

import com.intellij.lang.ASTNode
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.ILeafElementType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet

object StructurizrTokenTypes {
    @JvmField
    val WORD: IElementType = object : IElementType("STRUCTURIZR_WORD", StructurizrLanguage), ILeafElementType {
        override fun createLeafNode(text: CharSequence): ASTNode = StructurizrWordLeaf(this, text)
    }

    @JvmField
    val STRING: IElementType = object : IElementType("STRUCTURIZR_STRING", StructurizrLanguage), ILeafElementType {
        override fun createLeafNode(text: CharSequence): ASTNode = StructurizrStringLeaf(this, text)
    }

    @JvmField
    val COLOR = IElementType("STRUCTURIZR_COLOR", StructurizrLanguage)

    @JvmField
    val SCRIPT_TEXT = IElementType("STRUCTURIZR_SCRIPT_TEXT", StructurizrLanguage)

    @JvmField
    val LBRACE = IElementType("STRUCTURIZR_LBRACE", StructurizrLanguage)

    @JvmField
    val RBRACE = IElementType("STRUCTURIZR_RBRACE", StructurizrLanguage)

    @JvmField
    val EQUALS = IElementType("STRUCTURIZR_EQUALS", StructurizrLanguage)

    @JvmField
    val ARROW = IElementType("STRUCTURIZR_ARROW", StructurizrLanguage)

    @JvmField
    val LINE_COMMENT = IElementType("STRUCTURIZR_LINE_COMMENT", StructurizrLanguage)

    @JvmField
    val BLOCK_COMMENT = IElementType("STRUCTURIZR_BLOCK_COMMENT", StructurizrLanguage)

    val COMMENTS: TokenSet = TokenSet.create(LINE_COMMENT, BLOCK_COMMENT)

    val STRINGS: TokenSet = TokenSet.create(STRING)
}

object StructurizrElementTypes {
    @JvmField
    val FILE: IFileElementType = IFileElementType(StructurizrLanguage)

    @JvmField
    val KEYWORD_STATEMENT: IElementType = StructurizrKeywordStatement.Type

    @JvmField
    val IDENTIFIER_ASSIGNMENT: IElementType = StructurizrIdentifierAssignment.Type

    @JvmField
    val RELATIONSHIP_STATEMENT: IElementType = StructurizrRelationship.Type

    @JvmField
    val BLOCK: IElementType = StructurizrBlock.Type

    @JvmField
    val SCRIPT_BLOCK: IElementType = StructurizrScriptBlock.Type
}
