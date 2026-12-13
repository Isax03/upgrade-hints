package dev.upgradehints.version

import dev.upgradehints.model.Ecosystem
import dev.upgradehints.model.UpdateType
import org.apache.maven.artifact.versioning.ComparableVersion

/** The best upgrade per kind. A field is null when there is no such upgrade. */
data class Upgrades(
    val major: String? = null,
    val minor: String? = null,
    val patch: String? = null,
    val prerelease: String? = null,
    /** False when the version in the file is not among the published ones. */
    val currentExists: Boolean = true,
) {
    operator fun get(type: UpdateType): String? = when (type) {
        UpdateType.MAJOR -> major
        UpdateType.MINOR -> minor
        UpdateType.PATCH -> patch
        UpdateType.PRERELEASE -> prerelease
    }

    /** The most significant upgrade, the one shown in the editor. */
    val best: Pair<UpdateType, String>?
        get() = UpdateType.entries.firstNotNullOfOrNull { type -> this[type]?.let { type to it } }

    val isEmpty: Boolean get() = best == null
}

/** How versions of one ecosystem are read and ordered. */
interface VersionScheme {
    /** True for a version we can reason about, not a range or a dynamic version. */
    fun isPlain(version: String): Boolean
    fun isPrerelease(version: String): Boolean
    fun compare(a: String, b: String): Int

    /** The numbers before the first qualifier: `1.2.3-jre` gives [1, 2, 3]. */
    fun numbers(version: String): List<Long>

    /** A variant marker that candidates must share (Guava's `-jre`), or null. */
    fun flavor(version: String): String? = null

    fun classify(current: String, candidate: String): UpdateType {
        if (isPrerelease(candidate)) return UpdateType.PRERELEASE
        val cur = numbers(current)
        val cand = numbers(candidate)
        return when {
            cur.getOrNull(0) != cand.getOrNull(0) -> UpdateType.MAJOR
            cur.getOrNull(1) != cand.getOrNull(1) -> UpdateType.MINOR
            else -> UpdateType.PATCH
        }
    }

    /**
     * Some artifacts once published a date as their version (commons-io `20030203.000550`). Those sort
     * above every real release, so they are skipped unless the current version looks like one too.
     */
    fun looksLikeDate(version: String) = (numbers(version).firstOrNull() ?: 0) >= 19_000_000

    fun computeUpgrades(current: String, available: Collection<String>): Upgrades {
        val currentFlavor = flavor(current)
        val currentIsDate = looksLikeDate(current)

        val newer = available
            .asSequence()
            .distinct()
            .filter { isPlain(it) }
            .filter { flavor(it) == currentFlavor }
            .filter { currentIsDate || !looksLikeDate(it) }
            .filter { compare(it, current) > 0 }
            .toList()

        val stable = newer.filterNot { isPrerelease(it) }
        fun maxOf(list: List<String>) = list.maxWithOrNull { a, b -> compare(a, b) }

        val major = maxOf(stable.filter { classify(current, it) == UpdateType.MAJOR })
        val minor = maxOf(stable.filter { classify(current, it) == UpdateType.MINOR })
        val patch = maxOf(stable.filter { classify(current, it) == UpdateType.PATCH })

        // Prereleases are proposed only to someone already on one, and only when newer than any release.
        val prerelease = if (isPrerelease(current)) {
            val bestStable = maxOf(stable)
            maxOf(newer.filter { isPrerelease(it) && (bestStable == null || compare(it, bestStable) > 0) })
        } else {
            null
        }

        return Upgrades(
            major = major,
            minor = minor,
            patch = patch,
            prerelease = prerelease,
            currentExists = available.contains(current),
        )
    }

    companion object {
        fun of(ecosystem: Ecosystem): VersionScheme = when (ecosystem) {
            Ecosystem.MAVEN -> Versions
            Ecosystem.NPM -> SemVer
        }
    }
}

/** Maven and Gradle versions, ordered as Maven orders them. */
object Versions : VersionScheme {
    private val PRERELEASE = Regex(
        "(?i)(?:^|[.\\-_+])" +
            "(?:alpha|a|beta|b|rc|cr|m|milestone|pre|preview|ea|eap|dev|snapshot|nightly|incubating)" +
            "(?:[.\\-_]?\\d+)*(?:$|[.\\-_+])",
    )
    private val LEADING_NUMBERS = Regex("^\\d+(?:\\.\\d+)*")
    private val FLAVOR = Regex("[.\\-]([A-Za-z]+)$")
    private val NEUTRAL_FLAVORS = setOf("release", "final", "ga")
    private val PLAIN = Regex("^[A-Za-z0-9][A-Za-z0-9._\\-]*$")

    /** No ranges, dynamic versions (`1.+`, `latest.release`), interpolation or rich-version syntax. */
    override fun isPlain(version: String): Boolean =
        PLAIN.matches(version) && !version.startsWith("latest.", ignoreCase = true)

    override fun isPrerelease(version: String): Boolean = PRERELEASE.containsMatchIn(version)

    override fun compare(a: String, b: String): Int = ComparableVersion(a).compareTo(ComparableVersion(b))

    override fun numbers(version: String): List<Long> =
        LEADING_NUMBERS.find(version)?.value?.split('.')?.map { it.toLongOrNull() ?: Long.MAX_VALUE }.orEmpty()

    /**
     * A trailing word that marks a variant of the same release line rather than its maturity, such as
     * Guava's `-jre` and `-android`. Candidates must share it, so `-jre` is never upgraded to `-android`.
     */
    override fun flavor(version: String): String? {
        if (isPrerelease(version)) return null
        val word = FLAVOR.find(version)?.groupValues?.get(1)?.lowercase() ?: return null
        return word.takeUnless { it in NEUTRAL_FLAVORS }
    }
}
