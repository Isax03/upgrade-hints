package dev.upgradehints.repo.sources

import dev.upgradehints.repo.Auth
import dev.upgradehints.repo.Repository
import dev.upgradehints.repo.RepositoryContext
import java.nio.file.Path

/**
 * The registries of an npm, pnpm or Yarn project.
 *
 * `.npmrc` files (npm and pnpm) are read from the user's home and from every folder between the
 * filesystem root and the package, nearer ones winning: `registry`, `@scope:registry`, and the auth
 * entries keyed by registry (`//host/path/:_authToken`, `:_auth`, `:username` + `:_password`).
 * `.yarnrc.yml` files (Yarn 2+) add `npmRegistryServer`, `npmAuthToken` and `npmScopes`.
 * `${VAR}` placeholders are filled from the environment, as npm does.
 */
object NpmRepositories {

    internal class Config {
        var registry: String? = null
        val scopes = LinkedHashMap<String, String>()

        /** Auth entries by "nerf dart": the registry URL without protocol, ending in a slash. */
        val auth = LinkedHashMap<String, MutableMap<String, String>>()
    }

    fun context(file: Path?, env: Env): RepositoryContext {
        val config = Config()
        // Lowest precedence first, so that nearer files override.
        env.read(env.home.resolve(".npmrc"))?.let { applyNpmrc(it, config, env) }
        env.read(env.home.resolve(".yarnrc.yml"))?.let { applyYarnrc(it, config, env) }
        file?.parent.ancestors().toList().asReversed().forEach { dir ->
            env.read(dir.resolve(".npmrc"))?.let { applyNpmrc(it, config, env) }
            env.read(dir.resolve(".yarnrc.yml"))?.let { applyYarnrc(it, config, env) }
        }
        return context(config)
    }

    internal fun context(config: Config): RepositoryContext {
        val default = Repository.normalize(config.registry ?: Repository.NPM_REGISTRY)
        return RepositoryContext { coordinate ->
            val registry = coordinate.npmScope?.let { config.scopes[it] }?.let(Repository::normalize) ?: default
            listOf(Repository.Npm(registry, authFor(registry, config)))
        }
    }

    /** The auth entries of the longest nerf dart that the registry URL starts with. */
    internal fun authFor(registry: String, config: Config): Auth? {
        val target = "//" + registry.substringAfter("://").trimEnd('/') + "/"
        val entries = config.auth.entries
            .filter { (dart, _) -> target.startsWith(dart) }
            .maxByOrNull { it.key.length }
            ?.value ?: return null
        entries["_authToken"]?.let { return Auth.Bearer(it) }
        entries["_auth"]?.let { return Auth.EncodedBasic(it) }
        val user = entries["username"]
        val password = entries["_password"]?.let { runCatching { String(java.util.Base64.getDecoder().decode(it)) }.getOrNull() }
        return if (user != null && password != null) Auth.Basic(user, password) else null
    }

    private val AUTH_KEY = Regex("^(//.+?/?):(_authToken|_auth|username|_password)$")

    internal fun applyNpmrc(text: String, config: Config, env: Env) {
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val key = line.substring(0, eq).trim()
            val value = env.expandEnv(line.substring(eq + 1).trim().removeSurrounding("\"").removeSurrounding("'")) ?: continue
            when {
                key == "registry" -> config.registry = value
                key.startsWith("@") && key.endsWith(":registry") -> config.scopes[key.removeSuffix(":registry")] = value
                else -> AUTH_KEY.find(key)?.let { m ->
                    val dart = m.groupValues[1].let { if (it.endsWith("/")) it else "$it/" }
                    config.auth.getOrPut(dart) { LinkedHashMap() }[m.groupValues[2]] = value
                }
            }
        }
    }

    /**
     * The few `.yarnrc.yml` keys about registries. Enough YAML for them: `key: value` lines, and the
     * `npmScopes:` map nested by indentation.
     */
    internal fun applyYarnrc(text: String, config: Config, env: Env) {
        var inScopes = false
        var scope: String? = null
        var scopesIndent = -1
        var topToken: String? = null
        val scopeTokens = HashMap<String, String>()

        for (raw in text.lines()) {
            if (raw.isBlank() || raw.trimStart().startsWith("#")) continue
            val indent = raw.length - raw.trimStart().length
            val line = raw.trim()
            val key = line.substringBefore(':').trim().removeSurrounding("\"").removeSurrounding("'")
            val value = line.substringAfter(':', "").trim().removeSurrounding("\"").removeSurrounding("'")
                .let { env.expandEnv(it) }

            if (indent == 0) {
                inScopes = key == "npmScopes"
                scope = null
                scopesIndent = -1
                when (key) {
                    "npmRegistryServer" -> value?.let { config.registry = it }
                    "npmAuthToken" -> topToken = value
                }
                continue
            }
            if (!inScopes) continue
            if (scopesIndent < 0 || indent <= scopesIndent) {
                scopesIndent = indent
                scope = "@" + key.removePrefix("@")
                continue
            }
            val s = scope ?: continue
            when (key) {
                "npmRegistryServer" -> value?.let { config.scopes[s] = it }
                "npmAuthToken" -> value?.let { scopeTokens[s] = it }
            }
        }

        // Yarn ties a token to the registry it is configured with.
        topToken?.let { token ->
            val registry = config.registry ?: Repository.NPM_REGISTRY
            config.auth.getOrPut(dart(registry)) { LinkedHashMap() }["_authToken"] = token
        }
        scopeTokens.forEach { (s, token) ->
            val registry = config.scopes[s] ?: config.registry ?: Repository.NPM_REGISTRY
            config.auth.getOrPut(dart(registry)) { LinkedHashMap() }["_authToken"] = token
        }
    }

    private fun dart(registry: String) = "//" + registry.substringAfter("://").trimEnd('/') + "/"
}
