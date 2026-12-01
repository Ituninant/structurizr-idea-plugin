package org.itanton.structurizr.model

internal enum class IdentifierMode {
    FLAT, HIERARCHICAL;

    companion object {
        fun from(text: String?): IdentifierMode? = entries.firstOrNull { it.name.equals(text, ignoreCase = true) }
    }
}

internal data class IdentifierContext(
    val mode: IdentifierMode = IdentifierMode.FLAT,
    val enclosing: List<String> = emptyList(),
) {
    fun qualify(name: String): String = if (mode == IdentifierMode.HIERARCHICAL && enclosing.isNotEmpty()) {
        "${enclosing.first()}.$name"
    } else {
        name
    }
}

internal class ElementIdentifiers<T : Any> {
    private val entriesByName = linkedMapOf<String, Entry<T>>()

    val entries: Collection<Entry<T>> get() = entriesByName.values

    fun register(name: String, value: T) {
        entriesByName.putIfAbsent(name.lowercase(), Entry(name, value))
    }

    fun resolve(name: String?, context: IdentifierContext = IdentifierContext()): Entry<T>? {
        if (name.isNullOrEmpty()) return null
        val normalizedName = name.lowercase()
        val scopedEntry = if (context.mode == IdentifierMode.HIERARCHICAL) {
            context.enclosing.firstNotNullOfOrNull { entriesByName["${it.lowercase()}.$normalizedName"] }
        } else {
            null
        }
        return scopedEntry ?: entriesByName[normalizedName]
    }

    data class Entry<T>(val name: String, val value: T)
}
