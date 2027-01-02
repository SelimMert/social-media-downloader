package com.selimmert.medyaindirici.data

import java.net.URI
import java.util.Locale
import java.util.UUID

enum class PlatformType(
    val displayName: String,
    val badge: String,
    val folderName: String,
    val colorHex: Long
) {
    YOUTUBE("YouTube", "YT", "YouTube", 0xFFFF0033),
    INSTAGRAM("Instagram", "IG", "Instagram", 0xFFE1306C),
    X("X (Twitter)", "X", "X", 0xFFCBD5E1),
    TIKTOK("TikTok", "TT", "TikTok", 0xFF25F4EE),
    OTHER("Web / Diğer", "WEB", "Diğer", 0xFF8B5CF6)
}

enum class DownloadMode(val label: String, val subtitle: String) {
    VIDEO("Video", "Görüntü + ses olarak indir"),
    AUDIO("Sadece Ses", "MP3, M4A veya FLAC olarak çıkar")
}

enum class VideoQuality(val label: String, val heightLimit: Int?) {
    BEST("En İyi", null),
    Q2160("4K (2160p)", 2160),
    Q1440("2K (1440p)", 1440),
    Q1080("1080p", 1080),
    Q720("720p", 720),
    Q480("480p", 480),
    Q360("360p", 360)
}

enum class AudioFormat(val ext: String, val label: String) {
    MP3("mp3", "MP3"),
    M4A("m4a", "M4A"),
    OPUS("opus", "OPUS"),
    FLAC("flac", "FLAC")
}

enum class VideoFormat(val ext: String, val label: String) {
    MP4("mp4", "MP4"),
    MKV("mkv", "MKV"),
    WEBM("webm", "WEBM")
}

enum class SubtitleOption(val code: String?, val label: String) {
    NONE(null, "Kapalı"),
    TR("tr", "Türkçe (tr)"),
    EN("en", "İngilizce (en)"),
    TR_EN("tr,en", "TR + EN")
}

data class AppSettings(
    val mode: DownloadMode = DownloadMode.VIDEO,
    val videoQuality: VideoQuality = VideoQuality.Q1080,
    val videoFormat: VideoFormat = VideoFormat.MP4,
    val audioFormat: AudioFormat = AudioFormat.MP3,
    val organizeByPlatform: Boolean = true,
    val downloadPlaylist: Boolean = false,
    val subtitleOption: SubtitleOption = SubtitleOption.NONE,
    val embedThumbnail: Boolean = true,
    val cookiesFileName: String? = null
)

data class FormatOption(
    val id: String,
    val isAudio: Boolean,
    val title: String,
    val subtitle: String,
    val videoHeight: Int? = null,
    val videoFormat: VideoFormat? = null,
    val audioFormat: AudioFormat? = null,
    val estimatedSizeBytes: Long = 0L,
    val directMediaUrl: String? = null,
    val directAudioUrl: String? = null,
    val directVideoLength: Long = 0L,
    val directAudioLength: Long = 0L,
    val directUserAgent: String? = null,
    val directVideoContainer: String? = null,
    val directAudioContainer: String? = null
)

data class MediaPreview(
    val url: String,
    val title: String,
    val uploader: String,
    val durationSeconds: Long,
    val thumbnailUrl: String?,
    val platform: PlatformType,
    val videoOptions: List<FormatOption> = emptyList(),
    val audioOptions: List<FormatOption> = emptyList()
)

data class ActiveDownloadTask(
    val id: String,
    val url: String,
    val title: String,
    val platform: PlatformType,
    val formatLabel: String,
    val percent: Float = 0f,
    val speedText: String = "",
    val etaText: String = "",
    val statusLine: String = "Sırada...",
    val isQueued: Boolean = true
)

data class HistoryItem(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val url: String,
    val platform: PlatformType,
    val formatLabel: String,
    val fileSizeBytes: Long,
    val fileUri: String?,
    val mimeType: String,
    val timestampMs: Long = System.currentTimeMillis()
)

data class DownloadProgress(
    val percent: Float = 0f,
    val speedText: String = "",
    val etaText: String = "",
    val statusLine: String = "Hazırlanıyor..."
)

sealed interface EngineState {
    data object Initializing : EngineState
    data class Ready(val ytdlpVersion: String?) : EngineState
    data class Error(val message: String) : EngineState
}

object UrlUtils {
    private val URL_REGEX = Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE)

    /**
     * Paylasim metni ("Bu videoya bak! https://youtu.be/...") icinden gercek baglantiyi ayiklar.
     */
    fun extractUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val match = URL_REGEX.find(trimmed)
        return if (match != null) {
            match.value.trimEnd('.', ',', ';', ')', ']', '}')
        } else {
            normalizeUrl(trimmed)
        }
    }

    fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return trimmed
        }
        return "https://$trimmed"
    }

    fun isValidHttpUrl(raw: String): Boolean {
        if (raw.isBlank()) return false
        return try {
            val uri = URI(normalizeUrl(raw))
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            val host = uri.host
            (scheme == "http" || scheme == "https") && !host.isNullOrBlank() && host.contains('.')
        } catch (_: Exception) {
            false
        }
    }

    fun detectPlatform(raw: String): PlatformType {
        if (raw.isBlank()) return PlatformType.OTHER
        val host = try {
            URI(extractUrl(raw)).host?.lowercase(Locale.ROOT)?.removePrefix("www.")?.removePrefix("m.") ?: ""
        } catch (_: Exception) {
            ""
        }
        return when {
            host == "youtube.com" || host.endsWith(".youtube.com") ||
                host == "youtu.be" || host == "youtube-nocookie.com" -> PlatformType.YOUTUBE

            host == "instagram.com" || host.endsWith(".instagram.com") ||
                host == "instagr.am" -> PlatformType.INSTAGRAM

            host == "x.com" || host.endsWith(".x.com") ||
                host == "twitter.com" || host.endsWith(".twitter.com") ||
                host == "fxtwitter.com" || host == "vxtwitter.com" ||
                host == "t.co" -> PlatformType.X

            host == "tiktok.com" || host.endsWith(".tiktok.com") ||
                host == "vm.tiktok.com" || host == "vt.tiktok.com" -> PlatformType.TIKTOK

            else -> PlatformType.OTHER
        }
    }

    fun formatDuration(seconds: Long): String {
        if (seconds <= 0L) return ""
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%d:%02d", m, s)
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return ""
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }
}
