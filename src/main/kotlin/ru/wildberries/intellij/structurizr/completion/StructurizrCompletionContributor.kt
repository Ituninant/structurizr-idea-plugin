package ru.wildberries.intellij.structurizr.completion

import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionProvider
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.codeInsight.completion.PrioritizedLookupElement
import com.intellij.icons.AllIcons
import com.intellij.patterns.PlatformPatterns
import com.intellij.util.ProcessingContext
import ru.wildberries.intellij.structurizr.index.ElementDefinition
import ru.wildberries.intellij.structurizr.index.StructurizrWorkspaceIndex
import ru.wildberries.intellij.structurizr.language.StructurizrFile
import ru.wildberries.intellij.structurizr.language.StructurizrIcons
import ru.wildberries.intellij.structurizr.language.StructurizrLanguage
import ru.wildberries.intellij.structurizr.navigation.StructurizrReferences

/**
 * Proposes the keywords that fit the block being edited and, where a statement refers to a model element,
 * every element the workspace has, whichever file defines it.
 */
class StructurizrCompletionContributor : CompletionContributor() {
    init {
        extend(
            CompletionType.BASIC,
            PlatformPatterns.psiElement().withLanguage(StructurizrLanguage),
            StructurizrCompletionProvider(),
        )
    }
}

/** Elements come before keywords: where both are possible, an element is what is being written. */
private const val ELEMENT_PRIORITY = 100.0

class StructurizrCompletionProvider : CompletionProvider<CompletionParameters>() {
    override fun addCompletions(parameters: CompletionParameters, context: ProcessingContext, result: CompletionResultSet) {
        val file = parameters.originalFile as? StructurizrFile ?: return
        val position = StructurizrReferences.contextAt(file, parameters.offset)

        if (position.role != null || position.valuePosition) {
            val index = StructurizrWorkspaceIndex.of(file.project)
            val elements = index.elementsVisibleFrom(file)
            val excluded = position.excluded?.text

            if (position.role != null) {
                for (definition in elements) {
                    if (definition.name == excluded) continue
                    val lookup = LookupElementBuilder.create(definition.name)
                        .withTypeText(definition.typeLabel)
                        .withTailText(definition.description?.let { " \"$it\"" } ?: "")
                        .withIcon(StructurizrIcons.ofElementKind(definition.kind))
                    val target = index.definitionAt(definition.location)
                    result.addElement(PrioritizedLookupElement.withPriority(if (target != null) lookup.withPsiElement(target) else lookup, ELEMENT_PRIORITY))
                }
            }
            if (position.valuePosition) {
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
