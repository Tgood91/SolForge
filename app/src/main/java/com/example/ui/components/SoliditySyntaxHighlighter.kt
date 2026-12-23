package com.example.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import com.example.ui.theme.*

class SoliditySyntaxTransformation(private val darkTheme: Boolean = true) : VisualTransformation {

    override fun filter(text: AnnotatedString): TransformedText {
        return TransformedText(highlight(text.text), OffsetMapping.Identity)
    }

    private fun highlight(code: String): AnnotatedString {
        val kwColor = if (darkTheme) SyntaxKeyword else Color(0xFF7C3AED)
        val typeColor = if (darkTheme) SyntaxType else Color(0xFF0284C7)
        val strColor = if (darkTheme) SyntaxString else Color(0xFF15803D)
        val numColor = if (darkTheme) SyntaxNumber else Color(0xFFB45309)
        val commentColor = if (darkTheme) SyntaxComment else Color(0xFF64748B)
        val builtinColor = if (darkTheme) SyntaxBuiltin else Color(0xFFBE123C)
        val baseColor = if (darkTheme) SyntaxIdentifier else TextPrimaryLight

        return buildAnnotatedString {
            append(code)
            addStyle(SpanStyle(color = baseColor), 0, code.length)

            var i = 0
            val n = code.length
            while (i < n) {
                val c = code[i]
                when {
                    // Single-line comment
                    c == '/' && i + 1 < n && code[i + 1] == '/' -> {
                        val start = i
                        while (i < n && code[i] != '\n') i++
                        addStyle(SpanStyle(color = commentColor), start, i)
                    }
                    // Block comment
                    c == '/' && i + 1 < n && code[i + 1] == '*' -> {
                        val start = i
                        i += 2
                        while (i + 1 < n && !(code[i] == '*' && code[i + 1] == '/')) i++
                        i = minOf(n, i + 2)
                        addStyle(SpanStyle(color = commentColor), start, i)
                    }
                    // String literal
                    c == '"' || c == '\'' -> {
                        val quote = c
                        val start = i++
                        while (i < n && code[i] != quote) {
                            if (code[i] == '\\' && i + 1 < n) i++
                            i++
                        }
                        if (i < n) i++
                        addStyle(SpanStyle(color = strColor), start, i)
                    }
                    // Numbers & hex
                    c.isDigit() -> {
                        val start = i
                        if (c == '0' && i + 1 < n && (code[i + 1] == 'x' || code[i + 1] == 'X')) {
                            i += 2
                            while (i < n && (code[i].isLetterOrDigit() || code[i] == '_')) i++
                        } else {
                            while (i < n && (code[i].isDigit() || code[i] == '_')) i++
                        }
                        addStyle(SpanStyle(color = numColor), start, i)
                    }
                    // Words
                    c.isLetter() || c == '_' -> {
                        val start = i
                        while (i < n && (code[i].isLetterOrDigit() || code[i] == '_')) i++
                        val word = code.substring(start, i)
                        when {
                            word in KEYWORDS -> addStyle(SpanStyle(color = kwColor, fontWeight = FontWeight.Medium), start, i)
                            word in TYPES -> addStyle(SpanStyle(color = typeColor), start, i)
                            word in BUILTINS -> addStyle(SpanStyle(color = builtinColor), start, i)
                        }
                    }
                    else -> i++
                }
            }
        }
    }

    companion object {
        private val KEYWORDS = setOf(
            "pragma", "solidity", "import", "contract", "interface", "library", "abstract", "is",
            "struct", "enum", "event", "error", "modifier", "function", "constructor", "receive",
            "fallback", "returns", "return", "public", "private", "internal", "external",
            "view", "pure", "payable", "memory", "storage", "calldata", "constant", "immutable",
            "virtual", "override", "indexed", "if", "else", "for", "while", "emit", "new",
            "delete", "unchecked", "true", "false"
        )
        private val TYPES = setOf(
            "uint", "uint8", "uint16", "uint32", "uint64", "uint128", "uint256",
            "int", "int8", "int16", "int32", "int64", "int128", "int256",
            "address", "bool", "string", "bytes", "bytes4", "bytes32", "mapping"
        )
        private val BUILTINS = setOf(
            "msg", "block", "tx", "require", "assert", "revert", "keccak256",
            "assertEq", "assertTrue", "assertFalse", "assertGt", "wei", "gwei", "ether"
        )
    }
}
