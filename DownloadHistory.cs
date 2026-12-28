using System;
using System.Collections.Generic;
using System.IO;
using System.Text;
using System.Web.Script.Serialization;

namespace MedyaIndirici
{
    public class HistoryItem
    {
        public string Title { get; set; }
        public string Url { get; set; }
        public string Platform { get; set; }     // "YouTube" | "Instagram" | "X" | "TikTok" | "Other"
        public string FormatLabel { get; set; }  // e.g. "MP4 • 1080p" or "MP3 • 192 kbps"
        public string FilePath { get; set; }
        public string FolderPath { get; set; }
        public string DateText { get; set; }     // e.g. "29.12 02:47"

        public string BadgeText
        {
            get
            {
                switch (Platform)
                {
                    case "YouTube": return "YT";
                    case "Instagram": return "IG";
                    case "X": return "X";
                    case "TikTok": return "TT";
                    default: return "WEB";
                }
            }
        }

        public string BadgeBgHex
        {
            get
            {
                switch (Platform)
                {
                    case "YouTube": return "#2B141D";
                    case "Instagram": return "#2B1626";
                    case "X": return "#1F2433";
                    case "TikTok": return "#10242A";
                    default: return "#211834";
                }
            }
        }

        public string BadgeFgHex
        {
            get
            {
                switch (Platform)
                {
                    case "YouTube": return "#FF8FA3";
                    case "Instagram": return "#F472B6";
                    case "X": return "#F1F5F9";
                    case "TikTok": return "#67E8F9";
                    default: return "#C4B5FD";
                }
            }
        }

        public string MetaText
        {
            get
            {
                if (!string.IsNullOrEmpty(FormatLabel) && !string.IsNullOrEmpty(DateText))
                    return FormatLabel + "  •  " + DateText;
                return FormatLabel ?? DateText ?? "";
            }
        }
    }

    public static class DownloadHistoryStore
    {
        private const int MaxEntries = 100;

        public static string HistoryFilePath
        {
            get { return Path.Combine(DownloaderService.DataDirectory, "history.json"); }
        }

        public static List<HistoryItem> Load()
        {
            try
            {
                if (File.Exists(HistoryFilePath))
                {
                    string json = File.ReadAllText(HistoryFilePath, Encoding.UTF8);
                    var serializer = new JavaScriptSerializer();
                    var list = serializer.Deserialize<List<HistoryItem>>(json);
                    if (list != null) return list;
                }
            }
            catch { }
            return new List<HistoryItem>();
        }

        public static void Save(List<HistoryItem> items)
        {
            try
            {
                string dir = Path.GetDirectoryName(HistoryFilePath);
                if (!string.IsNullOrEmpty(dir) && !Directory.Exists(dir))
                    Directory.CreateDirectory(dir);

                if (items.Count > MaxEntries)
                    items = items.GetRange(0, MaxEntries);

                var serializer = new JavaScriptSerializer();
                File.WriteAllText(HistoryFilePath, serializer.Serialize(items), Encoding.UTF8);
            }
            catch { }
        }
    }
}
