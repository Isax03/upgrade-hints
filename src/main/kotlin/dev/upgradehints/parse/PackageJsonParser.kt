package dev.upgradehints.parse

import dev.upgradehints.model.Coordinate
import dev.upgradehints.model.Declaration
import dev.upgradehints.model.Span

/**
 * Parses `package.json`: `dependencies`, `devDependencies` and `optionalDependencies`.
 *
 * A version is handled when it is one exact semver, optionally after `^`, `~`, `=`, `>=` or `v`:
 * the span covers only the version, so an upgrade keeps the prefix (`^1.2.3` becomes `^1.4.0`).
 * Ranges, tags (`latest`), `workspace:`, `catalog:`, `npm:` aliases, git and file references are skipped.
 */
object PackageJsonParser : DependencyParser {
    val SECTIONS = setOf("dependencies", "devDependencies", "optionalDependencies")

    private val SPEC = Regex("^(\\^|~|=|>=|v)?\\s*(\\d+\\.\\d+\\.\\d+(?:-[0-9A-Za-z.\\-]+)?(?:\\+[0-9A-Za-z.\\-]+)?)$")

    override fun parse(text: String): List<Declaration> {
        val root = runCatching { Json(text).parseValue() }.getOrNull() as? Json.Obj ?: return emptyList()
        return root.members
            .filter { (key, _) -> key.value in SECTIONS }
            .flatMap { (_, section) ->
                (section as? Json.Obj)?.members.orEmpty().mapNotNull { (name, value) ->
                    val str = value as? Json.Str ?: return@mapNotNull null
                    val m = SPEC.matchEntire(str.value) ?: return@mapNotNull null
                    val version = m.groups[2]!!
                    // Escapes would shift offsets; versions never contain any, so a raw match is exact.
                    if (str.raw != str.value) return@mapNotNull null
                    val start = str.start + version.range.first
                    val coordinate = Coordinate.npm(name.value)
                    Declaration(listOf(coordinate), version.value, Span(start, start + version.value.length), name.value)
                }
            }
            .sortedBy { it.versionSpan.start }
    }

    /** Just enough JSON to find strings and where they are. */
    private class Json(val text: String) {
        sealed interface Value
        data class Str(val value: String, val raw: String, val start: Int) : Value
        data class Obj(val members: List<Pair<Str, Value>>) : Value
        data object Other : Value

        var pos = 0

        fun parseValue(): Value {
            skip()
            return when (text.getOrNull(pos)) {
                '{' -> obj()
                '[' -> array()
                '"' -> string()
                else -> {
                    while (pos < text.length && text[pos] !in ",}] \t\r\n") pos++
                    Other
                }
            }
        }

        private fun skip() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }

        private fun obj(): Obj {
            pos++
            val members = mutableListOf<Pair<Str, Value>>()
            while (true) {
                skip()
                if (text.getOrNull(pos) == '}') {
                    pos++
                    return Obj(members)
                }
                val key = string()
                skip()
                require(text.getOrNull(pos) == ':')
                pos++
                members += key to parseValue()
                skip()
                when (text.getOrNull(pos)) {
                    ',' -> pos++
                    '}' -> {}
                    else -> error("bad object at $pos")
                }
            }
        }

        private fun array(): Value {
            pos++
            while (true) {
                skip()
                if (text.getOrNull(pos) == ']') {
                    pos++
                    return Other
                }
                parseValue()
                skip()
                when (text.getOrNull(pos)) {
                    ',' -> pos++
                    ']' -> {}
                    else -> error("bad array at $pos")
                }
            }
        }

        private fun string(): Str {
            require(text.getOrNull(pos) == '"')
            pos++
            val start = pos
            val sb = StringBuilder()
            while (pos < text.length && text[pos] != '"') {
                if (text[pos] == '\\') {
                    pos++
                    when (val e = text.getOrNull(pos)) {
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        'u' -> {
                            sb.append(text.substring(pos + 1, pos + 5).toInt(16).toChar())
                            pos += 4
                        }
                        null -> error("unterminated string")
                        else -> sb.append(e)
                    }
                } else {
                    sb.append(text[pos])
                }
                pos++
            }
            require(pos < text.length)
            val raw = text.substring(start, pos)
            pos++
            return Str(sb.toString(), raw, start)
        }
    }
}
