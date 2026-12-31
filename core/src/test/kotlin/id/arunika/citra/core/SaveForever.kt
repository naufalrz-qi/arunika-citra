package id.arunika.citra.core

import java.io.File

/** Dijalankan sebagai proses sendiri oleh ProjectFilesTest, lalu dimatikan paksa di tengah penulisan. */
fun main(args: Array<String>) {
    val files = ProjectFiles(File(args[0]))
    var n = args[1].toInt()
    files.save(everything().copy(name = "${++n}"))
    println("mulai")
    while (true) files.save(everything().copy(name = "${++n}"))
}
