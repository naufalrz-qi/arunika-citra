package id.arunika.citra.core

import kotlin.math.abs

/** Panjang isi composition saat dipakai sebagai klip. Isi yang kosong tetap dihitung 1 frame. */
private fun Project.contentLength(c: Composition): Long = durationOf(c).coerceAtLeast(frame)

/** Batas akhir sumber sebuah layer, atau null kalau boleh dipanjangkan bebas. */
fun Project.sourceLimit(l: Layer): Long? = when (l.type) {
    LayerType.VIDEO, LayerType.AUDIO -> media(l.mediaId)?.duration?.takeIf { it > 0 }
    LayerType.COMPOSITION -> findComposition(l.compositionId ?: "")?.let { contentLength(it) }
    else -> null
}

/**
 * Satu-satunya jalan untuk mengubah isi composition. Semua aturan yang harus selalu benar
 * dijalankan di sini: layer ikut klipnya, transisi tetap sah, dan durasi merambat ke luar.
 */
fun Project.edit(compId: String, change: (Composition) -> Composition): Project {
    val before = composition(compId)
    val after = settle(before, change(before))
    if (after == before) return this
    var p = copy(compositions = compositions.map { if (it.id == compId) after else it })
    val old = contentLength(before)
    val new = contentLength(after)
    if (old != new) {
        for (parent in p.compositions.filter { c -> c.all.any { it.compositionId == compId } }) {
            p = p.edit(parent.id) { c -> c.mapLayers { if (it.compositionId == compId) it.refit(old, new, frame) else it } }
        }
    }
    return p
}

/** Composition yang belum di-trim mengikuti isinya. Yang sudah di-trim hanya berubah kalau isinya lebih pendek. */
private fun Layer.refit(old: Long, new: Long, frame: Long): Layer = when {
    sourceIn == 0L && sourceOut == old -> copy(sourceOut = new)
    sourceOut > new -> copy(sourceOut = new, sourceIn = sourceIn.coerceAtMost((new - frame).coerceAtLeast(0)))
    else -> this
}

private fun Project.settle(before: Composition, after: Composition): Composition {
    fun starts(c: Composition) = buildMap { var t = 0L; for (k in c.mainTrack) { put(k.id, t); t += k.duration(fps) } }
    val old = starts(before)
    val new = starts(after)
    val shifted = after.layers.map { l ->
        val a = old[l.anchorClipId]
        val b = new[l.anchorClipId]
        val start = if (layersFollowClips && a != null && b != null) l.start + b - a else l.start
        l.copy(start = start.coerceAtLeast(0))
    }
    // Klip yang jadi lebih panjang mendorong klip setelahnya di baris yang sama.
    val tidy = shifted.groupBy { it.rowId }.values.flatMap { row ->
        var end = 0L
        row.sortedBy { it.start }.map { l -> l.copy(start = maxOf(l.start, end)).also { end = it.start + it.duration(fps) } }
    }
    // Setelah bergeser, layer menempel ke klip utama yang ada di waktu mulainya. Musik tidak pernah menempel, jadi tetap di tempat.
    // Suara yang dipisah dari video tetap menempel, supaya ikut bergeser bersama gambarnya. Teks lirik mengikuti musiknya.
    val anchored = tidy.map { l ->
        val clip = after.mainTrack.find { l.start >= new.getValue(it.id) && l.start < new.getValue(it.id) + it.duration(fps) }
        l.copy(anchorClipId = if (l.captionOf != null || isAudio(l) && media(l.mediaId)?.type != MediaType.VIDEO) null else clip?.id)
    }
    val laid = after.copy(layers = anchored, markers = after.markers.sortedBy { it.time })
    return laid.copy(transitions = laid.transitions.mapNotNull { t ->
        val right = laid.next(t.leftId, fps)?.takeIf { it.id == t.rightId } ?: return@mapNotNull null
        val max = maxTransition(laid.find(t.leftId)!!, right)
        if (max < frame) null else t.copy(duration = t.duration.coerceIn(frame, max))
    })
}

/** Paling panjang setengah dari klip yang lebih pendek. */
fun Project.maxTransition(left: Layer, right: Layer): Long =
    floorToFrame(minOf(left.duration(fps), right.duration(fps)) / 2, fps)

private fun Composition.require(id: String): Layer {
    val l = find(id) ?: throw EditRejected("That layer no longer exists.")
    if (l.locked) throw EditRejected("“${l.name}” is locked. Unlock it in the layer list first.")
    return l
}

