package com.selimmert.medyaindirici.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.selimmert.medyaindirici.R
import com.selimmert.medyaindirici.data.ActiveDownloadTask
import com.selimmert.medyaindirici.data.AudioFormat
import com.selimmert.medyaindirici.data.DownloadMode
import com.selimmert.medyaindirici.data.EngineState
import com.selimmert.medyaindirici.data.FormatOption
import com.selimmert.medyaindirici.data.HistoryItem
import com.selimmert.medyaindirici.data.MediaPreview
import com.selimmert.medyaindirici.data.PlatformType
import com.selimmert.medyaindirici.data.SubtitleOption
import com.selimmert.medyaindirici.data.UrlUtils
import com.selimmert.medyaindirici.data.VideoFormat
import com.selimmert.medyaindirici.data.VideoQuality
import com.selimmert.medyaindirici.ui.theme.MedyaColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val AccentGradient = Brush.linearGradient(
    colors = listOf(MedyaColors.Violet, MedyaColors.Pink)
)

private fun platformLogoRes(platform: PlatformType): Int {
    return when (platform) {
        PlatformType.YOUTUBE -> R.drawable.ic_logo_youtube
        PlatformType.INSTAGRAM -> R.drawable.ic_logo_instagram
        PlatformType.X -> R.drawable.ic_logo_x
        PlatformType.TIKTOK -> R.drawable.ic_logo_tiktok
        PlatformType.OTHER -> R.drawable.ic_logo_web
    }
}

@Composable
fun MainScreen(
    state: MainUiState,
    onTabSelect: (Int) -> Unit,
    onUrlChange: (String, Boolean) -> Unit,
    onShowOptionsClick: () -> Unit,
    onDownloadOption: (FormatOption) -> Unit,
    onCancelDownload: (String) -> Unit,
    onModeChange: (DownloadMode) -> Unit,
    onVideoQualityChange: (VideoQuality) -> Unit,
    onVideoFormatChange: (VideoFormat) -> Unit,
    onAudioFormatChange: (AudioFormat) -> Unit,
    onOrganizeChange: (Boolean) -> Unit,
    onPlaylistChange: (Boolean) -> Unit,
    onSubtitleChange: (SubtitleOption) -> Unit,
    onEmbedThumbChange: (Boolean) -> Unit,
    onPickCookies: () -> Unit,
    onClearCookies: () -> Unit,
    onUpdateYtDlp: () -> Unit,
    onRetryEngine: () -> Unit,
    onDismissBanner: () -> Unit,
    onShowBanner: (String, BannerType) -> Unit,
    onHistoryOpen: (HistoryItem) -> Unit,
    onHistoryShare: (HistoryItem) -> Unit,
    onHistoryRetry: (HistoryItem) -> Unit,
    onHistoryRemove: (String) -> Unit,
    onHistoryClear: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MedyaColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        CompactHeaderBar(
            selectedTab = state.selectedTab,
            engineState = state.engineState,
            onTabSelect = onTabSelect,
            onRetryEngine = onRetryEngine
        )

        AnimatedVisibility(visible = state.banner != null) {
            state.banner?.let { banner ->
                BannerCard(
                    banner = banner,
                    onDismiss = onDismissBanner,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                )
            }
        }

        if (state.selectedTab == 0) {
            DownloadTab(
                state = state,
                onUrlChange = onUrlChange,
                onShowOptionsClick = onShowOptionsClick,
                onDownloadOption = onDownloadOption,
                onCancelDownload = onCancelDownload,
                onShowBanner = onShowBanner,
                onHistoryOpen = onHistoryOpen,
                onHistoryShare = onHistoryShare,
                onHistoryRetry = onHistoryRetry,
                onHistoryRemove = onHistoryRemove,
                onHistoryClear = onHistoryClear
            )
        } else {
            SettingsTab(
                state = state,
                onModeChange = onModeChange,
                onVideoQualityChange = onVideoQualityChange,
                onVideoFormatChange = onVideoFormatChange,
                onAudioFormatChange = onAudioFormatChange,
                onOrganizeChange = onOrganizeChange,
                onPlaylistChange = onPlaylistChange,
                onSubtitleChange = onSubtitleChange,
                onEmbedThumbChange = onEmbedThumbChange,
                onPickCookies = onPickCookies,
                onClearCookies = onClearCookies,
                onUpdateYtDlp = onUpdateYtDlp
            )
        }
    }
}

