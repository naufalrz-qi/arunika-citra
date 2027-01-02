# Arunika Citra

Editor video untuk Android yang masih dikerjakan. Proyek tersimpan di HP, bisa berisi video, musik, gambar, teks, dan shape, dan bisa di-export ke galeri.

Nama aplikasinya masih sementara. Tampilannya berbahasa Inggris.

## Yang sudah bisa dicoba

- **Video dan musik dari HP**: arah rekaman, durasi, dan suaranya dibaca dari file, lalu gambar kecil dan gelombang suaranya muncul di timeline. File yang hilang ditandai dan bisa diganti
- **Preview** digambar GPU dengan video dan suara asli, dan gambarnya mengikuti jam suara. Video di atas 720p dibuatkan salinan 540p (proxy) di latar belakang supaya tetap lancar. Proxy bisa dihapus dari Settings
- **Timeline**: split, trim, urutkan, kecepatan 10% sampai 400%, marker, layer bebas, dan snap. Satu baris layer bisa berisi banyak klip. Klip bisa digeser antarbaris dan ke track utama, dan suara video bisa dipisah jadi layer sendiri. Editornya bisa dipakai tegak maupun landscape
- **Ketukan musik**: ketukan di klip musik dicari otomatis lalu ditandai. Klip yang digeser atau di-trim menempel ke tandanya, dan semua potongan di track utama bisa dipindah ke ketukan terdekat sekaligus
- **Lirik musik**: kata yang dinyanyikan didengarkan di HP, tanpa internet. Awal setiap baris diberi tanda, dan semua barisnya bisa dijadikan teks sekaligus. Lirik yang benar bisa ditempel, dan waktunya dicocokkan sendiri. Hanya untuk HP 64 bit
- **Pergantian scene**: potongan di dalam video dicari otomatis lalu ditandai, dan klipnya bisa dipotong di semua tanda sekaligus
- **Auto tracking**: objek di video ditandai dengan kotak, lalu dicari di setiap frame. Teks, gambar, shape, atau klip lain bisa menempel ke objeknya dan ikut membesar. Kalau objeknya hilang, pencariannya berhenti di sana dan bisa dilanjutkan
- **Transisi**: 33 jenis, dari dissolve dan wipe sampai zoom dengan motion blur, 3D flip, dan 3D cube. Arah, kekuatan, dan cepat lambatnya bisa diatur
- **Animasi masuk dan keluar**: 15 jenis untuk semua klip, dan 6 lagi khusus teks yang bergerak huruf demi huruf atau kata demi kata. Durasi, arah, dan cepat lambatnya bisa diatur
- **Miring 3D dan perspektif bebas**: klip, gambar, teks, dan shape bisa dimiringkan, atau keempat sudutnya ditarik di preview
- **Smooth motion**: gambar di antara dua frame dibuatkan dengan optical flow, untuk slow motion yang halus dan video 30 fps yang diputar di 60 fps
- **Keyframe** untuk posisi, ukuran, rotasi, opacity, volume, dan warna. Mengubah nilainya langsung membuat keyframe, dengan 5 kurva jadi dan grafik yang bisa digeser
- **Teks, shape, dan garis**, termasuk font TTF atau OTF milik sendiri, bold, italic, underline, bayangan, dan latar. Ada 14 preset teks lengkap dengan animasinya
- **Warna**: brightness, contrast, saturation, temperature, hue, HSL untuk 8 kelompok warna, adjustment layer, terapkan ke semua, serta salin dan tempel
- **Filter**: 18 jenis dengan kekuatan yang bisa diatur, dan Auto HD untuk membersihkan bintik dan menajamkan video
- **Efek**: 25 jenis dalam 6 kelompok, misalnya shake, glow, VHS, glitch, kaleidoscope, dan halftone, ditambah 11 preset gabungan
- **Mask**: persegi, elips, garis pembagi, dan mask dari teks atau layer lain
- **Chroma key** hijau dan biru, dengan toleransi dan kehalusan tepi
- **Composition**: gabungkan beberapa klip atau layer jadi satu, lalu edit isinya di timeline sendiri
- **Ukuran kanvas** bebas dalam piksel atau rasio, dan bisa diganti di tengah jalan
- **Undo dan redo** 100 langkah
- **Export** dari file asli ke 1080p 60 fps, 1080p 30 fps, 720p, seukuran kanvas, atau suara saja (M4A). Hasilnya ada di `Movies/Arunika Citra` atau `Music/Arunika Citra`. Tetap jalan saat aplikasi diminimalkan atau layar mati, dan bisa dibatalkan dari notifikasi
- **Simpan otomatis**: proyek tersimpan paling lambat 1 detik setelah diedit. Versi sebelumnya disimpan sebagai cadangan, dan dipakai kalau file utamanya rusak
- **Catatan kejadian** di Settings: waktu buka, simpan, export, dan error. Hanya keluar dari HP kalau dibagikan sendiri
- **Engine test** di Settings: mesin video yang sama dengan editor (MediaCodec dan OpenGL ES) memutar dan meng-export adegan berat, menggeser playhead, lalu memeriksa hasilnya sendiri, termasuk membandingkan gambar preview dengan hasil export

