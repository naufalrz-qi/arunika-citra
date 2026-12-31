# Arunika Citra

Prototype editor video untuk Android. Tampilan dan logika editnya sudah bisa dicoba, tetapi **mesin videonya belum ada**: aplikasi ini belum membaca video asli dan belum membuat file hasil.

Nama dan ID aplikasinya masih sementara. Tampilannya berbahasa Inggris.

## Yang sudah bisa dicoba

- **Timeline**: split, trim, urutkan, kecepatan 25% sampai 400%, transisi, marker, layer bebas, dan snap
- **Keyframe** untuk posisi, ukuran, rotasi, opacity, volume, dan warna, dengan 5 kurva jadi dan grafik yang bisa digeser
- **Teks, shape, dan garis**, termasuk font TTF atau OTF milik sendiri, bold, italic, dan underline
- **Warna**: brightness, contrast, saturation, temperature, hue, HSL untuk 8 kelompok warna, adjustment layer, terapkan ke semua, serta salin dan tempel
- **Mask**: persegi, elips, garis pembagi, dan mask dari teks atau layer lain
- **Composition**: gabungkan beberapa klip atau layer jadi satu, lalu edit isinya di timeline sendiri
- **Ukuran kanvas** bebas dalam piksel atau rasio, dan bisa diganti di tengah jalan
- **Undo dan redo** 100 langkah
- **Engine test** di Settings: mesin video sungguhan (MediaCodec dan OpenGL ES) memutar dan meng-export adegan berat, lalu memeriksa hasilnya sendiri. Mesin ini belum dipakai editor

## Yang masih simulasi

| Bagian | Yang terjadi sekarang |
| --- | --- |
| Klip video dan musik | Klip contoh yang digambar aplikasi. Gambar dan font bisa diambil dari HP |
| Suara | Tidak diputar. Volume dan fade terlihat di gelombangnya |
| Proxy dan export | Hanya menampilkan kemajuan. Tidak ada file yang dibuat |
| Chroma key | Hanya bekerja di klip contoh Green screen |
| Penyimpanan proyek | Belum ada. Proyek kembali ke contoh saat aplikasi ditutup |

Aplikasi ini tidak meminta izin apa pun dan tidak memakai internet.

## Memasang di HP

Butuh Android 10 atau lebih baru. Unduh file APK dari halaman **Releases**, buka di HP, lalu izinkan pemasangan dari sumber ini kalau diminta.

## Membangun sendiri

Buka folder ini di Android Studio versi stabil terbaru, atau lewat terminal dengan JDK 17 atau lebih baru:

```
./gradlew :core:test :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

Test di `app` menjalankan aplikasi tanpa emulator, dan menyimpan tangkapan layarnya di `app/build/layar`.

- `core`: logika edit dalam Kotlin murni, tanpa Android
- `app`: layar, timeline, preview, dan panel dengan Jetpack Compose

## Membuat APK rilis

1. Buat kunci tanda tangan sekali saja. Perintah ini akan menanyakan password.

   ```
   keytool -genkeypair -keystore kunci-arunika-citra.jks -alias citra -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=Arunika Citra"
   ```

2. Salin `rahasia.contoh.properties` menjadi `rahasia.properties`, lalu isi password-nya.
3. Jalankan `./gradlew :app:assembleRelease`. Hasilnya ada di `app/build/outputs/apk/release`.

Simpan kunci dan password-nya di dua tempat. Kalau hilang, versi baru tidak bisa dipasang di atas versi lama. Keduanya tidak masuk Git.
