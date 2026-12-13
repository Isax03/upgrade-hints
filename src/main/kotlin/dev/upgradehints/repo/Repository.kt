package dev.upgradehints.repo

import dev.upgradehints.model.Coordinate
import java.util.Base64

/** How to authenticate to a repository. [toString] never shows the secret. */
sealed interface Auth {
    fun header(): String

    data class Basic(val username: String, val password: String) : Auth {
        override fun header() = "Basic " + Base64.getEncoder().encodeToString("$username:$password".toByteArray())
        override fun toString() = "Basic($username, ***)"
    }

    /** npm `_auth`: already `base64(user:password)`. */
    data class EncodedBasic(val encoded: String) : Auth {
        override fun header() = "Basic $encoded"
        override fun toString() = "EncodedBasic(***)"
    }

    data class Bearer(val token: String) : Auth {
        override fun header() = "Bearer $token"
        override fun toString() = "Bearer(***)"
    }
}

/** Where versions are looked up. */
sealed interface Repository {
    val url: String
    val auth: Auth?

    /** A Maven repository: `http(s)://` with `maven-metadata.xml`, or a `file:` directory such as mavenLocal. */
    data class Maven(override val url: String, override val auth: Auth? = null) : Repository {
        val isLocal: Boolean get() = url.startsWith("file:")
    }

    /** An npm registry. */
    data class Npm(override val url: String, override val auth: Auth? = null) : Repository

    companion object {
        const val MAVEN_CENTRAL = "https://repo.maven.apache.org/maven2"
        const val GOOGLE = "https://dl.google.com/dl/android/maven2"
        const val GRADLE_PLUGIN_PORTAL = "https://plugins.gradle.org/m2"
        const val NPM_REGISTRY = "https://registry.npmjs.org"

        fun normalize(url: String) = url.trim().trimEnd('/')
    }
}

/** A package together with the repositories to ask about it. The cache key of the metadata service. */
data class FetchKey(val coordinate: Coordinate, val repositories: List<Repository>)

/** The repositories that apply to the packages of one dependency file. */
fun interface RepositoryContext {
    fun repositoriesFor(coordinate: Coordinate): List<Repository>

    fun keyFor(coordinate: Coordinate) = FetchKey(coordinate, repositoriesFor(coordinate))
}
