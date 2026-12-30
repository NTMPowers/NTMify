package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ThemeMode {
  SYSTEM,
  LIGHT,
  DARK,
}

enum class RepeatModePref {
  OFF,
  ALL,
  ONE,
}

data class UserPreferences(
  val themeMode: ThemeMode = ThemeMode.SYSTEM,
  val keepScreenOnWhilePlaying: Boolean = false,
  val isFullscreen: Boolean = true,
  val repeatMode: RepeatModePref = RepeatModePref.ALL,
  val activePlaylistId: Long? = null,
  val lastTrackId: Long? = null,
  val lastPositionMs: Long = 0L,
)

private val Context.dataStore by preferencesDataStore(name = "ntmify_prefs")

class UserPreferencesRepository(private val context: Context) {

  private object Keys {
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
    val IS_FULLSCREEN = booleanPreferencesKey("is_fullscreen")
    val REPEAT_MODE = intPreferencesKey("repeat_mode")
    val ACTIVE_PLAYLIST_ID = longPreferencesKey("active_playlist_id")
    val LAST_TRACK_ID = longPreferencesKey("last_track_id")
    val LAST_POSITION_MS = longPreferencesKey("last_position_ms")
  }

  val preferences: Flow<UserPreferences> =
    context.dataStore.data.map { prefs ->
      val theme =
        runCatching { ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.SYSTEM.name) }
          .getOrDefault(ThemeMode.SYSTEM)
      val repeatOrdinal = prefs[Keys.REPEAT_MODE] ?: RepeatModePref.ALL.ordinal
      val repeat = RepeatModePref.entries.getOrElse(repeatOrdinal) { RepeatModePref.ALL }
      val playlistId = prefs[Keys.ACTIVE_PLAYLIST_ID]?.takeIf { it > 0L }
      val lastTrackId = prefs[Keys.LAST_TRACK_ID]?.takeIf { it > 0L }
      val lastPositionMs = (prefs[Keys.LAST_POSITION_MS] ?: 0L).coerceAtLeast(0L)
      UserPreferences(
        themeMode = theme,
        keepScreenOnWhilePlaying = prefs[Keys.KEEP_SCREEN_ON] ?: false,
        isFullscreen = prefs[Keys.IS_FULLSCREEN] ?: true,
        repeatMode = repeat,
        activePlaylistId = playlistId,
        lastTrackId = lastTrackId,
        lastPositionMs = lastPositionMs,
      )
    }

  suspend fun setThemeMode(mode: ThemeMode) {
    context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
  }

  suspend fun setKeepScreenOn(enabled: Boolean) {
    context.dataStore.edit { it[Keys.KEEP_SCREEN_ON] = enabled }
  }

  suspend fun setFullscreen(enabled: Boolean) {
    context.dataStore.edit { it[Keys.IS_FULLSCREEN] = enabled }
  }

  suspend fun setRepeatMode(mode: RepeatModePref) {
    context.dataStore.edit { it[Keys.REPEAT_MODE] = mode.ordinal }
  }

  suspend fun setActivePlaylistId(playlistId: Long?) {
    context.dataStore.edit {
      if (playlistId == null) it.remove(Keys.ACTIVE_PLAYLIST_ID)
      else it[Keys.ACTIVE_PLAYLIST_ID] = playlistId
    }
  }

  suspend fun setLastTrackId(trackId: Long?) {
    context.dataStore.edit {
      if (trackId == null) it.remove(Keys.LAST_TRACK_ID)
      else it[Keys.LAST_TRACK_ID] = trackId
    }
  }

  suspend fun savePlaybackState(playlistId: Long?, trackId: Long?, positionMs: Long) {
    val safePos = positionMs.coerceAtLeast(0L)
    context.dataStore.edit {
      if (playlistId != null && playlistId > 0L) {
        it[Keys.ACTIVE_PLAYLIST_ID] = playlistId
      }
      if (trackId != null && trackId > 0L) {
        it[Keys.LAST_TRACK_ID] = trackId
        it[Keys.LAST_POSITION_MS] = safePos
      } else {
        it.remove(Keys.LAST_POSITION_MS)
      }
    }
  }
}
