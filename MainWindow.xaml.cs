using System;
using System.Collections.Generic;
using System.Collections.ObjectModel;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Text.RegularExpressions;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;

namespace MedyaIndirici
{
    public partial class MainWindow : Window
    {
        private AppSettings _settings;
        private DownloaderService _downloader;
        private bool _isDownloading = false;
        private bool _isInstallingTools = false;
        private bool _isInitialized = false;
        private bool _loadingSettings = false;
        private bool _syncingQuickControls = false;
        private string _lastTargetFolder = null;
        private string _lastDownloadedFile = null;
        private bool _showingLog = false;
        private ObservableCollection<HistoryItem> _history = new ObservableCollection<HistoryItem>();
        private DispatcherTimer _feedbackTimer;

        [DllImport("dwmapi.dll", PreserveSig = true)]
        private static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int attrValue, int attrSize);

        private const int DWMWA_USE_IMMUTABLE_DARK_MODE_BEFORE_20H1 = 19;
        private const int DWMWA_USE_IMMUTABLE_DARK_MODE = 20;

        private static readonly string[] VideoQualityKeys = { "best", "2160", "1440", "1080", "720", "480", "360" };
        private static readonly string[] VideoQualityLabels = { "En İyi Kalite", "2160p (4K)", "1440p (2K)", "1080p (FHD)", "720p (HD)", "480p", "360p" };
        private static readonly string[] AudioQualityKeys = { "320", "192", "128" };
        private static readonly string[] AudioQualityLabels = { "320 kbps (En İyi)", "192 kbps (Yüksek)", "128 kbps (Standart)" };
        private static readonly string[] CookieKeys = { "none", "chrome", "edge", "firefox", "brave", "opera", "file" };

        public MainWindow()
        {
            InitializeComponent();
            _settings = AppSettings.Load();
            _downloader = new DownloaderService();

            _feedbackTimer = new DispatcherTimer();
            _feedbackTimer.Interval = TimeSpan.FromSeconds(3.2);
            _feedbackTimer.Tick += (s, e) =>
            {
                _feedbackTimer.Stop();
                TxtSaveFeedback.Text = "";
            };

            SourceInitialized += MainWindow_SourceInitialized;
            Loaded += MainWindow_Loaded;
            SizeChanged += MainWindow_SizeChanged;
            Closing += MainWindow_Closing;

            if (_settings.WindowWidth >= MinWidth) Width = _settings.WindowWidth;
            if (_settings.WindowHeight >= MinHeight) Height = _settings.WindowHeight;
            if (_settings.WindowMaximized) WindowState = WindowState.Maximized;

            _isInitialized = true;
            ListHistory.ItemsSource = _history;
            LoadHistory();
            LoadSettingsToUI();
            SyncQuickControlsFromSettings();
            HighlightPlatform(PlatformType.Unknown);
            RefreshToolStatus();
        }

        private void MainWindow_Closing(object sender, System.ComponentModel.CancelEventArgs e)
        {
            try
            {
                _settings.WindowMaximized = (WindowState == WindowState.Maximized);
                if (WindowState == WindowState.Normal)
                {
                    _settings.WindowWidth = Width;
                    _settings.WindowHeight = Height;
                }
                CommitSettingsFromUI(false);
            }
            catch { }
        }

        private void MainWindow_SourceInitialized(object sender, EventArgs e)
        {
            EnableDarkTitleBar();
        }

        private void EnableDarkTitleBar()
        {
            try
            {
                var helper = new WindowInteropHelper(this);
                IntPtr hwnd = helper.Handle;
                if (hwnd == IntPtr.Zero) return;

                int useDark = 1;
                if (DwmSetWindowAttribute(hwnd, DWMWA_USE_IMMUTABLE_DARK_MODE, ref useDark, sizeof(int)) != 0)
                {
                    DwmSetWindowAttribute(hwnd, DWMWA_USE_IMMUTABLE_DARK_MODE_BEFORE_20H1, ref useDark, sizeof(int));
                }
            }
            catch { }
        }

        private async void MainWindow_Loaded(object sender, RoutedEventArgs e)
        {
            UpdateResponsiveHeader();
            if (!DownloaderService.AreToolsReady())
            {
                await AutoInstallToolsAsync();
            }
        }

        private void MainWindow_SizeChanged(object sender, SizeChangedEventArgs e)
        {
            UpdateResponsiveHeader();
        }

        private void UpdateResponsiveHeader()
        {
            if (!_isInitialized) return;
            TxtHeaderSub.Visibility = ActualWidth < 730 ? Visibility.Collapsed : Visibility.Visible;
            HeaderStatusBadge.Visibility = ActualWidth < 650 ? Visibility.Collapsed : Visibility.Visible;
        }

        // ==================== AUTO TOOL INSTALLER ====================
        private async void BtnRetrySetup_Click(object sender, RoutedEventArgs e)
        {
            await AutoInstallToolsAsync();
        }

