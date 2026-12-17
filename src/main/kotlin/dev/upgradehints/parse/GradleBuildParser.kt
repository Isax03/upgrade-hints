package dev.upgradehints.parse

import dev.upgradehints.model.Coordinate
import dev.upgradehints.model.Declaration
import dev.upgradehints.model.Span

/**
 * Finds dependency and plugin versions in `build.gradle` and `build.gradle.kts`:
 *
 * ```
 * implementation("g:a:1.0")            implementation 'g:a:1.0'
 * implementation(group = "g", name = "a", version = "1.0")
 * id("x.y") version "1.0"              id 'x.y' version '1.0'
 * kotlin("jvm") version "2.0.0"
 * ```
 *
 * and versions held in a variable defined with a literal in the same file, which are shown where the
 * variable is defined:
 *
 * ```
 * val ktor = "2.3.0"                   def ktor = '2.3.0'
 * val ktor by extra("2.3.0")           ext.ktor = '2.3.0'
 * extra["ktor"] = "2.3.0"              ext { ktor = '2.3.0' }
 *
 * implementation("io.ktor:ktor-client:$ktor")
 * implementation("io.ktor:ktor-client:${ktor}")
 * implementation(group = "io.ktor", name = "ktor-client", version = ktor)
 * ```
 *
 * Versions computed in code, or read from other files, are left alone: a build script is a program,
 * and only literals can be read and rewritten safely.
 */
object GradleBuildParser : DependencyParser {
    private const val Q = "[\"']"
    private const val NAME = "[A-Za-z0-9_.\\-]+"
    private const val VER = "[A-Za-z0-9_.\\-]+"
    private const val ID = "[A-Za-z_][A-Za-z0-9_]*"
    private const val DOLLAR = "\\$"

    private val BLOCK_COMMENT = Regex("/\\*[\\s\\S]*?\\*/")
    private val LINE_COMMENT = Regex("(^|\\s)//[^\\n]*")

    private val GAV = Regex("$Q($NAME):($NAME):($VER)(?::$NAME)?(?:@\\w+)?$Q")
    private val NAMED = Regex(
        "group\\s*[:=]\\s*$Q($NAME)$Q\\s*,\\s*name\\s*[:=]\\s*$Q($NAME)$Q\\s*,\\s*version\\s*[:=]\\s*$Q($VER)$Q",
    )
    private val PLUGIN = Regex("\\bid\\s*\\(?\\s*$Q($NAME)$Q\\s*\\)?\\s*version\\s*\\(?\\s*$Q($VER)$Q")
    private val KOTLIN_PLUGIN = Regex("\\bkotlin\\s*\\(\\s*\"($NAME)\"\\s*\\)\\s*version\\s*\\(?\\s*\"($VER)\"")

    /**
     * A reference to a variable inside a double-quoted string (single quotes do not interpolate in Groovy):
     * `$v`, `${v}`, `${rootProject.ext.v}`, `${project.extra["v"]}`. The name is the first non-empty group.
     */
    private const val OWNER = "(?:(?:rootProject|project)\\.)?"
    private const val TEMPLATE = "$DOLLAR(?:($ID)|\\{\\s*$OWNER(?:(?:ext|extra)\\.)?($ID)\\s*}" +
        "|\\{\\s*$OWNER(?:ext|extra)\\[\\s*\"($ID)\"\\s*]\\s*})"

    /** A variable used as a version expression: bare (`version = v`) or as a whole string (`version = "$v"`). */
    private const val VALUE = "(?:\"$TEMPLATE\"|$OWNER(?:(?:ext|extra)\\.)?($ID)\\b(?!\\s*[.(\\[\"']))"

    private val GAV_REF = Regex("\"($NAME):($NAME):$TEMPLATE(?::$NAME)?(?:@\\w+)?\"")
    private val NAMED_REF = Regex(
        "group\\s*[:=]\\s*$Q($NAME)$Q\\s*,\\s*name\\s*[:=]\\s*$Q($NAME)$Q\\s*,\\s*version\\s*[:=]\\s*$VALUE",
    )

    /** Where a variable gets its value; group 1 is the name and group 2 the literal. */
    private val DEFINITIONS = listOf(
        // val v = "1.0", const val v: String = "1.0", var v = "1.0", def v = '1.0', String v = '1.0'
        Regex("\\b(?:val|var|def|String)\\s+($ID)\\s*(?::\\s*String\\s*)?=\\s*$Q($VER)$Q"),
        // val v by extra("1.0"), val v: String by extra("1.0")
        Regex("\\bval\\s+($ID)\\s*(?::\\s*String\\s*)?by\\s+extra\\s*\\(\\s*\"($VER)\"\\s*\\)"),
        // ext.v = '1.0', project.ext.v = '1.0'
        Regex("\\b${OWNER}ext\\.($ID)\\s*=\\s*$Q($VER)$Q"),
        // ext["v"] = '1.0', extra["v"] = "1.0"
        Regex("\\b$OWNER(?:ext|extra)\\s*\\[\\s*$Q($ID)$Q\\s*]\\s*=\\s*$Q($VER)$Q"),
        // ext.set("v", "1.0"), extra.set("v", "1.0")
        Regex("\\b$OWNER(?:ext|extra)\\.set\\s*\\(\\s*$Q($ID)$Q\\s*,\\s*$Q($VER)$Q\\s*\\)"),
    )

