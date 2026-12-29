package com.selimmert.medyaindirici.service

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import com.selimmert.medyaindirici.data.AppSettings
import com.selimmert.medyaindirici.data.AudioFormat
import com.selimmert.medyaindirici.data.DownloadMode
import com.selimmert.medyaindirici.data.DownloadProgress
import com.selimmert.medyaindirici.data.FormatOption
import com.selimmert.medyaindirici.data.HistoryItem
import com.selimmert.medyaindirici.data.MediaPreview
import com.selimmert.medyaindirici.data.PlatformType
import com.selimmert.medyaindirici.data.UrlUtils
import com.selimmert.medyaindirici.data.VideoFormat
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDL.CanceledException
import com.yausername.youtubedl_android.YoutubeDL.UpdateChannel
import com.yausername.youtubedl_android.YoutubeDL.UpdateStatus
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import java.io.File
import java.util.Locale

class DownloaderEngine(
    private val context: Context,
    private val cookiesFileProvider: () -> File?
) {

    data class DownloadResult(
        val historyItems: List<HistoryItem>,
        val savedCount: Int,
        val lastFolderLabel: String
    )

    private val speedRegex = Regex("""at\s+([^\s]+/s)""", RegexOption.IGNORE_CASE)
    private val etaRegex = Regex("""ETA\s+([0-9:]+)""", RegexOption.IGNORE_CASE)
    private val ignoredExtensions = setOf("part", "ytdl", "temp", "tmp", "json", "aria2")

    fun fetchPreview(rawUrl: String, settings: AppSettings): MediaPreview {
        val url = UrlUtils.extractUrl(rawUrl)
        val platform = UrlUtils.detectPlatform(url)
        val request = YoutubeDLRequest(url).apply {
            addOption("--dump-single-json")
            addOption("--no-warnings")
            addOption("--skip-download")
            if (settings.downloadPlaylist) {
                addOption("--yes-playlist")
                addOption("--flat-playlist")
            } else {
                addOption("--no-playlist")
            }
            applyCookiesIfAvailable(this, settings)
        }

        val response = try {
            YoutubeDL.getInstance().execute(request, "preview_${System.currentTimeMillis()}", null)
        } catch (e: Exception) {
            throw RuntimeException(translateFriendlyError(e.message, platform), e)
        }

        val out = response.out.trim()
        if (out.isEmpty()) {
            throw RuntimeException(translateFriendlyError(response.err, platform))
        }

        val jsonStart = out.indexOf('{')
        val jsonText = if (jsonStart >= 0) out.substring(jsonStart) else out
        val root = JSONObject(jsonText)

        // Playlist ise ilk ogeyi veya oynatma listesi basligini goster
        val entries = root.optJSONArray("entries")
        val firstEntry = if (entries != null && entries.length() > 0) entries.optJSONObject(0) else null

        val title = root.optString("title").takeIf { it.isNotBlank() }
            ?: firstEntry?.optString("title").orEmpty().ifBlank { "Medya" }
        val uploader = root.optString("uploader").takeIf { it.isNotBlank() }
            ?: root.optString("channel").takeIf { it.isNotBlank() }
            ?: firstEntry?.optString("uploader").orEmpty()
        val duration = root.optLong("duration", 0L).takeIf { it > 0L }
            ?: firstEntry?.optLong("duration", 0L)
            ?: 0L
        val thumbnail = root.optString("thumbnail").takeIf { it.isNotBlank() }
            ?: firstEntry?.optString("thumbnail")?.takeIf { it.isNotBlank() }

        val (videoOptions, audioOptions) = parseFormatOptions(
            root = firstEntry ?: root,
            preferredVideoFormat = settings.videoFormat
        )

        return MediaPreview(
            url = url,
            title = title,
            uploader = uploader,
            durationSeconds = duration,
            thumbnailUrl = thumbnail,
            platform = platform,
            videoOptions = videoOptions,
            audioOptions = audioOptions
        )
    }

    private fun parseFormatOptions(
        root: JSONObject,
        preferredVideoFormat: VideoFormat
    ): Pair<List<FormatOption>, List<FormatOption>> {
        val formats = root.optJSONArray("formats")
        val bestHeightSize = mutableMapOf<Int, Long>()
        var bestAudioSize = 0L

        if (formats != null) {
            for (i in 0 until formats.length()) {
                val f = formats.optJSONObject(i) ?: continue
                val vcodec = f.optString("vcodec", "none")
                val acodec = f.optString("acodec", "none")
                val height = f.optInt("height", 0)
                val size = f.optLong("filesize", 0L).takeIf { it > 0L }
                    ?: f.optLong("filesize_approx", 0L)

                if (vcodec != "none" && height >= 144) {
                    val bucket = normalizeHeightBucket(height)
                    val prev = bestHeightSize[bucket] ?: 0L
                    if (size > prev) bestHeightSize[bucket] = size
                } else if (acodec != "none" && vcodec == "none") {
                    if (size > bestAudioSize) bestAudioSize = size
                }
            }
        }

        val videoOptions = if (bestHeightSize.isNotEmpty()) {
            bestHeightSize.keys.sortedDescending().map { h ->
                val rawVideoSize = bestHeightSize[h] ?: 0L
                val estTotal = if (rawVideoSize > 0L) rawVideoSize + bestAudioSize else 0L
                val badge = when {
                    h >= 2160 -> "4K (${h}p)"
                    h >= 1440 -> "2K (${h}p)"
                    h >= 1080 -> "Full HD (${h}p)"
                    h >= 720 -> "HD (${h}p)"
                    else -> "${h}p"
                }
                FormatOption(
                    id = "v_$h",
                    isAudio = false,
                    title = badge,
                    subtitle = preferredVideoFormat.label,
                    videoHeight = h,
                    videoFormat = preferredVideoFormat,
                    estimatedSizeBytes = estTotal
                )
            }
        } else {
            defaultVideoOptions(preferredVideoFormat)
        }

        val audioOptions = listOf(
            FormatOption(
                id = "a_mp3",
                isAudio = true,
                title = "MP3",
                subtitle = "En iyi ses kalitesi",
                audioFormat = AudioFormat.MP3,
                estimatedSizeBytes = bestAudioSize
            ),
            FormatOption(
                id = "a_m4a",
                isAudio = true,
                title = "M4A",
                subtitle = "AAC yüksek uyumluluk",
                audioFormat = AudioFormat.M4A,
                estimatedSizeBytes = bestAudioSize
            ),
            FormatOption(
                id = "a_opus",
                isAudio = true,
                title = "OPUS",
                subtitle = "Küçük boyut, net ses",
                audioFormat = AudioFormat.OPUS,
                estimatedSizeBytes = bestAudioSize
            ),
            FormatOption(
                id = "a_flac",
                isAudio = true,
                title = "FLAC",
                subtitle = "Kayıpsız ses",
                audioFormat = AudioFormat.FLAC,
                estimatedSizeBytes = 0L
            )
        )

        return videoOptions to audioOptions
    }

    private fun normalizeHeightBucket(height: Int): Int {
        return when {
            height >= 2000 -> 2160
            height >= 1350 -> 1440
            height >= 1000 -> 1080
            height >= 680 -> 720
            height >= 450 -> 480
            height >= 330 -> 360
            height >= 220 -> 240
            else -> 144
        }
    }

    fun defaultVideoOptions(preferredVideoFormat: VideoFormat): List<FormatOption> {
        return listOf(
            FormatOption("v_1080", false, "Full HD (1080p)", preferredVideoFormat.label, 1080, preferredVideoFormat),
            FormatOption("v_720", false, "HD (720p)", preferredVideoFormat.label, 720, preferredVideoFormat),
            FormatOption("v_480", false, "480p", preferredVideoFormat.label, 480, preferredVideoFormat),
            FormatOption("v_360", false, "360p", preferredVideoFormat.label, 360, preferredVideoFormat)
        )
    }

    fun defaultAudioOptions(): List<FormatOption> {
        return listOf(
            FormatOption("a_mp3", true, "MP3", "En iyi ses kalitesi", audioFormat = AudioFormat.MP3),
            FormatOption("a_m4a", true, "M4A", "AAC yüksek uyumluluk", audioFormat = AudioFormat.M4A),
            FormatOption("a_opus", true, "OPUS", "Küçük boyut, net ses", audioFormat = AudioFormat.OPUS),
            FormatOption("a_flac", true, "FLAC", "Kayıpsız ses", audioFormat = AudioFormat.FLAC)
        )
    }

    fun download(
        rawUrl: String,
        settings: AppSettings,
        selectedOption: FormatOption? = null,
        processId: String,
        knownTitle: String?,
        onProgress: (DownloadProgress) -> Unit
    ): DownloadResult {
        val url = UrlUtils.extractUrl(rawUrl)
        val platform = UrlUtils.detectPlatform(url)
        val workDir = File(context.cacheDir, "dl_work/$processId")
        if (workDir.exists()) workDir.deleteRecursively()
        workDir.mkdirs()

        val effectiveMode = if (selectedOption != null) {
            if (selectedOption.isAudio) DownloadMode.AUDIO else DownloadMode.VIDEO
        } else {
            settings.mode
        }
        val effectiveAudioFormat = selectedOption?.audioFormat ?: settings.audioFormat
        val effectiveVideoFormat = selectedOption?.videoFormat ?: settings.videoFormat
        val effectiveHeight = if (selectedOption != null && !selectedOption.isAudio) {
            selectedOption.videoHeight
        } else {
            settings.videoQuality.heightLimit
        }

        val formatLabel = if (effectiveMode == DownloadMode.AUDIO) {
            effectiveAudioFormat.label
        } else {
            val q = if (effectiveHeight != null) "${effectiveHeight}p" else "En İyi"
            "${effectiveVideoFormat.label} · $q"
        }
        val subFolder = if (settings.organizeByPlatform) {
            "MedyaIndirici/${platform.folderName}"
        } else {
            "MedyaIndirici"
        }

        try {
            val request = YoutubeDLRequest(url).apply {
                addOption("--newline")
                addOption("--no-warnings")
                addOption("--no-mtime")
                addOption("--restrict-filenames")
                addOption("--retries", "10")
                addOption("--fragment-retries", "10")
                addOption("--concurrent-fragments", "4")
                addOption("-o", File(workDir, "%(title).120s [%(id)s].%(ext)s").absolutePath)

                if (settings.downloadPlaylist) {
                    addOption("--yes-playlist")
                } else {
                    addOption("--no-playlist")
                }

                if (effectiveMode == DownloadMode.AUDIO) {
                    addOption("-x")
                    addOption("--audio-format", effectiveAudioFormat.ext)
                    addOption("--audio-quality", "0")
                    if (settings.embedThumbnail &&
                        (effectiveAudioFormat.ext == "mp3" || effectiveAudioFormat.ext == "m4a" || effectiveAudioFormat.ext == "flac")
                    ) {
                        addOption("--embed-thumbnail")
                    }
                    addOption("--add-metadata")
                } else {
                    val ext = effectiveVideoFormat.ext
                    val selector = if (effectiveHeight != null) {
                        "bestvideo[height<=$effectiveHeight][ext=$ext]+bestaudio/bestvideo[height<=$effectiveHeight]+bestaudio/best[height<=$effectiveHeight]/best"
                    } else {
                        "bestvideo[ext=$ext]+bestaudio/bestvideo+bestaudio/best"
                    }
                    addOption("-f", selector)
                    addOption("--merge-output-format", ext)
                    if (settings.subtitleOption.code != null) {
                        addOption("--write-subs")
                        addOption("--write-auto-subs")
                        addOption("--sub-langs", settings.subtitleOption.code)
                        if (ext == "mp4" || ext == "mkv") {
                            addOption("--embed-subs")
                        }
                    }
                }

                applyCookiesIfAvailable(this, settings)
            }

            var lastPercent = 0f
            val response = YoutubeDL.getInstance().execute(request, processId) { progress, etaInSeconds, line ->
                val cleanLine = line.trim()
                val safePercent = if (progress >= 0f) {
                    lastPercent = progress.coerceIn(0f, 100f)
                    lastPercent
                } else {
                    lastPercent
                }

                val speed = speedRegex.find(cleanLine)?.groupValues?.getOrNull(1).orEmpty()
                val eta = when {
                    etaInSeconds > 0L -> UrlUtils.formatDuration(etaInSeconds)
                    else -> etaRegex.find(cleanLine)?.groupValues?.getOrNull(1).orEmpty()
                }
                val status = when {
                    cleanLine.contains("[Merger]", ignoreCase = true) ||
                        cleanLine.contains("Merging formats", ignoreCase = true) -> "Video ve ses birleştiriliyor..."
                    cleanLine.contains("[ExtractAudio]", ignoreCase = true) -> "Ses dosyası dönüştürülüyor..."
                    cleanLine.contains("[EmbedThumbnail]", ignoreCase = true) -> "Kapak görseli ekleniyor..."
                    cleanLine.contains("[EmbedSubtitle]", ignoreCase = true) -> "Altyazı gömülüyor..."
                    cleanLine.contains("[download]", ignoreCase = true) && safePercent >= 99.5f -> "Tamamlanıyor..."
                    cleanLine.contains("[download]", ignoreCase = true) -> "İndiriliyor..."
                    cleanLine.isNotEmpty() -> "Hazırlanıyor..."
                    else -> "İndiriliyor..."
                }

                onProgress(
                    DownloadProgress(
                        percent = safePercent,
                        speedText = speed,
                        etaText = eta,
                        statusLine = status
                    )
                )
            }

            val producedFiles = workDir.walkTopDown()
                .filter { it.isFile && it.length() > 0L }
                .filter { it.extension.lowercase(Locale.ROOT) !in ignoredExtensions }
                .sortedByDescending { it.lastModified() }
                .toList()

            if (producedFiles.isEmpty()) {
                val hint = translateFriendlyError(response.err.ifBlank { response.out }, platform)
                throw RuntimeException(hint)
            }

            onProgress(
                DownloadProgress(
                    percent = 100f,
                    speedText = "",
                    etaText = "",
                    statusLine = "İndirilenler klasörüne kaydediliyor..."
                )
            )

            val historyItems = mutableListOf<HistoryItem>()
            for (file in producedFiles) {
                val mimeType = guessMimeType(file.name, effectiveMode)
                val savedUri = publishToDownloads(file, subFolder, mimeType)
                val itemTitle = if (producedFiles.size == 1 && !knownTitle.isNullOrBlank()) {
                    knownTitle
                } else {
                    file.nameWithoutExtension
                }
                historyItems += HistoryItem(
                    title = itemTitle,
                    url = url,
                    platform = platform,
                    formatLabel = formatLabel,
                    fileSizeBytes = file.length(),
                    fileUri = savedUri?.toString(),
                    mimeType = mimeType
                )
            }

            return DownloadResult(
                historyItems = historyItems,
                savedCount = historyItems.size,
                lastFolderLabel = "Downloads/$subFolder"
            )
        } catch (e: CanceledException) {
            throw e
        } catch (_: InterruptedException) {
            throw CancellationException("İndirme iptal edildi.")
        } catch (e: Exception) {
            throw RuntimeException(translateFriendlyError(e.message, platform), e)
        } finally {
            workDir.deleteRecursively()
        }
    }

    fun cancel(processId: String) {
        try {
            YoutubeDL.getInstance().destroyProcessById(processId)
        } catch (_: Exception) {
        }
    }

    fun updateYtDlp(): String {
        val status = YoutubeDL.getInstance().updateYoutubeDL(context, UpdateChannel.STABLE)
        val version = try {
            YoutubeDL.getInstance().version(context)
        } catch (_: Exception) {
            null
        }
        return when (status) {
            UpdateStatus.DONE -> if (version != null) {
                "yt-dlp güncellendi ($version)."
            } else {
                "yt-dlp başarıyla güncellendi."
            }
            UpdateStatus.ALREADY_UP_TO_DATE -> if (version != null) {
                "yt-dlp zaten güncel ($version)."
            } else {
                "yt-dlp zaten güncel."
            }
            else -> "Güncelleme kontrolü tamamlandı."
        }
    }

    private fun applyCookiesIfAvailable(request: YoutubeDLRequest, settings: AppSettings) {
        if (settings.cookiesFileName.isNullOrBlank()) return
        val file = cookiesFileProvider()
        if (file != null && file.exists() && file.length() > 0L) {
            request.addOption("--cookies", file.absolutePath)
        }
    }

    private fun publishToDownloads(source: File, relativeFolder: String, mimeType: String): Uri? {
        val safeName = source.name.replace(Regex("""[\\/:*?"<>|]"""), "_").take(140)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$relativeFolder/"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Dosya İndirilenler klasörüne oluşturulamadı.")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    source.inputStream().use { input -> input.copyTo(out) }
                } ?: throw IllegalStateException("Dosya yazılamadı.")
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val downloadsDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                relativeFolder
            )
            downloadsDir.mkdirs()
            var target = File(downloadsDir, safeName)
            var counter = 1
            while (target.exists()) {
                target = File(downloadsDir, "${source.nameWithoutExtension}_$counter.${source.extension}")
                counter++
            }
            source.copyTo(target, overwrite = false)
            MediaScannerConnection.scanFile(
                context,
                arrayOf(target.absolutePath),
                arrayOf(mimeType),
                null
            )
            Uri.fromFile(target)
        }
    }

    private fun guessMimeType(fileName: String, mode: DownloadMode): String {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val detected = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        if (!detected.isNullOrBlank()) return detected
        return when (mode) {
            DownloadMode.AUDIO -> "audio/*"
            DownloadMode.VIDEO -> "video/*"
        }
    }

    private fun translateFriendlyError(rawMessage: String?, platform: PlatformType): String {
        val raw = rawMessage.orEmpty().trim()
        val lower = raw.lowercase(Locale.ROOT)

        return when {
            lower.contains("login") || lower.contains("cookies") ||
                lower.contains("empty media response") || lower.contains("not granting access") ||
                lower.contains("rate-limit reached") || lower.contains("sign in to confirm") -> {
                val hint = if (platform == PlatformType.INSTAGRAM || platform == PlatformType.X) {
                    "Ayarlar > Çerez Dosyası (cookies.txt) ekleyerek tekrar dene."
                } else {
                    "Bu içerik giriş gerektirebilir; Ayarlar'dan cookies.txt ekleyebilirsin."
                }
                "Giriş veya doğrulama gerekiyor. $hint"
            }

            lower.contains("private") || lower.contains("protected") ->
                "Bu içerik gizli veya korumalı olduğu için indirilemiyor."

            lower.contains("video unavailable") || lower.contains("not found") ||
                lower.contains("404") || lower.contains("has been removed") ->
                "İçerik bulunamadı, silinmiş veya artık erişilebilir değil."

            lower.contains("age-restricted") || lower.contains("age restricted") ->
                "Yaş kısıtlamalı içerik. Ayarlar'dan cookies.txt ekleyip tekrar dene."

            lower.contains("geo") || lower.contains("not available in your country") ->
                "Bu içerik bulunduğun bölgede kullanılamıyor."

            lower.contains("drm") ->
                "Bu içerik DRM korumalı olduğu için indirilemez."

            lower.contains("unsupported url") ->
                "Bu bağlantı desteklenmiyor. Geçerli bir video veya gönderi bağlantısı gir."

            lower.contains("unable to resolve host") || lower.contains("network") ||
                lower.contains("timed out") || lower.contains("connection") ->
                "İnternet bağlantısı hatası. Bağlantını kontrol edip tekrar dene."

            raw.isNotBlank() -> {
                val firstLine = raw.lineSequence()
                    .firstOrNull { it.contains("ERROR:", ignoreCase = true) }
                    ?.substringAfter("ERROR:", "")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: raw.lineSequence().lastOrNull()?.trim().orEmpty()
                "İndirme hatası: ${firstLine.take(180)}"
            }

            else -> "Bilinmeyen bir hata oluştu. Bağlantıyı kontrol edip tekrar dene."
        }
    }
}
