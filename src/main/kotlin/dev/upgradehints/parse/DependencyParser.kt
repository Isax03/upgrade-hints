package dev.upgradehints.parse

import dev.upgradehints.model.Coordinate
import dev.upgradehints.model.Declaration
import dev.upgradehints.model.Span
import dev.upgradehints.model.Usage
import dev.upgradehints.version.Versions

/** Finds the upgradable versions in the text of one kind of dependency file. Pure text, no PSI. */
interface DependencyParser {
    fun parse(text: String): List<Declaration>
}

object DependencyFiles {
    fun parserFor(fileName: String): DependencyParser? = when {
        fileName == "pom.xml" -> PomParser
        fileName == "package.json" -> PackageJsonParser
        fileName.endsWith(".versions.toml") -> TomlCatalogParser
        fileName.endsWith(".gradle") || fileName.endsWith(".gradle.kts") -> GradleBuildParser
        else -> null
    }

    fun isDependencyFile(fileName: String) = parserFor(fileName) != null
}

/** A version value found in a file: its text and where that text sits. */
internal data class VersionText(val text: String, val span: Span)

/**
 * Collects direct versions and versions shared by name (catalog `version.ref`, pom `${property}`),
 * then turns them into declarations.
 */
internal class DeclarationCollector {
    private val direct = mutableListOf<Declaration>()
    private val shared = LinkedHashMap<String, VersionText>()
    private val names = HashMap<String, String>()
    private val users = LinkedHashMap<String, MutableList<Coordinate>>()
    private val usages = LinkedHashMap<String, MutableList<Usage>>()

    fun direct(coordinate: Coordinate, version: VersionText?) {
        if (version == null || !Versions.isPlain(version.text)) return
        direct += Declaration(listOf(coordinate), version.text, version.span, coordinate.toString())
    }

    /** [key] tells apart versions that share a [name], such as two Gradle variables in different blocks. */
    fun defineShared(name: String, version: VersionText, key: String = name) {
        if (shared.putIfAbsent(key, version) == null) names[key] = name
    }

    /**
     * [name] is the key given to [defineShared]. [span] is where the name is written, so that the artifact's
     * line can show the shared version too.
     */
    fun useShared(name: String, coordinate: Coordinate, span: Span? = null) {
        users.getOrPut(name) { mutableListOf() }.add(coordinate)
        if (span != null) usages.getOrPut(name) { mutableListOf() }.add(Usage(coordinate, span))
    }

    fun build(): List<Declaration> {
        val sharedDeclarations = shared.mapNotNull { (key, version) ->
            val name = names.getValue(key)
            val coordinates = users[key]?.distinct().orEmpty()
            if (coordinates.isEmpty() || !Versions.isPlain(version.text)) return@mapNotNull null
            val label = if (coordinates.size == 1) coordinates.single().toString() else "'$name'"
            Declaration(coordinates, version.text, version.span, label, name, usages[key].orEmpty())
        }
        return (direct + sharedDeclarations).sortedBy { it.versionSpan.start }
    }
}
