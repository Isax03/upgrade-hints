package dev.upgradehints.settings

import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.bindIntText
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.builder.rows
import dev.upgradehints.hints.UpgradeHintsManager
import dev.upgradehints.repo.MetadataService
import dev.upgradehints.repo.sources.RepositoryResolver

class UpgradeHintsConfigurable : BoundConfigurable("Dependency Upgrade Hints") {

    override fun createPanel(): DialogPanel {
        val state = UpgradeHintsSettings.getInstance().state
        return panel {
            row {
                checkBox("Show available upgrades in pom.xml, package.json, *.versions.toml and Gradle build files")
                    .bindSelected(state::enabled)
            }
            row("Hint format:") {
                textField()
                    .bindText(state::hintFormat)
                    .comment("%s is replaced by the version")
            }
            row("Cache duration (minutes):") {
                intTextField(1..10_080).bindIntText(state::cacheMinutes)
            }
            row {
                label("Fallback Maven repositories, one URL per line:")
            }
            row {
                textArea()
                    .rows(5)
                    .align(AlignX.FILL)
                    .bindText({ state.repositories.joinToString("\n") }, { state.repositories = lines(it) })
                    .comment("Used only when a Gradle build declares no repositories. Otherwise the repositories of the build are used: " +
                        "Gradle repositories { } blocks, pom.xml and ~/.m2/settings.xml (mirrors, servers), .npmrc and .yarnrc.yml, with their credentials.")
            }
            row {
                label("Ignore dependencies matching these regular expressions (on group:artifact), one per line:")
            }
            row {
                textArea()
                    .rows(4)
                    .align(AlignX.FILL)
                    .bindText({ state.ignorePatterns.joinToString("\n") }, { state.ignorePatterns = lines(it) })
                    .comment("Example: ^org\\.springframework\\.")
            }
        }
    }

    override fun apply() {
        super.apply()
        MetadataService.getInstance().clear()
        RepositoryResolver.clear()
        UpgradeHintsManager.refreshAllProjects()
    }

    private fun lines(text: String): MutableList<String> =
        text.lines().map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
}
