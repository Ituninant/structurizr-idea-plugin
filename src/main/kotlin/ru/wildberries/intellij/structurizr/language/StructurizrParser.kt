package ru.wildberries.intellij.structurizr.language

import com.intellij.lang.ASTNode
import com.intellij.lang.PsiBuilder
import com.intellij.lang.PsiParser
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import ru.wildberries.intellij.structurizr.language.StructurizrElementTypes.BLOCK
import ru.wildberries.intellij.structurizr.language.StructurizrElementTypes.FILE
import ru.wildberries.intellij.structurizr.language.StructurizrElementTypes.IDENTIFIER_ASSIGNMENT
import ru.wildberries.intellij.structurizr.language.StructurizrElementTypes.KEYWORD_STATEMENT
import ru.wildberries.intellij.structurizr.language.StructurizrElementTypes.RELATIONSHIP_STATEMENT
import ru.wildberries.intellij.structurizr.language.StructurizrElementTypes.SCRIPT_BLOCK
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes.ARROW
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes.COMMENTS
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes.EQUALS
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes.LBRACE
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes.RBRACE
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes.SCRIPT_TEXT
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes.WORD

/**
 * One statement per line; see [StructurizrElementTypes] for the grammar.
 * The parser never has to guess a keyword, so a statement with unknown syntax is still a well-formed node
 * and cannot break the statements after it.
 *
 * Whitespace and comments may stand between the tokens of a statement; [nextToken] looks past them.
 */
class StructurizrParser : PsiParser {
    override fun parse(root: IElementType, builder: PsiBuilder): ASTNode {
        val file = builder.mark()
        while (!builder.eof()) {
            parseStatement(builder)
        }
        file.done(FILE)
        return builder.treeBuilt
    }

    private fun parseStatement(b: PsiBuilder) {
        when (b.tokenType) {
            LBRACE -> parseBlock(b, BLOCK)
            RBRACE -> {
                val stray = b.mark()
                b.advanceLexer()
                stray.error("Unexpected '}'")
            }
            // Whitespace after a brace or a blank line is not the start of anything.
            TokenType.WHITE_SPACE, in COMMENTS -> b.advanceLexer()
            ARROW -> parseRelationship(b, hasSource = false)
            WORD -> when {
                b.nextToken() == EQUALS -> parseAssignment(b)
                b.nextToken() == ARROW && b.tokenText?.lowercase() !in RELATIONSHIP_FILTERS -> parseRelationship(b, hasSource = true)
                else -> parseKeywordStatement(b)
            }
            else -> parseKeywordStatement(b)
        }
    }

    /** `keyword argument* block?`; the keyword may be missing when the line starts with something else. */
    private fun parseKeywordStatement(b: PsiBuilder) {
        val statement = b.mark()
        if (b.tokenType == WORD) {
            b.advanceLexer()
        } else if (!b.eof() && b.tokenType != RBRACE) {
            b.advanceLexer() // a stray token: keep it inside this statement
        }
        parseArguments(b)
        if (b.tokenType == LBRACE) {
            // The lexer marks the body of a script as one token; a `{` followed by one is a script block.
            if (b.lookAhead(1) == SCRIPT_TEXT) parseScriptBlock(b) else parseBlock(b, BLOCK)
        }
        statement.done(KEYWORD_STATEMENT)
    }

    /** `identifier = statement` or `identifier = block`. */
    private fun parseAssignment(b: PsiBuilder) {
        val assignment = b.mark()
        skipTo(b, EQUALS)
        b.advanceLexer()
        when (b.tokenType) {
            LBRACE -> parseBlock(b, BLOCK)
            else -> if (b.eof() || b.tokenType == RBRACE) {
                // `x =` right before the end of the file or of its block, as while typing.
                b.mark().error("Expected a value after '='")
            } else {
                parseStatement(b)
            }
        }
        assignment.done(IDENTIFIER_ASSIGNMENT)
    }

    /** `[source] -> destination description* block?`. */
    private fun parseRelationship(b: PsiBuilder, hasSource: Boolean) {
        val relationship = b.mark()
        if (hasSource) {
            b.advanceLexer()
            skipTo(b, ARROW)
        }
        b.advanceLexer()
        parseArguments(b)
        if (b.tokenType == LBRACE) parseBlock(b, BLOCK)
        relationship.done(RELATIONSHIP_STATEMENT)
    }

    private fun parseBlock(b: PsiBuilder, type: IElementType) {
        val block = b.mark()
        b.advanceLexer()
        while (!b.eof() && b.tokenType != RBRACE) {
            parseStatement(b)
        }
        // An unclosed block is the usual state of a file in the middle of being edited; the error
        // belongs to a separate, empty marker, and the block itself is still closed normally.
        if (b.tokenType == RBRACE) b.advanceLexer() else b.mark().error("'}' expected")
        block.done(type)
    }

    private fun parseScriptBlock(b: PsiBuilder) {
        val block = b.mark()
        b.advanceLexer()
        if (b.tokenType == SCRIPT_TEXT) b.advanceLexer()
        if (b.tokenType == RBRACE) b.advanceLexer() else b.mark().error("'}' expected")
        block.done(SCRIPT_BLOCK)
    }

    /** Everything up to the end of the line or to a block. */
    private fun parseArguments(b: PsiBuilder) {
        while (!b.eof() && b.tokenType != RBRACE && b.tokenType != LBRACE && !b.startsLine()) {
            b.advanceLexer()
        }
    }

    /** The next token after the current one, whitespace and comments skipped; null at the end of the file. */
    private fun PsiBuilder.nextToken(): IElementType? {
        var steps = 1
        while (true) {
            val type = rawLookup(steps) ?: return null
            if (type != TokenType.WHITE_SPACE && type !in COMMENTS) return type
            steps++
        }
    }

    /** Consumes whitespace and comments up to the current token's [target], which stays current. */
    private fun skipTo(b: PsiBuilder, target: IElementType) {
        while (!b.eof() && b.tokenType != target) b.advanceLexer()
    }

    /** True when the current token is the first token on its line. */
    private fun PsiBuilder.startsLine(): Boolean {
        val offset = currentOffset
        var i = offset
        while (i > 0 && (originalText[i - 1] == ' ' || originalText[i - 1] == '\t')) i--
        return i == 0 || originalText[i - 1] == '\n' || originalText[i - 1] == '\r'
    }

    companion object {
        /** `exclude a -> b` of a view filters a relationship; it is not one. */
        private val RELATIONSHIP_FILTERS: Set<String> = setOf("include", "exclude")
    }
}
