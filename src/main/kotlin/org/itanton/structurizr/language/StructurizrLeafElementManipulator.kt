package org.itanton.structurizr.language

import com.intellij.openapi.util.TextRange
import com.intellij.psi.AbstractElementManipulator
import com.intellij.psi.impl.source.tree.LeafPsiElement
import com.intellij.psi.impl.source.tree.ChangeUtil
import com.intellij.psi.impl.source.tree.LeafElement

class StructurizrLeafElementManipulator : AbstractElementManipulator<LeafPsiElement>() {
    override fun handleContentChange(element: LeafPsiElement, range: TextRange, newContent: String): LeafPsiElement {
        val oldText = element.text
        val text = oldText.substring(0, range.startOffset) + newContent + oldText.substring(range.endOffset)
        val replacement = ChangeUtil.copyLeafWithText(element.node as LeafElement, text)
        element.node.treeParent.replaceChild(element.node, replacement)
        return replacement.psi as LeafPsiElement
    }
}
