package dev.upgradehints.model

/** A Maven artifact. Gradle plugins are mapped to their marker artifact `id:id.gradle.plugin`. */
data class Coordinate(val group: String, val artifact: String) {
    override fun toString() = "$group:$artifact"

    val isGradlePluginMarker: Boolean get() = artifact == "$group.gradle.plugin"

    companion object {
        fun gradlePlugin(id: String) = Coordinate(id, "$id.gradle.plugin")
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
)

enum class UpdateType(val label: String) {
    MAJOR("major"),
    MINOR("minor"),
    PATCH("patch"),
    PRERELEASE("prerelease"),
}