        private async System.Threading.Tasks.Task AutoInstallToolsAsync()
        {
            if (_isInstallingTools) return;
            _isInstallingTools = true;
            BannerSetup.Visibility = Visibility.Visible;
            BtnRetrySetup.Visibility = Visibility.Collapsed;
            BtnInstallTools.IsEnabled = false;
            BtnDownload.IsEnabled = false;
            BtnFetchInfo.IsEnabled = false;
            ProgSetup.Value = 0;
            TxtSetupStatus.Text = "Gerekli bileşenler (yt-dlp & ffmpeg) indiriliyor...";
            TxtSetupStatus.Foreground = (Brush)FindResource("TextPrimaryBrush");
            AppendLog("Eksik bileşenler tespit edildi, otomatik kurulum başlatılıyor...");

            try
            {
                bool ok = await _downloader.InstallMissingToolsAsync(
                    (status, pct) =>
                    {
                        Dispatcher.BeginInvoke(new Action(() =>
                        {
                            TxtSetupStatus.Text = status;
                            ProgSetup.Value = Math.Max(0, Math.Min(100, pct));
                        }));
                    },
                    msg =>
                    {
                        Dispatcher.BeginInvoke(new Action(() => AppendLog(msg)));
                    }
                );

                RefreshToolStatus();
                if (ok)
                {
                    BannerSetup.Visibility = Visibility.Collapsed;
                    TxtStatus.Text = "Bileşenler hazır.";
                    TxtStatus.Foreground = (Brush)FindResource("SuccessBrush");
                }
                else
                {
                    TxtSetupStatus.Text = "Bazı bileşenler kurulamadı. Lütfen tekrar deneyin.";
                    TxtSetupStatus.Foreground = (Brush)FindResource("WarningBrush");
                    BtnRetrySetup.Visibility = Visibility.Visible;
                }
            }
            catch (Exception ex)
            {
                TxtSetupStatus.Text = "Kurulum hatası: " + ex.Message;
                TxtSetupStatus.Foreground = (Brush)FindResource("WarningBrush");
                BtnRetrySetup.Visibility = Visibility.Visible;
                AppendLog("Kurulum hatası: " + ex.Message);
            }
            finally
            {
                _isInstallingTools = false;
                BtnInstallTools.IsEnabled = true;
                BtnDownload.IsEnabled = !_isDownloading;
                BtnFetchInfo.IsEnabled = true;
            }
        }

        // ==================== NAVIGATION ====================
        private void NavTab_Checked(object sender, RoutedEventArgs e)
        {
            if (!_isInitialized) return;
            bool showDownload = NavDownload.IsChecked == true;
            ViewDownload.Visibility = showDownload ? Visibility.Visible : Visibility.Collapsed;
            ViewSettings.Visibility = showDownload ? Visibility.Collapsed : Visibility.Visible;
            if (showDownload)
            {
                SyncQuickControlsFromSettings();
            }
        }

        private void BtnGoToSettings_Click(object sender, RoutedEventArgs e)
        {
            NavSettings.IsChecked = true;
        }

        // ==================== PLATFORM DETECTION ====================
        private void HighlightPlatform(PlatformType platform)
        {
            ResetPill(PillYouTube, TxtPillYouTube);
            ResetPill(PillInstagram, TxtPillInstagram);
            ResetPill(PillX, TxtPillX);
            ResetPill(PillTikTok, TxtPillTikTok);
            PillOther.Visibility = Visibility.Collapsed;

            switch (platform)
            {
                case PlatformType.YouTube:
                    SetActivePill(PillYouTube, TxtPillYouTube, "#2B141D", "#FF2D55", "#FF8FA3");
                    break;
                case PlatformType.Instagram:
                    SetActivePill(PillInstagram, TxtPillInstagram, "#2B1626", "#E1306C", "#F472B6");
                    break;
                case PlatformType.X:
                    SetActivePill(PillX, TxtPillX, "#1F2330", "#CBD5E1", "#F8FAFC");
                    break;
                case PlatformType.TikTok:
                    SetActivePill(PillTikTok, TxtPillTikTok, "#10242A", "#25F4EE", "#67E8F9");
                    break;
                case PlatformType.Other:
                    PillOther.Visibility = Visibility.Visible;
                    SetActivePill(PillOther, TxtPillOther, "#1F1634", "#8B5CF6", "#DDD6FE");
                    break;
            }
        }

        private void ResetPill(Border pill, TextBlock text)
        {
            pill.Background = new SolidColorBrush(Color.FromRgb(17, 19, 27));
            pill.BorderBrush = new SolidColorBrush(Color.FromRgb(36, 40, 56));
            text.Foreground = (Brush)FindResource("TextMutedBrush");
        }

        private void SetActivePill(Border pill, TextBlock text, string bgHex, string borderHex, string fgHex)
        {
            pill.Background = (SolidColorBrush)new BrushConverter().ConvertFromString(bgHex);
            pill.BorderBrush = (SolidColorBrush)new BrushConverter().ConvertFromString(borderHex);
            text.Foreground = (SolidColorBrush)new BrushConverter().ConvertFromString(fgHex);
        }

