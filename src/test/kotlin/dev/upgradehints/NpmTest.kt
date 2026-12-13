package dev.upgradehints

import dev.upgradehints.model.Coordinate
import dev.upgradehints.parse.PackageJsonParser
import dev.upgradehints.repo.NpmMetadata
import dev.upgradehints.version.SemVer
import dev.upgradehints.version.Upgrades
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NpmTest {

    @Test
    fun `semver ordering`() {
        val sorted = listOf("1.0.0", "1.0.0-alpha", "1.0.0-alpha.1", "1.0.0-alpha.beta", "1.0.0-beta", "1.0.0-beta.2", "1.0.0-beta.11", "1.0.0-rc.1", "0.9.9", "1.0.1")
            .sortedWith { a, b -> SemVer.compare(a, b) }
        assertEquals(
            listOf("0.9.9", "1.0.0-alpha", "1.0.0-alpha.1", "1.0.0-alpha.beta", "1.0.0-beta", "1.0.0-beta.2", "1.0.0-beta.11", "1.0.0-rc.1", "1.0.0", "1.0.1"),
            sorted,
        )
    }

    @Test
    fun `any suffix is a prerelease`() {
        assertTrue(SemVer.isPrerelease("2.0.0-next.3"))
        assertTrue(SemVer.isPrerelease("0.0.0-insiders.abc123"))
        assertFalse(SemVer.isPrerelease("2.0.0+build.5"))
    }

    @Test
    fun `npm upgrades`() {
        val available = listOf("4.17.0", "4.17.21", "4.18.0", "5.0.0-beta.1", "5.0.0", "5.1.0", "6.0.0-rc.1")
        assertEquals(Upgrades(major = "5.1.0", minor = "4.18.0", patch = "4.17.21"), SemVer.computeUpgrades("4.17.0", available))
        assertNull(SemVer.computeUpgrades("5.1.0", available).prerelease)
        assertEquals("6.0.0-rc.1", SemVer.computeUpgrades("6.0.0-rc.0", available + "6.0.0-rc.0").prerelease)
    }

    @Test
    fun `package json`() {
        val text = """
            {
              "name": "app",
              "version": "1.0.0",
              "scripts": { "build": "tsc" },
              "dependencies": {
                "react": "^18.2.0",
                "@babel/core": "~7.22.5",
                "lodash": "4.17.0",
                "left-pad": ">=1.1.0",
                "range": "^1.0.0 || ^2.0.0",
                "tag": "latest",
                "local": "workspace:*",
                "alias": "npm:other@1.0.0",
                "partial": "^1.2",
                "git": "github:user/repo"
              },
              "devDependencies": { "typescript": "5.3.3" },
              "peerDependencies": { "react-dom": "^18.0.0" },
              "files": ["dist", "lib"]
            }
        """.trimIndent()

        val declarations = PackageJsonParser.parse(text)
        assertEquals(
            listOf("react=18.2.0", "@babel/core=7.22.5", "lodash=4.17.0", "left-pad=1.1.0", "typescript=5.3.3"),
            declarations.map { d ->
                assertEquals(d.version, text.substring(d.versionSpan.start, d.versionSpan.end))
                "${d.label}=${d.version}"
            },
        )
        assertEquals(Coordinate.npm("@babel/core"), declarations[1].coordinates.single())
        assertEquals("@babel", declarations[1].coordinates.single().npmScope)
    }

    @Test
    fun `broken json gives nothing`() {
        assertTrue(PackageJsonParser.parse("{ \"dependencies\": { \"a\": ").isEmpty())
    }

    @Test
    fun `registry document`() {
        val json = """{"name":"x","dist-tags":{"latest":"1.1.0"},"versions":{"1.0.0":{"name":"x"},"1.0.1":{"name":"x","deprecated":"broken"},"1.1.0":{"name":"x"}}}"""
        assertEquals(listOf("1.0.0", "1.1.0"), NpmMetadata.parseVersions(json))
        assertEquals("https://r.example.com/npm/@babel%2Fcore", NpmMetadata.url("https://r.example.com/npm/", "@babel/core"))
        assertEquals("https://registry.npmjs.org/react", NpmMetadata.url("https://registry.npmjs.org", "react"))
    }
}
