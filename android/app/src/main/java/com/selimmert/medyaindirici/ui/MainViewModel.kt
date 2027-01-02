package com.selimmert.medyaindirici.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.selimmert.medyaindirici.MedyaApp
import com.selimmert.medyaindirici.data.ActiveDownloadTask
import com.selimmert.medyaindirici.data.AppSettings
import com.selimmert.medyaindirici.data.AudioFormat
import com.selimmert.medyaindirici.data.DownloadMode
import com.selimmert.medyaindirici.data.EngineState
import com.selimmert.medyaindirici.data.FormatOption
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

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
    val showDownloadOptions: Boolean = false,
    val videoOptions: List<FormatOption> = emptyList(),
    val audioOptions: List<FormatOption> = emptyList(),
    val activeDownloads: List<ActiveDownloadTask> = emptyList(),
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

    // Ayni anda en fazla 3 paralel indirme, fazlasini otomatik siraya alir
    private val downloadSemaphore = Semaphore(3)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private var previewJob: Job? = null
    private var lastAutoFetchedUrl: String? = null
    private var openOptionsWhenReady: Boolean = false

    init {
        engine.prewarmPlatformConnections()
        viewModelScope.launch {
            app.engineState.collect { engineState ->
                _uiState.update { it.copy(engineState = engineState) }
                if (engineState is EngineState.Ready) {
                    val currentUrl = _uiState.value.urlInput.trim()
                    if (UrlUtils.isValidHttpUrl(currentUrl)) {
                        val normalized = UrlUtils.extractUrl(currentUrl)
                        if (normalized != lastAutoFetchedUrl && !_uiState.value.isFetchingPreview) {
                            schedulePreviewFetch(normalized, delayMs = 0L)
                        }
                    }
                }
            }
        }
    }

    fun selectTab(index: Int) {
        _uiState.update { it.copy(selectedTab = index) }
    }

    fun onUrlChanged(value: String, immediateFetch: Boolean = false) {
        val cleaned = if (value.contains("http://", true) || value.contains("https://", true)) {
            if (value.contains(' ') || value.contains('\n')) UrlUtils.extractUrl(value) else value.trim()
        } else {
            value
        }
        val isValid = cleaned.isNotBlank() && UrlUtils.isValidHttpUrl(cleaned)
        val normalized = if (isValid) UrlUtils.extractUrl(cleaned) else ""
        val detected = if (isValid) UrlUtils.detectPlatform(normalized) else null
        val prevLen = _uiState.value.urlInput.length
        val urlChanged = normalized != UrlUtils.extractUrl(_uiState.value.urlInput)

        if (urlChanged) {
            openOptionsWhenReady = false
        }

        _uiState.update { state ->
            state.copy(
                urlInput = cleaned,
                detectedPlatform = detected,
                preview = if (urlChanged) null else state.preview,
                showDownloadOptions = if (urlChanged) false else state.showDownloadOptions,
                videoOptions = if (urlChanged) emptyList() else state.videoOptions,
                audioOptions = if (urlChanged) emptyList() else state.audioOptions,
                banner = if (urlChanged && state.banner?.type == BannerType.ERROR) null else state.banner
            )
        }

        if (!isValid) {
            previewJob?.cancel()
            lastAutoFetchedUrl = null
            openOptionsWhenReady = false
            _uiState.update { it.copy(isFetchingPreview = false) }
            return
        }

        val looksLikePaste = immediateFetch || (cleaned.length - prevLen >= 10)
        if (normalized != lastAutoFetchedUrl || _uiState.value.preview == null) {
            schedulePreviewFetch(normalized, delayMs = if (looksLikePaste) 0L else 200L)
        }
    }

    fun handleSharedText(text: String, autoDownloadTest: Boolean = false) {
        val extracted = UrlUtils.extractUrl(text)
        if (extracted.isNotBlank()) {
            _uiState.update { it.copy(selectedTab = 0) }
            onUrlChanged(extracted, immediateFetch = true)
            if (autoDownloadTest) {
                viewModelScope.launch {
                    // Motor + onizleme hazir olana kadar bekle (en fazla 45 sn)
                    var waited = 0
                    while ((_uiState.value.engineState !is EngineState.Ready || _uiState.value.isFetchingPreview) && waited < 450) {
                        delay(100L)
                        waited++
                    }
                    if (_uiState.value.engineState is EngineState.Ready) {
                        val opt = _uiState.value.preview?.videoOptions?.firstOrNull()
                            ?: FormatOption(
                                id = "test_720",
                                isAudio = false,
                                title = "HD (720p)",
                                subtitle = "MP4",
                                videoHeight = 720,
                                videoFormat = VideoFormat.MP4
                            )
                        downloadOption(opt)
                    }
                }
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

    // ---- Ayarlar ----

    private fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val next = transform(_uiState.value.settings)
        store.saveSettings(next)
        _uiState.update { state ->
            val updatedVideos = state.videoOptions.map { opt ->
                if (!opt.isAudio && opt.directMediaUrl == null) {
                    opt.copy(subtitle = next.videoFormat.label, videoFormat = next.videoFormat)
                } else opt
            }
            state.copy(settings = next, videoOptions = updatedVideos)
        }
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

    // ---- Otomatik Onizleme (native HTTP platformlarda motoru beklemeden aninda calisir) ----

    private fun schedulePreviewFetch(normalizedUrl: String, delayMs: Long) {
        val platform = UrlUtils.detectPlatform(normalizedUrl)
        val canRunNative = platform != PlatformType.OTHER
        if (!canRunNative && _uiState.value.engineState !is EngineState.Ready) return
        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            if (delayMs > 0L) delay(delayMs)
            lastAutoFetchedUrl = normalizedUrl
            _uiState.update { it.copy(isFetchingPreview = true) }
            try {
                val preview = withContext(Dispatchers.IO) {
                    engine.fetchPreview(normalizedUrl, _uiState.value.settings)
                }
                _uiState.update { state ->
                    if (UrlUtils.extractUrl(state.urlInput) != normalizedUrl) {
                        state
                    } else {
                        val shouldOpen = openOptionsWhenReady || state.showDownloadOptions
                        if (shouldOpen) openOptionsWhenReady = false
                        state.copy(
                            isFetchingPreview = false,
                            preview = preview,
                            detectedPlatform = preview.platform,
                            showDownloadOptions = shouldOpen,
                            videoOptions = if (shouldOpen) preview.videoOptions.ifEmpty { engine.defaultVideoOptions(state.settings.videoFormat) } else state.videoOptions,
                            audioOptions = if (shouldOpen) preview.audioOptions.ifEmpty { engine.defaultAudioOptions() } else state.audioOptions
                        )
                    }
                }
            } catch (_: CancellationException) {
                _uiState.update { it.copy(isFetchingPreview = false) }
            } catch (e: Exception) {
                _uiState.update { state ->
                    if (UrlUtils.extractUrl(state.urlInput) != normalizedUrl) {
                        state
                    } else {
                        openOptionsWhenReady = false
                        state.copy(
                            isFetchingPreview = false,
                            banner = StatusBanner(e.message ?: "Bilgi alınamadı.", BannerType.ERROR)
                        )
                    }
                }
            }
        }
    }

    // ---- "Indir" Butonu: Her zaman acik, arka arkaya yeni linkler eklenebilir ----

    fun onShowOptionsClick() {
        val state = _uiState.value
        if (!ensureEngineReady()) return

        val rawUrl = state.urlInput.trim()
        if (!UrlUtils.isValidHttpUrl(rawUrl)) {
            showBanner("Geçerli bir YouTube, Instagram, X veya TikTok bağlantısı yapıştır.", BannerType.ERROR)
            return
        }

        val normalized = UrlUtils.extractUrl(rawUrl)
        val preview = state.preview?.takeIf { it.url == normalized }

        if (preview != null) {
            openOptionsWhenReady = false
            _uiState.update {
                it.copy(
                    showDownloadOptions = true,
                    videoOptions = preview.videoOptions.ifEmpty { engine.defaultVideoOptions(state.settings.videoFormat) },
                    audioOptions = preview.audioOptions.ifEmpty { engine.defaultAudioOptions() },
                    banner = null
                )
            }
        } else {
            // Onizleme ve gercek kaliteler yuklenmeden secenek listesini gosterme; yuklenince otomatik ac
            openOptionsWhenReady = true
            _uiState.update {
                it.copy(
                    showDownloadOptions = false,
                    banner = null
                )
            }
            if (!state.isFetchingPreview || lastAutoFetchedUrl != normalized) {
                schedulePreviewFetch(normalized, delayMs = 0L)
            }
        }
    }

    // ---- Secenekten Arka Planda Indirme Baslat (Sirali / Paralel) ----

    fun downloadOption(option: FormatOption) {
        val state = _uiState.value
        if (!ensureEngineReady()) return

        val rawUrl = state.urlInput.trim()
        if (!UrlUtils.isValidHttpUrl(rawUrl)) {
            showBanner("Geçerli bir bağlantı gir.", BannerType.ERROR)
            return
        }

        val taskId = "dl_${UUID.randomUUID().toString().take(8)}"
        val normalized = UrlUtils.extractUrl(rawUrl)
        val platform = UrlUtils.detectPlatform(normalized)
        val knownTitle = state.preview?.takeIf { it.url == normalized }?.title
        val displayTitle = knownTitle ?: "${platform.displayName} Medya"
        val optionLabel = if (option.isAudio) option.title else "${option.title} · ${option.subtitle}"
        val snapshotSettings = state.settings

        val newTask = ActiveDownloadTask(
            id = taskId,
            url = normalized,
            title = displayTitle,
            platform = platform,
            formatLabel = optionLabel,
            percent = 0f,
            statusLine = "Sırada...",
            isQueued = true
        )

        // Secenek listesini kapat ki kullanici hemen arkasindan baska link yapistirabilsin
        _uiState.update {
            it.copy(
                showDownloadOptions = false,
                activeDownloads = listOf(newTask) + it.activeDownloads,
                banner = null
            )
        }

        val job = viewModelScope.launch {
            try {
                downloadSemaphore.withPermit {
                    updateActiveTask(taskId) {
                        it.copy(isQueued = false, statusLine = "Başlatılıyor...")
                    }

                    val result = withContext(Dispatchers.IO) {
                        engine.download(
                            rawUrl = normalized,
                            settings = snapshotSettings,
                            selectedOption = option,
                            processId = taskId,
                            knownTitle = knownTitle
                        ) { progress ->
                            updateActiveTask(taskId) { task ->
                                task.copy(
                                    isQueued = false,
                                    percent = progress.percent,
                                    speedText = progress.speedText,
                                    etaText = progress.etaText,
                                    statusLine = progress.statusLine
                                )
                            }
                        }
                    }

                    removeActiveTask(taskId)
                    val updatedHistory = (result.historyItems + _uiState.value.history).take(100)
                    store.saveHistory(updatedHistory)

                    // Indirildi bildirimi kapali: dosya dogrudan Gecmis Indirmeler listesine duser
                    _uiState.update {
                        it.copy(history = updatedHistory)
                    }
                }
            } catch (_: CanceledException) {
                removeActiveTask(taskId)
            } catch (_: CancellationException) {
                removeActiveTask(taskId)
            } catch (e: Exception) {
                removeActiveTask(taskId)
                _uiState.update {
                    it.copy(
                        banner = StatusBanner(e.message ?: "İndirme başarısız.", BannerType.ERROR)
                    )
                }
            } finally {
                activeJobs.remove(taskId)
            }
        }
        activeJobs[taskId] = job
    }

    fun cancelDownload(taskId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            engine.cancel(taskId)
        }
        activeJobs.remove(taskId)?.cancel()
        removeActiveTask(taskId)
    }

    private fun updateActiveTask(taskId: String, transform: (ActiveDownloadTask) -> ActiveDownloadTask) {
        _uiState.update { state ->
            state.copy(
                activeDownloads = state.activeDownloads.map { task ->
                    if (task.id == taskId) transform(task) else task
                }
            )
        }
    }

    private fun removeActiveTask(taskId: String) {
        _uiState.update { state ->
            state.copy(
                activeDownloads = state.activeDownloads.filterNot { it.id == taskId }
            )
        }
    }

    // ---- Gecmis ----

    fun retryHistoryItem(item: HistoryItem) {
        _uiState.update { it.copy(selectedTab = 0) }
        onUrlChanged(item.url, immediateFetch = true)
        onShowOptionsClick()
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
