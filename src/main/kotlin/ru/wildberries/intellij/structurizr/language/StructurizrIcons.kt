// Adapted from the plugin "Structurizr DSL" by Jakub Jirák, Apache License 2.0 (see THIRD_PARTY_NOTICES.md).
/*
 * Copyright 2026 Jakub Jirák
 * SPDX-License-Identifier: Apache-2.0
 */
package ru.wildberries.intellij.structurizr.language

import com.intellij.openapi.util.IconLoader
import ru.wildberries.intellij.structurizr.index.SOFTWARE_SYSTEM as SOFTWARE_SYSTEM_KEYWORD
import ru.wildberries.intellij.structurizr.index.VIEW_KINDS
import javax.swing.Icon

/**
 * Provides icon constants for the Structurizr DSL plugin.
 *
 * All icons are loaded lazily from the `/icons/` resource directory and exposed as
 * `@JvmField` constants for seamless Java interoperability (e.g. in `plugin.xml`).
 *
 * The icons of the kinds of a model element are outlines: a 24-unit grid drawn in the 16 px the lookup gives an
 * icon, a blue stroke and nothing filled. Each has a twin with a lighter blue, `<name>_dark.svg`, which the IDE
 * takes by itself in a dark theme.
 */
object StructurizrIcons {

    /** Loads an SVG icon from the plugin resource path. */
    private fun load(path: String): Icon = IconLoader.getIcon(path, StructurizrIcons::class.java)

    /** Icon for generic Structurizr DSL files. */
    @JvmField val FILE: Icon = load("/icons/structurizr.svg")

    /** Icon for a workspace element. */
    @JvmField val WORKSPACE: Icon = load("/icons/workspace.svg")

    /** Icon for a model element. */
    @JvmField val MODEL: Icon = load("/icons/model.svg")

    /** Icon for a views element. */
    @JvmField val VIEWS: Icon = load("/icons/views.svg")

    /** Icon for a person element. */
    @JvmField val PERSON: Icon = load("/icons/person.svg")

    /** Icon for a software system element. */
    @JvmField val SOFTWARE_SYSTEM: Icon = load("/icons/software-system.svg")

    /** Icon for a container element. */
    @JvmField val CONTAINER: Icon = load("/icons/container.svg")

    /** Icon for a component element. */
    @JvmField val COMPONENT: Icon = load("/icons/component.svg")

    /** Icon for a relationship element. */
    @JvmField val RELATIONSHIP: Icon = load("/icons/relationship.svg")

    /** Icon for a deployment element. */
    @JvmField val DEPLOYMENT: Icon = load("/icons/deployment-node.svg")

    /**
     * Icon for an element of a type the workspace made up: `store = Database "Store"`. A box with a dashed outline,
     * as the icon of such an element was before; the icon sheet draws it as an external system.
     */
    @JvmField val ELEMENT: Icon = load("/icons/external-system.svg")

    /** Icon for a styles element. */
    @JvmField val STYLES: Icon = load("/icons/styles.svg")

    /** The types that stand for a deployment element, lower case, as written right of `=`. */
    private val DEPLOYMENT_TYPES = setOf("deploymentnode", "deploymentenvironment", "infrastructurenode", "deploymentgroup")

    /**
     * The icon of a model element of the type [kind], as the type is written right of `=`: a person, a software
     * system, a container, a component or a deployment element by what it is, and the icon of a custom element
     * for a type of another name.
     */
    fun ofElementKind(kind: String): Icon = when (kind.lowercase()) {
        "person" -> PERSON
        SOFTWARE_SYSTEM_KEYWORD.lowercase() -> SOFTWARE_SYSTEM
        "container" -> CONTAINER
        "component" -> COMPONENT
        in DEPLOYMENT_TYPES -> DEPLOYMENT
        else -> ELEMENT
    }

    /**
     * The icon of a [keyword] of the language where it has one of its own: the blocks and the kinds of view, and
     * the type of an element for a keyword that is one. Null for every other keyword, which goes with the icon
     * the IDE gives keywords in general.
     */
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

    /** The keywords that name the type of a model element, lower case. */
    private val ELEMENT_KEYWORDS = setOf("person", SOFTWARE_SYSTEM_KEYWORD, "container", "component", "element") + DEPLOYMENT_TYPES
}
