package org.itanton.structurizr.language

import com.intellij.openapi.util.IconLoader
import org.itanton.structurizr.index.SOFTWARE_SYSTEM as SOFTWARE_SYSTEM_KEYWORD
import org.itanton.structurizr.index.VIEW_KINDS
import javax.swing.Icon

object StructurizrIcons {
    @JvmField val FILE = load("/icons/structurizr.svg")
    @JvmField val WORKSPACE = load("/icons/workspace.svg")
    @JvmField val MODEL = load("/icons/model.svg")
    @JvmField val VIEWS = load("/icons/views.svg")
    @JvmField val PERSON = load("/icons/person.svg")
    @JvmField val SOFTWARE_SYSTEM = load("/icons/software-system.svg")
    @JvmField val CONTAINER = load("/icons/container.svg")
    @JvmField val COMPONENT = load("/icons/component.svg")
    @JvmField val RELATIONSHIP = load("/icons/relationship.svg")
    @JvmField val DEPLOYMENT = load("/icons/deployment-node.svg")
    @JvmField val STYLES = load("/icons/styles.svg")

    @JvmField val ELEMENT = load("/icons/external-system.svg")

    private val DEPLOYMENT_TYPES = setOf("deploymentnode", "deploymentenvironment", "infrastructurenode", "deploymentgroup")

    private val ELEMENT_KEYWORDS = setOf("person", SOFTWARE_SYSTEM_KEYWORD, "container", "component", "element") + DEPLOYMENT_TYPES

    fun ofElementKind(kind: String): Icon = when (kind.lowercase()) {
        "person" -> PERSON
        SOFTWARE_SYSTEM_KEYWORD.lowercase() -> SOFTWARE_SYSTEM
        "container" -> CONTAINER
        "component" -> COMPONENT
        in DEPLOYMENT_TYPES -> DEPLOYMENT
        else -> ELEMENT
    }

    fun ofKeyword(keyword: String): Icon? {
        val lower = keyword.lowercase()
        if (lower in ELEMENT_KEYWORDS) return ofElementKind(lower)
        return when (lower) {
            "workspace" -> WORKSPACE
            "model" -> MODEL
            "views" -> VIEWS
            "styles" -> STYLES
            "relationship", "!relationship", "!relationships" -> RELATIONSHIP
            else -> VIEWS.takeIf { lower in VIEW_KINDS }
        }
    }

    private fun load(path: String): Icon = IconLoader.getIcon(path, StructurizrIcons::class.java)
}
