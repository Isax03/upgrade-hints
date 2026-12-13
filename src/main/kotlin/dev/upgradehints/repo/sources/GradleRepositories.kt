package dev.upgradehints.repo.sources

import dev.upgradehints.repo.Auth
import dev.upgradehints.repo.Repository
import dev.upgradehints.repo.RepositoryContext
import java.nio.file.Path

/**
 * The repositories of a Gradle build, read from `settings.gradle(.kts)`, the root build script and the
 * file itself: `mavenCentral()`, `google()`, `gradlePluginPortal()`, `mavenLocal()` and `maven { ... }`
 * blocks with their credentials. Repositories under `pluginManagement` are used for plugins, all others
 * for libraries. With none declared, libraries fall back to the plugin's settings and plugins to the
 * Gradle Plugin Portal, as Gradle does.
 *
 * Credentials can be literals, Gradle properties (`providers.gradleProperty("x")`, `findProperty("x")`,
 * a bare Groovy property), environment variables, or `credentials(PasswordCredentials::class)` with
 * `<name>Username` / `<name>Password` properties. Properties come from `gradle.properties` in the build
 * and in the Gradle user home, and from `ORG_GRADLE_PROJECT_*` variables.
 */
object GradleRepositories {

    internal data class Declared(val url: String, val auth: Auth?, val forPlugins: Boolean)

    private val SETTINGS = listOf("settings.gradle.kts", "settings.gradle")
    private val BUILD = listOf("build.gradle.kts", "build.gradle")

    fun context(file: Path?, fileName: String, text: String, env: Env, defaults: List<String>): RepositoryContext {
        val dir = file?.parent
        val root = dir.ancestors().take(12).firstOrNull { d -> SETTINGS.any { env.exists(d.resolve(it)) } }
            ?: if (fileName.endsWith(".versions.toml") && dir?.fileName?.toString() == "gradle") dir.parent else dir

        val scripts = buildList {
            root?.let { r ->
                SETTINGS.firstNotNullOfOrNull { env.read(r.resolve(it)) }?.let(::add)
                BUILD.map { r.resolve(it) }.firstOrNull { env.exists(it) && it != file }?.let { env.read(it) }?.let(::add)
            }
            if (fileName.endsWith(".gradle") || fileName.endsWith(".gradle.kts")) add(text)
        }

        val properties = properties(root, env)
        val declared = scripts.flatMap { parse(it, env, properties) }
        val libraries = declared.filterNot { it.forPlugins }.toRepositories()
            .ifEmpty { defaults.map { Repository.Maven(Repository.normalize(it)) } }
        val plugins = declared.filter { it.forPlugins }.toRepositories()
            .ifEmpty { listOf(Repository.Maven(Repository.GRADLE_PLUGIN_PORTAL)) }

        return RepositoryContext { coordinate -> if (coordinate.isGradlePluginMarker) plugins else libraries }
    }

    private fun List<Declared>.toRepositories(): List<Repository> =
        groupBy { Repository.normalize(it.url) }
            .map { (url, all) -> Repository.Maven(url, all.firstNotNullOfOrNull { it.auth }) }

