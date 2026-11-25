package ru.wildberries.intellij.structurizr.language

import com.intellij.lexer.Lexer
import com.intellij.lexer.LexerPosition
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType

/**
 * A hand-written lexer without a keyword table: any unquoted run of characters is a [StructurizrTokenTypes.WORD].
 *
 * Recognised separately: whitespace, `//` and `#` line comments, `/* */` block comments, `#rrggbb` colours,
 * `"…"` and `"""…"""` strings, braces, `=`, `->`, and the body of a `!script { … }` block.
 */
class StructurizrLexer : Lexer() {
    private var buffer: CharSequence = ""
    private var bufferStart = 0
    private var bufferEnd = 0
    private var tokenStart = 0
    private var tokenEnd = 0
    private var tokenType: IElementType? = null
    private var state = STATE_NORMAL

    override fun start(buffer: CharSequence, startOffset: Int, endOffset: Int, initialState: Int) {
        this.buffer = buffer
        bufferStart = startOffset
        bufferEnd = endOffset
        tokenStart = startOffset
        tokenEnd = startOffset
        tokenType = null
        state = initialState
        locateToken()
    }

    override fun getState(): Int = state

    override fun getTokenType(): IElementType? = tokenType

    override fun getTokenStart(): Int = tokenStart

    override fun getTokenEnd(): Int = tokenEnd

    override fun advance() {
        tokenStart = tokenEnd
        locateToken()
    }

    override fun getBufferSequence(): CharSequence = buffer

    override fun getBufferEnd(): Int = bufferEnd

    override fun getCurrentPosition(): LexerPosition = Position(tokenStart, state)

    override fun restore(position: LexerPosition) {
        state = position.state
        tokenStart = position.offset
        tokenEnd = tokenStart
        locateToken()
    }

    private class Position(private val offset: Int, private val stateValue: Int) : LexerPosition {
        override fun getOffset(): Int = offset

        override fun getState(): Int = stateValue
    }

    private fun locateToken() {
        tokenEnd = tokenStart
        if (tokenStart >= bufferEnd) {
            tokenType = null
            return
        }
        if (state == STATE_SCRIPT_END) {
            // The brace that closes the script body.
            tokenEnd = tokenStart + 1
            tokenType = StructurizrTokenTypes.RBRACE
            state = STATE_NORMAL
            return
        }
        if (state >= STATE_SCRIPT_BODY) {
            lexScriptBody()
            return
        }
        if (state == STATE_AFTER_INCLUDE_KEYWORD && !buffer[tokenStart].isWhitespace()) {
            // The include target runs to the end of the line as written: it may contain `//`, as in a URL.
            state = STATE_NORMAL
            tokenType = if (buffer[tokenStart] == '"') lexString() else {
                tokenEnd = endOfLine(tokenStart + 1)
                StructurizrTokenTypes.WORD
            }
            return
        }
        if (state == STATE_AFTER_SCRIPT_KEYWORD && buffer[tokenStart] == '{') {
            tokenEnd = tokenStart + 1
            tokenType = StructurizrTokenTypes.LBRACE
            state = STATE_SCRIPT_BODY + 1
            return
        }
        state = STATE_NORMAL
        val type = lexNormal()
        tokenType = type
        if (type == StructurizrTokenTypes.WORD) {
            if (regionIs(tokenStart, tokenEnd, SCRIPT_KEYWORD)) state = STATE_AFTER_SCRIPT_KEYWORD
            if (regionIs(tokenStart, tokenEnd, INCLUDE_KEYWORD)) state = STATE_AFTER_INCLUDE_KEYWORD
        }
    }