        private void ApplyPreviewPlatformBadge(PlatformType platform)
        {
            TxtPreviewPlatform.Text = DownloaderService.GetPlatformDisplayName(platform);
            switch (platform)
            {
                case PlatformType.YouTube:
                    BadgePreviewPlatform.Background = new SolidColorBrush(Color.FromRgb(46, 20, 29));
                    TxtPreviewPlatform.Foreground = new SolidColorBrush(Color.FromRgb(255, 143, 163));
                    break;
                case PlatformType.Instagram:
                    BadgePreviewPlatform.Background = new SolidColorBrush(Color.FromRgb(46, 22, 39));
                    TxtPreviewPlatform.Foreground = new SolidColorBrush(Color.FromRgb(244, 114, 182));
                    break;
                case PlatformType.X:
                    BadgePreviewPlatform.Background = new SolidColorBrush(Color.FromRgb(34, 38, 52));
                    TxtPreviewPlatform.Foreground = new SolidColorBrush(Color.FromRgb(241, 245, 249));
                    break;
                case PlatformType.TikTok:
                    BadgePreviewPlatform.Background = new SolidColorBrush(Color.FromRgb(16, 38, 44));
                    TxtPreviewPlatform.Foreground = new SolidColorBrush(Color.FromRgb(103, 232, 249));
                    break;
                default:
                    BadgePreviewPlatform.Background = new SolidColorBrush(Color.FromRgb(35, 25, 52));
                    TxtPreviewPlatform.Foreground = new SolidColorBrush(Color.FromRgb(221, 214, 254));
                    break;
            }
        }

        // ==================== URL & VIDEO INFO ====================
        private void TxtUrl_TextChanged(object sender, TextChangedEventArgs e)
        {
            if (!_isInitialized) return;
            TxtUrlPlaceholder.Visibility = string.IsNullOrEmpty(TxtUrl.Text) ? Visibility.Visible : Visibility.Collapsed;
            PlatformType detected = DownloaderService.DetectPlatform(TxtUrl.Text);
            HighlightPlatform(detected);
        }

        private async void TxtUrl_KeyDown(object sender, KeyEventArgs e)
        {
            if (e.Key == Key.Enter)
            {
                e.Handled = true;
                await FetchInfoAsync();
            }
        }

        private async void BtnPaste_Click(object sender, RoutedEventArgs e)
        {
            try
            {
                if (Clipboard.ContainsText())
                {
                    string text = Clipboard.GetText().Trim();
                    TxtUrl.Text = text;
                    TxtUrl.CaretIndex = text.Length;
                    if (text.StartsWith("http://") || text.StartsWith("https://"))
                    {
                        await FetchInfoAsync();
                    }
                }
            }
            catch (Exception ex)
            {
                AppendLog("Pano okunamadı: " + ex.Message);
            }
        }

        private async void BtnFetchInfo_Click(object sender, RoutedEventArgs e)
        {
            await FetchInfoAsync();
        }

        private async System.Threading.Tasks.Task FetchInfoAsync()
        {
            if (_isInstallingTools) return;
            string url = TxtUrl.Text.Trim();
            if (string.IsNullOrEmpty(url))
            {
                TxtStatus.Text = "Lütfen önce bir video veya gönderi linki girin.";
                TxtStatus.Foreground = (Brush)FindResource("WarningBrush");
                return;
            }

            PlatformType detected = DownloaderService.DetectPlatform(url);
            HighlightPlatform(detected);

            BtnFetchInfo.IsEnabled = false;
            CardVideoPreview.Visibility = Visibility.Visible;
            TxtVideoTitle.Text = "İçerik bilgileri getiriliyor...";
            TxtVideoUploader.Text = "Lütfen bekleyin...";
            ApplyPreviewPlatformBadge(detected);
            BadgeDuration.Visibility = Visibility.Collapsed;

            try
            {
                VideoInfo info = await _downloader.FetchVideoInfoAsync(url, _settings);
                TxtVideoTitle.Text = info.Title;
                ApplyPreviewPlatformBadge(info.Platform);

                if (info.IsPlaylist)
                {
                    TxtVideoUploader.Text = string.Format("{0} öğe • {1}", info.EntryCount, info.Uploader);
                }
                else
                {
                    TxtVideoUploader.Text = info.Uploader;
                }

                if (!string.IsNullOrEmpty(info.Duration) && info.Duration != "-")
                {
                    TxtDuration.Text = info.Duration;
                    BadgeDuration.Visibility = Visibility.Visible;
                }

                LoadThumbnail(info.ThumbnailUrl);
                TxtStatus.Text = "Bilgi alındı. İndirmeye hazır.";
                TxtStatus.Foreground = (Brush)FindResource("SuccessBrush");
            }
            catch (Exception ex)
            {
                CardVideoPreview.Visibility = Visibility.Collapsed;
                ImgThumbnail.Visibility = Visibility.Collapsed;
                ThumbPlaceholderIcon.Visibility = Visibility.Visible;
                TxtStatus.Text = DownloaderService.TranslateFriendlyError(ex.Message);
                TxtStatus.Foreground = (Brush)FindResource("WarningBrush");
                AppendLog("Bilgi hatası: " + ex.Message);
            }
            finally
            {
                BtnFetchInfo.IsEnabled = true;
            }
        }

        private void BtnHidePreview_Click(object sender, RoutedEventArgs e)
        {
            CardVideoPreview.Visibility = Visibility.Collapsed;
        }

