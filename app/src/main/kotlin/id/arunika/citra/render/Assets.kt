package id.arunika.citra.render

import android.content.ContentResolver
import android.content.Context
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

private const val MAX_IMAGE_SIDE = 2048

/** Gambar dan font yang sudah dibaca. Hanya hidup selama aplikasi terbuka. */
class Assets {
    val bitmaps = mutableStateMapOf<String, ImageBitmap>()
    private val typefaces = mutableStateMapOf<String, Typeface>()

    fun typeface(id: String): Typeface = typefaces.getOrPut(id) {
        BUILT_IN_FONTS.find { it.id == id }?.let { Typeface.create(it.family, Typeface.NORMAL) } ?: Typeface.DEFAULT
    }

    /** Dipanggil di luar thread tampilan. Foto besar diperkecil saat dibaca, supaya memori tidak habis. */
    fun readImage(resolver: ContentResolver, uri: Uri): Pair<Media, ImageBitmap> {
        val name = displayName(resolver, uri)
        val bitmap = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { d, info, _ ->
                val big = maxOf(info.size.width, info.size.height)
                if (big > MAX_IMAGE_SIDE) {
                    val k = MAX_IMAGE_SIDE.toFloat() / big
                    d.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1))
                }
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } catch (e: Exception) {
            throw EditRejected("“$name” can't be read as an image. Choose a JPG, PNG, or WebP file.")
        } catch (e: OutOfMemoryError) {
            throw EditRejected("“$name” is too large for this phone's memory. Make the image smaller first.")
        }
        return Media(newId(), MediaType.IMAGE, name, uri.toString(), width = bitmap.width, height = bitmap.height) to bitmap.asImageBitmap()
    }

    /** Font disalin ke penyimpanan aplikasi, jadi tetap ada walaupun file aslinya dipindah. */
    fun readFont(context: Context, uri: Uri): FontFile {
        val name = displayName(context.contentResolver, uri)
        val file = File(context.filesDir, "font/${newId()}").apply { parentFile!!.mkdirs() }
        val typeface = try {
            context.contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } }
            Typeface.Builder(file).build()
        } catch (e: Exception) { null }
        if (typeface == null) {
            file.delete()
            throw EditRejected("“$name” can't be read as a font. Choose a TTF or OTF file.")
        }
        val font = FontFile(newId(), name.substringBeforeLast('.'), file.path)
        typefaces[font.id] = typeface
        return font
    }

    private fun displayName(resolver: ContentResolver, uri: Uri): String = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (e: Exception) { null } ?: uri.lastPathSegment ?: "File"
}
