package ru.wildberries.intellij.structurizr.navigation

import ru.wildberries.intellij.structurizr.index.SOFTWARE_SYSTEM

/**
 * Keywords of the Structurizr DSL.
 *
 * The lists follow the plugin "Structurizr DSL" by Jakub Jirák (Apache License 2.0), see THIRD_PARTY_NOTICES.md.
 */
object StructurizrKeywords {
    val CORE: List<String> = listOf("workspace", "model", "views", "configuration")

    val MODEL_ELEMENTS: List<String> = listOf("person", SOFTWARE_SYSTEM, "container", "component", "group", "enterprise", "element")

    val DEPLOYMENT: List<String> = listOf(
        "deploymentEnvironment", "deploymentGroup", "deploymentNode", "infrastructureNode",
        SOFTWARE_SYSTEM + "Instance", "containerInstance", "instanceOf", "healthCheck",
    )

    val VIEWS: List<String> = listOf(
        "systemLandscape", "systemContext", "container", "component", "dynamic", "deployment", "filtered", "custom", "image",
    )

    val VIEW_CONTENT: List<String> = listOf(
        "include", "exclude", "autoLayout", "default", "animation", "title", "description", "properties", "theme", "styles",
    )

    val STYLE_TARGETS: List<String> = listOf("element", "relationship")

    val STYLE_PROPERTIES: List<String> = listOf(
        "shape", "icon", "width", "height", "background", "color", "colour", "stroke", "strokeWidth", "fontSize", "border",
        "opacity", "metadata", "thickness", "style", "routing", "position", "dashed",
    )

    val DIRECTIVES: List<String> = listOf(
        "!include", "!docs", "!adrs", "!identifiers", "!impliedRelationships", "!constant", "!const", "!var", "!plugin",
        "!script", "!components", "!extend", "!ref", "!element", "!elements", "!relationship", "!relationships",
    )

    /** Statements allowed in the body of an element. */
    val ELEMENT_BODY: List<String> = listOf("description", "technology", "tags", "url", "properties", "perspectives")

    val WORKSPACE_BODY: List<String> = listOf("description", "properties", "users", "themes", "branding", "terminology")

    /** Block keywords whose statements describe the model. */
    private val MODEL_BLOCKS: Set<String> = setOf("model", "group", "enterprise", "deploymentenvironment")

    private val VIEW_BLOCKS: Set<String> = VIEWS.map { it.lowercase() }.toSet()

    /** Blocks that can contain relationships, in any file. */
    fun isModelBlock(keyword: String?): Boolean = keyword in MODEL_BLOCKS

    fun isViewBlock(keyword: String?): Boolean = keyword in VIEW_BLOCKS || keyword == "views"

    /**
     * Keywords that may start a statement directly inside the block named [blockKeyword] (lower case, or
     * null at the file level). In a file without blocks, such as a fragment pulled in by `!include`,
     * [fragmentIsModel] and [fragmentIsViews] say what the file holds.
     */
    fun statementKeywords(
        blockKeyword: String?,
        elementBody: Boolean,
        fragmentIsModel: Boolean = false,
        fragmentIsViews: Boolean = false,
    ): List<String> = when {
        blockKeyword == null -> when {
            fragmentIsModel -> statementKeywords("model", false)
            fragmentIsViews -> VIEWS + VIEW_CONTENT
            else -> CORE + DIRECTIVES
        }
        blockKeyword == "workspace" -> CORE + WORKSPACE_BODY + DIRECTIVES
        isModelBlock(blockKeyword) -> MODEL_ELEMENTS + DEPLOYMENT + DIRECTIVES + ELEMENT_BODY
        elementBody -> ELEMENT_BODY + DEPLOYMENT + DIRECTIVES
        isViewBlock(blockKeyword) -> VIEWS + VIEW_CONTENT
        blockKeyword == "styles" -> STYLE_TARGETS + listOf("themes", "theme", "branding", "terminology")
        blockKeyword == "element" || blockKeyword == "relationship" -> STYLE_PROPERTIES
        else -> DIRECTIVES
    }
}