        private void LoadThumbnail(string thumbnailUrl)
        {
            if (string.IsNullOrWhiteSpace(thumbnailUrl))
            {
                ImgThumbnail.Visibility = Visibility.Collapsed;
                ThumbPlaceholderIcon.Visibility = Visibility.Visible;
                return;
            }

            try
            {
                var bitmap = new BitmapImage();
                bitmap.BeginInit();
                bitmap.UriSource = new Uri(thumbnailUrl, UriKind.Absolute);
                bitmap.CacheOption = BitmapCacheOption.OnLoad;
                bitmap.DecodePixelWidth = 320;
                bitmap.EndInit();

                bitmap.DownloadCompleted += (s, e) =>
                {
                    ImgThumbnail.Source = bitmap;
                    ImgThumbnail.Visibility = Visibility.Visible;
                    ThumbPlaceholderIcon.Visibility = Visibility.Collapsed;
                };
                bitmap.DownloadFailed += (s, e) =>
                {
                    ImgThumbnail.Visibility = Visibility.Collapsed;
                    ThumbPlaceholderIcon.Visibility = Visibility.Visible;
                };

                if (!bitmap.IsDownloading)
                {
                    ImgThumbnail.Source = bitmap;
                    ImgThumbnail.Visibility = Visibility.Visible;
                    ThumbPlaceholderIcon.Visibility = Visibility.Collapsed;
                }
            }
            catch
            {
                ImgThumbnail.Visibility = Visibility.Collapsed;
                ThumbPlaceholderIcon.Visibility = Visibility.Visible;
            }
        }

        // ==================== ALWAYS-SYNCED DEFAULT FORMAT / QUALITY ====================
        private void SyncQuickControlsFromSettings()
        {
            if (!_isInitialized) return;
            _syncingQuickControls = true;
            try
            {
                if (_settings.DownloadType == "audio")
                {
                    switch (_settings.AudioFormat.ToLowerInvariant())
                    {
                        case "m4a": CmbQuickType.SelectedIndex = 4; break;
                        case "wav": CmbQuickType.SelectedIndex = 5; break;
                        case "opus": CmbQuickType.SelectedIndex = 6; break;
                        default: CmbQuickType.SelectedIndex = 3; break;
                    }
                    PopulateQuickQualityItems(true);
                    int aIdx = Array.IndexOf(AudioQualityKeys, _settings.AudioQuality);
                    CmbQuickQuality.SelectedIndex = aIdx >= 0 ? aIdx : 1;
                }
                else
                {
                    switch (_settings.VideoFormat.ToLowerInvariant())
                    {
                        case "mkv": CmbQuickType.SelectedIndex = 1; break;
                        case "webm": CmbQuickType.SelectedIndex = 2; break;
                        default: CmbQuickType.SelectedIndex = 0; break;
                    }
                    PopulateQuickQualityItems(false);
                    int vIdx = Array.IndexOf(VideoQualityKeys, _settings.VideoQuality);
                    CmbQuickQuality.SelectedIndex = vIdx >= 0 ? vIdx : 3;
                }

                string folderLabel = "Klasör: " + _settings.GetShortFolderName();
                if (_settings.SortByPlatformFolder) folderLabel += " / <Platform>";
                TxtFolderSummary.Text = folderLabel;
                TxtFolderSummary.ToolTip = _settings.DownloadFolder;
            }
            finally
            {
                _syncingQuickControls = false;
            }
        }

        private void PopulateQuickQualityItems(bool isAudio)
        {
            CmbQuickQuality.Items.Clear();
            string[] labels = isAudio ? AudioQualityLabels : VideoQualityLabels;
            foreach (string label in labels)
            {
                var item = new ComboBoxItem();
                item.Content = label;
                CmbQuickQuality.Items.Add(item);
            }
        }

        private void CmbQuickType_SelectionChanged(object sender, SelectionChangedEventArgs e)
        {
            if (!_isInitialized || _syncingQuickControls) return;
            _syncingQuickControls = true;
            try
            {
                int idx = CmbQuickType.SelectedIndex;
                if (idx >= 3)
                {
                    _settings.DownloadType = "audio";
                    string[] aFormats = { "mp3", "m4a", "wav", "opus" };
                    _settings.AudioFormat = aFormats[Math.Min(idx - 3, aFormats.Length - 1)];
                    PopulateQuickQualityItems(true);
                    int aIdx = Array.IndexOf(AudioQualityKeys, _settings.AudioQuality);
                    CmbQuickQuality.SelectedIndex = aIdx >= 0 ? aIdx : 1;
                }
                else
                {
                    _settings.DownloadType = "video";
                    string[] vFormats = { "mp4", "mkv", "webm" };
                    _settings.VideoFormat = vFormats[Math.Max(0, idx)];
                    PopulateQuickQualityItems(false);
                    int vIdx = Array.IndexOf(VideoQualityKeys, _settings.VideoQuality);
                    CmbQuickQuality.SelectedIndex = vIdx >= 0 ? vIdx : 3;
                }

                _settings.Save();
                LoadSettingsToUI();
                TxtStatus.Text = "Varsayılan format güncellendi: " + _settings.GetTypeBadge() + " • " + _settings.GetQualityBadge();
                TxtStatus.Foreground = (Brush)FindResource("TextSecondaryBrush");
            }
            finally
            {
                _syncingQuickControls = false;
            }
        }

