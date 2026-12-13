package dev.upgradehints.repo.sources

import dev.upgradehints.repo.Auth
import dev.upgradehints.repo.Repository
import dev.upgradehints.repo.RepositoryContext
import java.nio.file.Path

/**
 * The repositories of a Maven build: those declared in the pom (`<repositories>`, `<pluginRepositories>`,
 * also inside profiles), those of the active profiles in `~/.m2/settings.xml`, and Maven Central, with the
 * settings' `<mirrors>` applied and `<servers>` credentials attached by repository id.
 */
object MavenRepositories {
    internal data class Repo(val id: String, val url: String)
    internal data class Mirror(val id: String, val url: String, val mirrorOf: String)

    internal data class Settings(
        val localRepository: String?,
        val servers: Map<String, Auth>,
        val mirrors: List<Mirror>,
        val activeRepositories: List<Repo>,
    )

    private val COMMENT = Regex("<!--[\\s\\S]*?-->")
    private val DISTRIBUTION = Regex("<distributionManagement>[\\s\\S]*?</distributionManagement>")
    private fun block(tag: String) = Regex("<$tag>([\\s\\S]*?)</$tag>")
    private fun field(tag: String) = Regex("<$tag>\\s*([^<]*?)\\s*</$tag>")
    private val REPOSITORY = block("repository")
    private val PLUGIN_REPOSITORY = block("pluginRepository")
    private val SERVER = block("server")
    private val MIRROR = block("mirror")
    private val PROFILE = block("profile")
    private val PROPERTIES = block("properties")
    private val PROPERTY = Regex("<([A-Za-z_][\\w.\\-]*)>\\s*([^<]*?)\\s*</\\1>")
    private val ID = field("id")
    private val URL = field("url")

    fun context(pomText: String, env: Env): RepositoryContext {
        val settings = readSettings(env)
        val properties = pomProperties(pomText)
        val expand = { value: String -> env.expandEnv(value) { name -> properties[name] ?: if (name == "user.home") env.home.toString() else null } }

        // <distributionManagement> also has <repository> blocks, but those are where artifacts are deployed.
        val searchable = blank(blank(pomText, COMMENT), DISTRIBUTION)
        val declared = repositories(searchable).mapNotNull { r -> expand(r.url)?.let { r.copy(url = it) } }
        val all = declared + settings.activeRepositories + Repo("central", Repository.MAVEN_CENTRAL)
        val repositories = resolve(all, settings)
        return RepositoryContext { repositories }
    }

    /** Mirrors applied, duplicates removed, credentials attached. */
    internal fun resolve(repos: List<Repo>, settings: Settings): List<Repository> =
        repos
            .map { repo -> settings.mirrors.firstOrNull { matches(it.mirrorOf, repo) }?.let { Repo(it.id, it.url) } ?: repo }
            .distinctBy { Repository.normalize(it.url) }
            .map { Repository.Maven(Repository.normalize(it.url), settings.servers[it.id]) }

    /** Maven's `mirrorOf` syntax: `*`, `external:*`, `external:http:*`, ids, and `!id` exclusions, comma separated. */
    internal fun matches(mirrorOf: String, repo: Repo): Boolean {
        val tokens = mirrorOf.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (tokens.any { it == "!${repo.id}" }) return false
        val external = !(repo.url.startsWith("file:") || Regex("^https?://(localhost|127\\.0\\.0\\.1)([:/]|$)").containsMatchIn(repo.url))
        return tokens.any { token ->
            when (token) {
                "*" -> true
                "external:*" -> external
                "external:http:*" -> external && repo.url.startsWith("http:")
                else -> token == repo.id
            }
        }
    }

    internal fun repositories(text: String): List<Repo> =
        (REPOSITORY.findAll(text) + PLUGIN_REPOSITORY.findAll(text)).mapNotNull { m ->
            val body = m.groupValues[1]
            val url = URL.find(body)?.groupValues?.get(1)?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            Repo(ID.find(body)?.groupValues?.get(1).orEmpty(), url)
        }.toList()

    private fun pomProperties(text: String): Map<String, String> {
        val result = HashMap<String, String>()
        PROPERTIES.findAll(blank(text, COMMENT)).forEach { block ->
            PROPERTY.findAll(block.groupValues[1]).forEach { result.putIfAbsent(it.groupValues[1], it.groupValues[2]) }
        }
        return result
    }

    fun settingsPath(env: Env): Path = env.home.resolve(".m2").resolve("settings.xml")

    internal fun readSettings(env: Env): Settings {
        val text = env.read(settingsPath(env))?.let { blank(it, COMMENT) } ?: return Settings(null, emptyMap(), emptyList(), emptyList())
        return parseSettings(text, env)
    }

    internal fun parseSettings(text: String, env: Env): Settings {
        val expand = { value: String -> env.expandEnv(value) { name -> if (name == "user.home") env.home.toString() else null } }

        val servers = SERVER.findAll(text).mapNotNull { m ->
            val body = m.groupValues[1]
            val id = ID.find(body)?.groupValues?.get(1) ?: return@mapNotNull null
            val username = field("username").find(body)?.groupValues?.get(1)?.let(expand) ?: return@mapNotNull null
            val password = field("password").find(body)?.groupValues?.get(1)?.let(expand) ?: return@mapNotNull null
            // `{...}` is a password encrypted with settings-security.xml: not supported, leave the server anonymous.
            if (password.startsWith("{") && password.endsWith("}")) return@mapNotNull null
            id to Auth.Basic(username, password) as Auth
        }.toMap()

        val mirrors = MIRROR.findAll(text).mapNotNull { m ->
            val body = m.groupValues[1]
            val url = URL.find(body)?.groupValues?.get(1)?.let(expand) ?: return@mapNotNull null
            val mirrorOf = field("mirrorOf").find(body)?.groupValues?.get(1) ?: return@mapNotNull null
            Mirror(ID.find(body)?.groupValues?.get(1).orEmpty(), url, mirrorOf)
        }.toList()

        val activeIds = field("activeProfile").findAll(text).map { it.groupValues[1] }.toSet()
        val activeRepositories = PROFILE.findAll(text).flatMap { m ->
            val body = m.groupValues[1]
            val id = ID.find(body.substringBefore("<repositories>").substringBefore("<pluginRepositories>"))?.groupValues?.get(1)
            val active = id in activeIds || Regex("<activeByDefault>\\s*true\\s*</activeByDefault>").containsMatchIn(body)
            if (active) repositories(body).mapNotNull { r -> expand(r.url)?.let { r.copy(url = it) } } else emptyList()
        }.toList()

        val localRepository = field("localRepository").find(text)?.groupValues?.get(1)?.let(expand)?.takeIf { it.isNotEmpty() }
        return Settings(localRepository, servers, mirrors, activeRepositories)
    }

    /** The local repository as a `file:` URL: settings.xml `<localRepository>` or `~/.m2/repository`. */
    fun localRepositoryUrl(env: Env): String {
        val path = readSettings(env).localRepository?.let { Path.of(it) } ?: env.home.resolve(".m2").resolve("repository")
        return path.toUri().toString().trimEnd('/')
    }
}
