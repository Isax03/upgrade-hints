package dev.upgradehints.repo

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URLEncoder

object NpmMetadata {
    /** Accept header for the abbreviated metadata document, much smaller than the full one. */
    const val ACCEPT = "application/vnd.npm.install-v1+json; q=1.0, application/json; q=0.8"

    /** The registry URL of a package document. Scoped names keep the `@` and encode the slash. */
    fun url(registry: String, name: String): String {
        val encoded = if (name.startsWith("@")) "@" + URLEncoder.encode(name.substring(1), Charsets.UTF_8) else URLEncoder.encode(name, Charsets.UTF_8)
        return "${registry.trimEnd('/')}/$encoded"
    }

    /** The published versions of a package document, without the deprecated ones. */
    fun parseVersions(json: String): List<String> {
        val root = JsonParser.parseString(json) as? JsonObject ?: return emptyList()
        val versions = root.getAsJsonObject("versions") ?: return emptyList()
        return versions.entrySet()
            .filter { (_, data) -> !((data as? JsonObject)?.has("deprecated") ?: false) }
            .map { it.key }
    }
}