        private void CmbQuickQuality_SelectionChanged(object sender, SelectionChangedEventArgs e)
        {
            if (!_isInitialized || _syncingQuickControls) return;
            int idx = CmbQuickQuality.SelectedIndex;
            if (idx < 0) return;

            if (_settings.DownloadType == "audio")
            {
                if (idx < AudioQualityKeys.Length)
                    _settings.AudioQuality = AudioQualityKeys[idx];
            }
            else
            {
                if (idx < VideoQualityKeys.Length)
                    _settings.VideoQuality = VideoQualityKeys[idx];
            }

            _settings.Save();
            LoadSettingsToUI();
            TxtStatus.Text = "Varsayılan kalite güncellendi: " + _settings.GetTypeBadge() + " • " + _settings.GetQualityBadge();
            TxtStatus.Foreground = (Brush)FindResource("TextSecondaryBrush");
        }

        // ==================== DOWNLOAD ====================
        private async void BtnDownload_Click(object sender, RoutedEventArgs e)
        {
            if (_isDownloading || _isInstallingTools) return;

            if (!DownloaderService.AreToolsReady())
            {
                await AutoInstallToolsAsync();
                if (!DownloaderService.AreToolsReady()) return;
            }

            string url = TxtUrl.Text.Trim();
            if (string.IsNullOrEmpty(url))
            {
                TxtStatus.Text = "Lütfen önce bir video veya gönderi linki girin.";
                TxtStatus.Foreground = (Brush)FindResource("WarningBrush");
                TxtUrl.Focus();
                return;
            }

            PlatformType platform = DownloaderService.DetectPlatform(url);
            HighlightPlatform(platform);

            AppSettings effective = _settings.Clone();
            string targetFolder;

            _isDownloading = true;
            _lastDownloadedFile = null;
            BtnDownload.IsEnabled = false;
            BtnCancel.IsEnabled = true;
            ProgDownload.Value = 0;
            TxtStatus.Text = DownloaderService.GetPlatformDisplayName(platform) + " indiriliyor...";
            TxtStatus.Foreground = (Brush)FindResource("TextPrimaryBrush");
            TxtSpeed.Text = "Hız: -";
            TxtEta.Text = "Kalan: -";
            TxtSize.Text = "Boyut: -";
            TxtLog.Clear();

            AppendLog("İndirme başlatıldı: " + url);
            AppendLog("Tür / Kalite: " + effective.GetTypeBadge() + " • " + effective.GetQualityBadge());

            int exitCode = await _downloader.DownloadAsync(
                url,
                effective,
                platform,
                out targetFolder,
                prog =>
                {
                    Dispatcher.BeginInvoke(new Action(() =>
                    {
                        ProgDownload.Value = prog.Percent;
                        TxtStatus.Text = string.Format("{0} • %{1:0.0}", DownloaderService.GetPlatformDisplayName(platform), prog.Percent);
                        TxtSpeed.Text = "Hız: " + prog.Speed;
                        TxtEta.Text = "Kalan: " + prog.Eta;
                        TxtSize.Text = "Boyut: " + prog.TotalSize;
                    }));
                },
                msg =>
                {
                    CaptureDownloadedFilePath(msg);
                    Dispatcher.BeginInvoke(new Action(() => AppendLog(msg)));
                }
            );

            _lastTargetFolder = targetFolder;
            _isDownloading = false;
            BtnDownload.IsEnabled = true;
            BtnCancel.IsEnabled = false;

            if (exitCode == 0)
            {
                ProgDownload.Value = 100;
                TxtStatus.Text = "✓ İndirme tamamlandı!";
                TxtStatus.Foreground = (Brush)FindResource("SuccessBrush");
                TxtEta.Text = "Kalan: 0:00";
                AppendLog("✓ İşlem başarıyla tamamlandı.");

                string title = "";
                if (!string.IsNullOrEmpty(_lastDownloadedFile))
                    title = Path.GetFileNameWithoutExtension(_lastDownloadedFile);
                if (string.IsNullOrWhiteSpace(title) && CardVideoPreview.Visibility == Visibility.Visible)
                    title = TxtVideoTitle.Text;
                if (string.IsNullOrWhiteSpace(title))
                    title = DownloaderService.GetPlatformDisplayName(platform) + " İndirmesi";

                AddHistoryEntry(new HistoryItem
                {
                    Title = title,
                    Url = url,
                    Platform = platform.ToString(),
                    FormatLabel = effective.GetTypeBadge() + " • " + effective.GetQualityBadge(),
                    FilePath = _lastDownloadedFile ?? "",
                    FolderPath = targetFolder,
                    DateText = DateTime.Now.ToString("dd.MM HH:mm")
                });

                if (effective.OpenFolderOnComplete)
                {
                    OpenFolder(targetFolder);
                }
            }
            else if (_downloader.WasCancelled)
            {
                TxtStatus.Text = "İndirme iptal edildi";
                TxtStatus.Foreground = (Brush)FindResource("WarningBrush");
                AppendLog("İndirme kullanıcı tarafından iptal edildi.");
            }
            else
            {
                TxtStatus.Text = "İndirme başarısız (Kod: " + exitCode + ") — Gerekirse çerez ayarını açın.";
                TxtStatus.Foreground = (Brush)FindResource("AccentPinkBrush");
                AppendLog("✗ İşlem çıkış kodu: " + exitCode);
            }
        }

