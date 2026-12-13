package dev.upgradehints.parse

import dev.upgradehints.model.Coordinate
import dev.upgradehints.model.Declaration
import dev.upgradehints.model.Span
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
    private val users = LinkedHashMap<String, MutableList<Coordinate>>()

    fun direct(coordinate: Coordinate, version: VersionText?) {
        if (version == null || !Versions.isPlain(version.text)) return
        direct += Declaration(listOf(coordinate), version.text, version.span, coordinate.toString())
    }

    fun defineShared(name: String, version: VersionText) {
        shared.putIfAbsent(name, version)
    }

    fun useShared(name: String, coordinate: Coordinate) {
        users.getOrPut(name) { mutableListOf() }.add(coordinate)
    }

    fun build(): List<Declaration> {
        val sharedDeclarations = shared.mapNotNull { (name, version) ->
            val coordinates = users[name]?.distinct().orEmpty()
            if (coordinates.isEmpty() || !Versions.isPlain(version.text)) return@mapNotNull null
            val label = if (coordinates.size == 1) coordinates.single().toString() else "'$name'"
            Declaration(coordinates, version.text, version.span, label)
        }
        return (direct + sharedDeclarations).sortedBy { it.versionSpan.start }
    }
}
