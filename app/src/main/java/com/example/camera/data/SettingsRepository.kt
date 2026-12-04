package com.example.camera.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.camera.model.AppSettings
import com.example.camera.model.ProOutputFormat
import com.example.camera.model.VideoQualityOption
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.tucamDataStore: DataStore<Preferences> by preferencesDataStore(name = "tucam_prefs")

class SettingsRepository(private val context: Context) {
  private object Keys {
    val PRO_FORMAT = stringPreferencesKey("pro_output_format")
    val VIDEO_QUALITY = stringPreferencesKey("video_quality")
    val SHOW_GRID = booleanPreferencesKey("show_grid")
    val TURBO_ENABLED = booleanPreferencesKey("turbo_enabled")
    val USE_LOGICAL_SAT = booleanPreferencesKey("use_logical_sat")
  }

  val settingsFlow: Flow<AppSettings> = context.tucamDataStore.data.map { prefs ->
    val format = prefs[Keys.PRO_FORMAT]
      ?.let { runCatching { ProOutputFormat.valueOf(it) }.getOrNull() }
      ?: ProOutputFormat.RAW_AND_JPEG
    val video = prefs[Keys.VIDEO_QUALITY]
      ?.let { runCatching { VideoQualityOption.valueOf(it) }.getOrNull() }
      ?: VideoQualityOption.UHD_4K_60
    AppSettings(
      proOutputFormat = format,
      videoQuality = video,
      showGrid = prefs[Keys.SHOW_GRID] ?: true,
      turboEnabled = prefs[Keys.TURBO_ENABLED] ?: true,
      useLogicalSat = prefs[Keys.USE_LOGICAL_SAT] ?: false,
    )
  }

  suspend fun setProOutputFormat(format: ProOutputFormat) {
    context.tucamDataStore.edit { it[Keys.PRO_FORMAT] = format.name }
  }

  suspend fun setVideoQuality(quality: VideoQualityOption) {
    context.tucamDataStore.edit { it[Keys.VIDEO_QUALITY] = quality.name }
  }

  suspend fun setShowGrid(enabled: Boolean) {
    context.tucamDataStore.edit { it[Keys.SHOW_GRID] = enabled }
  }

  suspend fun setTurboEnabled(enabled: Boolean) {
    context.tucamDataStore.edit { it[Keys.TURBO_ENABLED] = enabled }
  }

  suspend fun setUseLogicalSat(enabled: Boolean) {
    context.tucamDataStore.edit { it[Keys.USE_LOGICAL_SAT] = enabled }
  }
}
