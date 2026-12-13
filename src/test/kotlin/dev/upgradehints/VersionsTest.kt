package dev.upgradehints

import dev.upgradehints.model.UpdateType
import dev.upgradehints.repo.MavenMetadata
import dev.upgradehints.version.Upgrades
import dev.upgradehints.version.Versions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionsTest {

    @Test
    fun `finds the best major, minor and patch`() {
        val available = listOf("1.0.0", "1.0.1", "1.0.5", "1.1.0", "1.4.2", "2.0.0", "3.1.0", "3.2.0-RC1")
        assertEquals(
            Upgrades(major = "3.1.0", minor = "1.4.2", patch = "1.0.5", currentExists = true),
            Versions.computeUpgrades("1.0.1", available),
        )
    }

    @Test
    fun `nothing when already on the newest`() {
        assertTrue(Versions.computeUpgrades("2.0.0", listOf("1.0.0", "2.0.0", "2.1.0-beta1")).isEmpty)
    }

    @Test
    fun `prereleases are offered only to prerelease users`() {
        val available = listOf("1.0.0", "2.0.0-alpha1", "2.0.0-beta2")
        assertNull(Versions.computeUpgrades("1.0.0", available).prerelease)
        assertEquals("2.0.0-beta2", Versions.computeUpgrades("2.0.0-alpha1", available).prerelease)
    }

    @Test
    fun `a release of the same version is a patch for an RC user`() {
        val upgrades = Versions.computeUpgrades("2.1.0-RC2", listOf("2.1.0-RC1", "2.1.0-RC2", "2.1.0"))
        assertEquals("2.1.0", upgrades.patch)
        assertNull(upgrades.prerelease)
    }

    @Test
    fun `recognises common prerelease spellings`() {
        listOf("1.0-alpha1", "1.0.0-M3", "2.0.0-Beta2", "1.20.0-rc01", "6.0.0-SNAPSHOT", "1.9.0-dev-1234", "3.0.0-preview1", "1.0.0-alpha.1")
            .forEach { assertTrue(it, Versions.isPrerelease(it)) }
        listOf("1.0.0", "33.0.0-jre", "33.0.0-android", "5.3.0.RELEASE", "1.2.3-final")
            .forEach { assertFalse(it, Versions.isPrerelease(it)) }
    }

    @Test
    fun `keeps guava flavors apart`() {
        val available = listOf("32.0.0-jre", "32.0.0-android", "33.3.1-jre", "33.3.1-android")
        assertEquals("33.3.1-jre", Versions.computeUpgrades("32.0.0-jre", available).major)
        assertEquals("33.3.1-android", Versions.computeUpgrades("32.0.0-android", available).major)
    }

    @Test
    fun `old spring RELEASE suffix upgrades to plain versions`() {
        val available = listOf("5.3.0.RELEASE", "5.3.39", "6.2.0")
        val upgrades = Versions.computeUpgrades("5.3.0.RELEASE", available)
        assertEquals("6.2.0", upgrades.major)
        assertEquals("5.3.39", upgrades.patch)
    }

    @Test
    fun `skips date-like versions`() {
        val upgrades = Versions.computeUpgrades("2.11.0", listOf("2.11.0", "2.18.0", "20030203.000550"))
        assertEquals("2.18.0", upgrades.minor)
        assertNull(upgrades.major)
    }

    @Test
    fun `reports a current version that does not exist`() {
        assertFalse(Versions.computeUpgrades("1.0.9", listOf("1.0.0", "1.1.0")).currentExists)
    }

    @Test
    fun `classifies upgrades`() {
        assertEquals(UpdateType.MAJOR, Versions.classify("1.2.3", "2.0.0"))
        assertEquals(UpdateType.MINOR, Versions.classify("1.2.3", "1.3.0"))
        assertEquals(UpdateType.PATCH, Versions.classify("1.2.3", "1.2.4"))
        assertEquals(UpdateType.PATCH, Versions.classify("1.2", "1.2.1"))
        assertEquals(UpdateType.PRERELEASE, Versions.classify("1.2.3", "1.3.0-RC1"))
    }

    @Test
    fun `plain versions only`() {
        listOf("1.0", "1.0.0-jre", "2.0.0-RC1").forEach { assertTrue(it, Versions.isPlain(it)) }
        listOf("1.+", "[1.0,2.0)", "\${v}", "latest.release", "1.0!!", "").forEach { assertFalse(it, Versions.isPlain(it)) }
    }

    @Test
    fun `parses maven metadata`() {
        val xml = """
            <metadata>
              <groupId>org.jetbrains.kotlin.jvm</groupId>
              <version>2.5.0</version>
              <versioning>
                <latest>2.5.0</latest>
                <versions>
                  <version>2.4.0</version>
                  <version> 2.5.0 </version>
                </versions>
              </versioning>
            </metadata>
        """.trimIndent()
        assertEquals(listOf("2.4.0", "2.5.0"), MavenMetadata.parseVersions(xml))
    }
}
