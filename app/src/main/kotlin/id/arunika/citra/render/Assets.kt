package id.arunika.citra.render

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.ImageDecoder
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import id.arunika.citra.core.EditRejected
import id.arunika.citra.core.FontFile
import id.arunika.citra.core.Media
import id.arunika.citra.core.MediaType
import id.arunika.citra.core.newId
import java.io.File

data class BuiltInFont(val id: String, val label: String, val family: String)

/** Font bawaan Android, jadi APK tidak bertambah besar. */
val BUILT_IN_FONTS = listOf(
    BuiltInFont("sans", "Sans", "sans-serif"),
    BuiltInFont("tebal", "Heavy", "sans-serif-black"),
    BuiltInFont("ramping", "Condensed", "sans-serif-condensed"),
    BuiltInFont("serif", "Serif", "serif"),
    BuiltInFont("mesin", "Mono", "monospace"),
    BuiltInFont("santai", "Casual", "casual"),
    BuiltInFont("sambung", "Script", "cursive"),
)

/** Font ini sudah di ketebalan paling berat, jadi tidak bisa ditebalkan lagi. */
const val HEAVIEST_FONT = "tebal"

const val MAX_IMAGE_SIDE = 2048
/** Cukup untuk gambar kecil di daftar proyek. */
const val THUMB_SIDE = 256

/** Gambar dan font yang sudah dibaca. Hanya hidup selama aplikasi terbuka, dan dibaca lagi dari file aslinya setelah itu. */
class Assets {
    /** Kuncinya uri media. ID media bisa sama di dua proyek hasil duplikat yang gambarnya sudah berbeda. */
    val bitmaps = mutableStateMapOf<String, ImageBitmap>()
    /** Gambar kecil sepanjang video dan puncak suaranya, juga per uri. Hanya untuk proyek yang sedang dibuka. */
    val strips = mutableStateMapOf<String, ImageBitmap>()
    val waves = mutableStateMapOf<String, ByteArray>()
    /** Salinan 540p yang sudah jadi, per uri video aslinya. */
    val proxies = mutableStateMapOf<String, String>()
    private val typefaces = mutableStateMapOf<String, Typeface>()

    /** Berubah setiap kali ada gambar, font, atau proxy yang selesai dibaca, supaya preview digambar ulang. */
    val loaded: Any get() = listOf(bitmaps.toMap(), proxies.toMap(), typefaces.toMap())

    /** Salinan untuk export: tanpa proxy, dan tidak ikut berubah saat layar lain memuat gambar versi kecilnya. */
    fun originals(): Assets = Assets().also { it.bitmaps.putAll(bitmaps); it.typefaces.putAll(typefaces) }

    /** Font sendiri yang belum selesai dimuat, atau filenya hilang, sementara memakai font bawaan. */
    fun typeface(id: String): Typeface = typefaces[id]
        ?: BUILT_IN_FONTS.find { it.id == id }?.let { b -> Typeface.create(b.family, Typeface.NORMAL).also { typefaces[id] = it } }
        ?: Typeface.DEFAULT

    /** Dipanggil di luar thread tampilan. Foto besar diperkecil saat dibaca, supaya memori tidak habis. */
    fun loadImage(resolver: ContentResolver, uri: String, maxSide: Int): ImageBitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, Uri.parse(uri))) { d, info, _ ->
            val big = maxOf(info.size.width, info.size.height)
            if (big > maxSide) {
                val k = maxSide.toFloat() / big
                d.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1))
            }
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }.asImageBitmap()

    /** Gambar yang baru dipilih pengguna. */
    fun readImage(resolver: ContentResolver, uri: Uri): Pair<Media, ImageBitmap> {
        val name = displayName(resolver, uri)
        val bitmap = try {
            loadImage(resolver, uri.toString(), MAX_IMAGE_SIDE)
        } catch (e: Exception) {
            throw EditRejected("“$name” can't be read as an image. Choose a JPG, PNG, or WebP file.")
        } catch (e: OutOfMemoryError) {
            throw EditRejected("“$name” is too large for this phone's memory. Make the image smaller first.")
        }
        return Media(newId(), MediaType.IMAGE, name, uri.toString(), width = bitmap.width, height = bitmap.height) to bitmap
    }

    /** File yang baru dipilih pengguna. Yang tidak bisa dipakai ditolak lewat [EditRejected], dengan nama file dan alasannya. */
    fun read(context: Context, type: MediaType, uri: Uri): Picked =
        if (type == MediaType.IMAGE) readImage(context.contentResolver, uri).let { (m, image) -> Picked(m, image) } else readClip(context, type, uri)

    /** Meminta izin baca yang tetap berlaku setelah aplikasi ditutup dan HP dinyalakan ulang. False kalau aplikasi asalnya menolak. */
    fun keepAccess(resolver: ContentResolver, uri: Uri): Boolean = try {
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); true
    } catch (e: SecurityException) { false }

    /** Font disalin ke [file] di dalam folder proyek, jadi tetap ada walaupun file aslinya dipindah. */
    fun readFont(resolver: ContentResolver, uri: Uri, path: String, file: File): FontFile {
        val name = displayName(resolver, uri)
        val font = FontFile(newId(), name.substringBeforeLast('.'), path)
        try { resolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } } } catch (e: Exception) { file.delete() }
        if (!load(font.id, file)) {
            file.delete()
            throw EditRejected("“$name” can't be read as a font. Choose a TTF or OTF file.")
        }
        return font
    }

    /** False kalau filenya hilang atau rusak. */
    fun loadFont(font: FontFile, folder: File): Boolean = load(font.id, File(folder, font.path))

    private fun load(id: String, file: File): Boolean {
        val typeface = try { if (file.exists()) Typeface.Builder(file).build() else null } catch (e: Exception) { null }
        if (typeface != null) typefaces[id] = typeface
        return typeface != null
    }

    internal fun displayName(resolver: ContentResolver, uri: Uri): String = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (e: Exception) { null } ?: uri.lastPathSegment ?: "File"
}
