package id.arunika.citra.core

const val MAX_DEPTH = 3

/** Jumlah tingkat composition di dalam [compId]. Timeline tanpa composition bernilai 0. */
fun Project.depthBelow(compId: String): Int =
    composition(compId).all.mapNotNull { it.compositionId }.maxOfOrNull { 1 + depthBelow(it) } ?: 0

/** Jarak [compId] dari timeline utama. Timeline utama bernilai 0. */
fun Project.depthAbove(compId: String): Int =
    compositions.filter { c -> c.all.any { it.compositionId == compId } }.maxOfOrNull { 1 + depthAbove(it.id) } ?: 0

fun Project.contains(outer: String, inner: String): Boolean =
    outer == inner || composition(outer).all.mapNotNull { it.compositionId }.any { contains(it, inner) }

/** Menggabungkan pilihan menjadi satu composition di posisi yang sama. Mengembalikan proyek baru dan id layernya. */
fun Project.group(compId: String, ids: Set<String>, name: String): Pair<Project, String> {
    val c = composition(compId)
    val main = c.mainTrack.filter { it.id in ids }
    val free = c.layers.filter { it.id in ids }
    val picked = main + free
    if (picked.isEmpty()) throw EditRejected("Select clips or layers to group.")
    picked.find { it.locked }?.let { throw EditRejected("“${it.name}” is locked. Unlock it in the layer list first.") }

    val first = c.mainTrack.indexOfFirst { it.id in ids }
    if (main.isNotEmpty() && c.mainTrack.subList(first, first + main.size) != main) {
        throw EditRejected("The selected main clips aren't next to each other. Pick consecutive clips, or move them first.")
    }
    for (l in c.all) {
        val source = c.find(l.mask?.sourceLayerId ?: continue) ?: continue
        if (l.id in ids != source.id in ids) {
            throw EditRejected("“${l.name}” uses “${source.name}” as its mask. Select both.")
        }
    }
    val from = if (main.isNotEmpty()) c.startOf(main.first().id, fps) else free.minOf { it.start }
    val to = if (main.isNotEmpty()) c.endOf(main.last().id, fps) else free.maxOf { it.start + it.duration(fps) }
    free.find { it.start < from || it.start + it.duration(fps) > to }?.let {
        throw EditRejected("“${it.name}” extends past the selected main clips. Move or shorten it first.")
    }
    val below = picked.mapNotNull { it.compositionId }.maxOfOrNull { 1 + depthBelow(it) } ?: 0
    checkDepth(depthAbove(compId) + 1 + below)

    val inner = Composition(
        id = newId(),
        name = name,
        mainTrack = main,
        layers = free.map { it.copy(start = it.start - from, anchorClipId = null) },
        transitions = c.transitions.filter { it.leftId in ids && it.rightId in ids },
    )
    val onlyAudio = picked.all { it.type == LayerType.AUDIO }
    // Kalau semuanya dari satu baris dan tidak ada klip lain di antaranya, hasilnya tetap di baris itu.
    val row = free.map { it.rowId }.distinct().singleOrNull()?.takeIf { r ->
        main.isEmpty() && !onlyAudio && c.layers.none { it.rowId == r && it.id !in ids && it.start < to && it.start + it.duration(fps) > from }
    }
    val clip = Layer(newId(), LayerType.COMPOSITION, name, sourceOut = to - from, start = from, compositionId = inner.id, row = row ?: "")
    val withInner = copy(compositions = compositions + inner).edit(inner.id) { it }
    val p = withInner.edit(compId) { outer ->
        val k = outer.copy(transitions = outer.transitions.filterNot { it.leftId in ids && it.rightId in ids }.map {
            it.copy(leftId = if (it.leftId in ids) clip.id else it.leftId, rightId = if (it.rightId in ids) clip.id else it.rightId)
        })
        if (main.isNotEmpty()) {
            k.copy(
                mainTrack = k.mainTrack.take(first) + clip + k.mainTrack.drop(first + main.size),
                layers = k.layers.filterNot { it.id in ids },
            )
        } else {
            val top = k.layers.indexOfLast { it.id in ids }
            val index = k.layers.take(top + 1).count { it.id !in ids }
            val rest = k.layers.filterNot { it.id in ids }
            k.copy(layers = rest.take(index) + clip.copy(name = if (onlyAudio) "$name (audio)" else name) + rest.drop(index))
        }
    }
    // Panjang klip luar mengikuti isi yang sebenarnya, supaya nanti tidak dianggap sudah di-trim.
    val length = p.durationOf(p.composition(inner.id))
    return p.edit(compId) { k -> k.mapLayers { if (it.id == clip.id) it.copy(sourceOut = length) else it } } to clip.id
}

