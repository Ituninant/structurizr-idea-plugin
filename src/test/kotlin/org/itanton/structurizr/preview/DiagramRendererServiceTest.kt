package org.itanton.structurizr.preview

import org.itanton.structurizr.preview.dsl.StructurizrPreviewEngine
import org.junit.Assert.assertEquals
import org.junit.Test

class DiagramRendererServiceTest {
    @Test
    fun `views that share a title are told apart by their keys`() {
        val workspace =
            StructurizrPreviewEngine.parse(
                """
                workspace {
                    model {
                        orders = softwareSystem "Orders"
                    }
                    views {
                        container orders Container-orders { title "Overview" }
                        container orders Container-detail { title "Overview" }
                    }
                }
                """.trimIndent(),
            )

        assertEquals(
            "Container-detail",
            DiagramRendererService.viewDefinedInFragment(
                """container orders Container-detail { title "Overview" }""",
                workspace,
            ),
        )
        assertEquals(
            "Container-orders",
            DiagramRendererService.viewDefinedInFragment(
                """container orders Container-orders { title "Overview" }""",
                workspace,
            ),
        )
    }

    @Test
    fun `a fragment view without an explicit key falls back to its name`() {
        val workspace =
            StructurizrPreviewEngine.parse(
                """
                workspace {
                    model {
                        orders = softwareSystem "Orders"
                    }
                    views {
                        container orders { title "Overview" }
                    }
                }
                """.trimIndent(),
            )

        assertEquals(
            "Container-001",
            DiagramRendererService.viewDefinedInFragment("""container orders { title "Overview" }""", workspace),
        )
    }
}