    /** `ext {` or `extra.apply {`: inside, `v = '1.0'` and `set("v", "1.0")` define variables. */
    private val EXT_BLOCK = Regex("\\b$OWNER(?:ext|extra(?:\\.apply)?)\\s*\\{")
    private val BLOCK_ASSIGNMENT = Regex("(?<![\\w.])($ID)\\s*=\\s*$Q($VER)$Q")
    private val BLOCK_SET = Regex("(?<![\\w.])set\\s*\\(\\s*$Q($ID)$Q\\s*,\\s*$Q($VER)$Q\\s*\\)")

    override fun parse(text: String): List<Declaration> {
        val clean = blank(blank(text, BLOCK_COMMENT), LINE_COMMENT)
        val collector = DeclarationCollector()

        GAV.findAll(clean).forEach { m ->
            collector.direct(Coordinate(m.groupValues[1], m.groupValues[2]), versionAt(m, 3))
        }
        NAMED.findAll(clean).forEach { m ->
            collector.direct(Coordinate(m.groupValues[1], m.groupValues[2]), versionAt(m, 3))
        }
        PLUGIN.findAll(clean).forEach { m ->
            collector.direct(Coordinate.gradlePlugin(m.groupValues[1]), versionAt(m, 2))
        }
        KOTLIN_PLUGIN.findAll(clean).forEach { m ->
            collector.direct(Coordinate.gradlePlugin("org.jetbrains.kotlin.${m.groupValues[1]}"), versionAt(m, 2))
        }

        // The same name can be defined more than once (in two `subprojects { }` blocks, say): each use goes to
        // the nearest definition above it, as a script runs top to bottom, or to the first one if none is above.
        val definitions = HashMap<String, MutableList<VersionText>>()
        fun define(name: String, version: VersionText) {
            definitions.getOrPut(name) { mutableListOf() } += version
        }
        for (regex in DEFINITIONS) {
            regex.findAll(clean).forEach { m -> define(m.groupValues[1], versionAt(m, 2)) }
        }
        EXT_BLOCK.findAll(clean).forEach { m ->
            val bodyStart = m.range.last + 1
            val bodyEnd = closingBrace(clean, m.range.last) ?: return@forEach
            val body = clean.substring(bodyStart, bodyEnd)
            for (regex in listOf(BLOCK_ASSIGNMENT, BLOCK_SET)) {
                regex.findAll(body).forEach { a -> define(a.groupValues[1], versionAt(a, 2, bodyStart)) }
            }
        }
        for ((name, versions) in definitions) {
            for (version in versions) collector.defineShared(name, version, key(name, version))
        }

        fun use(m: MatchResult) {
            val (name, span) = firstName(m, 3)
            val candidates = definitions[name]?.sortedBy { it.span.start } ?: return
            val definition = candidates.lastOrNull { it.span.start < span.start } ?: candidates.first()
            collector.useShared(key(name, definition), Coordinate(m.groupValues[1], m.groupValues[2]), span)
        }
        GAV_REF.findAll(clean).forEach(::use)
        NAMED_REF.findAll(clean).forEach(::use)
        return collector.build()
    }

    private fun key(name: String, definition: VersionText) = "$name@${definition.span.start}"

    /**
     * The first non-empty group from [from] on, with where it is: the alternatives of [TEMPLATE] and [VALUE]
     * each capture the name.
     */
    private fun firstName(m: MatchResult, from: Int): Pair<String, Span> {
        val g = (from until m.groups.size).firstNotNullOf { i -> m.groups[i]?.takeIf { it.value.isNotEmpty() } }
        return g.value to Span(g.range.first, g.range.last + 1)
    }

    /** The index of the brace that closes the one at [open], or null if the text ends first. */
    private fun closingBrace(text: String, open: Int): Int? {
        var depth = 0
        for (i in open until text.length) {
            when (text[i]) {
                '{' -> depth++
                '}' -> if (--depth == 0) return i
            }
        }
        return null
    }

    private fun versionAt(m: MatchResult, group: Int, offset: Int = 0): VersionText {
        val g = m.groups[group]!!
        return VersionText(g.value, Span(offset + g.range.first, offset + g.range.last + 1))
    }

    private fun blank(text: String, regex: Regex): String =
        regex.replace(text) { m -> m.value.map { if (it == '\n' || it == '\r') it else ' ' }.joinToString("") }
}
