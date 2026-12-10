package io.blackbox.srt.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils as AndroidGLUtils
import android.opengl.Matrix
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Surface
import io.github.thibaultbee.streampack.core.elements.processing.video.ISurfaceProcessor
import io.github.thibaultbee.streampack.core.elements.processing.video.ISurfaceProcessorInternal
import io.github.thibaultbee.streampack.core.elements.processing.video.outputs.ISurfaceOutput
import io.github.thibaultbee.streampack.core.elements.processing.video.outputs.SurfaceOutput
import io.github.thibaultbee.streampack.core.elements.utils.av.video.DynamicRangeProfile
import io.github.thibaultbee.streampack.core.elements.utils.time.TimeProvider
import io.github.thibaultbee.streampack.core.elements.utils.time.Timebase
import io.github.thibaultbee.streampack.core.elements.utils.time.VideoTimebaseConverter
import io.github.thibaultbee.streampack.core.pipelines.IVideoDispatcherProvider
import io.github.thibaultbee.streampack.core.pipelines.utils.HandlerThreadExecutor
import io.github.thibaultbee.streampack.core.utils.InternalStreamPackApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

data class ViewportRect(val x: Int, val y: Int, val width: Int, val height: Int)

internal fun computeAspectFitViewport(
    surfaceWidth: Int,
    surfaceHeight: Int,
    contentWidth: Int,
    contentHeight: Int
): ViewportRect {
    if (surfaceWidth <= 0 || surfaceHeight <= 0 || contentWidth <= 0 || contentHeight <= 0) {
        return ViewportRect(0, 0, surfaceWidth.coerceAtLeast(1), surfaceHeight.coerceAtLeast(1))
    }
    val surfaceAspect = surfaceWidth.toFloat() / surfaceHeight.toFloat()
    val contentAspect = contentWidth.toFloat() / contentHeight.toFloat()
    return if (surfaceAspect > contentAspect) {
        val vpH = surfaceHeight
        val vpW = (surfaceHeight * contentAspect).roundToInt().coerceIn(1, surfaceWidth)
        val vpX = (surfaceWidth - vpW) / 2
        ViewportRect(vpX, 0, vpW, vpH)
    } else {
        val vpW = surfaceWidth
        val vpH = (surfaceWidth / contentAspect).roundToInt().coerceIn(1, surfaceHeight)
        val vpY = (surfaceHeight - vpH) / 2
        ViewportRect(0, vpY, vpW, vpH)
    }
}

@OptIn(InternalStreamPackApi::class)
class WatermarkSurfaceProcessorFactory(
    private val bitmapRenderer: WatermarkBitmapRenderer,
    private val isWatermarkEnabled: () -> Boolean,
    private val onProcessorCreated: (WatermarkSurfaceProcessor) -> Unit = {}
) : ISurfaceProcessor.Factory {
    override fun create(
        context: Context,
        dynamicRangeProfile: DynamicRangeProfile,
        dispatcherProvider: IVideoDispatcherProvider
    ): ISurfaceProcessorInternal {
        return WatermarkSurfaceProcessor(
            glExecutor = dispatcherProvider.createVideoHandlerExecutor("WatermarkGL"),
            bitmapRenderer = bitmapRenderer,
            isWatermarkEnabled = isWatermarkEnabled
        ).also(onProcessorCreated)
    }
}

/**
 * Zero-copy OpenGL ES 2.0 [ISurfaceProcessorInternal] implementation that composites
 * the camera OES texture and the dirty-updated watermark RGBA texture in a single pass
 * directly into each encoder/preview [EGLSurface].
 */
