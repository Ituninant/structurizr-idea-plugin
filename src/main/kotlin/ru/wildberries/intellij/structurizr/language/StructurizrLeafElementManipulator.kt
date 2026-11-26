package ru.wildberries.intellij.structurizr.language

import com.intellij.openapi.util.TextRange
import com.intellij.psi.AbstractElementManipulator
import com.intellij.psi.impl.source.tree.LeafPsiElement
import com.intellij.psi.impl.source.tree.ChangeUtil
import com.intellij.psi.impl.source.tree.LeafElement

/**
 * Lets the IDE replace the text of a word or of a string, which completion and Rename do whenever a leaf
 * carries a reference: the new text is written to a copy of the leaf that takes the place of the old one.
 */
class StructurizrLeafElementManipulator : AbstractElementManipulator<LeafPsiElement>() {
    override fun handleContentChange(element: LeafPsiElement, range: TextRange, newContent: String): LeafPsiElement {
        val oldText = element.text
        val text = oldText.substring(0, range.startOffset) + newContent + oldText.substring(range.endOffset)
        // A copy, not a fresh leaf: it keeps what the IDE records about the place of the word on its line,
        // which it asks for when the leaf takes the place of the old one.
        val replacement = ChangeUtil.copyLeafWithText(element.node as LeafElement, text)
        element.node.treeParent.replaceChild(element.node, replacement)
        return replacement.psi as LeafPsiElement
    }
}
