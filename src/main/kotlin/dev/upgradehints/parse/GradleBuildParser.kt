package dev.upgradehints.parse

import dev.upgradehints.model.Coordinate
import dev.upgradehints.model.Declaration
import dev.upgradehints.model.Span

/**
 * Finds literal dependency and plugin versions in `build.gradle` and `build.gradle.kts`:
 *
 * ```
 * implementation("g:a:1.0")            implementation 'g:a:1.0'
 * implementation(group = "g", name = "a", version = "1.0")
 * id("x.y") version "1.0"              id 'x.y' version '1.0'
 * kotlin("jvm") version "2.0.0"
 * ```
 *
 * Versions held in variables or computed in code are left alone: a build script is a program, and
 * only literals can be read and rewritten safely.
 */
object GradleBuildParser : DependencyParser {
    private const val Q = "[\"']"
    private const val NAME = "[A-Za-z0-9_.\\-]+"
    private const val VER = "[A-Za-z0-9_.\\-]+"

    private val BLOCK_COMMENT = Regex("/\\*[\\s\\S]*?\\*/")
    private val LINE_COMMENT = Regex("(^|\\s)//[^\\n]*")

    private val GAV = Regex("$Q($NAME):($NAME):($VER)(?::$NAME)?(?:@\\w+)?$Q")
    private val NAMED = Regex(
        "group\\s*[:=]\\s*$Q($NAME)$Q\\s*,\\s*name\\s*[:=]\\s*$Q($NAME)$Q\\s*,\\s*version\\s*[:=]\\s*$Q($VER)$Q",
    )
    private val PLUGIN = Regex("\\bid\\s*\\(?\\s*$Q($NAME)$Q\\s*\\)?\\s*version\\s*\\(?\\s*$Q($VER)$Q")
    private val KOTLIN_PLUGIN = Regex("\\bkotlin\\s*\\(\\s*\"($NAME)\"\\s*\\)\\s*version\\s*\\(?\\s*\"($VER)\"")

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
        return collector.build()
    }

    private fun versionAt(m: MatchResult, group: Int): VersionText {
        val g = m.groups[group]!!
        return VersionText(g.value, Span(g.range.first, g.range.last + 1))
    }

    private fun blank(text: String, regex: Regex): String =
        regex.replace(text) { m -> m.value.map { if (it == '\n' || it == '\r') it else ' ' }.joinToString("") }
}
