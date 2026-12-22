package com.ahoura.literec.util

import android.content.Context
import android.content.res.Configuration
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.ahoura.literec.config.AppLanguage
import java.util.Locale

object LocaleHelper {

    private const val LRI = "\u2066"
    private const val PDI = "\u2069"

    /** Wraps LTR tokens (numbers, resolutions, bitrates, timers) so RTL Persian never scrambles them. */
    fun bidiLtr(text: String): String = "$LRI$text$PDI"

    fun applyLanguage(language: AppLanguage) {
        val list = if (language == AppLanguage.SYSTEM) {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(language.tag)
        }
        AppCompatDelegate.setApplicationLocales(list)
    }

    fun wrapContext(base: Context, language: AppLanguage): Context {
        if (language == AppLanguage.SYSTEM) return base
        val locale = Locale.forLanguageTag(language.tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }
}
