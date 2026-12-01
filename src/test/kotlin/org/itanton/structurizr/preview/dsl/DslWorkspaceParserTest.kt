package org.itanton.structurizr.preview.dsl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CancellationException

class DslWorkspaceParserTest {
    @Test
    fun `resolves this and forward references at either end of a relationship`() {
        val workspace =
            DslWorkspaceParser().parse(
                """
                workspace {
                    model {
                        api = softwareSystem "API" {
                            -> client "calls"
                            client -> this "uses"
                        }
                        client = person "Client"
                    }
                }
                """.trimIndent(),
            )

        assertEquals(
            listOf(Triple("api", "client", "calls"), Triple("client", "api", "uses")),
            workspace.relationships.map { Triple(it.source.identifier, it.destination.identifier, it.description) },
        )
    }

    @Test
    fun `an unreadable include does not hide the rest of the workspace`() {
        val parser = DslWorkspaceParser { throw IOException("File disappeared") }

        val workspace = parser.parse("model {\n    !include missing.dsl\n    api = softwareSystem \"API\"\n}")

        assertEquals("API", workspace.resolve("api")?.name)
    }

    @Test
    fun `cancellation from an include reaches the caller`() {
        val cancellation = CancellationException()
        val parser = DslWorkspaceParser { throw cancellation }

        val thrown = assertThrows(CancellationException::class.java) { parser.parse("!include parts.dsl") }

        assertSame(cancellation, thrown)
    }

    @Test
    fun `an include cycle cuts only the active branch`() {
        val files =
            mapOf(
                "parts/a.dsl" to
                    """
                    !include ./b.dsl
                    a = person "A"
                    """.trimIndent(),
                "parts/b.dsl" to
                    """
                    !include ../parts/a.dsl
                    b = person "B"
                    """.trimIndent(),
            )
        val requests = mutableListOf<String>()
        val parser =
            DslWorkspaceParser { path ->
                requests += path
                files[path]?.let { ResolvedInclude(it) }
            }

        val workspace =
            parser.parse(
                """
                model {
                    !include parts/a.dsl
                    !include parts/a.dsl
                }
                """.trimIndent(),
            )

        assertEquals(listOf("parts/a.dsl", "parts/b.dsl", "parts/a.dsl", "parts/b.dsl"), requests)
        assertEquals(listOf("B", "A", "B", "A"), workspace.elements.map { it.name })
    }

    @Test
    fun `a nested include inside a file without the dsl extension resolves relative to its directory`() {
        val files =
            mapOf(
                "parts/main.dsl" to "!include frag.txt",
                "parts/frag.txt" to
                    """
                    model {
                        !include deep/leaf.dsl
                        x = person "X"
                    }
                    """.trimIndent(),
                "parts/deep/leaf.dsl" to "y = person \"Y\"",
            )
        val requests = mutableListOf<String>()
        val parser = DslWorkspaceParser { path ->
            requests += path
            files[path]?.let { ResolvedInclude(it) }
        }

        val workspace = parser.parse("!include parts/main.dsl")

        assertEquals(listOf("Y", "X"), workspace.elements.map { it.name })
    }

    @Test
    fun `generated component views use their containers' qualified identifiers`() {
        val workspace =
            DslWorkspaceParser().parse(
                """
                workspace {
                    !identifiers hierarchical
                    model {
                        orders = softwareSystem "Orders" {
                            api = container "Orders API" {
                                handler = component "Orders handler"
                            }
                        }
                        billing = softwareSystem "Billing" {
                            api = container "Billing API" {
                                handler = component "Billing handler"
                            }
                        }
                    }
                }
                """.trimIndent(),
            )

        val componentViews = workspace.views.filter { it.type == DslViewType.COMPONENT }
        assertEquals(listOf("Component-orders.api", "Component-billing.api"), componentViews.map { it.key })
        assertEquals(listOf("Orders API", "Billing API"), componentViews.map { workspace.resolve(it.scope)?.name })
    }
}
