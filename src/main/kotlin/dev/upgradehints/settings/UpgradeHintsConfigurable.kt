package dev.upgradehints.settings

import dev.upgradehints.UpgradeHintsBundle
import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.dsl.builder.AlignX
import dev.upgradehints.textRenderer
import com.intellij.ui.dsl.builder.bindIntText
import com.intellij.ui.dsl.builder.bindItem
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.builder.rows
import dev.upgradehints.hints.UpgradeHintsManager
import dev.upgradehints.repo.MetadataService
import dev.upgradehints.repo.sources.RepositoryResolver
import java.util.Locale

class UpgradeHintsConfigurable : BoundConfigurable(UpgradeHintsBundle.message("settings.display.name")) {

    override fun createPanel(): DialogPanel {
        val state = UpgradeHintsSettings.getInstance().state
        return panel {
            row {
                checkBox(UpgradeHintsBundle.message("settings.enabled"))
                    .bindSelected(state::enabled)
            }
            row {
                checkBox(UpgradeHintsBundle.message("settings.warning"))
                    .bindSelected(state::reportAsWarning)
                    .comment(UpgradeHintsBundle.message("settings.warning.comment"))
            }
            row(UpgradeHintsBundle.message("settings.language")) {
                val languages = listOf(UpgradeHintsBundle.AUTO) + UpgradeHintsBundle.SUPPORTED
                comboBox(languages, textRenderer<String> { languageName(it) })
                    .bindItem({ state.language }, { state.language = it ?: UpgradeHintsBundle.AUTO })
            }
            row(UpgradeHintsBundle.message("settings.format")) {
                textField()
                    .bindText(state::hintFormat)
                    .comment(UpgradeHintsBundle.message("settings.format.comment"))
            }
            row(UpgradeHintsBundle.message("settings.cache")) {
                intTextField(1..10_080).bindIntText(state::cacheMinutes)
            }
            row {
                label(UpgradeHintsBundle.message("settings.repositories"))
            }
            row {
                textArea()
                    .rows(5)
                    .align(AlignX.FILL)
                    .bindText({ state.repositories.joinToString("\n") }, { state.repositories = lines(it) })
                    .comment(UpgradeHintsBundle.message("settings.repositories.comment"))
            }
            row {
                label(UpgradeHintsBundle.message("settings.ignore"))
            }
            row {
                textArea()
                    .rows(4)
                    .align(AlignX.FILL)
                    .bindText({ state.ignorePatterns.joinToString("\n") }, { state.ignorePatterns = lines(it) })
                    .comment(UpgradeHintsBundle.message("settings.ignore.comment"))
            }
        }
    }

    override fun apply() {
        super.apply()
        MetadataService.getInstance().clear()
        RepositoryResolver.clear()
        UpgradeHintsManager.refreshAllProjects()
        ProjectManager.getInstance().openProjects
            .filterNot { it.isDisposed }
            .forEach { DaemonCodeAnalyzer.getInstance(it).restart("Dependency Upgrade Hints settings changed") }
    }

    /** Each language in its own language, so it can be found whatever the current one is. */
    private fun languageName(tag: String): String =
        if (tag == UpgradeHintsBundle.AUTO) UpgradeHintsBundle.message("settings.language.auto")
        else Locale.forLanguageTag(tag).let { it.getDisplayLanguage(it).replaceFirstChar { c -> c.titlecase(it) } }

    private fun lines(text: String): MutableList<String> =
        text.lines().map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
}
