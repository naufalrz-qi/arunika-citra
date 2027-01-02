package id.arunika.citra.engine

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.view.Surface

/** Satu konteks OpenGL ES 3.0. Hanya boleh dipakai dari thread yang membuatnya. */
class Gl {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    private val context: android.opengl.EGLContext
    /** Dipakai saat belum ada layar tujuan, karena OpenGL selalu butuh satu permukaan aktif. */
    private val idle: EGLSurface

    init {
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize: ${error()}" }
        // Permukaan encoder video butuh config "recordable". Kalau HP tidak punya, config biasa umumnya tetap jalan.
        config = choose(true) ?: choose(false) ?: error("No EGL config for OpenGL ES 3")
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext: ${error()}" }
        idle = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        use(idle)
    }

    private fun error() = "0x" + Integer.toHexString(EGL14.eglGetError())

    private fun choose(recordable: Boolean): EGLConfig? {
        val want = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            if (recordable) EGLExt.EGL_RECORDABLE_ANDROID else EGL14.EGL_NONE, 1, EGL14.EGL_NONE,
        )
        val found = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        return if (EGL14.eglChooseConfig(display, want, 0, found, 0, 1, count, 0) && count[0] > 0) found[0] else null
    }

    fun window(surface: Surface): EGLSurface =
        EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
            .also { check(it != null && it != EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface: ${error()}" } }

    /** Kembali ke permukaan kosong, setelah layar tujuan yang lama dilepas. */
    fun idle() = use(idle)
    fun use(surface: EGLSurface) = check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "eglMakeCurrent: ${error()}" }

    /** Mengirim gambar ke layar atau encoder. [timeNs] adalah waktu tampilnya. */
    fun present(surface: EGLSurface, timeNs: Long) {
        EGLExt.eglPresentationTimeANDROID(display, surface, timeNs)
        check(EGL14.eglSwapBuffers(display, surface)) { "eglSwapBuffers: ${error()}" }
    }

    /** Menunggu sampai GPU benar-benar selesai, supaya waktu yang diukur bukan hanya waktu mengirim perintah. */
    fun finish() {
        val fence = GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
        val state = GLES30.glClientWaitSync(fence, GLES30.GL_SYNC_FLUSH_COMMANDS_BIT, 2_000_000_000L)
        GLES30.glDeleteSync(fence)
        check(state != GLES30.GL_TIMEOUT_EXPIRED && state != GLES30.GL_WAIT_FAILED) { "GPU did not finish within 2 s" }
        val e = GLES30.glGetError()
        check(e == GLES30.GL_NO_ERROR) { "OpenGL error 0x${Integer.toHexString(e)}" }
    }

    fun drop(surface: EGLSurface) { use(idle); EGL14.eglDestroySurface(display, surface) }

    fun release() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, idle)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
    }
}

class Program(vertex: String, fragment: String) {
    private val id = GLES30.glCreateProgram()
    private val places = HashMap<String, Int>()

    init {
        for ((type, source) in listOf(GLES30.GL_VERTEX_SHADER to vertex, GLES30.GL_FRAGMENT_SHADER to fragment)) {
            val s = GLES30.glCreateShader(type)
            GLES30.glShaderSource(s, source); GLES30.glCompileShader(s)
            val ok = IntArray(1).also { GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, it, 0) }[0]
            check(ok != 0) { "Shader: ${GLES30.glGetShaderInfoLog(s)}" }
            GLES30.glAttachShader(id, s); GLES30.glDeleteShader(s)
        }
        GLES30.glLinkProgram(id)
        val ok = IntArray(1).also { GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, it, 0) }[0]
        check(ok != 0) { "Program: ${GLES30.glGetProgramInfoLog(id)}" }
    }

    fun use() = GLES30.glUseProgram(id)

    /** Bersiap menggambar satu kotak yang memenuhi tujuan sebesar [w] x [h], tanpa efek apa pun. */
    fun whole(w: Int, h: Int, matrix: FloatArray) {
        use()
        GLES30.glUniform2f(this["uCanvas"], w.toFloat(), h.toFloat()); GLES30.glUniform4f(this["uBox"], w / 2f, h / 2f, w.toFloat(), h.toFloat())
        GLES30.glUniform2f(this["uTurn"], 1f, 0f); GLES30.glUniformMatrix3fv(this["uWarp"], 1, false, LEVEL, 0); GLES30.glUniform1f(this["uPad"], 0f); GLES30.glUniform1f(this["uGrow"], 1f); GLES30.glUniform1f(this["uAlpha"], 1f)
        // Dua sampler yang jenisnya berbeda tidak boleh menunjuk tempat yang sama.
        GLES30.glUniform1i(this["uStencil"], 1)
        GLES30.glUniformMatrix4fv(this["uTex"], 1, false, matrix, 0)
    }

    operator fun get(name: String): Int = places.getOrPut(name) { GLES30.glGetUniformLocation(id, name) }
    fun release() = GLES30.glDeleteProgram(id)
}

fun newTexture(target: Int): Int {
    val id = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]
    GLES30.glBindTexture(target, id)
    GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
    GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
    GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
    GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
    return id
}

fun dropTexture(id: Int) = GLES30.glDeleteTextures(1, intArrayOf(id), 0)

/** Layer yang tidak miring. */
val LEVEL = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

const val VIDEO_TEXTURE = GLES11Ext.GL_TEXTURE_EXTERNAL_OES

/** Lembar gambar di GPU yang bisa digambari lalu dipakai sebagai texture. */
class Page(val width: Int, val height: Int) {
    val texture = newTexture(GLES30.GL_TEXTURE_2D)
    private val frame = IntArray(1)

    init {
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, width, height, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
        GLES30.glGenFramebuffers(1, frame, 0)
        bind()
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, texture, 0)
        val state = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        check(state == GLES30.GL_FRAMEBUFFER_COMPLETE) { "Framebuffer 0x${Integer.toHexString(state)}" }
    }

    fun bind() { GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, frame[0]); GLES30.glViewport(0, 0, width, height) }
    fun release() { GLES30.glDeleteFramebuffers(1, frame, 0); dropTexture(texture) }
}
