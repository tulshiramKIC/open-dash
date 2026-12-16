// Adapted from WayFindR Dash Bridge (https://github.com/1857rebels/WayFindR-Dash-Bridge),
// MIT License, Copyright (c) 2026 Rebellion. See NOTICE.
// OpenDash changes: layout from [AaGeometry] (full-dome crop or WayFindR's classic crop), an
// OpenDash overlay (status strip + dock) drawn with Canvas on top, size-checked hardware encoder.
package com.example.opendash.aa

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface
import com.example.opendash.util.DebugLog
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Android Auto H.264 (800x480) → hardware decoder → SurfaceTexture → OpenGL ES composite
 * → hardware H.264 encoder (526x300, Baseline 4.1, CBR, 1 s IDR) → [onEncoded].
 * The composite places [AaGeometry.crop] at [AaGeometry.dst] (over a blurred copy for CLASSIC),
 * then OpenDash's overlay ([drawOverlay]) on top. While Android Auto isn't connected it encodes
 * a waiting card, so the dash keeps getting frames.
 */
class AaVideoPipeline(
    private val geometry: () -> AaGeometry,
    private val fps: Int,
    private val bitrate: Int,
    private val waitingText: () -> Pair<String, String>,
    private val drawOverlay: (Canvas, Int, Int) -> Unit,
    /** Changes whenever what [drawOverlay] draws changes (turn pill, call card, menu tag). */
    private val overlayKey: () -> String = { "" },
    private val onEncoded: (ByteArray, Boolean) -> Unit,
    /** About once a second, a copy of the exact frame sent to the dash (for the app's preview). */
    private val onPreview: ((Bitmap) -> Unit)? = null,
) {
    companion object {
        private const val TAG = "AaVideo"
        const val WIDTH = AaLayout.DASH_W
        const val HEIGHT = AaLayout.DASH_H
        const val PREVIEW_W = WIDTH * 2
        private const val KEEPALIVE_MS = 1_000L
        const val PREVIEW_H = HEIGHT * 2
        private const val SRC_W = AaLayout.SRC_W
        private const val SRC_H = AaLayout.SRC_H
        private const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC
        private const val EGL_RECORDABLE_ANDROID = 0x3142
        private const val MAX_PENDING = 30

        private const val VS = """
            attribute vec2 aPos; attribute vec2 aTex; uniform mat4 uTexM; varying vec2 vTex;
            void main() { gl_Position = vec4(aPos, 0.0, 1.0); vTex = (uTexM * vec4(aTex, 0.0, 1.0)).xy; }"""
        private const val FS_OES = """
            #extension GL_OES_EGL_image_external : require
            precision highp float; varying vec2 vTex; uniform samplerExternalOES uTex; uniform vec2 uSpread;
            // 4 bilinear taps (a box over ~1.5 source pixels): a clean 800 -> 526 shrink, so thin text and
            // road lines don't shimmer. uSpread = 0 for the 2x phone preview (no shrink there).
            void main() {
                vec4 c = texture2D(uTex, vTex + vec2(-uSpread.x, -uSpread.y)) + texture2D(uTex, vTex + vec2(uSpread.x, -uSpread.y))
                       + texture2D(uTex, vTex + vec2(-uSpread.x, uSpread.y)) + texture2D(uTex, vTex + vec2(uSpread.x, uSpread.y));
                gl_FragColor = c * 0.25;
            }"""
        private const val FS_2D = """
            precision mediump float; varying vec2 vTex; uniform sampler2D uTex; uniform vec2 uStep; uniform float uBright;
            void main() {
                vec4 c = vec4(0.0);
                for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++)
                    c += texture2D(uTex, vTex + vec2(float(i), float(j)) * uStep);
                gl_FragColor = vec4(c.rgb / 9.0 + uBright, 1.0);
            }"""
        /** Premultiplied-alpha overlay (Android bitmaps are premultiplied). */
        private const val FS_OVERLAY = """
            precision mediump float; varying vec2 vTex; uniform sampler2D uTex;
            void main() { gl_FragColor = texture2D(uTex, vTex); }"""
    }

    private val thread = HandlerThread("aa-gl").apply { start() }
    private val gl = Handler(thread.looper)
    private val codecThread = HandlerThread("aa-codec").apply { start() }
    private val codecHandler = Handler(codecThread.looper)

    private var encoder: MediaCodec? = null
    private var encoderSurface: Surface? = null
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var oesProg = 0
    private var texProg = 0
    private var overlayProg = 0
    private var oesTex = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var decoderSurface: Surface? = null
    private val stMatrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private val quad: FloatBuffer = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    private val bgW = WIDTH / 4
    private val bgH = HEIGHT / 4
    private var bgFbo = 0
    private var bgTex = 0
    private var overlayTex = 0
    private val overlayBmp = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
    private val overlayCanvas = Canvas(overlayBmp)
    private var waitingTex = 0
    private var waitingKey = ""

    private var decoder: MediaCodec? = null
    private val decoderLock = Any()
    private val freeInputs = ArrayDeque<Int>()
    private val pending = ArrayDeque<ByteArray>()
    @Volatile private var showAa = false
    @Volatile var hasFrame = false
        private set
    @Volatile private var running = false
    /** True once the decoder's target surface exists (GL set up). */
    @Volatile var ready = false
        private set
    private var nextTickAt = 0L
    private var tick = 0L
    private val previewBuf: ByteBuffer = ByteBuffer.allocateDirect(PREVIEW_W * PREVIEW_H * 4).order(ByteOrder.nativeOrder())
    /** The phone preview is drawn at 2x from Android Auto's own picture, not stretched from the 526x300 dash frame. */
    private var previewFbo = 0
    /** Box-filter the Android Auto picture (dash frame: shrinking); off for the 2x preview. */
    private var oesSpread = true

    fun start() = gl.post {
        try {
            setupEncoder()
            setupEgl()
            setupGl()
            running = true
            ready = true
            nextTickAt = SystemClock.uptimeMillis()
            gl.post(::onTick)
            DebugLog.i(TAG) { "encoder ${encoder?.name} ${WIDTH}x$HEIGHT, $fps fps, ${bitrate / 1000} kbps" }
        } catch (e: Exception) {
            DebugLog.e(TAG, { "setup failed" }, e)
        }
    }

    fun stop() {
        stopDecoder()
        gl.post {
            running = false
            runCatching { encoder?.stop() }; runCatching { encoder?.release() }; encoder = null
            surfaceTexture?.release(); decoderSurface?.release()
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroySurface(display, surface)
                EGL14.eglDestroyContext(display, context)
                EGL14.eglTerminate(display)
                display = EGL14.EGL_NO_DISPLAY
            }
            encoderSurface?.release(); encoderSurface = null
            overlayBmp.recycle()
            thread.quitSafely()
            codecThread.quitSafely()
        }
    }

    // Send-on-change: render (and so encode) only when something changed, with a 1 s keep-alive floor.
    @Volatile private var newFrame = true
    @Volatile private var forceRender = true
    private var lastOverlayKey = ""
    private var lastRenderAt = 0L

    /** The encoder's last SPS/PPS (Annex-B), for a dash that connects after the encoder started. */
    @Volatile var codecConfig: ByteArray? = null
        private set

    fun requestKeyFrame() {
        forceRender = true   // an IDR needs a frame to go out
        runCatching { encoder?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) }
    }

    /** Saves Android Auto's whole latest 800x480 frame as a PNG (to measure button positions). */
    fun capture(file: java.io.File, done: (Boolean) -> Unit) = gl.post {
        if (!hasFrame) { done(false); return@post }
        var fb = 0; var tex = 0
        try {
            fbo(SRC_W, SRC_H).let { (f, t) -> fb = f; tex = t }
            target(fb, SRC_W, SRC_H)
            drawOes(0f, 0f, SRC_W.toFloat(), SRC_H.toFloat(), AaRect(0, 0, SRC_W, SRC_H), SRC_W, SRC_H)
            val buf = ByteBuffer.allocateDirect(SRC_W * SRC_H * 4).order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(0, 0, SRC_W, SRC_H, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
            val raw = Bitmap.createBitmap(SRC_W, SRC_H, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(buf) }
            val flip = android.graphics.Matrix().apply { preScale(1f, -1f) }
            val bmp = Bitmap.createBitmap(raw, 0, 0, SRC_W, SRC_H, flip, false)
            file.parentFile?.mkdirs()
            file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            raw.recycle(); bmp.recycle()
            done(true)
        } catch (e: Exception) {
            DebugLog.e(TAG, { "capture failed" }, e)
            done(false)
        } finally {
            target(0, WIDTH, HEIGHT)
            if (fb != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(fb), 0)
            if (tex != 0) GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
        }
    }

    // ── Decoder ─────────────────────────────────────────────────────────────────

    /** New Android Auto session: a fresh decoder onto the compositor's SurfaceTexture. */
    fun startDecoder() {
        stopDecoder()
        val target = decoderSurface ?: run { DebugLog.w(TAG) { "no decoder surface yet" }; return }
        val format = MediaFormat.createVideoFormat(MIME, SRC_W, SRC_H)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        val codec = MediaCodec.createDecoderByType(MIME)
        codec.setCallback(object : MediaCodec.Callback() {
            override fun onInputBufferAvailable(c: MediaCodec, index: Int) {
                synchronized(decoderLock) {
                    if (decoder !== c) return
                    val data = pending.removeFirstOrNull()
                    if (data != null) queue(c, index, data) else freeInputs.addLast(index)
                }
            }
            override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                runCatching { c.releaseOutputBuffer(index, info.size > 0) }
            }
            override fun onError(c: MediaCodec, e: MediaCodec.CodecException) {
                DebugLog.w(TAG) { "decoder error: ${e.diagnosticInfo}" }
            }
            override fun onOutputFormatChanged(c: MediaCodec, format: MediaFormat) = Unit
        }, codecHandler)
        try {
            codec.configure(format, target, null, 0)
        } catch (e: Exception) {
            codec.reset()
            codec.configure(MediaFormat.createVideoFormat(MIME, SRC_W, SRC_H), target, null, 0)
        }
        synchronized(decoderLock) {
            freeInputs.clear(); pending.clear()
            decoder = codec
        }
        codec.start()
    }

    fun stopDecoder() {
        val codec = synchronized(decoderLock) { decoder.also { decoder = null; freeInputs.clear(); pending.clear() } }
        showAa = false
        hasFrame = false
        codec?.let { runCatching { it.stop() }; runCatching { it.release() } }
    }

    /** One H.264 access unit from Android Auto. */
    fun feed(data: ByteArray, offset: Int, length: Int) {
        val unit = data.copyOfRange(offset, offset + length)
        synchronized(decoderLock) {
            val codec = decoder ?: return
            val index = freeInputs.removeFirstOrNull()
            if (index != null) { queue(codec, index, unit); return }
            if (pending.size >= MAX_PENDING) pending.clear()
            pending.addLast(unit)
        }
    }

    private fun queue(codec: MediaCodec, index: Int, unit: ByteArray) {
        try {
            val buf = codec.getInputBuffer(index) ?: return
            buf.clear()
            val n = minOf(unit.size, buf.capacity())
            buf.put(unit, 0, n)
            val flags = if (onlyParameterSets(unit)) MediaCodec.BUFFER_FLAG_CODEC_CONFIG else 0
            codec.queueInputBuffer(index, 0, n, System.nanoTime() / 1000, flags)
        } catch (e: Exception) {
            DebugLog.w(TAG) { "decoder input failed: ${e.message}" }
        }
    }

    private fun onlyParameterSets(unit: ByteArray): Boolean {
        var i = 0
        var seen = false
        while (i + 3 < unit.size) {
            if (unit[i].toInt() == 0 && unit[i + 1].toInt() == 0 && unit[i + 2].toInt() == 1) {
                val type = unit[i + 3].toInt() and 0x1F
                if (type != 7 && type != 8) return false
                seen = true
                i += 3
            } else i++
        }
        return seen
    }

    // ── Encoder and GL setup ────────────────────────────────────────────────────

    private fun setupEncoder() {
        val format = MediaFormat.createVideoFormat(MIME, WIDTH, HEIGHT).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
            setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel41)
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
            // SPS/PPS with every keyframe: the dash can join (or rejoin after a drop) at any IDR.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1)
        }
        val codec = hardwareEncoder()?.let { MediaCodec.createByCodecName(it) } ?: MediaCodec.createEncoderByType(MIME)
        codec.setCallback(object : MediaCodec.Callback() {
            override fun onInputBufferAvailable(c: MediaCodec, index: Int) = Unit
            override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                try {
                    if (info.size > 0) {
                        val buf = c.getOutputBuffer(index)
                        if (buf != null) {
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            val bytes = ByteArray(info.size).also { buf.get(it) }
                            // Kept: the encoder sends its SPS/PPS once, at start (for the phone preview, long
                            // before the dash connects); a dash joining later is given them first (codecConfig).
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) codecConfig = bytes
                            onEncoded(bytes, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
                        }
                    }
                } catch (e: Exception) {
                    DebugLog.w(TAG) { "encoder output failed: $e" }
                } finally {
                    runCatching { c.releaseOutputBuffer(index, false) }
                }
            }
            override fun onError(c: MediaCodec, e: MediaCodec.CodecException) {
                DebugLog.w(TAG) { "encoder error: ${e.diagnosticInfo}" }
            }
            override fun onOutputFormatChanged(c: MediaCodec, format: MediaFormat) = Unit
        }, codecHandler)
        val lowLatency = MediaFormat(format).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setInteger(MediaFormat.KEY_LATENCY, 1)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
        }
        try {
            codec.configure(lowLatency, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        } catch (e: Exception) {
            codec.reset()
            format.removeKey(MediaFormat.KEY_BITRATE_MODE)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
        encoderSurface = codec.createInputSurface()
        codec.start()
        encoder = codec
    }

    /** A hardware AVC encoder that handles the dash's odd 526x300 size; software heats phones. */
    private fun hardwareEncoder(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { info ->
            info.isEncoder && info.isHardwareAccelerated && !info.isSoftwareOnly &&
                info.supportedTypes.any { it.equals(MIME, true) } &&
                runCatching { info.getCapabilitiesForType(MIME).videoCapabilities?.isSizeSupported(WIDTH, HEIGHT) == true }
                    .getOrDefault(false)
        }?.name
    }

    private fun setupEgl() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize failed" }
        val attribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE)
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, count, 0) && count[0] > 0) { "no EGL config" }
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        surface = EGL14.eglCreateWindowSurface(display, configs[0], encoderSurface, intArrayOf(EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "eglMakeCurrent failed" }
    }

    private fun setupGl() {
        oesProg = program(VS, FS_OES)
        texProg = program(VS, FS_2D)
        overlayProg = program(VS, FS_OVERLAY)
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        oesTex = tex[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        surfaceTexture = SurfaceTexture(oesTex).apply {
            setDefaultBufferSize(SRC_W, SRC_H)
            setOnFrameAvailableListener({ st ->
                runCatching {
                    st.updateTexImage()
                    st.getTransformMatrix(stMatrix)
                    hasFrame = true
                    showAa = true
                    newFrame = true
                }
            }, gl)
        }
        decoderSurface = Surface(surfaceTexture)
        val (fb, ft) = fbo(bgW, bgH); bgFbo = fb; bgTex = ft
        previewFbo = fbo(PREVIEW_W, PREVIEW_H).first
        overlayTex = newTexture()
        waitingTex = newTexture()
    }

    private fun newTexture(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
        texParams()
        return ids[0]
    }

    private fun fbo(w: Int, h: Int): Pair<Int, Int> {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val tex = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        texParams()
        GLES20.glGenFramebuffers(1, ids, 0)
        val fb = ids[0]
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fb)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        return fb to tex
    }

    private fun texParams() {
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    /** The card shown while Android Auto isn't connected; redrawn only when its text changes. */
    private fun updateWaitingCard() {
        val (title, hint) = waitingText()
        val key = "$title|$hint"
        if (key == waitingKey) return
        waitingKey = key
        val bmp = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply {
            drawColor(Color.rgb(0x10, 0x18, 0x20))
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 22f; textAlign = Paint.Align.CENTER }
            drawText(title, WIDTH / 2f, if (hint.isEmpty()) 160f else 150f, p)
            if (hint.isNotEmpty()) {
                p.textSize = 14f; p.color = Color.rgb(0x9A, 0xA3, 0xAD)
                drawText(hint, WIDTH / 2f, 178f, p)
            }
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, waitingTex)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        bmp.recycle()
    }

    private fun program(vs: String, fs: String): Int {
        fun shader(type: Int, src: String) = GLES20.glCreateShader(type).also {
            GLES20.glShaderSource(it, src)
            GLES20.glCompileShader(it)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(it, GLES20.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "shader: ${GLES20.glGetShaderInfoLog(it)}" }
        }
        return GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, shader(GLES20.GL_VERTEX_SHADER, vs))
            GLES20.glAttachShader(it, shader(GLES20.GL_FRAGMENT_SHADER, fs))
            GLES20.glLinkProgram(it)
        }
    }

    // ── Per output frame ────────────────────────────────────────────────────────

    private fun onTick() {
        if (!running) return
        val period = 1000L / fps.coerceIn(1, 15)
        try {
            val now = SystemClock.uptimeMillis()
            val key = runCatching { overlayKey() }.getOrDefault("")
            // Nothing new from Android Auto and our overlay unchanged: skip the frame (no encode, no Wi-Fi, no
            // decode on the dash). Still one frame a second so the dash's decoder never starves.
            val dirty = newFrame || forceRender || key != lastOverlayKey || now - lastRenderAt >= KEEPALIVE_MS
            if (dirty) {
                newFrame = false; forceRender = false; lastOverlayKey = key; lastRenderAt = now
                render()
            }
        } catch (e: Exception) {
            DebugLog.w(TAG) { "render failed: $e" }
        }
        nextTickAt = maxOf(nextTickAt + period, SystemClock.uptimeMillis() + 5)
        gl.postAtTime(::onTick, nextTickAt)
    }

    private fun render() {
        target(0, WIDTH, HEIGHT)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        if (showAa && hasFrame) {
            composite(geometry())
            overlay()
        } else {
            updateWaitingCard()
            draw2d(waitingTex, AaRect(0, 0, WIDTH, HEIGHT), flipV = true)
        }
        // Phone preview ~3 times a second (was once): smooth enough to follow, cheap to read back.
        if (onPreview != null && tick++ % (fps.coerceIn(1, 15) / 3).coerceAtLeast(1) == 0L) preview()
        EGLExt.eglPresentationTimeANDROID(display, surface, System.nanoTime())
        EGL14.eglSwapBuffers(display, surface)
    }

    private fun composite(g: AaGeometry) {
        val crop = g.crop
        if (g.blurFill) {
            // The crop scaled to cover the frame, shrunk to a quarter, blurred and dimmed.
            val s = maxOf(WIDTH.toFloat() / crop.w, HEIGHT.toFloat() / crop.h)
            val vw = WIDTH / s; val vh = HEIGHT / s
            target(bgFbo, bgW, bgH)
            drawOes(crop.x + (crop.w - vw) / 2, crop.y + (crop.h - vh) / 2, vw, vh, AaRect(0, 0, bgW, bgH), bgW, bgH)
            target(0, WIDTH, HEIGHT)
            draw2d(bgTex, AaRect(0, 0, WIDTH, HEIGHT), step = 1.5f, bright = -0.08f)
        }
        drawOes(crop.x.toFloat(), crop.y.toFloat(), crop.w.toFloat(), crop.h.toFloat(), g.dst, WIDTH, HEIGHT)
    }

    /** OpenDash's own status strip and dock, drawn with Canvas and blended over the map. */
    private fun overlay() {
        overlayCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        drawOverlay(overlayCanvas, WIDTH, HEIGHT)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTex)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, overlayBmp, 0)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glUseProgram(overlayProg)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(overlayProg, "uTex"), 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(overlayProg, "uTexM"), 1, false, identity, 0)
        drawQuad(overlayProg, AaRect(0, 0, WIDTH, HEIGHT), WIDTH, HEIGHT, 0f, 0f, 1f, 1f)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    /**
     * The app's preview: the same picture as the dash frame, drawn again at 2x into its own buffer (Android Auto's
     * 800x480 has more detail than the 526x300 frame) and read back. Falls back to the dash frame itself when the
     * layout needs the blurred background (CLASSIC) or Android Auto is not showing yet.
     */
    private fun preview() {
        try {
            val g = geometry()
            val sharp = showAa && hasFrame && !g.blurFill && previewFbo != 0
            val w = if (sharp) PREVIEW_W else WIDTH
            val h = if (sharp) PREVIEW_H else HEIGHT
            if (sharp) {
                target(previewFbo, PREVIEW_W, PREVIEW_H)
                GLES20.glClearColor(0f, 0f, 0f, 1f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                oesSpread = false
                composite(g)   // coordinates stay in dash px; only the viewport is bigger
                oesSpread = true
                overlay()
            }
            previewBuf.clear()
            GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, previewBuf)
            if (sharp) target(0, WIDTH, HEIGHT)
            val raw = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(previewBuf) }
            val flip = android.graphics.Matrix().apply { preScale(1f, -1f) }
            val bmp = Bitmap.createBitmap(raw, 0, 0, w, h, flip, false)
            raw.recycle()
            onPreview?.invoke(bmp)
        } catch (e: Exception) {
            target(0, WIDTH, HEIGHT)
            DebugLog.w(TAG) { "preview failed: $e" }
        }
    }

    private fun target(fbo: Int, w: Int, h: Int) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glViewport(0, 0, w, h)
    }

    /** Draws AA frame rect (sx, sy, sw, sh) into [dst] (pixels, top-left origin) of a w x h target. */
    private fun drawOes(sx: Float, sy: Float, sw: Float, sh: Float, dst: AaRect, w: Int, h: Int) {
        GLES20.glUseProgram(oesProg)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(oesProg, "uTex"), 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(oesProg, "uTexM"), 1, false, stMatrix, 0)
        // Spread in texture units: ~0.38 of a source pixel each way when shrinking, none when not.
        val k = if (oesSpread) 0.38f else 0f
        GLES20.glUniform2f(GLES20.glGetUniformLocation(oesProg, "uSpread"), k / SRC_W, k / SRC_H)
        drawQuad(oesProg, dst, w, h, sx / SRC_W, 1f - sy / SRC_H, (sx + sw) / SRC_W, 1f - (sy + sh) / SRC_H)
    }

    /** Draws a whole 2D texture into [dst] of the dash frame. flipV for bitmaps (row 0 at the top). */
    private fun draw2d(tex: Int, dst: AaRect, step: Float = 0f, bright: Float = 0f, flipV: Boolean = false) {
        GLES20.glUseProgram(texProg)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(texProg, "uTex"), 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(texProg, "uTexM"), 1, false, identity, 0)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(texProg, "uStep"), step / bgW, step / bgH)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(texProg, "uBright"), bright)
        if (flipV) drawQuad(texProg, dst, WIDTH, HEIGHT, 0f, 0f, 1f, 1f) else drawQuad(texProg, dst, WIDTH, HEIGHT, 0f, 1f, 1f, 0f)
    }

    private fun drawQuad(prog: Int, dst: AaRect, w: Int, h: Int, u0: Float, vTop: Float, u1: Float, vBottom: Float) {
        val x0 = dst.x * 2f / w - 1f
        val x1 = (dst.x + dst.w) * 2f / w - 1f
        val yTop = 1f - dst.y * 2f / h
        val yBottom = 1f - (dst.y + dst.h) * 2f / h
        quad.clear()
        quad.put(floatArrayOf(
            x0, yTop, u0, vTop,
            x0, yBottom, u0, vBottom,
            x1, yTop, u1, vTop,
            x1, yBottom, u1, vBottom))
        val pos = GLES20.glGetAttribLocation(prog, "aPos")
        val tex = GLES20.glGetAttribLocation(prog, "aTex")
        quad.position(0)
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glEnableVertexAttribArray(pos)
        quad.position(2)
        GLES20.glVertexAttribPointer(tex, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glEnableVertexAttribArray(tex)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }
}
