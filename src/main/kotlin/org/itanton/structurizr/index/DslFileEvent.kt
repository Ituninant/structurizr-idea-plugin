package org.itanton.structurizr.index

import org.itanton.structurizr.model.IdentifierMode

internal sealed interface DslFileEvent {
    val offset: Int

    data class Definition(val element: ElementDefinition) : DslFileEvent {
        override val offset: Int get() = element.location.offset
    }

    data class Include(val directive: IncludeDirective, override val offset: Int, val insideView: Boolean) : DslFileEvent
    data class Mode(val mode: IdentifierMode, override val offset: Int) : DslFileEvent
    data class OpenElement(val definition: ElementDefinition, override val offset: Int) : DslFileEvent
    data class OpenExisting(val identifier: String, override val offset: Int) : DslFileEvent
    data class CloseElement(override val offset: Int) : DslFileEvent

    data class Relationship(val definition: RelationshipDefinition, val implicitSource: Boolean) : DslFileEvent {
        override val offset: Int get() = definition.location.offset
    }
}
