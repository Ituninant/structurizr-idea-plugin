package org.itanton.structurizr.completion

import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionInitializationContext
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionProvider
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.codeInsight.completion.PrioritizedLookupElement
import com.intellij.icons.AllIcons
import com.intellij.patterns.PlatformPatterns
import com.intellij.util.ProcessingContext
import org.itanton.structurizr.index.ElementDefinition
import org.itanton.structurizr.index.StructurizrWorkspaceIndex
import org.itanton.structurizr.language.StructurizrFile
import org.itanton.structurizr.language.StructurizrIcons
import org.itanton.structurizr.language.StructurizrLanguage
import org.itanton.structurizr.language.StructurizrWordLeaf
import org.itanton.structurizr.navigation.StructurizrReferences

class StructurizrCompletionContributor : CompletionContributor() {
    init {
        extend(
            CompletionType.BASIC,
            PlatformPatterns.psiElement().withLanguage(StructurizrLanguage),
            StructurizrCompletionProvider(),
        )
    }

    override fun beforeCompletion(context: CompletionInitializationContext) {
        val file = context.file as? StructurizrFile ?: return
        val offset = context.selectionEndOffset
        val word = if (offset > 0) file.findElementAt(offset - 1) as? StructurizrWordLeaf else null
        if (word != null && '.' in word.text && StructurizrReferences.elementPositionOf(word) != null) {
            context.replacementOffset = word.textRange.endOffset
        }
    }
}

private const val ELEMENT_PRIORITY = 100.0

class StructurizrCompletionProvider : CompletionProvider<CompletionParameters>() {
    override fun addCompletions(parameters: CompletionParameters, context: ProcessingContext, result: CompletionResultSet) {
        val file = parameters.originalFile as? StructurizrFile ?: return
        val position = StructurizrReferences.contextAt(file, parameters.offset)

        if (position.role != null || position.valuePosition) {
            val index = StructurizrWorkspaceIndex.of(file.project)
            val url = file.virtualFile?.url ?: return
            val workspace = index.workspace
            val excluded = position.excluded?.let { workspace.endpointDefinition(it.text, url, it.textOffset)?.location }

            if (position.role != null) {
                val offset = parameters.offset
                val word = if (offset > 0) file.findElementAt(offset - 1) as? StructurizrWordLeaf else null
                val prefix = word?.text?.take(offset - word.textOffset)
                val elementResult = if (prefix != null && '.' in prefix) result.withPrefixMatcher(prefix) else result
                for ((identifier, definition) in workspace.completionElements(url, parameters.offset)) {
                    if (definition.location == excluded) continue
                    val lookup = LookupElementBuilder.create(identifier)
                        .withTypeText(definition.typeLabel)
                        .withTailText(definition.description?.let { " \"$it\"" } ?: "")
                        .withIcon(StructurizrIcons.ofElementKind(definition.kind))
                    val target = index.definitionAt(definition.location)
                    elementResult.addElement(PrioritizedLookupElement.withPriority(if (target != null) lookup.withPsiElement(target) else lookup, ELEMENT_PRIORITY))
                }
            }
            if (position.valuePosition) {
                val elements = workspace.elementsVisibleFrom(url)
                elements.map { it.kind }.filterNot { it.lowercase() in ElementDefinition.ELEMENT_KEYWORDS }.distinct().forEach {
                    result.addElement(
                        PrioritizedLookupElement.withPriority(
                            LookupElementBuilder.create(it).withTypeText("custom element").withIcon(StructurizrIcons.ELEMENT),
                            ELEMENT_PRIORITY,
                        ),
                    )
                }
            }
        }

        position.keywords.forEach { keyword ->
            result.addElement(
                LookupElementBuilder.create(keyword).withBoldness(true).withTypeText("keyword").withIcon(StructurizrIcons.ofKeyword(keyword) ?: AllIcons.Nodes.Static)
            )
        }
    }
}