        private void BtnCancel_Click(object sender, RoutedEventArgs e)
        {
            _downloader.Cancel();
            BtnCancel.IsEnabled = false;
            TxtStatus.Text = "İptal ediliyor...";
        }

        private void CaptureDownloadedFilePath(string line)
        {
            if (string.IsNullOrWhiteSpace(line)) return;
            try
            {
                var m1 = Regex.Match(line, @"\[Merger\]\s+Merging formats into\s+""([^""]+)""");
                if (m1.Success) { _lastDownloadedFile = m1.Groups[1].Value; return; }

                var m2 = Regex.Match(line, @"\[ExtractAudio\]\s+Destination:\s+(.+)$");
                if (m2.Success) { _lastDownloadedFile = m2.Groups[1].Value.Trim(); return; }

                var m3 = Regex.Match(line, @"\[download\]\s+Destination:\s+(.+)$");
                if (m3.Success) { _lastDownloadedFile = m3.Groups[1].Value.Trim(); return; }

                var m4 = Regex.Match(line, @"\[download\]\s+(.+?)\s+has already been downloaded");
                if (m4.Success) { _lastDownloadedFile = m4.Groups[1].Value.Trim(); return; }
            }
            catch { }
        }

        private void LoadHistory()
        {
            _history.Clear();
            foreach (var h in DownloadHistoryStore.Load())
            {
                _history.Add(h);
            }
            UpdateHistoryUi();
        }

        private void AddHistoryEntry(HistoryItem item)
        {
            _history.Insert(0, item);
            while (_history.Count > 100)
                _history.RemoveAt(_history.Count - 1);
            DownloadHistoryStore.Save(new List<HistoryItem>(_history));
            UpdateHistoryUi();
        }

        private void UpdateHistoryUi()
        {
            TxtHistoryHeader.Text = string.Format("Geçmiş İndirmeler ({0})", _history.Count);
            bool hasItems = _history.Count > 0;
            ScrollHistory.Visibility = hasItems ? Visibility.Visible : Visibility.Collapsed;
            TxtHistoryEmpty.Visibility = hasItems ? Visibility.Collapsed : Visibility.Visible;
        }

        private void BtnHistoryOpen_Click(object sender, RoutedEventArgs e)
        {
            var btn = sender as Button;
            var item = btn != null ? btn.Tag as HistoryItem : null;
            if (item == null) return;
            try
            {
                if (!string.IsNullOrEmpty(item.FilePath) && File.Exists(item.FilePath))
                {
                    Process.Start("explorer.exe", "/select,\"" + item.FilePath + "\"");
                }
                else if (!string.IsNullOrEmpty(item.FolderPath) && Directory.Exists(item.FolderPath))
                {
                    Process.Start("explorer.exe", item.FolderPath);
                }
                else
                {
                    OpenFolder(_settings.DownloadFolder);
                }
            }
            catch (Exception ex)
            {
                System.Windows.MessageBox.Show("Dosya/klasör açılamadı: " + ex.Message, "Hata", MessageBoxButton.OK, MessageBoxImage.Error);
            }
        }

        private void BtnHistoryReload_Click(object sender, RoutedEventArgs e)
        {
            var btn = sender as Button;
            var item = btn != null ? btn.Tag as HistoryItem : null;
            if (item == null || string.IsNullOrEmpty(item.Url)) return;
            TxtUrl.Text = item.Url;
            TxtUrl.Focus();
            TxtUrl.CaretIndex = TxtUrl.Text.Length;
        }

        private void BtnHistoryRemove_Click(object sender, RoutedEventArgs e)
        {
            var btn = sender as Button;
            var item = btn != null ? btn.Tag as HistoryItem : null;
            if (item == null) return;
            _history.Remove(item);
            DownloadHistoryStore.Save(new List<HistoryItem>(_history));
            UpdateHistoryUi();
        }

        private void BtnToggleLog_Click(object sender, RoutedEventArgs e)
        {
            _showingLog = !_showingLog;
            PanelHistoryContainer.Visibility = _showingLog ? Visibility.Collapsed : Visibility.Visible;
            PanelLogContainer.Visibility = _showingLog ? Visibility.Visible : Visibility.Collapsed;
            BtnToggleLog.Content = _showingLog ? "Geçmiş" : "Günlük";
        }

        private void BtnClearHistoryOrLog_Click(object sender, RoutedEventArgs e)
        {
            if (_showingLog)
            {
                TxtLog.Clear();
                return;
            }
            _history.Clear();
            DownloadHistoryStore.Save(new List<HistoryItem>());
            UpdateHistoryUi();
        }

        private void AppendLog(string message)
        {
            TxtLog.AppendText(message + Environment.NewLine);
            TxtLog.ScrollToEnd();
        }

        private void BtnOpenFolder_Click(object sender, RoutedEventArgs e)
        {
            string folder = (!string.IsNullOrEmpty(_lastTargetFolder) && Directory.Exists(_lastTargetFolder))
                ? _lastTargetFolder
                : _settings.DownloadFolder;
            OpenFolder(folder);
        }