@OptIn(InternalStreamPackApi::class)
class WatermarkSurfaceProcessor(
    private val glExecutor: HandlerThreadExecutor,
    private val bitmapRenderer: WatermarkBitmapRenderer,
    private val isWatermarkEnabled: () -> Boolean
) : ISurfaceProcessorInternal, SurfaceTexture.OnFrameAvailableListener {

    private data class InputEntry(
        val surface: Surface,
        val surfaceTexture: SurfaceTexture,
        val oesTexId: Int,
        var timebaseConverter: VideoTimebaseConverter
    )

    private data class OutputEntry(
        val surfaceOutput: ISurfaceOutput,
        val eglSurface: EGLSurface,
        val width: Int,
        val height: Int
    )

    private data class PreviewEntry(
        val surface: Surface,
        val eglSurface: EGLSurface,
        var width: Int,
        var height: Int
    )

    private object SystemTimeProvider : TimeProvider {
        override fun uptimeNs(): Long = SystemClock.uptimeMillis() * 1_000_000L
        override fun realtimeNs(): Long = SystemClock.elapsedRealtimeNanos()
    }

    @Volatile
    override var isMuted: Boolean = false

    private val released = AtomicBoolean(false)

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglConfig: EGLConfig? = null
    private var pbufferSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var oesProgram = 0
    private var oesPosLoc = -1
    private var oesTexCoordLoc = -1
    private var oesTexMatrixLoc = -1
    private var oesSamplerLoc = -1

    private var overlayProgram = 0
    private var overlayPosLoc = -1
    private var overlayTexCoordLoc = -1
    private var overlaySamplerLoc = -1
    private var overlayTexId = 0
    private var uploadedBitmapVersion = -1L

    private val texMatrix = FloatArray(16)
    private val outMatrix = FloatArray(16)
    private val previewMatrix = FloatArray(16)

    private val inputs = mutableListOf<InputEntry>()
    private val outputs = mutableMapOf<Surface, OutputEntry>()
    private var previewEntry: PreviewEntry? = null

    private val fullVertexBuf: FloatBuffer = createFloatBuffer(
        floatArrayOf(
            -1f, -1f,
            1f, -1f,
            -1f, 1f,
            1f, 1f
        )
    )
    private val fullTexBuf: FloatBuffer = createFloatBuffer(
        floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 1f
        )
    )
    private val overlayPosCoords = FloatArray(8)
    private val overlayPosBuf: FloatBuffer = createFloatBuffer(overlayPosCoords)
    private val overlayTexBuf: FloatBuffer = createFloatBuffer(
        floatArrayOf(
            0f, 1f,
            1f, 1f,
            0f, 0f,
            1f, 0f
        )
    )

    init {
        runOnGlThreadSync {
            initEgl()
            initPrograms()
        }
    }

    override fun createInputSurface(surfaceSize: Size, timebase: Timebase): Surface {
        check(!released.get()) { "WatermarkSurfaceProcessor is released" }
        return runOnGlThreadSync {
            makePbufferCurrent()
            val texIds = IntArray(1)
            GLES20.glGenTextures(1, texIds, 0)
            val oesTexId = texIds[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
            GLES20.glTexParameteri(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_MIN_FILTER,
                GLES20.GL_LINEAR
            )
            GLES20.glTexParameteri(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_MAG_FILTER,
                GLES20.GL_LINEAR
            )
            GLES20.glTexParameteri(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_WRAP_S,
                GLES20.GL_CLAMP_TO_EDGE
            )
            GLES20.glTexParameteri(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_WRAP_T,
                GLES20.GL_CLAMP_TO_EDGE
            )

            val st = SurfaceTexture(oesTexId).apply {
                setDefaultBufferSize(surfaceSize.width, surfaceSize.height)
                setOnFrameAvailableListener(this@WatermarkSurfaceProcessor, glExecutor.handler)
            }
            val surface = Surface(st)
            inputs.add(
                InputEntry(
                    surface = surface,
                    surfaceTexture = st,
                    oesTexId = oesTexId,
                    timebaseConverter = VideoTimebaseConverter(timebase, SystemTimeProvider)
                )
            )
            surface
        }
    }

    override fun removeInputSurface(surface: Surface) {
        if (released.get()) return
        glExecutor.post {
            val iter = inputs.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                if (entry.surface == surface) {
                    iter.remove()
                    releaseInputEntry(entry)
                }
            }
        }
    }

    override fun setTimebase(surface: Surface, timebase: Timebase) {
        if (released.get()) return
        glExecutor.post {
            inputs.firstOrNull { it.surface == surface }?.let {
                it.timebaseConverter = VideoTimebaseConverter(timebase, SystemTimeProvider)
            }
        }
    }

    override fun addOutputSurface(surfaceOutput: ISurfaceOutput) {
        check(!released.get()) { "WatermarkSurfaceProcessor is released" }
        glExecutor.post {
            if (released.get()) return@post
            val target = surfaceOutput.targetSurface
            if (outputs.containsKey(target) || !target.isValid) return@post
            val eglSurface = createWindowSurface(target) ?: return@post
            val w = querySurface(eglSurface, EGL14.EGL_WIDTH).coerceAtLeast(1)
            val h = querySurface(eglSurface, EGL14.EGL_HEIGHT).coerceAtLeast(1)
            outputs[target] = OutputEntry(surfaceOutput, eglSurface, w, h)
        }
    }

    override fun removeOutputSurface(surfaceOutput: ISurfaceOutput) {
        removeOutputSurface(surfaceOutput.targetSurface)
    }

    override fun removeOutputSurface(surface: Surface) {
        if (released.get()) return
        glExecutor.post {
            outputs.remove(surface)?.let { destroyOutputEntry(it) }
        }
    }

    override fun removeAllOutputSurfaces() {
        if (released.get()) return
        glExecutor.post {
            val entries = outputs.values.toList()
            outputs.clear()
            entries.forEach { destroyOutputEntry(it) }
        }
    }

    fun attachPreviewSurface(surface: Surface, width: Int, height: Int) {
        if (released.get()) return
        glExecutor.post {
            if (released.get() || !surface.isValid) return@post
            val existing = previewEntry
            if (existing?.surface === surface) {
                if (width > 0) existing.width = width
                if (height > 0) existing.height = height
                return@post
            }
            existing?.let { destroyPreviewEntry(it) }
            previewEntry = null
            val eglSurface = createWindowSurface(surface) ?: return@post
            val resolvedW = width.takeIf { it > 0 }
                ?: querySurface(eglSurface, EGL14.EGL_WIDTH).coerceAtLeast(1)
            val resolvedH = height.takeIf { it > 0 }
                ?: querySurface(eglSurface, EGL14.EGL_HEIGHT).coerceAtLeast(1)
            previewEntry = PreviewEntry(surface, eglSurface, resolvedW, resolvedH)
        }
    }

    fun updatePreviewSurfaceSize(surface: Surface, width: Int, height: Int) {
        if (released.get()) return
        glExecutor.post {
            val existing = previewEntry ?: return@post
            if (existing.surface === surface) {
                if (width > 0) existing.width = width
                if (height > 0) existing.height = height
            }
        }
    }

    fun detachPreviewSurfaceSync(surface: Surface) {
        if (released.get()) return
        if (Thread.currentThread() === glExecutor.handler.looper.thread) {
            if (previewEntry?.surface === surface) {
                previewEntry?.let { destroyPreviewEntry(it) }
                previewEntry = null
            }
            return
        }
        val task = FutureTask<Unit> {
            if (previewEntry?.surface === surface) {
                previewEntry?.let { destroyPreviewEntry(it) }
                previewEntry = null
            }
        }
        runCatching {
            glExecutor.post(task)
            task.get(500L, TimeUnit.MILLISECONDS)
        }.onFailure { t ->
            Log.w(TAG, "Timed out or failed detaching preview surface", t)
        }
    }

    override fun onFrameAvailable(surfaceTexture: SurfaceTexture) {
        if (released.get()) return
        val input = inputs.firstOrNull { it.surfaceTexture === surfaceTexture } ?: return

        try {
            if (EGL14.eglGetCurrentContext() == EGL14.EGL_NO_CONTEXT) {
                makePbufferCurrent()
            }
            surfaceTexture.updateTexImage()
            surfaceTexture.getTransformMatrix(texMatrix)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed updateTexImage", t)
            return
        }

        val ptsNs = input.timebaseConverter.convertToUptimeNs(surfaceTexture.timestamp)
        val drawOverlay = !isMuted && isWatermarkEnabled()
        val bitmapPair = if (drawOverlay) bitmapRenderer.acquireBitmap() else (null to uploadedBitmapVersion)

        val entries = outputs.values.toList()
        var referenceWidth = 0
        var referenceHeight = 0
        var hasReferenceMatrix = false

        for (entry in entries) {
            val so = entry.surfaceOutput
            if (so is SurfaceOutput && !so.isStreaming()) {
                continue
            }
            if (!so.targetSurface.isValid) {
                continue
            }

            try {
                if (!EGL14.eglMakeCurrent(eglDisplay, entry.eglSurface, entry.eglSurface, eglContext)) {
                    continue
                }
                GLES20.glViewport(0, 0, entry.width, entry.height)

                if (isMuted) {
                    GLES20.glClearColor(0f, 0f, 0f, 1f)
                    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                } else {
                    Matrix.setIdentityM(outMatrix, 0)
                    so.updateTransformMatrix(outMatrix, texMatrix)
                    if (!hasReferenceMatrix) {
                        System.arraycopy(outMatrix, 0, previewMatrix, 0, 16)
                        referenceWidth = entry.width
                        referenceHeight = entry.height
                        hasReferenceMatrix = true
                    }
                    drawOesFrame(input.oesTexId, outMatrix)
                    val bmp = bitmapPair.first
                    if (drawOverlay && bmp != null) {
                        uploadOverlayIfDirty(bmp, bitmapPair.second)
                        drawOverlayQuad(bmp.width, bmp.height, entry.width, entry.height)
                    }
                }

                EGLExt.eglPresentationTimeANDROID(eglDisplay, entry.eglSurface, ptsNs)
                EGL14.eglSwapBuffers(eglDisplay, entry.eglSurface)
            } catch (t: Throwable) {
                Log.w(TAG, "Frame render error", t)
            }
        }

        val preview = previewEntry
        if (preview != null) {
            renderPreviewFrame(
                preview = preview,
                input = input,
                entries = entries,
                hasReferenceMatrixInitial = hasReferenceMatrix,
                referenceWidthInitial = referenceWidth,
                referenceHeightInitial = referenceHeight,
                drawOverlay = drawOverlay,
                bitmapPair = bitmapPair
            )
        }
    }

    private fun renderPreviewFrame(
        preview: PreviewEntry,
        input: InputEntry,
        entries: List<OutputEntry>,
        hasReferenceMatrixInitial: Boolean,
        referenceWidthInitial: Int,
        referenceHeightInitial: Int,
        drawOverlay: Boolean,
        bitmapPair: Pair<Bitmap?, Long>
    ) {
        try {
            if (!preview.surface.isValid) {
                destroyPreviewEntry(preview)
                previewEntry = null
                return
            }

            var hasReferenceMatrix = hasReferenceMatrixInitial
            var referenceWidth = referenceWidthInitial
            var referenceHeight = referenceHeightInitial
            if (!hasReferenceMatrix) {
                val fallback = entries.firstOrNull()
                if (fallback != null) {
                    Matrix.setIdentityM(previewMatrix, 0)
                    fallback.surfaceOutput.updateTransformMatrix(previewMatrix, texMatrix)
                    referenceWidth = fallback.width
                    referenceHeight = fallback.height
                    hasReferenceMatrix = true
                }
            }
            if (!hasReferenceMatrix) return

            if (!EGL14.eglMakeCurrent(eglDisplay, preview.eglSurface, preview.eglSurface, eglContext)) {
                return
            }
            val surfaceW = querySurface(preview.eglSurface, EGL14.EGL_WIDTH).takeIf { it > 0 }
                ?: preview.width
            val surfaceH = querySurface(preview.eglSurface, EGL14.EGL_HEIGHT).takeIf { it > 0 }
                ?: preview.height

            GLES20.glViewport(0, 0, surfaceW, surfaceH)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

            val vp = computeAspectFitViewport(surfaceW, surfaceH, referenceWidth, referenceHeight)
            GLES20.glViewport(vp.x, vp.y, vp.width, vp.height)

            if (!isMuted) {
                drawOesFrame(input.oesTexId, previewMatrix)
                val bmp = bitmapPair.first
                if (drawOverlay && bmp != null) {
                    uploadOverlayIfDirty(bmp, bitmapPair.second)
                    drawOverlayQuad(bmp.width, bmp.height, referenceWidth, referenceHeight)
                }
            }

            if (!EGL14.eglSwapBuffers(eglDisplay, preview.eglSurface)) {
                if (EGL14.eglGetError() == EGL14.EGL_BAD_SURFACE) {
                    destroyPreviewEntry(preview)
                    previewEntry = null
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Preview frame render warning", t)
        } finally {
            runCatching { makePbufferCurrent() }
        }
    }

    override fun release() {
        if (!released.compareAndSet(false, true)) return
        try {
            runOnGlThreadSync {
                previewEntry?.let { destroyPreviewEntry(it) }
                previewEntry = null
                outputs.values.forEach { destroyOutputEntry(it) }
                outputs.clear()
                inputs.forEach { releaseInputEntry(it) }
                inputs.clear()
                releaseGl()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Release warning", t)
        } finally {
            glExecutor.quit()
        }
    }

    private fun drawOesFrame(oesTexId: Int, texTransform: FloatArray) {
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glUseProgram(oesProgram)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES20.glUniform1i(oesSamplerLoc, 0)
        GLES20.glUniformMatrix4fv(oesTexMatrixLoc, 1, false, texTransform, 0)

        GLES20.glEnableVertexAttribArray(oesPosLoc)
        GLES20.glVertexAttribPointer(oesPosLoc, 2, GLES20.GL_FLOAT, false, 0, fullVertexBuf)

        GLES20.glEnableVertexAttribArray(oesTexCoordLoc)
        GLES20.glVertexAttribPointer(oesTexCoordLoc, 2, GLES20.GL_FLOAT, false, 0, fullTexBuf)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(oesPosLoc)
        GLES20.glDisableVertexAttribArray(oesTexCoordLoc)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
    }

    private fun uploadOverlayIfDirty(bmp: Bitmap, version: Long) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTexId)
        if (version != uploadedBitmapVersion) {
            AndroidGLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
            uploadedBitmapVersion = version
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    private fun drawOverlayQuad(bmpW: Int, bmpH: Int, viewW: Int, viewH: Int) {
        val marginPx = 16f
        val maxFractionW = 0.90f
        val scale = minOf(1f, (viewW * maxFractionW - marginPx * 2f) / bmpW.coerceAtLeast(1))
        val drawW = bmpW * scale
        val drawH = bmpH * scale

        val leftNdc = -1f + (2f * marginPx / viewW)
        val rightNdc = leftNdc + (2f * drawW / viewW)
        val topNdc = 1f - (2f * marginPx / viewH)
        val bottomNdc = topNdc - (2f * drawH / viewH)

        overlayPosCoords[0] = leftNdc
        overlayPosCoords[1] = bottomNdc
        overlayPosCoords[2] = rightNdc
        overlayPosCoords[3] = bottomNdc
        overlayPosCoords[4] = leftNdc
        overlayPosCoords[5] = topNdc
        overlayPosCoords[6] = rightNdc
        overlayPosCoords[7] = topNdc
        overlayPosBuf.position(0)
        overlayPosBuf.put(overlayPosCoords)
        overlayPosBuf.position(0)

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        GLES20.glUseProgram(overlayProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTexId)
        GLES20.glUniform1i(overlaySamplerLoc, 0)

        GLES20.glEnableVertexAttribArray(overlayPosLoc)
        GLES20.glVertexAttribPointer(overlayPosLoc, 2, GLES20.GL_FLOAT, false, 0, overlayPosBuf)

        GLES20.glEnableVertexAttribArray(overlayTexCoordLoc)
        GLES20.glVertexAttribPointer(overlayTexCoordLoc, 2, GLES20.GL_FLOAT, false, 0, overlayTexBuf)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(overlayPosLoc)
        GLES20.glDisableVertexAttribArray(overlayTexCoordLoc)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun initEgl() {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(eglDisplay != EGL14.EGL_NO_DISPLAY) { "Unable to get EGL14 display" }
        val version = IntArray(2)
        check(EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
            "Unable to initialize EGL14"
        }

        val attribList = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        check(EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, 1, numConfigs, 0)) {
            "Unable to find RGB8888 recordable EGLConfig"
        }
        eglConfig = configs[0] ?: error("Null EGLConfig")

        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        check(eglContext != EGL14.EGL_NO_CONTEXT) { "Unable to create EGLContext" }

        val pbufAttribs = intArrayOf(
            EGL14.EGL_WIDTH, 1,
            EGL14.EGL_HEIGHT, 1,
            EGL14.EGL_NONE
        )
        pbufferSurface = EGL14.eglCreatePbufferSurface(eglDisplay, eglConfig, pbufAttribs, 0)
        check(pbufferSurface != EGL14.EGL_NO_SURFACE) { "Unable to create pbuffer surface" }
        makePbufferCurrent()
    }

    private fun initPrograms() {
        oesProgram = buildProgram(OES_VERTEX_SHADER, OES_FRAGMENT_SHADER)
        oesPosLoc = GLES20.glGetAttribLocation(oesProgram, "aPosition")
        oesTexCoordLoc = GLES20.glGetAttribLocation(oesProgram, "aTextureCoord")
        oesTexMatrixLoc = GLES20.glGetUniformLocation(oesProgram, "uTexMatrix")
        oesSamplerLoc = GLES20.glGetUniformLocation(oesProgram, "sTexture")

        overlayProgram = buildProgram(OVERLAY_VERTEX_SHADER, OVERLAY_FRAGMENT_SHADER)
        overlayPosLoc = GLES20.glGetAttribLocation(overlayProgram, "aPosition")
        overlayTexCoordLoc = GLES20.glGetAttribLocation(overlayProgram, "aTextureCoord")
        overlaySamplerLoc = GLES20.glGetUniformLocation(overlayProgram, "sTexture")

        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        overlayTexId = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTexId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    private fun createWindowSurface(surface: Surface): EGLSurface? {
        return try {
            val attribs = intArrayOf(EGL14.EGL_NONE)
            val s = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, surface, attribs, 0)
            if (s == EGL14.EGL_NO_SURFACE) null else s
        } catch (t: Throwable) {
            Log.w(TAG, "createWindowSurface failed", t)
            null
        }
    }

    private fun querySurface(surface: EGLSurface, what: Int): Int {
        val values = IntArray(1)
        EGL14.eglQuerySurface(eglDisplay, surface, what, values, 0)
        return values[0]
    }

    private fun makePbufferCurrent() {
        EGL14.eglMakeCurrent(eglDisplay, pbufferSurface, pbufferSurface, eglContext)
    }

    private fun destroyOutputEntry(entry: OutputEntry) {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY && entry.eglSurface != EGL14.EGL_NO_SURFACE) {
            makePbufferCurrent()
            EGL14.eglDestroySurface(eglDisplay, entry.eglSurface)
        }
    }

    private fun destroyPreviewEntry(entry: PreviewEntry) {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY && entry.eglSurface != EGL14.EGL_NO_SURFACE) {
            makePbufferCurrent()
            EGL14.eglDestroySurface(eglDisplay, entry.eglSurface)
        }
    }

    private fun releaseInputEntry(entry: InputEntry) {
        runCatching { entry.surfaceTexture.setOnFrameAvailableListener(null) }
        runCatching { entry.surface.release() }
        runCatching { entry.surfaceTexture.release() }
        if (entry.oesTexId != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(entry.oesTexId), 0)
        }
    }

    private fun releaseGl() {
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) return
        makePbufferCurrent()
        if (overlayTexId != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(overlayTexId), 0)
            overlayTexId = 0
        }
        if (oesProgram != 0) {
            GLES20.glDeleteProgram(oesProgram)
            oesProgram = 0
        }
        if (overlayProgram != 0) {
            GLES20.glDeleteProgram(overlayProgram)
            overlayProgram = 0
        }
        EGL14.eglMakeCurrent(
            eglDisplay,
            EGL14.EGL_NO_SURFACE,
            EGL14.EGL_NO_SURFACE,
            EGL14.EGL_NO_CONTEXT
        )
        if (pbufferSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglDestroySurface(eglDisplay, pbufferSurface)
            pbufferSurface = EGL14.EGL_NO_SURFACE
        }
        if (eglContext != EGL14.EGL_NO_CONTEXT) {
            EGL14.eglDestroyContext(eglDisplay, eglContext)
            eglContext = EGL14.EGL_NO_CONTEXT
        }
        EGL14.eglTerminate(eglDisplay)
        eglDisplay = EGL14.EGL_NO_DISPLAY
    }

    private fun <T> runOnGlThreadSync(block: () -> T): T {
        if (Thread.currentThread() === glExecutor.handler.looper.thread) {
            return block()
        }
        val task = FutureTask(Callable { block() })
        glExecutor.post(task)
        return task.get()
    }

    private fun buildProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        val status = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val msg = GLES20.glGetProgramInfoLog(prog)
            GLES20.glDeleteProgram(prog)
            error("GL program link failed: $msg")
        }
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val msg = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            error("GL shader compile failed: $msg")
        }
        return shader
    }

    private fun createFloatBuffer(coords: FloatArray): FloatBuffer {
        return ByteBuffer.allocateDirect(coords.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(coords)
                position(0)
            }
    }

    companion object {
        private const val TAG = "WatermarkGL"
        private const val EGL_RECORDABLE_ANDROID = 0x3142

        private const val OES_VERTEX_SHADER = """
            uniform mat4 uTexMatrix;
            attribute vec4 aPosition;
            attribute vec4 aTextureCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = (uTexMatrix * aTextureCoord).xy;
            }
        """

        private const val OES_FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES sTexture;
            void main() {
                gl_FragColor = texture2D(sTexture, vTexCoord);
            }
        """

        private const val OVERLAY_VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec4 aTextureCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = aTextureCoord.xy;
            }
        """

        private const val OVERLAY_FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vTexCoord;
            uniform sampler2D sTexture;
            void main() {
                gl_FragColor = texture2D(sTexture, vTexCoord);
            }
        """
    }
}
