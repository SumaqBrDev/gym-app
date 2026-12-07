package com.stratai.gym.saas.core.i18n

import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat

/** Applies the gym language to the whole app. */
object AppLocale {
    /** The tags the app ships translations for; anything else falls back to the default (English). */
    val supported = setOf("en", "es", "pt-BR")

    /** The tag to apply for a `/me` locale, or null when the app has no translation for it. */
    fun tagFor(meLocale: String): String? = meLocale.takeIf { it in supported }

    /**
     * Sets the per-app locale (the platform LocaleManager on Android 13+, AppCompat's storage before). It is a no-op
     * when the locale is already applied, because changing it recreates the activity.
     */
    fun apply(meLocale: String) {
        val tag = tagFor(meLocale) ?: return
        val requested = LocaleListCompat.forLanguageTags(tag)
        if (AppCompatDelegate.getApplicationLocales() != requested) AppCompatDelegate.setApplicationLocales(requested)
    }
}