        private void OpenFolder(string folder)
        {
            try
            {
                if (!Directory.Exists(folder))
                    Directory.CreateDirectory(folder);
                Process.Start("explorer.exe", folder);
            }
            catch (Exception ex)
            {
                System.Windows.MessageBox.Show("Klasör açılamadı: " + ex.Message, "Hata", MessageBoxButton.OK, MessageBoxImage.Error);
            }
        }

        // ==================== SETTINGS ====================
        private void DefaultType_Changed(object sender, RoutedEventArgs e)
        {
            if (!_isInitialized || _loadingSettings) return;
            UpdateQualityControlsState();
            CommitSettingsFromUI(false);
            SyncQuickControlsFromSettings();
        }

        private void SettingControl_Changed(object sender, RoutedEventArgs e)
        {
            if (!_isInitialized || _loadingSettings) return;
            CommitSettingsFromUI(false);
            SyncQuickControlsFromSettings();
        }

        private void UpdateQualityControlsState()
        {
            bool isVideo = RadVideo.IsChecked == true;
            CmbVideoQuality.IsEnabled = isVideo;
            CmbVideoFormat.IsEnabled = isVideo;
            CmbAudioFormat.IsEnabled = !isVideo;
            CmbAudioQuality.IsEnabled = !isVideo;
        }

        private void CmbCookiesSource_SelectionChanged(object sender, SelectionChangedEventArgs e)
        {
            if (!_isInitialized) return;
            PanelCookiesFile.Visibility = (CmbCookiesSource.SelectedIndex == 6) ? Visibility.Visible : Visibility.Collapsed;
            if (!_loadingSettings)
                CommitSettingsFromUI(false);
        }

        private void LoadSettingsToUI()
        {
            _loadingSettings = true;
            try
            {
                RadVideo.IsChecked = _settings.DownloadType != "audio";
                RadAudio.IsChecked = _settings.DownloadType == "audio";

                int vIdx = Array.IndexOf(VideoQualityKeys, _settings.VideoQuality);
                CmbVideoQuality.SelectedIndex = vIdx >= 0 ? vIdx : 3;

                SelectComboByText(CmbVideoFormat, _settings.VideoFormat, 0);
                SelectComboByText(CmbAudioFormat, _settings.AudioFormat, 0);

                int aIdx = Array.IndexOf(AudioQualityKeys, _settings.AudioQuality);
                CmbAudioQuality.SelectedIndex = aIdx >= 0 ? aIdx : 1;

                TxtDownloadFolder.Text = _settings.DownloadFolder;
                ChkSortByPlatform.IsChecked = _settings.SortByPlatformFolder;
                ChkPlaylist.IsChecked = _settings.DownloadPlaylist;
                ChkSubtitles.IsChecked = _settings.DownloadSubtitles;
                ChkOpenOnComplete.IsChecked = _settings.OpenFolderOnComplete;

                int cIdx = Array.IndexOf(CookieKeys, _settings.BrowserCookies);
                CmbCookiesSource.SelectedIndex = cIdx >= 0 ? cIdx : 0;
                TxtCookiesFile.Text = _settings.CookiesFilePath ?? "";
                PanelCookiesFile.Visibility = (CmbCookiesSource.SelectedIndex == 6) ? Visibility.Visible : Visibility.Collapsed;

                UpdateQualityControlsState();
            }
            finally
            {
                _loadingSettings = false;
            }
        }

        private void SelectComboByText(ComboBox combo, string value, int fallbackIndex)
        {
            for (int i = 0; i < combo.Items.Count; i++)
            {
                var item = combo.Items[i] as ComboBoxItem;
                if (item != null && string.Equals(Convert.ToString(item.Content), value, StringComparison.OrdinalIgnoreCase))
                {
                    combo.SelectedIndex = i;
                    return;
                }
            }
            combo.SelectedIndex = fallbackIndex;
        }

        private string GetComboText(ComboBox combo, string fallback)
        {
            var item = combo.SelectedItem as ComboBoxItem;
            return item != null ? Convert.ToString(item.Content) : fallback;
        }

        private void BtnBrowseFolder_Click(object sender, RoutedEventArgs e)
        {
            using (var dlg = new System.Windows.Forms.FolderBrowserDialog())
            {
                dlg.Description = "Medya dosyalarının indirileceği varsayılan klasörü seçin";
                if (Directory.Exists(TxtDownloadFolder.Text))
                    dlg.SelectedPath = TxtDownloadFolder.Text;

                if (dlg.ShowDialog() == System.Windows.Forms.DialogResult.OK)
                {
                    TxtDownloadFolder.Text = dlg.SelectedPath;
                    CommitSettingsFromUI(false);
                    SyncQuickControlsFromSettings();
                }
            }
        }

        private void BtnBrowseCookies_Click(object sender, RoutedEventArgs e)
        {
            using (var dlg = new System.Windows.Forms.OpenFileDialog())
            {
                dlg.Title = "Netscape formatında cookies.txt dosyasını seçin";
                dlg.Filter = "Metin dosyaları (*.txt)|*.txt|Tüm dosyalar (*.*)|*.*";
                if (dlg.ShowDialog() == System.Windows.Forms.DialogResult.OK)
                {
                    TxtCookiesFile.Text = dlg.FileName;
                    CommitSettingsFromUI(false);
                }
            }
        }

