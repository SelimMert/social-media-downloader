package com.selimmert.medyaindirici

import android.app.Application
import com.selimmert.medyaindirici.data.EngineState
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
