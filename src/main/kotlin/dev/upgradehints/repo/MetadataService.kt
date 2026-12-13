package dev.upgradehints.repo

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.io.HttpRequests
import dev.upgradehints.model.Coordinate
import dev.upgradehints.settings.UpgradeHintsSettings
import org.jetbrains.annotations.TestOnly
import java.io.File
import java.net.URI
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Fetches and caches the published versions of packages. A package is looked up in every repository
 * that applies to the file it is declared in, and the versions are merged.
 *
 * Credentials are sent only to the repository they were configured for, and never logged.
 */
@Service(Service.Level.APP)
class MetadataService {
    private class Entry(val future: CompletableFuture<FetchResult>, val createdAt: Long)

    private val cache = ConcurrentHashMap<FetchKey, Entry>()
    private val testResults = ConcurrentHashMap<Coordinate, FetchResult>()
    private val executor = AppExecutorUtil.createBoundedApplicationPoolExecutor("UpgradeHints metadata", 6)

    /** The cached result, or null when it is missing, expired or still loading. */
    fun getCached(key: FetchKey): FetchResult? {
        testResults[key.coordinate]?.let { return it }
        val entry = cache[key] ?: return null
        if (isExpired(entry)) return null
        return entry.future.getNow(null)
    }

    /** Starts a fetch unless a fresh one is cached or running. Never blocks. */
    fun fetch(key: FetchKey): CompletableFuture<FetchResult> {
        testResults[key.coordinate]?.let { return CompletableFuture.completedFuture(it) }
        return cache.compute(key) { _, existing ->
            if (existing != null && !isExpired(existing)) {
                existing
            } else {
                Entry(CompletableFuture.supplyAsync({ load(key) }, executor), System.currentTimeMillis())
            }
        }!!.future
    }

    fun clear() {
        cache.clear()
        testResults.clear()
    }

    /** Makes every lookup of [coordinate] return [result], whatever the repositories. */
    @TestOnly
    fun putForTests(coordinate: Coordinate, result: FetchResult) {
        testResults[coordinate] = result
    }

    private fun isExpired(entry: Entry): Boolean {
        val result = entry.future.getNow(null) ?: return false
        val ttlMinutes = when (result) {
            is FetchResult.Failed -> FAILURE_TTL_MINUTES
            else -> UpgradeHintsSettings.getInstance().state.cacheMinutes.toLong().coerceAtLeast(1)
        }
        return System.currentTimeMillis() - entry.createdAt > TimeUnit.MINUTES.toMillis(ttlMinutes)
    }

    private fun load(key: FetchKey): FetchResult {
        val versions = LinkedHashSet<String>()
        var anyFound = false
        var lastError: String? = null
        for (repository in key.repositories) {
            try {
                val found = when (repository) {
                    is Repository.Maven -> if (repository.isLocal) loadLocal(repository, key.coordinate) else loadMaven(repository, key.coordinate)
                    is Repository.Npm -> loadNpm(repository, key.coordinate)
                }
                if (found != null) {
                    versions += found
                    anyFound = true
                }
            } catch (e: HttpRequests.HttpStatusException) {
                lastError = "HTTP ${e.statusCode} from ${repository.url}"
                LOG.info("${key.coordinate}: $lastError")
            } catch (e: Exception) {
                lastError = "${e.javaClass.simpleName} from ${repository.url}"
                LOG.debug("${key.coordinate}: lookup in ${repository.url} failed", e)
            }
        }
        return when {
            anyFound -> FetchResult.Found(versions.toList())
            lastError != null -> FetchResult.Failed(lastError)
            else -> FetchResult.NotFound
        }
    }

    /** The versions, or null when the repository does not have the package. Other failures throw. */
    private fun read(url: String, auth: Auth?, accept: String? = null): String? = try {
        HttpRequests.request(url)
            .productNameAsUserAgent()
            .connectTimeout(5_000)
            .readTimeout(10_000)
            .throwStatusCodeException(true)
            .tuner { connection ->
                auth?.let { connection.setRequestProperty("Authorization", it.header()) }
                accept?.let { connection.setRequestProperty("Accept", it) }
            }
            .readString()
    } catch (e: HttpRequests.HttpStatusException) {
        // Repositories without the package answer 404; some answer 403 to anonymous requests for it.
        if (e.statusCode == 404 || (e.statusCode == 403 && auth == null)) null else throw e
    }

    private fun loadMaven(repository: Repository.Maven, coordinate: Coordinate): List<String>? =
        read(MavenMetadata.url(repository.url, coordinate), repository.auth)?.let { MavenMetadata.parseVersions(it) }

    private fun loadNpm(repository: Repository.Npm, coordinate: Coordinate): List<String>? =
        read(NpmMetadata.url(repository.url, coordinate.artifact), repository.auth, NpmMetadata.ACCEPT)?.let { NpmMetadata.parseVersions(it) }

    /** A local Maven repository: every version directory holding the artifact's pom. */
    private fun loadLocal(repository: Repository.Maven, coordinate: Coordinate): List<String>? {
        val base = File(URI(repository.url))
        val dir = File(base, coordinate.group.replace('.', File.separatorChar) + File.separator + coordinate.artifact)
        val versions = dir.listFiles { f -> f.isDirectory && File(f, "${coordinate.artifact}-${f.name}.pom").isFile }
            ?.map { it.name }
            .orEmpty()
        return versions.ifEmpty { null }
    }

    companion object {
        private val LOG = logger<MetadataService>()
        private const val FAILURE_TTL_MINUTES = 2L

        fun getInstance(): MetadataService = service()
    }
}
