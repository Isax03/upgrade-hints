package dev.upgradehints.model

import dev.upgradehints.UpgradeHintsBundle
enum class Ecosystem { MAVEN, NPM }

/**
 * A package. For Maven, an artifact; Gradle plugins are mapped to their marker artifact
 * `id:id.gradle.plugin`. For npm, [artifact] is the package name (with its scope) and [group] is empty.
 */
data class Coordinate(val group: String, val artifact: String, val ecosystem: Ecosystem = Ecosystem.MAVEN) {
    override fun toString() = if (ecosystem == Ecosystem.NPM) artifact else "$group:$artifact"

    val isGradlePluginMarker: Boolean get() = ecosystem == Ecosystem.MAVEN && artifact == "$group.gradle.plugin"

    /** The npm scope, such as `@babel`, or null. */
    val npmScope: String? get() = if (ecosystem == Ecosystem.NPM && artifact.startsWith("@")) artifact.substringBefore('/') else null

    companion object {
        fun gradlePlugin(id: String) = Coordinate(id, "$id.gradle.plugin")
        fun npm(name: String) = Coordinate("", name, Ecosystem.NPM)
    }
}

/** A half-open character range [start, end) in a document. */
data class Span(val start: Int, val end: Int) {
    init {
        require(start in 0..end) { "invalid span $start..$end" }
    }
}

/**
 * One version string in a dependency file that can be upgraded.
 *
 * Usually one artifact owns the version. When a version is shared (a `[versions]` entry in a
 * version catalog, or a `${property}` in a pom) every artifact that uses it is listed, and only
 * versions that all of them publish are proposed.
 */
data class Declaration(
    val coordinates: List<Coordinate>,
    val version: String,
    val versionSpan: Span,
    /** Human readable name: the coordinate, or the name of the shared version. */
    val label: String,
    /** For a shared version: its name. */
    val sharedName: String? = null,
    /** For a shared version: where each artifact refers to it, when the file says so. */
    val usages: List<Usage> = emptyList(),
)

/** An artifact that takes a shared version by name, and the place of that reference. */
data class Usage(val coordinate: Coordinate, val span: Span)

enum class UpdateType(val label: String) {
    MAJOR("major"),
    MINOR("minor"),
    PATCH("patch"),
    PRERELEASE("prerelease"),
    ;

    /** The label in the user's language. */
    val displayName: String get() = UpgradeHintsBundle.message("upgrade.type.$label")
}
