package dev.upgradehints.version

/**
 * npm versions: semantic versioning 2.0. Any `-suffix` makes a prerelease (`1.0.0-rc.1`, `2.0.0-next.3`),
 * and prereleases are ordered identifier by identifier, numbers below words. Build metadata is ignored.
 */
object SemVer : VersionScheme {
    private val SEMVER = Regex("^v?(0|[1-9]\\d*)\\.(0|[1-9]\\d*)\\.(0|[1-9]\\d*)(?:-([0-9A-Za-z.\\-]+))?(?:\\+[0-9A-Za-z.\\-]+)?$")

    private data class Parsed(val major: Long, val minor: Long, val patch: Long, val pre: List<String>)

    private fun parse(version: String): Parsed? {
        val m = SEMVER.matchEntire(version) ?: return null
        val pre = m.groupValues[4].takeIf { it.isNotEmpty() }?.split('.').orEmpty()
        return Parsed(m.groupValues[1].toLong(), m.groupValues[2].toLong(), m.groupValues[3].toLong(), pre)
    }

    override fun isPlain(version: String): Boolean = parse(version) != null

    override fun isPrerelease(version: String): Boolean = parse(version)?.pre?.isNotEmpty() ?: false

    override fun numbers(version: String): List<Long> = parse(version)?.let { listOf(it.major, it.minor, it.patch) }.orEmpty()

    override fun compare(a: String, b: String): Int {
        val x = parse(a) ?: return Versions.compare(a, b)
        val y = parse(b) ?: return Versions.compare(a, b)
        compareValues(x.major, y.major).takeIf { it != 0 }?.let { return it }
        compareValues(x.minor, y.minor).takeIf { it != 0 }?.let { return it }
        compareValues(x.patch, y.patch).takeIf { it != 0 }?.let { return it }
        // A release sorts above its prereleases.
        if (x.pre.isEmpty() && y.pre.isEmpty()) return 0
        if (x.pre.isEmpty()) return 1
        if (y.pre.isEmpty()) return -1
        for (i in 0 until minOf(x.pre.size, y.pre.size)) {
            val p = x.pre[i]
            val q = y.pre[i]
            val pn = p.toLongOrNull()
            val qn = q.toLongOrNull()
            val c = when {
                pn != null && qn != null -> compareValues(pn, qn)
                pn != null -> -1
                qn != null -> 1
                else -> p.compareTo(q)
            }
            if (c != 0) return c
        }
        return compareValues(x.pre.size, y.pre.size)
    }

    /** Never date-like: npm packages with huge majors (`20250101.0.0`) are real releases. */
    override fun looksLikeDate(version: String) = false
}
