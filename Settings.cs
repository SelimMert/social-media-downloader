using System;
using System.IO;
using System.Text;
using System.Web.Script.Serialization;

namespace MedyaIndirici
{
    public class AppSettings
    {
        public string DownloadType { get; set; }
        public string VideoQuality { get; set; }
        public string VideoFormat { get; set; }
        public string AudioFormat { get; set; }
        public string AudioQuality { get; set; }
        public string DownloadFolder { get; set; }
        public bool SortByPlatformFolder { get; set; }
        public bool DownloadPlaylist { get; set; }
        public bool DownloadSubtitles { get; set; }
        public bool OpenFolderOnComplete { get; set; }
        public string BrowserCookies { get; set; }
        public string CookiesFilePath { get; set; }
        public double WindowWidth { get; set; }
        public double WindowHeight { get; set; }
        public bool WindowMaximized { get; set; }

        public AppSettings()
        {
            ResetToDefaults();
        }

        public void ResetToDefaults()
        {
            DownloadType = "video";       // "video" | "audio"
            VideoQuality = "1080";        // "best" | "2160" | "1440" | "1080" | "720" | "480" | "360"
            VideoFormat = "mp4";          // "mp4" | "mkv" | "webm"
            AudioFormat = "mp3";          // "mp3" | "m4a" | "wav" | "opus"
            AudioQuality = "192";         // "320" | "192" | "128"
            DownloadFolder = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.UserProfile),
                "Downloads"
            );
            SortByPlatformFolder = true;
            DownloadPlaylist = false;
            DownloadSubtitles = false;
            OpenFolderOnComplete = true;
            BrowserCookies = "none";      // "none" | "chrome" | "edge" | "firefox" | "brave" | "opera" | "file"
            CookiesFilePath = "";
            WindowWidth = 920;
            WindowHeight = 680;
            WindowMaximized = false;
        }

        public AppSettings Clone()
        {
            return new AppSettings
            {
                DownloadType = DownloadType,
                VideoQuality = VideoQuality,
                VideoFormat = VideoFormat,
                AudioFormat = AudioFormat,
                AudioQuality = AudioQuality,
                DownloadFolder = DownloadFolder,
                SortByPlatformFolder = SortByPlatformFolder,
                DownloadPlaylist = DownloadPlaylist,
                DownloadSubtitles = DownloadSubtitles,
                OpenFolderOnComplete = OpenFolderOnComplete,
                BrowserCookies = BrowserCookies,
                CookiesFilePath = CookiesFilePath,
                WindowWidth = WindowWidth,
                WindowHeight = WindowHeight,
                WindowMaximized = WindowMaximized
            };
        }

        public static string SettingsFilePath
        {
            get
            {
                return Path.Combine(DownloaderService.DataDirectory, "settings.json");
            }
        }

        public static AppSettings Load()
        {
            try
            {
                if (File.Exists(SettingsFilePath))
                {
                    string json = File.ReadAllText(SettingsFilePath, Encoding.UTF8);
                    var serializer = new JavaScriptSerializer();
                    var loaded = serializer.Deserialize<AppSettings>(json);
                    if (loaded != null)
                    {
                        if (string.IsNullOrWhiteSpace(loaded.DownloadFolder))
                        {
                            loaded.DownloadFolder = Path.Combine(
                                Environment.GetFolderPath(Environment.SpecialFolder.UserProfile),
                                "Downloads"
                            );
                        }
                        if (string.IsNullOrWhiteSpace(loaded.DownloadType)) loaded.DownloadType = "video";
                        if (string.IsNullOrWhiteSpace(loaded.VideoQuality)) loaded.VideoQuality = "1080";
                        if (string.IsNullOrWhiteSpace(loaded.VideoFormat)) loaded.VideoFormat = "mp4";
                        if (string.IsNullOrWhiteSpace(loaded.AudioFormat)) loaded.AudioFormat = "mp3";
                        if (string.IsNullOrWhiteSpace(loaded.AudioQuality)) loaded.AudioQuality = "192";
                        if (string.IsNullOrWhiteSpace(loaded.BrowserCookies)) loaded.BrowserCookies = "none";
                        if (loaded.CookiesFilePath == null) loaded.CookiesFilePath = "";
                        if (loaded.WindowWidth < 600 || loaded.WindowWidth > 4000) loaded.WindowWidth = 920;
                        if (loaded.WindowHeight < 560 || loaded.WindowHeight > 3000) loaded.WindowHeight = 680;
                        return loaded;
                    }
                }
            }
            catch { }
            return new AppSettings();
        }

        public void Save()
        {
            try
            {
                string dir = Path.GetDirectoryName(SettingsFilePath);
                if (!string.IsNullOrEmpty(dir) && !Directory.Exists(dir))
                    Directory.CreateDirectory(dir);
                var serializer = new JavaScriptSerializer();
                string json = serializer.Serialize(this);
                File.WriteAllText(SettingsFilePath, json, Encoding.UTF8);
            }
            catch
            {
                try
                {
                    string fallbackDir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "MedyaIndirici");
                    Directory.CreateDirectory(fallbackDir);
                    string fallbackPath = Path.Combine(fallbackDir, "settings.json");
                    var serializer = new JavaScriptSerializer();
                    File.WriteAllText(fallbackPath, serializer.Serialize(this), Encoding.UTF8);
                }
                catch { }
            }
        }

        public string GetTypeBadge()
        {
            if (DownloadType == "audio")
                return "Ses • " + AudioFormat.ToUpperInvariant();
            return "Video • " + VideoFormat.ToUpperInvariant();
        }

        public string GetQualityBadge()
        {
            if (DownloadType == "audio")
                return AudioQuality + " kbps";
            switch (VideoQuality)
            {
                case "best": return "En İyi Kalite";
                case "2160": return "2160p (4K)";
                case "1440": return "1440p (2K)";
                case "1080": return "1080p (FHD)";
                case "720": return "720p (HD)";
                default: return VideoQuality + "p";
            }
        }

        public string GetShortFolderName()
        {
            try
            {
                string trimmed = (DownloadFolder ?? "").TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar);
                string name = Path.GetFileName(trimmed);
                return string.IsNullOrEmpty(name) ? DownloadFolder : name;
            }
            catch
            {
                return DownloadFolder;
            }
        }

        public string GetTargetFolder(PlatformType platform)
        {
            if (!SortByPlatformFolder || platform == PlatformType.Unknown)
                return DownloadFolder;
            return Path.Combine(DownloadFolder, DownloaderService.GetPlatformFolderName(platform));
        }
    }
}
