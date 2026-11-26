package ru.wildberries.intellij.structurizr.language

import com.intellij.lexer.Lexer
import com.intellij.lexer.LexerPosition
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType

/**
 * A hand-written lexer without a keyword table: any unquoted run of characters is a [StructurizrTokenTypes.WORD].
 *
 * Recognised separately: whitespace, `//` and `#` line comments, `/* */` block comments, `#rrggbb` colours,
 * `"…"` and `"""…"""` strings, braces, `=`, `->`, and the body of a `!script` block.
 *
 * The state is [STATE_NORMAL] everywhere except in a `!script` block, where it lets the editor resume lexing
 * in the middle of the body after an edit: it is the brace depth of the body, or [STATE_SCRIPT_END] when
 * the closing brace is the next token.
 */
class StructurizrLexer : Lexer() {
    private var buffer: CharSequence = ""
    private var bufferStart = 0
    private var bufferEnd = 0
    private var tokenStart = 0
    private var tokenEnd = 0
    private var tokenType: IElementType? = null
    private var state = STATE_NORMAL

    /** The state at the start of the current token; [state] is already the state of the next one. */
    private var tokenState = STATE_NORMAL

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

    override fun getCurrentPosition(): LexerPosition = Position(tokenStart, tokenState)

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
        tokenState = state
        if (tokenStart >= bufferEnd) {
            tokenType = null
            return
        }
        when {
            state == STATE_SCRIPT_END -> {
                // The brace that closes the script body.
                tokenEnd = tokenStart + 1
                tokenType = StructurizrTokenTypes.RBRACE
                state = STATE_NORMAL
            }
            state >= STATE_SCRIPT_BODY -> lexScriptBody()
            state == STATE_AFTER_SCRIPT || state == STATE_AFTER_LANGUAGE -> lexAfterScriptKeyword()
            else -> {
                state = STATE_NORMAL
                val type = lexNormal()
                tokenType = type
                if (type == StructurizrTokenTypes.WORD && regionIs(tokenStart, tokenEnd, SCRIPT_KEYWORD)) state = STATE_AFTER_SCRIPT
            }
        }
    }

    /**
     * What follows `!script`, or the language of the script. `{` opens the body; on the same line only the
     * language may come before it, a single word of letters. Anything else ends the directive, so that
     * `!script init.groovy` is a one-line statement and the next line is DSL again.
     */
    private fun lexAfterScriptKeyword() {
        val before = state
        if (buffer[tokenStart] == '{') {
            tokenEnd = tokenStart + 1
            tokenType = StructurizrTokenTypes.LBRACE
            state = STATE_SCRIPT_BODY + 1
            return
        }
        val type = lexNormal()
        tokenType = type
        val text = buffer.subSequence(tokenStart, tokenEnd)
        val sameLine = text.none { it == '\n' || it == '\r' }
        state = when {
            !sameLine -> STATE_NORMAL
            type == TokenType.WHITE_SPACE -> before
            before == STATE_AFTER_SCRIPT && type == StructurizrTokenTypes.WORD && text.all { it.isLetter() } -> STATE_AFTER_LANGUAGE
            else -> STATE_NORMAL
        }
    }

    /**
     * The text between the braces of a `!script` block; nested braces are part of the script. Braces inside
     * comments and quoted strings of the script do not count, so that `// }` or `"{"` does not end the body.
     */
    private fun lexScriptBody() {
        var depth = state - STATE_SCRIPT_BODY
        var i = tokenStart
        loop@ while (i < bufferEnd) {
            when (buffer[i]) {
                '{' -> {
                    depth++
                    i++
                }
                '}' -> {
                    depth--
                    if (depth == 0) break@loop
                    i++
                }
                '/' -> if (charAt(i + 1) == '/') i = endOfLine(i + 2) else if (charAt(i + 1) == '*') i = endOfBlockComment(i + 2) else i++
                '"', '\'' -> i = endOfScriptString(i)
                else -> i++
            }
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

    /** Just past the end of the block comment whose body starts at [from]; the end of the file if it is never closed. */
    private fun endOfBlockComment(from: Int): Int {
        var i = from
        while (i < bufferEnd && !(buffer[i] == '*' && charAt(i + 1) == '/')) i++
        return if (i < bufferEnd) i + 2 else bufferEnd
    }

    /**
     * Just past the string that starts with the quote at [start]: a `"""` or `'''` block runs to its closing
     * quotes, any other string to the next unescaped quote or to the end of its line.
     */
    private fun endOfScriptString(start: Int): Int {
        val quote = buffer[start]
        var i = start + 1
        if (charAt(i) == quote && charAt(i + 1) == quote) {
            while (i < bufferEnd) {
                if (buffer[i] == quote && charAt(i + 1) == quote && charAt(i + 2) == quote) return i + 3
                i++
            }
            return bufferEnd
        }
        while (i < bufferEnd) {
            val c = buffer[i]
            if (c == '\\') {
                i += 2
                continue
            }
            if (c == quote) return i + 1
            if (c == '\n' || c == '\r') return i
            i++
        }
        return bufferEnd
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
        private const val TEXT_BLOCK_QUOTE = "\"\"\""

        private const val STATE_NORMAL = 0

        /** The closing brace of a script block is the next token. */
        private const val STATE_SCRIPT_END = 2

        /** Right after `!script`. */
        private const val STATE_AFTER_SCRIPT = 3

        /** After the language of the script, as in `!script groovy`. */
        private const val STATE_AFTER_LANGUAGE = 4

        /** Base state for "inside a script body"; the brace depth is added to it. */
        const val STATE_SCRIPT_BODY = 10
    }
}
