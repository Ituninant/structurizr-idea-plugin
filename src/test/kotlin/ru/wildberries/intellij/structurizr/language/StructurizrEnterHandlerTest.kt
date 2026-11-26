package ru.wildberries.intellij.structurizr.language

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StructurizrEnterHandlerTest {
    @Test
    fun `a line that opens a block`() {
        assertTrue(opensBlock("    model {"))
        assertTrue(opensBlock("        dynamic api \"flow\" {"))
        // The line break belongs to the text of the line the editor hands over.
        assertTrue(opensBlock("        model {\n"))
    }

    @Test
    fun `a comment right of the brace`() {
        assertTrue(opensBlock("        dynamic api \"flow\" {                               //=> RELATIONSHIP_SOURCE keys=include"))
        assertTrue(opensBlock("    model { //"))
        // A brace that stands inside the comment does not count.
        assertFalse(opensBlock("    client -> api // not a block {"))
    }

    @Test
    fun `slashes inside a string are not a comment`() {
        assertTrue(opensBlock("    url \"https://example.com/model\" {"))
        assertFalse(opensBlock("    url \"https://example.com/model\""))
    }

    @Test
    fun `a brace inside a string does not open a block`() {
        assertFalse(opensBlock("    title \"{\""))
        // A quote that is escaped opens nothing.
        assertTrue(opensBlock("    title \"\\\"{\" {"))
    }

    @Test
    fun `anything else at the end of the line`() {
        assertFalse(opensBlock("    }"))
        assertFalse(opensBlock("    client -> api"))
        assertFalse(opensBlock(""))
    }
}
