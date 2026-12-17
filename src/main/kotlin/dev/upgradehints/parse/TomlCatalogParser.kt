package dev.upgradehints.parse

import dev.upgradehints.model.Coordinate
import dev.upgradehints.model.Declaration
import dev.upgradehints.model.Span

/**
 * Parses a Gradle version catalog (`libs.versions.toml`).
 *
 * TOML inline tables cannot span lines, so every entry of `[versions]`, `[libraries]` and
 * `[plugins]` sits on one line. That lets a line-based reader handle the whole format:
 *
 * ```
 * [versions]
 * kotlin = "2.0.0"
 * [libraries]
 * a = "g:a:1.0"
 * b = { module = "g:b", version = "1.0" }
 * c = { group = "g", name = "c", version.ref = "kotlin" }
 * d = { module = "g:d", version = { strictly = "1.0" } }
 * [plugins]
 * e = { id = "x.y", version.ref = "kotlin" }
 * f = "x.y:1.0"
 * ```
 */
object TomlCatalogParser : DependencyParser {

    override fun parse(text: String): List<Declaration> {
        val collector = DeclarationCollector()
        var section: String? = null
        var lineStart = 0
        while (lineStart <= text.length) {
            val lineEnd = text.indexOf('\n', lineStart).let { if (it < 0) text.length else it }
            val line = text.substring(lineStart, lineEnd)
            val trimmed = line.trim()
            if (trimmed.startsWith("[")) {
                section = trimmed.removePrefix("[").substringBefore(']').trim()
            } else if (section != null && trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                parseEntry(line, lineStart)?.let { (key, value) -> handle(section, key, value, collector) }
            }
            lineStart = lineEnd + 1
        }
        return collector.build()
    }

    private fun handle(section: String, key: String, value: Value, collector: DeclarationCollector) {
        when (section) {
            "versions" -> {
                val version = when (value) {
                    is Value.Str -> value.text
                    is Value.Table -> value.fields["require"] ?: value.fields["strictly"] ?: value.fields["prefer"]
                }
                if (version != null) collector.defineShared(key, version)
            }

            "libraries" -> when (value) {
                is Value.Str -> {
                    val parts = value.text.text.split(':')
                    if (parts.size == 3) {
                        val versionStart = value.text.span.start + parts[0].length + parts[1].length + 2
                        collector.direct(
                            Coordinate(parts[0], parts[1]),
                            VersionText(parts[2], Span(versionStart, value.text.span.end)),
                        )
                    }
                }

                is Value.Table -> {
                    val f = value.fields
                    val coordinate = f["module"]?.text?.split(':')?.takeIf { it.size == 2 }
                        ?.let { Coordinate(it[0], it[1]) }
                        ?: run {
                            val group = f["group"]?.text ?: return
                            val name = f["name"]?.text ?: return
                            Coordinate(group, name)
                        }
                    versionOf(f, coordinate, collector)
                }
            }

            "plugins" -> when (value) {
                is Value.Str -> {
                    val id = value.text.text.substringBefore(':')
                    val version = value.text.text.substringAfter(':', "")
                    if (version.isNotEmpty()) {
                        val versionStart = value.text.span.start + id.length + 1
                        collector.direct(
                            Coordinate.gradlePlugin(id),
                            VersionText(version, Span(versionStart, value.text.span.end)),
                        )
                    }
                }

                is Value.Table -> {
                    val id = value.fields["id"]?.text ?: return
                    versionOf(value.fields, Coordinate.gradlePlugin(id), collector)
                }
            }
        }
    }

    private fun versionOf(fields: Map<String, VersionText>, coordinate: Coordinate, collector: DeclarationCollector) {
        val ref = fields["version.ref"]
        if (ref != null) {
            collector.useShared(ref.text, coordinate, ref.span)
            return
        }
        val version = fields["version"]
            ?: fields["version.require"]
            ?: fields["version.strictly"]
            ?: fields["version.prefer"]
        collector.direct(coordinate, version)
    }

    // --- A small reader for one `key = value` line -------------------------------------------------

    private sealed interface Value {
        data class Str(val text: VersionText) : Value

        /** An inline table, flattened: `version = { ref = "x" }` and `version.ref = "x"` both give "version.ref". */
        data class Table(val fields: Map<String, VersionText>) : Value
    }

    private class Reader(val line: String, val offset: Int) {
        var pos = 0

        fun skipSpace() {
            while (pos < line.length && (line[pos] == ' ' || line[pos] == '\t' || line[pos] == '\r')) pos++
        }

        fun peek(): Char? = line.getOrNull(pos)

        fun key(): String? {
            val parts = mutableListOf<String>()
            while (true) {
                skipSpace()
                val part = when (peek()) {
                    '"', '\'' -> string()?.text
                    else -> {
                        val start = pos
                        while (pos < line.length && (line[pos].isLetterOrDigit() || line[pos] == '_' || line[pos] == '-')) pos++
                        line.substring(start, pos).takeIf { it.isNotEmpty() }
                    }
                } ?: return null
                parts += part
                skipSpace()
                if (peek() == '.') pos++ else break
            }
            return parts.joinToString(".")
        }

        fun string(): VersionText? {
            val quote = peek() ?: return null
            if (quote != '"' && quote != '\'') return null
            pos++
            val start = pos
            while (pos < line.length && line[pos] != quote) {
                if (quote == '"' && line[pos] == '\\') pos++
                pos++
            }
            if (pos >= line.length) return null
            val text = line.substring(start, pos)
            pos++
            return VersionText(text, Span(offset + start, offset + start + text.length))
        }

        fun value(prefix: String, into: MutableMap<String, VersionText>): Boolean {
            skipSpace()
            return when (peek()) {
                '"', '\'' -> {
                    val s = string() ?: return false
                    into[prefix] = s
                    true
                }

                '{' -> {
                    pos++
                    while (true) {
                        skipSpace()
                        if (peek() == '}') {
                            pos++
                            return true
                        }
                        val k = key() ?: return false
                        skipSpace()
                        if (peek() != '=') return false
                        pos++
                        if (!value(if (prefix.isEmpty()) k else "$prefix.$k", into)) return false
                        skipSpace()
                        when (peek()) {
                            ',' -> pos++
                            '}' -> {}
                            else -> return false
                        }
                    }
                    @Suppress("UNREACHABLE_CODE")
                    false
                }

                else -> {
                    // Numbers, booleans, arrays: not something we care about. Skip to the next separator.
                    while (pos < line.length && line[pos] != ',' && line[pos] != '}') pos++
                    true
                }
            }
        }
    }

    private fun parseEntry(line: String, offset: Int): Pair<String, Value>? {
        val reader = Reader(line, offset)
        val key = reader.key() ?: return null
        reader.skipSpace()
        if (reader.peek() != '=') return null
        reader.pos++
        reader.skipSpace()
        return if (reader.peek() == '{') {
            val fields = LinkedHashMap<String, VersionText>()
            if (!reader.value("", fields)) return null
            key to Value.Table(fields)
        } else {
            val s = reader.string() ?: return null
            key to Value.Str(s)
        }
    }
}
