package ru.wildberries.intellij.structurizr.language

import com.intellij.codeInsight.highlighting.BraceMatcher
import com.intellij.lang.BracePair
import com.intellij.lang.Commenter
import com.intellij.lang.PairedBraceMatcher
import com.intellij.openapi.editor.highlighter.HighlighterIterator
import com.intellij.openapi.fileTypes.FileType
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IElementType
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes.LBRACE
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes.RBRACE

/** `//` line comments and `/* */` block comments. `#` is left alone: it also starts a colour. */
class StructurizrCommenter : Commenter {
    override fun getLineCommentPrefix(): String = "// "

    override fun getBlockCommentPrefix(): String = "/* "

    override fun getBlockCommentSuffix(): String = " */"

    override fun getCommentedBlockCommentPrefix(): String? = null

    override fun getCommentedBlockCommentSuffix(): String? = null
}

/** `{` and `}` are matched and highlighted as a structural pair. */
class StructurizrBraceMatcher : BraceMatcher, PairedBraceMatcher {
    override fun getPairs(): Array<BracePair> = PAIRS

    override fun getBraceTokenGroupId(tokenType: IElementType): Int = 1

    override fun isLBraceToken(iterator: HighlighterIterator, fileText: CharSequence, fileType: FileType): Boolean =
        iterator.tokenType == LBRACE

    override fun isRBraceToken(iterator: HighlighterIterator, fileText: CharSequence, fileType: FileType): Boolean =
        iterator.tokenType == RBRACE

    override fun isPairBraces(lBraceType: IElementType, rBraceType: IElementType): Boolean =
        lBraceType == LBRACE && rBraceType == RBRACE

    override fun isStructuralBrace(iterator: HighlighterIterator, fileText: CharSequence, fileType: FileType): Boolean = true

    override fun getOppositeBraceTokenType(tokenType: IElementType): IElementType =
        if (tokenType == LBRACE) RBRACE else LBRACE

    override fun isPairedBracesAllowedBeforeType(lBraceType: IElementType, rBraceType: IElementType?): Boolean = true

    override fun getCodeConstructStart(file: PsiFile, openingBraceOffset: Int): Int =
        file.findElementAt(openingBraceOffset)?.parent?.textRange?.startOffset ?: openingBraceOffset

    companion object {
        private val PAIRS = arrayOf(BracePair(LBRACE, RBRACE, true))
    }
}
