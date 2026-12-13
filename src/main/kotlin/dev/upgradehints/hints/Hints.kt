package dev.upgradehints.hints

import com.intellij.openapi.editor.Document
import com.intellij.openapi.vfs.VirtualFile
import dev.upgradehints.model.Coordinate
import dev.upgradehints.model.Declaration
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

data class Hint(val declaration: Declaration, val upgrades: Upgrades)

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
        val lists = declaration.coordinates.mapNotNull { (lookup(it) as? FetchResult.Found)?.versions }
        if (lists.isEmpty()) return null
        val common = lists.drop(1).fold(lists.first()) { acc, next ->
            val nextSet = next.toSet()
            acc.filter { it in nextSet }
        }
        val scheme = VersionScheme.of(declaration.coordinates.first().ecosystem)
        return Hint(declaration, scheme.computeUpgrades(declaration.version, common))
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

    /** The hint for the declaration on the caret's line, if its metadata is cached. */
    fun hintAtLine(file: VirtualFile?, fileName: String, document: Document, offset: Int): Hint? {
        val line = document.getLineNumber(offset.coerceIn(0, document.textLength))
        return cachedHints(file, fileName, document).firstOrNull { hint ->
            val span = hint.declaration.versionSpan
            span.end <= document.textLength && document.getLineNumber(span.start) == line
        }
    }

    private fun localPath(file: VirtualFile?): Path? =
        file?.takeIf { it.isInLocalFileSystem }?.let { runCatching { Path.of(it.path) }.getOrNull() }
}
