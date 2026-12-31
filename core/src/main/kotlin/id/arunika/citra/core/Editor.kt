package id.arunika.citra.core

const val MAX_UNDO = 100

/** Riwayat edit. Satu tindakan pengguna, termasuk satu gestur dari sentuh sampai lepas, dihitung satu langkah. */
data class History(
    val project: Project,
    val past: List<Project> = emptyList(),
    val future: List<Project> = emptyList(),
    private val gestureBase: Project? = null,
) {
    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    fun commit(new: Project): History =
        // Gestur yang belum sempat ditutup dicatat dulu. Kalau tidak, gestur berikutnya menghapus [new].
        if (gestureBase != null) endGesture().commit(new)
        else if (new == project) this
        else History(new, (past + project).takeLast(MAX_UNDO))

    fun beginGesture(): History = if (gestureBase == null) copy(gestureBase = project) else this

    /** Selama gestur, [change] selalu dihitung dari keadaan sebelum disentuh, jadi pembulatan tidak menumpuk. */
    fun live(change: (Project) -> Project): History = copy(project = change(gestureBase ?: project))

    fun endGesture(): History {
        val base = gestureBase ?: return this
        return if (base == project) copy(gestureBase = null) else History(project, (past + base).takeLast(MAX_UNDO))
    }

    fun cancelGesture(): History = gestureBase?.let { copy(project = it, gestureBase = null) } ?: this

    /** Mengubah semua langkah sekaligus tanpa menambah langkah undo. Untuk hal yang bukan hasil edit, misalnya file yang hilang. */
    fun everywhere(change: (Project) -> Project): History = History(change(project), past.map(change), future.map(change), gestureBase?.let(change))

    fun undo(): History {
        val h = endGesture()
        val last = h.past.lastOrNull() ?: return h
        return History(last, h.past.dropLast(1), listOf(h.project) + h.future)
    }

    fun redo(): History {
        val h = endGesture()
        val next = h.future.firstOrNull() ?: return h
        return History(next, h.past + h.project, h.future.drop(1))
    }
}
