package com.example.compiler

enum class TokenType {
    // Keywords
    PRAGMA, SOLIDITY, IMPORT, CONTRACT, INTERFACE, LIBRARY, ABSTRACT, IS,
    STRUCT, ENUM, EVENT, ERROR, MODIFIER, FUNCTION, CONSTRUCTOR, RECEIVE, FALLBACK,
    RETURNS, RETURN, MAPPING,
    PUBLIC, PRIVATE, INTERNAL, EXTERNAL, VIEW, PURE, PAYABLE,
    MEMORY, STORAGE, CALLDATA, CONSTANT, IMMUTABLE, VIRTUAL, OVERRIDE, INDEXED, ANONYMOUS,
    IF, ELSE, FOR, WHILE, DO, BREAK, CONTINUE,
    REQUIRE, ASSERT, REVERT, EMIT, NEW, DELETE, UNCHECKED,
    TRUE, FALSE,

    // Identifiers & Literals
    IDENTIFIER, NUMBER, HEX_NUMBER, STRING_LITERAL,

    // Symbols & Operators
    LBRACE, RBRACE, LPAREN, RPAREN, LBRACKET, RBRACKET,
    SEMICOLON, COMMA, DOT, QUESTION, COLON, FAT_ARROW,
    ASSIGN, PLUS_ASSIGN, MINUS_ASSIGN, STAR_ASSIGN, SLASH_ASSIGN,
    PLUS, MINUS, STAR, SLASH, PERCENT, POWER,
    PLUS_PLUS, MINUS_MINUS,
    EQ, NEQ, LT, LTE, GT, GTE,
    AND_AND, OR_OR, BANG,
    AMP, PIPE, CARET, TILDE, SHL, SHR,

    EOF
}

data class Token(
    val type: TokenType,
    val lexeme: String,
    val line: Int,
    val column: Int
)

data class LexResult(
    val tokens: List<Token>,
    val spdxLicense: String?,
    val errors: List<CompilerDiagnostic>
)

class SolidityLexer(private val source: String) {
    private var pos = 0
    private var line = 1
    private var col = 1
    private val tokens = mutableListOf<Token>()
    private val errors = mutableListOf<CompilerDiagnostic>()
    private var spdxLicense: String? = null

    fun tokenize(): LexResult {
        while (pos < source.length) {
            val c = source[pos]
            when {
                c == ' ' || c == '\t' || c == '\r' -> advance()
                c == '\n' -> {
                    advance()
                    line++
                    col = 1
                }
                c == '/' && peek(1) == '/' -> scanLineComment()
                c == '/' && peek(1) == '*' -> scanBlockComment()
                c == '"' || c == '\'' -> scanString(c)
                c.isDigit() -> scanNumber()
                c.isLetter() || c == '_' || c == '$' -> scanIdentifierOrKeyword()
                else -> scanSymbol()
            }
        }
        tokens.add(Token(TokenType.EOF, "", line, col))
        return LexResult(tokens, spdxLicense, errors)
    }

    private fun advance(): Char {
        val c = source[pos++]
        col++
        return c
    }

    private fun peek(offset: Int = 0): Char? {
        val idx = pos + offset
        return if (idx in source.indices) source[idx] else null
    }

    private fun scanLineComment() {
        val start = pos
        while (pos < source.length && source[pos] != '\n') {
            advance()
        }
        val text = source.substring(start, pos)
        val spdxIndex = text.indexOf("SPDX-License-Identifier:")
        if (spdxIndex >= 0 && spdxLicense == null) {
            spdxLicense = text.substring(spdxIndex + "SPDX-License-Identifier:".length).trim()
        }
    }

    private fun scanBlockComment() {
        val startLine = line
        val startCol = col
        advance() // /
        advance() // *
        while (pos < source.length) {
            if (source[pos] == '*' && peek(1) == '/') {
                advance()
                advance()
                return
            }
            if (source[pos] == '\n') {
                advance()
                line++
                col = 1
            } else {
                advance()
            }
        }
        errors.add(
            CompilerDiagnostic(
                severity = DiagnosticSeverity.ERROR,
                code = "SOL001",
                message = "Unterminated multi-line comment.",
                line = startLine,
                column = startCol,
                hint = "Close the block comment with '*/'."
            )
        )
    }