/** Mengubah satu layer yang tidak terkunci. */
fun Project.change(compId: String, layerId: String, f: (Layer) -> Layer): Project {
    composition(compId).require(layerId)
    return edit(compId) { c -> c.mapLayers { if (it.id == layerId) f(it) else it } }
}

/** Frame di titik split menjadi milik klip kedua. */
fun Project.split(compId: String, layerId: String, at: Long): Project {
    val c = composition(compId)
    val l = c.require(layerId)
    c.all.find { it.mask?.sourceLayerId == layerId }?.let {
        throw EditRejected("“${l.name}” is the mask of “${it.name}”. Split “${it.name}” instead, or remove the mask first.")
    }
    val local = roundToFrame(at, fps) - c.startOf(layerId, fps)
    if (local < frame || local > l.duration(fps) - frame) {
        throw EditRejected("Move the playhead inside “${l.name}” to split it.")
    }
    val (k1, k2) = l.splitKeys(local)
    val cut = l.sourceAt(local)
    val first = l.copy(sourceOut = cut, keyframes = k1, fadeOut = 0, animOut = null)
    val second = l.copy(id = newId(), sourceIn = cut, start = l.start + local, keyframes = k2, fadeIn = 0, animIn = null, row = if (c.isMain(layerId)) "" else l.rowId)
    fun List<Layer>.replaced() = flatMap { if (it.id == layerId) listOf(first, second) else listOf(it) }
    return edit(compId) { k ->
        k.copy(
            mainTrack = k.mainTrack.replaced(),
            layers = k.layers.replaced(),
            // Transisi tetap di tepi luar: yang kanan pindah ke klip kedua.
            transitions = k.transitions.map { if (it.leftId == layerId) it.copy(leftId = second.id) else it },
        )
    }
}

fun Project.delete(compId: String, ids: Set<String>): Edit {
    val c = composition(compId)
    ids.forEach { c.require(it) }
    val orphans = c.all.filter { it.id !in ids && it.mask?.sourceLayerId in ids }
    val p = edit(compId) { k ->
        k.copy(
            mainTrack = k.mainTrack.filterNot { it.id in ids },
            layers = k.layers.filterNot { it.id in ids },
        ).mapLayers { if (it.mask?.sourceLayerId in ids) it.copy(mask = null) else it }
    }
    return Edit(p, if (orphans.isEmpty()) null else "The mask on “${orphans.first().name}” was removed because its source layer was deleted.")
}

/** Ruang layer ini di barisnya: dari akhir klip sebelumnya sampai awal klip setelahnya. */
private fun Project.room(c: Composition, l: Layer): Pair<Long, Long> {
    val (before, after) = c.layers.filter { it.rowId == l.rowId && it.id != l.id }.partition { it.start < l.start }
    return (before.maxOfOrNull { it.start + it.duration(fps) } ?: 0L) to (after.minOfOrNull { it.start } ?: Long.MAX_VALUE)
}

/** Menggeser tepi kiri sejauh [delta] di timeline. Positif berarti memendekkan. */
fun Project.trimStart(compId: String, layerId: String, delta: Long): Project {
    val c = composition(compId)
    val l = c.require(layerId)
    var d = roundToFrame(delta, fps).coerceAtMost(l.duration(fps) - frame)
    if (sourceLimit(l) != null) d = d.coerceAtLeast(-floorToFrame(l.sourceIn * 100 / l.speedPercent, fps))
    if (!c.isMain(layerId)) d = d.coerceAtLeast(room(c, l).first - l.start)
    return change(compId, layerId) {
        it.copy(sourceIn = it.sourceIn + d * it.speedPercent / 100, start = it.start + d).shiftKeys(-d)
    }
}

/** Menggeser tepi kanan sejauh [delta] di timeline. Negatif berarti memendekkan. */
fun Project.trimEnd(compId: String, layerId: String, delta: Long): Project {
    val c = composition(compId)
    val l = c.require(layerId)
    var d = roundToFrame(delta, fps)
    if (!c.isMain(layerId)) d = d.coerceAtMost(room(c, l).second - l.start - l.duration(fps))
    d = d.coerceAtLeast(frame - l.duration(fps))
    val limit = sourceLimit(l) ?: Long.MAX_VALUE
    return change(compId, layerId) { it.copy(sourceOut = (it.sourceOut + d * it.speedPercent / 100).coerceAtMost(limit)) }
}

/** Kecepatan yang boleh dipakai, dalam persen. */
val SPEEDS = 10..400

