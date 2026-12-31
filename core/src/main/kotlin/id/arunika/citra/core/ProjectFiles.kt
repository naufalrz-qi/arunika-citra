package id.arunika.citra.core

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private const val MAIN = "project.json"
private const val BACKUP = "project.backup.json"
private const val FONTS = "fonts"

/** Hasil membuka satu folder proyek. */
sealed interface Opened {
    /** [fromBackup]: project.json tidak bisa dibaca, jadi ini versi sebelumnya, terakhir diubah pada [Project.updatedAt]. */
    data class Ready(val project: Project, val fromBackup: Boolean) : Opened
    data class Newer(val id: String, val name: String?) : Opened
    data class Damaged(val id: String, val cause: Exception) : Opened
}

/**
 * Dari [held], uri yang tidak dipakai proyek mana pun, jadi izinnya boleh dilepas.
 * Selama ada proyek yang tidak terbaca, tidak ada yang dilepas, karena isi proyek itu tidak diketahui.
 */
fun unusedUris(held: List<String>, all: List<Opened>): List<String> {
    if (all.any { it !is Opened.Ready }) return emptyList()
    return held - all.filterIsInstance<Opened.Ready>().flatMap { r -> r.project.media.map { it.uri } }.toSet()
}

/** Satu folder per proyek di [root]. Semua fungsinya membaca atau menulis disk, jadi dipanggil di luar thread tampilan. */
class ProjectFiles(private val root: File) {
    fun folder(id: String) = File(root, id)

    /** Folder yang gagal dibaca tidak dianggap kosong. Kalau dianggap kosong, izin semua file pengguna ikut dilepas. */
    fun all(): List<Opened> {
        val folders = root.listFiles { f -> f.isDirectory } ?: if (root.exists()) throw IOException("Can't list $root") else emptyArray()
        return folders.mapNotNull { open(it.name) }
    }

    /** Null kalau foldernya tidak berisi proyek. Tidak pernah mengubah file. */
    fun open(id: String): Opened? {
        var cause: Exception? = null
        for (name in listOf(MAIN, BACKUP)) {
            val file = File(folder(id), name)
            if (!file.exists()) continue
            try {
                return Opened.Ready(decodeProject(file.readText()).copy(id = id), fromBackup = name == BACKUP)
            } catch (e: NewerFormat) {
                return Opened.Newer(id, e.projectName)
            } catch (e: IllegalArgumentException) { cause = e } catch (e: IOException) { cause = e }
        }
        return cause?.let { Opened.Damaged(id, it) }
    }

    /** Di titik mana pun proses ini terputus, project.json dan cadangannya masing-masing tetap file yang utuh. */
    fun save(p: Project) {
        val main = File(folder(p.id).apply { mkdirs() }, MAIN)
        val text = encodeProject(p)
        val old = if (main.exists()) main.readText() else null
        // Hanya versi yang masih bisa dibuka yang menjadi cadangan. Kalau tidak, file rusak menimpa cadangan yang baik.
        val good = old != null && try { decodeProject(old); true } catch (e: IllegalArgumentException) { false }
        if (good) replace(File(main.parentFile, BACKUP), old)
        replace(main, text)
    }

    private fun replace(target: File, text: String) {
        val temp = File(target.path + ".tmp")
        try {
            FileOutputStream(temp).use { it.write(text.toByteArray()); it.fd.sync() }
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (e: IOException) {
            temp.delete()
            throw e
        }
    }

    /** Tempat menyimpan font baru. Mengembalikan path untuk [FontFile] beserta filenya. */
    fun newFont(projectId: String): Pair<String, File> {
        val path = "$FONTS/${newId()}"
        return path to File(folder(projectId), path).apply { parentFile!!.mkdirs() }
    }

    fun duplicate(from: String, copy: Project) {
        val fonts = File(folder(from), FONTS)
        if (fonts.exists()) fonts.copyRecursively(File(folder(copy.id), FONTS), overwrite = true)
        save(copy)
    }

    fun delete(id: String) {
        // Cadangan lebih dulu. Kalau terputus di tengah, proyeknya masih utuh atau sudah hilang, tidak muncul lagi dari cadangan.
        for (name in listOf(BACKUP, MAIN)) Files.deleteIfExists(File(folder(id), name).toPath())
        folder(id).deleteRecursively()
    }
}
