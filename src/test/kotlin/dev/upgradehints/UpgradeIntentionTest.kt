package dev.upgradehints

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.upgradehints.model.Coordinate
import dev.upgradehints.repo.FetchResult
import dev.upgradehints.repo.MetadataService

class UpgradeIntentionTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        dev.upgradehints.settings.UpgradeHintsSettings.getInstance().state.language = "en"
        val metadata = MetadataService.getInstance()
        metadata.clear()
        metadata.putForTests(Coordinate("junit", "junit"), FetchResult.Found(listOf("4.12", "4.13", "4.13.2", "5.0.0")))
        metadata.putForTests(Coordinate("g", "a"), FetchResult.Found(listOf("1.0", "1.1", "2.0")))
        metadata.putForTests(Coordinate("g", "b"), FetchResult.Found(listOf("1.0", "1.1")))
    }

    override fun tearDown() {
        try {
            MetadataService.getInstance().clear()
        } finally {
            dev.upgradehints.settings.UpgradeHintsSettings.getInstance().state.language = dev.upgradehints.UpgradeHintsBundle.AUTO
            dev.upgradehints.settings.UpgradeHintsSettings.getInstance().state.reportAsWarning = true
            super.tearDown()
        }
    }

    fun `test offers every kind of upgrade on the caret line`() {
        myFixture.configureByText("libs.versions.toml", "[libraries]\njunit = \"junit:junit:4.<caret>12\"\n")
        val texts = myFixture.availableIntentions.map { it.text }
        assertContainsElements(
            texts,
            "Upgrade junit:junit to 5.0.0 (major)",
            "Upgrade junit:junit to 4.13.2 (minor)",
            "Open junit:junit on Maven Central",
        )
    }

    fun `test applies a minor upgrade in a pom`() {
        myFixture.configureByText(
            "pom.xml",
            "<project><dependencies><dependency>\n<groupId>junit</groupId><artifactId>junit</artifactId><version>4.1<caret>2</version>\n</dependency></dependencies></project>",
        )
        myFixture.launchAction(myFixture.findSingleIntention("Upgrade junit:junit to 4.13.2 (minor)"))
        assertTrue(myFixture.editor.document.text.contains("<version>4.13.2</version>"))
    }

    fun `test shared version only proposes versions all artifacts have`() {
        myFixture.configureByText(
            "libs.versions.toml",
            "[versions]\nv = \"1.<caret>0\"\n[libraries]\na = { module = \"g:a\", version.ref = \"v\" }\nb = { module = \"g:b\", version.ref = \"v\" }\n",
        )
        val texts = myFixture.availableIntentions.map { it.text }
        assertContainsElements(texts, "Upgrade 'v' to 1.1 (minor)")
        assertFalse(texts.any { it.contains("2.0") })
    }

    fun `test gradle variable upgraded from the line of an artifact that uses it`() {
        myFixture.configureByText(
            "build.gradle",
            "def v = \"1.0\"\ndependencies {\n    implementation \"g:a:${'$'}v<caret>\"\n    implementation \"g:b:${'$'}{v}\"\n}\n",
        )
        val texts = myFixture.availableIntentions.map { it.text }
        assertFalse(texts.any { it.contains("2.0") })
        myFixture.launchAction(myFixture.findSingleIntention("Upgrade 'v' to 1.1 (minor)"))
        assertTrue(myFixture.editor.document.text.startsWith("def v = \"1.1\""))
    }

    fun `test inspection says which artifact holds a shared version back`() {
        myFixture.enableInspections(dev.upgradehints.inspection.DependencyUpgradeInspection())
        myFixture.configureByText(
            "build.gradle",
            "def v = \"1.0\"\ndependencies {\n    implementation \"g:a:${'$'}v\"\n    implementation \"g:b:${'$'}v\"\n}\n",
        )
        val problem = myFixture.doHighlighting(com.intellij.lang.annotation.HighlightSeverity.WEAK_WARNING)
            .single { it.description?.startsWith("Newer version") == true }
        assertEquals("Newer version available for 'v': minor 1.1; 2.0 held back by b", problem.description)
    }

    fun `test inspection without warning keeps only the quick fix`() {
        dev.upgradehints.settings.UpgradeHintsSettings.getInstance().state.reportAsWarning = false
        myFixture.enableInspections(dev.upgradehints.inspection.DependencyUpgradeInspection())
        myFixture.configureByText("libs.versions.toml", "[libraries]\njunit = \"junit:junit:4.<caret>12\"\n")
        val warnings = myFixture.doHighlighting(com.intellij.lang.annotation.HighlightSeverity.WEAK_WARNING)
        assertFalse(warnings.any { it.description?.startsWith("Newer version") == true })
        assertTrue(myFixture.availableIntentions.any { it.text.startsWith("Upgrade junit") })
    }

    fun `test shared version waits for an artifact whose lookup failed`() {
        MetadataService.getInstance().putForTests(Coordinate("g", "b"), FetchResult.Failed("timeout"))
        myFixture.configureByText(
            "libs.versions.toml",
            "[versions]\nv = \"1.<caret>0\"\n[libraries]\na = { module = \"g:a\", version.ref = \"v\" }\nb = { module = \"g:b\", version.ref = \"v\" }\n",
        )
        assertFalse(myFixture.availableIntentions.any { it.text.startsWith("Upgrade 'v'") })
    }

    fun `test no intention off a dependency line`() {
        myFixture.configureByText("libs.versions.toml", "[libr<caret>aries]\njunit = \"junit:junit:4.12\"\n")
        assertFalse(myFixture.availableIntentions.any { it.text.startsWith("Upgrade junit") })
    }
}
