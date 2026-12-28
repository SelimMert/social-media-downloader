using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.IO.Compression;
using System.Net;
using System.Reflection;
using System.Text;
using System.Threading.Tasks;
using System.Web.Script.Serialization;

namespace MedyaIndirici
{
    public enum PlatformType
    {
        Unknown,
        YouTube,
        Instagram,
        X,
        TikTok,
        Other
    }

    public class VideoInfo
    {
        public string Title { get; set; }
        public string Uploader { get; set; }
        public string Duration { get; set; }
        public string ThumbnailUrl { get; set; }
        public bool IsPlaylist { get; set; }
        public int EntryCount { get; set; }
        public PlatformType Platform { get; set; }
    }

    public class DownloadProgress
    {
        public double Percent { get; set; }
        public string Speed { get; set; }
        public string Eta { get; set; }
        public string TotalSize { get; set; }
    }

    public class DownloaderService
    {
        private Process _currentProcess;
        private readonly object _lock = new object();
        private bool _wasCancelled = false;

        public bool WasCancelled
        {
            get { lock (_lock) { return _wasCancelled; } }
        }

        public static string AppDirectory
        {
            get
            {
                try
                {
                    string loc = Assembly.GetExecutingAssembly().Location;
                    if (!string.IsNullOrEmpty(loc))
                        return Path.GetDirectoryName(loc);
                }
                catch { }
                return AppDomain.CurrentDomain.BaseDirectory;
            }
        }

        private static string _cachedDataDir;

        public static string DataDirectory
        {
            get
            {
                if (!string.IsNullOrEmpty(_cachedDataDir)) return _cachedDataDir;
                string appDir = AppDirectory;
                if (IsDirectoryWritable(appDir))
                {
                    _cachedDataDir = appDir;
                    return _cachedDataDir;
                }
                string fallback = Path.Combine(
                    Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                    "MedyaIndirici"
                );
                try { Directory.CreateDirectory(fallback); } catch { }
                _cachedDataDir = fallback;
                return _cachedDataDir;
            }
        }

        public static string BinDirectory
        {
            get { return Path.Combine(DataDirectory, "bin"); }
        }

        private static bool IsDirectoryWritable(string dir)
        {
            try
            {
                if (string.IsNullOrWhiteSpace(dir) || !Directory.Exists(dir)) return false;
                string probe = Path.Combine(dir, ".write-test-" + Guid.NewGuid().ToString("N") + ".tmp");
                File.WriteAllText(probe, "ok");
                File.Delete(probe);
                return true;
            }
            catch { return false; }
        }

        public static PlatformType DetectPlatform(string url)
        {
            if (string.IsNullOrWhiteSpace(url)) return PlatformType.Unknown;
            string u = url.Trim().ToLowerInvariant();
            if (!u.StartsWith("http://") && !u.StartsWith("https://"))
            {
                if (u.Contains("youtube.com") || u.Contains("youtu.be") ||
                    u.Contains("instagram.com") || u.Contains("instagr.am") ||
                    u.Contains("twitter.com") || u.Contains("x.com") ||
                    u.Contains("tiktok.com"))
                {
                    u = "https://" + u;
                }
                else
                {
                    return PlatformType.Unknown;
                }
            }

            try
            {
                var uri = new Uri(u);
                string host = uri.Host.ToLowerInvariant();
                if (host.StartsWith("www.")) host = host.Substring(4);
                if (host.StartsWith("m.")) host = host.Substring(2);

                if (host == "youtu.be" || host.EndsWith("youtube.com") || host.EndsWith("youtube-nocookie.com"))
                    return PlatformType.YouTube;

                if (host.EndsWith("instagram.com") || host.EndsWith("instagr.am"))
                    return PlatformType.Instagram;

                if (host == "x.com" || host.EndsWith(".x.com") || host == "twitter.com" || host.EndsWith(".twitter.com") || host == "t.co" || host.EndsWith("vxtwitter.com") || host.EndsWith("fxtwitter.com"))
                    return PlatformType.X;

                if (host.EndsWith("tiktok.com") || host.EndsWith("tiktokv.com"))
                    return PlatformType.TikTok;

                return PlatformType.Other;
            }
            catch
            {
                return PlatformType.Unknown;
            }
        }

