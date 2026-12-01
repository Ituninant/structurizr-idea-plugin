package org.itanton.structurizr.language

import com.intellij.lexer.Lexer
import com.intellij.lexer.LexerPosition
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType

class StructurizrLexer : Lexer() {
    private var buffer: CharSequence = ""
    private var bufferStart = 0
    private var bufferEnd = 0
    private var tokenStart = 0
    private var tokenEnd = 0
    private var tokenType: IElementType? = null
    private var state = STATE_NORMAL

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
            state = STATE_SCRIPT_END
            locateToken()
            return
        }
        tokenEnd = i
        tokenType = StructurizrTokenTypes.SCRIPT_TEXT
        state = if (i < bufferEnd) STATE_SCRIPT_END else STATE_NORMAL
    }

    private fun endOfBlockComment(from: Int): Int {
        var i = from
        while (i < bufferEnd && !(buffer[i] == '*' && charAt(i + 1) == '/')) i++
        return if (i < bufferEnd) i + 2 else bufferEnd
    }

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
            first == '"' -> {
                tokenEnd = stringEnd()
                StructurizrTokenTypes.STRING
            }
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

    private fun stringEnd(): Int {
        if (regionIs(tokenStart, tokenStart + 3, TEXT_BLOCK_QUOTE)) {
            var i = tokenStart + 3
            while (i < bufferEnd && !regionIs(i, i + 3, TEXT_BLOCK_QUOTE)) i++
            return if (i < bufferEnd) i + 3 else bufferEnd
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
        return i
    }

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

        private const val STATE_SCRIPT_END = 2

        private const val STATE_AFTER_SCRIPT = 3

        private const val STATE_AFTER_LANGUAGE = 4

        const val STATE_SCRIPT_BODY = 10
    }
}
