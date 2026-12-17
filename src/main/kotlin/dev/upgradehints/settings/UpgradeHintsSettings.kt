package dev.upgradehints.settings

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import com.intellij.util.xmlb.XmlSerializerUtil

@Service(Service.Level.APP)
@State(name = "UpgradeHintsSettings", storages = [Storage("upgradeHints.xml")])
class UpgradeHintsSettings : PersistentStateComponent<UpgradeHintsSettings.SettingsState> {

    class SettingsState {
        var enabled: Boolean = true
        /** Off: the inspection keeps its quick fixes in the editor but no longer underlines the version. */
        var reportAsWarning: Boolean = true
        var hintFormat: String = DEFAULT_FORMAT
        var repositories: MutableList<String> = DEFAULT_REPOSITORIES.toMutableList()
        var ignorePatterns: MutableList<String> = mutableListOf()
        var cacheMinutes: Int = 60
        /** "auto", or a language tag from [dev.upgradehints.UpgradeHintsBundle.SUPPORTED]. */
        var language: String = "auto"
    }

    private var state = SettingsState()

    override fun getState(): SettingsState = state

    override fun loadState(state: SettingsState) {
        XmlSerializerUtil.copyBean(state, this.state)
    }

    /** Patterns that compile, matched against `group:artifact`. Bad patterns are skipped. */
    fun ignoreRegexes(): List<Regex> =
        state.ignorePatterns.mapNotNull { runCatching { Regex(it) }.getOrNull() }

    fun format(version: String): String =
        (state.hintFormat.takeIf { it.contains("%s") } ?: DEFAULT_FORMAT).replace("%s", version)

    companion object {
        const val DEFAULT_FORMAT = "→ %s"

        /** Used for Gradle libraries when the build declares no repositories. */
        val DEFAULT_REPOSITORIES = listOf(
            "https://repo.maven.apache.org/maven2",
            "https://dl.google.com/dl/android/maven2",
        )

        fun getInstance(): UpgradeHintsSettings = service()
    }
}
