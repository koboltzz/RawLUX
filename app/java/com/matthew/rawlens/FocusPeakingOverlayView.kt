// SPDX-FileCopyrightText: 2026 RawLens contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.matthew.rawlens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.AttributeSet
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import kotlin.math.roundToInt

/**
 * Focus highlights on the active preview with an optional grayscale loupe.
 * Touches go to the metering overlay. The tap/manual-focus policy owns visibility.
 */
class FocusPeakingOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    internal var rawPreview: RawViewfinder? = null
    private var overlayVisible = false
    private fun syncRawColor() {
        rawPreview?.peakColor = if (overlayVisible) peakingColor.argb else 0
    }

    var peakingColor: FocusPeakingColor = FocusPeakingColor.GREEN
        set(value) {
            field = value
            syncRawColor()
            maskPaint.colorFilter = PorterDuffColorFilter(value.argb, PorterDuff.Mode.SRC_IN)
            contentDescription = "Focus peaking ${value.label.lowercase()}"
            invalidate()
        }

    /**
     * Aspect-fill frame→view transform in view pixels: the cover rect in
     * this view's own coordinates (negative origin on the cropped axis).
     * Null = identity (the view spans the frame exactly).
     */
    var contentTransform: RectF? = null
        set(value) {
            if (field == value) return
            field = value
            clear()
        }

    internal var previewSource: (() -> SurfaceView?)? = null
    internal var magnifierEnabled = false
        set(value) {
            if (field == value) return
            field = value
            clearLoupe()
        }

    /** True while the focus loupe is drawn over the preview. */
    internal val loupeShowing: Boolean get() = magnifierEnabled && loupeMask != null && isShown

    private val density = resources.displayMetrics.density
    private val handler = Handler(Looper.getMainLooper())
    private val overlayLocation = IntArray(2)
    private val sourceLocation = IntArray(2)
    private val previewMatrix = android.graphics.Matrix()
    private val mapped = RectF()
    private val inset = RectF()
    private val sampledArea = RectF()
    private val insetClip = Path()
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
    }
    private val maskPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = PorterDuffColorFilter(peakingColor.argb, PorterDuff.Mode.SRC_IN)
    }
    private val uiPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var targetX = Float.NaN
    private var targetY = Float.NaN
    private var insetBitmap: Bitmap? = null
    private var spareBitmap: Bitmap? = null
    private var loupeMask: Bitmap? = null
    private var previewMask: Bitmap? = null
    private val previewBounds = RectF()
    private var currentSource: SurfaceView? = null
    private var copyPending = false
    private var copyGeneration = 0
    private var loupeGeneration = 0
    private val expirePreview = Runnable {
        previewMask = null
        invalidate()
    }
    private val expireLoupe = Runnable {
        loupeMask = null
        invalidate()
    }

    internal fun setTarget(x: Float, y: Float, source: View) {
        if (source.width <= 0 || source.height <= 0) return
        if (width <= 0 || height <= 0) return
        getLocationInWindow(overlayLocation)
        source.getLocationInWindow(sourceLocation)
        targetX = ((x + sourceLocation[0] - overlayLocation[0]) / width).coerceIn(0f, 1f)
        targetY = ((y + sourceLocation[1] - overlayLocation[1]) / height).coerceIn(0f, 1f)
        clearLoupe()
    }

    internal fun reprojectZoom(ratio: Float) {
        if (targetX.isFinite()) targetX = .5f + (targetX - .5f) * ratio
        if (targetY.isFinite()) targetY = .5f + (targetY - .5f) * ratio
        clear()
    }

    internal fun resetTarget() {
        targetX = Float.NaN
        targetY = Float.NaN
        clear()
    }

    fun clear() {
        copyGeneration++
        removeCallbacks(expirePreview)
        previewMask = null
        currentSource = null
        clearLoupe()
    }

    private fun clearLoupe() {
        loupeGeneration++
        removeCallbacks(expireLoupe)
        loupeMask = null
        invalidate()
    }

    // A heavier mask is useful only while the live preview itself is at full rate.
    private val power by lazy { context.getSystemService(android.os.PowerManager::class.java) }
    private val maskBudget = LuxPreviewDetail.MaskBudget()
    private val pollPreview = object : Runnable {
        override fun run() {
            if (!isShown || windowVisibility != VISIBLE) return
            if (!MergeGpuQuiet.active && !MergeGpuQuiet.light) update()
            postDelayed(this, LiveScopes.FOCUS_PEAKING_INTERVAL_MS)
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        overlayVisible = isVisible
        syncRawColor()
        removeCallbacks(pollPreview)
        if (isVisible) post(pollPreview) else clear()
    }

    private fun update() {
        if (!isShown || width <= 0 || height <= 0) return
        val source = previewSource?.invoke()
        if (source !== currentSource) {
            clear()
            currentSource = source
        }
        if (source == null) return
        val inline = (source as? RawViewfinder)?.inlinePeaking == true
        if (inline && (copyPending || previewMask != null)) {
            copyGeneration++
            previewMask = null
            removeCallbacks(expirePreview)
            invalidate()
        }
        if (inline && !magnifierEnabled || !inline && copyPending) return
        val surfaceFrame = source.holder.surfaceFrame
        if (source.width <= 0 || source.height <= 0 || surfaceFrame.isEmpty) return
        // A displayed SurfaceView has already been rotated and aspect-filled by
        // its renderer. Map its actual on-screen extent, including LK-R zoom, into
        // the overlay. Applying contentTransform again would double the crop.
        previewMatrix.reset()
        source.transformMatrixToGlobal(previewMatrix)
        transformMatrixToLocal(previewMatrix)
        mapped.set(0f, 0f, source.width.toFloat(), source.height.toFloat())
        previewMatrix.mapRect(mapped)
        if (mapped.isEmpty) return
        val x = LuxPreviewAxis(mapped.left, mapped.width(), surfaceFrame.width())
        val y = LuxPreviewAxis(mapped.top, mapped.height(), surfaceFrame.height())
        val visible = RectF(mapped)
        clipBounds?.let { if (!visible.intersect(RectF(it))) return }
        if (!visible.intersect(0f, 0f, width.toFloat(), height.toFloat())) return

        fun surfaceRect(area: RectF) = Rect(
            x.toBuffer(area.left), y.toBuffer(area.top),
            x.toBuffer(area.right), y.toBuffer(area.bottom)
        )

        if (inline) {
            requestLoupe(source, visible, ::surfaceRect)
            return
        }
        val sourceRect = surfaceRect(visible)
        if (sourceRect.isEmpty) return
        val destination = RectF(x.toScreen(sourceRect.left), y.toScreen(sourceRect.top),
            x.toScreen(sourceRect.right), y.toScreen(sourceRect.bottom))
        val generation = copyGeneration
        copyPending = true
        val started = android.os.SystemClock.uptimeMillis()
        val edge = maskBudget.edge((source as? RawViewfinder)?.previewZoom ?: 1f,
            power?.isPowerSaveMode == true, started)
        val accepted = copyPreview(source, sourceRect, edge) { image, mask ->
            val finished = android.os.SystemClock.uptimeMillis()
            if (generation == copyGeneration) maskBudget.complete(edge, finished - started,
                LiveScopes.FOCUS_PEAKING_INTERVAL_MS, finished)
            spareBitmap = image
            copyPending = false
            if (mask != null && generation == copyGeneration && isShown && previewSource?.invoke() === source) {
                previewMask = mask
                previewBounds.set(destination)
                removeCallbacks(expirePreview)
                postDelayed(expirePreview, MASK_TIMEOUT_MS)
                invalidate()
            }
        }
        if (!accepted) copyPending = false

        if (magnifierEnabled) requestLoupe(source, visible, ::surfaceRect)
    }

    private var loupePending = false
    private var spareLoupeBitmap: Bitmap? = null

    private fun requestLoupe(source: SurfaceView, visible: RectF, surfaceRect: (RectF) -> Rect) {
        if (loupePending || targetX < 0f || targetX > 1f || targetY < 0f || targetY > 1f) return
        val margin = 12f * density
        val size = minOf(144f * density, visible.width() * 0.36f, visible.height() * 0.36f)
        val cropSize = size / MAGNIFICATION
        if (cropSize < 2f) return
        val x = if (targetX.isNaN()) visible.centerX() else targetX * width
        val y = if (targetY.isNaN()) visible.centerY() else targetY * height
        val left = (x - cropSize / 2).coerceIn(visible.left, visible.right - cropSize)
        val top = (y - cropSize / 2).coerceIn(visible.top, visible.bottom - cropSize)
        val crop = RectF(left, top, left + cropSize, top + cropSize)
        val sourceRect = surfaceRect(crop)
        if (sourceRect.isEmpty) return
        val insetTop = visible.top + (visible.height() - size) * 0.38f
        val nearInset = crop.bottom >= insetTop && crop.top <= insetTop + size
        val right = if (nearInset && crop.centerX() > visible.centerX())
            visible.left + margin + size else visible.right - margin
        val destination = RectF(right - size, insetTop, right, insetTop + size)
        val generation = loupeGeneration
        loupePending = true
        val accepted = copyPreview(source, sourceRect, MAX_LOUPE_EDGE, loupe = true) { image, mask ->
            loupePending = false
            if (mask != null && magnifierEnabled && generation == loupeGeneration &&
                isShown && previewSource?.invoke() === source) {
                spareLoupeBitmap = insetBitmap
                insetBitmap = image
                loupeMask = mask
                sampledArea.set(crop)
                inset.set(destination)
                removeCallbacks(expireLoupe)
                postDelayed(expireLoupe, MASK_TIMEOUT_MS)
                invalidate()
            } else {
                spareLoupeBitmap = image
            }
        }
        if (!accepted) loupePending = false
    }

    private fun copyPreview(
        source: SurfaceView,
        rect: Rect,
        maxEdge: Int,
        loupe: Boolean = false,
        onResult: (Bitmap, Bitmap?) -> Unit
    ): Boolean {
        val scale = minOf(1f, maxEdge.toFloat() / maxOf(rect.width(), rect.height()))
        val width = (rect.width() * scale).roundToInt().coerceAtLeast(1)
        val height = (rect.height() * scale).roundToInt().coerceAtLeast(1)
        val spare = if (loupe) spareLoupeBitmap else spareBitmap
        val buffer = spare?.takeIf { it.width == width && it.height == height }
            ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        // The small optional loupe copy already contains the inline contours.
        val composited = loupe && (source as? RawViewfinder)?.inlinePeaking == true
        return try {
            PixelCopy.request(source, rect, buffer, { result ->
                val mask = when {
                    result != PixelCopy.SUCCESS -> null
                    composited -> buffer
                    else -> NativeFocusPeaking.displayMask(buffer)
                }
                handler.post { onResult(buffer, mask) }
            }, peakingWorker)
            true
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    init {
        contentDescription = "Focus peaking ${peakingColor.label.lowercase()}"
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (currentSource == null || previewSource?.invoke() !== currentSource) return
        if ((currentSource as? RawViewfinder)?.inlinePeaking != true)
            previewMask?.let { canvas.drawBitmap(it, null, previewBounds, maskPaint) }
        drawInset(canvas)
    }

    private fun drawInset(canvas: Canvas) {
        val image = insetBitmap ?: return
        val mask = loupeMask ?: return
        uiPaint.color = Color.WHITE
        uiPaint.style = Paint.Style.STROKE
        uiPaint.strokeWidth = 1.5f * density
        canvas.drawRect(sampledArea, uiPaint)
        val radius = 8f * density
        insetClip.rewind()
        insetClip.addRoundRect(inset, radius, radius, Path.Direction.CW)
        val saved = canvas.save()
        canvas.clipPath(insetClip)
        canvas.drawBitmap(image, null, inset, bitmapPaint)
        if (mask !== image) canvas.drawBitmap(mask, null, inset, maskPaint)
        canvas.restoreToCount(saved)
        canvas.drawRoundRect(inset, radius, radius, uiPaint)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        clear()
    }

    private companion object {
        const val MAGNIFICATION = 4f
        const val MAX_LOUPE_EDGE = 144
        const val MASK_TIMEOUT_MS = 300L

        val peakingWorker by lazy {
            val thread = HandlerThread("DisplayFocusPeaking").apply { start() }
            Handler(thread.looper)
        }
    }
}