fun Project.setSpeed(compId: String, layerId: String, percent: Int): Project {
    val p = percent.coerceIn(SPEEDS)
    return change(compId, layerId) { l ->
        // Dibulatkan ke frame supaya bisa dipilih lagi. Kalau dua keyframe jatuh di frame yang sama, yang terakhir dipakai.
        val keys = l.keyframes.sortedBy { it.time }.map { it.copy(time = roundToFrame(it.time * l.speedPercent / p, fps)) }
        l.copy(speedPercent = p, keyframes = keys.associateBy { it.prop to it.time }.values.toList())
    }
}

fun Project.moveClip(compId: String, layerId: String, toIndex: Int): Project {
    val l = composition(compId).require(layerId)
    return edit(compId) { c ->
        val rest = c.mainTrack - l
        c.copy(mainTrack = rest.toMutableList().apply { add(toIndex.coerceIn(0, rest.size), l) })
    }
}

/** Menggeser layer bebas di barisnya sendiri. */
fun Project.moveLayer(compId: String, layerId: String, start: Long): Project =
    place(compId, layerId, start, composition(compId).find(layerId)?.rowId)

/**
 * Menaruh klip mana pun sebagai layer bebas yang mulai di [start], di baris [row] yang sudah ada,
 * atau di baris baru pada urutan [index] di daftar layer kalau [row] null.
 */
fun Project.place(compId: String, layerId: String, start: Long, row: String?, index: Int = 0): Project {
    val l = composition(compId).require(layerId)
    return edit(compId) { c ->
        val rest = c.layers.filter { it.id != layerId }
        val mates = rest.filter { it.rowId == row }
        val at = roundToFrame(start, fps).coerceAtLeast(0)
        val (slot, name) = when {
            mates.isNotEmpty() -> rest.indexOf(mates.first()) to row!!
            row != null && !c.isMain(layerId) && row == l.rowId -> c.layers.indexOf(l) to l.row
            // Baris lamanya bisa saja masih memakai nama layer ini.
            else -> index.coerceIn(0, rest.size) to if (rest.any { it.rowId == layerId }) newId() else ""
        }
        val free = l.copy(start = landing(mates, at, l.duration(fps)), row = name, anchorClipId = null)
        c.copy(mainTrack = c.mainTrack.filter { it.id != layerId }, layers = rest.take(slot) + free + rest.drop(slot))
    }
}

/** True kalau klip ini bisa masuk ke [row] di sekitar [start] tanpa mendorong klip lain, dan tanpa bergeser lebih dari [slack]. */
fun Project.fitsRow(compId: String, layerId: String, row: String, start: Long, slack: Long): Boolean {
    val c = composition(compId)
    val length = c.find(layerId)!!.duration(fps)
    val mates = c.layers.filter { it.rowId == row && it.id != layerId }
    val at = landing(mates, start, length)
    return abs(at - start) <= slack && mates.none { at < it.start + it.duration(fps) && it.start < at + length }
}

/** Waktu mulai klip sepanjang [length] yang dilepas di waktu [at]. Di atas klip lain, klipnya jatuh ke sebelum atau sesudah klip itu. */
private fun Project.landing(mates: List<Layer>, at: Long, length: Long): Long {
    fun Layer.end() = start + duration(fps)
    val hit = mates.find { at >= it.start && at < it.end() }
    val to = when { hit == null -> at; at < hit.start + hit.duration(fps) / 2 -> hit.start; else -> hit.end() }
    val before = mates.filter { it.end() <= to }.maxOfOrNull { it.end() } ?: 0L
    val after = mates.filter { it.start >= to }.minOfOrNull { it.start } ?: return to
    // Kalau celahnya cukup, klipnya sedikit digeser supaya yang lain tidak terdorong.
    return if (after - before >= length) minOf(to, after - length) else to
}

/** Hanya video, gambar, dan composition bergambar yang boleh ada di track utama. */
fun Project.fitsMain(l: Layer): Boolean = (l.type == LayerType.VIDEO || l.type == LayerType.IMAGE || l.type == LayerType.COMPOSITION) && !isAudio(l)

/** Klip track utama menjadi layer bebas yang mulai di [start]. Klip setelahnya merapat. */
fun Project.toLayer(compId: String, layerId: String, start: Long, toIndex: Int = 0): Project = place(compId, layerId, start, null, toIndex)

