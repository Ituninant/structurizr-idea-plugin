package ru.wildberries.intellij.structurizr.index

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DslTextParserTest {
    private fun parse(text: String) = DslTextParser.parse("ws.dsl", text)

    @Test
    fun `reads elements, their descriptions and the workspace`() {
        val text = """
            workspace "Bank" {
                model {
                    client = person "Client" "User"
                    sys = softwareSystem "System" {
                        api = container "API" "serves" "spring"
                    }
                }
            }
            """.trimIndent()
        val model = parse(text)

        assertTrue(model.isWorkspace)
        assertEquals(listOf("client", "sys", "api"), model.definitions.map { it.name })
        assertEquals(listOf("person", SOFTWARE_SYSTEM, "container"), model.definitions.map { it.kind })
        assertEquals("Client", model.definitions[0].description)
        assertEquals("API", model.definitions[2].description)
        assertEquals("Software System", model.definitions[1].typeLabel)

        val api = model.definitions[2]
        assertEquals(4, api.location.line)
        assertTrue(text.substring(api.location.offset).startsWith("api = container"))
    }

    @Test
    fun `offsets and lines point at the definition`() {
        val text = "workspace \"x\" {\r\n    model {\r\n        sys = softwareSystem \"S\"\r\n    }\r\n}\r\n"
        val definition = parse(text).definitions.single()
        assertEquals(2, definition.location.line)
        assertTrue(text.substring(definition.location.offset).startsWith("sys"))
    }

    @Test
    fun `ignores comments and keeps colours`() {
        val model = parse(
            """
            # hash comment: ghost = person "No"
            // slash comment: other = person "No"
            sys = softwareSystem "S" // trailing: hidden = person "No"
            ui = container "UI" {
                background #116823
            }
            /* block comment
               spans = person "No" */
            """.trimIndent(),
        )
        assertEquals(listOf("sys", "ui"), model.definitions.map { it.name })
    }

    @Test
    fun `strings do not affect the structure`() {
        val text = "doc = element \"see // not a comment\" \"brace } inside\" \"hash # not a comment\"\n" +
            "text = element \"\"\"\n    multi \"line\" { }\n    not = person \"No\"\n\"\"\"\n"
        assertEquals(listOf("doc", "text"), parse(text).definitions.map { it.name })
    }

    @Test
    fun `relationships and scripts do not define elements`() {
        val model = parse(
            """
            a = person "A"
            b = softwareSystem "B"
            rel = a -> b "uses"
            a -> b
            !const NAME = "x"
            !script groovy {
                def x = foo
                y = bar
            }
            c = component "C"
            """.trimIndent(),
        )
        assertEquals(listOf("a", "b", "c"), model.definitions.map { it.name })
    }

    @Test
    fun `reads include targets as written`() {
        val model = parse("!include ../model/common.dsl\n!include model\n!include \"quoted.dsl\"\n!INCLUDE https://example.com/a.dsl\n")
        assertEquals(listOf("../model/common.dsl", "model", "quoted.dsl", "https://example.com/a.dsl"), model.includes)
        assertFalse(model.isWorkspace)
    }

    @Test
    fun `recognises custom element types`() {
        val model = parse("db = Database \"Orders\"\ncache = redis_cache \"Cache\"\n")
        assertEquals(listOf("Database", "redis_cache"), model.definitions.map { it.typeLabel })
        assertEquals("Orders", model.definitions[0].description)
    }

    @Test
    fun `identifiers`() {
        assertTrue(DslTextParser.isIdentifier("app"))
        assertTrue(DslTextParser.isIdentifier("ss.api"))
        assertTrue(DslTextParser.isIdentifier("_private_1"))
        assertFalse(DslTextParser.isIdentifier("<<Tag>>"))
        assertFalse(DslTextParser.isIdentifier("element.tag!=Topic"))
        assertFalse(DslTextParser.isIdentifier("*.dsl"))
    }
}

class WorkspaceModelTest {
    private fun file(path: String, text: String) = DslTextParser.parse(path, text)

