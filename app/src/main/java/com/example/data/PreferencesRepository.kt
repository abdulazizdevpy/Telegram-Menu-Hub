package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.appPrefsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "telegram_menu_hub_prefs"
)

data class AppPreferences(
    val darkTheme: Boolean = true,
    val arabicLocale: Boolean = true,
    val dismissedUpdateRelease: Int = 0,
    val handledUpdateRelease: Int = 0,
    val reduceMotion: Boolean = false,
    val hapticFeedback: Boolean = true,
    val favoritePostKeys: Set<String> = emptySet()
) {
    val lastAcknowledgedRelease: Int
        get() = maxOf(dismissedUpdateRelease, handledUpdateRelease)
}

data class SavedMenuNavigationState(
    val currentPath: List<Int> = emptyList(),
    val historyStack: List<List<Int>> = listOf(emptyList())
)

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val ARABIC_LOCALE = booleanPreferencesKey("arabic_locale")
        val LAST_MENU_PATH = stringPreferencesKey("last_menu_path")
        val MENU_HISTORY_STACK = stringPreferencesKey("menu_history_stack")
        val DISMISSED_UPDATE_RELEASE = intPreferencesKey("dismissed_update_release")
        val HANDLED_UPDATE_RELEASE = intPreferencesKey("handled_update_release")
        val REDUCE_MOTION = booleanPreferencesKey("reduce_motion")
        val HAPTIC_FEEDBACK = booleanPreferencesKey("haptic_feedback")
        val FAVORITE_POST_KEYS = stringPreferencesKey("favorite_post_keys")
    }

    val preferencesFlow: Flow<AppPreferences> = context.appPrefsDataStore.data.map { prefs ->
        val rawFavorites = prefs[Keys.FAVORITE_POST_KEYS].orEmpty()
        val favSet = if (rawFavorites.isBlank()) {
            emptySet()
        } else {
            rawFavorites.split("\n").mapNotNull { it.trim().takeIf(String::isNotEmpty) }.toSet()
        }
        AppPreferences(
            darkTheme = prefs[Keys.DARK_THEME] ?: true,
            arabicLocale = prefs[Keys.ARABIC_LOCALE] ?: true,
            dismissedUpdateRelease = prefs[Keys.DISMISSED_UPDATE_RELEASE] ?: 0,
            handledUpdateRelease = prefs[Keys.HANDLED_UPDATE_RELEASE] ?: 0,
            reduceMotion = prefs[Keys.REDUCE_MOTION] ?: false,
            hapticFeedback = prefs[Keys.HAPTIC_FEEDBACK] ?: true,
            favoritePostKeys = favSet
        )
    }

    suspend fun readSavedNavigationState(): SavedMenuNavigationState {
        val prefs = context.appPrefsDataStore.data.first()
        val currentPath = decodePath(prefs[Keys.LAST_MENU_PATH].orEmpty())
        val rawStack = prefs[Keys.MENU_HISTORY_STACK]
        val parsedStack = if (rawStack != null) {
            rawStack.split("|").map { decodePath(it) }.ifEmpty { listOf(emptyList()) }
        } else {
            buildAncestorStack(currentPath)
        }
        val normalizedStack = if (parsedStack.lastOrNull() == currentPath) {
            parsedStack
        } else {
            parsedStack + listOf(currentPath)
        }
        return SavedMenuNavigationState(
            currentPath = currentPath,
            historyStack = normalizedStack
        )
    }

    suspend fun saveNavigationState(currentPath: List<Int>, historyStack: List<List<Int>>) {
        val trimmedStack = historyStack.takeLast(40).ifEmpty { listOf(currentPath) }
        context.appPrefsDataStore.edit { prefs ->
            prefs[Keys.LAST_MENU_PATH] = encodePath(currentPath)
            prefs[Keys.MENU_HISTORY_STACK] = trimmedStack.joinToString("|") { encodePath(it) }
        }
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        context.appPrefsDataStore.edit { it[Keys.DARK_THEME] = enabled }
    }

    suspend fun setArabicLocale(enabled: Boolean) {
        context.appPrefsDataStore.edit { it[Keys.ARABIC_LOCALE] = enabled }
    }

    suspend fun setReduceMotion(enabled: Boolean) {
        context.appPrefsDataStore.edit { it[Keys.REDUCE_MOTION] = enabled }
    }

    suspend fun setHapticFeedback(enabled: Boolean) {
        context.appPrefsDataStore.edit { it[Keys.HAPTIC_FEEDBACK] = enabled }
    }

    suspend fun toggleFavoritePost(postKey: String): Boolean {
        if (postKey.isBlank()) return false
        var nowLiked = false
        context.appPrefsDataStore.edit { prefs ->
            val current = prefs[Keys.FAVORITE_POST_KEYS]
                .orEmpty()
                .split("\n")
                .mapNotNull { it.trim().takeIf(String::isNotEmpty) }
                .toMutableSet()
            nowLiked = if (postKey in current) {
                current.remove(postKey)
                false
            } else {
                current.add(postKey)
                true
            }
            prefs[Keys.FAVORITE_POST_KEYS] = current.joinToString("\n")
        }
        return nowLiked
    }

    suspend fun setDismissedUpdateRelease(releaseNumber: Int) {
        if (releaseNumber <= 0) return
        context.appPrefsDataStore.edit { prefs ->
            val current = prefs[Keys.DISMISSED_UPDATE_RELEASE] ?: 0
            if (releaseNumber > current) {
                prefs[Keys.DISMISSED_UPDATE_RELEASE] = releaseNumber
            }
        }
    }

    suspend fun setHandledUpdateRelease(releaseNumber: Int) {
        if (releaseNumber <= 0) return
        context.appPrefsDataStore.edit { prefs ->
            val current = prefs[Keys.HANDLED_UPDATE_RELEASE] ?: 0
            if (releaseNumber > current) {
                prefs[Keys.HANDLED_UPDATE_RELEASE] = releaseNumber
            }
        }
    }

    private fun encodePath(path: List<Int>): String = path.joinToString(",")

    private fun decodePath(raw: String): List<Int> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        return trimmed.split(",").mapNotNull { it.trim().toIntOrNull()?.takeIf { idx -> idx >= 0 } }
    }

    private fun buildAncestorStack(path: List<Int>): List<List<Int>> {
        val result = mutableListOf<List<Int>>(emptyList())
        for (i in 1..path.size) {
            result.add(path.subList(0, i))
        }
        return result
    }
}
