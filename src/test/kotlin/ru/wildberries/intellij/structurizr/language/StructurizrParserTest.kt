package ru.wildberries.intellij.structurizr.language

import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.psi.PsiFileFactory
import com.intellij.testFramework.fixtures.BaseLightTestCase
import ru.wildberries.intellij.structurizr.dumpTree

class StructurizrParserTest : BaseLightTestCase() {
    private fun parse(text: String): StructurizrFile =
        PsiFileFactory.getInstance(project).createFileFromText("workspace.dsl", StructurizrLanguage, text) as StructurizrFile

    fun testDslExtensionBelongsToThePlugin() {
        val fileType = FileTypeManager.getInstance().getFileTypeByExtension("dsl")
        assertSame(StructurizrFileType.INSTANCE, fileType)
    }

    fun testWorkspaceWithElementsAndRelationship() {
        val file = parse(
            """
            workspace "Bank" {
                model {
                    client = person "Client"
                    sys = softwareSystem "System" "desc" {
                        api = container "API"
                    }
                    client -> api "uses"
                }
            }
            """.trimIndent(),
        )

        val workspace = file.statements().single() as StructurizrKeywordStatement
        assertEquals("workspace", workspace.keywordText)
        assertEquals(listOf("\"Bank\""), workspace.arguments.map { it.text })

        val model = workspace.block!!.statements.single() as StructurizrKeywordStatement
        val (client, sys, relationship) = model.block!!.statements
        assertEquals("client", (client as StructurizrIdentifierAssignment).identifier?.text)
        assertEquals("person", (client.value as StructurizrKeywordStatement).keywordText)
        assertEquals("sys", (sys as StructurizrIdentifierAssignment).identifier?.text)
        assertEquals("api", ((sys.value as StructurizrKeywordStatement).block!!.statements.single() as StructurizrIdentifierAssignment).identifier?.text)

        relationship as StructurizrRelationship
        assertEquals("client", relationship.source?.text)
        assertEquals("api", relationship.destination?.text)
        assertEquals(listOf("\"uses\""), relationship.description.map { it.text })
        assertEquals("model", relationship.enclosingBlockKeyword)
        assertTrue(relationship.insideBlock("model"))
    }

    fun testUnknownKeywordsStillProduceStatements() {
        val file = parse(
            """
            !include ../model/model.dsl
            !element sys {
                tags "NoDatabase" // trailing comment
                background #116823
            }
            !script groovy {
                def x = "{not a brace}"
            }
            """.trimIndent(),
        )

        val (include, element, script) = file.statements().map { it as StructurizrKeywordStatement }
        assertEquals("!include", include.keywordText)
        assertEquals("../model/model.dsl", include.arguments.single().text)

        assertEquals("!element", element.keywordText)
        assertEquals("sys", element.arguments.single().text)
        val tags = element.block!!.statements.first() as StructurizrKeywordStatement
        assertEquals("tags", tags.keywordText)
        assertEquals(listOf("\"NoDatabase\""), tags.arguments.map { it.text })
        val color = element.block!!.statements[1] as StructurizrKeywordStatement
        assertEquals("background", color.keywordText)
        assertEquals(StructurizrTokenTypes.COLOR, color.arguments.single().node.elementType)

        assertEquals("!script", script.keywordText)
        val body = (script.block as StructurizrScriptBlock).text?.text
        assertEquals("\n    def x = \"{not a brace}\"\n", body)
    }

    fun testRelationshipWithoutSourceInsideElement() {
        val file = parse(
            """
            sys = softwareSystem "System" {
                -> api
            }
            """.trimIndent(),
        )
        val system = file.statements().single() as StructurizrIdentifierAssignment
        val relationship = system.block!!.statements.single() as StructurizrRelationship
        assertNull(relationship.source)
        assertEquals("api", relationship.destination?.text)
    }

    fun testTreeDump() {
        val file = parse("a -> b \"uses\"")
        assertEquals(
            """
            FILE
              RELATIONSHIP_STATEMENT
                WORD "a"
                WHITE_SPACE " "
                ARROW "->"
                WHITE_SPACE " "
                WORD "b"
                WHITE_SPACE " "
                STRING ""uses""

            """.trimIndent(),
            file.dumpTree().replace("STRUCTURIZR_FILE", "FILE"),
        )
    }
}

/** Top-level statements of a file. */
fun StructurizrFile.statements(): List<PsiElement> = significantChildren().filter { it.firstChild != null }