    /** Resolves targets relative to the including file, the way the IDE adapter does. */
    private fun resolve(models: List<DslFileModel>): (DslFileModel, String) -> List<String> = { model, target ->
        val parts = model.path.split('/').dropLast(1).toMutableList()
        target.split('/').forEach { part ->
            when (part) {
                "." -> Unit
                ".." -> parts.removeLast()
                else -> parts += part
            }
        }
        val path = parts.joinToString("/")
        models.map { it.path }.filter { it == path || it.startsWith("$path/") }
    }

    @Test
    fun `a file sees the elements of every workspace that includes it`() {
        val models = listOf(
            file("common.dsl", "sys = softwareSystem \"S\" {\n    api = container \"API\"\n}\n"),
            file("w1/workspace.dsl", "workspace \"W1\" {\n    model {\n        !include ../common.dsl\n        !include a.dsl\n    }\n}\n"),
            file("w1/a.dsl", "a = person \"A\"\n"),
            file("w2/workspace.dsl", "workspace \"W2\" {\n    model {\n        !include ../common.dsl\n        !include b.dsl\n    }\n}\n"),
            file("w2/b.dsl", "b = person \"B\"\n"),
        )
        val workspace = WorkspaceModel.build(models, resolve(models))

        assertEquals(setOf("w1/a.dsl", "w1/workspace.dsl", "common.dsl"), workspace.filesVisibleFrom("w1/a.dsl"))

        // The shared file is pulled into both workspaces, so it sees both of them, own elements first.
        assertEquals(listOf("sys", "api", "a", "b"), workspace.elementsVisibleFrom("common.dsl").map { it.name })
        assertEquals(listOf("a", "sys", "api"), workspace.elementsVisibleFrom("w1/a.dsl").map { it.name })
        assertEquals(setOf("w1/workspace.dsl", "w2/workspace.dsl"), workspace.workspacesOf("common.dsl"))
    }

    @Test
    fun `a file outside every workspace forms its own`() {
        val models = listOf(
            file("notes.dsl", "!include parts/tags.dsl\n"),
            file("parts/tags.dsl", "legacy = person \"Old\"\n"),
        )
        val workspace = WorkspaceModel.build(models, resolve(models))

        assertEquals(setOf("notes.dsl", "parts/tags.dsl"), workspace.filesVisibleFrom("notes.dsl"))
        assertEquals(listOf("legacy"), workspace.elementsVisibleFrom("notes.dsl").map { it.name })
    }

    @Test
    fun `resolves by identifier and by the last part of a dotted one`() {
        val models = listOf(
            file("w/workspace.dsl", "workspace {\n    model {\n        ss = softwareSystem \"S\" {\n            api = container \"API\"\n        }\n    }\n}\n"),
        )
        val workspace = WorkspaceModel.build(models, resolve(models))

        assertEquals("api", workspace.definitionOf("api", "w/workspace.dsl")?.name)
        assertEquals("api", workspace.definitionOf("ss.api", "w/workspace.dsl")?.name)
        assertNull(workspace.definitionOf("missing", "w/workspace.dsl"))
    }

    @Test
    fun `include cycles do not loop`() {
        val models = listOf(
            file("a.dsl", "!include b.dsl\nx = person \"X\"\n"),
            file("b.dsl", "!include a.dsl\n"),
        )
        val workspace = WorkspaceModel.build(models, resolve(models))

        assertEquals(setOf("a.dsl", "b.dsl"), workspace.filesVisibleFrom("a.dsl"))
        assertEquals(listOf("x"), workspace.elementsVisibleFrom("b.dsl").map { it.name })
    }

    @Test
    fun `missing and remote includes are skipped`() {
        val models = listOf(file("w.dsl", "workspace {\n    !include nowhere.dsl\n    !include https://example.com/x.dsl\n}\n"))
        val workspace = WorkspaceModel.build(models, resolve(models))
        assertEquals(setOf("w.dsl"), workspace.filesVisibleFrom("w.dsl"))
    }
}
