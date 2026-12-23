package com.automacroking.core.macro

/**
 * core 모듈용 최소 JSON 파서.
 *
 * 외부 JSON 라이브러리 없이 매크로 백업·저장 데이터를 안전하게 읽기 위한 것이다.
 * - 정규식 대신 한 번 훑는 파서라 아주 긴 텍스트에서도 스택 오버플로가 나지 않는다.
 * - 구조가 깨진 입력은 [JsonParseException]으로, 값만 잘못된 숫자(예: `1.2.3`)는
 *   [InvalidNumber]로 돌려줘 호출자가 해당 스텝만 건너뛸 수 있게 한다.
 * - 이스케이프되지 않은 제어문자가 들어 있는 예전 저장 데이터도 관대하게 읽는다.
 */
internal object MiniJson {

    data class JsonNumber(val raw: String)

    object InvalidNumber

    class JsonParseException(message: String) : Exception(message)

    fun parse(text: String): Any? {
        val parser = Parser(text)
        parser.skipWhitespace()
        val value = parser.parseValue(depth = 0)
        parser.skipWhitespace()
        if (!parser.atEnd()) throw JsonParseException("trailing data at ${parser.position()}")
        return value
    }

    private class Parser(private val text: String) {
        private var index = 0

        fun position(): Int = index

        fun atEnd(): Boolean = index >= text.length

        fun skipWhitespace() {
            while (index < text.length && text[index].isWhitespace()) index++
        }

        private fun peek(): Char? = if (index < text.length) text[index] else null

        fun parseValue(depth: Int): Any? {
            if (depth > MAX_DEPTH) throw JsonParseException("nesting too deep")
            skipWhitespace()
            if (atEnd()) throw JsonParseException("unexpected end")
            return when (val c = text[index]) {
                '{' -> parseObject(depth)
                '[' -> parseArray(depth)
                '"' -> parseString()
                't' -> {
                    expectWord("true")
                    true
                }
                'f' -> {
                    expectWord("false")
                    false
                }
                'n' -> {
                    expectWord("null")
                    null
                }
                else -> parseNumberToken(c)
            }
        }

        private fun parseObject(depth: Int): Map<String, Any?> {
            index++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                index++
                return map
            }
            while (true) {
                skipWhitespace()
                if (peek() != '"') throw JsonParseException("expected object key at $index")
                val key = parseString()
                skipWhitespace()
                if (peek() != ':') throw JsonParseException("expected ':' at $index")
                index++
                val value = parseValue(depth + 1)
                map[key] = value
                skipWhitespace()
                when (peek()) {
                    ',' -> index++
                    '}' -> {
                        index++
                        return map
                    }
                    else -> throw JsonParseException("expected ',' or '}' at $index")
                }
            }
        }

        private fun parseArray(depth: Int): List<Any?> {
            index++ // '['
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                index++
                return list
            }
            while (true) {
                list.add(parseValue(depth + 1))
                skipWhitespace()
                when (peek()) {
                    ',' -> index++
                    ']' -> {
                        index++
                        return list
                    }
                    else -> throw JsonParseException("expected ',' or ']' at $index")
                }
            }
        }

        private fun parseString(): String {
            index++ // opening quote
            val out = StringBuilder()
            while (index < text.length) {
                val c = text[index++]
                when (c) {
                    '"' -> return out.toString()
                    '\\' -> {
                        if (atEnd()) throw JsonParseException("unterminated escape")
                        val escaped = text[index++]
                        when (escaped) {
                            '"' -> out.append('"')
                            '\\' -> out.append('\\')
                            '/' -> out.append('/')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                if (index + 4 > text.length) throw JsonParseException("bad unicode escape")
                                val code = text.substring(index, index + 4).toIntOrNull(16)
                                    ?: throw JsonParseException("bad unicode escape")
                                out.append(code.toChar())
                                index += 4
                            }
                            else -> {
                                // 알 수 없는 이스케이프는 원문 그대로 보존한다.
                                out.append('\\').append(escaped)
                            }
                        }
                    }
                    else -> out.append(c)
                }
            }
            throw JsonParseException("unterminated string")
        }

        private fun parseNumberToken(first: Char): Any {
            val start = index
            if (!isNumberChar(first)) {
                // 숫자가 아닌 예상 밖 토큰: 한 글자만 소비하고 잘못된 값으로 표시한다.
                index++
                return InvalidNumber
            }
            while (index < text.length && isNumberChar(text[index])) index++
            return JsonNumber(text.substring(start, index))
        }

        private fun isNumberChar(c: Char): Boolean =
            c.isDigit() || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E'

        private fun expectWord(word: String) {
            if (!text.startsWith(word, index)) throw JsonParseException("expected $word at $index")
            index += word.length
        }
    }

    private const val MAX_DEPTH = 64
}
