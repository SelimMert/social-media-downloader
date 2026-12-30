package com.selimmert.medyaindirici

import android.app.Application
import android.content.Context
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
                val version = try {
                    YoutubeDL.getInstance().version(applicationContext)
                } catch (_: Exception) {
                    null
                }
                _engineState.value = EngineState.Ready(version)
                autoUpdateYtDlpIfDue()
            } catch (e: YoutubeDLException) {
                _engineState.value = EngineState.Error(
                    e.message ?: "İndirme motoru başlatılamadı."
                )
            } catch (e: Exception) {
                _engineState.value = EngineState.Error(
                    e.message ?: "Beklenmeyen başlatma hatası."
                )
            }
        }
    }

    /**
     * Ilk acilista veya 24 saatte bir yt-dlp motorunu arka planda sessizce gunceller;
     * boylece YouTube / Instagram / X / TikTok extractor'lari hep guncel kalir.
     */
    private fun autoUpdateYtDlpIfDue() {
        appScope.launch {
            try {
                // Ilk acilistaki kullanici islemini yavaslatmamak icin 15 sn bekle
                delay(15_000L)
                val prefs = getSharedPreferences("medya_engine_meta", Context.MODE_PRIVATE)
                val lastCheck = prefs.getLong("last_ytdlp_update_ms", 0L)
                val now = System.currentTimeMillis()
                if (now - lastCheck < 24L * 60L * 60L * 1000L) return@launch

                prefs.edit().putLong("last_ytdlp_update_ms", now).apply()
                YoutubeDL.getInstance().updateYoutubeDL(applicationContext, UpdateChannel.STABLE)
                val updatedVersion = try {
                    YoutubeDL.getInstance().version(applicationContext)
                } catch (_: Exception) {
                    null
                }
                if (updatedVersion != null) {
                    _engineState.value = EngineState.Ready(updatedVersion)
                }
            } catch (_: Exception) {
                // Sessiz arka plan guncellemesi hata verirse kullaniciyi engelleme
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
}
