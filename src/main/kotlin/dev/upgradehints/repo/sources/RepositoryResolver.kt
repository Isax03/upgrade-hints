package dev.upgradehints.repo.sources

import dev.upgradehints.repo.Repository
import dev.upgradehints.repo.RepositoryContext
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * The repositories that apply to a dependency file, read from the build files around it and from the
 * user's configuration. Results are kept for a few seconds: the editor, the inspection and the
 * intentions all ask for the same file in quick succession.
 */
object RepositoryResolver {
    private const val TTL_MS = 10_000L

    private data class CacheKey(val path: Path?, val fileName: String, val textHash: Int, val defaults: List<String>)
    private class Cached(val context: RepositoryContext, val createdAt: Long)

    private val cache = ConcurrentHashMap<CacheKey, Cached>()

    fun context(file: Path?, fileName: String, text: String, defaults: List<String>, env: Env = Env.system()): RepositoryContext {
        val key = CacheKey(file, fileName, text.hashCode(), defaults)
        val now = System.currentTimeMillis()
        cache[key]?.takeIf { now - it.createdAt < TTL_MS }?.let { return it.context }
        if (cache.size > 200) cache.clear()
        val context = compute(file, fileName, text, defaults, env)
        cache[key] = Cached(context, now)
        return context
    }

    fun clear() = cache.clear()

    internal fun compute(file: Path?, fileName: String, text: String, defaults: List<String>, env: Env): RepositoryContext = when {
        fileName == "package.json" -> NpmRepositories.context(file, env)
        fileName == "pom.xml" -> MavenRepositories.context(text, env)
        fileName.endsWith(".versions.toml") || fileName.endsWith(".gradle") || fileName.endsWith(".gradle.kts") ->
            GradleRepositories.context(file, fileName, text, env, defaults)
        else -> RepositoryContext { emptyList<Repository>() }
    }
}