        private void BtnSaveSettings_Click(object sender, RoutedEventArgs e)
        {
            CommitSettingsFromUI(true);
        }

        private void CommitSettingsFromUI(bool showFeedback)
        {
            _settings.DownloadType = (RadAudio.IsChecked == true) ? "audio" : "video";

            int idx = CmbVideoQuality.SelectedIndex;
            _settings.VideoQuality = (idx >= 0 && idx < VideoQualityKeys.Length) ? VideoQualityKeys[idx] : "1080";

            _settings.VideoFormat = GetComboText(CmbVideoFormat, "mp4");
            _settings.AudioFormat = GetComboText(CmbAudioFormat, "mp3");

            int aIdx = CmbAudioQuality.SelectedIndex;
            _settings.AudioQuality = (aIdx >= 0 && aIdx < AudioQualityKeys.Length) ? AudioQualityKeys[aIdx] : "192";

            if (!string.IsNullOrWhiteSpace(TxtDownloadFolder.Text))
                _settings.DownloadFolder = TxtDownloadFolder.Text.Trim();

            _settings.SortByPlatformFolder = ChkSortByPlatform.IsChecked == true;
            _settings.DownloadPlaylist = ChkPlaylist.IsChecked == true;
            _settings.DownloadSubtitles = ChkSubtitles.IsChecked == true;
            _settings.OpenFolderOnComplete = ChkOpenOnComplete.IsChecked == true;

            int cIdx = CmbCookiesSource.SelectedIndex;
            _settings.BrowserCookies = (cIdx >= 0 && cIdx < CookieKeys.Length) ? CookieKeys[cIdx] : "none";
            _settings.CookiesFilePath = TxtCookiesFile.Text.Trim();

            _settings.Save();
            if (showFeedback)
            {
                SyncQuickControlsFromSettings();
                ShowFeedback("✓ Ayarlar başarıyla kaydedildi!", true);
            }
        }

        private void BtnResetSettings_Click(object sender, RoutedEventArgs e)
        {
            _settings.ResetToDefaults();
            _settings.Save();
            LoadSettingsToUI();
            SyncQuickControlsFromSettings();
            ShowFeedback("↺ Varsayılan ayarlara sıfırlandı", true);
        }

        private void ShowFeedback(string text, bool success)
        {
            _feedbackTimer.Stop();
            TxtSaveFeedback.Text = text;
            TxtSaveFeedback.Foreground = (Brush)FindResource(success ? "SuccessBrush" : "WarningBrush");
            _feedbackTimer.Start();
        }

        private async void RefreshToolStatus()
        {
            bool hasYtDlp = !string.IsNullOrEmpty(DownloaderService.FindYtDlpPath());
            bool hasFfmpeg = !string.IsNullOrEmpty(DownloaderService.FindFfmpegPath());

            DotYtDlp.Fill = (Brush)FindResource(hasYtDlp ? "SuccessBrush" : "WarningBrush");
            DotFfmpeg.Fill = (Brush)FindResource(hasFfmpeg ? "SuccessBrush" : "WarningBrush");
            TxtYtDlpStatus.Text = hasYtDlp ? "yt-dlp: Hazır" : "yt-dlp: Eksik";
            TxtFfmpegStatus.Text = hasFfmpeg ? "ffmpeg: Hazır" : "ffmpeg: Eksik";

            bool allOk = hasYtDlp && hasFfmpeg;
            BtnInstallTools.Visibility = allOk ? Visibility.Collapsed : Visibility.Visible;
            HeaderStatusDot.Fill = (Brush)FindResource(allOk ? "SuccessBrush" : "WarningBrush");
            HeaderStatusText.Text = allOk ? "Hazır" : "Eksik";
            HeaderStatusText.Foreground = new SolidColorBrush(allOk ? Color.FromRgb(134, 239, 172) : Color.FromRgb(252, 211, 77));
            HeaderStatusBadge.Background = new SolidColorBrush(allOk ? Color.FromRgb(21, 30, 26) : Color.FromRgb(36, 28, 16));
            HeaderStatusBadge.BorderBrush = new SolidColorBrush(allOk ? Color.FromRgb(34, 69, 50) : Color.FromRgb(82, 62, 26));

            if (hasYtDlp)
            {
                string ver = await _downloader.GetYtDlpVersionAsync();
                if (!string.IsNullOrEmpty(ver))
                {
                    TxtYtDlpStatus.Text = "yt-dlp: v" + ver;
                }
            }
        }

        private async void BtnUpdateYtDlp_Click(object sender, RoutedEventArgs e)
        {
            BtnUpdateYtDlp.IsEnabled = false;
            BtnUpdateYtDlp.Content = "Güncelleniyor...";
            string result = await _downloader.UpdateYtDlpAsync();
            BtnUpdateYtDlp.Content = "yt-dlp Güncelle";
            BtnUpdateYtDlp.IsEnabled = true;
            RefreshToolStatus();
            System.Windows.MessageBox.Show(result, "yt-dlp Güncelleme", MessageBoxButton.OK, MessageBoxImage.Information);
        }
    }
}
