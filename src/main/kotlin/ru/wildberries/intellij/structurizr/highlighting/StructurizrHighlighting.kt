package ru.wildberries.intellij.structurizr.highlighting

import com.intellij.lang.ASTNode
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.lang.folding.FoldingBuilder
import com.intellij.lang.folding.FoldingDescriptor
import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.colors.EditorColors
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.openapi.options.colors.AttributesDescriptor
import com.intellij.openapi.options.colors.ColorDescriptor
import com.intellij.openapi.options.colors.ColorSettingsPage
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.tree.IElementType
import com.intellij.psi.util.PsiTreeUtil
import ru.wildberries.intellij.structurizr.language.StructurizrBlock
import ru.wildberries.intellij.structurizr.language.StructurizrIdentifierAssignment
import ru.wildberries.intellij.structurizr.language.StructurizrKeywordStatement
import ru.wildberries.intellij.structurizr.language.StructurizrLexer
import ru.wildberries.intellij.structurizr.language.StructurizrRelationship
import ru.wildberries.intellij.structurizr.language.StructurizrScriptBlock
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes
import ru.wildberries.intellij.structurizr.language.isWord
import ru.wildberries.intellij.structurizr.navigation.StructurizrReferences
import javax.swing.Icon
import ru.wildberries.intellij.structurizr.language.StructurizrIcons

/** Text attribute keys of the plugin; each falls back to the standard colour of its kind. */
object StructurizrColors {
    @JvmField
    val KEYWORD = key("STRUCTURIZR_KEYWORD", DefaultLanguageHighlighterColors.KEYWORD)

    @JvmField
    val STRING = key("STRUCTURIZR_STRING", DefaultLanguageHighlighterColors.STRING)

    @JvmField
    val IDENTIFIER = key("STRUCTURIZR_IDENTIFIER", DefaultLanguageHighlighterColors.IDENTIFIER)

    @JvmField
    val LINE_COMMENT = key("STRUCTURIZR_LINE_COMMENT", DefaultLanguageHighlighterColors.LINE_COMMENT)

    @JvmField
    val BLOCK_COMMENT = key("STRUCTURIZR_BLOCK_COMMENT", DefaultLanguageHighlighterColors.BLOCK_COMMENT)

    @JvmField
    val SCRIPT = key("STRUCTURIZR_SCRIPT", EditorColors.INJECTED_LANGUAGE_FRAGMENT)

    private fun key(name: String, fallback: TextAttributesKey): TextAttributesKey =
        TextAttributesKey.createTextAttributesKey(name, fallback)
}

/** Comments straight from the lexer; everything else is coloured by [StructurizrHighlightingAnnotator]. */
class StructurizrSyntaxHighlighter : SyntaxHighlighter {
    override fun getHighlightingLexer(): Lexer = StructurizrLexer()

    override fun getTokenHighlights(tokenType: IElementType?): Array<TextAttributesKey> = when (tokenType) {
        StructurizrTokenTypes.LINE_COMMENT -> arrayOf(StructurizrColors.LINE_COMMENT)
        StructurizrTokenTypes.BLOCK_COMMENT -> arrayOf(StructurizrColors.BLOCK_COMMENT)
        else -> emptyArray()
    }
}

class StructurizrSyntaxHighlighterFactory : SyntaxHighlighterFactory() {
    override fun getSyntaxHighlighter(project: Project?, virtualFile: VirtualFile?): SyntaxHighlighter = StructurizrSyntaxHighlighter()
}

/**
 * Colours by position in the statement, the way Dirk Groot's plugin does it:
 *
 * - the first word of a statement is a keyword: `model`, `person`, `!include`, `systemContext`, `tags`…;
 * - the word left of `=`, and both ends of `a -> b`, are identifiers;
 * - every other token of a statement is a string: names, descriptions, paths, colours, numbers;
 * - a word that refers to a model element (`!element x`, `include a b`) is an identifier too;
 * - the body of a `!script` block is injected code.
 *
 * Braces, `=` and whitespace are left plain.
 */
