package org.itanton.structurizr.language

import org.junit.Assert.assertSame
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream

class StructurizrLanguageTest {
    @Test
    fun `deserialization preserves the registered language instance`() {
        val serialized = ByteArrayOutputStream()
        ObjectOutputStream(serialized).use { it.writeObject(StructurizrLanguage) }

        val deserialized = ObjectInputStream(ByteArrayInputStream(serialized.toByteArray())).use { it.readObject() }

        assertSame(StructurizrLanguage, deserialized)
    }
}
