package ru.wildberries.intellij.structurizr.language

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.lang.ParserDefinition
import com.intellij.lang.PsiParser
import com.intellij.lexer.Lexer
import com.intellij.openapi.project.Project
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.TokenSet
import ru.wildberries.intellij.structurizr.language.StructurizrElementTypes.BLOCK
import ru.wildberries.intellij.structurizr.language.StructurizrElementTypes.IDENTIFIER_ASSIGNMENT
import ru.wildberries.intellij.structurizr.language.StructurizrElementTypes.KEYWORD_STATEMENT
import ru.wildberries.intellij.structurizr.language.StructurizrElementTypes.RELATIONSHIP_STATEMENT
import ru.wildberries.intellij.structurizr.language.StructurizrElementTypes.SCRIPT_BLOCK

class StructurizrParserDefinition : ParserDefinition {
    override fun createLexer(project: Project): Lexer = StructurizrLexer()

    override fun createParser(project: Project): PsiParser = StructurizrParser()

    override fun createFile(viewProvider: FileViewProvider): StructurizrFile = StructurizrFile(viewProvider)

    override fun getFileNodeType(): IFileElementType = StructurizrElementTypes.FILE

    override fun getWhitespaceTokens(): TokenSet = TokenSet.create(TokenType.WHITE_SPACE)

    override fun getCommentTokens(): TokenSet = StructurizrTokenTypes.COMMENTS

    override fun getStringLiteralElements(): TokenSet = StructurizrTokenTypes.STRINGS

    /** Nodes of our own types are PSI elements already; anything else gets a plain wrapper. */
    override fun createElement(node: ASTNode): PsiElement =
        when (node.elementType) {
            KEYWORD_STATEMENT, IDENTIFIER_ASSIGNMENT, RELATIONSHIP_STATEMENT, BLOCK, SCRIPT_BLOCK -> node.psi
            else -> ASTWrapperPsiElement(node)
        }
}