    /** The text between the braces of a `!script` block; nested braces are part of the script. */
    private fun lexScriptBody() {
        var depth = state - STATE_SCRIPT_BODY
        var i = tokenStart
        while (i < bufferEnd) {
            when (buffer[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) break
                }
            }
            i++
        }
        if (i == tokenStart && i < bufferEnd) {
            // An empty body: go straight to the closing brace.
            state = STATE_SCRIPT_END
            locateToken()
            return
        }
        tokenEnd = i
        tokenType = StructurizrTokenTypes.SCRIPT_TEXT
        state = if (i < bufferEnd) STATE_SCRIPT_END else STATE_NORMAL
    }

    private fun lexNormal(): IElementType {
        val first = buffer[tokenStart]
        return when {
            first.isWhitespace() -> {
                var i = tokenStart + 1
                while (i < bufferEnd && buffer[i].isWhitespace()) i++
                tokenEnd = i
                TokenType.WHITE_SPACE
            }
            first == '/' && charAt(tokenStart + 1) == '/' || first == '#' && !isColor(tokenStart) -> {
                tokenEnd = endOfLine(tokenStart + 1)
                StructurizrTokenTypes.LINE_COMMENT
            }
            first == '/' && charAt(tokenStart + 1) == '*' -> {
                var i = tokenStart + 2
                while (i < bufferEnd && !(buffer[i] == '*' && charAt(i + 1) == '/')) i++
                tokenEnd = if (i < bufferEnd) i + 2 else bufferEnd
                StructurizrTokenTypes.BLOCK_COMMENT
            }
            first == '#' -> {
                tokenEnd = tokenStart + 7
                StructurizrTokenTypes.COLOR
            }
            first == '"' -> lexString()
            first == '{' -> one(StructurizrTokenTypes.LBRACE)
            first == '}' -> one(StructurizrTokenTypes.RBRACE)
            first == '=' -> one(StructurizrTokenTypes.EQUALS)
            first == '-' && charAt(tokenStart + 1) == '>' -> {
                tokenEnd = tokenStart + 2
                StructurizrTokenTypes.ARROW
            }
            else -> {
                var i = tokenStart + 1
                while (i < bufferEnd) {
                    val c = buffer[i]
                    if (c.isWhitespace() || c == '"' || c == '{' || c == '}' || c == '=' || c == '-' && charAt(i + 1) == '>') break
                    i++
                }
                tokenEnd = i
                StructurizrTokenTypes.WORD
            }
        }
    }

    private fun lexString(): IElementType {
        if (regionIs(tokenStart, tokenStart + 3, TEXT_BLOCK_QUOTE)) {
            var i = tokenStart + 3
            while (i < bufferEnd && !regionIs(i, i + 3, TEXT_BLOCK_QUOTE)) i++
            tokenEnd = if (i < bufferEnd) i + 3 else bufferEnd
            return StructurizrTokenTypes.STRING
        }
        var i = tokenStart + 1
        while (i < bufferEnd) {
            val c = buffer[i]
            if (c == '\\' && i + 1 < bufferEnd) {
                i += 2
                continue
            }
            if (c == '"' || c == '\n' || c == '\r') {
                if (c == '"') i++
                break
            }
            i++
        }
        tokenEnd = i
        return StructurizrTokenTypes.STRING
    }

    /** `#` followed by six hex digits and nothing else that could belong to a word. */
    private fun isColor(start: Int): Boolean {
        for (i in 1..6) {
            val c = charAt(start + i)
            val hex = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
            if (!hex) return false
        }
        return !isWordChar(charAt(start + 7))
    }

    private fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_'

    private fun endOfLine(from: Int): Int {
        var i = from
        while (i < bufferEnd && buffer[i] != '\n' && buffer[i] != '\r') i++
        return i
    }

    private fun one(type: IElementType): IElementType {
        tokenEnd = tokenStart + 1
        return type
    }

    private fun charAt(index: Int): Char = if (index in bufferStart until bufferEnd) buffer[index] else '\u0000'

    private fun regionIs(start: Int, end: Int, expected: String): Boolean {
        if (end - start != expected.length || end > bufferEnd) return false
        for (i in expected.indices) {
            if (buffer[start + i].lowercaseChar() != expected[i]) return false
        }
        return true
    }

    companion object {
        private const val SCRIPT_KEYWORD = "!script"
        private const val INCLUDE_KEYWORD = "!include"
        private const val TEXT_BLOCK_QUOTE = "\"\"\""

        private const val STATE_NORMAL = 0
        private const val STATE_AFTER_SCRIPT_KEYWORD = 1
        private const val STATE_AFTER_INCLUDE_KEYWORD = 3

        /** The closing brace of a script block is the next token. */
        private const val STATE_SCRIPT_END = 2

        /** Base state for "inside a script body"; the brace depth is added to it. */
        private const val STATE_SCRIPT_BODY = 10
    }
}
