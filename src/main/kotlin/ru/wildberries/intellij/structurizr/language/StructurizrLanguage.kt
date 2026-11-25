package ru.wildberries.intellij.structurizr.language

import com.intellij.lang.Language

private const val LANGUAGE_ID = "StructurizrDsl"

/** The Structurizr DSL as the IDE sees it. */
object StructurizrLanguage : Language(LANGUAGE_ID) {
    const val ID = LANGUAGE_ID

    override fun getDisplayName(): String = "Structurizr DSL"
}
