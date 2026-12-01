package org.itanton.structurizr.index

import org.itanton.structurizr.preview.dsl.DslWorkspaceParser
import org.itanton.structurizr.preview.dsl.ResolvedInclude
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HierarchicalIdentifiersTest {
    private val root = "workspace.dsl"

    @Test
    fun `editor and preview distinguish equal local names across includes and in relationships`() {
        val ordersFile = "orders-api.dsl"
        val billingFile = "billing-api.dsl"
        val files = mapOf(
            root to """
                workspace {
                    !include identifiers.dsl
                    model {
                        orders = softwareSystem "Orders" {
                            group "Backend" {
                                !include $ordersFile
                            }
                        }
                        billing = softwareSystem "Billing" {
                            !include $billingFile
                        }
                        orders.api -> billing.api
                    }
                }
            """.trimIndent(),
            "identifiers.dsl" to "!identifiers hierarchical",
            ordersFile to """
                api = container "Orders API" {
                    -> billing.api
                }
                worker = container "Orders worker"
                api -> worker
            """.trimIndent(),
            billingFile to "api = container \"Billing API\"",
        )
        val editor = editorFor(files)
        val preview = DslWorkspaceParser({ path -> files[path]?.let { ResolvedInclude(it) } }).parse(files.getValue(root))
        val localUse = files.getValue(ordersFile).lastIndexOf("api")

        for ((identifier, expected) in mapOf("ORDERS.API" to "Orders API", "billing.api" to "Billing API")) {
            assertEquals(expected, editor.definitionOf(identifier, root)?.description)
            assertEquals(expected, preview.resolve(identifier)?.name)
        }
        for (identifier in listOf("api", "missing.api", "orders.missing")) {
            assertNull(editor.definitionOf(identifier, root))
            assertNull(preview.resolve(identifier))
        }
        assertEquals(ordersFile, editor.definitionOf("api", ordersFile, localUse)?.location?.file)
        assertEquals("Billing", editor.definitionOfSegment("billing.api", "billing".length, root, 0)?.description)
        assertEquals("Billing API", editor.definitionOfSegment("billing.api", "billing.api".length, root, 0)?.description)
        assertTrue(editor.hasRelationship("orders.api", "billing.api", root))
        assertTrue(editor.hasRelationship("api", "worker", ordersFile, localUse))
        assertFalse(editor.hasRelationship("billing.api", "orders.worker", root))
        assertEquals(
            setOf("Orders API" to "Billing API", "Orders API" to "Orders worker"),
            preview.relationships.map { it.source.name to it.destination.name }.toSet(),
        )
        assertTrue(editor.completionElements(root, 0).map { it.name }.containsAll(listOf("orders.api", "billing.api")))
        assertFalse(editor.completionElements(root, 0).any { it.name == "api" })
        assertEquals("Orders API", editor.completionElements(ordersFile, localUse).single { it.name == "api" }.value.description)
    }

    @Test
    fun `a reused fragment resolves a short reference only if its target is unambiguous`() {
        val shared = "shared.dsl"
        val editor = editorFor(
            mapOf(
                root to """
                    workspace {
                        !identifiers hierarchical
                        model {
                            orders = softwareSystem "Orders" {
                                api = container "Orders API"
                                !include $shared
                            }
                            billing = softwareSystem "Billing" {
                                api = container "Billing API"
                                !include $shared
                            }
                        }
                    }
                """.trimIndent(),
                shared to "api -> orders",
            ),
        )

        assertTrue(editor.containsDefinition("api", shared, 0))
        assertNull(editor.definitionOf("api", shared))
        assertEquals("Billing API", editor.definitionOf("billing.api", shared)?.description)
        assertFalse(editor.completionElements(shared, 0).any { it.name == "api" })
    }

    @Test
    fun `switching back to flat keeps existing paths and registers new names globally`() {
        val text = """
            workspace {
                !identifiers hierarchical
                model {
                    orders = softwareSystem "Orders" {
                        api = container "Orders API"
                    }
                    !identifiers flat
                    billing = softwareSystem "Billing" {
                        api = container "Billing API"
                    }
                    orders.api -> api
                }
            }
        """.trimIndent()
        val editor = editorFor(mapOf(root to text))
        val preview = DslWorkspaceParser().parse(text)

        assertEquals("Orders API", editor.definitionOf("orders.api", root)?.description)
        assertEquals("Billing API", editor.definitionOf("api", root)?.description)
        assertNull(editor.definitionOf("billing.api", root))
        assertTrue(editor.hasRelationship("orders.api", "api", root))
        assertEquals("Orders API", preview.relationships.single().source.name)
        assertEquals("Billing API", preview.relationships.single().destination.name)
    }

    private fun editorFor(files: Map<String, String>): WorkspaceModel = WorkspaceModel.build(
        files.map { (path, text) -> DslTextParser.parse(path, text) },
    ) { _, target -> listOf(target).filter { it in files } }
}
