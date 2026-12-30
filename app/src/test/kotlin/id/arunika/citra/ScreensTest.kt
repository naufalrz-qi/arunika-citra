package id.arunika.citra

import org.junit.Test

class ScreensTest : Shots() {
    @Test fun daftar() { shot("01-proyek"); tap("Menu Reels pantai"); shot("02-menu") }
    @Test fun buat() { tap("Proyek baru"); shot("03-buat"); tap("Bebas"); shot("04-buat-bebas") }
    @Test fun pengaturan() { tap("Pengaturan"); shot("05-pengaturan") }
    @Test fun export() { app.open(app.projects[0]); app.go(Screen.EXPORT); shot("06-export") }
    @Test fun exportTertahan() { app.open(app.projects[2]); app.go(Screen.EXPORT); shot("07-export-tertahan") }
}
