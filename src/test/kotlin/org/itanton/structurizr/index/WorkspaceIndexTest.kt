package org.itanton.structurizr.index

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
        assertEquals(listOf("../model/common.dsl", "model", "quoted.dsl", "https://example.com/a.dsl"), model.includes.map { it.target })
        assertFalse(model.isWorkspace)
    }

    @Test
    fun `a comment at the end of an include line is not part of the target`() {
        val model = parse("!include model/common.dsl // shared model\n!include ../tags # tags\n!include https://example.com/a.dsl\n")
        assertEquals(listOf("model/common.dsl", "../tags", "https://example.com/a.dsl"), model.includes.map { it.target })
    }

    @Test
    fun `a comment marker inside a quoted include path is part of the path`() {
        val model = parse("!include \"model # docs/common.dsl\" // shared model\n")

        assertEquals("model # docs/common.dsl", model.includes.single().target)
    }

    @Test
    fun `a script file does not hide the line after it`() {
        val model = parse("!script init.groovy\nsys = softwareSystem \"S\"\n!script groovy\napi = container \"API\"\n")
        assertEquals(listOf("sys", "api"), model.definitions.map { it.name })
    }

    @Test
    fun `a script block is skipped, with or without a language and a space`() {
        val model = parse(
            """
            !script {
                x = y
            }
            !script groovy {
                a { b }
                def x = foo
            }
            !SCRIPT Kotlin{ c = d }
            e = element "E"
            """.trimIndent(),
        )
        assertEquals(listOf("e"), model.definitions.map { it.name })
    }

    @Test
    fun `an include knows the block it is in, an element body by its type`() {
        val model = parse(
            """
            model {
                !include a.dsl
                sys = softwareSystem "S" {
                    !include b.dsl
                }
                group "G" {
                    !include c.dsl
                }
                !element sys {
                    !include d.dsl
                }
            }
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                IncludeDirective("a.dsl", "model"),
                IncludeDirective("b.dsl", "softwaresystem"),
                IncludeDirective("c.dsl", "group"),
                IncludeDirective("d.dsl", "!element"),
            ),
            model.includes,
        )
    }

    @Test
    fun `recognises custom element types`() {
        val model = parse("db = Database \"Orders\"\ncache = redis_cache \"Cache\"\n")
        assertEquals(listOf("Database", "redis_cache"), model.definitions.map { it.typeLabel })
        assertEquals("Orders", model.definitions[0].description)
    }

    @Test
    fun identifiers() {
        assertTrue(DslTextParser.isIdentifier("app"))
        assertTrue(DslTextParser.isIdentifier("ss.api"))
        assertTrue(DslTextParser.isIdentifier("_private_1"))
        assertFalse(DslTextParser.isIdentifier("<<Tag>>"))
        assertFalse(DslTextParser.isIdentifier("element.tag!=Topic"))
        assertFalse(DslTextParser.isIdentifier("*.dsl"))
    }

    @Test
    fun `reads the relationships the model declares`() {
        val text = """
            client = person "C"
            sys = softwareSystem "S" {
                api = container "API"
                -> client "uses"
            }
            !element api {
                -> client
            }
            rel = client -> sys "asks"
            client -> sys
            sys -> api "title with -> arrow"
            views {
                dynamic sys "flow" {
                    client -> sys "asks"
                }
                include client -> sys
                exclude sys -> api
            }
            styles {
                relationship client -> sys {
                    thickness 3
                }
            }
            """.trimIndent()
        val model = parse(text)
        val relationships = model.relationships.map { "${it.source}->${it.destination}" }
        assertEquals(listOf("sys->client", "api->client", "client->sys", "client->sys", "sys->api"), relationships)
        assertTrue(text.substring(model.relationships[0].location.offset).startsWith("->"))
        assertTrue(text.substring(model.relationships[2].location.offset).startsWith("client"))
        assertEquals(8, model.relationships[2].location.line)
    }

    @Test
    fun `the body of a container is the model, a container view is not`() {
        val model = parse(
            """
            api = container "API" {
                component = Component "C" {
                    -> api
                }
                -> sys "calls"
            }
            views {
                container api "c" {
                    include component -> api
                }
                api -> component
            }
            """.trimIndent(),
        )
        assertEquals(listOf("component->api", "api->sys"), model.relationships.map { "${it.source}->${it.destination}" })
    }

    @Test
    fun `a script body declares no relationship`() {
        val model = parse("a = person \"A\"\n!script groovy {\n  a -> b\n}\n")
        assertTrue(model.relationships.isEmpty())
    }
}

class WorkspaceModelTest {
    private fun file(path: String, text: String) = DslTextParser.parse(path, text)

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
    fun `flat identifiers can be referenced from the whole workspace without a prefix`() {
        val models = listOf(
            file("w/workspace.dsl", "workspace {\n    model {\n        ss = softwareSystem \"S\" {\n            api = container \"API\"\n        }\n    }\n}\n"),
        )
        val workspace = WorkspaceModel.build(models, resolve(models))

        assertEquals("api", workspace.definitionOf("api", "w/workspace.dsl")?.name)
        assertNull(workspace.definitionOf("ss.api", "w/workspace.dsl"))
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

    @Test
    fun `missing include does not shift the enclosing block of the next include`() {
        val models = listOf(
            file("workspace.dsl", "workspace {\n    model {\n        !include missing.dsl\n    }\n    views {\n        !include steps.dsl\n    }\n}\n"),
            file("steps.dsl", "a -> b\n"),
        )
        val workspace = WorkspaceModel.build(models, resolve(models))

        assertEquals(setOf("views"), workspace.includeContextsOf("steps.dsl"))
        assertFalse(workspace.hasRelationship("a", "b", "workspace.dsl"))
    }

    @Test
    fun `all directory members and subsequent includes keep their own context`() {
        val models = listOf(
            file("workspace.dsl", "workspace {\n    model {\n        !include parts\n    }\n    views {\n        !include views.dsl\n    }\n}\n"),
            file("parts/one.dsl", ""),
            file("parts/two.dsl", ""),
            file("views.dsl", ""),
        )
        val workspace = WorkspaceModel.build(models, resolve(models))

        assertEquals(setOf("model"), workspace.includeContextsOf("parts/one.dsl"))
        assertEquals(setOf("model"), workspace.includeContextsOf("parts/two.dsl"))
        assertEquals(setOf("views"), workspace.includeContextsOf("views.dsl"))
    }

    @Test
    fun `each use of the same include target contributes its enclosing block`() {
        val models = listOf(
            file("workspace.dsl", "workspace {\n    model {\n        !include part.dsl\n    }\n    styles {\n        !include part.dsl\n    }\n}\n"),
            file("part.dsl", ""),
        )
        val workspace = WorkspaceModel.build(models, resolve(models))

        assertEquals(setOf("model", "styles"), workspace.includeContextsOf("part.dsl"))
    }

    @Test
    fun `a fragment gives its own contexts to the fragments it includes`() {
        val models = listOf(
            file("w1/workspace.dsl", "workspace \"W1\" {\n    model {\n        !include ../common.dsl\n    }\n    views {\n        styles {\n            !include ../styles/s.dsl\n        }\n    }\n}\n"),
            file("common.dsl", "!include model.dsl\n"),
            file("model.dsl", "!include rel.dsl\nx = person \"X\"\n"),
            file("rel.dsl", "y = person \"Y\"\n"),
            file("styles/s.dsl", "element \"Tag\" {\n}\n"),
            file("alone.dsl", "!include nowhere.dsl\n"),
        )
        val workspace = WorkspaceModel.build(models, resolve(models))

        assertEquals(setOf("model"), workspace.includeContextsOf("common.dsl"))
        assertEquals(setOf("model"), workspace.includeContextsOf("model.dsl"))
        assertEquals(setOf("model"), workspace.includeContextsOf("rel.dsl"))
        assertEquals(setOf("styles"), workspace.includeContextsOf("styles/s.dsl"))
        assertEquals(emptySet<String>(), workspace.includeContextsOf("w1/workspace.dsl"))
        assertEquals(emptySet<String>(), workspace.includeContextsOf("alone.dsl"))
    }

    @Test
    fun `a fragment included into different kinds of blocks gets all of their contexts`() {
        val models = listOf(
            file("w1/workspace.dsl", "workspace \"W1\" {\n    model {\n        !include ../common.dsl\n    }\n}\n"),
            file("w2/workspace.dsl", "workspace \"W2\" {\n    views {\n        !include ../common.dsl\n    }\n}\n"),
            file("common.dsl", "!include part.dsl\n"),
            file("part.dsl", "p = person \"P\"\n"),
            file("w3/workspace.dsl", "workspace \"W3\" {\n    model {\n        !include ../common.dsl\n    }\n}\n!include part.dsl\n"),
        )
        val workspace = WorkspaceModel.build(models, resolve(models))

        assertEquals(setOf("model", "views"), workspace.includeContextsOf("common.dsl"))
        assertEquals(setOf("model", "views"), workspace.includeContextsOf("part.dsl"))
    }

    @Test
    fun `a file included at the top level of a workspace does not become a workspace`() {
        val models = listOf(
            file("w/workspace.dsl", "workspace \"W\" {\n    model {\n        !include ../m.dsl\n    }\n}\n!include top.dsl\n"),
            file("m.dsl", "m = person \"M\"\n"),
            file("top.dsl", "!include deep.dsl\n"),
            file("deep.dsl", "d = person \"D\"\n"),
        )
        val workspace = WorkspaceModel.build(models, resolve(models))

        assertEquals(emptySet<String>(), workspace.includeContextsOf("top.dsl"))
        assertEquals(emptySet<String>(), workspace.includeContextsOf("deep.dsl"))
    }

    @Test
    fun `include cycles in the contexts do not loop`() {
        val models = listOf(
            file("a.dsl", "!include b.dsl\nx = person \"X\"\n"),
            file("b.dsl", "!include a.dsl\n"),
            file("w/workspace.dsl", "workspace {\n    model {\n        !include ../a.dsl\n    }\n}\n"),
        )
        val workspace = WorkspaceModel.build(models, resolve(models))

        assertEquals(setOf("model"), workspace.includeContextsOf("a.dsl"))
        assertEquals(setOf("model"), workspace.includeContextsOf("b.dsl"))
    }
    @Test
    fun `a file sees the relationships of its workspace, and a view uses them without declaring any`() {
        val models = listOf(
            file("common.dsl", "sys = softwareSystem \"S\" {\n    api = container \"API\" {\n        -> sys \"calls\"\n    }\n}\nclient = person \"Client\"\nclient -> sys\n"),
            file("w/workspace.dsl", "workspace \"W\" {\n    model {\n        !include ../common.dsl\n    }\n    views {\n        !include v/flow.dsl\n    }\n}\n"),
            file("w/v/flow.dsl", "dynamic sys \"flow\" {\n    sys -> client \"asks\"\n}\n"),
        )
        val workspace = WorkspaceModel.build(models, resolve(models))
        assertEquals(setOf("client" to "sys", "api" to "sys"), workspace.relationshipsVisibleFrom("w/v/flow.dsl"))
        assertTrue(workspace.hasRelationship("api", "sys", "w/v/flow.dsl"))
        assertFalse(workspace.hasRelationship("sys", "client", "w/v/flow.dsl"))
    }

    @Test
    fun `rename conflicts only with a sibling in the same identifier scope`() {
        val path = "workspace.dsl"
        val model = file(path, """
            workspace {
                !identifiers hierarchical
                model {
                    orders = softwareSystem "Orders" {
                        api = container "Orders API"
                        worker = container "Orders worker"
                    }
                    billing = softwareSystem "Billing" {
                        api = container "Billing API"
                    }
                }
            }
        """.trimIndent())
        val workspace = WorkspaceModel.build(listOf(model), resolve(listOf(model)))
        val ordersApi = workspace.definitionOf("orders.api", path)!!.location
        val billingApi = workspace.definitionOf("billing.api", path)!!.location

        assertEquals("Orders worker", workspace.conflictingDefinition(path, ordersApi.offset, "WORKER")?.description)
        assertNull(workspace.conflictingDefinition(path, billingApi.offset, "worker"))
    }
}
