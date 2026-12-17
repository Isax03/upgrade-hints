package dev.upgradehints.parse

import dev.upgradehints.model.Coordinate
import dev.upgradehints.model.Declaration
import dev.upgradehints.model.Span

/**
 * Parses a Maven `pom.xml`: `<dependency>`, `<plugin>`, `<extension>` and `<parent>` blocks, with
 * versions written inline or as a `${property}` defined in the same file's `<properties>`.
 *
 * Works on the text with offsets kept intact: comments and CDATA are blanked out first, and the
 * parts of a block that hold other coordinates (exclusions, a plugin's own dependencies and
 * configuration) are blanked before reading the block's own groupId, artifactId and version.
 */
object PomParser : DependencyParser {
    private const val DEFAULT_PLUGIN_GROUP = "org.apache.maven.plugins"

    private val COMMENT = Regex("<!--[\\s\\S]*?-->")
    private val CDATA = Regex("<!\\[CDATA\\[[\\s\\S]*?]]>")
    private val PROPERTIES = Regex("<properties>([\\s\\S]*?)</properties>")
    private val PROPERTY = Regex("<([A-Za-z_][\\w.\\-]*)>\\s*([^<]*?)\\s*</\\1>")
    private val PROPERTY_REF = Regex("^\\$\\{([^}]+)}$")
    private val NESTED = listOf("exclusions", "dependencies", "configuration", "executions", "reporting")
        .map { Regex("<$it>[\\s\\S]*?</$it>") }

    private fun block(tag: String) = Regex("<$tag>([\\s\\S]*?)</$tag>")
    private fun field(tag: String) = Regex("<$tag>\\s*([^<]*?)\\s*</$tag>")

    private val BLOCKS = listOf("dependency", "plugin", "extension", "parent").associateWith { block(it) }
    private val GROUP = field("groupId")
    private val ARTIFACT = field("artifactId")
    private val VERSION = field("version")

    override fun parse(text: String): List<Declaration> {
        val clean = blank(blank(text, COMMENT), CDATA)
        val collector = DeclarationCollector()

        PROPERTIES.findAll(clean).forEach { props ->
            val body = props.groups[1]!!
            PROPERTY.findAll(body.value).forEach { p ->
                val value = p.groups[2]!!
                if (value.value.isNotEmpty()) {
                    val start = body.range.first + value.range.first
                    collector.defineShared(p.groupValues[1], VersionText(value.value, Span(start, start + value.value.length)))
                }
            }
        }

        for ((tag, regex) in BLOCKS) {
            regex.findAll(clean).forEach { match ->
                val body = match.groups[1]!!
                // A plugin's nested <dependencies> are matched as dependency blocks of their own; here they
                // are only noise that would hide the plugin's own coordinates.
                val own = NESTED.fold(body.value) { acc, r -> blank(acc, r) }
                val artifact = ARTIFACT.find(own)?.groupValues?.get(1) ?: return@forEach
                val group = GROUP.find(own)?.groupValues?.get(1)
                    ?: if (tag == "plugin") DEFAULT_PLUGIN_GROUP else return@forEach
                val versionMatch = VERSION.find(own)?.groups?.get(1) ?: return@forEach
                if (versionMatch.value.isEmpty()) return@forEach
                val coordinate = Coordinate(group, artifact)

                val ref = PROPERTY_REF.find(versionMatch.value)?.groupValues?.get(1)
                val start = body.range.first + versionMatch.range.first
                if (ref != null) {
                    collector.useShared(ref, coordinate, Span(start, start + versionMatch.value.length))
                } else {
                    collector.direct(coordinate, VersionText(versionMatch.value, Span(start, start + versionMatch.value.length)))
                }
            }
        }
        return collector.build()
    }

    /** Replaces every match with spaces of the same length, keeping newlines, so offsets stay valid. */
    private fun blank(text: String, regex: Regex): String =
        regex.replace(text) { m -> m.value.map { if (it == '\n' || it == '\r') it else ' ' }.joinToString("") }
}
