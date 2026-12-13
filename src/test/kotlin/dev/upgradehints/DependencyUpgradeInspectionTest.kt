package dev.upgradehints

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.upgradehints.inspection.DependencyUpgradeInspection
import dev.upgradehints.model.Coordinate
import dev.upgradehints.repo.FetchResult
import dev.upgradehints.repo.MetadataService

class DependencyUpgradeInspectionTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        dev.upgradehints.settings.UpgradeHintsSettings.getInstance().state.language = "en"
        val metadata = MetadataService.getInstance()
        metadata.clear()
        metadata.putForTests(Coordinate("junit", "junit"), FetchResult.Found(listOf("4.12", "4.13", "4.13.2", "5.0.0")))
        metadata.putForTests(Coordinate("org.slf4j", "slf4j-api"), FetchResult.Found(listOf("2.0.9", "2.0.20")))
        myFixture.enableInspections(DependencyUpgradeInspection())
    }

    override fun tearDown() {
        try {
            MetadataService.getInstance().clear()
        } finally {
            dev.upgradehints.settings.UpgradeHintsSettings.getInstance().state.language = dev.upgradehints.UpgradeHintsBundle.AUTO
            super.tearDown()
        }
    }

    private val pom = """
        <project><dependencies>
          <dependency><groupId>junit</groupId><artifactId>junit</artifactId><version>4.12</version></dependency>
          <dependency><groupId>org.slf4j</groupId><artifactId>slf4j-api</artifactId><version>2.0.20</version></dependency>
        </dependencies></project>
    """.trimIndent()

    fun `test reports upgradable versions only`() {
        myFixture.configureByText("pom.xml", pom)
        val problems = myFixture.doHighlighting(HighlightSeverity.WEAK_WARNING)
            .filter { it.description?.startsWith("Newer version") == true }
        assertEquals(1, problems.size)
        val problem = problems.single()
        assertEquals("Newer version available for junit:junit: major 5.0.0, minor 4.13.2", problem.description)
        assertEquals("4.12", myFixture.editor.document.text.substring(problem.startOffset, problem.endOffset))
        assertEquals(HighlightSeverity.WEAK_WARNING, problem.severity)
    }

    fun `test quick fix upgrades and intentions do not duplicate it`() {
        myFixture.configureByText("pom.xml", pom.replace("<version>4.12</version>", "<version>4.1<caret>2</version>"))
        val names = myFixture.availableIntentions.map { it.text }
        assertEquals(1, names.count { it == "Upgrade junit:junit to 4.13.2 (minor)" })
        myFixture.launchAction(myFixture.findSingleIntention("Upgrade junit:junit to 4.13.2 (minor)"))
        assertTrue(myFixture.editor.document.text.contains("<version>4.13.2</version>"))
    }

    fun `test package json upgrade keeps the range prefix`() {
        MetadataService.getInstance().putForTests(
            Coordinate.npm("react"),
            FetchResult.Found(listOf("18.2.0", "18.3.1", "19.0.0", "19.1.0-canary.1")),
        )
        myFixture.configureByText("package.json", "{\n  \"dependencies\": {\n    \"react\": \"^18.2<caret>.0\"\n  }\n}\n")
        val problem = myFixture.doHighlighting(HighlightSeverity.WEAK_WARNING).single { it.description?.startsWith("Newer version") == true }
        assertEquals("Newer version available for react: major 19.0.0, minor 18.3.1", problem.description)
        myFixture.launchAction(myFixture.findSingleIntention("Upgrade react to 18.3.1 (minor)"))
        assertTrue(myFixture.editor.document.text.contains("\"react\": \"^18.3.1\""))
    }

    fun `test messages follow the chosen language`() {
        MetadataService.getInstance().putForTests(
            Coordinate.npm("react"),
            FetchResult.Found(listOf("18.2.0", "18.3.1", "19.0.0")),
        )
        dev.upgradehints.settings.UpgradeHintsSettings.getInstance().state.language = "it"
        myFixture.configureByText("package.json", "{\n  \"dependencies\": {\n    \"react\": \"^18.2<caret>.0\"\n  }\n}\n")
        val problem = myFixture.doHighlighting(HighlightSeverity.WEAK_WARNING).single { it.description?.startsWith("Versione") == true }
        assertEquals("Versione più recente disponibile per react: major 19.0.0, minor 18.3.1", problem.description)
        assertNotNull(myFixture.availableIntentions.find { it.text == "Aggiorna react a 18.3.1 (minor)" })
    }

    fun `test files that are not dependency files are skipped`() {
        myFixture.configureByText("other.xml", pom)
        assertTrue(myFixture.doHighlighting().none { it.description?.startsWith("Newer version") == true })
    }
}