private fun checkDepth(depth: Int) {
    if (depth > MAX_DEPTH) throw EditRejected("Compositions can nest up to $MAX_DEPTH levels. Open this one and flatten it first.")
}

/** Memasukkan composition yang sudah ada di proyek sebagai layer bebas di waktu [at]. */
fun Project.insertComposition(compId: String, sourceId: String, at: Long): Pair<Project, String> {
    val source = composition(sourceId)
    if (contains(sourceId, compId)) {
        throw EditRejected("“${source.name}” can't go inside itself. Open another timeline and add it from there.")
    }
    checkDepth(depthAbove(compId) + 1 + depthBelow(sourceId))
    val used = compositions.any { c -> c.all.any { it.compositionId == sourceId } }
    val (p, id) = if (used) cloneComposition(sourceId) else this to sourceId
    val inner = p.composition(id)
    val layer = Layer(newId(), LayerType.COMPOSITION, inner.name, sourceOut = p.durationOf(inner).coerceAtLeast(frame), start = at, compositionId = id)
    return p.addLayer(compId, layer) to layer.id
}

/** Salinan penuh sampai ke composition di dalamnya, jadi mengubah salinan tidak mengubah aslinya. */
private fun Project.cloneComposition(id: String): Pair<Project, String> {
    var p = this
    val source = composition(id)
    val ids = source.all.associate { it.id to newId() }
    fun copyOf(l: Layer): Layer {
        val nested = l.compositionId?.let { p.cloneComposition(it).also { r -> p = r.first }.second }
        return l.copy(
            id = ids.getValue(l.id),
            compositionId = nested,
            anchorClipId = ids[l.anchorClipId],
            row = ids[l.row] ?: l.row,
            mask = l.mask?.let { it.copy(sourceLayerId = ids[it.sourceLayerId]) },
        )
    }
    val clone = source.copy(
        id = newId(),
        name = "${source.name} copy",
        mainTrack = source.mainTrack.map { copyOf(it) },
        layers = source.layers.map { copyOf(it) },
        transitions = source.transitions.map { it.copy(leftId = ids.getValue(it.leftId), rightId = ids.getValue(it.rightId)) },
        markers = source.markers.map { it.copy(id = newId()) },
    )
    return p.copy(compositions = p.compositions + clone) to clone.id
}

/** Salinan diletakkan tepat setelah aslinya. */
fun Project.duplicate(compId: String, layerId: String): Pair<Project, String> {
    val c = composition(compId)
    val l = c.find(layerId) ?: throw EditRejected("That layer no longer exists.")
    val (p, nested) = l.compositionId?.let { cloneComposition(it) } ?: (this to null)
    val copy = l.copy(id = newId(), compositionId = nested, start = l.start + l.duration(fps), locked = false, row = if (c.isMain(layerId)) "" else l.rowId)
    return if (c.isMain(layerId)) {
        p.addClip(compId, copy, c.mainTrack.indexOfFirst { it.id == layerId } + 1) to copy.id
    } else {
        val at = c.layers.indexOfFirst { it.id == layerId } + 1
        p.edit(compId) { k -> k.copy(layers = k.layers.take(at) + copy + k.layers.drop(at)) } to copy.id
    }
}