class StructurizrHighlightingAnnotator : Annotator {
    override fun annotate(element: PsiElement, holder: AnnotationHolder) {
        when (element) {
            is StructurizrKeywordStatement -> {
                val keyword = element.keyword
                // The first word of a line in an animation block is an element, as the other words are.
                highlight(holder, element, keyword, if (keyword != null && StructurizrReferences.roleOf(keyword) != null) StructurizrColors.IDENTIFIER else StructurizrColors.KEYWORD)
                for (argument in element.arguments) {
                    val key = if (StructurizrReferences.roleOf(argument) != null) StructurizrColors.IDENTIFIER else StructurizrColors.STRING
                    highlight(holder, element, argument, key)
                }
            }
            is StructurizrIdentifierAssignment -> highlight(holder, element, element.identifier, StructurizrColors.IDENTIFIER)
            is StructurizrRelationship -> {
                highlight(holder, element, element.source, StructurizrColors.IDENTIFIER)
                highlight(holder, element, element.arrow, StructurizrColors.KEYWORD)
                element.destination?.let { highlight(holder, element, it, if (it.isWord) StructurizrColors.IDENTIFIER else StructurizrColors.STRING) }
                element.description.forEach { highlight(holder, element, it, StructurizrColors.STRING) }
            }
            is StructurizrScriptBlock -> highlight(holder, element, element.text, StructurizrColors.SCRIPT)
        }
    }

    /**
     * Colours [part] of [statement]. A part can be coloured only as long as it is in the statement: the
     * IDE reports an error for a range outside the element being annotated, and what has been replaced
     * in the tree has no place in the file any more.
     */
    private fun highlight(holder: AnnotationHolder, statement: PsiElement, part: PsiElement?, key: TextAttributesKey) {
        if (part == null) return
        var node: PsiElement? = part
        while (node != null && node !== statement) node = node.parent
        if (node == null) return
        holder.newSilentAnnotation(HighlightSeverity.INFORMATION).range(part.textRange).textAttributes(key).create()
    }
}

/** Lets the user pick other colours for the five kinds of text. */
class StructurizrColorSettingsPage : ColorSettingsPage {
    override fun getIcon(): Icon = StructurizrIcons.FILE

    override fun getHighlighter(): SyntaxHighlighter = StructurizrSyntaxHighlighter()

    override fun getDemoText(): String =
        """
        // A comment
        workspace "Bank" {
            model {
                client = <keyword>person</keyword> <string>"Client"</string>
                sys = <keyword>softwareSystem</keyword> <string>"System"</string> {
                    <identifier>api</identifier> = <keyword>container</keyword> <string>"API"</string>
                }
                <identifier>client</identifier> <keyword>-></keyword> <identifier>api</identifier> <string>"uses"</string>
            }
        }
        """.trimIndent()

    override fun getAdditionalHighlightingTagToDescriptorMap(): Map<String, TextAttributesKey> = mapOf(
        "keyword" to StructurizrColors.KEYWORD,
        "string" to StructurizrColors.STRING,
        "identifier" to StructurizrColors.IDENTIFIER,
    )

    override fun getDisplayName(): String = "Structurizr DSL (WBBI)"

    override fun getAttributeDescriptors(): Array<AttributesDescriptor> = arrayOf(
        "Keyword" to StructurizrColors.KEYWORD,
        "String" to StructurizrColors.STRING,
        "Identifier" to StructurizrColors.IDENTIFIER,
        "Line comment" to StructurizrColors.LINE_COMMENT,
        "Block comment" to StructurizrColors.BLOCK_COMMENT,
        "Script" to StructurizrColors.SCRIPT,
    ).map { AttributesDescriptor(it.first, it.second) }.toTypedArray()

    override fun getColorDescriptors(): Array<ColorDescriptor> = ColorDescriptor.EMPTY_ARRAY
}

/** Blocks and script bodies fold into `...`. */
class StructurizrFoldingBuilder : FoldingBuilder {
    override fun buildFoldRegions(root: ASTNode, document: Document): Array<FoldingDescriptor> {
        val nodes = PsiTreeUtil.collectElements(root.psi) { it is StructurizrBlock }
        return nodes.mapNotNull { node ->
            val range = node.textRange
            val firstLineEnd = document.getLineEndOffset(document.getLineNumber(range.startOffset)) + 1
            val lastLineStart = document.getLineStartOffset(document.getLineNumber(range.endOffset - 1))
            if (lastLineStart > firstLineEnd) FoldingDescriptor(node, TextRange.create(firstLineEnd, lastLineStart)) else null
        }.toTypedArray()
    }

    override fun getPlaceholderText(node: ASTNode): String = "..."

    override fun isCollapsedByDefault(node: ASTNode): Boolean = false
}
