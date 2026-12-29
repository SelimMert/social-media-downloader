package com.selimmert.medyaindirici.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.selimmert.medyaindirici.MedyaApp
import com.selimmert.medyaindirici.data.AppSettings
import com.selimmert.medyaindirici.data.AudioFormat
import com.selimmert.medyaindirici.data.DownloadMode
import com.selimmert.medyaindirici.data.DownloadProgress
import com.selimmert.medyaindirici.data.EngineState
import com.selimmert.medyaindirici.data.HistoryItem
import com.selimmert.medyaindirici.data.MediaPreview
import com.selimmert.medyaindirici.data.PlatformType
import com.selimmert.medyaindirici.data.PreferencesStore
import com.selimmert.medyaindirici.data.SubtitleOption
import com.selimmert.medyaindirici.data.UrlUtils
import com.selimmert.medyaindirici.data.VideoFormat
import com.selimmert.medyaindirici.data.VideoQuality
import com.selimmert.medyaindirici.service.DownloaderEngine
import com.yausername.youtubedl_android.YoutubeDL.CanceledException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

enum class BannerType { INFO, SUCCESS, ERROR }

data class StatusBanner(
    val message: String,
    val type: BannerType
)

data class MainUiState(
    val selectedTab: Int = 0,
    val urlInput: String = "",
    val detectedPlatform: PlatformType? = null,
    val settings: AppSettings = AppSettings(),
    val preview: MediaPreview? = null,
    val isFetchingPreview: Boolean = false,
    val isDownloading: Boolean = false,
    val progress: DownloadProgress = DownloadProgress(),
    val isUpdatingEngine: Boolean = false,
    val history: List<HistoryItem> = emptyList(),
    val banner: StatusBanner? = null,
    val engineState: EngineState = EngineState.Initializing
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as MedyaApp
    private val store = PreferencesStore(application)
    private val engine = DownloaderEngine(application) { store.cookiesFile }

    private val _uiState = MutableStateFlow(
        MainUiState(
            settings = store.loadSettings(),
            history = store.loadHistory(),
            engineState = app.engineState.value
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private var activeProcessId: String? = null
    private var activeDownloadJob: Job? = null
    private var previewJob: Job? = null

    init {
        viewModelScope.launch {
            app.engineState.collect { engineState ->
                _uiState.update { it.copy(engineState = engineState) }
            }
        }
    }

    fun selectTab(index: Int) {
        _uiState.update { it.copy(selectedTab = index) }
    }

    fun onUrlChanged(value: String) {
        val cleaned = if (value.contains("http://", true) || value.contains("https://", true)) {
            if (value.contains(' ') || value.contains('\n')) UrlUtils.extractUrl(value) else value
        } else {
            value
        }
        val detected = if (cleaned.isNotBlank() && UrlUtils.isValidHttpUrl(cleaned)) {
            UrlUtils.detectPlatform(cleaned)
        } else {
            null
        }
        _uiState.update { state ->
            val clearPreview = state.preview != null && state.preview.url != UrlUtils.extractUrl(cleaned)
            state.copy(
                urlInput = cleaned,
                detectedPlatform = detected,
                preview = if (clearPreview) null else state.preview
            )
        }
    }

    fun handleSharedText(text: String) {
        val extracted = UrlUtils.extractUrl(text)
        if (extracted.isNotBlank()) {
            onUrlChanged(extracted)
            _uiState.update {
                it.copy(
                    selectedTab = 0,
                    banner = StatusBanner("Bağlantı paylaşımdan alındı.", BannerType.INFO)
                )
            }
        }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(banner = null) }
    }

    fun showBanner(message: String, type: BannerType = BannerType.INFO) {
        _uiState.update { it.copy(banner = StatusBanner(message, type)) }
    }

    fun retryEngineInit() {
        app.initializeEngine()
    }

    // ---- Ayarlar (degistigi anda otomatik kaydedilir) ----

    private fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val next = transform(_uiState.value.settings)
        store.saveSettings(next)
        _uiState.update { it.copy(settings = next) }
    }

    fun setMode(mode: DownloadMode) = updateSettings { it.copy(mode = mode) }
    fun setVideoQuality(quality: VideoQuality) = updateSettings { it.copy(videoQuality = quality) }
    fun setVideoFormat(format: VideoFormat) = updateSettings { it.copy(videoFormat = format) }
    fun setAudioFormat(format: AudioFormat) = updateSettings { it.copy(audioFormat = format) }
    fun setOrganizeByPlatform(enabled: Boolean) = updateSettings { it.copy(organizeByPlatform = enabled) }
    fun setDownloadPlaylist(enabled: Boolean) = updateSettings { it.copy(downloadPlaylist = enabled) }
    fun setSubtitleOption(option: SubtitleOption) = updateSettings { it.copy(subtitleOption = option) }
    fun setEmbedThumbnail(enabled: Boolean) = updateSettings { it.copy(embedThumbnail = enabled) }

    fun importCookies(uri: Uri) {
        viewModelScope.launch {
            try {
                val displayName = resolveDisplayName(uri)
                val savedName = withContext(Dispatchers.IO) {
                    store.importCookies(uri, displayName)
                }
                updateSettings { it.copy(cookiesFileName = savedName) }
                showBanner("Çerez dosyası eklendi: $savedName", BannerType.SUCCESS)
            } catch (e: Exception) {
                showBanner(e.message ?: "Çerez dosyası eklenemedi.", BannerType.ERROR)
            }
        }
    }

    fun clearCookies() {
        store.clearCookies()
        updateSettings { it.copy(cookiesFileName = null) }
        showBanner("Çerez dosyası kaldırıldı.", BannerType.INFO)
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return try {
            getApplication<Application>().contentResolver
                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        } catch (_: Exception) {
            null
        }
    }

    // ---- Onizleme ----

    fun fetchPreview() {
        val state = _uiState.value
        if (!ensureEngineReady()) return
        val rawUrl = state.urlInput.trim()
        if (!UrlUtils.isValidHttpUrl(rawUrl)) {
            showBanner("Geçerli bir YouTube, Instagram, X veya TikTok bağlantısı gir.", BannerType.ERROR)
            return
        }

        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            _uiState.update { it.copy(isFetchingPreview = true, banner = null) }
            try {
                val preview = withContext(Dispatchers.IO) {
                    engine.fetchPreview(rawUrl, state.settings)
                }
                _uiState.update {
                    it.copy(
                        isFetchingPreview = false,
                        preview = preview,
                        detectedPlatform = preview.platform
                    )
                }
            } catch (_: CancellationException) {
                _uiState.update { it.copy(isFetchingPreview = false) }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isFetchingPreview = false,
                        banner = StatusBanner(e.message ?: "Bilgi alınamadı.", BannerType.ERROR)
                    )
                }
            }
        }
    }

    // ---- Indirme ----

    fun startDownload() {
        val state = _uiState.value
        if (state.isDownloading) return
        if (!ensureEngineReady()) return

        val rawUrl = state.urlInput.trim()
        if (!UrlUtils.isValidHttpUrl(rawUrl)) {
            showBanner("Geçerli bir bağlantı gir.", BannerType.ERROR)
            return
        }

        val processId = "dl_${UUID.randomUUID().toString().take(8)}"
        activeProcessId = processId
        val knownTitle = state.preview?.takeIf { it.url == UrlUtils.extractUrl(rawUrl) }?.title

        activeDownloadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isDownloading = true,
                    progress = DownloadProgress(0f, "", "", "Başlatılıyor..."),
                    banner = null
                )
            }
            try {
                val result = withContext(Dispatchers.IO) {
                    engine.download(
                        rawUrl = rawUrl,
                        settings = state.settings,
                        processId = processId,
                        knownTitle = knownTitle
                    ) { progress ->
                        _uiState.update { current ->
                            if (current.isDownloading) current.copy(progress = progress) else current
                        }
                    }
                }

                val updatedHistory = (result.historyItems + _uiState.value.history).take(100)
                store.saveHistory(updatedHistory)

                val msg = if (result.savedCount == 1) {
                    "İndirme tamamlandı → ${result.lastFolderLabel}"
                } else {
                    "${result.savedCount} dosya indirildi → ${result.lastFolderLabel}"
                }

                _uiState.update {
                    it.copy(
                        isDownloading = false,
                        progress = DownloadProgress(100f, "", "", "Tamamlandı"),
                        history = updatedHistory,
                        banner = StatusBanner(msg, BannerType.SUCCESS)
                    )
                }
            } catch (_: CanceledException) {
                _uiState.update {
                    it.copy(
                        isDownloading = false,
                        progress = DownloadProgress(),
                        banner = StatusBanner("İndirme iptal edildi.", BannerType.INFO)
                    )
                }
            } catch (_: CancellationException) {
                _uiState.update {
                    it.copy(
                        isDownloading = false,
                        progress = DownloadProgress(),
                        banner = StatusBanner("İndirme iptal edildi.", BannerType.INFO)
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isDownloading = false,
                        progress = DownloadProgress(),
                        banner = StatusBanner(e.message ?: "İndirme başarısız.", BannerType.ERROR)
                    )
                }
            } finally {
                activeProcessId = null
                activeDownloadJob = null
            }
        }
    }

    fun cancelDownload() {
        val pid = activeProcessId
        if (pid != null) {
            viewModelScope.launch(Dispatchers.IO) {
                engine.cancel(pid)
            }
        }
        activeDownloadJob?.cancel()
    }

    // ---- Gecmis ----

    fun retryHistoryItem(item: HistoryItem) {
        onUrlChanged(item.url)
        _uiState.update { it.copy(selectedTab = 0) }
        startDownload()
    }

    fun removeHistoryItem(id: String) {
        val next = _uiState.value.history.filterNot { it.id == id }
        store.saveHistory(next)
        _uiState.update { it.copy(history = next) }
    }

    fun clearHistory() {
        store.saveHistory(emptyList())
        _uiState.update { it.copy(history = emptyList()) }
    }

    // ---- yt-dlp Guncelleme ----

    fun updateYtDlp() {
        val state = _uiState.value
        if (state.isUpdatingEngine) return
        if (!ensureEngineReady()) return

        viewModelScope.launch {
            _uiState.update { it.copy(isUpdatingEngine = true, banner = null) }
            try {
                val msg = withContext(Dispatchers.IO) {
                    engine.updateYtDlp()
                }
                app.refreshVersion()
                _uiState.update {
                    it.copy(
                        isUpdatingEngine = false,
                        banner = StatusBanner(msg, BannerType.SUCCESS)
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isUpdatingEngine = false,
                        banner = StatusBanner("Güncelleme başarısız: ${e.message ?: "Bilinmeyen hata"}", BannerType.ERROR)
                    )
                }
            }
        }
    }

    private fun ensureEngineReady(): Boolean {
        return when (val s = _uiState.value.engineState) {
            is EngineState.Ready -> true
            EngineState.Initializing -> {
                showBanner("İndirme motoru hazırlanıyor, birkaç saniye bekle.", BannerType.INFO)
                false
            }
            is EngineState.Error -> {
                showBanner("Motor hatası: ${s.message}", BannerType.ERROR)
                false
            }
        }
    }
}
