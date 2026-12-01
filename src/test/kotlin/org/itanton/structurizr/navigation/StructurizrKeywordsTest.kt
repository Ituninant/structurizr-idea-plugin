package org.itanton.structurizr.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StructurizrKeywordsTest {
    private fun keys(vararg enclosing: String?, elementBody: Boolean = false): List<String> =
        StructurizrKeywords.statementKeywords(enclosing.toList(), elementBody)

    @Test
    fun `the file level`() {
        assertEquals(StructurizrKeywords.CORE + StructurizrKeywords.DIRECTIVES, keys(null))
    }

    @Test
    fun `the model and its groups`() {
        val model = StructurizrKeywords.ELEMENT_TYPES + StructurizrKeywords.DEPLOYMENT +
            listOf("archetypes", "group", "enterprise") + StructurizrKeywords.ELEMENT_BODY + StructurizrKeywords.DIRECTIVES
        assertEquals(model, keys("model"))
        assertEquals(model, keys("group"))
        assertEquals(model, keys("enterprise"))
        assertEquals(model, keys("!element"))
    }

    @Test
    fun `element bodies`() {
        val body = StructurizrKeywords.ELEMENT_BODY + StructurizrKeywords.DEPLOYMENT + StructurizrKeywords.DIRECTIVES
        assertEquals(body, keys("softwareSystem", "model", elementBody = true))
        assertEquals(body, keys("Database", elementBody = true))
        assertTrue("container" in keys("group", "softwareSystem"))
    }

    @Test
    fun `a relationship body in the model and in styles`() {
        assertEquals(StructurizrKeywords.RELATIONSHIP_BODY, keys("relationship", "model"))
        assertEquals(StructurizrKeywords.STYLE_PROPERTIES, keys("relationship", "styles"))
        assertEquals(StructurizrKeywords.STYLE_PROPERTIES, keys("element", "light", "styles"))
        assertEquals(StructurizrKeywords.STYLE_TARGETS + StructurizrKeywords.STYLES_BLOCK, keys("dark", "styles"))
        assertEquals(StructurizrKeywords.ELEMENT_BODY + StructurizrKeywords.DEPLOYMENT + StructurizrKeywords.DIRECTIVES, keys("element", "model"))
    }

    @Test
    fun views() {
        val views = StructurizrKeywords.VIEWS + StructurizrKeywords.VIEW_CONTENT + StructurizrKeywords.VIEWS_BLOCK + StructurizrKeywords.DIRECTIVES
        assertEquals(views, keys("views"))
        assertEquals(StructurizrKeywords.VIEW_CONTENT, keys("dynamic"))
        assertEquals(StructurizrKeywords.VIEW_CONTENT, keys("systemcontext"))
        assertEquals(StructurizrKeywords.VIEW_CONTENT, keys("systemContext"))
        assertEquals(StructurizrKeywords.STYLE_TARGETS + StructurizrKeywords.STYLES_BLOCK, keys("styles"))
        assertEquals(StructurizrKeywords.CONFIGURATION, keys("configuration"))
        assertEquals(StructurizrKeywords.CORE + StructurizrKeywords.WORKSPACE_BODY + StructurizrKeywords.DIRECTIVES, keys("workspace"))
        assertEquals(StructurizrKeywords.DIRECTIVES, keys("perspectives"))
        assertEquals(setOf("properties", "perspectives", "documentation", "adrs", "decisions"), StructurizrKeywords.FREE_CONTENT)
    }

    @Test
    fun `relationships can start where the model is written`() {
        assertTrue(StructurizrKeywords.allowsRelationships(listOf("model"), elementBody = false))
        assertTrue(StructurizrKeywords.allowsRelationships(listOf("group"), elementBody = false))
        assertTrue(StructurizrKeywords.allowsRelationships(listOf("group", "softwareSystem"), elementBody = false))
        assertTrue(StructurizrKeywords.allowsRelationships(listOf("person"), elementBody = true))
        assertTrue(StructurizrKeywords.allowsRelationships(listOf("!element"), elementBody = false))
        assertTrue(StructurizrKeywords.allowsRelationships(listOf("dynamic", "views"), elementBody = false))
        assertTrue(StructurizrKeywords.allowsRelationships(listOf("animation", "dynamic"), elementBody = false))
        assertFalse(StructurizrKeywords.allowsRelationships(listOf("systemContext", "views"), elementBody = false))
        assertFalse(StructurizrKeywords.allowsRelationships(listOf("views"), elementBody = false))
        assertFalse(StructurizrKeywords.allowsRelationships(listOf("styles"), elementBody = false))
        assertFalse(StructurizrKeywords.allowsRelationships(listOf("perspectives", "person"), elementBody = false))
        assertFalse(StructurizrKeywords.allowsRelationships(emptyList(), elementBody = false))
    }

    @Test
    fun `a fragment continues the blocks it is included in`() {
        assertEquals(StructurizrKeywords.CORE + StructurizrKeywords.DIRECTIVES, StructurizrKeywords.fragmentKeywords(emptySet()))
        assertEquals(keys("model"), StructurizrKeywords.fragmentKeywords(setOf("model")))
        assertEquals(keys("model"), StructurizrKeywords.fragmentKeywords(setOf("model", "group")))
        assertEquals(keys("!element"), StructurizrKeywords.fragmentKeywords(setOf("!element")))
        assertEquals(keys("styles"), StructurizrKeywords.fragmentKeywords(setOf("styles")))
        assertEquals(keys("views"), StructurizrKeywords.fragmentKeywords(setOf("views")))
        assertEquals(keys("dynamic"), StructurizrKeywords.fragmentKeywords(setOf("dynamic")))
        assertEquals(keys("softwareSystem", elementBody = true), StructurizrKeywords.fragmentKeywords(setOf("softwaresystem")))
        assertEquals(keys("Database", elementBody = true), StructurizrKeywords.fragmentKeywords(setOf("database"), setOf("database")))
        assertEquals(StructurizrKeywords.DIRECTIVES, StructurizrKeywords.fragmentKeywords(setOf("database")))
        assertEquals(StructurizrKeywords.DIRECTIVES, StructurizrKeywords.fragmentKeywords(setOf("model", "styles")))
    }

    @Test
    fun `a fragment written as relationships`() {
        assertTrue(StructurizrKeywords.fragmentAllowsRelationships(setOf("model")))
        assertTrue(StructurizrKeywords.fragmentAllowsRelationships(setOf("model", "!element")))
        assertTrue(StructurizrKeywords.fragmentAllowsRelationships(setOf("softwaresystem")))
        assertTrue(StructurizrKeywords.fragmentAllowsRelationships(setOf("database"), setOf("database")))
        assertTrue(StructurizrKeywords.fragmentAllowsRelationships(setOf("dynamic")))
        assertFalse(StructurizrKeywords.fragmentAllowsRelationships(setOf("database")))
        assertFalse(StructurizrKeywords.fragmentAllowsRelationships(setOf("model", "views")))
        assertFalse(StructurizrKeywords.fragmentAllowsRelationships(setOf("views")))
        assertFalse(StructurizrKeywords.fragmentAllowsRelationships(emptySet()))
    }
}
