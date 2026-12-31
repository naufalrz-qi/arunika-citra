package id.arunika.citra

import id.arunika.citra.core.LayerType
import id.arunika.citra.core.PropGroup
import id.arunika.citra.core.SECOND
import id.arunika.citra.core.seconds
import org.junit.Test

class EditorShotsTest : Shots() {
    private fun reels(): EditorState { app.open(app.projects[0]); return app.editor!!.also { it.seek(seconds(2.5)) } }
    private fun EditorState.pick(name: String) = select(comp.all.first { it.name == name }.id)

    @Test fun kosong() { app.create(newProject("Baru", 1080, 1920, 30)); shot("10-kosong") }
    @Test fun editor() { reels(); shot("11-editor") }
    @Test fun klip() { val s = reels(); s.pick("Morning beach"); shot("12-klip") }
    @Test fun ukuran() { val s = reels(); s.pick("Beach morning"); s.panel = Panel.TRANSFORM; shot("13-ukuran") }
    @Test fun keyframe() { val s = reels(); s.seek(seconds(0.8)); s.pick("Beach morning"); s.keyGroup = PropGroup.POSITION; s.panel = Panel.KEYFRAME; shot("14-keyframe") }
    @Test fun warna() { val s = reels(); s.seek(6 * SECOND); s.pick("Warm"); s.panel = Panel.COLOR; shot("15-warna") }
    @Test fun impor() { val s = reels(); s.panel = Panel.IMPORT; shot("16-impor"); app.open(app.projects[2]); app.editor!!.panel = Panel.IMPORT; tap("Image"); shot("16c-impor-gambar") }
    @Test fun teks() { val s = reels(); s.seek(10 * SECOND); s.pick("Coffee first"); s.panel = Panel.TEXT; shot("17-teks") }
    @Test fun layer() { val s = reels(); s.panel = Panel.LAYERS; shot("18-layer") }
    @Test fun transisi() { val s = reels(); s.pick("Morning beach"); s.panel = Panel.TRANSITION; s.seek(5 * SECOND); shot("19-transisi") }
    @Test fun marker() { val s = reels(); s.markerId = s.comp.markers[0].id; s.panel = Panel.MARKER; s.seek(5 * SECOND); shot("20-marker") }
    @Test fun acara() { app.open(app.projects[2]); val s = app.editor!!; s.seek(6 * SECOND); s.pick("Concert close-up"); s.panel = Panel.MASK; shot("21-mask") }
    @Test fun hilang() { app.open(app.projects[2]); val s = app.editor!!; s.seek(14 * SECOND); s.pick("Opening speech"); s.panel = Panel.RELINK; shot("22-hilang") }
    @Test fun composition() {
        app.open(app.projects[1]); val s = app.editor!!; s.seek(3 * SECOND); s.select(s.comp.layers.first { it.type == LayerType.COMPOSITION }.id); shot("23-composition")
        s.open(s.selected!!.compositionId!!); s.seek(SECOND); shot("24-di-dalam")
    }
    @Test fun suara() { val s = reels(); s.pick("Morning acoustic"); s.panel = Panel.AUDIO; shot("25-suara") }
    @Test fun pilihBanyak() { val s = reels(); s.startMultiSelect(); s.pick("Morning beach"); s.pick("Coffee"); s.group(); shot("26-tolak") }
}
