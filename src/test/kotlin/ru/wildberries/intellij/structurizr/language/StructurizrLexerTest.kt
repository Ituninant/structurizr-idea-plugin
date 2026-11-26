package ru.wildberries.intellij.structurizr.language

import com.intellij.lexer.LexerPosition
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes.LBRACE
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes.RBRACE
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes.SCRIPT_TEXT
import ru.wildberries.intellij.structurizr.language.StructurizrTokenTypes.WORD

private fun short(type: IElementType?): String = when (type) {
    TokenType.WHITE_SPACE -> "WS"
    else -> type.toString().removePrefix("STRUCTURIZR_")
}

/** Token types of the whole [text]. */
private fun types(text: String): List<String> {
    val lexer = StructurizrLexer()
    lexer.start(text, 0, text.length, 0)
    val result = ArrayList<String>()
    while (lexer.tokenType != null) {
        result += short(lexer.tokenType)
        lexer.advance()
    }
    return result
}

/** Tokens of the whole [text] as `TYPE text`; whitespace and comments by type only. */
private fun tokens(text: String): List<String> {
    val lexer = StructurizrLexer()
    lexer.start(text, 0, text.length, 0)
    val result = ArrayList<String>()
    while (lexer.tokenType != null) {
        val type = lexer.tokenType
        val plain = type == TokenType.WHITE_SPACE || type in StructurizrTokenTypes.COMMENTS
        result += if (plain) short(type) else "${short(type)} ${lexer.tokenText}"
        lexer.advance()
    }
    return result
}

/** The state the lexer needs to start at [offset], just past an opening brace that begins a script body. */
private fun stateAfterBrace(text: String, offset: Int): Int {
    val lexer = StructurizrLexer()
    lexer.start(text, 0, text.length, 0)
    while (lexer.tokenEnd != offset || lexer.tokenType != LBRACE) {
        if (lexer.tokenType == null) fail("no opening brace ends at $offset in \"$text\"")
        lexer.advance()
    }
    lexer.advance()
    return lexer.currentPosition.state
}

class StructurizrLexerTest {
    @Test
    fun `words, strings, colours and comments`() {
        assertEquals(
            listOf(
                "WORD sys", "WS", "EQUALS =", "WS", "WORD softwareSystem", "WS", "STRING \"Name\"", "WS",
                "STRING \"see // and # and { inside\"", "WS", "COLOR #116823", "WS", "LINE_COMMENT",
            ),
            tokens("sys = softwareSystem \"Name\" \"see // and # and { inside\" #116823 // trailing"),
        )
        assertEquals(listOf("WORD a", "WS", "ARROW ->", "WS", "WORD b"), tokens("a -> b"))
        assertEquals(listOf("WORD a-b", "WS", "ARROW ->", "WS", "WORD c"), tokens("a-b -> c"))
        assertEquals(listOf("LINE_COMMENT"), tokens("# hash comment"))
        assertEquals(listOf("BLOCK_COMMENT", "WS"), tokens("/* multi\nline */\n"))
        assertEquals(listOf("WORD https://a.b/c"), tokens("https://a.b/c"))
    }

    @Test
    fun `a script body is one token, with or without a language`() {
        val body = " {\n    def x = [a: 1]\n    if (x) { y = 2 }\n}\n"
        for (language in listOf("", " groovy", " Kotlin")) {
            val text = "!script$language" + body + "sys = softwareSystem \"S\"\n"
            val expected = if (language.isEmpty()) listOf("WORD", "WS") else listOf("WORD", "WS", "WORD", "WS")
            assertEquals(language, expected + listOf("LBRACE", "SCRIPT_TEXT", "RBRACE", "WS"), types(text).take(expected.size + 4))
            assertEquals(language, body.removePrefix(" {").removeSuffix("}\n"), tokens(text)[expected.size + 1].removePrefix("SCRIPT_TEXT "))
        }
        assertEquals(
            listOf("WORD !script", "WS", "WORD groovy", "WS", "LBRACE {", "SCRIPT_TEXT \n    x\n", "RBRACE }"),
            tokens("!script groovy {\n    x\n}"),
        )
        assertEquals(listOf("WORD", "LBRACE", "SCRIPT_TEXT", "RBRACE"), types("!script{a { b }}"))
        assertEquals(listOf("WORD !SCRIPT", "WS", "WORD Groovy", "WS", "LBRACE {", "SCRIPT_TEXT x", "RBRACE }"), tokens("!SCRIPT Groovy {x}"))
        // Nested braces stay inside the body.
        assertEquals(listOf("WORD", "WS", "LBRACE", "SCRIPT_TEXT", "RBRACE", "WS", "WORD"), types("!script { { } }\nx"))
        assertEquals("SCRIPT_TEXT  { } ", tokens("!script { { } }")[3])
    }