/** Layer bebas menjadi klip track utama di dekat waktu [at]. Klip setelahnya mundur. */
fun Project.toMain(compId: String, layerId: String, at: Long): Project {
    val l = composition(compId).require(layerId)
    if (!fitsMain(l)) throw EditRejected("Only videos, images, and compositions can go on the main track.")
    val index = dropIndex(compId, layerId, at)
    return edit(compId) { c ->
        c.copy(layers = c.layers - l, mainTrack = c.mainTrack.toMutableList().apply { add(index, l.copy(anchorClipId = null, row = "")) })
    }
}

/** Urutan di track utama untuk klip yang dilepas di waktu [at]: setelah semua klip yang titik tengahnya sudah lewat. */
fun Project.dropIndex(compId: String, layerId: String, at: Long): Int {
    val c = composition(compId)
    return c.mainTrack.count { it.id != layerId && at > c.startOf(it.id, fps) + it.duration(fps) / 2 }
}

/** Layer yang bisa terdengar. Video yang volumenya nol tanpa keyframe tidak perlu dibaca suaranya. */
fun Project.hasSound(l: Layer): Boolean =
    media(l.mediaId)?.let { it.hasAudio && !it.missing } == true && (l.volume > 0 || l.keyframes.any { it.prop == Prop.VOLUME })

/** Suara video menjadi layer sendiri di waktu yang sama, lengkap dengan volume dan fade-nya. Videonya jadi hening. */
fun Project.detachAudio(compId: String, layerId: String): Pair<Project, String> {
    val c = composition(compId)
    val l = c.require(layerId)
    if (l.type != LayerType.VIDEO || !hasSound(l)) throw EditRejected("“${l.name}” has no sound to detach.")
    val (volume, others) = l.keyframes.partition { it.prop == Prop.VOLUME }
    val sound = Layer(
        newId(), LayerType.AUDIO, "${l.name} audio", l.sourceOut, l.sourceIn, l.speedPercent, c.startOf(layerId, fps), mediaId = l.mediaId,
        volume = l.volume, fadeIn = l.fadeIn, fadeOut = l.fadeOut, hidden = l.hidden, keyframes = volume,
    )
    // Ditaruh paling depan, supaya barisnya tepat di bawah track utama.
    return edit(compId) { k ->
        k.copy(layers = listOf(sound) + k.layers).mapLayers { if (it.id == layerId) it.copy(volume = 0f, fadeIn = 0, fadeOut = 0, keyframes = others) else it }
    } to sound.id
}

/** Memindahkan seluruh baris layer ini ke urutan [toRow]. Urutan 0 adalah baris paling bawah. */
fun Project.restack(compId: String, layerId: String, toRow: Int): Project = edit(compId) { c ->
    val (own, rest) = c.rows.partition { r -> r.any { it.id == layerId } }
    val at = toRow.coerceIn(0, rest.size)
    c.copy(layers = (rest.take(at) + own + rest.drop(at)).flatten())
}

fun Project.addClip(compId: String, layer: Layer, index: Int): Project = edit(compId) { c ->
    c.copy(mainTrack = c.mainTrack.toMutableList().apply { add(index.coerceIn(0, size), layer) })
}

/**
 * Layer baru ada di atas semua layer lain. Kalau baris teratas berisi jenis yang sama dan sedang kosong di waktu itu,
 * layernya masuk ke sana, karena hasilnya sama persis tanpa menambah baris.
 */
fun Project.addLayer(compId: String, layer: Layer): Project = edit(compId) { c ->
    val end = layer.start + layer.duration(fps)
    val top = c.rows.lastOrNull { it.first().isVisual == layer.isVisual }?.takeIf { row ->
        row.all { (it.type == layer.type || fitsMain(it) && fitsMain(layer)) && (it.start >= end || it.start + it.duration(fps) <= layer.start) }
    }
    c.copy(layers = c.layers + if (top == null) layer else layer.copy(row = top.first().rowId))
}

fun Project.setTransition(
    compId: String, leftId: String, type: TransitionType?, duration: Long, strength: Float = 0.5f, blur: Float = 0f, curve: Curve? = null, direction: Direction = Direction.LEFT,
): Project {
    val c = composition(compId)
    val left = c.require(leftId)
    val right = c.next(leftId, fps) ?: throw EditRejected("A transition needs two clips side by side on the same track.")
    if (type != null && maxTransition(left, right) < frame) throw EditRejected("These clips are too short for a transition.")
    return edit(compId) { k ->
        val rest = k.transitions.filterNot { it.leftId == leftId }
        k.copy(transitions = if (type == null) rest else rest + Transition(leftId, right.id, type, roundToFrame(duration, fps), strength, blur, curve, direction))
    }
}

