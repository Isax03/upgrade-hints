package dev.upgradehints.repo

import dev.upgradehints.model.Coordinate

object MavenMetadata {
    private val VERSIONS_BLOCK = Regex("<versions>([\\s\\S]*?)</versions>")
    private val VERSION = Regex("<version>\\s*([^<\\s]+)\\s*</version>")

    /** The versions listed in a `maven-metadata.xml`, in file order. */
    fun parseVersions(xml: String): List<String> {
        val block = VERSIONS_BLOCK.find(xml)?.groupValues?.get(1) ?: return emptyList()
        return VERSION.findAll(block).map { it.groupValues[1] }.toList()
    }

    fun url(repository: String, coordinate: Coordinate): String =
        "${repository.trimEnd('/')}/${coordinate.group.replace('.', '/')}/${coordinate.artifact}/maven-metadata.xml"
}

sealed interface FetchResult {
    data class Found(val versions: List<String>) : FetchResult
    data object NotFound : FetchResult
    data class Failed(val message: String) : FetchResult
}
