package com.edge.core

import java.math.BigDecimal

/*
 * Just enough JSON for the trip files, laid out like Python's json.dump(value, indent=1).
 * Values are maps, lists, strings, booleans, numbers and null. Numbers read from a file come back as
 * BigDecimal, so writing them again changes nothing.
 */

internal fun toJson(value: Any?): String = StringBuilder().also { put(it, value, 0) }.toString()

private fun put(out: StringBuilder, value: Any?, depth: Int) {
    when (value) {
        null -> out.append("null")
        is String -> putText(out, value)
        is Double -> out.append(if (value.isNaN() || value.isInfinite()) "null" else numberText(value))
        is Boolean, is Int, is Long, is BigDecimal -> out.append(value.toString())
        is Map<*, *> -> putAll(out, value.entries, '{', '}', depth) { (key, item) ->
            putText(out, key.toString())
            out.append(": ")
            put(out, item, depth + 1)
        }
        is List<*> -> putAll(out, value, '[', ']', depth) { put(out, it, depth + 1) }
        else -> throw IllegalArgumentException("Cannot write ${value.javaClass} as JSON")
    }
}

private fun <T> putAll(out: StringBuilder, items: Collection<T>, open: Char, close: Char, depth: Int, putItem: (T) -> Unit) {
    out.append(open)
    items.forEachIndexed { i, item ->
        if (i > 0) out.append(',')
        out.append('\n').append(" ".repeat(depth + 1))
        putItem(item)
    }
    if (items.isNotEmpty()) out.append('\n').append(" ".repeat(depth))
    out.append(close)
}

private fun putText(out: StringBuilder, text: String) {
    out.append('"')
    for (c in text) {
        when (c) {
            '"' -> out.append("\\\"")
            '\\' -> out.append("\\\\")
            '\n' -> out.append("\\n")
            '\r' -> out.append("\\r")
            '\t' -> out.append("\\t")
            '\b' -> out.append("\\b")
            '\u000C' -> out.append("\\f")
            in ' '..'~' -> out.append(c)
            else -> out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
        }
    }
    out.append('"')
}

/** Throws IllegalArgumentException when the text is not whole, valid JSON. */
internal fun parseJson(text: String): Any? = JsonReader(text).whole()

private class JsonReader(private val text: String) {
    private var at = 0

    fun whole(): Any? {
        val found = value(0)
        skipSpace()
        if (at != text.length) bad()
        return found
    }

    private fun bad(): Nothing = throw IllegalArgumentException("Damaged JSON at character $at")

    private fun skipSpace() {
        while (at < text.length && text[at] in " \t\r\n") at++
    }

    /** The next character that is not a space, without taking it. */
    private fun peek(): Char {
        skipSpace()
        return if (at < text.length) text[at] else bad()
    }

    private fun take(wanted: Char) {
        if (peek() != wanted) bad()
        at++
    }

    private fun value(depth: Int): Any? {
        if (depth > 50) bad() // Damaged files must not use up the stack.
        return when (peek()) {
            '{' -> map(depth)
            '[' -> list(depth)
            '"' -> string()
            't' -> word("true", true)
            'f' -> word("false", false)
            'n' -> word("null", null)
            else -> number()
        }
    }

    private fun word(word: String, value: Any?): Any? {
        if (!text.startsWith(word, at)) bad()
        at += word.length
        return value
    }

    private fun map(depth: Int): Map<String, Any?> {
        val found = LinkedHashMap<String, Any?>()
        take('{')
        if (peek() == '}') {
            at++
            return found
        }
        while (true) {
            if (peek() != '"') bad()
            val key = string()
            take(':')
            found[key] = value(depth + 1)
            if (peek() == ',') at++ else break
        }
        take('}')
        return found
    }

    private fun list(depth: Int): List<Any?> {
        val found = ArrayList<Any?>()
        take('[')
        if (peek() == ']') {
            at++
            return found
        }
        while (true) {
            found.add(value(depth + 1))
            if (peek() == ',') at++ else break
        }
        take(']')
        return found
    }

    private fun number(): BigDecimal {
        val from = at
        while (at < text.length && (text[at] in '0'..'9' || text[at] in "+-.eE")) at++
        return text.substring(from, at).toBigDecimalOrNull() ?: bad()
    }

    private fun string(): String {
        val out = StringBuilder()
        at++ // The opening quote.
        while (true) {
            if (at >= text.length) bad()
            val c = text[at++]
            if (c == '"') return out.toString()
            if (c < ' ') bad()
            if (c != '\\') {
                out.append(c)
                continue
            }
            if (at >= text.length) bad()
            when (val code = text[at++]) {
                '"', '\\', '/' -> out.append(code)
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                't' -> out.append('\t')
                'b' -> out.append('\b')
                'f' -> out.append('\u000C')
                'u' -> {
                    if (at + 4 > text.length) bad()
                    out.append((text.substring(at, at + 4).toIntOrNull(16) ?: bad()).toChar())
                    at += 4
                }
                else -> bad()
            }
        }
    }
}
