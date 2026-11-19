package dev.dedycker.reviewtour.core

/**
 * Finds the 1-based line of the value at a simple JSON path (`$.flows[0].steps[1].kind`) in JSON text,
 * so decode and validation errors can point at a line. Returns `null` when the path or text can't be followed.
 */
object JsonPathLocator {

    fun lineOf(text: String, path: String): Int? {
        val segments = parsePath(path) ?: return null
        val offset = runCatching { Scanner(text).locate(segments) }.getOrNull() ?: return null
        return text.substring(0, offset).count { it == '\n' } + 1
    }

    private fun parsePath(path: String): List<Any>? {
        if (!path.startsWith("$")) return null
        val segments = mutableListOf<Any>()
        Regex("""\.([^.\[]+)|\[(\d+)]""").findAll(path.substring(1)).forEach { m ->
            m.groups[1]?.let { segments += it.value }
            m.groups[2]?.let { segments += it.value.toInt() }
        }
        return segments
    }

    private class Scanner(private val s: String) {
        private var i = 0

        /** Offset of the value at [segments], or the deepest existing parent's value. */
        fun locate(segments: List<Any>): Int {
            ws()
            var depth = 0
            var found = i
            while (depth < segments.size) {
                val seg = segments[depth]
                val start = i
                val next = when (s[i]) {
                    '{' -> if (seg is String) enterObject(seg) else null
                    '[' -> if (seg is Int) enterArray(seg) else null
                    else -> null
                } ?: return start
                found = next
                depth++
            }
            return found
        }

        private fun enterObject(key: String): Int? {
            i++ // {
            ws()
            if (s[i] == '}') return null
            while (true) {
                ws()
                val k = string()
                ws(); expect(':'); ws()
                if (k == key) return i
                skipValue()
                ws()
                if (s[i] == ',') i++ else return null
            }
        }

        private fun enterArray(index: Int): Int? {
            i++ // [
            ws()
            if (s[i] == ']') return null
            var n = 0
            while (true) {
                ws()
                if (n == index) return i
                skipValue()
                ws()
                if (s[i] == ',') { i++; n++ } else return null
            }
        }

        private fun skipValue() {
            when (s[i]) {
                '"' -> string()
                '{', '[' -> {
                    var depth = 0
                    while (true) {
                        when (s[i]) {
                            '"' -> { string(); continue }
                            '{', '[' -> depth++
                            '}', ']' -> { depth--; if (depth == 0) { i++; return } }
                        }
                        i++
                    }
                }
                else -> while (i < s.length && s[i] !in ",}] \t\r\n") i++
            }
        }

        private fun string(): String {
            expect('"')
            val sb = StringBuilder()
            while (s[i] != '"') {
                if (s[i] == '\\') { sb.append(s[i + 1]); i += 2 } else sb.append(s[i++])
            }
            i++
            return sb.toString()
        }

        private fun expect(c: Char) {
            check(s[i] == c)
            i++
        }

        private fun ws() {
            while (i < s.length && s[i].isWhitespace()) i++
        }
    }
}
