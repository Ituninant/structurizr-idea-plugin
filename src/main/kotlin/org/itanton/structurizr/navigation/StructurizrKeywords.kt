package org.itanton.structurizr.navigation

import org.itanton.structurizr.index.SOFTWARE_SYSTEM
import org.itanton.structurizr.index.VIEW_KINDS as MODEL_VIEW_KINDS

object StructurizrKeywords {
    val CORE: List<String> = listOf("workspace", "model", "views", "configuration")

    val ELEMENT_TYPES: List<String> = listOf("person", SOFTWARE_SYSTEM, "container", "component", "element")

    val DEPLOYMENT: List<String> = listOf(
        "deploymentEnvironment", "deploymentGroup", "deploymentNode", "infrastructureNode",
        SOFTWARE_SYSTEM + "Instance", "containerInstance", "instanceOf", "healthCheck",
    )

    val VIEWS: List<String> = MODEL_VIEW_KINDS.map { word ->
        word.replace("systemlandscape", "systemLandscape").replace("systemcontext", "systemContext")
    }

    val VIEW_CONTENT: List<String> = listOf(
        "include", "exclude", "autoLayout", "default", "animation", "title", "description", "properties",
    )

    val VIEWS_BLOCK: List<String> = listOf("styles", "theme", "themes", "terminology", "properties")

    val STYLE_TARGETS: List<String> = listOf("element", "relationship")

    val STYLE_PROPERTIES: List<String> = listOf(
        "shape", "icon", "width", "height", "background", "color", "colour", "stroke", "strokeWidth", "fontSize", "border",
        "opacity", "metadata", "description", "thickness", "style", "routing", "jump", "position", "properties",
    )

    val DIRECTIVES: List<String> = listOf(
        "!include", "!docs", "!adrs", "!identifiers", "!impliedRelationships", "!constant", "!const", "!var", "!plugin",
        "!script", "!components", "!extend", "!ref", "!element", "!elements", "!relationship", "!relationships",
    )

    val ELEMENT_BODY: List<String> = listOf(
        "description", "technology", "tags", "tag", "url", "properties", "perspectives", "documentation", "adrs", "decisions", "group",
    )

    val RELATIONSHIP_BODY: List<String> = listOf("tags", "tag", "url", "properties", "perspectives")

    val WORKSPACE_BODY: List<String> = listOf("name", "description", "properties", "documentation", "adrs", "decisions", "branding")

    val FREE_CONTENT: Set<String> = setOf("properties", "perspectives", "documentation", "adrs", "decisions")

    val CONFIGURATION: List<String> = listOf("scope", "visibility", "users", "properties")

    val STYLES_BLOCK: List<String> = listOf("light", "dark")

    val MODEL_STATEMENTS: List<String> = ELEMENT_TYPES + DEPLOYMENT + listOf("archetypes", "group", "enterprise")

    private val MODEL_BLOCKS: Set<String> = setOf("model", "group", "enterprise", "deploymentenvironment", "!element")

    private val VIEW_KINDS: Set<String> = VIEWS.map { it.lowercase() }.toSet()

    private val DYNAMIC_VIEW_BLOCKS: Set<String> = setOf("dynamic", "animation")

    private val ELEMENT_TYPE_KEYWORDS: Set<String> = ELEMENT_TYPES.map { it.lowercase() }.toSet()

    fun isModelBlock(keyword: String?): Boolean = keyword in MODEL_BLOCKS

    fun isViewBlock(keyword: String?): Boolean = keyword == "views" || keyword in VIEW_KINDS

    fun statementKeywords(enclosing: List<String?>, elementBody: Boolean = false): List<String> {
        val blocks = enclosing.map { it?.lowercase() }
        val block = blocks.firstOrNull()
        return when {
            block == null -> CORE + DIRECTIVES
            block == "workspace" -> CORE + WORKSPACE_BODY + DIRECTIVES
            isModelBlock(block) -> MODEL_STATEMENTS + ELEMENT_BODY + DIRECTIVES
            elementBody -> ELEMENT_BODY + DEPLOYMENT + DIRECTIVES
            block == "views" -> VIEWS + VIEW_CONTENT + VIEWS_BLOCK + DIRECTIVES
            isViewBlock(block) -> VIEW_CONTENT
            "styles" in blocks -> if (block == "element" || block == "relationship") STYLE_PROPERTIES else STYLE_TARGETS + STYLES_BLOCK
            block == "relationship" -> RELATIONSHIP_BODY
            block == "element" -> ELEMENT_BODY + DEPLOYMENT + DIRECTIVES
            block == "configuration" -> CONFIGURATION
            else -> DIRECTIVES
        }
    }

    fun fragmentKeywords(contexts: Set<String>, customTypes: Set<String> = emptySet()): List<String> = when {
        contexts.isEmpty() -> CORE + DIRECTIVES
        contexts.size == 1 -> statementKeywords(contexts.toList(), isElementType(contexts.single(), customTypes))
        contexts.all { it in MODEL_BLOCKS } -> statementKeywords(listOf("model"))
        contexts.all { isViewBlock(it) } -> statementKeywords(listOf("views"))
        else -> DIRECTIVES
    }

    fun allowsRelationships(enclosing: List<String?>, elementBody: Boolean): Boolean =
        elementBody || enclosing.any { it?.lowercase() in MODEL_BLOCKS || it?.lowercase() in DYNAMIC_VIEW_BLOCKS }

    fun fragmentAllowsRelationships(contexts: Set<String>, customTypes: Set<String> = emptySet()): Boolean =
        contexts.isNotEmpty() && contexts.all { it in MODEL_BLOCKS || it in DYNAMIC_VIEW_BLOCKS || isElementType(it, customTypes) }

    fun isElementType(keyword: String?, customTypes: Set<String>): Boolean =
        keyword?.lowercase()?.let { it in ELEMENT_TYPE_KEYWORDS || it in customTypes } == true
}
