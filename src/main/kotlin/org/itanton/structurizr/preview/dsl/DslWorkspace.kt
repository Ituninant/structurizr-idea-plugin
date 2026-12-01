package org.itanton.structurizr.preview.dsl

import org.itanton.structurizr.model.ElementIdentifiers
import org.itanton.structurizr.model.IdentifierContext

enum class DslElementType(val displayName: String, val defaultTag: String) {
    PERSON("Person", "Person"),
    SOFTWARE_SYSTEM("Software System", "Software System"),
    CONTAINER("Container", "Container"),
    COMPONENT("Component", "Component"),
    DEPLOYMENT_NODE("Deployment Node", "Deployment Node"),
    INFRASTRUCTURE_NODE("Infrastructure Node", "Infrastructure Node"),
    SOFTWARE_SYSTEM_INSTANCE("Software System Instance", "Software System Instance"),
    CONTAINER_INSTANCE("Container Instance", "Container Instance"),
}

class DslElement(
    val uid: Int,
    val identifier: String?,
    val type: DslElementType,
    var name: String,
    var description: String = "",
    var technology: String = "",
    val parent: DslElement? = null,
    val environment: String? = null,
    val instanceOf: String? = null,
) {
    val tags: MutableSet<String> = linkedSetOf("Element", type.defaultTag)

    val selfAndAncestors: Sequence<DslElement> get() = generateSequence(this) { it.parent }

    override fun toString(): String = "${type.displayName}(${identifier ?: uid}: $name)"
}

class DslRelationship(
    val source: DslElement,
    val destination: DslElement,
    val description: String = "",
    val technology: String = "",
) {
    val tags: MutableSet<String> = linkedSetOf("Relationship")
}

enum class DslViewType(val displayName: String, val keyPrefix: String) {
    SYSTEM_LANDSCAPE("System Landscape", "SystemLandscape"),
    SYSTEM_CONTEXT("System Context", "SystemContext"),
    CONTAINER("Container", "Container"),
    COMPONENT("Component", "Component"),
    DEPLOYMENT("Deployment", "Deployment"),
    DYNAMIC("Dynamic", "Dynamic"),
    FILTERED("Filtered", "Filtered"),
    CUSTOM("Custom", "Custom"),
    IMAGE("Image", "Image"),
}

data class DslDynamicStep(val source: String, val destination: String, val description: String)

class DslView(
    val type: DslViewType,
    var key: String,
    val scope: String? = null,
    val environment: String? = null,
    var description: String = "",
    val generated: Boolean = false,
) {
    var title: String = ""
    val includes: MutableList<String> = mutableListOf()
    val excludes: MutableList<String> = mutableListOf()
    val steps: MutableList<DslDynamicStep> = mutableListOf()
    var isDefault: Boolean = false

    var baseKey: String? = null
    var filterInclude: Boolean = true
    val filterTags: MutableList<String> = mutableListOf()
}

class DslWorkspace {
    var name: String = "Workspace"
    var description: String = ""
    val elements: MutableList<DslElement> = mutableListOf()
    val relationships: MutableList<DslRelationship> = mutableListOf()
    val views: MutableList<DslView> = mutableListOf()

    private val identifiers = ElementIdentifiers<DslElement>()
    private val qualifiedNames = mutableMapOf<DslElement, String>()
    private val instanceContexts = mutableMapOf<DslElement, IdentifierContext>()

    internal val environmentIdentifiers: MutableMap<String, String> = linkedMapOf()

    internal fun register(
        element: DslElement,
        context: IdentifierContext,
    ) {
        elements += element
        if (element.instanceOf != null) instanceContexts[element] = context
        val identifier = element.identifier?.takeIf { it.isNotEmpty() } ?: return
        val name = context.qualify(identifier)
        identifiers.register(name, element)
        qualifiedNames[element] = name
    }

    internal fun identifierOf(element: DslElement): String? = qualifiedNames[element]

    fun environmentName(reference: String?): String? =
        reference?.let { name -> environmentIdentifiers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value ?: name }

    fun resolve(identifier: String?): DslElement? = identifiers.resolve(identifier)?.value

    internal fun resolve(identifier: String?, context: IdentifierContext): DslElement? = identifiers.resolve(identifier, context)?.value

    internal fun resolveInstance(instance: DslElement): DslElement? =
        resolve(instance.instanceOf, instanceContexts[instance] ?: IdentifierContext())

    fun children(of: DslElement): List<DslElement> = elements.filter { it.parent === of }

    fun findView(key: String?): DslView? = views.firstOrNull { it.key == key }
}