## Izin

Aplikasi ini tidak memakai internet, dan hanya bisa membaca file yang dipilih pengguna. Izin yang dipakai hanya untuk export: berjalan di latar belakang, menjaga prosesor tetap menyala saat layar mati, dan menampilkan notifikasi. Izin notifikasi ditanyakan saat export pertama dan boleh ditolak.

## Penyimpanan proyek

Setiap proyek adalah satu folder di penyimpanan aplikasi, berisi `project.json`, `project.backup.json`, dan font yang dipakai. Video, musik, dan gambar tidak disalin, jadi yang dihapus dari HP akan ditandai hilang. Gambar kecil, gelombang suara, dan proxy disimpan terpisah, dan dibuat lagi kalau terhapus. Menghapus aplikasi juga menghapus semua proyeknya.

## Memasang di HP

Butuh Android 10 atau lebih baru, dan ruang kosong sekitar 500 MB karena model pengenal lirik ikut di dalam APK. Unduh file APK dari halaman **Releases**, buka di HP, lalu izinkan pemasangan dari sumber ini kalau diminta.

## Membangun sendiri

Buka folder ini di Android Studio versi stabil terbaru, atau lewat terminal dengan JDK 17 atau lebih baru. NDK 28.2.13676358 dan CMake 3.22.1 juga dibutuhkan, dan bisa dipasang dari SDK Manager.

```
git submodule update --init
./gradlew :core:test :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

Test di `app` menjalankan aplikasi tanpa emulator, dan menyimpan tangkapan layarnya di `app/build/layar`.

- `core`: logika edit dan penyimpanan proyek dalam Kotlin murni, tanpa Android
- `app`: layar, timeline, preview, dan panel dengan Jetpack Compose
- `whisper`: [whisper.cpp](https://github.com/ggml-org/whisper.cpp) 1.9.6, dipakai untuk mendengarkan lirik

Model untuk lirik (190 MB) terlalu besar untuk GitHub. Unduh [ggml-small-q5_1.bin](https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small-q5_1.bin), lalu taruh di `app/src/main/assets`. Tanpa file ini, aplikasinya tetap bisa dibangun dan hanya lirik otomatis yang tidak jalan. SHA-256-nya:

```
ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb
```

whisper.cpp dan model Whisper dari OpenAI memakai lisensi MIT. Isinya ada di `app/src/main/assets/whisper-license.txt`.

## Membuat APK rilis

1. Buat kunci tanda tangan sekali saja. Perintah ini akan menanyakan password.

   ```
   keytool -genkeypair -keystore kunci-arunika-citra.jks -alias citra -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=Arunika Citra"
   ```

2. Salin `rahasia.contoh.properties` menjadi `rahasia.properties`, lalu isi password-nya.
3. Jalankan `./gradlew :app:assembleRelease`. Hasilnya ada di `app/build/outputs/apk/release`.

Simpan kunci dan password-nya di dua tempat. Kalau hilang, versi baru tidak bisa dipasang di atas versi lama. Keduanya tidak masuk Git.
