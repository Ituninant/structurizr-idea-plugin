package org.itanton.structurizr.language

import com.intellij.lang.ASTNode
import com.intellij.lang.PsiBuilder
import com.intellij.lang.PsiParser
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import org.itanton.structurizr.language.StructurizrElementTypes.BLOCK
import org.itanton.structurizr.language.StructurizrElementTypes.FILE
import org.itanton.structurizr.language.StructurizrElementTypes.IDENTIFIER_ASSIGNMENT
import org.itanton.structurizr.language.StructurizrElementTypes.KEYWORD_STATEMENT
import org.itanton.structurizr.language.StructurizrElementTypes.RELATIONSHIP_STATEMENT
import org.itanton.structurizr.language.StructurizrElementTypes.SCRIPT_BLOCK
import org.itanton.structurizr.language.StructurizrTokenTypes.ARROW
import org.itanton.structurizr.language.StructurizrTokenTypes.COMMENTS
import org.itanton.structurizr.language.StructurizrTokenTypes.EQUALS
import org.itanton.structurizr.language.StructurizrTokenTypes.LBRACE
import org.itanton.structurizr.language.StructurizrTokenTypes.RBRACE
import org.itanton.structurizr.language.StructurizrTokenTypes.SCRIPT_TEXT
import org.itanton.structurizr.language.StructurizrTokenTypes.WORD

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
            LBRACE -> parseBlock(b)
            RBRACE -> {
                val stray = b.mark()
                b.advanceLexer()
                stray.error("Unexpected '}'")
            }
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

    private fun parseKeywordStatement(b: PsiBuilder) {
        val statement = b.mark()
        if (b.tokenType == WORD) {
            b.advanceLexer()
        } else if (!b.eof() && b.tokenType != RBRACE) {
            b.advanceLexer()
        }
        parseArguments(b)
        if (b.tokenType == LBRACE) {
            if (b.lookAhead(1) == SCRIPT_TEXT) parseScriptBlock(b) else parseBlock(b)
        }
        statement.done(KEYWORD_STATEMENT)
    }

    private fun parseAssignment(b: PsiBuilder) {
        val assignment = b.mark()
        skipTo(b, EQUALS)
        b.advanceLexer()
        when (b.tokenType) {
            LBRACE -> parseBlock(b)
            else -> if (b.eof() || b.tokenType == RBRACE) {
                b.mark().error("Expected a value after '='")
            } else {
                parseStatement(b)
            }
        }
        assignment.done(IDENTIFIER_ASSIGNMENT)
    }

    private fun parseRelationship(b: PsiBuilder, hasSource: Boolean) {
        val relationship = b.mark()
        if (hasSource) {
            b.advanceLexer()
            skipTo(b, ARROW)
        }
        b.advanceLexer()
        parseArguments(b)
        if (b.tokenType == LBRACE) parseBlock(b)
        relationship.done(RELATIONSHIP_STATEMENT)
    }

    private fun parseBlock(b: PsiBuilder) {
        val block = b.mark()
        b.advanceLexer()
        while (!b.eof() && b.tokenType != RBRACE) {
            parseStatement(b)
        }
        if (b.tokenType == RBRACE) b.advanceLexer() else b.mark().error("'}' expected")
        block.done(BLOCK)
    }

    private fun parseScriptBlock(b: PsiBuilder) {
        val block = b.mark()
        b.advanceLexer()
        if (b.tokenType == SCRIPT_TEXT) b.advanceLexer()
        if (b.tokenType == RBRACE) b.advanceLexer() else b.mark().error("'}' expected")
        block.done(SCRIPT_BLOCK)
    }

    private fun parseArguments(b: PsiBuilder) {
        while (!b.eof() && b.tokenType != RBRACE && b.tokenType != LBRACE && !b.startsLine()) {
            b.advanceLexer()
        }
    }

    private fun PsiBuilder.nextToken(): IElementType? {
        var steps = 1
        while (true) {
            val type = rawLookup(steps) ?: return null
            if (type != TokenType.WHITE_SPACE && type !in COMMENTS) return type
            steps++
        }
    }

    private fun skipTo(b: PsiBuilder, target: IElementType) {
        while (!b.eof() && b.tokenType != target) b.advanceLexer()
    }

    private fun PsiBuilder.startsLine(): Boolean {
        val offset = currentOffset
        var i = offset
        while (i > 0 && (originalText[i - 1] == ' ' || originalText[i - 1] == '\t')) i--
        return i == 0 || originalText[i - 1] == '\n' || originalText[i - 1] == '\r'
    }

    companion object {
        private val RELATIONSHIP_FILTERS: Set<String> = setOf("include", "exclude")
    }
}
