package com.selimmert.medyaindirici.service

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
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
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream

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
    private val igShortcodeRegex = Regex("""/(?:reel|reels|p|tv)/([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
    private val xStatusRegex = Regex("""/status(?:es)?/(\d+)""", RegexOption.IGNORE_CASE)
    private val ytIdRegex = Regex(
        """(?:youtube\.com/(?:watch\?(?:.*&)?v=|shorts/|embed/|live/)|youtu\.be/)([A-Za-z0-9_-]{11})""",
        RegexOption.IGNORE_CASE
    )

    private val appUserAgent = "MedyaIndirici/2.0"
    private val mobileUserAgent =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private val discordBotUserAgent =
        "Mozilla/5.0 (compatible; Discordbot/2.0; +https://discordapp.com)"
    private val ytIosUserAgent =
        "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
    private val ytAndroidVrUserAgent =
        "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"

    private val previewCache = ConcurrentHashMap<String, MediaPreview>()
    private val knownContentLengths = ConcurrentHashMap<String, Long>()
    private val resolvedRedirectUrls = ConcurrentHashMap<String, String>()
    private val prewarmTasks = ConcurrentHashMap<String, Future<*>>()
    private val cancelledProcesses = ConcurrentHashMap.newKeySet<String>()
    private val ioExecutor = Executors.newCachedThreadPool()

    fun prewarmPlatformConnections() {
        val hosts = listOf(
            "https://www.youtube.com/generate_204",
            "https://api.vxtwitter.com/",
            "https://api.fxtwitter.com/",
            "https://tnktok.com/"
        )
        for (h in hosts) {
            ioExecutor.execute {
                var conn: HttpURLConnection? = null
                try {
                    conn = (URL(h).openConnection() as HttpURLConnection).apply {
                        requestMethod = "HEAD"
                        connectTimeout = 4_000
                        readTimeout = 4_000
                        setRequestProperty("User-Agent", appUserAgent)
                    }
                    conn.responseCode
                } catch (_: Exception) {
                } finally {
                    conn?.disconnect()
                }
            }
        }
    }

    private fun prewarmCdnUrlAsync(url: String?, userAgent: String?, cacheLength: Boolean) {
        if (url.isNullOrBlank()) return
        if (prewarmTasks.containsKey(url)) return
        if (prewarmTasks.size > 256) prewarmTasks.clear()

        val future = ioExecutor.submit {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 5_000
                    readTimeout = 5_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", userAgent ?: mobileUserAgent)
                    setRequestProperty("Range", "bytes=0-0")
                }
                val code = conn.responseCode
                val finalUrl = conn.url?.toString()
                if (!finalUrl.isNullOrBlank() && finalUrl != url) {
                    resolvedRedirectUrls[url] = finalUrl
                }
                if (cacheLength && code == 206) {
                    val total = parseContentRangeTotal(conn.getHeaderField("Content-Range"))
                    if (total > 0L) {
                        knownContentLengths[url] = total
                        if (!finalUrl.isNullOrBlank()) knownContentLengths[finalUrl] = total
                    }
                }
                try {
                    conn.inputStream.use { it.read(ByteArray(16)) }
                } catch (_: Exception) {
                }
            } catch (_: Exception) {
            } finally {
                conn?.disconnect()
            }
        }
        prewarmTasks.putIfAbsent(url, future)
    }

    fun fetchPreview(rawUrl: String, settings: AppSettings): MediaPreview {
        val url = UrlUtils.extractUrl(rawUrl)
        val platform = UrlUtils.detectPlatform(url)
        val cacheKey = "$url|${settings.videoFormat.ext}|${settings.downloadPlaylist}"
        previewCache[cacheKey]?.let { return it }

        val hasCookies = !settings.cookiesFileName.isNullOrBlank()
        val startMs = System.currentTimeMillis()

        // 1. Sub-second native HTTP onizleme (Python / yt-dlp baslatmadan ~0.3 sn!)
        val fastPreview = when (platform) {
            PlatformType.YOUTUBE -> if (!settings.downloadPlaylist) {
                fetchYouTubeFast(url, settings.videoFormat)
            } else null

            PlatformType.INSTAGRAM -> if (!hasCookies) {
                fetchInstagramEmbedFallback(url, settings.videoFormat)
            } else null

            PlatformType.X -> if (!hasCookies) {
                fetchXFallback(url, settings.videoFormat)
            } else null

            PlatformType.TIKTOK -> fetchTikTokFast(url, settings.videoFormat)
            PlatformType.OTHER -> null
        }

        if (fastPreview != null) {
            Log.i("MedyaEngine", "Hizli onizleme ($platform): ${System.currentTimeMillis() - startMs} ms")
            previewCache[cacheKey] = fastPreview
            return fastPreview
        }

        // 2. Native hizli yol yetersizse yt-dlp ile cek
        val ytdlpPreview = tryFetchWithYtDlp(url, platform, settings, useAltYoutubeClient = false)
            ?: if (platform == PlatformType.YOUTUBE) {
                tryFetchWithYtDlp(url, platform, settings, useAltYoutubeClient = true)
            } else {
                null
            }

        if (ytdlpPreview != null) {
            Log.i("MedyaEngine", "yt-dlp onizleme ($platform): ${System.currentTimeMillis() - startMs} ms")
            previewCache[cacheKey] = ytdlpPreview
            return ytdlpPreview
        }

        // 3. Cerezli modda yt-dlp basarisiz olursa yine herkese acik fallback'i dene
        if (hasCookies && platform == PlatformType.INSTAGRAM) {
            fetchInstagramEmbedFallback(url, settings.videoFormat)?.let {
                previewCache[cacheKey] = it
                return it
            }
        }
        if (hasCookies && platform == PlatformType.X) {
            fetchXFallback(url, settings.videoFormat)?.let {
                previewCache[cacheKey] = it
                return it
            }
        }

        throw RuntimeException(buildFallbackFailureMessage(platform))
    }

    private data class YtStreamCandidate(
        val url: String?,
        val contentLength: Long,
        val bitrate: Long,
        val container: String,
        val isProgressive: Boolean,
        val isAvc: Boolean
    )

    private fun isBetterVideoCandidate(cand: YtStreamCandidate, existing: YtStreamCandidate, preferAvc: Boolean): Boolean {
        val candHasUrl = !cand.url.isNullOrBlank()
        val exHasUrl = !existing.url.isNullOrBlank()
        if (candHasUrl != exHasUrl) return candHasUrl
        if (cand.isProgressive != existing.isProgressive) return !cand.isProgressive
        if (preferAvc && cand.isAvc != existing.isAvc) return cand.isAvc
        if (cand.bitrate != existing.bitrate) return cand.bitrate > existing.bitrate
        return cand.contentLength > existing.contentLength
    }

    private fun isBetterAudioCandidate(cand: YtStreamCandidate, existing: YtStreamCandidate): Boolean {
        val candHasUrl = !cand.url.isNullOrBlank()
        val exHasUrl = !existing.url.isNullOrBlank()
        if (candHasUrl != exHasUrl) return candHasUrl
        if (cand.bitrate != existing.bitrate) return cand.bitrate > existing.bitrate
        return cand.contentLength > existing.contentLength
    }

    /**
     * YouTube InnerTube IOS (ve yedek ANDROID_VR) API ile Python baslatmadan ~0.3 sn icinde
     * baslik, kanal, sure, kapak ve videonun GERCEK kalitelerini + dogrudan CDN URL'lerini ceker.
     */
    private fun fetchYouTubeFast(
        originalUrl: String,
        preferredVideoFormat: VideoFormat
    ): MediaPreview? {
        val videoId = ytIdRegex.find(originalUrl)?.groupValues?.getOrNull(1) ?: return null
        val clients = listOf(
            """{"videoId":"$videoId","context":{"client":{"clientName":"IOS","clientVersion":"20.10.4","deviceMake":"Apple","deviceModel":"iPhone16,2","hl":"tr","gl":"TR"}},"contentCheckOk":true,"racyCheckOk":true}""" to ytIosUserAgent,
            """{"videoId":"$videoId","context":{"client":{"clientName":"ANDROID_VR","clientVersion":"1.60.19","androidSdkVersion":34,"hl":"tr","gl":"TR"}},"contentCheckOk":true,"racyCheckOk":true}""" to ytAndroidVrUserAgent
        )

        for ((payload, clientUa) in clients) {
            val jsonText = httpPostJson("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", payload, clientUa)
                ?: continue
            try {
                val root = JSONObject(jsonText)
                val status = root.optJSONObject("playabilityStatus")?.optString("status", "")
                val details = root.optJSONObject("videoDetails")
                val streamingData = root.optJSONObject("streamingData")
                if (status != "OK" || details == null || streamingData == null) continue

                val bestMp4ByHeight = mutableMapOf<Int, YtStreamCandidate>()
                val bestAnyByHeight = mutableMapOf<Int, YtStreamCandidate>()
                val bestProgByHeight = mutableMapOf<Int, YtStreamCandidate>()
                var bestM4a: YtStreamCandidate? = null
                var bestAnyAudio: YtStreamCandidate? = null

                fun scanArray(arr: org.json.JSONArray?, isProg: Boolean) {
                    if (arr == null) return
                    for (i in 0 until arr.length()) {
                        val f = arr.optJSONObject(i) ?: continue
                        val mime = f.optString("mimeType", "")
                        val size = f.optString("contentLength").toLongOrNull() ?: 0L
                        val bitrate = f.optLong("bitrate", 0L)
                        val directUrl = f.optString("url").takeIf { it.startsWith("http", ignoreCase = true) }

                        if (mime.startsWith("video/", ignoreCase = true)) {
                            val res = parseTrueResolution(
                                qualityLabel = f.optString("qualityLabel", ""),
                                width = f.optInt("width", 0),
                                height = f.optInt("height", 0)
                            )
                            if (res >= 144) {
                                val isMp4 = mime.startsWith("video/mp4", ignoreCase = true)
                                val isAvc = mime.contains("avc1", ignoreCase = true)
                                val cand = YtStreamCandidate(
                                    url = directUrl,
                                    contentLength = size,
                                    bitrate = bitrate,
                                    container = if (isMp4) "mp4" else "webm",
                                    isProgressive = isProg,
                                    isAvc = isAvc
                                )
                                if (isProg && directUrl != null) {
                                    val prevP = bestProgByHeight[res]
                                    if (prevP == null || cand.bitrate > prevP.bitrate) {
                                        bestProgByHeight[res] = cand
                                    }
                                }
                                val prevAny = bestAnyByHeight[res]
                                if (prevAny == null || isBetterVideoCandidate(cand, prevAny, preferAvc = false)) {
                                    bestAnyByHeight[res] = cand
                                }
                                if (isMp4) {
                                    val prevMp4 = bestMp4ByHeight[res]
                                    if (prevMp4 == null || isBetterVideoCandidate(cand, prevMp4, preferAvc = true)) {
                                        bestMp4ByHeight[res] = cand
                                    }
                                }
                            }
                        } else if (mime.startsWith("audio/", ignoreCase = true) && !isProg) {
                            val isM4a = mime.startsWith("audio/mp4", ignoreCase = true)
                            val cand = YtStreamCandidate(
                                url = directUrl,
                                contentLength = size,
                                bitrate = bitrate,
                                container = if (isM4a) "m4a" else "webm",
                                isProgressive = false,
                                isAvc = false
                            )
                            if (isM4a && (bestM4a == null || isBetterAudioCandidate(cand, bestM4a!!))) {
                                bestM4a = cand
                            }
                            if (bestAnyAudio == null || isBetterAudioCandidate(cand, bestAnyAudio!!)) {
                                bestAnyAudio = cand
                            }
                        }
                    }
                }

                scanArray(streamingData.optJSONArray("adaptiveFormats"), false)
                scanArray(streamingData.optJSONArray("formats"), true)

                if (bestAnyByHeight.isEmpty()) continue

                val title = details.optString("title").ifBlank { "YouTube Video" }
                val author = details.optString("author").orEmpty()
                val duration = details.optString("lengthSeconds").toLongOrNull() ?: 0L
                val thumbs = details.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
                val thumbUrl = if (thumbs != null && thumbs.length() > 0) {
                    thumbs.optJSONObject(thumbs.length() - 1)?.optString("url")
                } else {
                    "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
                }

                val chosenAudio = bestM4a?.takeIf { !it.url.isNullOrBlank() } ?: bestAnyAudio
                val audioEst = chosenAudio?.contentLength ?: 0L
                val audioDirectUrl = chosenAudio?.url
                val audioContainer = chosenAudio?.container ?: "m4a"

                var prewarmTarget: String? = null
                val videoOptions = bestAnyByHeight.keys.sortedDescending().map { h ->
                    val mp4Cand = bestMp4ByHeight[h]
                    var chosen = if (preferredVideoFormat == VideoFormat.MP4 && !mp4Cand?.url.isNullOrBlank()) {
                        mp4Cand
                    } else {
                        bestAnyByHeight[h]
                    }
                    if (chosen?.url.isNullOrBlank()) {
                        bestProgByHeight[h]?.let { chosen = it }
                    }

                    val isProg = chosen?.isProgressive == true
                    val rawSize = chosen?.contentLength ?: 0L
                    val estTotal = if (rawSize > 0L) (if (isProg) rawSize else rawSize + audioEst) else 0L
                    val badge = when {
                        h >= 2160 -> "4K (${h}p)"
                        h >= 1440 -> "2K (${h}p)"
                        h >= 1080 -> "Full HD (${h}p)"
                        h >= 720 -> "HD (${h}p)"
                        else -> "${h}p"
                    }
                    if (prewarmTarget == null && !chosen?.url.isNullOrBlank()) {
                        prewarmTarget = chosen?.url
                    }
                    FormatOption(
                        id = "v_$h",
                        isAudio = false,
                        title = badge,
                        subtitle = preferredVideoFormat.label,
                        videoHeight = h,
                        videoFormat = preferredVideoFormat,
                        estimatedSizeBytes = estTotal,
                        directMediaUrl = chosen?.url,
                        directVideoLength = rawSize,
                        directAudioUrl = if (isProg) null else audioDirectUrl,
                        directAudioLength = if (isProg) 0L else audioEst,
                        directUserAgent = clientUa,
                        directVideoContainer = chosen?.container ?: "mp4",
                        directAudioContainer = audioContainer
                    )
                }

                prewarmCdnUrlAsync(prewarmTarget, clientUa, cacheLength = false)

                return MediaPreview(
                    url = originalUrl,
                    title = title,
                    uploader = author,
                    durationSeconds = duration,
                    thumbnailUrl = thumbUrl,
                    platform = PlatformType.YOUTUBE,
                    videoOptions = videoOptions,
                    audioOptions = defaultAudioOptions(
                        bestAudioSize = audioEst,
                        directAudioUrl = audioDirectUrl,
                        directAudioLength = audioEst,
                        directUserAgent = clientUa,
                        directAudioContainer = audioContainer
                    )
                )
            } catch (e: Exception) {
                Log.w("MedyaEngine", "YouTube InnerTube parse hatasi: ${e.message}")
            }
        }

        return null
    }

    private val qualityLabelRegex = Regex("""(\d{3,4})p""", RegexOption.IGNORE_CASE)

    /**
     * Dikey (Shorts 1080x1920) ve yatay (1920x1080) videolarin ikisi icin de dogru cozunurlugu verir.
     */
    private fun parseTrueResolution(qualityLabel: String, width: Int, height: Int): Int {
        val fromLabel = qualityLabelRegex.find(qualityLabel)?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (fromLabel != null && fromLabel >= 144) {
            return normalizeHeightBucket(fromLabel)
        }
        val shortEdge = when {
            width > 0 && height > 0 -> minOf(width, height)
            height > 0 -> height
            else -> width
        }
        return if (shortEdge >= 144) normalizeHeightBucket(shortEdge) else 0
    }

    /**
     * TikTok ultra-hizli onizleme:
     * 1) tnktok.com (fxTikTok) ~200-350ms tek istek + dogrudan kapak resmi (/generate/cover/<id>)
     * 2) tikwm.com API yedek
     */
    private fun fetchTikTokFast(
        originalUrl: String,
        preferredVideoFormat: VideoFormat
    ): MediaPreview? {
        fetchTikTokViaTnktok(originalUrl)?.let { return it }
        return fetchTikTokViaTikWm(originalUrl)
    }

    private fun fetchTikTokViaTnktok(originalUrl: String): MediaPreview? {
        return try {
            val uri = URI(originalUrl)
            val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
            val tnkHost = when {
                host.startsWith("vm.") -> "vm.tnktok.com"
                host.startsWith("vt.") -> "vt.tnktok.com"
                else -> "tnktok.com"
            }
            val pathAndQuery = (uri.rawPath ?: "") + (uri.rawQuery?.let { "?$it" } ?: "")
            val tnkUrl = "https://$tnkHost$pathAndQuery"

            val html = httpGetText(tnkUrl, discordBotUserAgent) ?: return null
            val rawVid = Regex("""property="og:video"\s+content="([^"]+)"""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)
                ?.replace("&amp;", "&")
                ?: return null
            val videoUrl = if (rawVid.startsWith("http", ignoreCase = true)) {
                rawVid
            } else {
                "https://$tnkHost$rawVid"
            }

            val ogTitle = extractMetaContent(html, "og:title")
            val ogDesc = extractMetaContent(html, "og:description")
            val creator = extractMetaContent(html, "twitter:creator")
            val ogImage = extractMetaContent(html, "og:image")

            val thumbUrl = ogImage.takeIf { it.isNotBlank() } ?: run {
                val id = Regex("""/generate/video/(\d+)""", RegexOption.IGNORE_CASE)
                    .find(videoUrl)?.groupValues?.getOrNull(1)
                if (id != null) "https://tnktok.com/generate/cover/$id" else null
            }

            val author = creator.ifBlank { ogTitle.ifBlank { "TikTok" } }
            val title = ogDesc.replace(Regex("\\s+"), " ").trim().take(95)
                .ifBlank { if (author.isNotBlank()) "TikTok · $author" else "TikTok Video" }

            prewarmCdnUrlAsync(videoUrl, discordBotUserAgent, cacheLength = true)

            MediaPreview(
                url = originalUrl,
                title = title,
                uploader = author,
                durationSeconds = 0L,
                thumbnailUrl = thumbUrl,
                platform = PlatformType.TIKTOK,
                videoOptions = listOf(
                    FormatOption(
                        id = "tt_tnk_hd",
                        isAudio = false,
                        title = "HD (Filigransız)",
                        subtitle = "MP4 · Doğrudan",
                        videoFormat = VideoFormat.MP4,
                        directMediaUrl = videoUrl,
                        directUserAgent = discordBotUserAgent
                    )
                ),
                audioOptions = defaultAudioOptions(
                    directMediaUrl = videoUrl,
                    directUserAgent = discordBotUserAgent
                )
            )
        } catch (e: Exception) {
            Log.w("MedyaEngine", "TikTok tnktok hatasi: ${e.message}")
            null
        }
    }

    private fun extractMetaContent(html: String, propertyName: String): String {
        val pattern = Regex(
            """property="${Regex.escape(propertyName)}"\s+content="([^"]*)"""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        return pattern.find(html)?.groupValues?.getOrNull(1)
            ?.replace("&amp;", "&")
            ?.replace("&quot;", "\"")
            ?.replace("&#39;", "'")
            ?.replace("&#x27;", "'")
            .orEmpty()
    }

    private fun fetchTikTokViaTikWm(originalUrl: String): MediaPreview? {
        val encoded = java.net.URLEncoder.encode(originalUrl, "UTF-8")
        val json = httpGetText("https://www.tikwm.com/api/?url=$encoded&hd=1", appUserAgent) ?: return null
        return try {
            val root = JSONObject(json)
            if (root.optInt("code", -1) != 0) return null
            val data = root.optJSONObject("data") ?: return null

            val title = data.optString("title").trim().replace(Regex("\\s+"), " ").take(95)
            val authorObj = data.optJSONObject("author")
            val author = authorObj?.optString("unique_id")?.takeIf { it.isNotBlank() }?.let { "@$it" }
                ?: authorObj?.optString("nickname").orEmpty()
            val duration = data.optLong("duration", 0L)
            val cover = data.optString("cover").takeIf { it.isNotBlank() }
                ?: data.optString("origin_cover").takeIf { it.isNotBlank() }

            val hdUrl = data.optString("hdplay").takeIf { it.startsWith("http", ignoreCase = true) }
            val sdUrl = data.optString("play").takeIf { it.startsWith("http", ignoreCase = true) }
            val musicUrl = data.optString("music").takeIf { it.startsWith("http", ignoreCase = true) }
            val hdSize = data.optLong("hd_size", 0L)
            val sdSize = data.optLong("size", 0L)

            if (hdUrl == null && sdUrl == null) return null

            val videoOptions = buildList {
                if (hdUrl != null) {
                    if (hdSize > 0L) knownContentLengths[hdUrl] = hdSize
                    add(
                        FormatOption(
                            id = "tt_hd",
                            isAudio = false,
                            title = "HD (Filigransız)",
                            subtitle = "MP4 · Doğrudan",
                            videoFormat = VideoFormat.MP4,
                            estimatedSizeBytes = hdSize,
                            directMediaUrl = hdUrl,
                            directVideoLength = hdSize
                        )
                    )
                }
                if (sdUrl != null && sdUrl != hdUrl) {
                    if (sdSize > 0L) knownContentLengths[sdUrl] = sdSize
                    add(
                        FormatOption(
                            id = "tt_sd",
                            isAudio = false,
                            title = "Standart (Filigransız)",
                            subtitle = "MP4 · Doğrudan",
                            videoFormat = VideoFormat.MP4,
                            estimatedSizeBytes = sdSize,
                            directMediaUrl = sdUrl,
                            directVideoLength = sdSize
                        )
                    )
                }
            }

            videoOptions.firstOrNull()?.let { prewarmCdnUrlAsync(it.directMediaUrl, mobileUserAgent, cacheLength = hdSize <= 0L) }

            val audioOptions = buildList {
                if (musicUrl != null) {
                    add(
                        FormatOption(
                            id = "tt_mp3",
                            isAudio = true,
                            title = "MP3",
                            subtitle = "Orijinal TikTok sesi",
                            audioFormat = AudioFormat.MP3,
                            directMediaUrl = musicUrl
                        )
                    )
                }
                addAll(defaultAudioOptions(directMediaUrl = hdUrl ?: sdUrl).filter { it.audioFormat != AudioFormat.MP3 || musicUrl == null })
            }

            MediaPreview(
                url = originalUrl,
                title = title.ifBlank { if (author.isNotBlank()) "TikTok · $author" else "TikTok Video" },
                uploader = author.ifBlank { "TikTok" },
                durationSeconds = duration,
                thumbnailUrl = cover,
                platform = PlatformType.TIKTOK,
                videoOptions = videoOptions,
                audioOptions = audioOptions
            )
        } catch (e: Exception) {
            Log.w("MedyaEngine", "TikTok tikwm parse hatasi: ${e.message}")
            null
        }
    }

    private fun httpPostJson(urlStr: String, jsonBody: String, userAgent: String = mobileUserAgent): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 6_000
                readTimeout = 8_000
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept-Encoding", "gzip")
            }
            conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode in 200..299) {
                val stream = if (conn.contentEncoding.equals("gzip", ignoreCase = true)) {
                    GZIPInputStream(conn.inputStream)
                } else {
                    conn.inputStream
                }
                stream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun resolveFinalUrl(urlStr: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                instanceFollowRedirects = true
                connectTimeout = 5_000
                readTimeout = 5_000
                setRequestProperty("User-Agent", mobileUserAgent)
            }
            conn.connect()
            conn.url?.toString()
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun tryFetchWithYtDlp(
        url: String,
        platform: PlatformType,
        settings: AppSettings,
        useAltYoutubeClient: Boolean
    ): MediaPreview? {
        val request = YoutubeDLRequest(url).apply {
            addOption("--dump-single-json")
            addOption("--no-warnings")
            addOption("--skip-download")
            addOption("--no-check-certificates")
            addOption("--socket-timeout", "10")
            addOption("--extractor-retries", "1")
            if (settings.downloadPlaylist) {
                addOption("--yes-playlist")
                addOption("--flat-playlist")
            } else {
                addOption("--no-playlist")
            }
            if (platform == PlatformType.YOUTUBE && useAltYoutubeClient) {
                addOption("--extractor-args", "youtube:player_client=android_vr")
            }
            applyCookiesIfAvailable(this, settings)
        }

        return try {
            val response = YoutubeDL.getInstance().execute(request, "preview_${System.currentTimeMillis()}", null)
            val out = response.out.trim()
            if (out.isEmpty()) {
                Log.w("MedyaEngine", "Preview bos cikti (alt=$useAltYoutubeClient): ${response.err.take(300)}")
                return null
            }

            val jsonStart = out.indexOf('{')
            val jsonText = if (jsonStart >= 0) out.substring(jsonStart) else out
            val root = JSONObject(jsonText)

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

            MediaPreview(
                url = url,
                title = title,
                uploader = uploader,
                durationSeconds = duration,
                thumbnailUrl = thumbnail,
                platform = platform,
                videoOptions = videoOptions,
                audioOptions = audioOptions
            )
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Instagram icin ozel cerezsiz cekici:
     * 1) eeinstagram.com (IP rate-limit'e takilmaz, ~1 sn'de HD MP4 + aciklama)
     * 2) Instagram /api/graphql (csrftoken + doc_id)
     * 3) Herkese acik /embed/captioned/ HTML
     */
    private fun fetchInstagramEmbedFallback(
        originalUrl: String,
        preferredVideoFormat: VideoFormat
    ): MediaPreview? {
        val shortcode = igShortcodeRegex.find(originalUrl)?.groupValues?.getOrNull(1) ?: return null

        // 1) eeinstagram.com (cerezsiz, hizli, dogrudan sesli HD MP4)
        fetchInstagramEe(originalUrl, shortcode)?.let { return it }

        // 2) Instagram /api/graphql ile dogrudan HD video URL'si dene
        fetchInstagramGraphQl(originalUrl, shortcode)?.let { return it }

        // 2) Herkese acik embed HTML yedeği
        val embedUrl = "https://www.instagram.com/p/$shortcode/embed/captioned/"
        val html = httpGetText(embedUrl) ?: return null

        val videoUrl = extractJsonStringField(html, "video_url")
            ?: Regex("""<video[^>]+src="([^"]+)"""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)?.let(::unescapeWebUrl)
            ?: return null

        val thumbUrl = extractJsonStringField(html, "display_url")
            ?: Regex("""class="EmbeddedMediaImage"[^>]+src="([^"]+)"""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)?.let(::unescapeWebUrl)

        val username = extractJsonStringField(html, "username").orEmpty()
        val caption = Regex("""class="Caption"[^>]*>(.*?)</div>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)
            ?.replace(Regex("<[^>]+>"), " ")
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.take(90)
            ?.takeIf { it.isNotBlank() }

        val title = caption ?: if (username.isNotBlank()) "Instagram · @$username" else "Instagram Video ($shortcode)"

        val videoOptions = listOf(
            FormatOption(
                id = "ig_direct_hd",
                isAudio = false,
                title = "Orijinal HD (MP4)",
                subtitle = "Doğrudan video",
                videoFormat = VideoFormat.MP4,
                directMediaUrl = videoUrl
            )
        )
        val audioOptions = defaultAudioOptions(directMediaUrl = videoUrl)

        return MediaPreview(
            url = originalUrl,
            title = title,
            uploader = if (username.isNotBlank()) "@$username" else "Instagram",
            durationSeconds = 0L,
            thumbnailUrl = thumbUrl,
            platform = PlatformType.INSTAGRAM,
            videoOptions = videoOptions,
            audioOptions = audioOptions
        )
    }

    private fun fetchInstagramEe(originalUrl: String, shortcode: String): MediaPreview? {
        var conn: HttpURLConnection? = null
        return try {
            val botUa = "Mozilla/5.0 (compatible; Discordbot/2.0; +https://discordapp.com)"
            conn = (URL("https://eeinstagram.com/reel/$shortcode/").openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 8_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", botUa)
            }
            if (conn.responseCode !in 200..299) return null
            val html = conn.inputStream.bufferedReader().use { it.readText() }

            val rawVid = Regex("""property="og:video(?::secure_url)?"\s+content="([^"]+)"""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)
                ?.replace("&amp;", "&")
                ?: return null
            val videoUrl = if (rawVid.startsWith("http", ignoreCase = true)) {
                rawVid
            } else {
                "https://eeinstagram.com$rawVid"
            }

            val rawThumb = Regex("""property="og:image"\s+content="([^"]+)"""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)
                ?.replace("&amp;", "&")
            val thumbUrl = when {
                rawThumb.isNullOrBlank() -> null
                rawThumb.startsWith("http", ignoreCase = true) -> rawThumb
                else -> "https://eeinstagram.com$rawThumb"
            }

            val desc = Regex("""property="og:description"\s+content="([^"]+)"""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(html)?.groupValues?.getOrNull(1)
                ?.replace("&amp;", "&")
                ?.replace("&quot;", "\"")
                ?.replace("&#39;", "'")
                ?.replace(Regex("\\s+"), " ")
                ?.trim()
                ?.take(90)
                ?.takeIf { it.isNotBlank() }

            val title = desc ?: "Instagram Video ($shortcode)"

            MediaPreview(
                url = originalUrl,
                title = title,
                uploader = "Instagram",
                durationSeconds = 0L,
                thumbnailUrl = thumbUrl,
                platform = PlatformType.INSTAGRAM,
                videoOptions = listOf(
                    FormatOption(
                        id = "ig_ee_hd",
                        isAudio = false,
                        title = "Orijinal HD",
                        subtitle = "MP4 · Doğrudan",
                        videoFormat = VideoFormat.MP4,
                        directMediaUrl = videoUrl
                    )
                ),
                audioOptions = defaultAudioOptions(directMediaUrl = videoUrl)
            )
        } catch (e: Exception) {
            Log.w("MedyaEngine", "eeinstagram hatasi: ${e.message}")
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun fetchInstagramGraphQl(originalUrl: String, shortcode: String): MediaPreview? {
        var initConn: HttpURLConnection? = null
        var postConn: HttpURLConnection? = null
        return try {
            // Once anasayfadan csrftoken al
            initConn = (URL("https://www.instagram.com/").openConnection() as HttpURLConnection).apply {
                connectTimeout = 5_000
                readTimeout = 6_000
                setRequestProperty("User-Agent", mobileUserAgent)
            }
            val cookies = initConn.headerFields["Set-Cookie"].orEmpty()
            val csrf = cookies.firstNotNullOfOrNull { c ->
                Regex("""csrftoken=([^;]+)""").find(c)?.groupValues?.getOrNull(1)
            } ?: return null
            val cookieHeader = cookies.mapNotNull { it.substringBefore(';').takeIf { p -> p.contains('=') } }.joinToString("; ")

            val body = "lsd=AVqbxe3J_YA&variables=%7B%22shortcode%22%3A%22$shortcode%22%7D&doc_id=8845758582119845"
            postConn = (URL("https://www.instagram.com/api/graphql").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 6_000
                readTimeout = 8_000
                setRequestProperty("User-Agent", mobileUserAgent)
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                setRequestProperty("X-IG-App-ID", "936619743392459")
                setRequestProperty("X-FB-LSD", "AVqbxe3J_YA")
                setRequestProperty("X-CSRFToken", csrf)
                setRequestProperty("Cookie", cookieHeader)
                setRequestProperty("Referer", "https://www.instagram.com/p/$shortcode/")
                setRequestProperty("Sec-Fetch-Site", "same-origin")
            }
            postConn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (postConn.responseCode !in 200..299) return null

            val text = postConn.inputStream.bufferedReader().use { it.readText() }
            val root = JSONObject(text)
            val media = root.optJSONObject("data")?.optJSONObject("xdt_shortcode_media") ?: return null
            val videoUrl = media.optString("video_url").takeIf { it.startsWith("http", ignoreCase = true) } ?: return null
            val thumbUrl = media.optString("display_url").takeIf { it.startsWith("http", ignoreCase = true) }
            val username = media.optJSONObject("owner")?.optString("username").orEmpty()
            val duration = media.optDouble("video_duration", 0.0).toLong()
            val captionEdges = media.optJSONObject("edge_media_to_caption")?.optJSONArray("edges")
            val caption = captionEdges?.optJSONObject(0)?.optJSONObject("node")?.optString("text")
                ?.replace(Regex("\\s+"), " ")?.trim()?.take(90)?.takeIf { it.isNotBlank() }

            val dims = media.optJSONObject("dimensions")
            val resLabel = if (dims != null) {
                val res = parseTrueResolution("", dims.optInt("width", 0), dims.optInt("height", 0))
                if (res >= 360) "Orijinal (${res}p)" else "Orijinal HD"
            } else {
                "Orijinal HD"
            }

            MediaPreview(
                url = originalUrl,
                title = caption ?: if (username.isNotBlank()) "Instagram · @$username" else "Instagram Video ($shortcode)",
                uploader = if (username.isNotBlank()) "@$username" else "Instagram",
                durationSeconds = duration,
                thumbnailUrl = thumbUrl,
                platform = PlatformType.INSTAGRAM,
                videoOptions = listOf(
                    FormatOption(
                        id = "ig_gql_hd",
                        isAudio = false,
                        title = resLabel,
                        subtitle = "MP4 · Doğrudan",
                        videoFormat = VideoFormat.MP4,
                        directMediaUrl = videoUrl
                    )
                ),
                audioOptions = defaultAudioOptions(directMediaUrl = videoUrl)
            )
        } catch (_: Exception) {
            null
        } finally {
            initConn?.disconnect()
            postConn?.disconnect()
        }
    }

    /**
     * X (Twitter) ultra-hizli onizleme:
     * api.vxtwitter.com (~120-300ms) + api.fxtwitter.com (onbellekte ~67ms, coklu kalite)
     * paralel yarisir; hangisi once gecerli video donerse aninda onu dondurur!
     */
    private fun fetchXFallback(
        originalUrl: String,
        preferredVideoFormat: VideoFormat
    ): MediaPreview? {
        val statusId = xStatusRegex.find(originalUrl)?.groupValues?.getOrNull(1) ?: return null
        val completion = ExecutorCompletionService<MediaPreview?>(ioExecutor)
        val f1 = completion.submit { fetchXViaVxTwitter(originalUrl, statusId) }
        val f2 = completion.submit { fetchXViaFxTwitter(originalUrl, statusId) }
        return try {
            val first = completion.take().get()
            if (first != null) {
                first
            } else {
                completion.take().get()
            }
        } catch (_: Exception) {
            try { f1.get(3, TimeUnit.SECONDS) } catch (_: Exception) { null }
                ?: try { f2.get(3, TimeUnit.SECONDS) } catch (_: Exception) { null }
        }
    }

    private fun fetchXViaFxTwitter(originalUrl: String, statusId: String): MediaPreview? {
        val fxJson = httpGetText("https://api.fxtwitter.com/status/$statusId", appUserAgent) ?: return null
        return try {
            val tweet = JSONObject(fxJson).optJSONObject("tweet")
            val videos = tweet?.optJSONObject("media")?.optJSONArray("videos")
            val firstVid = if (videos != null && videos.length() > 0) videos.optJSONObject(0) else null
            if (tweet == null || firstVid == null) return null

            val author = tweet.optJSONObject("author")?.optString("screen_name")
                ?.takeIf { it.isNotBlank() }?.let { "@$it" }
                ?: tweet.optJSONObject("author")?.optString("name").orEmpty()
            val text = tweet.optString("text").trim().replace(Regex("\\s+"), " ").take(90)
            val title = text.ifBlank { "X Video ($statusId)" }
            val thumbUrl = firstVid.optString("thumbnail_url").takeIf { it.isNotBlank() }
            val durationSec = firstVid.optDouble("duration", 0.0).toLong()

            val formats = firstVid.optJSONArray("formats")
            val mp4Variants = mutableListOf<Pair<Int, String>>()
            if (formats != null) {
                for (i in 0 until formats.length()) {
                    val f = formats.optJSONObject(i) ?: continue
                    val container = f.optString("container", "")
                    val u = f.optString("url", "")
                    if (container.equals("mp4", ignoreCase = true) && u.startsWith("http", ignoreCase = true)) {
                        mp4Variants += (f.optInt("bitrate", 0) to u)
                    }
                }
            }

            val sorted = mp4Variants.sortedByDescending { it.first }.distinctBy { it.second }
            val videoOptions = if (sorted.isNotEmpty()) {
                val labels = listOf("En Yüksek (HD)", "Yüksek", "Orta", "Düşük")
                sorted.take(4).mapIndexed { idx, (bitrate, vUrl) ->
                    val estBytes = if (bitrate > 0 && durationSec > 0L) (bitrate.toLong() * durationSec) / 8L else 0L
                    val kbps = if (bitrate > 0) " · ${bitrate / 1000} kbps" else ""
                    FormatOption(
                        id = "x_mp4_$idx",
                        isAudio = false,
                        title = labels.getOrElse(idx) { "MP4 #${idx + 1}" },
                        subtitle = "MP4$kbps",
                        videoFormat = VideoFormat.MP4,
                        estimatedSizeBytes = estBytes,
                        directMediaUrl = vUrl,
                        directUserAgent = appUserAgent
                    )
                }
            } else {
                val fallbackUrl = firstVid.optString("url").takeIf { it.startsWith("http", ignoreCase = true) }
                if (fallbackUrl != null) {
                    listOf(
                        FormatOption("x_mp4_0", false, "Orijinal HD", "MP4 · Doğrudan", videoFormat = VideoFormat.MP4, directMediaUrl = fallbackUrl, directUserAgent = appUserAgent)
                    )
                } else emptyList()
            }

            if (videoOptions.isEmpty()) return null
            prewarmCdnUrlAsync(videoOptions.first().directMediaUrl, appUserAgent, cacheLength = true)
            MediaPreview(
                url = originalUrl,
                title = title,
                uploader = author,
                durationSeconds = durationSec,
                thumbnailUrl = thumbUrl,
                platform = PlatformType.X,
                videoOptions = videoOptions,
                audioOptions = defaultAudioOptions(directMediaUrl = videoOptions.first().directMediaUrl, directUserAgent = appUserAgent)
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchXViaVxTwitter(originalUrl: String, statusId: String): MediaPreview? {
        val jsonStr = httpGetText("https://api.vxtwitter.com/Twitter/status/$statusId", appUserAgent) ?: return null
        return try {
            val root = JSONObject(jsonStr)
            val mediaArr = root.optJSONArray("media_extended") ?: return null
            var bestVideoUrl: String? = null
            var thumbUrl: String? = null
            var durationSec = 0L
            var res = 0

            for (i in 0 until mediaArr.length()) {
                val m = mediaArr.optJSONObject(i) ?: continue
                val type = m.optString("type", "")
                if (type == "video" || type == "gif") {
                    bestVideoUrl = m.optString("url").takeIf { it.startsWith("http", ignoreCase = true) }
                    thumbUrl = m.optString("thumbnail_url").takeIf { it.isNotBlank() }
                    val durMs = m.optLong("duration_millis", 0L)
                    if (durMs > 0L) durationSec = durMs / 1000L
                    val sz = m.optJSONObject("size")
                    if (sz != null) {
                        res = parseTrueResolution("", sz.optInt("width", 0), sz.optInt("height", 0))
                    }
                    if (bestVideoUrl != null) break
                }
            }
            if (bestVideoUrl == null) return null

            val author = root.optString("user_screen_name").takeIf { it.isNotBlank() }?.let { "@$it" }
                ?: root.optString("user_name").orEmpty()
            val text = root.optString("text").trim().replace(Regex("\\s+"), " ").take(90)
            val title = text.ifBlank { "X Video ($statusId)" }
            val qTitle = when {
                res >= 1080 -> "En Yüksek (HD · ${res}p)"
                res >= 720 -> "HD (${res}p)"
                else -> "Orijinal HD"
            }

            prewarmCdnUrlAsync(bestVideoUrl, appUserAgent, cacheLength = true)
            MediaPreview(
                url = originalUrl,
                title = title,
                uploader = author,
                durationSeconds = durationSec,
                thumbnailUrl = thumbUrl,
                platform = PlatformType.X,
                videoOptions = listOf(
                    FormatOption(
                        id = "x_direct_hd",
                        isAudio = false,
                        title = qTitle,
                        subtitle = "MP4 · Doğrudan",
                        videoHeight = res.takeIf { it >= 144 },
                        videoFormat = VideoFormat.MP4,
                        directMediaUrl = bestVideoUrl,
                        directUserAgent = appUserAgent
                    )
                ),
                audioOptions = defaultAudioOptions(directMediaUrl = bestVideoUrl, directUserAgent = appUserAgent)
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun httpGetText(urlStr: String, userAgent: String = mobileUserAgent): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 8_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept", "text/html,application/json,*/*")
                setRequestProperty("Accept-Encoding", "gzip")
                setRequestProperty("Accept-Language", "tr-TR,tr;q=0.9,en-US;q=0.8")
            }
            if (conn.responseCode in 200..299) {
                val stream = if (conn.contentEncoding.equals("gzip", ignoreCase = true)) {
                    GZIPInputStream(conn.inputStream)
                } else {
                    conn.inputStream
                }
                stream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun extractJsonStringField(html: String, field: String): String? {
        val pattern = Regex("""\\?"$field\\?"\s*:\s*\\?"([^"\\]+(?:\\.[^"\\]+)*)\\?"""")
        val raw = pattern.find(html)?.groupValues?.getOrNull(1) ?: return null
        return unescapeWebUrl(raw).takeIf { it.startsWith("http", ignoreCase = true) || field == "username" }
    }

    private fun unescapeWebUrl(raw: String): String {
        return raw
            .replace("\\u0026", "&")
            .replace("\\/", "/")
            .replace("&amp;", "&")
            .replace("\\\"", "\"")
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
                val width = f.optInt("width", 0)
                val height = f.optInt("height", 0)
                val size = f.optLong("filesize", 0L).takeIf { it > 0L }
                    ?: f.optLong("filesize_approx", 0L)

                if (vcodec != "none" && height >= 144) {
                    val bucket = parseTrueResolution(f.optString("format_note", ""), width, height)
                    if (bucket >= 144) {
                        val prev = bestHeightSize[bucket] ?: 0L
                        if (size > prev || bucket !in bestHeightSize) bestHeightSize[bucket] = size
                    }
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

        val audioOptions = defaultAudioOptions(bestAudioSize = bestAudioSize)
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

    fun defaultAudioOptions(
        bestAudioSize: Long = 0L,
        directMediaUrl: String? = null,
        directAudioUrl: String? = null,
        directAudioLength: Long = 0L,
        directUserAgent: String? = null,
        directAudioContainer: String? = null
    ): List<FormatOption> {
        return listOf(
            FormatOption("a_mp3", true, "MP3", "En iyi ses kalitesi", audioFormat = AudioFormat.MP3, estimatedSizeBytes = bestAudioSize, directMediaUrl = directMediaUrl, directAudioUrl = directAudioUrl, directAudioLength = directAudioLength, directUserAgent = directUserAgent, directAudioContainer = directAudioContainer),
            FormatOption("a_m4a", true, "M4A", "AAC yüksek uyumluluk", audioFormat = AudioFormat.M4A, estimatedSizeBytes = bestAudioSize, directMediaUrl = directMediaUrl, directAudioUrl = directAudioUrl, directAudioLength = directAudioLength, directUserAgent = directUserAgent, directAudioContainer = directAudioContainer),
            FormatOption("a_opus", true, "OPUS", "Küçük boyut, net ses", audioFormat = AudioFormat.OPUS, estimatedSizeBytes = bestAudioSize, directMediaUrl = directMediaUrl, directAudioUrl = directAudioUrl, directAudioLength = directAudioLength, directUserAgent = directUserAgent, directAudioContainer = directAudioContainer),
            FormatOption("a_flac", true, "FLAC", "Kayıpsız ses", audioFormat = AudioFormat.FLAC, estimatedSizeBytes = 0L, directMediaUrl = directMediaUrl, directAudioUrl = directAudioUrl, directAudioLength = directAudioLength, directUserAgent = directUserAgent, directAudioContainer = directAudioContainer)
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
            val q = if (effectiveHeight != null) "${effectiveHeight}p" else "Orijinal"
            "${effectiveVideoFormat.label} · $q"
        }
        val subFolder = if (settings.organizeByPlatform) {
            "MedyaIndirici/${platform.folderName}"
        } else {
            "MedyaIndirici"
        }

        try {
            cancelledProcesses.remove(processId)
            val directUrl = selectedOption?.directMediaUrl

            // 1. Instagram -> mevcut calisan yoluna DOKUNMA!
            if (platform == PlatformType.INSTAGRAM) {
                if (!directUrl.isNullOrBlank() && effectiveMode == DownloadMode.VIDEO) {
                    val safeTitle = sanitizeFileName(knownTitle?.ifBlank { null } ?: "Instagram_medya")
                    val outFile = File(workDir, "$safeTitle.mp4")
                    downloadDirectHttp(directUrl, outFile, onProgress)
                    return finalizeProducedFiles(
                        files = listOf(outFile),
                        originalUrl = url,
                        platform = platform,
                        effectiveMode = effectiveMode,
                        formatLabel = formatLabel,
                        subFolder = subFolder,
                        knownTitle = knownTitle,
                        onProgress = onProgress
                    )
                }
            }

            // 2. YouTube TURBO DOGRUDAN MOTOR (yt-dlp/Python acmadan paralel Range + ~20ms Android MediaMuxer!)
            val canUseYtTurbo = platform == PlatformType.YOUTUBE &&
                !settings.downloadPlaylist &&
                settings.subtitleOption.code == null &&
                settings.cookiesFileName.isNullOrBlank()

            if (canUseYtTurbo) {
                var ytOpt = selectedOption
                var ytTitle = knownTitle
                if (ytOpt == null || (ytOpt.directMediaUrl.isNullOrBlank() && ytOpt.directAudioUrl.isNullOrBlank())) {
                    val quickPreview = fetchYouTubeFast(url, effectiveVideoFormat)
                    if (quickPreview != null) {
                        if (ytTitle.isNullOrBlank()) ytTitle = quickPreview.title
                        ytOpt = pickBestMatchingOption(quickPreview, effectiveMode == DownloadMode.AUDIO, effectiveHeight, effectiveAudioFormat)
                    }
                }
                if (ytOpt != null && (!ytOpt.directMediaUrl.isNullOrBlank() || !ytOpt.directAudioUrl.isNullOrBlank())) {
                    try {
                        val turboFile = downloadYouTubeTurbo(
                            opt = ytOpt,
                            workDir = workDir,
                            knownTitle = ytTitle,
                            effectiveMode = effectiveMode,
                            effectiveVideoFormat = effectiveVideoFormat,
                            effectiveAudioFormat = effectiveAudioFormat,
                            processId = processId,
                            onProgress = onProgress
                        )
                        if (turboFile != null && turboFile.exists() && turboFile.length() > 0L) {
                            return finalizeProducedFiles(
                                files = listOf(turboFile),
                                originalUrl = url,
                                platform = platform,
                                effectiveMode = effectiveMode,
                                formatLabel = formatLabel,
                                subFolder = subFolder,
                                knownTitle = ytTitle,
                                onProgress = onProgress
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: InterruptedException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("MedyaEngine", "YouTube Turbo yedek moda gecti: ${e.message}")
                        workDir.listFiles()?.forEach { it.deleteRecursively() }
                    }
                }
            }

            // 3. X ve TikTok TURBO PARALEL HTTP MOTORU (8-12 paralel baglanti, yt-dlp acmadan!)
            val isDirectMp3Audio = !directUrl.isNullOrBlank() && effectiveMode == DownloadMode.AUDIO &&
                selectedOption.id == "tt_mp3"
            if (platform != PlatformType.INSTAGRAM && !directUrl.isNullOrBlank() && (effectiveMode == DownloadMode.VIDEO || isDirectMp3Audio)) {
                val safeTitle = sanitizeFileName(knownTitle?.ifBlank { null } ?: "${platform.folderName}_medya")
                val fileExt = if (isDirectMp3Audio) "mp3" else "mp4"
                val outFile = File(workDir, "$safeTitle.$fileExt")
                val ua = selectedOption?.directUserAgent ?: mobileUserAgent
                val knownLen = selectedOption?.directVideoLength ?: 0L
                downloadTurboHttp(directUrl, outFile, ua, knownLen, false, processId, onProgress)
                return finalizeProducedFiles(
                    files = listOf(outFile),
                    originalUrl = url,
                    platform = platform,
                    effectiveMode = effectiveMode,
                    formatLabel = formatLabel,
                    subFolder = subFolder,
                    knownTitle = knownTitle,
                    onProgress = onProgress
                )
            }

            // 4. yt-dlp ile indir (yedek veya ses donusturme)
            val targetUrl = if (!directUrl.isNullOrBlank()) directUrl else url
            val firstError = executeYtDlpDownload(
                targetUrl = targetUrl,
                workDir = workDir,
                platform = platform,
                settings = settings,
                effectiveMode = effectiveMode,
                effectiveVideoFormat = effectiveVideoFormat,
                effectiveAudioFormat = effectiveAudioFormat,
                effectiveHeight = effectiveHeight,
                processId = processId,
                useAltYoutubeClient = false,
                onProgress = onProgress
            )

            if (firstError != null) {
                workDir.listFiles()?.forEach { it.deleteRecursively() }

                // YouTube icin alternatif client ile cerezsiz otomatik tekrar dene
                var resolved = false
                if (platform == PlatformType.YOUTUBE) {
                    onProgress(DownloadProgress(0f, "", "", "Alternatif bağlantı deneniyor..."))
                    val retryErr = executeYtDlpDownload(
                        targetUrl = targetUrl,
                        workDir = workDir,
                        platform = platform,
                        settings = settings,
                        effectiveMode = effectiveMode,
                        effectiveVideoFormat = effectiveVideoFormat,
                        effectiveAudioFormat = effectiveAudioFormat,
                        effectiveHeight = effectiveHeight,
                        processId = processId,
                        useAltYoutubeClient = true,
                        onProgress = onProgress
                    )
                    resolved = (retryErr == null)

                    // Hala basarisizsa yt-dlp motorunu guncelleyip son kez dene
                    if (!resolved) {
                        onProgress(DownloadProgress(0f, "", "", "Motor güncelleniyor..."))
                        try {
                            val upd = YoutubeDL.getInstance().updateYoutubeDL(context, UpdateChannel.STABLE)
                            Log.i("MedyaEngine", "YouTube self-heal guncelleme: $upd")
                        } catch (e: Exception) {
                            Log.w("MedyaEngine", "Self-heal guncelleme hatasi: ${e.message}")
                        }
                        workDir.listFiles()?.forEach { it.deleteRecursively() }
                        val finalErr = executeYtDlpDownload(
                            targetUrl = targetUrl,
                            workDir = workDir,
                            platform = platform,
                            settings = settings,
                            effectiveMode = effectiveMode,
                            effectiveVideoFormat = effectiveVideoFormat,
                            effectiveAudioFormat = effectiveAudioFormat,
                            effectiveHeight = effectiveHeight,
                            processId = processId,
                            useAltYoutubeClient = false,
                            onProgress = onProgress
                        )
                        resolved = (finalErr == null)
                    }
                }

                // Instagram veya X icin cerezsiz dogrudan fallback
                if (!resolved && (platform == PlatformType.INSTAGRAM || platform == PlatformType.X)) {
                    onProgress(DownloadProgress(0f, "", "", "Doğrudan kaynak aranıyor..."))
                    val fallbackPreview = when (platform) {
                        PlatformType.INSTAGRAM -> fetchInstagramEmbedFallback(url, effectiveVideoFormat)
                        PlatformType.X -> fetchXFallback(url, effectiveVideoFormat)
                        else -> null
                    }
                    val fallbackUrl = fallbackPreview?.videoOptions?.firstOrNull()?.directMediaUrl
                    if (!fallbackUrl.isNullOrBlank()) {
                        if (effectiveMode == DownloadMode.VIDEO) {
                            val safeTitle = sanitizeFileName(knownTitle ?: fallbackPreview.title)
                            val outFile = File(workDir, "$safeTitle.mp4")
                            downloadDirectHttp(fallbackUrl, outFile, onProgress)
                            resolved = true
                        } else {
                            val audioErr = executeYtDlpDownload(
                                targetUrl = fallbackUrl,
                                workDir = workDir,
                                platform = platform,
                                settings = settings,
                                effectiveMode = DownloadMode.AUDIO,
                                effectiveVideoFormat = effectiveVideoFormat,
                                effectiveAudioFormat = effectiveAudioFormat,
                                effectiveHeight = null,
                                processId = processId,
                                useAltYoutubeClient = false,
                                onProgress = onProgress
                            )
                            resolved = (audioErr == null)
                        }
                    }
                }

                if (!resolved) {
                    throw RuntimeException(translateFriendlyError(firstError, platform))
                }
            }

            val producedFiles = workDir.walkTopDown()
                .filter { it.isFile && it.length() > 0L }
                .filter { it.extension.lowercase(Locale.ROOT) !in ignoredExtensions }
                .sortedByDescending { it.lastModified() }
                .toList()

            if (producedFiles.isEmpty()) {
                throw RuntimeException(buildFallbackFailureMessage(platform))
            }

            return finalizeProducedFiles(
                files = producedFiles,
                originalUrl = url,
                platform = platform,
                effectiveMode = effectiveMode,
                formatLabel = formatLabel,
                subFolder = subFolder,
                knownTitle = knownTitle,
                onProgress = onProgress
            )
        } catch (e: CanceledException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (_: InterruptedException) {
            throw CancellationException("İndirme iptal edildi.")
        } catch (e: Exception) {
            throw RuntimeException(translateFriendlyError(e.message, platform), e)
        } finally {
            workDir.deleteRecursively()
        }
    }

    private fun executeYtDlpDownload(
        targetUrl: String,
        workDir: File,
        platform: PlatformType,
        settings: AppSettings,
        effectiveMode: DownloadMode,
        effectiveVideoFormat: VideoFormat,
        effectiveAudioFormat: AudioFormat,
        effectiveHeight: Int?,
        processId: String,
        useAltYoutubeClient: Boolean,
        onProgress: (DownloadProgress) -> Unit
    ): String? {
        val request = YoutubeDLRequest(targetUrl).apply {
            addOption("--newline")
            addOption("--no-warnings")
            addOption("--no-mtime")
            addOption("--no-check-certificates")
            addOption("--restrict-filenames")
            addOption("--socket-timeout", "15")
            addOption("--retries", "8")
            addOption("--fragment-retries", "8")
            addOption("--concurrent-fragments", "8")
            addOption("--buffer-size", "64K")
            addOption("--http-chunk-size", "10M")
            addOption("-o", File(workDir, "%(title).120s [%(id)s].%(ext)s").absolutePath)

            if (settings.downloadPlaylist) {
                addOption("--yes-playlist")
            } else {
                addOption("--no-playlist")
            }

            if (platform == PlatformType.YOUTUBE && useAltYoutubeClient) {
                addOption("--extractor-args", "youtube:player_client=android_vr")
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
                // yt-dlp -S "res:H,ext:mp4:m4a" hem yatay hem dikey (Shorts/Reels) videolarda dogru cozunurlugu secer
                addOption("-f", "bv*+ba/b")
                val sortParts = mutableListOf<String>()
                if (effectiveHeight != null) {
                    sortParts += "res:$effectiveHeight"
                }
                if (ext == "mp4") {
                    sortParts += "ext:mp4:m4a"
                } else {
                    sortParts += "ext:$ext"
                }
                addOption("-S", sortParts.joinToString(","))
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
        var lastEmitMs = 0L
        var lastStatus = ""
        return try {
            val response = YoutubeDL.getInstance().execute(request, processId) { progress, etaInSeconds, line ->
                val cleanLine = line.trim()
                val safePercent = if (progress >= 0f) {
                    lastPercent = progress.coerceIn(0f, 100f)
                    lastPercent
                } else {
                    lastPercent
                }

                val status = when {
                    cleanLine.contains("[Merger]", ignoreCase = true) ||
                        cleanLine.contains("Merging formats", ignoreCase = true) -> "Birleştiriliyor..."
                    cleanLine.contains("[ExtractAudio]", ignoreCase = true) -> "Sese dönüştürülüyor..."
                    cleanLine.contains("[EmbedThumbnail]", ignoreCase = true) -> "Kapak ekleniyor..."
                    cleanLine.contains("[EmbedSubtitle]", ignoreCase = true) -> "Altyazı ekleniyor..."
                    cleanLine.contains("[download]", ignoreCase = true) && safePercent >= 99.5f -> "Tamamlanıyor..."
                    cleanLine.contains("[download]", ignoreCase = true) -> "İndiriliyor..."
                    else -> "Hazırlanıyor..."
                }

                val now = System.currentTimeMillis()
                if (now - lastEmitMs < 180L && status == lastStatus && safePercent < 99.5f) {
                    return@execute
                }
                lastEmitMs = now
                lastStatus = status

                val speed = speedRegex.find(cleanLine)?.groupValues?.getOrNull(1).orEmpty()
                val eta = when {
                    etaInSeconds > 0L -> UrlUtils.formatDuration(etaInSeconds)
                    else -> etaRegex.find(cleanLine)?.groupValues?.getOrNull(1).orEmpty()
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
            val hasFiles = workDir.walkTopDown()
                .any { it.isFile && it.length() > 0L && it.extension.lowercase(Locale.ROOT) !in ignoredExtensions }
            if (hasFiles) null else response.err.ifBlank { response.out }.ifBlank { "Dosya indirilemedi." }
        } catch (e: CanceledException) {
            throw e
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            Log.e("MedyaEngine", "yt-dlp hata (alt=$useAltYoutubeClient, url=$targetUrl): ${e.message}")
            e.message ?: "İndirme hatası."
        }
    }

    // ==================== TURBO PARALEL RANGE & YOUTUBE NATIVE MEDIAMUXER MOTORU ====================

    private data class ChunkRange(val start: Long, val end: Long)

    private class SharedProgressState(
        totalBytesInit: Long,
        val onProgress: (DownloadProgress) -> Unit
    ) {
        val downloadedBytes = AtomicLong(0L)
        val totalBytes = AtomicLong(totalBytesInit.coerceAtLeast(0L))
        val startMs = System.currentTimeMillis()
        val lastEmitMs = AtomicLong(0L)

        fun reportAdded(delta: Long) {
            val current = downloadedBytes.addAndGet(delta)
            val now = System.currentTimeMillis()
            val prev = lastEmitMs.get()
            if (now - prev < 110L) return
            if (!lastEmitMs.compareAndSet(prev, now)) return

            val elapsedSec = ((now - startMs) / 1000.0).coerceAtLeast(0.05)
            val bps = (current / elapsedSec).toLong()
            val total = totalBytes.get()
            val pct = if (total > 0L) ((current * 100f) / total).coerceIn(0f, 99f) else 0f
            val etaSec = if (total > 0L && bps > 0L && total > current) (total - current) / bps else 0L
            onProgress(
                DownloadProgress(
                    percent = pct,
                    speedText = "${UrlUtils.formatBytes(bps)}/s",
                    etaText = if (etaSec > 0L) UrlUtils.formatDuration(etaSec) else "",
                    statusLine = "İndiriliyor..."
                )
            )
        }
    }

    private fun pickBestMatchingOption(
        preview: MediaPreview,
        isAudio: Boolean,
        heightLimit: Int?,
        audioFormat: AudioFormat
    ): FormatOption? {
        if (isAudio) {
            return preview.audioOptions.firstOrNull { it.audioFormat == audioFormat }
                ?: preview.audioOptions.firstOrNull()
        }
        val videos = preview.videoOptions
        if (videos.isEmpty()) return null
        if (heightLimit != null) {
            videos.firstOrNull { it.videoHeight == heightLimit }?.let { return it }
            videos.firstOrNull { (it.videoHeight ?: Int.MAX_VALUE) <= heightLimit }?.let { return it }
        }
        return videos.first()
    }

    private fun downloadYouTubeTurbo(
        opt: FormatOption,
        workDir: File,
        knownTitle: String?,
        effectiveMode: DownloadMode,
        effectiveVideoFormat: VideoFormat,
        effectiveAudioFormat: AudioFormat,
        processId: String,
        onProgress: (DownloadProgress) -> Unit
    ): File? {
        val ua = opt.directUserAgent ?: ytIosUserAgent
        val safeTitle = sanitizeFileName(knownTitle?.ifBlank { null } ?: "YouTube_Video")

        // A) Sadece Ses: M4A dogrudan sifir donusturme (~0.3 sn!)
        if (effectiveMode == DownloadMode.AUDIO) {
            if (effectiveAudioFormat == AudioFormat.M4A &&
                opt.directAudioContainer.equals("m4a", ignoreCase = true) &&
                !opt.directAudioUrl.isNullOrBlank()
            ) {
                val outFile = File(workDir, "$safeTitle.m4a")
                downloadTurboHttp(opt.directAudioUrl, outFile, ua, opt.directAudioLength, true, processId, onProgress)
                return outFile
            }
            return null // MP3/OPUS/FLAC icin yt-dlp+ffmpeg kullan
        }

        // B) Video: MP4 formatinda native MediaMuxer ile ~20ms birlestirme!
        if (effectiveVideoFormat != VideoFormat.MP4) return null
        val vUrl = opt.directMediaUrl ?: return null

        // Tek parca progressive akis ise muxing'e bile gerek yok
        val aUrl = opt.directAudioUrl
        if (aUrl.isNullOrBlank()) {
            val outFile = File(workDir, "$safeTitle.mp4")
            downloadTurboHttp(vUrl, outFile, ua, opt.directVideoLength, true, processId, onProgress)
            return outFile
        }

        // MediaMuxer MP4 icin H.264/HEVC MP4 + AAC M4A destekler
        if (!opt.directVideoContainer.equals("mp4", ignoreCase = true) ||
            !opt.directAudioContainer.equals("m4a", ignoreCase = true)
        ) {
            return null
        }

        val vFile = File(workDir, "yt_v.mp4")
        val aFile = File(workDir, "yt_a.m4a")
        val outFile = File(workDir, "$safeTitle.mp4")

        val shared = SharedProgressState(
            totalBytesInit = opt.directVideoLength.coerceAtLeast(0L) + opt.directAudioLength.coerceAtLeast(0L),
            onProgress = onProgress
        )

        val fVideo = ioExecutor.submit {
            downloadTurboHttpCore(vUrl, vFile, ua, opt.directVideoLength, true, processId, shared)
        }
        val fAudio = ioExecutor.submit {
            downloadTurboHttpCore(aUrl, aFile, ua, opt.directAudioLength, true, processId, shared)
        }

        try {
            fVideo.get()
            fAudio.get()
        } catch (e: Exception) {
            fVideo.cancel(true)
            fAudio.cancel(true)
            if (isProcessCancelled(processId)) throw CancellationException("İndirme iptal edildi.")
            throw e
        }

        if (isProcessCancelled(processId)) throw CancellationException("İndirme iptal edildi.")
        onProgress(DownloadProgress(98f, "", "", "Birleştiriliyor..."))
        muxMp4WithMediaMuxer(vFile, aFile, outFile)
        vFile.delete()
        aFile.delete()
        return outFile
    }

    private fun muxMp4WithMediaMuxer(videoFile: File, audioFile: File, outputFile: File) {
        val vExtractor = MediaExtractor()
        val aExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            vExtractor.setDataSource(videoFile.absolutePath)
            aExtractor.setDataSource(audioFile.absolutePath)

            var vSrcTrack = -1
            for (i in 0 until vExtractor.trackCount) {
                val fmt = vExtractor.getTrackFormat(i)
                val mime = fmt.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) {
                    vSrcTrack = i
                    break
                }
            }
            var aSrcTrack = -1
            for (i in 0 until aExtractor.trackCount) {
                val fmt = aExtractor.getTrackFormat(i)
                val mime = fmt.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    aSrcTrack = i
                    break
                }
            }
            if (vSrcTrack < 0 || aSrcTrack < 0) {
                throw IOException("MediaMuxer track bulunamadı.")
            }

            vExtractor.selectTrack(vSrcTrack)
            aExtractor.selectTrack(aSrcTrack)

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val vDstTrack = muxer.addTrack(vExtractor.getTrackFormat(vSrcTrack))
            val aDstTrack = muxer.addTrack(aExtractor.getTrackFormat(aSrcTrack))
            muxer.start()

            val buffer = ByteBuffer.allocate(1024 * 1024)
            val info = MediaCodec.BufferInfo()

            fun copyTrack(extractor: MediaExtractor, dstTrack: Int) {
                while (true) {
                    val sampleSize = extractor.readSampleData(buffer, 0)
                    if (sampleSize < 0) break
                    info.offset = 0
                    info.size = sampleSize
                    info.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                    info.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    }
                    muxer.writeSampleData(dstTrack, buffer, info)
                    extractor.advance()
                }
            }

            copyTrack(vExtractor, vDstTrack)
            copyTrack(aExtractor, aDstTrack)
            muxer.stop()
        } finally {
            try { vExtractor.release() } catch (_: Exception) {}
            try { aExtractor.release() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
        }
    }

    private fun parseContentRangeTotal(contentRange: String?): Long {
        if (contentRange.isNullOrBlank()) return 0L
        val slash = contentRange.lastIndexOf('/')
        if (slash < 0 || slash >= contentRange.length - 1) return 0L
        return contentRange.substring(slash + 1).trim().toLongOrNull() ?: 0L
    }

    private fun isProcessCancelled(processId: String): Boolean {
        return cancelledProcesses.contains(processId) || Thread.currentThread().isInterrupted
    }

    private fun downloadTurboHttp(
        mediaUrl: String,
        targetFile: File,
        userAgent: String,
        knownLength: Long,
        forceRange: Boolean,
        processId: String,
        onProgress: (DownloadProgress) -> Unit
    ) {
        val shared = SharedProgressState(knownLength, onProgress)
        downloadTurboHttpCore(mediaUrl, targetFile, userAgent, knownLength, forceRange, processId, shared)
    }

    private fun downloadTurboHttpCore(
        initialUrl: String,
        targetFile: File,
        userAgent: String,
        knownLength: Long,
        forceRange: Boolean,
        processId: String,
        progress: SharedProgressState
    ) {
        var url = initialUrl
        // Ayni URL icin arka planda calisan on-isitma varsa cift istek yerine onu bekle
        if (knownLength <= 0L && !knownContentLengths.containsKey(url)) {
            val pending = prewarmTasks[url]
            if (pending != null && !pending.isDone) {
                try { pending.get(3_500, TimeUnit.MILLISECONDS) } catch (_: Exception) {}
            }
        }
        resolvedRedirectUrls[url]?.let { url = it }

        var totalLen = knownLength
        var supportsRange = totalLen > 0L

        if (totalLen <= 0L) {
            val cached = knownContentLengths[url] ?: 0L
            if (cached > 0L) {
                totalLen = cached
                supportsRange = true
            }
        }

        // Boyut bilinmiyorsa 1-byte Range=0-0 probu ile ogren (+ 302 yonlendirme yakala)
        if (totalLen <= 0L) {
            val origUrl = url
            var probeConn: HttpURLConnection? = null
            try {
                probeConn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", userAgent)
                    setRequestProperty("Range", "bytes=0-0")
                }
                val code = probeConn.responseCode
                val finalUrl = probeConn.url?.toString()
                if (!finalUrl.isNullOrBlank() && finalUrl != origUrl) {
                    url = finalUrl
                    resolvedRedirectUrls[origUrl] = url
                }
                if (code == 206) {
                    totalLen = parseContentRangeTotal(probeConn.getHeaderField("Content-Range"))
                    supportsRange = totalLen > 0L
                    if (supportsRange) {
                        knownContentLengths[origUrl] = totalLen
                        knownContentLengths[url] = totalLen
                    }
                } else {
                    totalLen = probeConn.contentLengthLong
                    supportsRange = false
                }
                try { probeConn.inputStream.use { it.read(ByteArray(16)) } } catch (_: Exception) {}
            } finally {
                probeConn?.disconnect()
            }
            if (totalLen > 0L && progress.totalBytes.get() == 0L) {
                progress.totalBytes.set(totalLen)
            }
        }

        if (isProcessCancelled(processId)) throw CancellationException("İndirme iptal edildi.")

        if (!supportsRange || totalLen <= 0L) {
            downloadSingleStreamFast(url, targetFile, userAgent, processId, progress)
            return
        }

        val workers: Int
        val chunkSize: Long
        when {
            totalLen <= 256L * 1024L -> {
                workers = if (forceRange) 2 else 1
                chunkSize = (totalLen + workers - 1L) / workers
            }
            totalLen <= 1024L * 1024L -> {
                workers = 4
                chunkSize = maxOf(128L * 1024L, (totalLen + workers - 1L) / workers)
            }
            totalLen <= 5L * 1024L * 1024L -> {
                workers = 8
                chunkSize = maxOf(256L * 1024L, (totalLen + workers - 1L) / workers)
            }
            totalLen <= 20L * 1024L * 1024L -> {
                workers = 10
                chunkSize = maxOf(512L * 1024L, (totalLen + workers - 1L) / workers)
            }
            else -> {
                workers = 10
                chunkSize = 2L * 1024L * 1024L
            }
        }

        val queue = ConcurrentLinkedQueue<ChunkRange>()
        var offset = 0L
        while (offset < totalLen) {
            val end = minOf(totalLen - 1L, offset + chunkSize - 1L)
            queue.add(ChunkRange(offset, end))
            offset += chunkSize
        }

        RandomAccessFile(targetFile, "rw").use { it.setLength(totalLen) }

        val activeWorkers = minOf(workers, queue.size)
        val finalTargetUrl = url
        val futures = List(activeWorkers) {
            ioExecutor.submit {
                val buffer = ByteArray(128 * 1024)
                RandomAccessFile(targetFile, "rw").use { raf ->
                    while (true) {
                        if (isProcessCancelled(processId)) throw InterruptedException()
                        val chunk = queue.poll() ?: break
                        downloadChunkWithRetry(finalTargetUrl, userAgent, chunk.start, chunk.end, raf, buffer, processId, progress)
                    }
                }
            }
        }

        try {
            for (f in futures) f.get()
        } catch (e: Exception) {
            futures.forEach { it.cancel(true) }
            if (isProcessCancelled(processId)) throw CancellationException("İndirme iptal edildi.")
            throw e
        }

        if (targetFile.length() <= 0L) {
            throw RuntimeException("İndirilen dosya boş.")
        }
    }

    private fun downloadChunkWithRetry(
        url: String,
        userAgent: String,
        start: Long,
        end: Long,
        raf: RandomAccessFile,
        buffer: ByteArray,
        processId: String,
        progress: SharedProgressState
    ) {
        val expected = (end - start) + 1L
        var lastEx: Exception? = null
        for (attempt in 0 until 3) {
            if (isProcessCancelled(processId)) throw InterruptedException()
            var written = 0L
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 20_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", userAgent)
                    setRequestProperty("Range", "bytes=$start-$end")
                }
                val code = conn.responseCode
                if (code != 206 && start > 0L) {
                    throw IOException("Range reddedildi (HTTP $code)")
                }
                if (code !in 200..299) {
                    throw IOException("HTTP $code")
                }
                raf.seek(start)
                conn.inputStream.use { input ->
                    while (written < expected) {
                        if (isProcessCancelled(processId)) throw InterruptedException()
                        val read = input.read(buffer)
                        if (read == -1) break
                        val toWrite = minOf(read.toLong(), expected - written).toInt()
                        if (toWrite > 0) {
                            raf.write(buffer, 0, toWrite)
                            written += toWrite
                            progress.reportAdded(toWrite.toLong())
                        }
                    }
                }
                if (written >= expected) return
                lastEx = IOException("Eksik parça ($written/$expected)")
            } catch (e: InterruptedException) {
                throw e
            } catch (e: Exception) {
                if (isProcessCancelled(processId)) throw InterruptedException()
                if (written > 0L) progress.reportAdded(-written)
                lastEx = e
                Thread.sleep(120L * (attempt + 1))
            } finally {
                conn?.disconnect()
            }
        }
        throw lastEx ?: IOException("Parça indirilemedi.")
    }

    private fun downloadSingleStreamFast(
        url: String,
        targetFile: File,
        userAgent: String,
        processId: String,
        progress: SharedProgressState
    ) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", userAgent)
            }
            if (conn.responseCode !in 200..299) {
                throw RuntimeException("Medya sunucusu yanıt vermedi (HTTP ${conn.responseCode}).")
            }
            if (conn.contentLengthLong > 0L && progress.totalBytes.get() == 0L) {
                progress.totalBytes.set(conn.contentLengthLong)
            }
            conn.inputStream.use { input ->
                targetFile.outputStream().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        if (isProcessCancelled(processId)) throw InterruptedException()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        progress.reportAdded(read.toLong())
                    }
                }
            }
        } finally {
            conn?.disconnect()
        }
    }

    private fun downloadDirectHttp(
        mediaUrl: String,
        targetFile: File,
        onProgress: (DownloadProgress) -> Unit
    ) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(mediaUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", mobileUserAgent)
            }
            if (conn.responseCode !in 200..299) {
                throw RuntimeException("Medya sunucusu yanıt vermedi (HTTP ${conn.responseCode}).")
            }
            val totalBytes = conn.contentLengthLong
            var downloaded = 0L
            val startMs = System.currentTimeMillis()
            var lastEmitMs = 0L

            conn.inputStream.use { input ->
                targetFile.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (Thread.currentThread().isInterrupted) {
                            throw InterruptedException()
                        }
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read

                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= 220L) {
                            lastEmitMs = now
                            val elapsedSec = ((now - startMs) / 1000.0).coerceAtLeast(0.1)
                            val bps = (downloaded / elapsedSec).toLong()
                            val pct = if (totalBytes > 0L) ((downloaded * 100f) / totalBytes).coerceIn(0f, 100f) else 0f
                            val etaSec = if (totalBytes > 0L && bps > 0L) (totalBytes - downloaded) / bps else 0L
                            onProgress(
                                DownloadProgress(
                                    percent = pct,
                                    speedText = "${UrlUtils.formatBytes(bps)}/s",
                                    etaText = if (etaSec > 0L) UrlUtils.formatDuration(etaSec) else "",
                                    statusLine = "İndiriliyor..."
                                )
                            )
                        }
                    }
                }
            }
            if (targetFile.length() <= 0L) {
                throw RuntimeException("İndirilen dosya boş.")
            }
        } finally {
            conn?.disconnect()
        }
    }

    private fun finalizeProducedFiles(
        files: List<File>,
        originalUrl: String,
        platform: PlatformType,
        effectiveMode: DownloadMode,
        formatLabel: String,
        subFolder: String,
        knownTitle: String?,
        onProgress: (DownloadProgress) -> Unit
    ): DownloadResult {
        onProgress(DownloadProgress(100f, "", "", "Kaydediliyor..."))
        val historyItems = mutableListOf<HistoryItem>()
        for (file in files) {
            val mimeType = guessMimeType(file.name, effectiveMode)
            val savedUri = publishToDownloads(file, subFolder, mimeType)
            val itemTitle = if (files.size == 1 && !knownTitle.isNullOrBlank()) {
                knownTitle
            } else {
                file.nameWithoutExtension
            }
            historyItems += HistoryItem(
                title = itemTitle,
                url = originalUrl,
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
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw.replace(Regex("""[\\/:*?"<>|\r\n]+"""), "_").trim().take(90)
        return cleaned.ifBlank { "medya_${System.currentTimeMillis()}" }
    }

    fun cancel(processId: String) {
        cancelledProcesses.add(processId)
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

    private fun buildFallbackFailureMessage(platform: PlatformType): String {
        return when (platform) {
            PlatformType.INSTAGRAM -> "Bu Instagram içeriği gizli hesapta veya erişime kapalı olabilir."
            PlatformType.X -> "Bu X gönderisi korumalı veya video içermiyor olabilir."
            PlatformType.YOUTUBE -> "Video alınamadı. Ayarlar'dan yt-dlp Güncelle yapıp tekrar dene."
            else -> "İçerik indirilemedi. Bağlantıyı kontrol edip tekrar dene."
        }
    }

    private fun translateFriendlyError(rawMessage: String?, platform: PlatformType): String {
        val raw = rawMessage.orEmpty().trim()
        val lower = raw.lowercase(Locale.ROOT)

        return when {
            lower.contains("private") || lower.contains("protected") ->
                "Bu içerik gizli hesapta veya korumalı olduğu için indirilemiyor."

            lower.contains("login") || lower.contains("cookies") ||
                lower.contains("empty media response") || lower.contains("not granting access") ||
                lower.contains("rate-limit reached") || lower.contains("sign in to confirm") ->
                buildFallbackFailureMessage(platform)

            lower.contains("video unavailable") || lower.contains("not found") ||
                lower.contains("404") || lower.contains("has been removed") ->
                "İçerik bulunamadı, silinmiş veya artık erişilebilir değil."

            lower.contains("age-restricted") || lower.contains("age restricted") ->
                "Bu içerik yaş kısıtlamalı olduğu için doğrudan indirilemiyor."

            lower.contains("geo") || lower.contains("not available in your country") ->
                "Bu içerik bulunduğun bölgede kullanılamıyor."

            lower.contains("drm") ->
                "Bu içerik DRM korumalı olduğu için indirilemez."

            lower.contains("unsupported url") ->
                "Bu bağlantı desteklenmiyor. Geçerli bir video bağlantısı gir."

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
                "İndirme hatası: ${firstLine.take(160)}"
            }

            else -> buildFallbackFailureMessage(platform)
        }
    }
}