fun Project.putMarker(compId: String, marker: Marker): Project = edit(compId) { c ->
    c.copy(markers = c.markers.filterNot { it.id == marker.id } + marker.copy(time = roundToFrame(marker.time, fps)))
}

fun Project.removeMarker(compId: String, id: String): Project =
    edit(compId) { c -> c.copy(markers = c.markers.filterNot { it.id == id }) }

/**
 * Titik yang bisa ditempeli saat [exceptId] digeser atau di-trim: tepi klip dan layer, ketukan dan scene yang ditandai, marker,
 * awal proyek, dan [extra] (misalnya playhead). Kalau itu klip utama, klip setelahnya dan
 * layer yang menempel di sana ikut bergeser bersama tepinya, jadi tidak bisa dijadikan patokan.
 */
fun Project.snapPoints(compId: String, exceptId: String, extra: List<Long> = emptyList()): List<Long> {
    val c = composition(compId)
    val after = c.mainTrack.dropWhile { it.id != exceptId }.drop(1).map { it.id }.toSet()
    val moving = after + exceptId
    val still = c.all.filter { it.id !in moving && !(layersFollowClips && it.anchorClipId in after) }
    return (still.flatMap { listOf(c.startOf(it.id, fps), c.endOf(it.id, fps)) + marksOf(it.copy(start = c.startOf(it.id, fps))) } + c.markers.map { it.time } + extra + 0L).distinct()
}

fun snap(t: Long, points: List<Long>, threshold: Long): Long =
    points.minByOrNull { abs(it - t) }?.takeIf { abs(it - t) <= threshold } ?: t

/** Mengganti file yang hilang. Klip dipendekkan kalau file barunya lebih pendek, dan diperkecil kalau bentuknya beda, supaya tidak gepeng. */
fun Project.relink(mediaId: String, new: Media): Edit {
    var shortened = 0
    val old = media(mediaId)
    val wider = if (old == null || minOf(old.width, old.height, new.width, new.height) <= 0) 1f else new.width.toFloat() / new.height * old.height / old.width
    fun fit(p: Prop, v: Float) = when (p) { Prop.WIDTH -> v * minOf(1f, wider); Prop.HEIGHT -> v / maxOf(1f, wider); else -> v }
    // Klip baru dipasang sepanjang ini juga, jadi memilih lagi file yang sama tidak dianggap lebih pendek.
    val end = roundToFrame(new.duration, fps)
    val media = media.map { if (it.id == mediaId) new.copy(id = mediaId, missing = false) else it }
    var p = copy(media = media)
    for (c in compositions.filter { k -> k.all.any { it.mediaId == mediaId } }) {
        p = p.edit(c.id) { k ->
            k.mapLayers { was ->
                if (was.mediaId != mediaId) return@mapLayers was
                val l = was.copy(width = fit(Prop.WIDTH, was.width), height = fit(Prop.HEIGHT, was.height), keyframes = was.keyframes.map { it.copy(value = fit(it.prop, it.value)) })
                if (new.duration <= 0 || l.sourceOut <= end) return@mapLayers l
                shortened++
                l.copy(sourceOut = end, sourceIn = l.sourceIn.coerceAtMost((end - frame).coerceAtLeast(0)))
            }
        }
    }
    return Edit(p, if (shortened > 0) "The replacement is shorter. Trimmed ${count(shortened, "clip")} to fit." else null)
}

/** Menyalin [value] ke semua klip video dan gambar di timeline ini, kecuali yang terkunci. */
fun Project.applyAdjustmentToAll(compId: String, value: Adjustment, exceptId: String? = null): Project = edit(compId) { c ->
    c.mapLayers {
        val target = (it.type == LayerType.VIDEO || it.type == LayerType.IMAGE) && it.id != exceptId && !it.locked
        if (target) it.withAdjustment(value) else it
    }
}

/** Lebih banyak frame per detik. Hanya ke kelipatannya, supaya semua potongan tetap jatuh tepat di awal frame. */
fun Project.withFps(new: Int): Project = if (new % fps == 0) copy(fps = new) else throw EditRejected("This project can't be switched to $new fps.")

/** Keyframe warna di klip tujuan dihapus. Kalau tidak, nilai yang ditempel tidak akan terlihat. */
fun Layer.withAdjustment(value: Adjustment): Layer = clearKeys(PropGroup.ADJUSTMENT).copy(adjustment = value)
