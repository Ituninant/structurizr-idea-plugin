package ru.wildberries.intellij.structurizr.language

import com.intellij.lang.ASTNode
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.ILeafElementType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet

/**
 * Leaf token types.
 *
 * The lexer does not know any keywords: every unquoted run of characters is a [WORD], whether it is `model`,
 * `!include`, an identifier or a number. What a word means is decided by its position in the statement.
 */
object StructurizrTokenTypes {
    /** A word; the node is a [StructurizrWordLeaf], so that references can be attached to it. */
    @JvmField
    val WORD: IElementType = object : IElementType("STRUCTURIZR_WORD", StructurizrLanguage), ILeafElementType {
        override fun createLeafNode(text: CharSequence): ASTNode = StructurizrWordLeaf(this, text)
    }

    /** A string; the node is a [StructurizrStringLeaf], as a path (`!include "a.dsl"`) may be in quotes. */
    @JvmField
    val STRING: IElementType = object : IElementType("STRUCTURIZR_STRING", StructurizrLanguage), ILeafElementType {
        override fun createLeafNode(text: CharSequence): ASTNode = StructurizrStringLeaf(this, text)
    }

    @JvmField
    val COLOR = IElementType("STRUCTURIZR_COLOR", StructurizrLanguage)

    /** The body of a `!script { … }` block, emitted as one token. */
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

/**
 * Node types; each is defined next to its PSI class in [StructurizrPsi].
 *
 * The grammar is small and generic on purpose:
 *
 * ```
 * file        ::= statement*
 * statement   ::= WORD arguments* block?            // keyword statement: `model { … }`, `!include a.dsl`, `tags "x"`
 *               | WORD '=' (statement | block)      // identifier assignment: `sys = softwareSystem "Name" { … }`
 *               | [WORD] '->' arguments* block?     // relationship: `a -> b "uses"`
 *               | block                             // a bare `{ … }`
 * block       ::= '{' statement* '}'
 * ```
 *
 * Every statement therefore has a shape the editor can reason about, even when the plugin does not know the
 * keyword; unknown syntax never breaks the rest of the file.
 */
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
