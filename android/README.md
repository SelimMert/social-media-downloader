# Medya İndirici (Android)

YouTube, Instagram, X (Twitter) ve TikTok videolarını / seslerini Android cihazlara indiren **Kotlin + Jetpack Compose + Material 3** uygulaması.

## Özellikler
- **Tek Uygulama:** YouTube, Instagram, X (Twitter), TikTok ve `yt-dlp` destekli diğer siteler
- **Paylaş Menüsü Desteği:** YouTube / Instagram / X / TikTok uygulamasında **Paylaş → Medya İndirici** seçince bağlantı otomatik dolar
- **Önizleme Kartı:** Kapak görseli, başlık, kanal ve süre bilgisi (`Bilgi Al`)
- **Otomatik Kaydedilen Ayarlar:** Format (`MP4`, `MKV`, `WEBM`, `MP3`, `M4A`, `OPUS`, `FLAC`), kalite (`En İyi` – `360p`), altyazı (`TR`, `EN`, `TR+EN`), oynatma listesi, kapak görseli gömme ve platforma göre klasörleme anında kaydedilir
- **Kalıcı Geçmiş İndirmeler:** `YT` / `IG` / `X` / `TT` / `WEB` rozetleri, dosya açma, paylaşma ve tekrar indirme
- **Android 7 – 15 Uyumlu:** Geçici çalışma alanı + `MediaStore.Downloads` sayesinde ekstra "Tüm Dosyalara Erişim" izni istemeden `Downloads/MedyaIndirici/` altına kaydeder
- **Giriş Gerektiren İçerikler:** Netscape formatında `cookies.txt` seçme desteği
- **Uygulama İçi Güncelleme:** Tek dokunuşla `yt-dlp` güncelleme

## Derleme (Build)
```bash
gradle assembleRelease
```
Çıktı APK dosyaları `app/build/outputs/apk/release/` klasöründe oluşturulur (`arm64-v8a`, `armeabi-v7a`, `x86_64` ve `universal`).
