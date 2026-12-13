package dev.upgradehints

import com.intellij.DynamicBundle
import dev.upgradehints.settings.UpgradeHintsSettings
import org.jetbrains.annotations.Nls
import org.jetbrains.annotations.PropertyKey
import java.text.MessageFormat
import java.util.Locale
import java.util.ResourceBundle

const val BUNDLE = "messages.UpgradeHintsBundle"

/**
 * The plugin's texts, in English or Italian.
 *
 * The language is the one picked in the plugin's settings. On "auto" it follows the IDE's language
 * when that is not English, otherwise the operating system's, since IntelliJ has no Italian language pack.
 */
object UpgradeHintsBundle {
    val SUPPORTED: List<String> = listOf("en", "it")

    fun locale(): Locale {
        val chosen = runCatching { UpgradeHintsSettings.getInstance().state.language }.getOrNull() ?: AUTO
        if (chosen != AUTO) return Locale.forLanguageTag(chosen)
        val ide = runCatching { DynamicBundle.getLocale() }.getOrNull()
        val language = ide?.language?.takeIf { it != "en" && it.isNotEmpty() } ?: Locale.getDefault().language
        return if (language in SUPPORTED) Locale.forLanguageTag(language) else Locale.ENGLISH
    }

    @Nls
    fun message(@PropertyKey(resourceBundle = BUNDLE) key: String, vararg params: Any): String {
        val locale = locale()
        val bundle = ResourceBundle.getBundle(
            BUNDLE, locale, UpgradeHintsBundle::class.java.classLoader,
            ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES),
        )
        return MessageFormat(bundle.getString(key), locale).format(params)
    }

    const val AUTO = "auto"
}