    @Test
    fun `braces in comments and strings of a script do not count`() {
        val script = " {\n    // }\n    /* { } */ def m = [\"}\": '{'] \n    s = \"\"\"\n    }\n    \"\"\"\n    re = '\\'' // '\n}\n"
        for (language in listOf("", " groovy")) {
            val text = "!script$language" + script + "after = person \"A\"\n"
            val all = tokens(text)
            assertEquals(language, script.removePrefix(" {").removeSuffix("}\n"), all.single { it.startsWith("SCRIPT_TEXT") }.removePrefix("SCRIPT_TEXT "))
            // The DSL after the script is lexed as DSL again.
            assertEquals(language, listOf("WS", "WORD", "WS", "EQUALS", "WS", "WORD", "WS", "STRING", "WS"), types(text).takeLast(9))
        }
        // An unterminated string ends with its line, so the brace on the next line closes the body.
        assertEquals(listOf("WORD", "WS", "LBRACE", "SCRIPT_TEXT", "RBRACE", "WS", "WORD"), types("!script { s = \"\nx\n}\nafter"))
        // A quoted brace inside the body does not close it.
        assertEquals(listOf("WORD !script", "WS", "LBRACE {", "SCRIPT_TEXT  \"}\" ", "RBRACE }"), tokens("!script { \"}\" }"))
    }

    @Test
    fun `a script without a body does not swallow the next line`() {
        assertEquals(
            listOf("WORD !script", "WS", "WORD scripts/init.groovy", "WS", "WORD sys", "WS", "EQUALS =", "WS", "WORD person"),
            tokens("!script scripts/init.groovy\nsys = person \"S\"").take(9),
        )
        // A brace on a later line is not the script body.
        assertEquals(listOf("WORD", "WS", "WORD", "WS", "LBRACE", "WS", "WORD", "WS", "RBRACE"), types("!script groovy\n{\nsys\n}"))
        assertEquals(listOf("WORD", "WS", "LBRACE", "WS", "WORD", "WS", "RBRACE"), types("!script\n{\nsys\n}"))
    }

    @Test
    fun `empty and unclosed scripts`() {
        assertEquals(listOf("WORD", "WS", "LBRACE", "RBRACE"), types("!script {}"))
        assertEquals(listOf("WORD", "WS", "LBRACE", "SCRIPT_TEXT", "RBRACE"), types("!script { }"))
        assertEquals(listOf("WORD", "WS", "LBRACE", "SCRIPT_TEXT"), types("!script {\n    def x = 1"))
        assertEquals(listOf("WORD", "WS", "WORD", "WS", "LBRACE", "SCRIPT_TEXT"), types("!script groovy { x"))
    }

    @Test
    fun `an include target ends before a trailing comment`() {
        assertEquals(
            listOf("WORD !include", "WS", "WORD ../model/common.dsl", "WS", "LINE_COMMENT"),
            tokens("!include ../model/common.dsl // shared"),
        )
    }

    @Test
    fun `lexing can restart inside a script with the reported state`() {
        val text = "model {\n    !script groovy {\n        a { b }\n    }\n    x = person \"X\"\n}\n"
        val braceEnd = text.indexOf("groovy {") + "groovy {".length
        val state = stateAfterBrace(text, braceEnd)

        val resumed = StructurizrLexer()
        resumed.start(text, braceEnd, text.length, state)
        assertEquals(SCRIPT_TEXT, resumed.tokenType)
        assertEquals("\n        a { b }\n    ", resumed.tokenText)
        resumed.advance()
        assertEquals(RBRACE, resumed.tokenType)
        resumed.advance()
        assertEquals(TokenType.WHITE_SPACE, resumed.tokenType)
        resumed.advance()
        assertEquals(WORD, resumed.tokenType)
        assertEquals("x", resumed.tokenText)
    }

    @Test
    fun `positions restore to the same token`() {
        val text = "!script groovy {\n    a\n}\nx = 1\n\"s\" #aabbcc\n"
        val lexer = StructurizrLexer()
        lexer.start(text, 0, text.length, 0)
        val positions = ArrayList<Pair<LexerPosition, IElementType?>>()
        while (lexer.tokenType != null) {
            positions += lexer.currentPosition to lexer.tokenType
            lexer.advance()
        }
        for ((position, type) in positions) {
            lexer.restore(position)
            assertEquals(type, lexer.tokenType)
        }
    }
}
