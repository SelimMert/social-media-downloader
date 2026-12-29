# Medya İndirici

**YouTube, Instagram, X (Twitter) ve TikTok** için modern, yüksek DPI uyumlu, koyu temalı Windows masaüstü video ve ses indirme uygulaması.

## Özellikler

- **4 Platform Tek Uygulamada:** Linki yapıştırdığınız anda **YouTube**, **Instagram**, **X / Twitter** ve **TikTok** otomatik algılanır (ayrıca `yt-dlp`'nin desteklediği diğer sitelerle de çalışır).
- **Otomatik Gereklilik Kurulumu:** İlk açılışta `yt-dlp.exe` ve `ffmpeg.exe` eksikse uygulama içinden ilerleme çubuğuyla otomatik indirip kurar (ek kurulum gerekmez).
- **Kalıcı Ayarlar:** İndirme türü (`Video` / `Sadece Ses`), kalite (`En İyi`, `4K`, `2K`, `1080p`, `720p`, `480p`, `360p` veya `320/192/128 kbps`), format (`MP4`, `MKV`, `WebM`, `MP3`, `M4A`, `WAV`, `OPUS`), indirme klasörü ve pencere boyutu değiştirildiği anda otomatik kaydedilir.
- **Platforma Göre Alt Klasörleme:** İndirilen dosyaları otomatik olarak `YouTube\`, `Instagram\`, `X\` ve `TikTok\` klasörlerine ayırır.
- **Tarayıcı Çerezleri (Cookies) Desteği:** Oturum gerektiren Instagram, X veya yaş sınırlı YouTube içerikleri için Chrome, Edge, Firefox, Brave, Opera veya `cookies.txt` desteği.
- **Geçmiş İndirmeler:** Tamamlanan indirmeler `history.json` içinde saklanır; tek tıkla dosyayı seçili açabilir, linki tekrar yükleyebilir veya kaydı silebilirsiniz.
- **Modern WPF Arayüz:** Yüksek DPI (`PerMonitorV2`) vektör tasarım, Windows 10/11 koyu başlık çubuğu ve tam ekran / yarım ekran uyumlu esnek düzen.

## İndirme ve Kullanım

1. [Releases](https://github.com/SelimMert/social-media-downloader/releases/latest) sayfasından **`MedyaIndirici.exe`** dosyasını indirin.
2. Dosyayı çalıştırın. İlk açılışta `yt-dlp.exe` ve `ffmpeg.exe` otomatik olarak kurulur.
3. Video veya gönderi linkini yapıştırıp **İndirmeyi Başlat** butonuna tıklayın.

> **Not:** Uygulama kod imzalama sertifikası içermediği için Windows SmartScreen ilk açılışta *"Ek bilgi → Yine de çalıştır"* uyarısı gösterebilir.


# Uygulama İçi Görseller
<img width="1127" height="835" alt="image" src="https://github.com/user-attachments/assets/95f17eb4-bdff-4d05-ad44-a96e8691789a" />
------------------------------
------------------------------
<img width="1128" height="836" alt="image" src="https://github.com/user-attachments/assets/fe4630d6-3c3a-49a8-a2db-7f8dc9f9f3db" />

## Android Sürümü (`android/`)

Aynı tasarım ve özelliklerle native **Kotlin + Jetpack Compose + Material 3** Android uygulaması [`android/`](./android) klasöründe yer alır:

- YouTube, Instagram, X (Twitter) ve TikTok **Paylaş → Medya İndirici** desteği
- Yerleşik `yt-dlp` + `FFmpeg` (`youtubedl-android 0.18.1`), uygulama içi güncelleme
- `MediaStore.Downloads` ile Android 7–15 uyumlu kayıt (`Downloads/MedyaIndirici/<Platform>/`)
- Kalıcı ayarlar, Geçmiş İndirmeler, altyazı, oynatma listesi ve `cookies.txt` desteği
- GitHub Actions (`.github/workflows/build-android.yml`) ile otomatik APK derleme
