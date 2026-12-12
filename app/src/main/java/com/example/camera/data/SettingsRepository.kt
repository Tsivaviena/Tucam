package com.example.camera.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.camera.model.AppSettings
import com.example.camera.model.AppThemeMode
import com.example.camera.model.ProOutputFormat
import com.example.camera.model.VideoQualityOption
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.tucamDataStore: DataStore<Preferences> by preferencesDataStore(name = "tucam_prefs")

class SettingsRepository(private val context: Context) {
  private object Keys {
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val PRO_FORMAT = stringPreferencesKey("pro_output_format")
    val VIDEO_QUALITY = stringPreferencesKey("video_quality")
  }

  val settingsFlow: Flow<AppSettings> = context.tucamDataStore.data
    .catch { err ->
      if (err is IOException) {
        emit(androidx.datastore.preferences.core.emptyPreferences())
      } else {
        throw err
      }
    }
    .map { prefs ->
    val theme = prefs[Keys.THEME_MODE]
      ?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() }
      ?: AppThemeMode.SYSTEM
    val format = prefs[Keys.PRO_FORMAT]
      ?.let { runCatching { ProOutputFormat.valueOf(it) }.getOrNull() }
      ?: ProOutputFormat.RAW_AND_JPEG
    val video = prefs[Keys.VIDEO_QUALITY]
      ?.let { raw ->
        if (raw == "UHD_4K_60") VideoQualityOption.UHD_4K_30
        else runCatching { VideoQualityOption.valueOf(raw) }.getOrNull()
      }
      ?: VideoQualityOption.UHD_4K_30
    AppSettings(
      themeMode = theme,
      proOutputFormat = format,
      videoQuality = video,
    )
  }

  suspend fun setThemeMode(mode: AppThemeMode) {
    context.tucamDataStore.edit { it[Keys.THEME_MODE] = mode.name }
  }

  suspend fun setProOutputFormat(format: ProOutputFormat) {
    context.tucamDataStore.edit { it[Keys.PRO_FORMAT] = format.name }
  }

  suspend fun setVideoQuality(quality: VideoQualityOption) {
    context.tucamDataStore.edit { it[Keys.VIDEO_QUALITY] = quality.name }
  }
}
