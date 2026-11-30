package channel

import kotlinx.serialization.json.Json

// Alipay signs the original response member bytes, not re-serialized JSON.
// The caller has already parsed and validated the JSON grammar.
internal fun signedAlipayPayload(source: String, field: String): String? {
    var i = 0
    fun space() { while (i < source.length && source[i].isWhitespace()) i++ }
    fun string() {
        i++
        while (i < source.length) {
            when (source[i++]) {
                '"' -> return
                '\\' -> i++
            }
        }
    }
    space()
    if (source.getOrNull(i++) != '{') return null
    val seen = mutableSetOf<String>()
    var signed: String? = null
    while (true) {
        space()
        if (source.getOrNull(i) == '}') return signed
        if (source.getOrNull(i) != '"') return null
        val keyStart = i
        string()
        val key = Json.decodeFromString<String>(source.substring(keyStart, i))
        if (!seen.add(key)) return null
        space()
        if (source.getOrNull(i++) != ':') return null
        space()
        val valueStart = i
        var depth = 0
        while (i < source.length) {
            when (source[i]) {
                '"' -> { string(); continue }
                '{', '[' -> depth++
                '}', ']' -> if (depth == 0) break else depth--
                ',' -> if (depth == 0) break
            }
            i++
        }
        if (key == field) signed = source.substring(valueStart, i).trimEnd()
        when (source.getOrNull(i++)) {
            ',' -> continue
            '}' -> return signed
            else -> return null
        }
    }
}
