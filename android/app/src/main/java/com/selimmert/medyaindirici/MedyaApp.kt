package com.selimmert.medyaindirici

import android.app.Application
import android.content.Context
import android.util.Log
import com.selimmert.medyaindirici.data.EngineState
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDL.UpdateChannel
import com.yausername.youtubedl_android.YoutubeDLException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class MedyaApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _engineState = MutableStateFlow<EngineState>(EngineState.Initializing)
    val engineState: StateFlow<EngineState> = _engineState.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        initializeEngine()
    }

    fun initializeEngine() {
        if (_engineState.value is EngineState.Ready) return
        _engineState.value = EngineState.Initializing
        appScope.launch {
            try {
                YoutubeDL.getInstance().init(applicationContext)
                FFmpeg.getInstance().init(applicationContext)

                val prefs = getSharedPreferences(PREFS_META, Context.MODE_PRIVATE)
                val lastUpdate = prefs.getLong(KEY_LAST_UPDATE, 0L)

                // Ilk kurulumda (gomulu yt-dlp eski oldugu icin) Hazir olmadan hemen guncelle
                if (lastUpdate == 0L) {
                    try {
                        Log.i(TAG, "Ilk acilis: yt-dlp guncelleniyor...")
                        val status = YoutubeDL.getInstance().updateYoutubeDL(applicationContext, UpdateChannel.STABLE)
                        Log.i(TAG, "Ilk acilis yt-dlp guncelleme sonucu: $status")
                        prefs.edit().putLong(KEY_LAST_UPDATE, System.currentTimeMillis()).apply()
                    } catch (e: Exception) {
                        Log.w(TAG, "Ilk acilis yt-dlp guncelleme uyarisi: ${e.message}")
                    }
                }

                val version = try {
                    YoutubeDL.getInstance().version(applicationContext)
                } catch (_: Exception) {
                    null
                }
                Log.i(TAG, "Motor hazir. yt-dlp surumu: $version")
                _engineState.value = EngineState.Ready(version)

                // Sonraki acilislarda 24 saatte bir arka planda sessizce guncelle
                if (lastUpdate != 0L) {
                    autoUpdateYtDlpIfDue(prefs, lastUpdate)
                }
            } catch (e: YoutubeDLException) {
                Log.e(TAG, "YoutubeDL init hatasi", e)
                _engineState.value = EngineState.Error(
                    e.message ?: "İndirme motoru başlatılamadı."
                )
            } catch (e: Exception) {
                Log.e(TAG, "Motor init hatasi", e)
                _engineState.value = EngineState.Error(
                    e.message ?: "Beklenmeyen başlatma hatası."
                )
            }
        }
    }

    private fun autoUpdateYtDlpIfDue(prefs: android.content.SharedPreferences, lastCheck: Long) {
        appScope.launch {
            try {
                val now = System.currentTimeMillis()
                if (now - lastCheck < 24L * 60L * 60L * 1000L) return@launch
                delay(12_000L)
                val status = YoutubeDL.getInstance().updateYoutubeDL(applicationContext, UpdateChannel.STABLE)
                Log.i(TAG, "Arka plan yt-dlp guncelleme: $status")
                prefs.edit().putLong(KEY_LAST_UPDATE, System.currentTimeMillis()).apply()
                val updatedVersion = try {
                    YoutubeDL.getInstance().version(applicationContext)
                } catch (_: Exception) {
                    null
                }
                if (updatedVersion != null) {
                    _engineState.value = EngineState.Ready(updatedVersion)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Arka plan guncelleme atlandi: ${e.message}")
            }
        }
    }

    fun refreshVersion() {
        val current = _engineState.value
        if (current !is EngineState.Ready) return
        appScope.launch {
            val version = try {
                YoutubeDL.getInstance().version(applicationContext)
            } catch (_: Exception) {
                current.ytdlpVersion
            }
            _engineState.value = EngineState.Ready(version)
        }
    }

    companion object {
        private const val TAG = "MedyaEngine"
        private const val PREFS_META = "medya_engine_meta"
        private const val KEY_LAST_UPDATE = "last_ytdlp_update_ms"
    }
}
