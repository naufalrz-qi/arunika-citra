package id.arunika.citra.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class LyricsTest {
    /** Hasil pengenal kata untuk baris yang mulai di detik tertentu. Setiap kata 0,3 detik, dan tulisannya dibagi per [size] byte. */
    private fun raw(vararg rows: Pair<Double, String>, size: Int = 99) = rows.joinToString("") { (at, text) ->
        "\u001d" + text.split(" ").flatMapIndexed { i, w -> " $w".toByteArray().toList().chunked(size).map { b -> "${Math.round((at + i * 0.3) * 100) + 14}\u001f${String(b.toByteArray(), Charsets.ISO_8859_1)}\u001e" } }.joinToString("")
    }

    private fun lyrics(vararg rows: Pair<Double, String>, to: Double = 60.0) = Lyrics(0, seconds(to), heard(raw(*rows), 0))
    private fun song(l: Lyrics, music: Layer = clip("m", 10.0).copy(type = LayerType.AUDIO, mediaId = "m")) = project(listOf(clip("a", 20.0)), listOf(music)).let { p ->
        p.copy(media = p.media.filter { it.id != "m" } + Media("m", MediaType.AUDIO, "m", "m", 60 * SECOND, hasAudio = true, lyrics = l))
    }

    @Test fun `hasil pengenal kata jadi baris lirik`() {
        val l = lyrics(0.0 to "[Music]", 1.0 to "Halo dunia", 2.0 to "apa kabar", 9.0 to "♪ selesai ♪", 12.0 to "(applause)")
        assertEquals(listOf("Halo dunia", "apa kabar", "selesai"), l.lines.map { it.text })
        assertEquals(listOf(1.0, 2.0, 9.3).map(::seconds), l.lines.map { it.start })
        assertEquals("Sampai baris berikutnya", seconds(2.0), l.lines[0].end); assertEquals("Ada jeda panjang", seconds(3.1), l.lines[1].end)
        // Satu huruf yang terbagi ke dua potongan tetap utuh, dan waktu awal klipnya ikut dihitung.
        assertEquals("Ça été 君の名は", linesOf(heard(raw(1.0 to "Ça été 君の名は", size = 1), 5 * SECOND)).single().text)
        assertEquals(6 * SECOND, linesOf(heard(raw(1.0 to "é", size = 1), 5 * SECOND)).single().start)
        assertTrue(linesOf(heard("", 0)).isEmpty())
    }

    @Test fun `baris panjang dipotong di awal kata`() {
        val lines = lyrics(1.0 to "satu dua tiga empat lima enam tujuh, delapan sembilan sepuluh sebelas dua belas").lines
        assertEquals(listOf("satu dua tiga empat lima enam tujuh,", "delapan sembilan sepuluh sebelas dua belas"), lines.map { it.text }); assertEquals(seconds(3.1), lines[1].start)
    }

    @Test fun `lirik yang benar memakai waktu dari yang didengar`() {
        val l = lyrics(1.0 to "Play away can hide", 4.0 to "Wondering how could I", 7.0 to "Let it get dis wey", 14.0 to "True all the pain")
        val fixed = l.retext("Lay awake at night\n\nWondering how could I\nLet it get this way\nA line nobody heard\nThrough all the pain\n").lines
        assertEquals(listOf("Lay awake at night", "Wondering how could I", "Let it get this way", "A line nobody heard", "Through all the pain"), fixed.map { it.text })
        for ((at, line) in listOf(1.0, 4.0, 7.0, 10.5, 14.0).zip(fixed)) assertEquals(line.text, at, line.start.toDouble() / SECOND, 0.3)
        assertEquals("Menyimpan tanpa mengubah apa pun", l.lines, l.retext(l.lines.joinToString("\n") { it.text }).lines)
        assertThrows(EditRejected::class.java) { l.retext("zzzz\nqqqq") }; assertThrows(EditRejected::class.java) { l.retext(" \n") }
    }

    @Test fun `lirik satu lagu penuh ditempel untuk klip yang pendek`() {
        val words = ("sunrise over empty streets|nobody knows my broken name|carry me back to the river|silver engines humming low|every window turned to gold|we were younger than the rain|" +
            "hold the line until tomorrow|paper boats and candle smoke|half a world away from home|nothing left for us to borrow").split("|")
        val l = Lyrics(40 * SECOND, 52 * SECOND, heard(raw(0.5 to "ever window turn to go", 3.5 to "we where younger than a rain", 6.5 to "old the line until tomorrow"), 40 * SECOND))
        val fixed = l.retext(words.joinToString("\n")).lines
        assertEquals(words.subList(4, 7), fixed.map { it.text }); for ((at, line) in listOf(40.5, 43.5, 46.5).zip(fixed)) assertEquals(at, line.start.toDouble() / SECOND, 0.3)
    }

    @Test fun `lirik jadi teks di satu baris dan mengikuti musiknya`() {
        val music = clip("m", 10.0).copy(type = LayerType.AUDIO, mediaId = "m", start = 2 * SECOND, sourceIn = 3 * SECOND, sourceOut = 13 * SECOND, lyricMarks = true)
        val p = song(lyrics(1.0 to "sebelum klip", 4.0 to "baris satu", 6.0 to "baris dua", 12.5 to "baris tiga", 15.0 to "sesudah klip"), music)
        val made = p.captions(ROOT, "m"); val text = made.project.root.layers.filter { it.captionOf == "m" }
        assertEquals("Added 3 lines of text.", made.note); assertEquals(listOf("baris satu", "baris dua", "baris tiga"), text.map { it.text!!.text })
        assertEquals(listOf(3.0, 5.0, 11.5).map { roundToFrame(seconds(it), 30) }, text.map { it.start }); assertEquals("Tidak melewati akhir musik", 12 * SECOND, text[2].start + text[2].duration(30))
        assertEquals("Satu baris", 1, text.map { it.rowId }.distinct().size); assertEquals(text.map { it.start }, p.marksOf(music))
        for (t in text) assertTrue(t.start in p.snapPoints(ROOT, "a"))
        // Musik tidak ikut saat klip utama dihapus, jadi liriknya juga tidak.
        assertTrue(text.all { it.anchorClipId == null }); assertEquals(text.map { it.start }, made.project.trimStart(ROOT, "a", SECOND).root.layers.filter { it.captionOf == "m" }.map { it.start })
        // Liriknya dibetulkan: teksnya diganti, sedangkan gaya dan jumlah barisnya tetap.
        val styled = made.project.change(ROOT, text[0].id) { it.copy(y = 0.2f, text = it.text!!.copy(color = 0xFFFF0000)) }
        val fixed = styled.retext(ROOT, "m", "baris SATU!\nbaris dua\nbaris tiga"); val new = fixed.project.root.layers.filter { it.captionOf == "m" }
        assertEquals("Updated 3 lines of text.", fixed.note); assertEquals(listOf("baris SATU!", "baris dua", "baris tiga"), new.map { it.text!!.text }); assertTrue(new.all { it.y == 0.2f && it.text!!.color == 0xFFFF0000 })
        assertEquals(text.map { it.start }, new.map { it.start }); assertEquals(styled.root.layers.size, fixed.project.root.layers.size)
        // Dua kali lebih cepat.
        assertEquals(listOf(2.5, 3.5, 6.75).map { roundToFrame(seconds(it), 30) }, p.setSpeed(ROOT, "m", 200).captions(ROOT, "m").project.root.layers.filter { it.captionOf == "m" }.map { it.start })
        assertNull(p.retext(ROOT, "m", "baris satu").note); assertEquals("No words were found in this clip.", song(Lyrics(0, SECOND, emptyList())).captions(ROOT, "m").note)
    }

    @Test fun `suara diubah ke laju pengenal kata`() {
        for (rate in listOf(8_000, 16_000, 44_100, 48_000)) {
            val sound = SpeechSound(rate, SPEECH_RATE); for (i in -5L until rate + 5L) sound.add(i, sin(2 * PI * 440 * i / rate).toFloat())
            val out = sound.done(); for (i in out.indices) assertEquals("$rate $i", sin(2 * PI * 440 * (i + 0.5) / SPEECH_RATE), out[i].toDouble(), if (rate < SPEECH_RATE) 0.27 else 0.13)
        }
        assertEquals("Yang tidak diisi hening", 0f, SpeechSound(48_000, 9).done().sum())
    }
}