    private fun scanString(quote: Char) {
        val startLine = line
        val startCol = col
        advance() // opening quote
        val sb = StringBuilder()
        while (pos < source.length && source[pos] != quote) {
            if (source[pos] == '\\' && peek(1) != null) {
                advance()
                val esc = advance()
                sb.append(
                    when (esc) {
                        'n' -> '\n'
                        't' -> '\t'
                        'r' -> '\r'
                        '\\' -> '\\'
                        '"' -> '"'
                        '\'' -> '\''
                        else -> esc
                    }
                )
            } else if (source[pos] == '\n') {
                errors.add(
                    CompilerDiagnostic(
                        severity = DiagnosticSeverity.ERROR,
                        code = "SOL002",
                        message = "Unterminated string literal.",
                        line = startLine,
                        column = startCol
                    )
                )
                break
            } else {
                sb.append(advance())
            }
        }
        if (pos < source.length && source[pos] == quote) {
            advance()
        }
        tokens.add(Token(TokenType.STRING_LITERAL, sb.toString(), startLine, startCol))
    }

    private fun scanNumber() {
        val startLine = line
        val startCol = col
        val start = pos
        if (source[pos] == '0' && (peek(1) == 'x' || peek(1) == 'X')) {
            advance()
            advance()
            while (pos < source.length && (source[pos].isDigit() || source[pos] in 'a'..'f' || source[pos] in 'A'..'F' || source[pos] == '_')) {
                advance()
            }
            tokens.add(Token(TokenType.HEX_NUMBER, source.substring(start, pos), startLine, startCol))
            return
        }
        while (pos < source.length && (source[pos].isDigit() || source[pos] == '_')) {
            advance()
        }
        if (peek() == 'e' || peek() == 'E') {
            val next = peek(1)
            if (next != null && (next.isDigit() || next == '+' || next == '-')) {
                advance()
                if (peek() == '+' || peek() == '-') advance()
                while (pos < source.length && source[pos].isDigit()) advance()
            }
        }
        tokens.add(Token(TokenType.NUMBER, source.substring(start, pos), startLine, startCol))
    }

    private fun scanIdentifierOrKeyword() {
        val startLine = line
        val startCol = col
        val start = pos
        while (pos < source.length && (source[pos].isLetterOrDigit() || source[pos] == '_' || source[pos] == '$')) {
            advance()
        }
        val lexeme = source.substring(start, pos)
        val type = KEYWORDS[lexeme] ?: TokenType.IDENTIFIER
        tokens.add(Token(type, lexeme, startLine, startCol))
    }