    /** Gradle properties visible to the build. The user home wins over the project, as in Gradle. */
    internal fun properties(root: Path?, env: Env): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        root?.resolve("gradle.properties")?.let(env::read)?.let { result += parseProperties(it) }
        val userHome = env.vars["GRADLE_USER_HOME"]?.let { Path.of(it) } ?: env.home.resolve(".gradle")
        env.read(userHome.resolve("gradle.properties"))?.let { result += parseProperties(it) }
        env.vars.filterKeys { it.startsWith("ORG_GRADLE_PROJECT_") }.forEach { (k, v) -> result[k.removePrefix("ORG_GRADLE_PROJECT_")] = v }
        return result
    }

    internal fun parseProperties(text: String): Map<String, String> =
        text.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("!") }
            .mapNotNull { line ->
                val i = line.indexOfFirst { it == '=' || it == ':' }
                if (i <= 0) null else line.substring(0, i).trim() to line.substring(i + 1).trim()
            }
            .toMap()

    // --- Script reading ------------------------------------------------------------------------------

    private val SIMPLE = mapOf(
        "mavenCentral" to Repository.MAVEN_CENTRAL,
        "google" to Repository.GOOGLE,
        "gradlePluginPortal" to Repository.GRADLE_PLUGIN_PORTAL,
    )
    private val SIMPLE_CALL = Regex("\\b(mavenCentral|google|gradlePluginPortal|mavenLocal)\\s*\\(")
    private val MAVEN_CALL = Regex("\\bmaven\\s*\\(\\s*(?:url\\s*=\\s*)?(?:uri\\s*\\(\\s*)?[\"']([^\"']+)[\"']\\s*\\)?\\s*\\)")
    private val URL_IN_BODY = Regex("(?:\\burl\\s*=?\\s*|\\bsetUrl\\s*\\(\\s*)(?:uri\\s*\\(\\s*)?[\"']([^\"']+)[\"']")
    private val FIRST_STRING = Regex("[\"']([^\"']+)[\"']")
    private val NAME = Regex("\\bname\\s*=?\\s*[\"']([^\"']+)[\"']")
    private val NAMED_CREDENTIALS = Regex("\\bcredentials\\s*\\(\\s*PasswordCredentials")
    private val USERNAME = Regex("\\busername\\s*=?\\s*([^\\n;]+)")
    private val PASSWORD = Regex("\\bpassword\\s*=?\\s*([^\\n;]+)")
    private val LINE_COMMENT = Regex("(^|\\s)//[^\\n]*")
    private val BLOCK_COMMENT = Regex("/\\*[\\s\\S]*?\\*/")

    internal fun parse(script: String, env: Env, properties: Map<String, String>): List<Declared> {
        val text = blank(blank(script, BLOCK_COMMENT), LINE_COMMENT)
        val blocks = Blocks.scan(text)
        val result = mutableListOf<Declared>()

        for (repos in blocks.filter { it.name == "repositories" }) {
            val forPlugins = "pluginManagement" in repos.parents
            // Calls directly in this block, not inside a nested maven { } block.
            val direct = blocks.filter { it.parents.lastOrNull() == "repositories" && it.bodyStart in repos.bodyStart until repos.bodyEnd }
                .fold(repos.body) { acc, nested ->
                    val from = nested.bodyStart - repos.bodyStart
                    val to = nested.bodyEnd - repos.bodyStart
                    acc.substring(0, from) + " ".repeat(to - from) + acc.substring(to)
                }
            SIMPLE_CALL.findAll(direct).forEach { m ->
                val url = if (m.groupValues[1] == "mavenLocal") MavenRepositories.localRepositoryUrl(env) else SIMPLE.getValue(m.groupValues[1])
                result += Declared(url, null, forPlugins)
            }
            MAVEN_CALL.findAll(direct).forEach { m ->
                interpolate(m.groupValues[1], properties)?.let { result += Declared(it, null, forPlugins) }
            }

            for (maven in blocks.filter { it.name == "maven" && it.parents.lastOrNull() == "repositories" && it.bodyStart in repos.bodyStart until repos.bodyEnd }) {
                val rawUrl = URL_IN_BODY.find(maven.body)?.groupValues?.get(1)
                    ?: FIRST_STRING.find(maven.args)?.groupValues?.get(1)
                    ?: continue
                val url = interpolate(rawUrl, properties) ?: continue
                result += Declared(url, credentials(maven.body, env, properties), forPlugins)
            }
        }
        return result
    }

    private fun credentials(body: String, env: Env, properties: Map<String, String>): Auth? {
        if (NAMED_CREDENTIALS.containsMatchIn(body)) {
            val name = NAME.find(body)?.groupValues?.get(1) ?: return null
            val user = properties["${name}Username"] ?: return null
            val password = properties["${name}Password"] ?: return null
            return Auth.Basic(user, password)
        }
        val user = USERNAME.find(body)?.groupValues?.get(1)?.let { evaluate(it, env, properties) } ?: return null
        val password = PASSWORD.find(body)?.groupValues?.get(1)?.let { evaluate(it, env, properties) } ?: return null
        return Auth.Basic(user, password)
    }

    private val STRING = Regex("^[\"']([^\"'$]*)[\"']$")
    private val ENV_VAR = Regex("(?:getenv|environmentVariable)\\s*\\(\\s*[\"']([^\"']+)[\"']")
    private val PROPERTY_CALL = Regex("(?:gradleProperty|findProperty|property|getProperty)\\s*\\(\\s*[\"']([^\"']+)[\"']")
    private val EXTRA = Regex("extra\\s*\\[\\s*[\"']([^\"']+)[\"']\\s*]")
    private val IDENTIFIER = Regex("^[A-Za-z_][\\w.]*$")

    /** The value of a credentials expression, when it is one of the usual forms. */
    internal fun evaluate(expression: String, env: Env, properties: Map<String, String>): String? {
        val e = expression.trim().removeSuffix(")").trim().let { if (it.count { c -> c == '(' } < it.count { c -> c == ')' }) it.dropLast(1) else it }
        STRING.find(e)?.let { return it.groupValues[1] }
        ENV_VAR.find(e)?.let { return env.vars[it.groupValues[1]] }
        PROPERTY_CALL.find(e)?.let { return properties[it.groupValues[1]] }
        EXTRA.find(e)?.let { return properties[it.groupValues[1]] }
        // A bare Groovy identifier is a project property, possibly written `project.name`.
        if (IDENTIFIER.matches(e)) return properties[e.removePrefix("project.")]
        return null
    }

    /** `$name` and `${name}` in a URL replaced by Gradle properties; null if one is unknown. */
    private fun interpolate(url: String, properties: Map<String, String>): String? {
        var missing = false
        val result = Regex("\\$\\{([^}]+)}|\\$([A-Za-z_][\\w.]*)").replace(url) { m ->
            val name = m.groupValues[1].ifEmpty { m.groupValues[2] }
            properties[name.removePrefix("project.")] ?: run {
                missing = true
                ""
            }
        }
        return if (missing) null else result
    }

    /** Named `{ }` blocks of a script, with the names of the blocks around them. Strings are skipped. */
    internal object Blocks {
        data class Block(val name: String, val args: String, val parents: List<String>, val body: String, val bodyStart: Int, val bodyEnd: Int)

        fun scan(text: String): List<Block> {
            data class Open(val name: String, val args: String, val start: Int)

            val stack = ArrayDeque<Open>()
            val result = mutableListOf<Block>()
            var i = 0
            while (i < text.length) {
                when (val c = text[i]) {
                    '"', '\'' -> {
                        i++
                        while (i < text.length && text[i] != c && text[i] != '\n') {
                            if (text[i] == '\\') i++
                            i++
                        }
                    }

                    '{' -> {
                        val (name, args) = nameBefore(text, i)
                        stack.addLast(Open(name, args, i + 1))
                    }

                    '}' -> {
                        val open = stack.removeLastOrNull()
                        if (open != null) {
                            result += Block(open.name, open.args, stack.map { it.name }, text.substring(open.start, i), open.start, i)
                        }
                    }
                }
                i++
            }
            return result
        }

        /** The identifier before a `{`, skipping a `(...)` argument list: `maven("x") {` gives maven and "x". */
        private fun nameBefore(text: String, brace: Int): Pair<String, String> {
            var j = brace - 1
            while (j >= 0 && text[j].isWhitespace()) j--
            var args = ""
            if (j >= 0 && text[j] == ')') {
                var depth = 0
                val end = j
                while (j >= 0) {
                    if (text[j] == ')') depth++
                    if (text[j] == '(') {
                        depth--
                        if (depth == 0) break
                    }
                    j--
                }
                args = text.substring((j + 1).coerceAtMost(end), end)
                j--
                while (j >= 0 && text[j].isWhitespace()) j--
            }
            val end = j + 1
            while (j >= 0 && (text[j].isLetterOrDigit() || text[j] == '_')) j--
            return text.substring(j + 1, end) to args
        }
    }
}
