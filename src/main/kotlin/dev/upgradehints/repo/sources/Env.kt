package dev.upgradehints.repo.sources

import java.nio.file.Files
import java.nio.file.Path

/** The outside world a build sees: home folder, environment variables and files. Replaceable in tests. */
class Env(
    val home: Path,
    val vars: Map<String, String>,
    private val reader: (Path) -> String? = ::readIfExists,
) {
    fun read(path: Path): String? = reader(path)

    fun exists(path: Path): Boolean = read(path) != null

    /** `${NAME}`, `${env.NAME}` and `${NAME?}` replaced by environment variables; null if one is missing. */
    fun expandEnv(value: String, extra: (String) -> String? = { null }): String? {
        var missing = false
        val result = PLACEHOLDER.replace(value) { m ->
            val name = m.groupValues[1].removeSuffix("?")
            val resolved = extra(name) ?: vars[name.removePrefix("env.")] ?: vars[name]
            resolved ?: run {
                missing = true
                ""
            }
        }
        return if (missing) null else result
    }

    companion object {
        private val PLACEHOLDER = Regex("\\$\\{([^}]+)}")

        fun system() = Env(Path.of(System.getProperty("user.home")), System.getenv())

        private fun readIfExists(path: Path): String? =
            runCatching { if (Files.isRegularFile(path)) Files.readString(path) else null }.getOrNull()
    }
}

/** Replaces every match with spaces of the same length, keeping newlines, so offsets stay valid. */
internal fun blank(text: String, regex: Regex): String =
    regex.replace(text) { m -> m.value.map { if (it == '\n' || it == '\r') it else ' ' }.joinToString("") }

internal fun Path?.ancestors(): Sequence<Path> = generateSequence(this) { it.parent }
