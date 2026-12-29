package com.selimmert.medyaindirici.data

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class PreferencesStore(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val cookiesFile: File
        get() = File(context.filesDir, COOKIES_FILENAME)

    fun loadSettings(): AppSettings {
        val mode = enumOrDefault(prefs.getString(KEY_MODE, null), DownloadMode.VIDEO)
        val quality = enumOrDefault(prefs.getString(KEY_VIDEO_QUALITY, null), VideoQuality.Q1080)
        val videoFmt = enumOrDefault(prefs.getString(KEY_VIDEO_FORMAT, null), VideoFormat.MP4)
        val audioFmt = enumOrDefault(prefs.getString(KEY_AUDIO_FORMAT, null), AudioFormat.MP3)
        val subtitle = enumOrDefault(prefs.getString(KEY_SUBTITLE, null), SubtitleOption.NONE)
        val storedCookieName = prefs.getString(KEY_COOKIES_NAME, null)
        val validCookieName = if (storedCookieName != null && cookiesFile.exists() && cookiesFile.length() > 0) {
            storedCookieName
        } else {
            null
        }

        return AppSettings(
            mode = mode,
            videoQuality = quality,
            videoFormat = videoFmt,
            audioFormat = audioFmt,
            organizeByPlatform = prefs.getBoolean(KEY_ORGANIZE_PLATFORM, true),
            downloadPlaylist = prefs.getBoolean(KEY_PLAYLIST, false),
            subtitleOption = subtitle,
            embedThumbnail = prefs.getBoolean(KEY_EMBED_THUMB, true),
            cookiesFileName = validCookieName
        )
    }

    fun saveSettings(settings: AppSettings) {
        prefs.edit()
            .putString(KEY_MODE, settings.mode.name)
            .putString(KEY_VIDEO_QUALITY, settings.videoQuality.name)
            .putString(KEY_VIDEO_FORMAT, settings.videoFormat.name)
            .putString(KEY_AUDIO_FORMAT, settings.audioFormat.name)
            .putBoolean(KEY_ORGANIZE_PLATFORM, settings.organizeByPlatform)
            .putBoolean(KEY_PLAYLIST, settings.downloadPlaylist)
            .putString(KEY_SUBTITLE, settings.subtitleOption.name)
            .putBoolean(KEY_EMBED_THUMB, settings.embedThumbnail)
            .putString(KEY_COOKIES_NAME, settings.cookiesFileName)
            .apply()
    }

    fun importCookies(uri: Uri, displayName: String?): String {
        val resolver = context.contentResolver
        val temp = File(context.filesDir, "$COOKIES_FILENAME.tmp")
        resolver.openInputStream(uri)?.use { input ->
            temp.outputStream().use { output ->
                input.copyTo(output)
            }
        } ?: throw IllegalStateException("Seçilen dosya okunamadı.")

        if (temp.length() == 0L) {
            temp.delete()
            throw IllegalStateException("Seçilen cookies.txt dosyası boş.")
        }
        if (cookiesFile.exists()) {
            cookiesFile.delete()
        }
        if (!temp.renameTo(cookiesFile)) {
            temp.copyTo(cookiesFile, overwrite = true)
            temp.delete()
        }
        return displayName?.takeIf { it.isNotBlank() } ?: COOKIES_FILENAME
    }

    fun clearCookies() {
        if (cookiesFile.exists()) {
            cookiesFile.delete()
        }
        prefs.edit().remove(KEY_COOKIES_NAME).apply()
    }

    fun loadHistory(): List<HistoryItem> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    add(
                        HistoryItem(
                            id = obj.optString("id"),
                            title = obj.optString("title"),
                            url = obj.optString("url"),
                            platform = enumOrDefault(obj.optString("platform"), PlatformType.OTHER),
                            formatLabel = obj.optString("formatLabel"),
                            fileSizeBytes = obj.optLong("fileSizeBytes", 0L),
                            fileUri = obj.optString("fileUri").takeIf { it.isNotBlank() },
                            mimeType = obj.optString("mimeType", "*/*"),
                            timestampMs = obj.optLong("timestampMs", 0L)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveHistory(items: List<HistoryItem>) {
        val trimmed = items.take(MAX_HISTORY)
        val array = JSONArray()
        for (item in trimmed) {
            val obj = JSONObject()
                .put("id", item.id)
                .put("title", item.title)
                .put("url", item.url)
                .put("platform", item.platform.name)
                .put("formatLabel", item.formatLabel)
                .put("fileSizeBytes", item.fileSizeBytes)
                .put("fileUri", item.fileUri ?: "")
                .put("mimeType", item.mimeType)
                .put("timestampMs", item.timestampMs)
            array.put(obj)
        }
        prefs.edit().putString(KEY_HISTORY, array.toString()).apply()
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(value: String?, default: T): T {
        if (value.isNullOrBlank()) return default
        return try {
            enumValueOf<T>(value)
        } catch (_: IllegalArgumentException) {
            default
        }
    }

    companion object {
        private const val PREFS_NAME = "medya_indirici_prefs"
        private const val COOKIES_FILENAME = "cookies.txt"
        private const val MAX_HISTORY = 100

        private const val KEY_MODE = "mode"
        private const val KEY_VIDEO_QUALITY = "video_quality"
        private const val KEY_VIDEO_FORMAT = "video_format"
        private const val KEY_AUDIO_FORMAT = "audio_format"
        private const val KEY_ORGANIZE_PLATFORM = "organize_platform"
        private const val KEY_PLAYLIST = "playlist"
        private const val KEY_SUBTITLE = "subtitle"
        private const val KEY_EMBED_THUMB = "embed_thumb"
        private const val KEY_COOKIES_NAME = "cookies_name"
        private const val KEY_HISTORY = "download_history_json"
    }
}
