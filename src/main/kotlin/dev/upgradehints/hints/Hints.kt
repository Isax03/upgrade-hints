package dev.upgradehints.hints

import com.intellij.openapi.editor.Document
import com.intellij.openapi.vfs.VirtualFile
import dev.upgradehints.model.Coordinate
import dev.upgradehints.model.Declaration
import dev.upgradehints.model.Span
import dev.upgradehints.model.UpdateType
import dev.upgradehints.parse.DependencyFiles
import dev.upgradehints.repo.FetchKey
import dev.upgradehints.repo.FetchResult
import dev.upgradehints.repo.MetadataService
import dev.upgradehints.repo.RepositoryContext
import dev.upgradehints.repo.sources.RepositoryResolver
import dev.upgradehints.settings.UpgradeHintsSettings
import dev.upgradehints.version.Upgrades
import dev.upgradehints.version.VersionScheme
import java.nio.file.Path

/**
 * The upgrades of one declaration. For a shared version, [upgrades] holds what every artifact publishes,
 * [own] what each artifact alone could take, and [heldBack] the newest version that some of them lack.
 */
data class Hint(
    val declaration: Declaration,
    val upgrades: Upgrades,
    val own: Map<Coordinate, Upgrades> = emptyMap(),
    val heldBack: HeldBack? = null,
)

/** A version some artifacts of a shared version publish but [blockers] do not yet. */
data class HeldBack(val type: UpdateType, val version: String, val blockers: List<Coordinate>)

/** The declarations of a file and the repositories its packages are looked up in. */
data class Analysis(val declarations: List<Declaration>, val context: RepositoryContext) {
    fun keys(): List<FetchKey> = declarations.flatMap { it.coordinates }.distinct().map { context.keyFor(it) }

    fun lookup(metadata: MetadataService = MetadataService.getInstance()): (Coordinate) -> FetchResult? =
        { coordinate -> metadata.getCached(context.keyFor(coordinate)) }
}

object Hints {
    /**
     * The upgrades for one declaration, from whatever metadata [lookup] already has. Null while
     * nothing is known yet. A shared version only gets versions that every artifact using it publishes.
     */
    fun compute(declaration: Declaration, lookup: (Coordinate) -> FetchResult?): Hint? {
        // A shared version waits for every artifact: one still loading, or whose lookup failed, could lack
        // the version the others propose. Artifacts that no repository has are left out.
        if (declaration.coordinates.size > 1 &&
            declaration.coordinates.any { lookup(it).let { r -> r == null || r is FetchResult.Failed } }
        ) return null
        val found = declaration.coordinates
            .mapNotNull { c -> (lookup(c) as? FetchResult.Found)?.let { c to it.versions } }
            .toMap()
        if (found.isEmpty()) return null
        val lists = found.values.toList()
        val common = lists.drop(1).fold(lists.first()) { acc, next ->
            val nextSet = next.toSet()
            acc.filter { it in nextSet }
        }
        val scheme = VersionScheme.of(declaration.coordinates.first().ecosystem)
        val upgrades = scheme.computeUpgrades(declaration.version, common)
        if (declaration.sharedName == null) return Hint(declaration, upgrades)

        val own = found.mapValues { (_, versions) -> scheme.computeUpgrades(declaration.version, versions) }
        val newest = own.values.mapNotNull { it.best }.maxWithOrNull { a, b -> scheme.compare(a.second, b.second) }
        val heldBack = newest
            ?.takeIf { (_, version) -> upgrades.best.let { it == null || scheme.compare(version, it.second) > 0 } }
            ?.let { (type, version) -> HeldBack(type, version, found.filterValues { version !in it }.keys.toList()) }
        return Hint(declaration, upgrades, own, heldBack)
    }

    /** The declarations of a file, minus the ignored packages, and where to look them up. */
    fun analyze(file: VirtualFile?, fileName: String, text: CharSequence): Analysis {
        val parser = DependencyFiles.parserFor(fileName) ?: return Analysis(emptyList(), RepositoryContext { emptyList() })
        val settings = UpgradeHintsSettings.getInstance()
        val ignore = settings.ignoreRegexes()
        val string = text.toString()
        val declarations = parser.parse(string).mapNotNull { declaration ->
            val kept = declaration.coordinates.filterNot { c -> ignore.any { it.containsMatchIn(c.toString()) } }
            if (kept.isEmpty()) null else declaration.copy(coordinates = kept)
        }
        if (declarations.isEmpty()) return Analysis(emptyList(), RepositoryContext { emptyList() })
        val context = RepositoryResolver.context(localPath(file), fileName, string, settings.state.repositories.toList())
        return Analysis(declarations, context)
    }

    /** All hints that can be computed from cached metadata, for a document. */
    fun cachedHints(file: VirtualFile?, fileName: String, document: Document): List<Hint> {
        val analysis = analyze(file, fileName, document.immutableCharSequence)
        val lookup = analysis.lookup()
        return analysis.declarations.mapNotNull { compute(it, lookup) }
    }

    /**
     * The hint for the declaration on the caret's line, if its metadata is cached: the line of the version,
     * or of an artifact that uses it by name.
     */
    fun hintAtLine(file: VirtualFile?, fileName: String, document: Document, offset: Int): Hint? {
        val line = document.getLineNumber(offset.coerceIn(0, document.textLength))
        fun onLine(span: Span) = span.end <= document.textLength && document.getLineNumber(span.start) == line
        val hints = cachedHints(file, fileName, document)
        return hints.firstOrNull { onLine(it.declaration.versionSpan) }
            ?: hints.firstOrNull { hint -> hint.declaration.usages.any { onLine(it.span) } }
    }

    /** Up to two artifact names, then how many more: `a, b +3`. */
    fun names(coordinates: List<Coordinate>): String {
        val shown = coordinates.take(2).joinToString(", ") { it.artifact }
        return if (coordinates.size > 2) "$shown +${coordinates.size - 2}" else shown
    }

    private fun localPath(file: VirtualFile?): Path? =
        file?.takeIf { it.isInLocalFileSystem }?.let { runCatching { Path.of(it.path) }.getOrNull() }
}