        public static string GetPlatformDisplayName(PlatformType platform)
        {
            switch (platform)
            {
                case PlatformType.YouTube: return "YouTube";
                case PlatformType.Instagram: return "Instagram";
                case PlatformType.X: return "X (Twitter)";
                case PlatformType.TikTok: return "TikTok";
                case PlatformType.Other: return "Web / Diğer";
                default: return "Bilinmiyor";
            }
        }

        public static string GetPlatformFolderName(PlatformType platform)
        {
            switch (platform)
            {
                case PlatformType.YouTube: return "YouTube";
                case PlatformType.Instagram: return "Instagram";
                case PlatformType.X: return "X";
                case PlatformType.TikTok: return "TikTok";
                default: return "Diger";
            }
        }

        public static string FindYtDlpPath()
        {
            string appLocal = Path.Combine(AppDirectory, "bin", "yt-dlp.exe");
            if (File.Exists(appLocal)) return appLocal;

            string dataLocal = Path.Combine(BinDirectory, "yt-dlp.exe");
            if (File.Exists(dataLocal)) return dataLocal;

            string root = Path.Combine(AppDirectory, "yt-dlp.exe");
            if (File.Exists(root)) return root;

            return FindInPath("yt-dlp.exe");
        }

        public static string FindFfmpegPath()
        {
            string appLocal = Path.Combine(AppDirectory, "bin", "ffmpeg.exe");
            if (File.Exists(appLocal)) return appLocal;

            string dataLocal = Path.Combine(BinDirectory, "ffmpeg.exe");
            if (File.Exists(dataLocal)) return dataLocal;

            string root = Path.Combine(AppDirectory, "ffmpeg.exe");
            if (File.Exists(root)) return root;

            return FindInPath("ffmpeg.exe");
        }

        public static bool AreToolsReady()
        {
            return !string.IsNullOrEmpty(FindYtDlpPath()) && !string.IsNullOrEmpty(FindFfmpegPath());
        }

        private static string FindInPath(string exeName)
        {
            string pathEnv = Environment.GetEnvironmentVariable("PATH") ?? "";
            foreach (string dir in pathEnv.Split(Path.PathSeparator))
            {
                if (string.IsNullOrWhiteSpace(dir)) continue;
                try
                {
                    string candidate = Path.Combine(dir.Trim(), exeName);
                    if (File.Exists(candidate)) return candidate;
                }
                catch { }
            }
            return null;
        }

        private static void AppendCookieArgs(List<string> args, AppSettings s)
        {
            if (s == null || string.IsNullOrWhiteSpace(s.BrowserCookies) || s.BrowserCookies == "none")
                return;

            if (s.BrowserCookies == "file")
            {
                if (!string.IsNullOrWhiteSpace(s.CookiesFilePath) && File.Exists(s.CookiesFilePath))
                {
                    args.Add(string.Format("--cookies \"{0}\"", s.CookiesFilePath));
                }
            }
            else
            {
                args.Add(string.Format("--cookies-from-browser {0}", s.BrowserCookies));
            }
        }

