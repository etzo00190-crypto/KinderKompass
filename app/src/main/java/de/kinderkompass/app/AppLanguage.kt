package de.kinderkompass.app

import android.content.Context
import androidx.compose.runtime.compositionLocalOf

/**
 * User-selected interface language. The choice is stored locally and does not
 * alter family data, account settings, or Supabase synchronization.
 */
enum class AppLanguage(val code: String, val displayName: String) {
    GERMAN("de", "Deutsch"),
    ENGLISH("en", "English");

    companion object {
        private const val PREFS = "kinderkompass_settings"
        private const val KEY_LANGUAGE = "app_language"

        fun load(context: Context): AppLanguage {
            val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_LANGUAGE, null)
            return entries.firstOrNull { it.code == saved }
                ?: if (java.util.Locale.getDefault().language == "en") ENGLISH else GERMAN
        }

        fun save(context: Context, language: AppLanguage) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LANGUAGE, language.code)
                .apply()
        }
    }
}

val LocalAppLanguage = compositionLocalOf { AppLanguage.GERMAN }

/** Small, explicit translation helper for Compose UI text. */
fun appText(language: AppLanguage, german: String, english: String): String =
    if (language == AppLanguage.ENGLISH) english else german
