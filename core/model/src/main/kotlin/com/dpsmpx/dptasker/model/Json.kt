package com.dpsmpx.dptasker.model

/**
 * JSON без библиотек (D-018): файл экспорта и схемы Room в тесте миграций.
 * Объект — `Map<String, Any?>` в порядке ключей, массив — `List<Any?>`, строка,
 * число — `Long` или, с дробной частью и степенью, `Double`; `true`, `false`, `null`.
 */
object Json {
    /** Глубже не бывает в файлах DP_Clock; защита от переполнения стека чужим файлом. */
    private const val MAX_DEPTH = 64

    /** Разбор всего текста; ошибка — [IllegalArgumentException] с местом в тексте. */
    fun parse(text: String): Any? = parse(text.reader())

    /** Stream selected top-level arrays. Only the current row needs an intermediate JSON tree. */
    internal fun parse(
        input: java.io.Reader,
        rows: Set<String> = emptySet(),
        consume: (String, Any?) -> Unit = { _, _ -> },
    ): Any? = Parser(input, rows, consume).parse()

    internal fun writeTo(out: Appendable, value: Any?) {
        write(out, value, "")
        out.append('\n')
    }

    /** Запись с отступом в 2 пробела; массив из одних чисел и строк — в одну строку. Кириллица — как есть. */
    fun write(value: Any?): String = StringBuilder().also { write(it, value, "") }.append('\n').toString()

    private fun write(out: Appendable, value: Any?, indent: String) {
        when (value) {
            null -> out.append("null")
            is String -> quote(out, value)
            is Boolean, is Int, is Long -> out.append(value.toString())
            is Double -> {
                require(value.isFinite()) { "число $value" }
                out.append(value.toString())
            }
            is Map<*, *> -> {
                if (value.isEmpty()) {
                    out.append("{}")
                    return
                }
                val inner = "$indent  "
                out.append("{\n")
                value.entries.forEachIndexed { index, (key, item) ->
                    out.append(inner)
                    quote(out, key as String)
                    out.append(": ")
                    write(out, item, inner)
                    if (index < value.size - 1) out.append(',')
                    out.append('\n')
                }
                out.append(indent).append('}')
            }
            is Sequence<*> -> {
                val inner = "$indent  "
                out.append('[')
                value.forEachIndexed { index, item ->
                    if (index > 0) out.append(',')
                    out.append('\n').append(inner)
                    write(out, item, inner)
                }
                out.append('\n').append(indent).append(']')
            }
            is List<*> -> {
                if (value.none { it is Map<*, *> || it is List<*> }) {
                    out.append('[')
                    value.forEachIndexed { index, item ->
                        if (index > 0) out.append(", ")
                        write(out, item, indent)
                    }
                    out.append(']')
                    return
                }
                val inner = "$indent  "
                out.append("[\n")
                value.forEachIndexed { index, item ->
                    out.append(inner)
                    write(out, item, inner)
                    if (index < value.size - 1) out.append(',')
                    out.append('\n')
                }
                out.append(indent).append(']')
            }
            else -> throw IllegalArgumentException("не JSON: ${value::class.simpleName}")
        }
    }

    private fun quote(out: Appendable, text: String) {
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
                else -> if (c < ' ') out.append("\\u").append(c.code.toString(16).padStart(4, '0')) else out.append(c)
            }
        }
        out.append('"')
    }

    private class Parser(
        private val input: java.io.Reader,
        private val rows: Set<String>,
        private val consume: (String, Any?) -> Unit,
    ) {
        private var at = 0
        private var next = input.read()
        private val current: Char
            get() {
                require(next != -1) { "JSON обрывается" }
                return next.toChar()
            }

        private fun take(): Char {
            val result = current
            next = input.read()
            at++
            return result
        }

        fun parse(): Any? {
            if (next == '\uFEFF'.code) take()
            val root = value(0)
            space()
            require(next == -1) { "лишнее после JSON на $at" }
            return root
        }

        fun value(depth: Int): Any? {
            require(depth < MAX_DEPTH) { "слишком глубоко на $at" }
            space()
            return when (val c = current) {
                '{' -> obj(depth)
                '[' -> array(depth)
                '"' -> string()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> if (c == '-' || c in '0'..'9') number() else throw IllegalArgumentException("символ «$c» на $at")
            }
        }

        private fun obj(depth: Int): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            take()
            space()
            if (current == '}') return map.also { take() }
            while (true) {
                space()
                val key = string()
                space()
                expect(':')
                require(!map.containsKey(key)) { "повтор поля на $at" }
                space()
                map[key] = if (depth == 0 && key in rows && current == '[') {
                    array(depth + 1, key)
                } else value(depth + 1)
                space()
                if (current == ',') take() else return map.also { expect('}') }
            }
        }

        private fun array(depth: Int, field: String? = null): List<Any?> {
            val list = mutableListOf<Any?>()
            take()
            space()
            if (current == ']') return list.also { take() }
            while (true) {
                val item = value(depth + 1)
                if (field == null) list += item else consume(field, item)
                space()
                if (current == ',') take() else return list.also { expect(']') }
            }
        }

        private fun string(): String {
            expect('"')
            val out = StringBuilder()
            while (true) {
                when (val c = take()) {
                    '"' -> return out.toString()
                    '\\' -> when (val e = take()) {
                        'n' -> out.append('\n')
                        't' -> out.append('\t')
                        'r' -> out.append('\r')
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'u' -> {
                            val code = buildString { repeat(4) { append(take()) } }.toIntOrNull(16) ?: throw IllegalArgumentException("\\u на $at")
                            out.append(code.toChar())
                        }
                        '"', '\\', '/' -> out.append(e)
                        else -> throw IllegalArgumentException("\\$e на $at")
                    }
                    else -> out.append(c)
                }
            }
        }

        private fun number(): Any {
            val raw = StringBuilder()
            fun digits() {
                val start = at
                while (next in 48..57) {
                    require(raw.length < 100) { "слишком длинное число" }
                    raw.append(take())
                }
                require(at > start) { "нет цифр на $at" }
            }
            if (current == '-') raw.append(take())
            digits()
            if (next == '.'.code) {
                raw.append(take())
                digits()
            }
            if (next == 'e'.code || next == 'E'.code) {
                raw.append(take())
                if (current == '+' || current == '-') raw.append(take())
                digits()
            }
            val number = raw.toString()
            return number.toLongOrNull() ?: number.toDouble()
        }

        private fun word(word: String, value: Any?): Any? {
            word.forEach { expect(it) }
            return value
        }

        private fun expect(c: Char) {
            require(current == c) { "ожидалось «$c» на $at" }
            take()
        }

        private fun space() {
            while (next != -1 && current.isWhitespace()) take()
        }
    }
}
