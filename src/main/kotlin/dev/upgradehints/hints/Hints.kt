package dev.upgradehints.hints

import com.intellij.openapi.editor.Document
import dev.upgradehints.model.Coordinate
import dev.upgradehints.model.Declaration
import dev.upgradehints.parse.DependencyFiles
import dev.upgradehints.repo.FetchResult
import dev.upgradehints.repo.MetadataService
import dev.upgradehints.settings.UpgradeHintsSettings
import dev.upgradehints.version.Upgrades
import dev.upgradehints.version.Versions

data class Hint(val declaration: Declaration, val upgrades: Upgrades)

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
        return Hint(declaration, Versions.computeUpgrades(declaration.version, common))
    }

    /** The declarations of a file, minus the ignored artifacts. Empty for files we do not handle. */
    fun declarations(fileName: String, text: CharSequence): List<Declaration> {
        val parser = DependencyFiles.parserFor(fileName) ?: return emptyList()
        val ignore = UpgradeHintsSettings.getInstance().ignoreRegexes()
        return parser.parse(text.toString()).mapNotNull { declaration ->
            val kept = declaration.coordinates.filterNot { c -> ignore.any { it.containsMatchIn(c.toString()) } }
            if (kept.isEmpty()) null else declaration.copy(coordinates = kept)
        }
    }

    /** All hints that can be computed from cached metadata, for a document. */
    fun cachedHints(fileName: String, document: Document): List<Hint> {
        val metadata = MetadataService.getInstance()
        return declarations(fileName, document.immutableCharSequence).mapNotNull { compute(it, metadata::getCached) }
    }

    /** The hint for the declaration on the caret's line, if its metadata is cached. */
    fun hintAtLine(fileName: String, document: Document, offset: Int): Hint? {
        val line = document.getLineNumber(offset.coerceIn(0, document.textLength))
        return cachedHints(fileName, document).firstOrNull { hint ->
            val span = hint.declaration.versionSpan
            span.end <= document.textLength && document.getLineNumber(span.start) == line
        }
    }
}