        public static string NormalizeUrl(string url)
        {
            if (string.IsNullOrWhiteSpace(url)) return "";
            string u = url.Trim();
            if (!u.StartsWith("http://", StringComparison.OrdinalIgnoreCase) &&
                !u.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
            {
                u = "https://" + u;
            }
            return u;
        }

        public static string TranslateFriendlyError(string rawError)
        {
            if (string.IsNullOrWhiteSpace(rawError)) return "İçerik bilgisi alınamadı.";
            string lower = rawError.ToLowerInvariant();
            if (lower.Contains("empty media response") || lower.Contains("login required") || lower.Contains("sign in to confirm") || lower.Contains("requested content is not available"))
                return "Bu içerik oturum/çerez gerektiriyor. Ayarlar → Tarayıcı Çerezleri bölümünden tarayıcınızı seçin.";
            if (lower.Contains("no video could be found") || lower.Contains("there is no video in this post"))
                return "Bu gönderide indirilebilir video bulunamadı.";
            if (lower.Contains("video unavailable") || lower.Contains("private video") || lower.Contains("has been removed"))
                return "Video gizli, silinmiş veya kullanılamıyor.";
            if (lower.Contains("http error 429") || lower.Contains("rate-limit"))
                return "Platform geçici olarak hız sınırı (rate-limit) uyguladı. Biraz bekleyip tekrar deneyin.";
            if (lower.Contains("could not copy") && lower.Contains("cookie"))
                return "Tarayıcı çerezleri okunamadı. İlgili tarayıcıyı kapatıp tekrar deneyin veya Firefox/cookies.txt kullanın.";
            string firstLine = rawError.Split(new[] { '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries)[0].Trim();
            return firstLine.Length > 140 ? firstLine.Substring(0, 140) + "..." : firstLine;
        }

        public Task<VideoInfo> FetchVideoInfoAsync(string url, AppSettings settings)
        {
            return Task.Run(() =>
            {
                string ytDlp = FindYtDlpPath();
                if (string.IsNullOrEmpty(ytDlp))
                    throw new FileNotFoundException("yt-dlp.exe bulunamadı.");

                string cleanUrl = NormalizeUrl(url);
                PlatformType platform = DetectPlatform(cleanUrl);
                var args = new List<string>();
                args.Add("--dump-single-json");
                args.Add("--no-warnings");
                if (platform == PlatformType.YouTube)
                {
                    if (settings.DownloadPlaylist) args.Add("--flat-playlist");
                    else args.Add("--no-playlist");
                }
                AppendCookieArgs(args, settings);
                args.Add(string.Format("\"{0}\"", cleanUrl.Replace("\"", "")));

                var psi = new ProcessStartInfo
                {
                    FileName = ytDlp,
                    Arguments = string.Join(" ", args),
                    UseShellExecute = false,
                    RedirectStandardOutput = true,
                    RedirectStandardError = true,
                    CreateNoWindow = true,
                    StandardOutputEncoding = Encoding.UTF8,
                    StandardErrorEncoding = Encoding.UTF8
                };

                var outSb = new StringBuilder();
                var errSb = new StringBuilder();
                int exitCode;
                using (var proc = new Process { StartInfo = psi })
                {
                    proc.OutputDataReceived += (s, e) => { if (e.Data != null) outSb.AppendLine(e.Data); };
                    proc.ErrorDataReceived += (s, e) => { if (e.Data != null) errSb.AppendLine(e.Data); };
                    proc.Start();
                    proc.BeginOutputReadLine();
                    proc.BeginErrorReadLine();
                    bool finished = proc.WaitForExit(35000);
                    if (!finished)
                    {
                        try { KillProcessTree(proc.Id); } catch { }
                        throw new TimeoutException("İçerik bilgisi alma zaman aşımına uğradı.");
                    }
                    proc.WaitForExit();
                    exitCode = proc.ExitCode;
                }

                string output = outSb.ToString().Trim();
                string error = errSb.ToString().Trim();
                if (exitCode != 0 || string.IsNullOrWhiteSpace(output))
                {
                    throw new Exception(string.IsNullOrWhiteSpace(error) ? "İçerik bilgisi alınamadı." : error);
                }

                var serializer = new JavaScriptSerializer();
                serializer.MaxJsonLength = int.MaxValue;
                var dict = serializer.Deserialize<Dictionary<string, object>>(output);

                var info = new VideoInfo
                {
                    Title = GetDictString(dict, "title", GetDictString(dict, "fulltitle", GetDictString(dict, "description", "Medya"))),
                    Uploader = GetDictString(dict, "uploader", GetDictString(dict, "uploader_id", GetDictString(dict, "channel", "Bilinmeyen Hesap"))),
                    Duration = GetDictString(dict, "duration_string", "-"),
                    ThumbnailUrl = GetDictString(dict, "thumbnail", null),
                    Platform = platform
                };

                if (info.Title.Length > 140)
                    info.Title = info.Title.Substring(0, 140).Trim() + "...";

                if (dict.ContainsKey("_type") && dict["_type"] != null && dict["_type"].ToString() == "playlist")
                {
                    info.IsPlaylist = true;
                    if (dict.ContainsKey("playlist_count") && dict["playlist_count"] != null)
                    {
                        int count;
                        if (int.TryParse(dict["playlist_count"].ToString(), out count))
                            info.EntryCount = count;
                    }
                    if (string.IsNullOrEmpty(info.ThumbnailUrl) && dict.ContainsKey("entries"))
                    {
                        var entries = dict["entries"] as System.Collections.ArrayList;
                        if (entries != null && entries.Count > 0)
                        {
                            var first = entries[0] as Dictionary<string, object>;
                            if (first != null)
                                info.ThumbnailUrl = GetDictString(first, "thumbnail", null);
                        }
                    }
                }

                return info;
            });
        }

        private static string GetDictString(Dictionary<string, object> dict, string key, string fallback)
        {
            if (dict != null && dict.ContainsKey(key) && dict[key] != null)
            {
                string val = dict[key].ToString();
                if (!string.IsNullOrWhiteSpace(val)) return val.Replace("\r", " ").Replace("\n", " ").Trim();
            }
            return fallback;
        }

        public Task<int> DownloadAsync(
            string url,
            AppSettings settings,
            PlatformType platform,
            out string targetFolder,
            Action<DownloadProgress> onProgress,
            Action<string> onLog)
        {
            string resolvedFolder = settings.GetTargetFolder(platform);
            targetFolder = resolvedFolder;

            return Task.Run(() =>
            {
                lock (_lock) { _wasCancelled = false; }

                string ytDlp = FindYtDlpPath();
                if (string.IsNullOrEmpty(ytDlp))
                {
                    if (onLog != null) onLog("HATA: yt-dlp.exe bulunamadı. Lütfen kurulumu tamamlayın.");
                    return -1;
                }

                if (!Directory.Exists(resolvedFolder))
                {
                    Directory.CreateDirectory(resolvedFolder);
                }

                string args = BuildArguments(url, settings, platform, resolvedFolder);
                if (onLog != null)
                {
                    onLog("Platform: " + GetPlatformDisplayName(platform));
                    onLog("Hedef klasör: " + resolvedFolder);
                    onLog("Komut: yt-dlp " + args);
                }

                var psi = new ProcessStartInfo
                {
                    FileName = ytDlp,
                    Arguments = args,
                    UseShellExecute = false,
                    RedirectStandardOutput = true,
                    RedirectStandardError = true,
                    CreateNoWindow = true,
                    StandardOutputEncoding = Encoding.UTF8,
                    StandardErrorEncoding = Encoding.UTF8
                };

                using (var proc = new Process { StartInfo = psi })
                {
                    lock (_lock) { _currentProcess = proc; }

                    proc.OutputDataReceived += (s, e) =>
                    {
                        if (string.IsNullOrEmpty(e.Data)) return;
                        if (e.Data.StartsWith("PROGRESS:"))
                        {
                            var prog = ParseProgress(e.Data.Substring("PROGRESS:".Length));
                            if (prog != null && onProgress != null) onProgress(prog);
                        }
                        else if (onLog != null)
                        {
                            onLog(e.Data);
                        }
                    };

                    proc.ErrorDataReceived += (s, e) =>
                    {
                        if (!string.IsNullOrEmpty(e.Data) && onLog != null)
                            onLog("[!] " + e.Data);
                    };

                    proc.Start();
                    proc.BeginOutputReadLine();
                    proc.BeginErrorReadLine();
                    proc.WaitForExit();

                    int exitCode = proc.ExitCode;
                    lock (_lock) { _currentProcess = null; }
                    return exitCode;
                }
            });
        }

        public void Cancel()
        {
            lock (_lock)
            {
                _wasCancelled = true;
                if (_currentProcess != null && !_currentProcess.HasExited)
                {
                    try { KillProcessTree(_currentProcess.Id); } catch { }
                }
            }
        }

        private static void KillProcessTree(int pid)
        {
            var psi = new ProcessStartInfo
            {
                FileName = "taskkill",
                Arguments = string.Format("/PID {0} /T /F", pid),
                UseShellExecute = false,
                CreateNoWindow = true
            };
            using (var p = Process.Start(psi))
            {
                if (p != null) p.WaitForExit(3000);
            }
        }

        private string BuildArguments(string url, AppSettings s, PlatformType platform, string targetFolder)
        {
            string cleanUrl = NormalizeUrl(url);
            var args = new List<string>();
            args.Add("--newline");
            args.Add("--progress");
            args.Add("--no-mtime");
            args.Add("--windows-filenames");
            args.Add("--retries 10 --fragment-retries 10 --concurrent-fragments 8");
            args.Add("--progress-template \"PROGRESS:%(progress._percent_str)s|%(progress._speed_str)s|%(progress._eta_str)s|%(progress._total_bytes_str)s\"");

            string ffmpegPath = FindFfmpegPath();
            if (!string.IsNullOrEmpty(ffmpegPath))
            {
                string ffDir = Path.GetDirectoryName(ffmpegPath).TrimEnd('\\', '/');
                args.Add(string.Format("--ffmpeg-location \"{0}\"", ffDir));
            }

            AppendCookieArgs(args, s);

            // YouTube için playlist tercihi; Instagram/X çoklu medya gönderilerinde engelleme yapma
            if (platform == PlatformType.YouTube && !s.DownloadPlaylist)
            {
                args.Add("--no-playlist");
            }
            else if (platform == PlatformType.TikTok && !s.DownloadPlaylist)
            {
                args.Add("--no-playlist");
            }

            string fileNamePattern = (platform == PlatformType.YouTube)
                ? "%(title).120s.%(ext)s"
                : "%(uploader,extractor_key)s - %(title).70s [%(id)s].%(ext)s";

            string outputTemplate = Path.Combine(targetFolder, fileNamePattern);
            args.Add(string.Format("-o \"{0}\"", outputTemplate));

            if (s.DownloadType == "audio")
            {
                args.Add("-x");
                args.Add(string.Format("--audio-format {0}", s.AudioFormat));
                string qVal = "0";
                if (s.AudioQuality == "320") qVal = "0";
                else if (s.AudioQuality == "192") qVal = "2";
                else if (s.AudioQuality == "128") qVal = "5";
                args.Add(string.Format("--audio-quality {0}", qVal));
            }
            else
            {
                if (s.VideoQuality == "best")
                {
                    args.Add("-f \"bv*+ba/b\"");
                }
                else
                {
                    // Instagram / X / TikTok için maksimum çözünürlük sınırı, uygun değilse en iyi tek dosya (b)
                    args.Add(string.Format("-f \"bv*[height<={0}]+ba/b[height<={0}]/b\"", s.VideoQuality));
                }
                args.Add(string.Format("--merge-output-format {0}", s.VideoFormat));
            }

            if (s.DownloadSubtitles)
            {
                args.Add("--write-subs --write-auto-subs --sub-langs \"tr,en\"");
            }

            args.Add(string.Format("\"{0}\"", cleanUrl.Replace("\"", "")));
            return string.Join(" ", args);
        }

        private DownloadProgress ParseProgress(string line)
        {
            try
            {
                string[] parts = line.Split('|');
                if (parts.Length < 4) return null;

                string pctStr = parts[0].Replace("%", "").Trim();
                double pct = 0;
                double.TryParse(pctStr, NumberStyles.Any, CultureInfo.InvariantCulture, out pct);

                string speed = parts[1].Trim();
                string eta = parts[2].Trim();
                string total = parts[3].Trim();

                return new DownloadProgress
                {
                    Percent = Math.Max(0, Math.Min(100, pct)),
                    Speed = (speed == "NA" || string.IsNullOrEmpty(speed)) ? "-" : speed,
                    Eta = (eta == "NA" || string.IsNullOrEmpty(eta)) ? "-" : eta,
                    TotalSize = (total == "NA" || string.IsNullOrEmpty(total)) ? "-" : total
                };
            }
            catch { return null; }
        }

        public Task<string> GetYtDlpVersionAsync()
        {
            return Task.Run(() =>
            {
                try
                {
                    string ytDlp = FindYtDlpPath();
                    if (string.IsNullOrEmpty(ytDlp)) return null;
                    var psi = new ProcessStartInfo
                    {
                        FileName = ytDlp,
                        Arguments = "--version",
                        UseShellExecute = false,
                        RedirectStandardOutput = true,
                        CreateNoWindow = true
                    };
                    using (var proc = Process.Start(psi))
                    {
                        string v = proc.StandardOutput.ReadToEnd().Trim();
                        proc.WaitForExit(5000);
                        return string.IsNullOrWhiteSpace(v) ? null : v;
                    }
                }
                catch { return null; }
            });
        }

        public Task<string> UpdateYtDlpAsync()
        {
            return Task.Run(() =>
            {
                string ytDlp = FindYtDlpPath();
                if (string.IsNullOrEmpty(ytDlp))
                    return "yt-dlp.exe bulunamadı.";

                var psi = new ProcessStartInfo
                {
                    FileName = ytDlp,
                    Arguments = "-U",
                    UseShellExecute = false,
                    RedirectStandardOutput = true,
                    RedirectStandardError = true,
                    CreateNoWindow = true,
                    StandardOutputEncoding = Encoding.UTF8,
                    StandardErrorEncoding = Encoding.UTF8
                };

                var outSb = new StringBuilder();
                var errSb = new StringBuilder();
                using (var proc = new Process { StartInfo = psi })
                {
                    proc.OutputDataReceived += (s, e) => { if (e.Data != null) outSb.AppendLine(e.Data); };
                    proc.ErrorDataReceived += (s, e) => { if (e.Data != null) errSb.AppendLine(e.Data); };
                    proc.Start();
                    proc.BeginOutputReadLine();
                    proc.BeginErrorReadLine();
                    bool finished = proc.WaitForExit(60000);
                    if (!finished)
                    {
                        try { KillProcessTree(proc.Id); } catch { }
                        return "Güncelleme zaman aşımına uğradı.";
                    }
                    proc.WaitForExit();
                    return (outSb.ToString() + "\n" + errSb.ToString()).Trim();
                }
            });
        }

        public Task<bool> InstallMissingToolsAsync(Action<string, double> onProgress, Action<string> onLog)
        {
            return Task.Run(() =>
            {
                ServicePointManager.SecurityProtocol = (SecurityProtocolType)3072 | SecurityProtocolType.Tls12;
                Directory.CreateDirectory(BinDirectory);

                string ytDlpUrl = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp.exe";
                string ffmpegZipUrl = "https://www.gyan.dev/ffmpeg/builds/ffmpeg-release-essentials.zip";

                if (string.IsNullOrEmpty(FindYtDlpPath()))
                {
                    string target = Path.Combine(BinDirectory, "yt-dlp.exe");
                    string tmp = target + ".download";
                    try
                    {
                        if (onLog != null) onLog("yt-dlp.exe indiriliyor...");
                        DownloadFileWithProgress(ytDlpUrl, tmp, (pct, statusText) =>
                        {
                            if (onProgress != null) onProgress("yt-dlp indiriliyor... " + statusText, pct);
                        });
                        if (File.Exists(target)) File.Delete(target);
                        File.Move(tmp, target);
                        if (onLog != null) onLog("✓ yt-dlp.exe kuruldu.");
                    }
                    finally
                    {
                        if (File.Exists(tmp)) { try { File.Delete(tmp); } catch { } }
                    }
                }

                if (string.IsNullOrEmpty(FindFfmpegPath()))
                {
                    string target = Path.Combine(BinDirectory, "ffmpeg.exe");
                    string zipTmp = Path.Combine(Path.GetTempPath(), "medyaindirici-ffmpeg-" + Guid.NewGuid().ToString("N") + ".zip");
                    try
                    {
                        if (onLog != null) onLog("ffmpeg paketi indiriliyor...");
                        try
                        {
                            DownloadFileWithProgress(ffmpegZipUrl, zipTmp, (pct, statusText) =>
                            {
                                if (onProgress != null) onProgress("ffmpeg indiriliyor... " + statusText, pct * 0.88);
                            });
                        }
                        catch (Exception ex1)
                        {
                            if (onLog != null) onLog("[i] Birincil kaynak başarısız (" + ex1.Message + "), yedek kaynak deneniyor...");
                            string fallbackUrl = "https://github.com/BtbN/FFmpeg-Builds/releases/download/latest/ffmpeg-master-latest-win64-gpl.zip";
                            DownloadFileWithProgress(fallbackUrl, zipTmp, (pct, statusText) =>
                            {
                                if (onProgress != null) onProgress("ffmpeg indiriliyor (yedek)... " + statusText, pct * 0.88);
                            });
                        }

                        if (onProgress != null) onProgress("ffmpeg.exe arşivden çıkarılıyor...", 92);
                        if (onLog != null) onLog("ffmpeg.exe arşivden çıkarılıyor...");

                        bool found = false;
                        using (ZipArchive archive = ZipFile.OpenRead(zipTmp))
                        {
                            foreach (ZipArchiveEntry entry in archive.Entries)
                            {
                                if (string.Equals(entry.Name, "ffmpeg.exe", StringComparison.OrdinalIgnoreCase))
                                {
                                    entry.ExtractToFile(target, true);
                                    found = true;
                                    break;
                                }
                            }
                        }

                        if (!found)
                            throw new FileNotFoundException("İndirilen arşiv içinde ffmpeg.exe bulunamadı.");

                        if (onLog != null) onLog("✓ ffmpeg.exe kuruldu.");
                    }
                    finally
                    {
                        if (File.Exists(zipTmp)) { try { File.Delete(zipTmp); } catch { } }
                    }
                }

                if (onProgress != null) onProgress("Tüm bileşenler hazır!", 100);
                return AreToolsReady();
            });
        }

        private static void DownloadFileWithProgress(string url, string destinationPath, Action<double, string> onProgress)
        {
            var req = (HttpWebRequest)WebRequest.Create(url);
            req.UserAgent = "MedyaIndirici/1.0";
            req.AllowAutoRedirect = true;
            req.Timeout = 30000;
            req.ReadWriteTimeout = 30000;

            using (var resp = (HttpWebResponse)req.GetResponse())
            using (var input = resp.GetResponseStream())
            using (var output = new FileStream(destinationPath, FileMode.Create, FileAccess.Write, FileShare.None))
            {
                long total = resp.ContentLength;
                byte[] buffer = new byte[81920];
                long readTotal = 0;
                int read;
                DateTime lastReport = DateTime.MinValue;

                while ((read = input.Read(buffer, 0, buffer.Length)) > 0)
                {
                    output.Write(buffer, 0, read);
                    readTotal += read;

                    if ((DateTime.UtcNow - lastReport).TotalMilliseconds >= 120)
                    {
                        lastReport = DateTime.UtcNow;
                        if (total > 0)
                        {
                            double pct = Math.Min(100.0, (readTotal * 100.0) / total);
                            string text = string.Format("%{0:0} ({1:0.0} / {2:0.0} MB)", pct, readTotal / 1048576.0, total / 1048576.0);
                            if (onProgress != null) onProgress(pct, text);
                        }
                        else
                        {
                            string text = string.Format("({0:0.0} MB)", readTotal / 1048576.0);
                            if (onProgress != null) onProgress(50.0, text);
                        }
                    }
                }
            }
        }
    }
}
