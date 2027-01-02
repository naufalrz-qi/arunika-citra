# Menjaga nomor baris di laporan crash agar bisa dilacak.
-keepattributes SourceFile,LineNumberTable
# Kodenya terbuka, jadi nama kelas dibiarkan supaya laporan dari HP langsung terbaca.
-dontobfuscate
# Hanya dipanggil dari lyrics.cpp.
-keepclassmembers class id.arunika.citra.engine.Whisper { void step(int); }
