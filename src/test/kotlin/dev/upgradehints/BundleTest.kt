package dev.upgradehints

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Properties

class BundleTest {
    private fun load(name: String) = Properties().apply {
        BundleTest::class.java.classLoader.getResourceAsStream("messages/$name.properties")!!.reader(Charsets.UTF_8).use { load(it) }
    }

    @Test
    fun `english and italian have the same keys`() {
        val en = load("UpgradeHintsBundle").keys.map { it.toString() }.toSortedSet()
        val it = load("UpgradeHintsBundle_it").keys.map { it.toString() }.toSortedSet()
        assertEquals(en, it)
    }
}