    private fun scanSymbol() {
        val startLine = line
        val startCol = col
        val c = advance()
        val next = peek()

        fun add(type: TokenType, lexeme: String) {
            tokens.add(Token(type, lexeme, startLine, startCol))
        }

        when (c) {
            '{' -> add(TokenType.LBRACE, "{")
            '}' -> add(TokenType.RBRACE, "}")
            '(' -> add(TokenType.LPAREN, "(")
            ')' -> add(TokenType.RPAREN, ")")
            '[' -> add(TokenType.LBRACKET, "[")
            ']' -> add(TokenType.RBRACKET, "]")
            ';' -> add(TokenType.SEMICOLON, ";")
            ',' -> add(TokenType.COMMA, ",")
            '.' -> add(TokenType.DOT, ".")
            '?' -> add(TokenType.QUESTION, "?")
            ':' -> add(TokenType.COLON, ":")
            '~' -> add(TokenType.TILDE, "~")
            '^' -> add(TokenType.CARET, "^")
            '%' -> add(TokenType.PERCENT, "%")
            '=' -> when (next) {
                '=' -> { advance(); add(TokenType.EQ, "==") }
                '>' -> { advance(); add(TokenType.FAT_ARROW, "=>") }
                else -> add(TokenType.ASSIGN, "=")
            }
            '!' -> if (next == '=') { advance(); add(TokenType.NEQ, "!=") } else add(TokenType.BANG, "!")
            '<' -> when (next) {
                '=' -> { advance(); add(TokenType.LTE, "<=") }
                '<' -> { advance(); add(TokenType.SHL, "<<") }
                else -> add(TokenType.LT, "<")
            }
            '>' -> when (next) {
                '=' -> { advance(); add(TokenType.GTE, ">=") }
                '>' -> { advance(); add(TokenType.SHR, ">>") }
                else -> add(TokenType.GT, ">")
            }
            '+' -> when (next) {
                '=' -> { advance(); add(TokenType.PLUS_ASSIGN, "+=") }
                '+' -> { advance(); add(TokenType.PLUS_PLUS, "++") }
                else -> add(TokenType.PLUS, "+")
            }
            '-' -> when (next) {
                '=' -> { advance(); add(TokenType.MINUS_ASSIGN, "-=") }
                '-' -> { advance(); add(TokenType.MINUS_MINUS, "--") }
                else -> add(TokenType.MINUS, "-")
            }
            '*' -> when (next) {
                '=' -> { advance(); add(TokenType.STAR_ASSIGN, "*=") }
                '*' -> { advance(); add(TokenType.POWER, "**") }
                else -> add(TokenType.STAR, "*")
            }
            '/' -> if (next == '=') { advance(); add(TokenType.SLASH_ASSIGN, "/=") } else add(TokenType.SLASH, "/")
            '&' -> if (next == '&') { advance(); add(TokenType.AND_AND, "&&") } else add(TokenType.AMP, "&")
            '|' -> if (next == '|') { advance(); add(TokenType.OR_OR, "||") } else add(TokenType.PIPE, "|")
            else -> errors.add(
                CompilerDiagnostic(
                    severity = DiagnosticSeverity.ERROR,
                    code = "SOL003",
                    message = "Unexpected character '$c'.",
                    line = startLine,
                    column = startCol
                )
            )
        }
    }

    companion object {
        private val KEYWORDS = mapOf(
            "pragma" to TokenType.PRAGMA,
            "solidity" to TokenType.SOLIDITY,
            "import" to TokenType.IMPORT,
            "contract" to TokenType.CONTRACT,
            "interface" to TokenType.INTERFACE,
            "library" to TokenType.LIBRARY,
            "abstract" to TokenType.ABSTRACT,
            "is" to TokenType.IS,
            "struct" to TokenType.STRUCT,
            "enum" to TokenType.ENUM,
            "event" to TokenType.EVENT,
            "error" to TokenType.ERROR,
            "modifier" to TokenType.MODIFIER,
            "function" to TokenType.FUNCTION,
            "constructor" to TokenType.CONSTRUCTOR,
            "receive" to TokenType.RECEIVE,
            "fallback" to TokenType.FALLBACK,
            "returns" to TokenType.RETURNS,
            "return" to TokenType.RETURN,
            "mapping" to TokenType.MAPPING,
            "public" to TokenType.PUBLIC,
            "private" to TokenType.PRIVATE,
            "internal" to TokenType.INTERNAL,
            "external" to TokenType.EXTERNAL,
            "view" to TokenType.VIEW,
            "pure" to TokenType.PURE,
            "payable" to TokenType.PAYABLE,
            "memory" to TokenType.MEMORY,
            "storage" to TokenType.STORAGE,
            "calldata" to TokenType.CALLDATA,
            "constant" to TokenType.CONSTANT,
            "immutable" to TokenType.IMMUTABLE,
            "virtual" to TokenType.VIRTUAL,
            "override" to TokenType.OVERRIDE,
            "indexed" to TokenType.INDEXED,
            "anonymous" to TokenType.ANONYMOUS,
            "if" to TokenType.IF,
            "else" to TokenType.ELSE,
            "for" to TokenType.FOR,
            "while" to TokenType.WHILE,
            "do" to TokenType.DO,
            "break" to TokenType.BREAK,
            "continue" to TokenType.CONTINUE,
            "require" to TokenType.REQUIRE,
            "assert" to TokenType.ASSERT,
            "revert" to TokenType.REVERT,
            "emit" to TokenType.EMIT,
            "new" to TokenType.NEW,
            "delete" to TokenType.DELETE,
            "unchecked" to TokenType.UNCHECKED,
            "true" to TokenType.TRUE,
            "false" to TokenType.FALSE
        )
    }
}
