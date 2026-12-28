# Unduhin

Aplikasi Android untuk mengunduh video dan musik dari tautan web: YouTube, TikTok, Instagram, Facebook, X/Twitter, Vimeo, SoundCloud, dan situs lain yang didukung [yt-dlp](https://github.com/yt-dlp/yt-dlp). Tempel satu atau beberapa URL, pilih format, lalu unduhan berjalan di latar belakang.

## Fitur

- Unduh video MP4: kualitas terbaik, 1080p, 720p, 480p, atau 360p.
- Unduh audio: MP3 terbaik, M4A terbaik, atau audio asli terbaik.
- Tempel beberapa tautan sekaligus (satu per baris atau bercampur di teks).
- Antrean berurutan dengan progres, perkiraan sisa waktu, dan log baris terakhir dari yt-dlp.
- Download berjalan di foreground service, tetap jalan saat layar mati.
- Hasil disimpan ke Movies/Unduhin untuk video dan Music/Unduhin untuk audio (Android 10+); folder Download/Unduhin untuk Android 7–9.
- Daftar riwayat selesai dengan aksi Buka, Bagikan, dan Hapus.
- Opsi unduh seluruh playlist (matikan untuk hanya mengambil satu video).
- Impor `cookies.txt` format Netscape untuk konten yang meminta login atau usia.
- Pembaruan yt-dlp langsung dari menu toolbar (Butuh internet saat menjalankan).
- Antarmuka gelap, Bahasa Indonesia, tanpa iklan dan tanpa pelacakan.

## Cara pakai

1. Pasang APK.
2. Buka aplikasi dan tunggu baris status menunjukkan `Mesin siap · yt-dlp ...`.
3. Tempel URL ke kotak teks, atau tekan **Tempel**.
4. Pilih format di daftar **Format**.
5. Biarkan **Unduh semua item playlist** mati bila hanya menginginkan satu video.
6. Tekan **Unduh sekarang**.
7. Pantau bagian **Antrean**. Setelah selesai, buka bagian **Selesai** untuk membuka, membagikan, atau menghapus berkas.

Unduhan berjalan di latar belakang. Notifikasi progres muncul bila izin notifikasi diberikan. Menekan **Batal** pada item yang berjalan akan menghentikan proses dan menghapus berkas sementara.

## Format dan lokasi berkas

| Format | Hasil |
| --- | --- |
| Video terbaik (MP4) | video + audio terbaik, digabung ke MP4 |
| Video 1080p / 720p / 480p / 360p | batas tinggi video, digabung ke MP4 |
| Audio MP3 terbaik | audio dikonversi ke MP3 (memakai FFmpeg bawaan) |
| Audio M4A terbaik | audio M4A atau dikonversi ke M4A |
| Audio asli terbaik | audio tanpa konversi ulang, ekstensi asli |

Android 10 ke atas:

- Video: `Movies/Unduhin`
- Audio: `Music/Unduhin`

Android 7–9:

- Video dan audio: `Download/Unduhin`

Berkas sementara disimpan di penyimpanan internal aplikasi (`pending/`) dan dihapus setelah ekspor atau gagal.

## Cookies (opsional)

Sebagian konten memerlukan sesi login. Ekspor cookies browser ke format Netscape `cookies.txt`, lalu tekan **Pilih cookies.txt**. Cookies disalin ke penyimpanan internal aplikasi. Tekan **Hapus** untuk menghapusnya. Aplikasi tidak mengunggah cookies ke server lain; cookies hanya dibaca yt-dlp saat mengunduh.

## Batasan yang perlu diketahui

- Aplikasi memerlukan koneksi internet untuk mengunduh dan memperbarui yt-dlp.
- Konten berbayar, ber-DRM, atau yang membatasi unduhan di sisi server tidak dapat diunduh.
- Situs dapat mengubah perlindungannya kapan saja. Perbarui yt-dlp lewat menu toolbar bila suatu situs tiba-tiba gagal.
- Unduhan privat, usia, atau region tertentu bisa memerlukan cookies.
- Unduhan playlist dan kualitas tertentu bergantung pada apa yang disediakan sumber untuk akun/IP tersebut.
- Hanya satu proses unduhan yang berjalan pada satu waktu; antrean berjalan berurutan.

## Build

Prasyarat:

- JDK 17 (Temurin/OpenJDK)
- Android SDK Platform 34 dan Build Tools yang cocok
- Koneksi internet untuk mengunduh Gradle dan dependensi

Perintah:

```bash
./gradlew assembleRelease
```

Release build memakai:

- R8 code shrinking dan optimisasi
- resource shrinking
- hanya ABI `arm64-v8a` (ponsel Android 64-bit modern)
- kompresi native library (`useLegacyPackaging`)

APK dihasilkan di `app/build/outputs/apk/release/app-release.apk`.

Build release lokal memerlukan `keystore.properties` di root repo:

```properties
storeFile=release.p12
storeType=PKCS12
storePassword=ganti-dengan-sandi
keyAlias=unduhin
keyPassword=ganti-dengan-sandi
```

Lalu:

```bash
./gradlew assembleRelease
```

Ketika `keystore.properties` ada, build release otomatis ditandatangani. Tanpa berkas itu, release berstatus unsigned dan tidak bisa dipasang.

## Optimasi

- R8 code shrinking dan resource shrinking aktif pada build release.
- Hanya ABI `arm64-v8a` yang dikemas.
- Native library dikompresi dengan `useLegacyPackaging`.
- Riwayat dibatasi 300 entri agar konsumsi memori dan berkas JSON tetap terbatas.
- File sementara dihapus di latar belakang, bukan di main thread.
- Salinan media memakai buffer 128 KiB.

## GitHub Actions

Workflow ada di `.github/workflows/android.yml`.

- Push ke `main` atau `master`, atau menu **Run workflow**, akan membangun APK release bertanda tangan dan mengunggahnya sebagai artifact `unduhin-release` di tab **Actions**.
- Tag yang diawali `v` (contoh `v1.0.1`) akan membangun release bertanda tangan dan membuat GitHub Release berisi APK.

Untuk rilis bertanda tangan, tambahkan Secrets repo:

| Secret | Isi |
| --- | --- |
| `KEYSTORE_BASE64` | isi keystore base64 satu baris |
| `KEYSTORE_PASSWORD` | sandi keystore |
| `KEY_ALIAS` | alias kunci |
| `KEY_PASSWORD` | sandi kunci |

Membuat keystore dan mengubahnya ke base64:

```bash
keytool -genkeypair -v -storetype PKCS12 -keystore release.p12 -alias unduhin \
  -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 release.p12 > keystore.b64
```

Jangan pernah meng-commit `release.p12` atau `keystore.properties`; keduanya sudah ada di `.gitignore`.

## Struktur proyek

```
app/src/main/java/com/jax/unduhin/
  MainActivity.kt        antarmuka dan alur pembuatan tugas
  DownloadService.kt     foreground service dan antrean unduhan
  DownloadStore.kt       state antrean, riwayat, dan persistensi JSON
  Engine.kt              inisialisasi/pembaruan yt-dlp dan FFmpeg
  MediaExporter.kt       ekspor ke MediaStore atau penyimpanan lama
  DownloadFormat.kt      pilihan format dan argumen yt-dlp
  QueueAdapter.kt        daftar antrean
  HistoryAdapter.kt      daftar riwayat
  Models.kt              model data
  Formatting.kt          format ukuran/ETA
  UnduhinApp.kt          Application
```

## Lisensi

GPL-3.0. Lihat `LICENSE`. Aplikasi memakai [youtubedl-android](https://github.com/yausername/youtubedl-android) yang berlisensi GPL-3.0.

Unduh dan gunakan hanya untuk konten yang Anda berhak unduh, serta patuhi ketentuan layanan situs dan hukum yang berlaku.
