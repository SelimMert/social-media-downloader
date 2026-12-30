package com.selimmert.medyaindirici

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.selimmert.medyaindirici.data.HistoryItem
import com.selimmert.medyaindirici.ui.BannerType
import com.selimmert.medyaindirici.ui.MainScreen
import com.selimmert.medyaindirici.ui.MainViewModel
import com.selimmert.medyaindirici.ui.theme.MedyaIndiriciTheme
import java.io.File

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val storagePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            viewModel.showBanner(
                "Android 9 ve altında dosyaları İndirilenler'e kaydetmek için depolama izni gerekiyor.",
                BannerType.ERROR
            )
        }
    }

    private val cookiesPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importCookies(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        requestLegacyStoragePermissionIfNeeded()
        handleShareIntent(intent)

        setContent {
            MedyaIndiriciTheme {
                val uiState by viewModel.uiState.collectAsState()
                MainScreen(
                    state = uiState,
                    onTabSelect = viewModel::selectTab,
                    onUrlChange = { url, immediate -> viewModel.onUrlChanged(url, immediate) },
                    onShowOptionsClick = viewModel::onShowOptionsClick,
                    onDownloadOption = viewModel::downloadOption,
                    onCancelDownload = viewModel::cancelDownload,
                    onModeChange = viewModel::setMode,
                    onVideoQualityChange = viewModel::setVideoQuality,
                    onVideoFormatChange = viewModel::setVideoFormat,
                    onAudioFormatChange = viewModel::setAudioFormat,
                    onOrganizeChange = viewModel::setOrganizeByPlatform,
                    onPlaylistChange = viewModel::setDownloadPlaylist,
                    onSubtitleChange = viewModel::setSubtitleOption,
                    onEmbedThumbChange = viewModel::setEmbedThumbnail,
                    onPickCookies = {
                        cookiesPickerLauncher.launch(arrayOf("text/plain", "text/*", "*/*"))
                    },
                    onClearCookies = viewModel::clearCookies,
                    onUpdateYtDlp = viewModel::updateYtDlp,
                    onRetryEngine = viewModel::retryEngineInit,
                    onDismissBanner = viewModel::dismissBanner,
                    onShowBanner = viewModel::showBanner,
                    onHistoryOpen = ::openHistoryFile,
                    onHistoryShare = ::shareHistoryFile,
                    onHistoryRetry = viewModel::retryHistoryItem,
                    onHistoryRemove = viewModel::removeHistoryItem,
                    onHistoryClear = viewModel::clearHistory
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            val autoTest = intent.getBooleanExtra("auto_download_test", false)
            if (!sharedText.isNullOrBlank()) {
                viewModel.handleSharedText(sharedText, autoDownloadTest = autoTest)
            }
        }
    }

    private fun requestLegacyStoragePermissionIfNeeded() {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            val perm = Manifest.permission.WRITE_EXTERNAL_STORAGE
            if (ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED) {
                storagePermissionLauncher.launch(perm)
            }
        }
    }

    private fun resolveShareableUri(rawUri: String?): Uri? {
        if (rawUri.isNullOrBlank()) return null
        val parsed = Uri.parse(rawUri)
        if (parsed.scheme == "file") {
            val file = parsed.path?.let { File(it) } ?: return null
            if (!file.exists()) return null
            return try {
                FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            } catch (_: Exception) {
                null
            }
        }
        return parsed
    }

    private fun openHistoryFile(item: HistoryItem) {
        val uri = resolveShareableUri(item.fileUri)
        if (uri == null) {
            viewModel.showBanner("Dosya bulunamadı veya taşınmış.", BannerType.ERROR)
            return
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, item.mimeType.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(intent, "Aç"))
        } catch (_: Exception) {
            viewModel.showBanner("Bu dosyayı açacak uygulama bulunamadı.", BannerType.ERROR)
        }
    }

    private fun shareHistoryFile(item: HistoryItem) {
        val uri = resolveShareableUri(item.fileUri)
        if (uri == null) {
            viewModel.showBanner("Paylaşılacak dosya bulunamadı.", BannerType.ERROR)
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = item.mimeType.ifBlank { "*/*" }
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(intent, "Paylaş"))
        } catch (_: Exception) {
            viewModel.showBanner("Paylaşım penceresi açılamadı.", BannerType.ERROR)
        }
    }
}
