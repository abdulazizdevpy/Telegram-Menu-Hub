package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.appPrefsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "telegram_menu_hub_prefs"
)

data class AppPreferences(
    val darkTheme: Boolean = true,
    val arabicLocale: Boolean = true,
    val previewAsUser: Boolean = false
)

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val ARABIC_LOCALE = booleanPreferencesKey("arabic_locale")
        val PREVIEW_AS_USER = booleanPreferencesKey("preview_as_user")
    }

    val preferencesFlow: Flow<AppPreferences> = context.appPrefsDataStore.data.map { prefs ->
        AppPreferences(
            darkTheme = prefs[Keys.DARK_THEME] ?: true,
            arabicLocale = prefs[Keys.ARABIC_LOCALE] ?: true,
            previewAsUser = prefs[Keys.PREVIEW_AS_USER] ?: false
        )
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        context.appPrefsDataStore.edit { it[Keys.DARK_THEME] = enabled }
    }

    suspend fun setArabicLocale(enabled: Boolean) {
        context.appPrefsDataStore.edit { it[Keys.ARABIC_LOCALE] = enabled }
    }

    suspend fun setPreviewAsUser(enabled: Boolean) {
        context.appPrefsDataStore.edit { it[Keys.PREVIEW_AS_USER] = enabled }
    }
}
