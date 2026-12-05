package com.example.data.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.vendosDataStore: DataStore<Preferences> by preferencesDataStore(name = "vendos_editor_prefs")

data class UserSettings(
    val linkedTreeUri: String? = null,
    val linkedSingleFileUri: String? = null,
    val linkedLocalPath: String? = null,
    val linkedLabel: String = "",
    val lastProfileId: String? = null,
    val autoBackupBeforeSave: Boolean = true,
    val darkTheme: Boolean = true,
    val autoCheckUpdates: Boolean = true,
    val customUpdateRepo: String = ""
)

class EditorPreferences(private val context: Context) {

    private object Keys {
        val LINKED_TREE_URI = stringPreferencesKey("linked_tree_uri")
        val LINKED_SINGLE_FILE_URI = stringPreferencesKey("linked_single_file_uri")
        val LINKED_LOCAL_PATH = stringPreferencesKey("linked_local_path")
        val LINKED_LABEL = stringPreferencesKey("linked_label")
        val LAST_PROFILE_ID = stringPreferencesKey("last_profile_id")
        val AUTO_BACKUP_BEFORE_SAVE = booleanPreferencesKey("auto_backup_before_save")
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        val CUSTOM_UPDATE_REPO = stringPreferencesKey("custom_update_repo")
    }

    val settingsFlow: Flow<UserSettings> = context.vendosDataStore.data.map { prefs ->
        UserSettings(
            linkedTreeUri = prefs[Keys.LINKED_TREE_URI],
            linkedSingleFileUri = prefs[Keys.LINKED_SINGLE_FILE_URI],
            linkedLocalPath = prefs[Keys.LINKED_LOCAL_PATH],
            linkedLabel = prefs[Keys.LINKED_LABEL] ?: "",
            lastProfileId = prefs[Keys.LAST_PROFILE_ID],
            autoBackupBeforeSave = prefs[Keys.AUTO_BACKUP_BEFORE_SAVE] ?: true,
            darkTheme = prefs[Keys.DARK_THEME] ?: true,
            autoCheckUpdates = prefs[Keys.AUTO_CHECK_UPDATES] ?: true,
            customUpdateRepo = prefs[Keys.CUSTOM_UPDATE_REPO] ?: ""
        )
    }

    suspend fun saveLinkedTree(uriString: String, label: String) {
        context.vendosDataStore.edit { prefs ->
            prefs[Keys.LINKED_TREE_URI] = uriString
            prefs.remove(Keys.LINKED_SINGLE_FILE_URI)
            prefs.remove(Keys.LINKED_LOCAL_PATH)
            prefs[Keys.LINKED_LABEL] = label
        }
    }

    suspend fun saveLinkedSingleFile(uriString: String, label: String) {
        context.vendosDataStore.edit { prefs ->
            prefs[Keys.LINKED_SINGLE_FILE_URI] = uriString
            prefs.remove(Keys.LINKED_TREE_URI)
            prefs.remove(Keys.LINKED_LOCAL_PATH)
            prefs[Keys.LINKED_LABEL] = label
        }
    }

    suspend fun saveLinkedLocalPath(path: String, label: String) {
        context.vendosDataStore.edit { prefs ->
            prefs[Keys.LINKED_LOCAL_PATH] = path
            prefs.remove(Keys.LINKED_TREE_URI)
            prefs.remove(Keys.LINKED_SINGLE_FILE_URI)
            prefs[Keys.LINKED_LABEL] = label
        }
    }

    suspend fun clearLinkedSource() {
        context.vendosDataStore.edit { prefs ->
            prefs.remove(Keys.LINKED_TREE_URI)
            prefs.remove(Keys.LINKED_SINGLE_FILE_URI)
            prefs.remove(Keys.LINKED_LOCAL_PATH)
            prefs.remove(Keys.LINKED_LABEL)
            prefs.remove(Keys.LAST_PROFILE_ID)
        }
    }

    suspend fun setLastProfileId(profileId: String) {
        context.vendosDataStore.edit { prefs ->
            prefs[Keys.LAST_PROFILE_ID] = profileId
        }
    }

    suspend fun setAutoBackupBeforeSave(enabled: Boolean) {
        context.vendosDataStore.edit { prefs ->
            prefs[Keys.AUTO_BACKUP_BEFORE_SAVE] = enabled
        }
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        context.vendosDataStore.edit { prefs ->
            prefs[Keys.DARK_THEME] = enabled
        }
    }

    suspend fun setAutoCheckUpdates(enabled: Boolean) {
        context.vendosDataStore.edit { prefs ->
            prefs[Keys.AUTO_CHECK_UPDATES] = enabled
        }
    }

    suspend fun setCustomUpdateRepo(repoSlug: String) {
        context.vendosDataStore.edit { prefs ->
            prefs[Keys.CUSTOM_UPDATE_REPO] = repoSlug
        }
    }
}
