package ru.wildberries.intellij.structurizr.language

import com.intellij.openapi.util.TextRange
import com.intellij.psi.AbstractElementManipulator

/**
 * Lets the IDE replace the text of a word, which completion and Rename do whenever a word carries a
 * reference: the new text is written to a fresh leaf that takes the place of the old one.
 */
class StructurizrWordElementManipulator : AbstractElementManipulator<StructurizrWordLeaf>() {
    override fun handleContentChange(element: StructurizrWordLeaf, range: TextRange, newContent: String): StructurizrWordLeaf {
        val oldText = element.text
        val text = oldText.substring(0, range.startOffset) + newContent + oldText.substring(range.endOffset)
        val replacement = StructurizrWordLeaf(element.node.elementType, text)
        element.node.treeParent.replaceChild(element.node, replacement)
        return replacement
    }
}
