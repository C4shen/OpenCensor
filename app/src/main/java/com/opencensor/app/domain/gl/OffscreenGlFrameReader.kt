package com.opencensor.app.domain.gl

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Offscreen EGL14 + GLES20 helper that receives decoded frames from [android.media.MediaCodec]
 * via an OES [SurfaceTexture], applies the hardware orientation/crop matrix, renders into a
 * downscaled `(width x height)` FBO, and reads upright RGBA pixels into a [Bitmap].
 */
internal class OffscreenGlFrameReader(
    private val width: Int,
    private val height: Int
) : AutoCloseable {
    init {
        require(width > 0 && height > 0) {
            "OffscreenGlFrameReader requires positive dimensions, got ${width}x${height}"
        }
    }

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var oesTexId: Int = 0
    private var fboId: Int = 0
    private var fboTexId: Int = 0
    private var programId: Int = 0

    private var aPositionLoc: Int = -1
    private var aTexCoordLoc: Int = -1
    private var uTexMatrixLoc: Int = -1
    private var uTexSamplerLoc: Int = -1

    private val posBuffer: FloatBuffer = GlShaderUtils.createFloatBuffer(GlShaderUtils.QUAD_POSITIONS)
    private val flippedYTexBuffer: FloatBuffer =
        GlShaderUtils.createFloatBuffer(GlShaderUtils.TEX_COORDS_FLIP_Y)
    private val texMatrix = FloatArray(16)
    private val pixelReadBuffer: ByteBuffer =
        ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())

    private val glThread: HandlerThread = HandlerThread("OpenCensorOffscreenGl").apply { start() }
    private val glHandler: Handler = Handler(glThread.looper)

    private val callbackThread: HandlerThread = HandlerThread("OpenCensorFrameCallback").apply { start() }
    private val callbackHandler: Handler = Handler(callbackThread.looper)

    private val released = AtomicBoolean(false)
    private val frameLock = Any()
    private var expectedFrameSeq: Long = 0L
    private var availableFrameSeq: Long = 0L
    private var pendingFrameSignal: CompletableDeferred<Unit>? = null

    private lateinit var surfaceTexture: SurfaceTexture
    lateinit var surface: Surface
        private set

    init {
        try {
            runOnGlThread {
                initEgl()
                initGlObjects()
                val st = SurfaceTexture(oesTexId).apply {
                    setOnFrameAvailableListener({
                        val toComplete: CompletableDeferred<Unit>?
                        synchronized(frameLock) {
                            availableFrameSeq++
                            toComplete = if (availableFrameSeq >= expectedFrameSeq) {
                                pendingFrameSignal?.also { pendingFrameSignal = null }
                            } else {
                                null
                            }
                        }
                        toComplete?.complete(Unit)
                    }, callbackHandler)
                }
                surfaceTexture = st
                surface = Surface(st)
            }
        } catch (t: Throwable) {
            close()
            throw t
        }
    }

    private fun <T> runOnGlThread(block: () -> T): T {
        if (released.get()) {
            throw IllegalStateException("OffscreenGlFrameReader is closed")
        }
        if (Looper.myLooper() == glThread.looper) {
            return block()
        }
        val latch = CountDownLatch(1)
        val resultRef = AtomicReference<T?>(null)
        val errorRef = AtomicReference<Throwable?>(null)
        val posted = glHandler.post {
            try {
                resultRef.set(block())
            } catch (t: Throwable) {
                errorRef.set(t)
            } finally {
                latch.countDown()
            }
        }
        if (!posted) {
            throw IllegalStateException("Offscreen GL thread is not active")
        }
        latch.await()
        errorRef.get()?.let { throw it }
        @Suppress("UNCHECKED_CAST")
        return resultRef.get() as T
    }

    fun prepareForNewFrame() {
        synchronized(frameLock) {
            expectedFrameSeq = availableFrameSeq + 1L
            pendingFrameSignal?.cancel()
            pendingFrameSignal = CompletableDeferred()
        }
    }

    suspend fun awaitAndReadFrame(targetBitmap: Bitmap): Boolean {
        require(!targetBitmap.isRecycled && targetBitmap.width == width && targetBitmap.height == height) {
            "targetBitmap must be unrecycled ${width}x${height}"
        }
        val signal: CompletableDeferred<Unit>? = synchronized(frameLock) {
            if (availableFrameSeq >= expectedFrameSeq) {
                pendingFrameSignal = null
                null
            } else {
                pendingFrameSignal ?: CompletableDeferred<Unit>().also { pendingFrameSignal = it }
            }
        }
        if (signal != null) {
            val arrived = withTimeoutOrNull(450L) {
                signal.await()
                true
            } ?: false
            if (!arrived) return false
        }
        if (released.get()) return false

        return runOnGlThread {
            makeCurrent()
            surfaceTexture.updateTexImage()
            surfaceTexture.getTransformMatrix(texMatrix)

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId)
            GLES20.glViewport(0, 0, width, height)

            GLES20.glUseProgram(programId)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
            GLES20.glUniform1i(uTexSamplerLoc, 0)
            GLES20.glUniformMatrix4fv(uTexMatrixLoc, 1, false, texMatrix, 0)

            posBuffer.position(0)
            GLES20.glEnableVertexAttribArray(aPositionLoc)
            GLES20.glVertexAttribPointer(aPositionLoc, 2, GLES20.GL_FLOAT, false, 0, posBuffer)

            flippedYTexBuffer.position(0)
            GLES20.glEnableVertexAttribArray(aTexCoordLoc)
            GLES20.glVertexAttribPointer(aTexCoordLoc, 2, GLES20.GL_FLOAT, false, 0, flippedYTexBuffer)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            GLES20.glDisableVertexAttribArray(aPositionLoc)
            GLES20.glDisableVertexAttribArray(aTexCoordLoc)

            pixelReadBuffer.position(0)
            GLES20.glReadPixels(
                0,
                0,
                width,
                height,
                GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE,
                pixelReadBuffer
            )
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GlShaderUtils.checkGlError("awaitAndReadFrame")

            pixelReadBuffer.position(0)
            targetBitmap.copyPixelsFromBuffer(pixelReadBuffer)
            true
        }
    }

    private fun initEgl() {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) {
            throw IllegalStateException("Unable to get EGL14 display")
        }
        val version = IntArray(2)
        if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
            throw IllegalStateException("Unable to initialize EGL14")
        }

        val attribList = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, 1, numConfigs, 0) ||
            numConfigs[0] <= 0
        ) {
            throw IllegalStateException("Unable to find suitable EGLConfig")
        }
        val config = configs[0]!!

        val contextAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
            EGL14.EGL_NONE
        )
        eglContext = EGL14.eglCreateContext(eglDisplay, config, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
        if (eglContext == EGL14.EGL_NO_CONTEXT) {
            throw IllegalStateException("Failed to create EGLContext")
        }

        val surfaceAttribs = intArrayOf(
            EGL14.EGL_WIDTH, width,
            EGL14.EGL_HEIGHT, height,
            EGL14.EGL_NONE
        )
        eglSurface = EGL14.eglCreatePbufferSurface(eglDisplay, config, surfaceAttribs, 0)
        if (eglSurface == EGL14.EGL_NO_SURFACE) {
            throw IllegalStateException("Failed to create Pbuffer EGLSurface")
        }

        makeCurrent()
    }

    private fun makeCurrent() {
        if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
            throw IllegalStateException("eglMakeCurrent failed")
        }
    }

    private fun initGlObjects() {
        programId = GlShaderUtils.linkProgram(
            vertexShaderSource = VERTEX_SHADER,
            fragmentShaderSource = FRAGMENT_SHADER
        )

        aPositionLoc = GLES20.glGetAttribLocation(programId, "aPosition")
        aTexCoordLoc = GLES20.glGetAttribLocation(programId, "aTexCoord")
        uTexMatrixLoc = GLES20.glGetUniformLocation(programId, "uTexMatrix")
        uTexSamplerLoc = GLES20.glGetUniformLocation(programId, "uTexSampler")

        // 1. External OES texture for SurfaceTexture
        val texIds = IntArray(2)
        GLES20.glGenTextures(2, texIds, 0)
        oesTexId = texIds[0]
        fboTexId = texIds[1]

        GlShaderUtils.configureLinearClampTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)

        // 2. Destination 2D texture + FBO for scaled upright frame readout
        GlShaderUtils.configureLinearClampTexture(GLES20.GL_TEXTURE_2D, fboTexId)
        GlShaderUtils.allocateRgbaTextureStorage(fboTexId, width, height)
        fboId = GlShaderUtils.createFboForTexture2D(fboTexId)
    }

    override fun close() = release()

    fun release() {
        if (!released.compareAndSet(false, true)) return
        val pending: CompletableDeferred<Unit>?
        synchronized(frameLock) {
            pending = pendingFrameSignal
            pendingFrameSignal = null
        }
        pending?.cancel()
        if (::surfaceTexture.isInitialized) {
            runCatching { surfaceTexture.setOnFrameAvailableListener(null) }
        }
        if (::surface.isInitialized) {
            runCatching { surface.release() }
        }
        runCatching { callbackThread.quitSafely() }

        // Tear down GL objects & EGL context on GL thread before releasing SurfaceTexture
        if (Looper.myLooper() == glThread.looper) {
            cleanupEglOnGlThread()
        } else {
            val cleanupLatch = CountDownLatch(1)
            val posted = glHandler.post {
                cleanupEglOnGlThread()
                cleanupLatch.countDown()
            }
            if (posted) {
                runCatching { cleanupLatch.await(500L, TimeUnit.MILLISECONDS) }
            }
        }
        if (::surfaceTexture.isInitialized) {
            runCatching { surfaceTexture.release() }
        }
        runCatching { glThread.quitSafely() }
    }

    private fun cleanupEglOnGlThread() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            runCatching {
                makeCurrent()
                if (fboId != 0) {
                    GLES20.glDeleteFramebuffers(1, intArrayOf(fboId), 0)
                    fboId = 0
                }
                if (oesTexId != 0 || fboTexId != 0) {
                    GLES20.glDeleteTextures(2, intArrayOf(oesTexId, fboTexId), 0)
                    oesTexId = 0
                    fboTexId = 0
                }
                if (programId != 0) {
                    GLES20.glDeleteProgram(programId)
                    programId = 0
                }
            }
            EGL14.eglMakeCurrent(
                eglDisplay,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT
            )
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, eglSurface)
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
            }
            // Do not call EGL14.eglTerminate(EGL_DEFAULT_DISPLAY): Android HWUI shares
            // EGL_DEFAULT_DISPLAY process-wide for UI rendering.
        }
        eglDisplay = EGL14.EGL_NO_DISPLAY
        eglContext = EGL14.EGL_NO_CONTEXT
        eglSurface = EGL14.EGL_NO_SURFACE
    }

    companion object {
        private const val VERTEX_SHADER = """
            attribute vec2 aPosition;
            attribute vec2 aTexCoord;
            uniform mat4 uTexMatrix;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                vTexCoord = (uTexMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
            }
        """

        private const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES uTexSampler;
            void main() {
                gl_FragColor = texture2D(uTexSampler, vTexCoord);
            }
        """
    }
}
