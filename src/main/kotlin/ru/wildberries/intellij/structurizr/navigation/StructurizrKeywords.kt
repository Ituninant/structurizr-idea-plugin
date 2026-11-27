package ru.wildberries.intellij.structurizr.navigation

import ru.wildberries.intellij.structurizr.index.SOFTWARE_SYSTEM
import ru.wildberries.intellij.structurizr.index.VIEW_KINDS as MODEL_VIEW_KINDS

/**
 * Keywords of the Structurizr DSL, and where in a file a statement may start with which of them.
 *
 * The lists follow the language reference (docs.structurizr.com/dsl/language) and the plugin
 * "Structurizr DSL" by Jakub Jirák (Apache License 2.0), see THIRD_PARTY_NOTICES.md.
 */
object StructurizrKeywords {
    val CORE: List<String> = listOf("workspace", "model", "views", "configuration")

    /** Element types that can stand right of `=`: `sys = softwareSystem "Name"`. */
    val ELEMENT_TYPES: List<String> = listOf("person", SOFTWARE_SYSTEM, "container", "component", "element")

    /** Deployment elements and the statements of their bodies. */
    val DEPLOYMENT: List<String> = listOf(
        "deploymentEnvironment", "deploymentGroup", "deploymentNode", "infrastructureNode",
        SOFTWARE_SYSTEM + "Instance", "containerInstance", "instanceOf", "healthCheck",
    )

    /** The kinds of view, as written; the list is kept by the model of the workspace, which tells views from the model by it. */
    val VIEWS: List<String> = MODEL_VIEW_KINDS.map { word ->
        // Lower case in the model, as the keywords are written here: `systemLandscape`, `systemContext`.
        word.replace("systemlandscape", "systemLandscape").replace("systemcontext", "systemContext")
    }

    /** Statements inside one view. */
    val VIEW_CONTENT: List<String> = listOf(
        "include", "exclude", "autoLayout", "default", "animation", "title", "description", "properties",
    )

    /** What the `views` block holds besides the views themselves. */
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

    /** Statements allowed in the body of an element: a group, as in the model, `group "Name" { … }`, holds the elements inside it. */
    val ELEMENT_BODY: List<String> = listOf(
        "description", "technology", "tags", "tag", "url", "properties", "perspectives", "documentation", "adrs", "decisions", "group",
    )

    /** What the body of a relationship may hold. */
    val RELATIONSHIP_BODY: List<String> = listOf("tags", "tag", "url", "properties", "perspectives")

    val WORKSPACE_BODY: List<String> = listOf("name", "description", "properties", "documentation", "adrs", "decisions", "branding")

    /**
     * Blocks that take no statements, by their keyword in lower case: a property and a perspective are named
     * by a string, `properties { "structurizr.groupSeparator" "/" }`, and documentation holds free text.
     */
    val FREE_CONTENT: Set<String> = setOf("properties", "perspectives", "documentation", "adrs", "decisions")

    /** Statements of the `configuration` block. */
    val CONFIGURATION: List<String> = listOf("scope", "visibility", "users", "properties")

    /** What the `styles` block holds besides the styles: the wrappers for light and dark mode. */
    val STYLES_BLOCK: List<String> = listOf("light", "dark")

    /** Statements that define elements directly in the model. */
    val MODEL_STATEMENTS: List<String> = ELEMENT_TYPES + DEPLOYMENT + listOf("archetypes", "group", "enterprise")

    /** Block keywords whose statements describe the model; `!element x { … }` adds to an element, like a model body. */
    private val MODEL_BLOCKS: Set<String> = setOf("model", "group", "enterprise", "deploymentenvironment", "!element")

    /** The kinds of view; `views` is the block that holds them. */
    private val VIEW_KINDS: Set<String> = VIEWS.map { it.lowercase() }.toSet()

    /** The body of a dynamic view and the steps of its animation: lines of element identifiers and relationships. */
    private val DYNAMIC_VIEW_BLOCKS: Set<String> = setOf("dynamic", "animation")

    /** The built-in element types, lower case; a custom type is anything that stands right of `=` in the workspace. */
    private val ELEMENT_TYPE_KEYWORDS: Set<String> = ELEMENT_TYPES.map { it.lowercase() }.toSet()

    /** True for a block that can contain relationships, in any file. */
    fun isModelBlock(keyword: String?): Boolean = keyword in MODEL_BLOCKS

    /** True for the `views` block and for the body of a view. */
    fun isViewBlock(keyword: String?): Boolean = keyword == "views" || keyword in VIEW_KINDS

    /**
     * Keywords that may start a statement directly inside the blocks whose keywords are [enclosing],
     * innermost first (lower case; empty at the file level). [elementBody] is true when the innermost block is
     * the body of an element definition, `sys = softwareSystem "S" { … }`, whose keyword is then its type.
     */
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
            // In styles, `element` and `relationship` name a style; everywhere else an element body.
            "styles" in blocks -> if (block == "element" || block == "relationship") STYLE_PROPERTIES else STYLE_TARGETS + STYLES_BLOCK
            block == "relationship" -> RELATIONSHIP_BODY
            block == "element" -> ELEMENT_BODY + DEPLOYMENT + DIRECTIVES
            block == "configuration" -> CONFIGURATION
            else -> DIRECTIVES
        }
    }

    /**
     * The same for the top level of a file that has no block of its own and is `!include`d in blocks with the
     * keywords [contexts] (lower case): the file continues those blocks. [customTypes] are the element types of
     * the workspace that are not built in, so that a fragment included in the body of such an element is
     * recognised as an element body. When the file goes to different kinds of blocks, only the directives are
     * certainly allowed everywhere.
     */
    fun fragmentKeywords(contexts: Set<String>, customTypes: Set<String> = emptySet()): List<String> = when {
        contexts.isEmpty() -> CORE + DIRECTIVES
        contexts.size == 1 -> statementKeywords(contexts.toList(), isElementType(contexts.single(), customTypes))
        contexts.all { it in MODEL_BLOCKS } -> statementKeywords(listOf("model"))
        contexts.all { isViewBlock(it) } -> statementKeywords(listOf("views"))
        else -> DIRECTIVES
    }

    /**
     * True where a new statement can be a relationship, `source -> destination`, so that the elements are what
     * to propose at the start of the statement: in the model, in the body of an element, and in a dynamic view.
     */
    fun allowsRelationships(enclosing: List<String?>, elementBody: Boolean): Boolean =
        elementBody || enclosing.any { it?.lowercase() in MODEL_BLOCKS || it?.lowercase() in DYNAMIC_VIEW_BLOCKS }

    /** The same for the top level of a fragment, see [fragmentKeywords]. */
    fun fragmentAllowsRelationships(contexts: Set<String>, customTypes: Set<String> = emptySet()): Boolean =
        contexts.isNotEmpty() && contexts.all { it in MODEL_BLOCKS || it in DYNAMIC_VIEW_BLOCKS || isElementType(it, customTypes) }

    /** True for the keyword of the body of an element definition: a built-in type or one of [customTypes]. */
    fun isElementType(keyword: String?, customTypes: Set<String>): Boolean =
        keyword?.lowercase()?.let { it in ELEMENT_TYPE_KEYWORDS || it in customTypes } == true
}