@Composable
private fun CompactHeaderBar(
    selectedTab: Int,
    engineState: EngineState,
    onTabSelect: (Int) -> Unit,
    onRetryEngine: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(AccentGradient),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Medya İndirici",
                    color = MedyaColors.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            EngineBadge(engineState = engineState, onRetry = onRetryEngine)
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(MedyaColors.Surface)
                .border(1.dp, MedyaColors.Border, RoundedCornerShape(10.dp))
                .padding(3.dp)
        ) {
            SegmentedTabButton(
                label = "İndir",
                icon = Icons.Rounded.Download,
                selected = selectedTab == 0,
                onClick = { onTabSelect(0) },
                modifier = Modifier.weight(1f)
            )
            SegmentedTabButton(
                label = "Ayarlar",
                icon = Icons.Rounded.Settings,
                selected = selectedTab == 1,
                onClick = { onTabSelect(1) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun EngineBadge(engineState: EngineState, onRetry: () -> Unit) {
    val (dotColor, text) = when (engineState) {
        EngineState.Initializing -> MedyaColors.Warning to "Hazırlanıyor"
        is EngineState.Ready -> MedyaColors.Success to "Hazır"
        is EngineState.Error -> MedyaColors.Danger to "Tekrar Dene"
    }

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MedyaColors.Card)
            .border(1.dp, MedyaColors.Border, RoundedCornerShape(16.dp))
            .clickable(enabled = engineState is EngineState.Error, onClick = onRetry)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (engineState is EngineState.Initializing) {
            CircularProgressIndicator(
                modifier = Modifier.size(9.dp),
                strokeWidth = 1.5.dp,
                color = dotColor
            )
        } else {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
        }
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = text,
            color = MedyaColors.TextSecondary,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun SegmentedTabButton(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bgModifier = if (selected) {
        Modifier.background(AccentGradient)
    } else {
        Modifier.background(Color.Transparent)
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .then(bgModifier)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) Color.White else MedyaColors.TextSecondary,
            modifier = Modifier.size(15.dp)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            color = if (selected) Color.White else MedyaColors.TextSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun BannerCard(
    banner: StatusBanner,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (accent, icon) = when (banner.type) {
        BannerType.SUCCESS -> MedyaColors.Success to Icons.Rounded.CheckCircle
        BannerType.ERROR -> MedyaColors.Danger to Icons.Rounded.ErrorOutline
        BannerType.INFO -> MedyaColors.VioletLight to Icons.Rounded.Info
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(accent.copy(alpha = 0.14f))
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
            .padding(start = 10.dp, top = 7.dp, bottom = 7.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(7.dp))
        Text(
            text = banner.message,
            color = MedyaColors.TextPrimary,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onDismiss, modifier = Modifier.size(26.dp)) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Kapat",
                tint = MedyaColors.TextSecondary,
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

@Composable
private fun DownloadTab(
    state: MainUiState,
    onUrlChange: (String, Boolean) -> Unit,
    onShowOptionsClick: () -> Unit,
    onDownloadOption: (FormatOption) -> Unit,
    onCancelDownload: (String) -> Unit,
    onShowBanner: (String, BannerType) -> Unit,
    onHistoryOpen: (HistoryItem) -> Unit,
    onHistoryShare: (HistoryItem) -> Unit,
    onHistoryRetry: (HistoryItem) -> Unit,
    onHistoryRemove: (String) -> Unit,
    onHistoryClear: () -> Unit
) {
    val context = LocalContext.current

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. Platform logolari
        item {
            PlatformLogoRow(detected = state.detectedPlatform)
        }

        // 2. Link girisi + Yapistir (Bilgi Al butonu kaldirildi - otomatik gelir)
        item {
            SectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = state.urlInput,
                        onValueChange = { onUrlChange(it, false) },
                        placeholder = {
                            Text(
                                text = "Video bağlantısını yapıştır...",
                                color = MedyaColors.TextMuted,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        singleLine = true,
                        trailingIcon = {
                            if (state.urlInput.isNotEmpty()) {
                                IconButton(onClick = { onUrlChange("", false) }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Temizle",
                                        tint = MedyaColors.TextSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MedyaColors.Violet,
                            unfocusedBorderColor = MedyaColors.Border,
                            focusedTextColor = MedyaColors.TextPrimary,
                            unfocusedTextColor = MedyaColors.TextPrimary,
                            cursorColor = MedyaColors.Pink,
                            focusedContainerColor = MedyaColors.Surface,
                            unfocusedContainerColor = MedyaColors.Surface
                        ),
                        shape = RoundedCornerShape(11.dp),
                        modifier = Modifier.weight(1f)
                    )

                    Surface(
                        color = MedyaColors.CardElevated,
                        shape = RoundedCornerShape(11.dp),
                        border = BorderStroke(1.dp, MedyaColors.Border),
                        modifier = Modifier
                            .height(54.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .clickable {
                                val clip = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                val text = clip?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                                if (text.isBlank()) {
                                    onShowBanner("Panoda metin bulunamadı.", BannerType.INFO)
                                } else {
                                    onUrlChange(UrlUtils.extractUrl(text), true)
                                }
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentPaste,
                                contentDescription = "Yapıştır",
                                tint = MedyaColors.VioletLight,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "Yapıştır",
                                color = MedyaColors.TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }

        // 3. Bilgi kutucugu (link yapistirilinca otomatik yuklenir ve gosterilir)
        if (state.isFetchingPreview || state.preview != null) {
            item {
                if (state.preview != null) {
                    PreviewCard(preview = state.preview, isRefreshing = state.isFetchingPreview)
                } else {
                    PreviewLoadingCard()
                }
            }
        }

        // 4. Indir butonu (HER ZAMAN acik — baska indirme surerken bile yeni link eklenebilir)
        item {
            val enabled = state.urlInput.isNotBlank() && state.engineState is EngineState.Ready
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (enabled) AccentGradient
                        else Brush.linearGradient(listOf(MedyaColors.CardElevated, MedyaColors.CardElevated))
                    )
                    .clickable(enabled = enabled, onClick = onShowOptionsClick),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = null,
                        tint = if (enabled) Color.White else MedyaColors.TextMuted,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "İndir",
                        color = if (enabled) Color.White else MedyaColors.TextMuted,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // 5. Indirme secenekleri listesi ("Indir"e basinca acilir: once Video, sonra Ses)
        if (state.showDownloadOptions) {
            item {
                DownloadOptionsCard(
                    videoOptions = state.videoOptions,
                    audioOptions = state.audioOptions,
                    isRefreshing = state.isFetchingPreview,
                    onOptionClick = onDownloadOption
                )
            }
        }

        // 6. Aktif Indirmeler (arka planda calisan / siradaki indirmeler)
        if (state.activeDownloads.isNotEmpty()) {
            item {
                Text(
                    text = "Aktif İndirmeler (${state.activeDownloads.size})",
                    color = MedyaColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            items(state.activeDownloads, key = { it.id }) { task ->
                ActiveDownloadRow(
                    task = task,
                    onCancel = { onCancelDownload(task.id) }
                )
            }
        }

        // 6. Gecmis Indirmeler
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Geçmiş İndirmeler (${state.history.size})",
                    color = MedyaColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (state.history.isNotEmpty()) {
                    TextButton(onClick = onHistoryClear) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            tint = MedyaColors.TextSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Temizle", color = MedyaColors.TextSecondary, fontSize = 12.sp)
                    }
                }
            }
        }

        if (state.history.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MedyaColors.Card)
                        .border(1.dp, MedyaColors.Border, RoundedCornerShape(12.dp))
                        .padding(vertical = 20.dp, horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Henüz indirme yok. İndirdiğin dosyalar burada listelenir.",
                        color = MedyaColors.TextMuted,
                        fontSize = 12.sp
                    )
                }
            }
        } else {
            items(state.history, key = { it.id }) { item ->
                HistoryRow(
                    item = item,
                    onOpen = { onHistoryOpen(item) },
                    onShare = { onHistoryShare(item) },
                    onRetry = { onHistoryRetry(item) },
                    onRemove = { onHistoryRemove(item.id) }
                )
            }
        }

        item { Spacer(modifier = Modifier.height(14.dp)) }
    }
}

@Composable
private fun PlatformLogoRow(detected: PlatformType?) {
    val corePlatforms = listOf(
        PlatformType.YOUTUBE,
        PlatformType.INSTAGRAM,
        PlatformType.X,
        PlatformType.TIKTOK
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        corePlatforms.forEach { platform ->
            val isActive = detected == platform
            val color = Color(platform.colorHex)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(if (isActive) color.copy(alpha = 0.18f) else MedyaColors.Card)
                    .border(
                        width = if (isActive) 1.5.dp else 1.dp,
                        color = if (isActive) color else MedyaColors.Border,
                        shape = RoundedCornerShape(11.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = platformLogoRes(platform)),
                    contentDescription = platform.displayName,
                    modifier = Modifier
                        .size(23.dp)
                        .alpha(if (detected == null || isActive) 1f else 0.45f)
                )
            }
        }
    }
}

@Composable
private fun PreviewLoadingCard() {
    SectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = MedyaColors.VioletLight
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = "Bağlantı bilgileri alınıyor...",
                color = MedyaColors.TextSecondary,
                fontSize = 13.sp
            )
        }
    }
}

@Composable
private fun PreviewCard(preview: MediaPreview, isRefreshing: Boolean) {
    val platformColor = Color(preview.platform.colorHex)
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!preview.thumbnailUrl.isNullOrBlank()) {
                AsyncImage(
                    model = preview.thumbnailUrl,
                    contentDescription = preview.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 104.dp, height = 62.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(MedyaColors.Surface)
                )
                Spacer(modifier = Modifier.width(10.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = preview.title,
                    color = MedyaColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = painterResource(id = platformLogoRes(preview.platform)),
                        contentDescription = preview.platform.displayName,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    val meta = buildList {
                        if (preview.uploader.isNotBlank()) add(preview.uploader)
                        if (preview.durationSeconds > 0L) add(UrlUtils.formatDuration(preview.durationSeconds))
                    }.joinToString(" · ").ifBlank { preview.platform.displayName }
                    Text(
                        text = meta,
                        color = if (preview.platform == PlatformType.X) MedyaColors.TextSecondary else platformColor,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (isRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.5.dp,
                            color = MedyaColors.VioletLight
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveDownloadRow(
    task: ActiveDownloadTask,
    onCancel: () -> Unit
) {
    val badgeColor = Color(task.platform.colorHex)
    SectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(badgeColor.copy(alpha = 0.14f))
                    .border(1.dp, badgeColor.copy(alpha = 0.35f), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = platformLogoRes(task.platform)),
                    contentDescription = task.platform.displayName,
                    modifier = Modifier.size(16.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = task.title,
                    color = MedyaColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = buildList {
                    add(task.formatLabel)
                    add(task.statusLine)
                    if (task.speedText.isNotBlank()) add(task.speedText)
                    if (task.etaText.isNotBlank()) add(task.etaText)
                }.joinToString(" · ")
                Text(
                    text = meta,
                    color = MedyaColors.TextSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (task.isQueued) "Sırada" else "${task.percent.toInt()}%",
                color = MedyaColors.VioletLight,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            IconButton(onClick = onCancel, modifier = Modifier.size(28.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "İptal",
                    tint = MedyaColors.Danger,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(7.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(MedyaColors.Surface)
        ) {
            val fraction = if (task.isQueued) 0.08f else (task.percent / 100f).coerceIn(0.03f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(6.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(AccentGradient)
            )
        }
    }
}

@Composable
private fun DownloadOptionsCard(
    videoOptions: List<FormatOption>,
    audioOptions: List<FormatOption>,
    isRefreshing: Boolean,
    onOptionClick: (FormatOption) -> Unit
) {
    SectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Videocam,
                    contentDescription = null,
                    tint = MedyaColors.VioletLight,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Video Seçenekleri",
                    color = MedyaColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            if (isRefreshing) {
                Text(
                    text = "Güncelleniyor...",
                    color = MedyaColors.TextMuted,
                    fontSize = 10.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            videoOptions.forEach { option ->
                FormatOptionRow(
                    option = option,
                    accent = MedyaColors.Violet,
                    icon = Icons.Rounded.Videocam,
                    onClick = { onOptionClick(option) }
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider(color = MedyaColors.Border, thickness = 1.dp)
        Spacer(modifier = Modifier.height(12.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Rounded.AudioFile,
                contentDescription = null,
                tint = MedyaColors.Pink,
                modifier = Modifier.size(17.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Ses Seçenekleri",
                color = MedyaColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            audioOptions.forEach { option ->
                FormatOptionRow(
                    option = option,
                    accent = MedyaColors.Pink,
                    icon = Icons.Rounded.AudioFile,
                    onClick = { onOptionClick(option) }
                )
            }
        }
    }
}

@Composable
private fun FormatOptionRow(
    option: FormatOption,
    accent: Color,
    icon: ImageVector,
    onClick: () -> Unit
) {
    val sizeText = if (option.estimatedSizeBytes > 0L) {
        "~${UrlUtils.formatBytes(option.estimatedSizeBytes)}"
    } else {
        ""
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MedyaColors.Surface)
            .border(1.dp, MedyaColors.Border, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(16.dp)
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = option.title,
                color = MedyaColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = option.subtitle,
                color = MedyaColors.TextSecondary,
                fontSize = 11.sp
            )
        }

        if (sizeText.isNotEmpty()) {
            Text(
                text = sizeText,
                color = MedyaColors.TextSecondary,
                fontSize = 11.sp,
                modifier = Modifier.padding(end = 10.dp)
            )
        }

        Icon(
            imageVector = Icons.Rounded.Download,
            contentDescription = "İndir",
            tint = accent,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun HistoryRow(
    item: HistoryItem,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onRetry: () -> Unit,
    onRemove: () -> Unit
) {
    val badgeColor = Color(item.platform.colorHex)
    val meta = remember(item.id, item.timestampMs, item.fileSizeBytes, item.formatLabel) {
        val dateText = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(item.timestampMs))
        buildList {
            add(item.formatLabel)
            val size = UrlUtils.formatBytes(item.fileSizeBytes)
            if (size.isNotBlank()) add(size)
            add(dateText)
        }.joinToString(" · ")
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(13.dp))
            .background(MedyaColors.Card)
            .border(1.dp, MedyaColors.Border, RoundedCornerShape(13.dp))
            .padding(11.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(badgeColor.copy(alpha = 0.14f))
                    .border(1.dp, badgeColor.copy(alpha = 0.35f), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = platformLogoRes(item.platform)),
                    contentDescription = item.platform.displayName,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    color = MedyaColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = meta,
                    color = MedyaColors.TextSecondary,
                    fontSize = 11.sp,
                    maxLines = 1
                )
            }
            IconButton(onClick = onRemove, modifier = Modifier.size(28.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Sil",
                    tint = MedyaColors.TextMuted,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SmallActionChip(
                label = "Aç",
                icon = Icons.Rounded.FolderOpen,
                onClick = onOpen,
                modifier = Modifier.weight(1f)
            )
            SmallActionChip(
                label = "Paylaş",
                icon = Icons.Rounded.Share,
                onClick = onShare,
                modifier = Modifier.weight(1f)
            )
            SmallActionChip(
                label = "Tekrar",
                icon = Icons.Rounded.Refresh,
                onClick = onRetry,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun SmallActionChip(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MedyaColors.Surface)
            .border(1.dp, MedyaColors.Border, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MedyaColors.VioletLight,
            modifier = Modifier.size(14.dp)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(text = label, color = MedyaColors.TextPrimary, fontSize = 11.sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsTab(
    state: MainUiState,
    onModeChange: (DownloadMode) -> Unit,
    onVideoQualityChange: (VideoQuality) -> Unit,
    onVideoFormatChange: (VideoFormat) -> Unit,
    onAudioFormatChange: (AudioFormat) -> Unit,
    onOrganizeChange: (Boolean) -> Unit,
    onPlaylistChange: (Boolean) -> Unit,
    onSubtitleChange: (SubtitleOption) -> Unit,
    onEmbedThumbChange: (Boolean) -> Unit,
    onPickCookies: () -> Unit,
    onClearCookies: () -> Unit,
    onUpdateYtDlp: () -> Unit
) {
    val s = state.settings
    val engineVersion = (state.engineState as? EngineState.Ready)?.ytdlpVersion

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Varsayilan Mod
        item {
            SectionCard {
                SectionTitle("Varsayılan Format Tercihi")
                Spacer(modifier = Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DownloadMode.entries.forEach { mode ->
                        val selected = s.mode == mode
                        val icon = if (mode == DownloadMode.VIDEO) Icons.Rounded.VideoLibrary else Icons.Rounded.AudioFile
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) MedyaColors.Violet.copy(alpha = 0.16f) else MedyaColors.Surface)
                                .border(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) MedyaColors.Violet else MedyaColors.Border,
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable { onModeChange(mode) }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = if (selected) MedyaColors.VioletLight else MedyaColors.TextSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = mode.label,
                                    color = MedyaColors.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = mode.subtitle,
                                    color = MedyaColors.TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                SectionTitle("Video Kapsayıcı Formatı")
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    VideoFormat.entries.forEach { f ->
                        SelectableChip(
                            label = f.label,
                            selected = s.videoFormat == f,
                            onClick = { onVideoFormatChange(f) },
                            compact = true
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                SectionTitle("Varsayılan Kalite / Ses Formatı")
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    VideoQuality.entries.forEach { q ->
                        SelectableChip(
                            label = q.label,
                            selected = s.videoQuality == q,
                            onClick = { onVideoQualityChange(q) },
                            compact = true
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AudioFormat.entries.forEach { f ->
                        SelectableChip(
                            label = f.label,
                            selected = s.audioFormat == f,
                            onClick = { onAudioFormatChange(f) },
                            compact = true
                        )
                    }
                }
            }
        }

        // Secenekler
        item {
            SectionCard {
                SectionTitle("İndirme Seçenekleri")
                Spacer(modifier = Modifier.height(6.dp))
                SettingSwitchRow(
                    title = "Platforma göre klasörle",
                    subtitle = "Downloads/MedyaIndirici/YouTube, Instagram, X, TikTok",
                    checked = s.organizeByPlatform,
                    onCheckedChange = onOrganizeChange
                )
                SettingSwitchRow(
                    title = "Oynatma listesini indir",
                    subtitle = "Playlist linkinde tüm videoları sırayla indir",
                    checked = s.downloadPlaylist,
                    onCheckedChange = onPlaylistChange
                )
                SettingSwitchRow(
                    title = "Kapak görseli göm",
                    subtitle = "MP3, M4A ve FLAC dosyalarına albüm kapağı ekle",
                    checked = s.embedThumbnail,
                    onCheckedChange = onEmbedThumbChange
                )

                Spacer(modifier = Modifier.height(10.dp))
                SectionTitle("Altyazı")
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SubtitleOption.entries.forEach { opt ->
                        SelectableChip(
                            label = opt.label,
                            selected = s.subtitleOption == opt,
                            onClick = { onSubtitleChange(opt) },
                            compact = true
                        )
                    }
                }
            }
        }

        // cookies.txt
        item {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Cookie,
                        contentDescription = null,
                        tint = MedyaColors.Warning,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    SectionTitle("Çerez Dosyası (cookies.txt)")
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (s.cookiesFileName != null) {
                        "Aktif dosya: ${s.cookiesFileName}"
                    } else {
                        "Instagram ve X'te giriş gerektiren gönderiler için Netscape formatında cookies.txt seçebilirsin."
                    },
                    color = if (s.cookiesFileName != null) MedyaColors.Success else MedyaColors.TextSecondary,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onPickCookies,
                        border = BorderStroke(1.dp, MedyaColors.Border),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Dosya Seç", color = MedyaColors.TextPrimary, fontSize = 13.sp)
                    }
                    if (s.cookiesFileName != null) {
                        OutlinedButton(
                            onClick = onClearCookies,
                            border = BorderStroke(1.dp, MedyaColors.Danger.copy(alpha = 0.5f)),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Kaldır", color = MedyaColors.Danger, fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        // yt-dlp guncelle
        item {
            SectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        SectionTitle("İndirme Motoru (yt-dlp)")
                        Text(
                            text = if (engineVersion != null) "Sürüm: $engineVersion" else "Yerleşik motor + FFmpeg",
                            color = MedyaColors.TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                    Button(
                        onClick = onUpdateYtDlp,
                        enabled = !state.isUpdatingEngine && state.engineState is EngineState.Ready,
                        colors = ButtonDefaults.buttonColors(containerColor = MedyaColors.Violet),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        if (state.isUpdatingEngine) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.SystemUpdate,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Güncelle", fontSize = 13.sp)
                    }
                }
            }
        }

        item {
            Text(
                text = "Tüm ayarlar değişiklik yaptığın anda otomatik kaydedilir.",
                color = MedyaColors.TextMuted,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
            )
        }

        item { Spacer(modifier = Modifier.height(14.dp)) }
    }
}

@Composable
private fun SectionCard(content: @Composable () -> Unit) {
    Surface(
        color = MedyaColors.Card,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MedyaColors.Border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            content()
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        color = MedyaColors.TextPrimary,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold
    )
}

@Composable
private fun SelectableChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) MedyaColors.Violet.copy(alpha = 0.24f) else MedyaColors.Surface)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) MedyaColors.Violet else MedyaColors.Border,
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick)
            .padding(
                horizontal = if (compact) 12.dp else 14.dp,
                vertical = if (compact) 7.dp else 10.dp
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else MedyaColors.TextSecondary,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
        )
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, color = MedyaColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(text = subtitle, color = MedyaColors.TextSecondary, fontSize = 11.sp)
        }
        Spacer(modifier = Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = MedyaColors.Violet,
                uncheckedThumbColor = MedyaColors.TextSecondary,
                uncheckedTrackColor = MedyaColors.Surface
            )
        )
    }
}
