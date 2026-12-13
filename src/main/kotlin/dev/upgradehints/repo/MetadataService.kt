package dev.upgradehints.repo

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.io.HttpRequests
import dev.upgradehints.model.Coordinate
import dev.upgradehints.settings.UpgradeHintsSettings
import org.jetbrains.annotations.TestOnly
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Fetches and caches the published versions of artifacts, from every configured repository.
 * Results from all repositories are merged, so an artifact mirrored in several places is fine.
 */
@Service(Service.Level.APP)
class MetadataService {
    private class Entry(val future: CompletableFuture<FetchResult>, val createdAt: Long)

    private val cache = ConcurrentHashMap<Coordinate, Entry>()
    private val executor = AppExecutorUtil.createBoundedApplicationPoolExecutor("UpgradeHints metadata", 6)

    /** The cached result, or null when it is missing, expired or still loading. */
    fun getCached(coordinate: Coordinate): FetchResult? {
        val entry = cache[coordinate] ?: return null
        if (isExpired(entry)) return null
        return entry.future.getNow(null)
    }

    /** Starts a fetch unless a fresh one is cached or running. Never blocks. */
    fun fetch(coordinate: Coordinate): CompletableFuture<FetchResult> {
        return cache.compute(coordinate) { _, existing ->
            if (existing != null && !isExpired(existing)) {
                existing
            } else {
                Entry(CompletableFuture.supplyAsync({ load(coordinate) }, executor), System.currentTimeMillis())
            }
        }!!.future
    }

    fun clear() = cache.clear()

    @TestOnly
    fun putForTests(coordinate: Coordinate, result: FetchResult) {
        cache[coordinate] = Entry(CompletableFuture.completedFuture(result), System.currentTimeMillis())
    }

    private fun isExpired(entry: Entry): Boolean {
        val result = entry.future.getNow(null) ?: return false
        val ttlMinutes = when (result) {
            is FetchResult.Failed -> FAILURE_TTL_MINUTES
            else -> UpgradeHintsSettings.getInstance().state.cacheMinutes.toLong().coerceAtLeast(1)
        }
        return System.currentTimeMillis() - entry.createdAt > TimeUnit.MINUTES.toMillis(ttlMinutes)
    }

    private fun load(coordinate: Coordinate): FetchResult {
        val repositories = UpgradeHintsSettings.getInstance().state.repositories
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            // The plugin portal only matters for plugin markers; skip it for ordinary libraries.
            .filter { coordinate.isGradlePluginMarker || !it.contains("plugins.gradle.org") }

        val versions = LinkedHashSet<String>()
        var anyFound = false
        var lastError: String? = null
        for (repository in repositories) {
            val url = MavenMetadata.url(repository, coordinate)
            try {
                val xml = HttpRequests.request(url)
                    .productNameAsUserAgent()
                    .connectTimeout(5_000)
                    .readTimeout(10_000)
                    .throwStatusCodeException(true)
                    .readString()
                versions += MavenMetadata.parseVersions(xml)
                anyFound = true
            } catch (e: HttpRequests.HttpStatusException) {
                if (e.statusCode != 404 && e.statusCode != 403) {
                    lastError = "HTTP ${e.statusCode} from $repository"
                }
            } catch (e: Exception) {
                lastError = "${e.javaClass.simpleName}: ${e.message}"
                LOG.debug("Fetching $url failed", e)
            }
        }
        return when {
            anyFound -> FetchResult.Found(versions.toList())
            lastError != null -> FetchResult.Failed(lastError)
            else -> FetchResult.NotFound
        }
    }

    companion object {
        private val LOG = logger<MetadataService>()
        private const val FAILURE_TTL_MINUTES = 2L

        fun getInstance(): MetadataService = service()
    }
}
